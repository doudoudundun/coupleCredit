package com.example.couplecredit.api;

import android.content.Context;

import com.example.couplecredit.recipes.RecipeCookScope;
import com.example.couplecredit.utils.UserInfoManager;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Map;

/** New cooking calls always carry a stable intent key. Legacy AuthApiClient callers are unchanged. */
public final class RecipeCookApiClient {
    private RecipeCookApiClient() { }

    public interface Callback {
        void onSuccess(RecipeCookModels.Result result);
        void onError(ApiError error);
    }

    public interface ScopeCallback {
        void onSuccess(RecipeCookScope scope);
        void onError(ApiError error);
    }

    /** Resolve the actual recipe/inventory relationship before restoring a durable intent. */
    public static void resolveScope(Context context, ScopeCallback callback) {
        if (context == null || !UserInfoManager.isUserLoggedIn(context)) {
            if (callback != null) callback.onError(ApiError.plain(401, "请先登录后再做饭"));
            return;
        }
        Context app = context.getApplicationContext();
        int userId = UserInfoManager.getCurrentUserId(app);
        ApiRequestContext captured = AuthApiClient.captureSessionContext(app);
        AuthApiClient.doRequestInContext(app, captured, "GET",
                "/api/couple/relationship-id?userId=" + userId, null, null,
                new AuthApiClient.RawCallback() {
                    @Override public void onSuccess(String json) {
                        try {
                            JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
                            if (!root.has("ok") || !root.get("ok").getAsBoolean()
                                    || !root.has("data") || !root.get("data").isJsonObject()) {
                                throw new IllegalStateException("关系响应无效");
                            }
                            JsonObject data = root.getAsJsonObject("data");
                            int relationshipId = data.has("relationshipId") && !data.get("relationshipId").isJsonNull()
                                    ? data.get("relationshipId").getAsInt() : 0;
                            if (relationshipId < 0) throw new IllegalStateException("关系响应无效");
                            UserInfoManager.saveRelationshipId(app, relationshipId > 0 ? relationshipId : null);
                            RecipeCookScope scope = RecipeCookScope.capture(app);
                            RecipeCookScope.recordResolved(app, scope);
                            if (callback != null) callback.onSuccess(scope);
                        } catch (RuntimeException invalid) {
                            if (callback != null) callback.onError(ApiError.plain(200, "无法确认做饭范围，请重试"));
                        }
                    }
                    @Override public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }
                    @Override public void onError(String message) {
                        onError(ApiError.transport(message));
                    }
                });
    }

    public static void cook(Context context, int recipeId, String key, Map<String, Integer> choices,
                            Callback callback) {
        try {
            cook(context, RecipeCookScope.capture(context), recipeId, key, choices, callback);
        } catch (RuntimeException invalid) {
            if (callback != null) callback.onError(ApiError.plain(422, invalid.getMessage()));
        }
    }

    /** The explicit scope overload prevents a recovered intent from being sent under another owner. */
    public static void cook(Context context, RecipeCookScope scope, int recipeId, String key,
                            Map<String, Integer> choices, Callback callback) {
        if (context == null || scope == null || !scope.matchesCurrent(context)) {
            if (callback != null) callback.onError(ApiError.plain(409, "做饭范围已改变，请重新加载"));
            return;
        }
        final JsonObject body;
        try {
            if (recipeId <= 0) throw new IllegalArgumentException("菜谱ID无效");
            body = requestBody(scope.userId, key, choices);
        } catch (RuntimeException invalid) {
            if (callback != null) callback.onError(ApiError.plain(422, invalid.getMessage()));
            return;
        }
        Context app = context.getApplicationContext();
        ApiRequestContext captured = AuthApiClient.captureSessionContext(app);
        String requestIdentity = RecipeCookScope.requestIdentity(app);
        AuthApiClient.doRequestInContext(app, captured, "POST", "/api/recipes/" + recipeId + "/cook",
                body.toString(), ignored -> requestIdentity.equals(RecipeCookScope.requestIdentity(app))
                        && scope.matchesCurrent(app), new AuthApiClient.RawCallback() {
                    @Override public void onSuccess(String json) {
                        if (!scope.matchesCurrent(app)) {
                            if (callback != null) callback.onError(ApiError.transport("做饭范围已改变，原请求仍待核对"));
                            return;
                        }
                        RecipeCookModels.Result result;
                        try {
                            result = RecipeCookModels.parseResult(json);
                        } catch (RuntimeException invalid) {
                            if (callback != null) callback.onError(ApiError.plain(200,
                                    "烹饪回执无法确认，请用原请求核对结果"));
                            return;
                        }
                        if (callback != null) callback.onSuccess(result);
                    }
                    @Override public void onError(ApiError error) {
                        if (callback != null) callback.onError(scope.matchesCurrent(app)
                                ? error : ApiError.transport("做饭范围已改变，原请求仍待核对"));
                    }
                    @Override public void onError(String message) { onError(ApiError.transport(message)); }
                });
    }

    static JsonObject requestBody(int userId, String key, Map<String, Integer> choices) {
        if (userId <= 0) throw new IllegalArgumentException("请先登录后再做饭");
        if (key == null || !key.matches("[A-Za-z0-9_-]{8,80}")) {
            throw new IllegalArgumentException("烹饪意图缺少有效幂等键");
        }
        Map<String, Integer> normalized = RecipeCookModels.normalizeChoices(choices);
        JsonObject body = new JsonObject();
        body.addProperty("userId", userId);
        body.addProperty("idempotencyKey", key);
        if (normalized.isEmpty()) {
            body.add("inventoryChoices", JsonNull.INSTANCE);
        } else {
            JsonObject selected = new JsonObject();
            for (Map.Entry<String, Integer> entry : normalized.entrySet()) selected.addProperty(entry.getKey(), entry.getValue());
            body.add("inventoryChoices", selected);
        }
        return body;
    }
}
