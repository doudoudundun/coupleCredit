package com.example.couplecredit.autobill;

import android.content.Context;

import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 自动记账的纯本地状态、待确认草稿箱、商户分类记忆与探针日志存储。
 * 核心逻辑只依赖 {@link KeyValueStore} 与 Gson，可在 JVM 单测中用内存 Map 测试（无需 Android 运行时）。
 *
 * <p>按 {@code (userId, baseUrl)} 作用域前缀隔离不同账号与服务器配置，同时固定单文件
 * {@code auto_bill_store} 便于备份规则统一排除。
 */
public final class AutoBillLocalStore {

    private static final String PREFS_NAME = "auto_bill_store";
    private static final Object IO_LOCK = new Object();

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PROBE_ONLY = "probeOnly";
    private static final String KEY_PROBE_LOG = "probeLog";
    private static final String KEY_LOCAL_DRAFTS = "localDrafts";
    private static final String KEY_RECENT_EVENT_REFS = "recentEventRefs";
    private static final String KEY_RECENT_FINGERPRINTS = "recentFingerprints";
    private static final String KEY_MERCHANT_RULES = "merchantRules";
    private static final String KEY_DROPPED_DRAFTS = "droppedDraftCount";

    public static final int MAX_PROBE_LOGS = 30;
    public static final int MAX_LOCAL_DRAFTS = 100;
    public static final int MAX_RECENT_EVENT_REFS = 200;
    public static final int MAX_RECENT_FINGERPRINTS = 50;
    public static final int MAX_MERCHANT_RULES = 200;
    public static final long SOFT_DUPLICATE_WINDOW_MS = 120_000L;

    private static final String SOFT_DUPLICATE_HINT = "2分钟内存在同金额记录，请核对是否重复";

    public enum SaveDraftResult {
        SAVED,
        DUPLICATE_EVENT
    }

    /** 不可变的会话上下文：固定 userId、baseUrl 与 scopePrefix，防止切号/切服串写。 */
    public static final class SessionScope {
        public final int userId;
        public final String baseUrl;
        public final String scopePrefix;

        public SessionScope(int userId, String baseUrl, String scopePrefix) {
            this.userId = userId;
            this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
            this.scopePrefix = scopePrefix == null ? "" : scopePrefix;
        }

        public boolean isValid() {
            return userId > 0 && !baseUrl.isEmpty() && !scopePrefix.isEmpty();
        }

        public boolean sameScope(SessionScope other) {
            return other != null
                    && userId == other.userId
                    && baseUrl.equals(other.baseUrl)
                    && scopePrefix.equals(other.scopePrefix);
        }
    }

    /** 保存在手机本地的待确认账单草稿（只存脱敏摘要，不存未脱敏全文）。 */
    public static final class LocalDraft {
        public String id;
        public String eventRef;
        public String payChannel;
        public long amountCents;
        public int incomeType;
        public String merchant;
        public String title;
        public String rawExcerpt;
        public String suggestedType;
        public String needsReviewReason;
        public long occurredAtMs;
        public String occurredDate;
        public String occurredTime;
        public long createdAtMs;

        public double amount() {
            return amountCents / 100.0;
        }
    }

    private static final class RecentFingerprint {
        String payChannel;
        long amountCents;
        String merchantNorm;
        long occurredAtMs;

        RecentFingerprint() {
        }

        RecentFingerprint(String payChannel, long amountCents, String merchantNorm, long occurredAtMs) {
            this.payChannel = payChannel;
            this.amountCents = amountCents;
            this.merchantNorm = merchantNorm;
            this.occurredAtMs = occurredAtMs;
        }
    }

    private static final class MerchantRule {
        String merchantNorm;
        int incomeType;
        String category;
        long updatedAtMs;

        MerchantRule() {
        }

        MerchantRule(String merchantNorm, int incomeType, String category, long updatedAtMs) {
            this.merchantNorm = merchantNorm;
            this.incomeType = incomeType;
            this.category = category;
            this.updatedAtMs = updatedAtMs;
        }
    }

    private final KeyValueStore store;
    private final String scopePrefix;
    private final Gson gson = new Gson();

    public AutoBillLocalStore(KeyValueStore store) {
        this(store, "");
    }

    public AutoBillLocalStore(KeyValueStore store, String scopePrefix) {
        if (store == null) {
            throw new IllegalArgumentException("store 不能为空");
        }
        this.store = store;
        this.scopePrefix = scopePrefix == null ? "" : scopePrefix;
    }

    /** 当前是否处于已登录且已配置服务端的有效会话。 */
    public static boolean hasActiveSession(Context context) {
        return captureSessionScope(context) != null;
    }

    /** 原子捕获当前登录用户与服务端配置的不可变快照。 */
    public static SessionScope captureSessionScope(Context context) {
        if (context == null) {
            return null;
        }
        Context appContext = context.getApplicationContext();
        final boolean loggedIn;
        final int userId;
        synchronized (UserInfoManager.class) {
            loggedIn = UserInfoManager.isUserLoggedIn(appContext);
            userId = UserInfoManager.getCurrentUserId(appContext);
        }
        String rawBaseUrl = ApiConfigManager.getBaseUrl(appContext);
        String baseUrl = rawBaseUrl == null ? "" : rawBaseUrl.trim().replaceAll("/+$", "");
        if (!loggedIn || userId <= 0 || baseUrl.isEmpty()) {
            return null;
        }
        String scopePrefix = buildScopePrefix(userId, baseUrl);
        return new SessionScope(userId, baseUrl, scopePrefix);
    }

    /** 按 (userId, baseUrl) 生成隔离前缀，切号/切服后不混用开关、草稿、分类记忆与日志。 */
    public static String buildScopePrefix(int userId, String baseUrl) {
        if (userId <= 0 || baseUrl == null || baseUrl.trim().isEmpty()) {
            return "logged_out_";
        }
        String normalized = baseUrl.trim().replaceAll("/+$", "");
        String raw = userId + "|" + normalized;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return "s_" + hex.substring(0, 16) + "_";
        } catch (Exception e) {
            return "s_" + userId + "_" + Math.abs(normalized.hashCode()) + "_";
        }
    }

    /** 严格绑定指定 scopePrefix 的存储实例，绝不随当前活跃账号漂移。 */
    public static AutoBillLocalStore forScope(Context context, String scopePrefix) {
        Context appContext = context.getApplicationContext();
        String safePrefix = (scopePrefix == null || scopePrefix.trim().isEmpty())
                ? "logged_out_" : scopePrefix;
        return new AutoBillLocalStore(new SharedPreferencesKeyValueStore(
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)), safePrefix);
    }

    /** Android 运行时工厂：基于应用私有 {@code SharedPreferences}，按账号+服务端作用域隔离。 */
    public static AutoBillLocalStore from(Context context) {
        Context appContext = context.getApplicationContext();
        SessionScope scope = captureSessionScope(appContext);
        return forScope(appContext, scope != null ? scope.scopePrefix : "logged_out_");
    }

    public String getScopePrefix() {
        return scopePrefix;
    }

    private String k(String key) {
        return scopePrefix + key;
    }

    // ===== 基础开关 =====

    public boolean isEnabled() {
        return store.getBoolean(k(KEY_ENABLED), false);
    }

    public void setEnabled(boolean enabled) {
        store.putBoolean(k(KEY_ENABLED), enabled);
    }

    public boolean isProbeOnly() {
        return store.getBoolean(k(KEY_PROBE_ONLY), false);
    }

    public void setProbeOnly(boolean probeOnly) {
        store.putBoolean(k(KEY_PROBE_ONLY), probeOnly);
    }

    // ===== 本地待确认草稿箱 =====

    /**
     * 原子写入本地待确认草稿，并在同一锁内完成 eventRef 强去重与 120 秒软重复提示。
     */
    public SaveDraftResult saveDraftIfNew(LocalDraft draft) {
        if (draft == null || draft.amountCents <= 0) {
            return SaveDraftResult.DUPLICATE_EVENT;
        }
        synchronized (IO_LOCK) {
            List<LocalDraft> drafts = readTypedList(k(KEY_LOCAL_DRAFTS), LocalDraft[].class);
            List<String> recentRefs = readTypedList(k(KEY_RECENT_EVENT_REFS), String[].class);

            String normalizedRef = draft.eventRef == null ? "" : draft.eventRef.trim();
            if (!normalizedRef.isEmpty()) {
                for (LocalDraft existing : drafts) {
                    if (existing != null && normalizedRef.equals(safeTrim(existing.eventRef))) {
                        return SaveDraftResult.DUPLICATE_EVENT;
                    }
                }
                if (recentRefs.contains(normalizedRef)) {
                    return SaveDraftResult.DUPLICATE_EVENT;
                }
            }

            List<RecentFingerprint> fps = readTypedList(k(KEY_RECENT_FINGERPRINTS), RecentFingerprint[].class);
            String channel = safeTrim(draft.payChannel);
            String merchantNorm = normalizeMerchantKey(draft.merchant);
            if (hasSoftDuplicate(fps, channel, draft.amountCents, merchantNorm, draft.occurredAtMs)) {
                appendSoftDuplicateHint(draft);
            }

            if (draft.rawExcerpt != null && draft.rawExcerpt.length() > 160) {
                draft.rawExcerpt = draft.rawExcerpt.substring(0, 160);
            }
            drafts.add(0, draft);

            int addedDrops = trimTail(drafts, MAX_LOCAL_DRAFTS);
            writeList(k(KEY_LOCAL_DRAFTS), drafts);
            if (addedDrops > 0) {
                int currentDrops = parseNonNegativeInt(store.getString(k(KEY_DROPPED_DRAFTS), null));
                store.putString(k(KEY_DROPPED_DRAFTS), String.valueOf(currentDrops + addedDrops));
            }

            if (!normalizedRef.isEmpty()) {
                recentRefs.remove(normalizedRef);
                recentRefs.add(0, normalizedRef);
                trimTail(recentRefs, MAX_RECENT_EVENT_REFS);
                writeList(k(KEY_RECENT_EVENT_REFS), recentRefs);
            }

            fps.add(0, new RecentFingerprint(channel, draft.amountCents, merchantNorm, draft.occurredAtMs));
            trimTail(fps, MAX_RECENT_FINGERPRINTS);
            writeList(k(KEY_RECENT_FINGERPRINTS), fps);
            return SaveDraftResult.SAVED;
        }
    }

    public List<LocalDraft> getPendingDrafts() {
        synchronized (IO_LOCK) {
            return readTypedList(k(KEY_LOCAL_DRAFTS), LocalDraft[].class);
        }
    }

    public boolean removeDraft(String draftId) {
        String targetId = safeTrim(draftId);
        if (targetId.isEmpty()) {
            return false;
        }
        synchronized (IO_LOCK) {
            List<LocalDraft> drafts = readTypedList(k(KEY_LOCAL_DRAFTS), LocalDraft[].class);
            boolean removed = false;
            for (int i = 0; i < drafts.size(); i++) {
                LocalDraft item = drafts.get(i);
                if (item != null && targetId.equals(safeTrim(item.id))) {
                    drafts.remove(i);
                    removed = true;
                    break;
                }
            }
            if (removed) {
                writeList(k(KEY_LOCAL_DRAFTS), drafts);
            }
            return removed;
        }
    }

    public int getDroppedDraftCount() {
        synchronized (IO_LOCK) {
            return parseNonNegativeInt(store.getString(k(KEY_DROPPED_DRAFTS), null));
        }
    }

    public void resetDroppedDraftCount() {
        synchronized (IO_LOCK) {
            store.remove(k(KEY_DROPPED_DRAFTS));
        }
    }

    // ===== 商户 → 默认分类本地记忆 =====

    public static String normalizeMerchantKey(String merchant) {
        if (merchant == null) {
            return "";
        }
        String trimmed = merchant.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public void saveMerchantCategory(String merchant, int incomeType, String category) {
        String normMerchant = normalizeMerchantKey(merchant);
        String trimmedCategory = safeTrim(category);
        if (normMerchant.isEmpty() || trimmedCategory.isEmpty()) {
            return;
        }
        synchronized (IO_LOCK) {
            List<MerchantRule> rules = readTypedList(k(KEY_MERCHANT_RULES), MerchantRule[].class);
            for (int i = rules.size() - 1; i >= 0; i--) {
                MerchantRule rule = rules.get(i);
                if (rule != null
                        && rule.incomeType == incomeType
                        && normMerchant.equals(normalizeMerchantKey(rule.merchantNorm))) {
                    rules.remove(i);
                }
            }
            rules.add(0, new MerchantRule(normMerchant, incomeType, trimmedCategory, System.currentTimeMillis()));
            trimTail(rules, MAX_MERCHANT_RULES);
            writeList(k(KEY_MERCHANT_RULES), rules);
        }
    }

    public String findMerchantCategory(String merchant, int incomeType) {
        String normMerchant = normalizeMerchantKey(merchant);
        if (normMerchant.isEmpty()) {
            return null;
        }
        synchronized (IO_LOCK) {
            List<MerchantRule> rules = readTypedList(k(KEY_MERCHANT_RULES), MerchantRule[].class);
            for (MerchantRule rule : rules) {
                if (rule != null
                        && rule.incomeType == incomeType
                        && normMerchant.equals(normalizeMerchantKey(rule.merchantNorm))) {
                    String cat = safeTrim(rule.category);
                    return cat.isEmpty() ? null : cat;
                }
            }
            return null;
        }
    }

    // ===== 本地探针环形日志 =====

    public void appendProbeLog(String entry) {
        if (entry == null || entry.trim().isEmpty()) {
            return;
        }
        synchronized (IO_LOCK) {
            List<String> list = readTypedList(k(KEY_PROBE_LOG), String[].class);
            list.add(0, entry.trim()); // 最新在前
            trimTail(list, MAX_PROBE_LOGS);
            writeList(k(KEY_PROBE_LOG), list);
        }
    }

    public List<String> getProbeLogs() {
        synchronized (IO_LOCK) {
            return readTypedList(k(KEY_PROBE_LOG), String[].class);
        }
    }

    public void clearProbeLogs() {
        synchronized (IO_LOCK) {
            writeList(k(KEY_PROBE_LOG), new ArrayList<String>());
        }
    }

    public String exportProbeLogsText() {
        StringBuilder sb = new StringBuilder();
        for (String line : getProbeLogs()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }

    // ===== 内部辅助与序列化 =====

    private static boolean hasSoftDuplicate(List<RecentFingerprint> fps,
                                            String channel,
                                            long amountCents,
                                            String merchantNorm,
                                            long occurredAtMs) {
        for (RecentFingerprint fp : fps) {
            if (fp == null || fp.amountCents != amountCents) {
                continue;
            }
            if (!channel.equals(safeTrim(fp.payChannel))) {
                continue;
            }
            if (!merchantNorm.equals(normalizeMerchantKey(fp.merchantNorm))) {
                continue;
            }
            if (Math.abs(fp.occurredAtMs - occurredAtMs) <= SOFT_DUPLICATE_WINDOW_MS) {
                return true;
            }
        }
        return false;
    }

    private static void appendSoftDuplicateHint(LocalDraft draft) {
        String current = safeTrim(draft.needsReviewReason);
        if (current.isEmpty()) {
            draft.needsReviewReason = SOFT_DUPLICATE_HINT;
        } else if (!current.contains(SOFT_DUPLICATE_HINT)) {
            draft.needsReviewReason = current + "；" + SOFT_DUPLICATE_HINT;
        }
    }

    private static int trimTail(List<?> list, int maxSize) {
        int removed = 0;
        while (list.size() > maxSize) {
            list.remove(list.size() - 1);
            removed++;
        }
        return removed;
    }

    private static int parseNonNegativeInt(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private <T> List<T> readTypedList(String key, Class<T[]> clazz) {
        String json = store.getString(key, null);
        if (json == null || json.trim().isEmpty()) {
            return new ArrayList<>();
        }
        try {
            T[] arr = gson.fromJson(json, clazz);
            List<T> list = new ArrayList<>();
            if (arr != null) {
                for (T item : arr) {
                    if (item != null) {
                        list.add(item);
                    }
                }
            }
            return list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private void writeList(String key, List<?> list) {
        store.putString(key, gson.toJson(list));
    }
}
