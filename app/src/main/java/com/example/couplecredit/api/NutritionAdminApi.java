package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 营养库审核（server/src/routes/calorie.js §3.4 的 nutrition 维护端点）。
 *
 * <p>这两个接口改的是全局共享表 `ingredient_nutrition`：AI 自动入库的条目一旦置成
 * verified=1，所有人的热量计算都会跟着变，因此服务端按 `ADMIN_USER_IDS` 白名单收口。
 * 客户端不做权限判断（判断了也只是 UI 上的假象），只负责把 403 / 503 翻译成人话：
 * <ul>
 * <li>403 FORBIDDEN：当前账号不在白名单；</li>
 * <li>503 ADMIN_NOT_CONFIGURED：服务端没配 ADMIN_USER_IDS（默认拒绝，不默认放行）。</li>
 * </ul>
 */
public final class NutritionAdminApi {

    private NutritionAdminApi() {
    }

    public interface PendingCallback {
        void onSuccess(List<FoodVisionModels.NutritionPendingItem> items);

        void onError(ApiError error);
    }

    public interface VerifyCallback {
        void onSuccess();

        void onError(ApiError error);
    }

    /** AI 自动入库、待人工审核的条目（最新 100 条） */
    public static void pending(Context context, PendingCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "GET", "/api/nutrition/pending", null, null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        List<FoodVisionModels.NutritionPendingItem> items = parsePending(json, callback);
                        if (items != null) callback.onSuccess(items);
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

    /**
     * 审核通过 / 修正后转正。只提交要改的字段：服务端用 COALESCE 更新，
     * 传 null 等于「保持原值」，所以宏量留空不会被清成 0。
     */
    public static void verify(Context context, int id, String name, Double caloriesPer100g,
            Double proteinPer100g, Double fatPer100g, Double carbPer100g, VerifyCallback callback) {
        JsonObject body = new JsonObject();
        if (name != null && !name.trim().isEmpty()) body.addProperty("name", name.trim());
        if (caloriesPer100g != null) body.addProperty("caloriesPer100g", caloriesPer100g);
        if (proteinPer100g != null) body.addProperty("proteinPer100g", proteinPer100g);
        if (fatPer100g != null) body.addProperty("fatPer100g", fatPer100g);
        if (carbPer100g != null) body.addProperty("carbPer100g", carbPer100g);

        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "PUT", "/api/nutrition/verify/" + id, body.toString(), null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json))
                                    .getAsJsonObject();
                            if (root.has("ok") && !root.get("ok").isJsonNull() && !root.get("ok").getAsBoolean()) {
                                callback.onError(ApiError.parse(200, json));
                                return;
                            }
                            callback.onSuccess();
                        } catch (Exception e) {
                            callback.onError(ApiError.plain(200, "审核响应解析失败"));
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

    static List<FoodVisionModels.NutritionPendingItem> parsePending(String json, PendingCallback callback) {
        try {
            JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
            if (root.has("ok") && !root.get("ok").isJsonNull() && !root.get("ok").getAsBoolean()) {
                callback.onError(ApiError.parse(200, json));
                return null;
            }
            JsonObject data = root.has("data") && root.get("data").isJsonObject()
                    ? root.getAsJsonObject("data") : null;
            if (data == null) {
                callback.onError(ApiError.plain(200, "待审核列表响应缺少 data"));
                return null;
            }
            List<FoodVisionModels.NutritionPendingItem> items = new ArrayList<>();
            if (data.has("items") && data.get("items").isJsonArray()) {
                JsonArray array = data.getAsJsonArray("items");
                for (JsonElement element : array) {
                    if (!element.isJsonObject()) continue;
                    JsonObject node = element.getAsJsonObject();
                    FoodVisionModels.NutritionPendingItem item = new FoodVisionModels.NutritionPendingItem();
                    item.id = FoodVisionApiClient.optionalInt(node, "id");
                    item.name = FoodVisionApiClient.optionalText(node, "name");
                    item.caloriesPer100g = FoodVisionApiClient.optionalDouble(node, "caloriesPer100g");
                    item.proteinPer100g = FoodVisionApiClient.optionalDouble(node, "proteinPer100g");
                    item.fatPer100g = FoodVisionApiClient.optionalDouble(node, "fatPer100g");
                    item.carbPer100g = FoodVisionApiClient.optionalDouble(node, "carbPer100g");
                    item.createdAt = FoodVisionApiClient.optionalText(node, "createdAt");
                    if (item.id != null) items.add(item);
                }
            }
            return items;
        } catch (Exception e) {
            callback.onError(ApiError.plain(200, "待审核列表解析失败"));
            return null;
        }
    }
}
