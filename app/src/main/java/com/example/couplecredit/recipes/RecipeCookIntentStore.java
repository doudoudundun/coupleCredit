package com.example.couplecredit.recipes;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.RecipeCookModels;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Durable cooking intents, separate from recipe_cart. Every mutation must be committed before HTTP.
 * One scope/recipe retains its completed receipt until the user explicitly starts another cooking.
 */
public final class RecipeCookIntentStore {
    public enum State { READY, SUBMITTING, UNKNOWN, NEEDS_CHOICES, SUCCEEDED, FAILED, CANCELLED }

    public static final class Intent {
        public final int recipeId;
        public final String key;
        public final Map<String, Integer> choices;
        public final State state;
        public final RecipeCookModels.Result result;
        public final List<RecipeCookModels.AmbiguousIngredient> ambiguities;
        public final String errorCode;
        public final String errorMessage;
        public final int httpStatus;

        private Intent(int recipeId, String key, Map<String, Integer> choices, State state,
                       RecipeCookModels.Result result, List<RecipeCookModels.AmbiguousIngredient> ambiguities,
                       String errorCode, String errorMessage, int httpStatus) {
            this.recipeId = recipeId;
            this.key = key;
            this.choices = RecipeCookModels.normalizeChoices(choices);
            this.state = state;
            this.result = result;
            this.ambiguities = Collections.unmodifiableList(new ArrayList<>(
                    ambiguities == null ? Collections.emptyList() : ambiguities));
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
            this.httpStatus = httpStatus;
        }

        public boolean isTerminal() {
            return state == State.SUCCEEDED || state == State.FAILED || state == State.CANCELLED;
        }

        public boolean canSubmit() { return state == State.READY || state == State.UNKNOWN; }
    }

    /** Synchronous durable storage: returning false MUST prevent a cooking request. */
    public interface Persistence {
        String read();
        boolean write(String json);
    }

    public interface SessionIdentity { String current(); }

    private static final Object LOCK = new Object();
    private static final Gson GSON = new Gson();
    // Process-only locks. A process restart has no active HTTP, so persisted SUBMITTING becomes UNKNOWN.
    private static final Map<String, String> ACTIVE = new HashMap<>();
    private final Persistence persistence;
    private final SessionIdentity sessionIdentity;

    public RecipeCookIntentStore(Context context) {
        this(androidPersistence(context.getApplicationContext()),
                () -> RecipeCookScope.requestIdentity(context.getApplicationContext()));
    }

    /** Injectable persistence keeps state-machine tests independent from Android and production APIs. */
    public RecipeCookIntentStore(Persistence persistence) {
        this(persistence, () -> "test-session");
    }

    public RecipeCookIntentStore(Persistence persistence, SessionIdentity sessionIdentity) {
        if (persistence == null || sessionIdentity == null) throw new IllegalArgumentException("存储不可用");
        this.persistence = persistence;
        this.sessionIdentity = sessionIdentity;
    }

    public Intent get(RecipeCookScope scope, int recipeId) {
        synchronized (LOCK) { return get(readRoot(), scope, recipeId); }
    }

    public List<Intent> list(RecipeCookScope scope) {
        synchronized (LOCK) {
            List<Intent> result = new ArrayList<>();
            for (Map.Entry<String, JsonElement> entry : bucket(readRoot(), scope).entrySet()) {
                result.add(decode(entry.getValue(), scope));
            }
            return Collections.unmodifiableList(result);
        }
    }

    /** Includes successful intents: a bulk retry can never silently create a second cooking. */
    public Intent prepare(RecipeCookScope scope, int recipeId) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent existing = get(root, scope, recipeId);
            if (existing != null) return existing;
            return save(root, scope, fresh(recipeId, Collections.emptyMap()));
        }
    }

    /** Only a new, explicit user action may replace a known terminal intent with another key. */
    public Intent startNew(RecipeCookScope scope, int recipeId) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent existing = get(root, scope, recipeId);
            if (existing != null && !existing.isTerminal()) throw new IllegalStateException("请先核对或取消上次烹饪");
            return save(root, scope, fresh(recipeId, Collections.emptyMap()));
        }
    }

    public Intent markSubmitting(RecipeCookScope scope, String key) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent intent = require(root, scope, key);
            if (!intent.canSubmit()) throw new IllegalStateException("该烹饪意图当前不可提交");
            Intent next = copy(intent, State.SUBMITTING, intent.result, intent.ambiguities,
                    intent.errorCode, intent.errorMessage, intent.httpStatus);
            save(root, scope, next); // An unsuccessful commit cannot be followed by HTTP.
            ACTIVE.put(activeKey(scope, key), sessionIdentity.current());
            return next;
        }
    }

    public Intent markSucceeded(RecipeCookScope scope, String key, RecipeCookModels.Result result) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent intent = require(root, scope, key);
            if (intent.state == State.SUCCEEDED) return intent;
            if (intent.state != State.SUBMITTING && intent.state != State.UNKNOWN) {
                throw new IllegalStateException("烹饪回执不属于当前请求");
            }
            if (result == null) throw new IllegalArgumentException("烹饪回执为空");
            ACTIVE.remove(activeKey(scope, key));
            return save(root, scope, copy(intent, State.SUCCEEDED, result, Collections.emptyList(), null, null, 200));
        }
    }

    public Intent markFailed(RecipeCookScope scope, String key, ApiError error) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent intent = require(root, scope, key);
            if (intent.state == State.SUCCEEDED) return intent;
            if (intent.state != State.SUBMITTING && intent.state != State.UNKNOWN) {
                throw new IllegalStateException("烹饪错误不属于当前请求");
            }
            ApiError actual = error == null ? ApiError.transport(null) : error;
            State next = actual.hasCode("INGREDIENT_AMBIGUOUS") ? State.NEEDS_CHOICES
                    : isUnknown(actual) ? State.UNKNOWN : State.FAILED;
            ACTIVE.remove(activeKey(scope, key));
            return save(root, scope, copy(intent, next, null, RecipeCookModels.ambiguities(actual),
                    actual.code, actual.message != null ? actual.message : actual.legacyMessage(), actual.httpStatus));
        }
    }

    /** A confirmed zero-write ambiguity may change payload; freeze every chosen stable inventory ID. */
    public Intent choose(RecipeCookScope scope, String key, Map<String, Integer> choices) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent intent = require(root, scope, key);
            if (intent.state != State.NEEDS_CHOICES || intent.ambiguities.isEmpty()) {
                throw new IllegalStateException("没有可选择的物资，请重新检查菜谱和库存");
            }
            Map<String, Integer> selected = RecipeCookModels.normalizeChoices(choices);
            java.util.Set<String> allowed = new java.util.HashSet<>();
            Map<String, Integer> merged = new java.util.LinkedHashMap<>(intent.choices);
            for (RecipeCookModels.AmbiguousIngredient item : intent.ambiguities) {
                String ingredientId = String.valueOf(item.ingredientId);
                allowed.add(ingredientId);
                Integer inventoryId = selected.get(ingredientId);
                boolean matched = false;
                for (RecipeCookModels.Candidate candidate : item.candidates) {
                    if (inventoryId != null && inventoryId == candidate.inventoryId) matched = true;
                }
                if (!matched) throw new IllegalArgumentException("请为每种同名食材明确选择对应物资");
                merged.put(ingredientId, inventoryId);
            }
            if (!allowed.containsAll(selected.keySet())) throw new IllegalArgumentException("选择包含未知食材");
            return save(root, scope, fresh(intent.recipeId, merged));
        }
    }

    /** READY and NEEDS_CHOICES have no unresolved write. Unknown requests require explicit review. */
    public Intent cancel(RecipeCookScope scope, String key) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent intent = require(root, scope, key);
            if (intent.state != State.READY && intent.state != State.NEEDS_CHOICES) {
                throw new IllegalStateException("结果尚未确认，不能直接取消；请先核对库存和用餐记录");
            }
            return save(root, scope, copy(intent, State.CANCELLED, null, Collections.emptyList(), null, null, 0));
        }
    }

    /** Caller must first show that this removes only the marker and never reverses a server write. */
    public Intent abandonAfterReview(RecipeCookScope scope, String key) {
        synchronized (LOCK) {
            JsonObject root = readRoot();
            Intent intent = require(root, scope, key);
            if (intent.state != State.UNKNOWN) throw new IllegalStateException("只有待核对意图可以放弃核对");
            ACTIVE.remove(activeKey(scope, key));
            return save(root, scope, copy(intent, State.CANCELLED, null, Collections.emptyList(),
                    intent.errorCode, intent.errorMessage, intent.httpStatus));
        }
    }

    public static boolean isUnknown(ApiError error) {
        return error == null || error.httpStatus < 400 || error.httpStatus >= 500 || error.httpStatus == 429
                || error.hasCode("IDEMPOTENCY_CONFLICT") || error.hasCode("IDEMPOTENCY_IN_PROGRESS");
    }

    private Intent get(JsonObject root, RecipeCookScope scope, int recipeId) {
        JsonObject bucket = bucket(root, scope);
        JsonElement value = bucket.get(String.valueOf(recipeId));
        return value == null ? null : decode(value, scope);
    }

    private Intent require(JsonObject root, RecipeCookScope scope, String key) {
        if (key == null) throw new IllegalArgumentException("烹饪意图不存在");
        for (Map.Entry<String, JsonElement> entry : bucket(root, scope).entrySet()) {
            Intent intent = decode(entry.getValue(), scope);
            if (key.equals(intent.key)) return intent;
        }
        throw new IllegalStateException("烹饪意图已改变，请重新加载");
    }

    private Intent decode(JsonElement value, RecipeCookScope scope) {
        try {
            Intent stored = GSON.fromJson(value, Intent.class);
            if (stored == null || stored.recipeId <= 0 || stored.key == null
                    || !stored.key.matches("[A-Za-z0-9_-]{8,80}") || stored.state == null) {
                throw new IllegalStateException("烹饪意图不完整");
            }
            State state = stored.state;
            if (state == State.SUBMITTING) {
                String active = ACTIVE.get(activeKey(scope, stored.key));
                if (active == null || !active.equals(sessionIdentity.current())) {
                    ACTIVE.remove(activeKey(scope, stored.key));
                    state = State.UNKNOWN;
                }
            }
            return copy(stored, state, stored.result, stored.ambiguities,
                    stored.errorCode, stored.errorMessage, stored.httpStatus);
        } catch (RuntimeException corrupt) {
            throw new IllegalStateException("本地烹饪记录无法读取，请先核对库存和用餐记录", corrupt);
        }
    }

    private JsonObject readRoot() {
        String json = persistence.read();
        if (json == null || json.trim().isEmpty()) return new JsonObject();
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            // Never silently reset corrupted pending keys: that could turn a retry into another meal.
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if (!entry.getValue().isJsonObject()) throw new IllegalStateException("范围记录无效");
            }
            return root;
        } catch (RuntimeException corrupt) {
            throw new IllegalStateException("本地烹饪记录无法读取，请先核对库存和用餐记录", corrupt);
        }
    }

    private static JsonObject bucket(JsonObject root, RecipeCookScope scope) {
        if (scope == null) throw new IllegalArgumentException("请先确认做饭范围");
        JsonElement value = root.get(scope.storageKey());
        return value == null ? new JsonObject() : value.getAsJsonObject();
    }

    private Intent save(JsonObject root, RecipeCookScope scope, Intent intent) {
        JsonObject bucket = bucket(root, scope);
        bucket.add(String.valueOf(intent.recipeId), GSON.toJsonTree(intent));
        root.add(scope.storageKey(), bucket);
        if (!persistence.write(root.toString())) throw new IllegalStateException("无法保存烹饪意图，请释放存储空间后重试");
        return intent;
    }

    private static Intent fresh(int recipeId, Map<String, Integer> choices) {
        if (recipeId <= 0) throw new IllegalArgumentException("菜谱ID无效");
        return new Intent(recipeId, "cook_" + UUID.randomUUID(), choices, State.READY, null,
                Collections.emptyList(), null, null, 0);
    }

    private static Intent copy(Intent intent, State state, RecipeCookModels.Result result,
                               List<RecipeCookModels.AmbiguousIngredient> ambiguities,
                               String errorCode, String errorMessage, int httpStatus) {
        return new Intent(intent.recipeId, intent.key, intent.choices, state, result,
                ambiguities, errorCode, errorMessage, httpStatus);
    }

    private static String activeKey(RecipeCookScope scope, String key) { return scope.storageKey() + ":" + key; }

    private static Persistence androidPersistence(Context context) {
        SharedPreferences preferences = context.getSharedPreferences("recipe_cook_intents_v1", Context.MODE_PRIVATE);
        return new Persistence() {
            @Override public String read() { return preferences.getString("intents", null); }
            @Override public boolean write(String json) {
                return preferences.edit().putString("intents", json).commit();
            }
        };
    }
}
