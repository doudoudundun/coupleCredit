package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 分类集合 API（账单/物资共用一套协议，本类先服务账单）。
 *
 * <p>契约要点（server/src/routes/categoryCollections.js）：
 * <ul>
 * <li>集合由服务端按用户惰性创建：GET /api/category-collections?domain=bills 返回个人 +
 * 当前情侣共享的集合，账单集合带 direction（expense/income）；</li>
 * <li>所有写操作必须带 {@code clientMutationId}（UUID，一次用户意图一个，重试不换）；
 * PATCH/归档/排序另带 {@code expectedVersion} 乐观锁；</li>
 * <li>错误按 {@code code} 分支：VERSION_CONFLICT（带 currentVersion）、DUPLICATE_NAME、
 * NAME_CONFLICT、COLLECTION_READ_ONLY、RESOURCE_NOT_FOUND 等，禁止比较中文文案。</li>
 * </ul>
 * 全部请求走 {@link AuthApiClient#doRequestInContext}：调用线程捕获会话代次，
 * 换号/换服务器后的迟到响应不会触发回调。
 */
public final class CategoryApiClient {

    public static final String DOMAIN_BILLS = "bills";
    public static final String DOMAIN_INVENTORY = "inventory";

    /** 启用分类一次拉取上限（服务端 default 50 / max 200，账单分类不会超过 50） */
    private static final int LIST_LIMIT = 50;

    private CategoryApiClient() {
    }

    // ===== 回调 =====

    public interface CollectionsCallback {
        void onSuccess(List<FinanceModels.CategoryCollection> collections);

        void onError(ApiError error);
    }

    public interface CategoriesCallback {
        void onSuccess(FinanceModels.CategoryPage page);

        void onError(ApiError error);
    }

    public interface CategoryCallback {
        void onSuccess(FinanceModels.Category category, int collectionVersion);

        void onError(ApiError error);
    }

    /** 只改集合版本、不回单个分类的操作（排序） */
    public interface VersionCallback {
        void onSuccess(int collectionVersion);

        void onError(ApiError error);
    }

    // ===== 集合 =====

    /** 集合发现：GET /api/category-collections?domain=bills */
    public static void listCollections(Context context, String domain, CollectionsCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "GET", "/api/category-collections?domain=" + ApiEncoding.query(domain), null, null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            JsonObject data = unwrap(json);
                            JsonArray array = data.has("collections") && data.get("collections").isJsonArray()
                                    ? data.getAsJsonArray("collections") : new JsonArray();
                            List<FinanceModels.CategoryCollection> list = new ArrayList<>();
                            for (JsonElement element : array) {
                                if (!element.isJsonObject()) continue;
                                FinanceModels.CategoryCollection collection =
                                        readCollection(element.getAsJsonObject());
                                if (collection != null) list.add(collection);
                            }
                            callback.onSuccess(list);
                        } catch (Exception e) {
                            callback.onError(ApiError.plain(200, "分类集合响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    // ===== 分类 =====

    /** 分类列表：GET /api/category-collections/{id}/categories?status=active|archived|all */
    public static void listCategories(Context context, String collectionId, String status,
                                      CategoriesCallback callback) {
        listCategories(context, collectionId, status, null, callback);
    }

    /** One category-list page. Continue with the returned {@code nextCursor} until it is null. */
    public static void listCategories(Context context, String collectionId, String status,
                                      String cursor, CategoriesCallback callback) {
        String query = "?status=" + ApiEncoding.query(status == null ? FinanceModels.STATUS_ACTIVE : status)
                + "&limit=" + LIST_LIMIT;
        if (cursor != null && !cursor.isEmpty()) query += "&cursor=" + ApiEncoding.query(cursor);
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "GET", "/api/category-collections/" + collectionId + "/categories" + query, null, null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            JsonObject data = unwrap(json);
                            JsonArray items = data.has("items") && data.get("items").isJsonArray()
                                    ? data.getAsJsonArray("items") : new JsonArray();
                            List<FinanceModels.Category> list = new ArrayList<>();
                            for (JsonElement element : items) {
                                if (!element.isJsonObject()) continue;
                                FinanceModels.Category category = readCategory(element.getAsJsonObject());
                                if (category != null) list.add(category);
                            }
                            callback.onSuccess(new FinanceModels.CategoryPage(list,
                                    optionalText(data, "nextCursor"),
                                    optionalInt(data, "collectionVersion", 0),
                                    optionalBoolean(data, "canWrite", false)));
                        } catch (Exception e) {
                            callback.onError(ApiError.plain(200, "分类列表响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    /** 新增分类：POST .../categories { name, icon?, color?, clientMutationId } */
    public static void createCategory(Context context, String collectionId, String name,
                                      String iconType, String iconValue, String color,
                                      CategoryCallback callback) {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("clientMutationId", UUID.randomUUID().toString());
        if (iconType != null && iconValue != null) {
            body.add("icon", icon(iconType, iconValue));
        }
        if (color != null) body.addProperty("color", color);
        writeCategory(context, "POST", "/api/category-collections/" + collectionId + "/categories",
                body, callback);
    }

    /** 改名/改图标/改颜色：PATCH .../categories/{categoryId} { name?, icon?, color?, expectedVersion } */
    public static void updateCategory(Context context, String collectionId, String categoryId,
                                      String name, String iconType, String iconValue, String color,
                                      int expectedVersion, CategoryCallback callback) {
        JsonObject body = new JsonObject();
        if (name != null) body.addProperty("name", name);
        if (iconType != null && iconValue != null) body.add("icon", icon(iconType, iconValue));
        if (color != null) body.addProperty("color", color);
        body.addProperty("expectedVersion", expectedVersion);
        body.addProperty("clientMutationId", UUID.randomUUID().toString());
        writeCategory(context, "PATCH",
                "/api/category-collections/" + collectionId + "/categories/" + categoryId, body, callback);
    }

    /** 归档：POST .../categories/{categoryId}/archive（可带迁移目标分类） */
    public static void archiveCategory(Context context, String collectionId, String categoryId,
                                       int expectedVersion, int expectedCollectionVersion,
                                       String moveToCategoryId, CategoryCallback callback) {
        JsonObject body = new JsonObject();
        body.addProperty("expectedVersion", expectedVersion);
        body.addProperty("expectedCollectionVersion", expectedCollectionVersion);
        body.addProperty("clientMutationId", UUID.randomUUID().toString());
        if (moveToCategoryId != null) body.addProperty("moveToCategoryId", moveToCategoryId);
        writeCategory(context, "POST",
                "/api/category-collections/" + collectionId + "/categories/" + categoryId + "/archive",
                body, callback);
    }

    /** 恢复归档分类：POST .../unarchive（名称被占用时服务端 422 NAME_CONFLICT，需带 rename 重试） */
    public static void unarchiveCategory(Context context, String collectionId, String categoryId,
                                         int expectedVersion, int expectedCollectionVersion,
                                         String rename, CategoryCallback callback) {
        JsonObject body = new JsonObject();
        body.addProperty("expectedVersion", expectedVersion);
        body.addProperty("expectedCollectionVersion", expectedCollectionVersion);
        body.addProperty("clientMutationId", UUID.randomUUID().toString());
        if (rename != null) body.addProperty("rename", rename);
        writeCategory(context, "POST",
                "/api/category-collections/" + collectionId + "/categories/" + categoryId + "/unarchive",
                body, callback);
    }

    /** 排序：PUT .../order { categoryIds, expectedCollectionVersion, clientMutationId } */
    public static void reorderCategories(Context context, String collectionId, List<String> categoryIds,
                                         int expectedCollectionVersion, VersionCallback callback) {
        JsonObject body = new JsonObject();
        JsonArray array = new JsonArray();
        for (String id : categoryIds) array.add(id);
        body.add("categoryIds", array);
        body.addProperty("expectedCollectionVersion", expectedCollectionVersion);
        body.addProperty("clientMutationId", UUID.randomUUID().toString());
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "PUT", "/api/category-collections/" + collectionId + "/order", body.toString(), null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            callback.onSuccess(optionalInt(unwrap(json), "collectionVersion", 0));
                        } catch (Exception e) {
                            callback.onError(ApiError.plain(200, "排序响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    // ===== 内部 =====

    private static void writeCategory(Context context, String method, String path, JsonObject body,
                                      CategoryCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                method, path, body.toString(), null, new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            JsonObject data = unwrap(json);
                            if (!data.has("entity") || !data.get("entity").isJsonObject()) {
                                callback.onError(ApiError.plain(200, "分类写入响应缺少 entity"));
                                return;
                            }
                            FinanceModels.Category category = readCategory(data.getAsJsonObject("entity"));
                            if (category == null) {
                                callback.onError(ApiError.plain(200, "分类写入响应异常"));
                                return;
                            }
                            callback.onSuccess(category, optionalInt(data, "collectionVersion", 0));
                        } catch (Exception e) {
                            callback.onError(ApiError.plain(200, "分类写入响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    private static JsonObject icon(String type, String value) {
        JsonObject icon = new JsonObject();
        icon.addProperty("type", type);
        icon.addProperty("value", value);
        return icon;
    }

    /** 拆 { ok, data } 信封；ok=false 时抛出让调用方走解析失败分支，不把错误体当成功数据 */
    static JsonObject unwrap(String json) {
        JsonObject body = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
        if (body.has("ok") && !body.get("ok").isJsonNull() && !body.get("ok").getAsBoolean()) {
            throw new IllegalStateException("ok=false");
        }
        return body.has("data") && body.get("data").isJsonObject()
                ? body.getAsJsonObject("data") : new JsonObject();
    }

    static FinanceModels.CategoryCollection readCollection(JsonObject object) {
        String collectionId = optionalText(object, "collectionId");
        if (collectionId == null || collectionId.isEmpty()) return null;
        return new FinanceModels.CategoryCollection(
                collectionId,
                optionalText(object, "domain"),
                optionalText(object, "direction"),
                optionalText(object, "scope"),
                optionalInt(object, "version", 0),
                optionalText(object, "status"),
                optionalBoolean(object, "canWrite", false));
    }

    static FinanceModels.Category readCategory(JsonObject object) {
        String categoryId = optionalText(object, "categoryId");
        if (categoryId == null || categoryId.isEmpty()) return null;
        FinanceModels.Icon icon = null;
        if (object.has("icon") && object.get("icon").isJsonObject()) {
            JsonObject raw = object.getAsJsonObject("icon");
            icon = new FinanceModels.Icon(optionalText(raw, "type"), optionalText(raw, "value"));
        }
        return new FinanceModels.Category(
                categoryId,
                optionalText(object, "collectionId"),
                optionalText(object, "name"),
                icon,
                optionalText(object, "color"),
                optionalInt(object, "sortOrder", 0),
                optionalText(object, "status"),
                optionalInt(object, "version", 1));
    }

    static String optionalText(JsonObject object, String member) {
        return object != null && object.has(member) && object.get(member).isJsonPrimitive()
                && !object.get(member).isJsonNull()
                ? object.get(member).getAsString() : null;
    }

    static int optionalInt(JsonObject object, String member, int fallback) {
        if (object == null || !object.has(member) || !object.get(member).isJsonPrimitive()) return fallback;
        try {
            return object.get(member).getAsInt();
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static boolean optionalBoolean(JsonObject object, String member, boolean fallback) {
        if (object == null || !object.has(member) || !object.get(member).isJsonPrimitive()) return fallback;
        try {
            return object.get(member).getAsBoolean();
        } catch (Exception e) {
            return fallback;
        }
    }
}
