package com.example.couplecredit.api;

import android.content.Context;

import com.example.couplecredit.utils.UserInfoManager;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 账单分类目录缓存：把既有记账表单里的字符串分类名，映射到稳定分类 ID。
 *
 * <p>用途与边界：
 * <ul>
 * <li>App 记账表单仍是原有的固定分类宫格（保留便捷性，不做界面重写）；保存时如果能在
 * 当前可写集合里按名称命中，就同时提交 {@code categoryId}，让新账单进入分类预算统计；</li>
 * <li>只是「新写入带 ID」，<b>不</b>回填或批量重归类历史账单——历史行的 {@code category_id}
 * 仍为空，按计划只在单笔编辑时由用户显式选择；</li>
 * <li>缓存按 userId 隔离并带 TTL；分类管理页写操作后调用 {@link #invalidate()}，
 * 避免新增/归档后仍用旧映射。</li>
 * </ul>
 * 纯内存、无持久化：拿不到目录时（未登录/网络失败/首屏未加载完）返回 null，
 * 调用方按旧行为只提交字符串分类，不阻塞记账。
 */
public final class BillCategoryCatalog {

    private static final long TTL_MS = 60_000L;

    /** incomeType → (分类名 → categoryId) */
    private static final Map<Integer, Map<String, String>> NAME_TO_ID = new HashMap<>();
    private static int cachedUserId = -1;
    private static long loadedAt = 0L;
    private static boolean loading = false;

    private BillCategoryCatalog() {
    }

    /** 预热：表单打开时调用一次即可，失败静默（记账不受影响） */
    public static void preload(Context context) {
        if (context == null) return;
        int userId = UserInfoManager.getCurrentUserId(context);
        if (userId <= 0) return;
        if (loading) return;
        if (isFresh(userId)) return;
        loading = true;
        final Context appContext = context.getApplicationContext();
        CategoryApiClient.listCollections(appContext, CategoryApiClient.DOMAIN_BILLS,
                new CategoryApiClient.CollectionsCallback() {
                    @Override
                    public void onSuccess(List<FinanceModels.CategoryCollection> collections) {
                        loadCategories(appContext, userId, collections);
                    }

                    @Override
                    public void onError(ApiError error) {
                        loading = false;
                    }
                });
    }

    private static void loadCategories(Context context, int userId,
                                       List<FinanceModels.CategoryCollection> collections) {
        FinanceModels.CategoryCollection expense = pick(collections, FinanceModels.DIRECTION_EXPENSE);
        FinanceModels.CategoryCollection income = pick(collections, FinanceModels.DIRECTION_INCOME);
        final Map<Integer, Map<String, String>> result = new HashMap<>();
        final int[] pending = new int[]{0};
        if (expense == null && income == null) {
            loading = false;
            return;
        }
        // 0 = 支出（income_type=0），1 = 收入
        pending[0] = (expense == null ? 0 : 1) + (income == null ? 0 : 1);
        if (expense != null) {
            loadOne(context, userId, 0, expense, result, pending);
        }
        if (income != null) {
            loadOne(context, userId, 1, income, result, pending);
        }
    }

    private static void loadOne(Context context, int userId, int incomeType,
                                FinanceModels.CategoryCollection collection,
                                Map<Integer, Map<String, String>> result, int[] pending) {
        CategoryApiClient.listCategories(context, collection.collectionId, FinanceModels.STATUS_ACTIVE,
                new CategoryApiClient.CategoriesCallback() {
                    @Override
                    public void onSuccess(FinanceModels.CategoryPage page) {
                        Map<String, String> map = new HashMap<>();
                        for (FinanceModels.Category category : page.items) {
                            if (category.name == null || category.isArchived()) continue;
                            map.put(normalize(category.name), category.categoryId);
                        }
                        synchronized (BillCategoryCatalog.class) {
                            result.put(incomeType, map);
                            finishOne(userId, result, pending);
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        synchronized (BillCategoryCatalog.class) {
                            finishOne(userId, result, pending);
                        }
                    }
                });
    }

    private static void finishOne(int userId, Map<Integer, Map<String, String>> result, int[] pending) {
        pending[0]--;
        if (pending[0] > 0) return;
        NAME_TO_ID.clear();
        NAME_TO_ID.putAll(result);
        cachedUserId = userId;
        loadedAt = System.currentTimeMillis();
        loading = false;
    }

    /**
     * 按名称找稳定分类 ID。
     *
     * @param incomeType 0 支出 / 1 收入（与服务端 income_type 一致）
     * @param categoryName 记账表单里的分类名
     * @return 命中返回 categoryId；缓存未就绪或未命中返回 null
     */
    public static String categoryIdFor(Context context, int incomeType, String categoryName) {
        if (categoryName == null || categoryName.trim().isEmpty()) return null;
        int userId = context == null ? -1 : UserInfoManager.getCurrentUserId(context);
        synchronized (BillCategoryCatalog.class) {
            if (userId <= 0 || userId != cachedUserId) return null;
            Map<String, String> map = NAME_TO_ID.get(incomeType);
            return map == null ? null : map.get(normalize(categoryName));
        }
    }

    /** 分类被新增/改名/归档后调用：下次 preload 重新拉取 */
    public static void invalidate() {
        synchronized (BillCategoryCatalog.class) {
            NAME_TO_ID.clear();
            cachedUserId = -1;
            loadedAt = 0L;
            loading = false;
        }
    }

    /** 当前是否已有可用目录（供 UI 判断是否提示「新账单将进入分类预算」） */
    public static boolean isReady(Context context) {
        int userId = context == null ? -1 : UserInfoManager.getCurrentUserId(context);
        return isFresh(userId);
    }

    static Map<Integer, Map<String, String>> snapshotForTest() {
        synchronized (BillCategoryCatalog.class) {
            return Collections.unmodifiableMap(new HashMap<>(NAME_TO_ID));
        }
    }

    static void seedForTest(int userId, Map<Integer, Map<String, String>> data) {
        synchronized (BillCategoryCatalog.class) {
            NAME_TO_ID.clear();
            NAME_TO_ID.putAll(data);
            cachedUserId = userId;
            loadedAt = System.currentTimeMillis();
        }
    }

    private static boolean isFresh(int userId) {
        synchronized (BillCategoryCatalog.class) {
            return userId > 0 && userId == cachedUserId
                    && System.currentTimeMillis() - loadedAt < TTL_MS;
        }
    }

    private static FinanceModels.CategoryCollection pick(
            List<FinanceModels.CategoryCollection> collections, String direction) {
        FinanceModels.CategoryCollection fallback = null;
        for (FinanceModels.CategoryCollection collection : collections) {
            if (!direction.equals(collection.direction)) continue;
            if (collection.isCouple() && collection.writable()) return collection;
            if (fallback == null && collection.writable()) fallback = collection;
        }
        return fallback;
    }

    private static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
