package com.example.couplecredit.utils;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 账单离线待同步队列（Outbox）：
 * 弱网/断网/超时时使用幂等键（idempotencyKey）暂存新记账记录，恢复网络或回到首页时 FIFO 自动上传。
 * 严格按 serverBaseUrl + userId 隔离存储，绝不跨账号/跨服务器串写。
 */
public final class OfflineBillOutbox {
    private static final String PREFS_NAME = "couple_credit_bill_outbox_v1";
    private static final int MAX_ITEMS = 50;
    private static final Gson GSON = new Gson();
    private static final Type LIST_TYPE = new TypeToken<List<PendingBill>>() {}.getType();

    private static final Set<String> INFLIGHT_SCOPES = ConcurrentHashMap.newKeySet();
    private static final CopyOnWriteArraySet<Runnable> LISTENERS = new CopyOnWriteArraySet<>();

    private OfflineBillOutbox() {}

    public static final class PendingBill {
        public String idempotencyKey;
        public AuthApiModels.CreateBillRequest payload;
        public long createdAtMs;
        public int attempts;
        public String lastError;
        public boolean permanentFailure;

        public PendingBill() {}

        public PendingBill(String idempotencyKey, AuthApiModels.CreateBillRequest payload, long createdAtMs) {
            this.idempotencyKey = idempotencyKey;
            this.payload = payload;
            this.createdAtMs = createdAtMs;
            this.attempts = 0;
        }
    }

    public static final class Summary {
        public final int count;
        public final double expenseTotal;
        public final double incomeTotal;
        public final int permanentFailureCount;

        public Summary(int count, double expenseTotal, double incomeTotal, int permanentFailureCount) {
            this.count = count;
            this.expenseTotal = expenseTotal;
            this.incomeTotal = incomeTotal;
            this.permanentFailureCount = permanentFailureCount;
        }
    }

    public interface FlushCallback {
        void onComplete(int syncedCount, int remainingCount, int permanentFailureCount);
    }

    public static void subscribe(@NonNull Runnable listener) {
        LISTENERS.add(listener);
    }

    public static void unsubscribe(@NonNull Runnable listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyListeners() {
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }

    public static String generateKey() {
        return "bill-" + UUID.randomUUID().toString().replace("-", "");
    }

    /** 判断错误是否属于可安全重试的弱网/超时/服务端临时故障。 */
    public static boolean isRetryableError(@Nullable ApiError error) {
        if (error == null) return false;
        if (error.isUnauthorized()) return false;
        if (error.httpStatus == -1) return true;
        return error.httpStatus == 408 || error.httpStatus == 429 || error.httpStatus >= 500;
    }

    public static boolean isAuthInterruption(@Nullable ApiError error) {
        return error != null && error.isUnauthorized();
    }

    @NonNull
    public static List<PendingBill> parseQueueJson(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return new ArrayList<>();
        }
        try {
            List<PendingBill> parsed = GSON.fromJson(raw, LIST_TYPE);
            if (parsed == null) return new ArrayList<>();
            List<PendingBill> valid = new ArrayList<>();
            for (PendingBill item : parsed) {
                if (item == null || item.payload == null) continue;
                if (item.idempotencyKey == null || item.idempotencyKey.trim().isEmpty()) continue;
                item.idempotencyKey = item.idempotencyKey.trim();
                item.payload.idempotencyKey = item.idempotencyKey;
                if (item.attempts < 0) item.attempts = 0;
                valid.add(item);
            }
            if (valid.size() > MAX_ITEMS) {
                return new ArrayList<>(valid.subList(valid.size() - MAX_ITEMS, valid.size()));
            }
            return valid;
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    @NonNull
    public static String serializeQueueJson(@Nullable List<PendingBill> items) {
        if (items == null || items.isEmpty()) return "[]";
        return GSON.toJson(items);
    }

    @NonNull
    public static List<PendingBill> enqueueInMemory(
            @Nullable List<PendingBill> current,
            @NonNull AuthApiModels.CreateBillRequest request,
            long nowMs) {
        List<PendingBill> next = current == null ? new ArrayList<>() : new ArrayList<>(current);
        String key = (request.idempotencyKey == null || request.idempotencyKey.trim().isEmpty())
                ? generateKey()
                : request.idempotencyKey.trim();
        request.idempotencyKey = key;
        PendingBill entry = new PendingBill(key, request, nowMs);
        int existingIndex = -1;
        for (int i = 0; i < next.size(); i++) {
            if (key.equals(next.get(i).idempotencyKey)) {
                existingIndex = i;
                break;
            }
        }
        if (existingIndex >= 0) {
            next.set(existingIndex, entry);
        } else {
            next.add(entry);
            if (next.size() > MAX_ITEMS) {
                next = new ArrayList<>(next.subList(next.size() - MAX_ITEMS, next.size()));
            }
        }
        return next;
    }

    @NonNull
    public static List<PendingBill> removeInMemory(@Nullable List<PendingBill> current, @Nullable String idempotencyKey) {
        if (current == null || current.isEmpty() || idempotencyKey == null) {
            return current == null ? new ArrayList<>() : new ArrayList<>(current);
        }
        List<PendingBill> next = new ArrayList<>();
        for (PendingBill item : current) {
            if (!idempotencyKey.equals(item.idempotencyKey)) {
                next.add(item);
            }
        }
        return next;
    }

    @NonNull
    public static Summary summarize(@Nullable List<PendingBill> items) {
        if (items == null || items.isEmpty()) {
            return new Summary(0, 0.0, 0.0, 0);
        }
        double expense = 0.0;
        double income = 0.0;
        int permanent = 0;
        for (PendingBill item : items) {
            if (item == null || item.payload == null) continue;
            if (item.payload.amount > 0) {
                if (item.payload.incomeType == 1) income += item.payload.amount;
                else expense += item.payload.amount;
            }
            if (item.permanentFailure) permanent++;
        }
        return new Summary(items.size(), expense, income, permanent);
    }

    @Nullable
    private static String scopeKey(@Nullable Context context) {
        if (context == null || !UserInfoManager.isUserLoggedIn(context)) return null;
        int userId = UserInfoManager.getCurrentUserId(context);
        if (userId <= 0) return null;
        String baseUrl = ApiConfigManager.getBaseUrl(context);
        String cleanBase = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        return "queue_" + cleanBase + "_" + userId;
    }

    private static synchronized List<PendingBill> readScoped(@NonNull Context appContext, @NonNull String key) {
        SharedPreferences sp = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return parseQueueJson(sp.getString(key, null));
    }

    private static synchronized void writeScoped(@NonNull Context appContext, @NonNull String key, @NonNull List<PendingBill> items) {
        SharedPreferences sp = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(key, serializeQueueJson(items)).apply();
    }

    @NonNull
    public static List<PendingBill> list(@Nullable Context context) {
        String key = scopeKey(context);
        if (key == null || context == null) return Collections.emptyList();
        return readScoped(context.getApplicationContext(), key);
    }

    public static String enqueue(@Nullable Context context, @NonNull AuthApiModels.CreateBillRequest request) {
        String key = scopeKey(context);
        if (key == null || context == null) return null;
        Context app = context.getApplicationContext();
        List<PendingBill> updated;
        synchronized (OfflineBillOutbox.class) {
            List<PendingBill> current = readScoped(app, key);
            updated = enqueueInMemory(current, request, System.currentTimeMillis());
            writeScoped(app, key, updated);
        }
        notifyListeners();
        com.example.couplecredit.widget.CoupleCreditWidgetProvider.requestRefresh(app);
        return request.idempotencyKey;
    }

    public static void remove(@Nullable Context context, @Nullable String idempotencyKey) {
        String key = scopeKey(context);
        if (key == null || context == null || idempotencyKey == null) return;
        Context app = context.getApplicationContext();
        synchronized (OfflineBillOutbox.class) {
            List<PendingBill> current = readScoped(app, key);
            List<PendingBill> updated = removeInMemory(current, idempotencyKey);
            writeScoped(app, key, updated);
        }
        notifyListeners();
    }

    public static void flush(@Nullable Context context, boolean includePermanent, @Nullable FlushCallback callback) {
        String key = scopeKey(context);
        if (key == null || context == null) {
            if (callback != null) callback.onComplete(0, 0, 0);
            return;
        }
        final Context app = context.getApplicationContext();
        if (!INFLIGHT_SCOPES.add(key)) {
            return;
        }
        final List<PendingBill> initial;
        synchronized (OfflineBillOutbox.class) {
            List<PendingBill> loaded = readScoped(app, key);
            if (includePermanent) {
                for (PendingBill item : loaded) {
                    if (item.permanentFailure) {
                        item.permanentFailure = false;
                        item.lastError = null;
                    }
                }
                writeScoped(app, key, loaded);
            }
            initial = loaded;
        }
        if (initial.isEmpty()) {
            INFLIGHT_SCOPES.remove(key);
            if (callback != null) callback.onComplete(0, 0, 0);
            return;
        }

        final List<PendingBill> kept = new ArrayList<>();
        final int[] stats = new int[2]; // [0]=synced, [1]=permanentFailed
        processNext(app, key, initial, 0, kept, stats, callback);
    }

    private static void processNext(
            final Context app,
            final String scopeKey,
            final List<PendingBill> initial,
            final int index,
            final List<PendingBill> kept,
            final int[] stats,
            @Nullable final FlushCallback callback) {
        if (index >= initial.size()) {
            finishFlush(app, scopeKey, initial, kept, stats[0], stats[1], callback);
            return;
        }
        final PendingBill entry = initial.get(index);
        if (entry.permanentFailure) {
            kept.add(entry);
            processNext(app, scopeKey, initial, index + 1, kept, stats, callback);
            return;
        }
        AuthApiClient.createBillWithKey(app, entry.payload, new AuthApiClient.BillDetailedCallback() {
            @Override
            public void onSuccess(AuthApiModels.BillResponse response) {
                stats[0]++;
                processNext(app, scopeKey, initial, index + 1, kept, stats, callback);
            }

            @Override
            public void onError(ApiError error) {
                if (isAuthInterruption(error)) {
                    for (int i = index; i < initial.size(); i++) kept.add(initial.get(i));
                    finishFlush(app, scopeKey, initial, kept, stats[0], stats[1], callback);
                    return;
                }
                if (isRetryableError(error)) {
                    entry.attempts++;
                    entry.lastError = error != null ? error.legacyMessage() : ApiError.DEFAULT_ERROR;
                    kept.add(entry);
                    for (int i = index + 1; i < initial.size(); i++) kept.add(initial.get(i));
                    finishFlush(app, scopeKey, initial, kept, stats[0], stats[1], callback);
                    return;
                }
                entry.attempts++;
                entry.permanentFailure = true;
                entry.lastError = error != null ? error.legacyMessage() : "服务端校验未通过";
                stats[1]++;
                kept.add(entry);
                processNext(app, scopeKey, initial, index + 1, kept, stats, callback);
            }
        });
    }

    private static void finishFlush(
            Context app,
            String scopeKey,
            List<PendingBill> initial,
            List<PendingBill> kept,
            int syncedCount,
            int permanentFailed,
            @Nullable FlushCallback callback) {
        List<PendingBill> merged;
        synchronized (OfflineBillOutbox.class) {
            List<PendingBill> latest = readScoped(app, scopeKey);
            Set<String> initialKeys = new HashSet<>();
            for (PendingBill item : initial) {
                if (item != null && item.idempotencyKey != null) initialKeys.add(item.idempotencyKey);
            }
            merged = new ArrayList<>(kept);
            for (PendingBill item : latest) {
                if (item != null && item.idempotencyKey != null && !initialKeys.contains(item.idempotencyKey)) {
                    merged.add(item);
                }
            }
            if (merged.size() > MAX_ITEMS) {
                merged = new ArrayList<>(merged.subList(merged.size() - MAX_ITEMS, merged.size()));
            }
            writeScoped(app, scopeKey, merged);
        }
        INFLIGHT_SCOPES.remove(scopeKey);
        notifyListeners();
        com.example.couplecredit.widget.CoupleCreditWidgetProvider.requestRefresh(app);
        if (syncedCount > 0) {
            DataRefreshBus.refreshAll();
        }
        if (callback != null) {
            callback.onComplete(syncedCount, merged.size(), permanentFailed);
        }
    }

    @NonNull
    public static String formatEntryLabel(@NonNull PendingBill item) {
        AuthApiModels.CreateBillRequest req = item.payload;
        String title = (req != null && req.title != null && !req.title.trim().isEmpty())
                ? req.title.trim()
                : (req != null && req.type != null ? req.type : "未命名账单");
        String sign = (req != null && req.incomeType == 1) ? "+" : "-";
        double amt = req != null ? req.amount : 0.0;
        String status = item.permanentFailure
                ? ("校验失败：" + (item.lastError != null ? item.lastError : "请移除后重录"))
                : (item.attempts > 0 ? ("待联网重试 · 已尝试 " + item.attempts + " 次") : "等待联网自动上传");
        return String.format(Locale.US, "%s (%s¥%.2f)\n%s", title, sign, amt, status);
    }
}
