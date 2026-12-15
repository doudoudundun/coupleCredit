package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 食物识别 API（server/src/routes/calorie.js、foodVisionService.js）。
 *
 * <p>两段式：{@link #analyzeImage}/{@link #analyzeText} 只产出草稿（不落库），
 * 用户确认后 {@link #record} 落库，服务端按 items 重算总量。
 *
 * <p>口径细节：
 * <ul>
 * <li>图片走 multipart/form-data（字段 image + 可选 note），文字走 JSON {text}；</li>
 * <li>文字输入在模型不可用时<b>不报错</b>，返回 degraded=true + 营养库候选，UI 必须显示「离线估算」；</li>
 * <li>图片输入不降级（无图可搜），模型调用失败会返回 502（VISION_CALL_FAILED / VISION_TIMEOUT）；</li>
 * <li>record 不要提交 totals——服务端按 items 重算，客户端汇总仅供展示。</li>
 * </ul>
 */
public final class FoodVisionApiClient {

    /** 定位可补试一次，随后才是本地抠图；每个阶段均有独立服务端超时。 */
    private static final int ANALYZE_TIMEOUT_MS = 240_000;
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final Gson GSON = new Gson();
    private static final Gson GSON_WITH_NULLS = new GsonBuilder().serializeNulls().create();

    private FoodVisionApiClient() {
    }

    public interface AnalyzeCallback {
        void onSuccess(FoodVisionModels.AnalysisResult result);

        void onError(ApiError error);
    }

    public interface RecordCallback {
        void onSuccess(int recordId, Double calories, FoodVisionModels.NutritionCoverage coverage);

        void onError(ApiError error);
    }

    public interface NutritionSearchCallback {
        void onSuccess(List<FoodVisionModels.NutritionOption> options);

        void onError(ApiError error);
    }

    /** 拍照/相册识别；jpeg 应为客户端预压缩后的字节（长边 1280、q85） */
    public static void analyzeImage(Context context, byte[] jpeg, String note, AnalyzeCallback callback) {
        if (jpeg == null || jpeg.length == 0) {
            if (callback != null) callback.onError(ApiError.plain(-1, "图片读取失败，请重试"));
            return;
        }
        if (jpeg.length > MAX_IMAGE_BYTES) {
            if (callback != null) callback.onError(ApiError.plain(413, "图片不能超过 5 MB"));
            return;
        }
        Map<String, String> fields = new LinkedHashMap<>();
        if (note != null && !note.trim().isEmpty()) {
            fields.put("note", note.trim());
        }
        ApiCallChannel.Multipart multipart = new ApiCallChannel.Multipart(
                jpeg, "image", "meal_" + System.currentTimeMillis() + ".jpg", "image/jpeg", fields);
        requestAnalyze(context, null, multipart, callback);
    }

    /** 纯文字/语音转写后识别 */
    public static void analyzeText(Context context, String text, AnalyzeCallback callback) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            if (callback != null) callback.onError(ApiError.plain(-1, "请输入要识别的食物"));
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("text", trimmed);
        requestAnalyze(context, body.toString(), null, callback);
    }

    private static void requestAnalyze(Context context, String bodyJson, ApiCallChannel.Multipart multipart,
            AnalyzeCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "POST", "/api/calorie/analyze", bodyJson, ANALYZE_TIMEOUT_MS, null, multipart,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        FoodVisionModels.AnalysisResult result = parseAnalysis(json, callback);
                        if (result != null) callback.onSuccess(result);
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

    /** 确认页保存：items 由服务端重算，返回 recordId 与权威热量 */
    public static void record(Context context, FoodVisionModels.RecordDraft draft, RecordCallback callback) {
        if (draft == null || draft.items.isEmpty()) {
            if (callback != null) callback.onError(ApiError.plain(-1, "请至少保留一项食物"));
            return;
        }
        JsonObject body = buildRecordBody(draft);
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "POST", "/api/calorie/record", body.toString(), ANALYZE_TIMEOUT_MS, null,
                new AuthApiClient.RawCallback() {
                    @Override public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
                            JsonObject data = root.has("data") && root.get("data").isJsonObject()
                                    ? root.getAsJsonObject("data") : null;
                            if (data == null) {
                                callback.onError(ApiError.plain(200, "保存响应缺少 data"));
                                return;
                            }
                            int recordId = data.has("recordId") && data.get("recordId").isJsonPrimitive()
                                    ? data.get("recordId").getAsInt() : 0;
                            callback.onSuccess(recordId, optionalDouble(data, "calories"),
                                    readOptional(data, "nutritionCoverage", FoodVisionModels.NutritionCoverage.class));
                        } catch (Exception e) {
                            callback.onError(ApiError.plain(200, "保存响应解析失败"));
                        }
                    }
                    @Override public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }
                    @Override public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    /** Kept separate from the HTTP call so the exact confirmation payload is testable. */
    static JsonObject buildRecordBody(FoodVisionModels.RecordDraft draft) {
        JsonObject body = new JsonObject();
        body.addProperty("mealType", draft.mealType == null ? "manual" : draft.mealType);
        body.addProperty("calorieSource", draft.calorieSource == null ? "auto" : draft.calorieSource);
        body.addProperty("title", draft.resolveTitle());
        if (draft.eatenAt != null && !draft.eatenAt.isEmpty()) {
            body.addProperty("eatenAt", draft.eatenAt);
        }
        if (draft.imageUrl != null && !draft.imageUrl.isEmpty()) {
            body.addProperty("imageUrl", draft.imageUrl);
        }
        JsonArray items = new JsonArray();
        for (FoodVisionModels.AnalysisItem item : draft.items) {
            if (item == null) continue;
            JsonObject node = new JsonObject();
            node.addProperty("itemId", item.ensureItemId());
            if (item.visual != null) node.add("visual", GSON.toJsonTree(item.visual));
            node.addProperty("name", item.label());
            node.addProperty("grams", (int) Math.round(item.grams));
            if (item.count != null) node.addProperty("count", item.count);
            if (item.unit != null && !item.unit.isEmpty()) node.addProperty("unit", item.unit);
            addNullable(node, "kcal", item.kcal == null ? null : (double) Math.round(item.kcal));
            addNullable(node, "protein", item.protein);
            addNullable(node, "fat", item.fat);
            addNullable(node, "carb", item.carb);
            if (item.foodId != null) node.addProperty("foodId", item.foodId);
            node.addProperty("estimated", item.estimated);
            addNullable(node, "confidence", item.confidence);
            if (item.components != null) node.add("components", GSON_WITH_NULLS.toJsonTree(item.components));
            if (item.componentCoverage != null) node.addProperty("componentCoverage", item.componentCoverage);
            if (item.componentWarning != null) node.addProperty("componentWarning", item.componentWarning);
            if (item.portion != null) node.add("portion", GSON_WITH_NULLS.toJsonTree(item.portion));
            if (item.nutritionSource != null) node.addProperty("nutritionSource", item.nutritionSource);
            if (item.nutritionSources != null) node.add("nutritionSources", GSON_WITH_NULLS.toJsonTree(item.nutritionSources));
            if (item.nutritionCoverage != null) node.add("nutritionCoverage", GSON_WITH_NULLS.toJsonTree(item.nutritionCoverage));
            if (item.nutritionWarnings != null) node.add("nutritionWarnings", GSON_WITH_NULLS.toJsonTree(item.nutritionWarnings));
            items.add(node);
        }
        body.add("items", items);

        return body;
    }

    /** 换食物：按名称搜营养库 */
    public static void searchNutrition(Context context, String query, NutritionSearchCallback callback) {
        String path = "/api/nutrition/search?q=" + ApiEncoding.query(query == null ? "" : query);
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "GET", path, null, null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        List<FoodVisionModels.NutritionOption> options = parseNutritionList(json, callback);
                        if (options != null) callback.onSuccess(options);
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

    // ===== 解析 =====

    static FoodVisionModels.AnalysisResult parseAnalysis(String json, AnalyzeCallback callback) {
        try {
            JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
            if (root.has("ok") && !root.get("ok").isJsonNull() && !root.get("ok").getAsBoolean()) {
                callback.onError(ApiError.parse(200, json));
                return null;
            }
            JsonObject data = root.has("data") && root.get("data").isJsonObject()
                    ? root.getAsJsonObject("data") : null;
            if (data == null) {
                callback.onError(ApiError.plain(200, "识别响应缺少 data"));
                return null;
            }
            FoodVisionModels.AnalysisResult result = new FoodVisionModels.AnalysisResult();
            result.source = optionalText(data, "source");
            result.degraded = data.has("degraded") && !data.get("degraded").isJsonNull()
                    && data.get("degraded").getAsBoolean();
            result.reason = optionalText(data, "reason");
            result.imageUrl = optionalText(data, "imageUrl");
            if (data.has("visual") && data.get("visual").isJsonObject()) {
                try {
                    result.visual = GSON.fromJson(data.get("visual"), FoodVisionModels.VisualSummary.class);
                } catch (RuntimeException malformedOptionalVisual) {
                    result.visual = null;
                }
            }
            result.items = readItems(data, "items");
            result.candidates = readItems(data, "candidates");
            result.totals = readOptional(data, "totals", FoodVisionModels.Totals.class);
            return result;
        } catch (Exception e) {
            callback.onError(ApiError.plain(200, "识别响应解析失败"));
            return null;
        }
    }

    private static List<FoodVisionModels.AnalysisItem> readItems(JsonObject data, String member) {
        List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
        if (!data.has(member) || !data.get(member).isJsonArray()) return items;
        for (JsonElement element : data.getAsJsonArray(member)) {
            if (!element.isJsonObject()) continue;
            FoodVisionModels.AnalysisItem item = readItem(element.getAsJsonObject());
            if (item != null) items.add(item);
        }
        return items;
    }

    static FoodVisionModels.AnalysisItem readItem(JsonObject node) {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        item.itemId = optionalText(node, "itemId");
        item.ensureItemId();
        if (node.has("visual") && node.get("visual").isJsonObject()) {
            try {
                item.visual = GSON.fromJson(node.get("visual"), FoodVisionModels.VisualInfo.class);
            } catch (RuntimeException malformedOptionalVisual) {
                item.visual = null;
            }
        }
        item.name = optionalText(node, "name");
        item.displayName = optionalText(node, "displayName");
        item.unit = optionalText(node, "unit");
        item.count = optionalDouble(node, "count");
        item.grams = optionalDouble(node, "grams") == null ? 0 : optionalDouble(node, "grams");
        item.unitBased = node.has("unitBased") && !node.get("unitBased").isJsonNull()
                && node.get("unitBased").getAsBoolean();
        item.confidence = optionalDouble(node, "confidence");
        item.foodId = optionalInt(node, "foodId");
        item.matched = node.has("matched") && !node.get("matched").isJsonNull()
                && node.get("matched").getAsBoolean();
        item.estimated = node.has("estimated") && !node.get("estimated").isJsonNull()
                && node.get("estimated").getAsBoolean();
        item.kcal = optionalDouble(node, "kcal");
        item.protein = optionalDouble(node, "protein");
        item.fat = optionalDouble(node, "fat");
        item.carb = optionalDouble(node, "carb");
        item.componentCoverage = optionalText(node, "componentCoverage");
        item.componentWarning = optionalText(node, "componentWarning");
        item.portion = readOptional(node, "portion", FoodVisionModels.Portion.class);
        item.nutritionSource = optionalText(node, "nutritionSource");
        item.nutritionSources = readOptional(node, "nutritionSources", FoodVisionModels.NutritionSources.class);
        item.nutritionCoverage = readOptional(node, "nutritionCoverage", FoodVisionModels.NutritionCoverage.class);
        if (node.has("components") && node.get("components").isJsonArray()) {
            try {
                item.components = GSON.fromJson(node.get("components"),
                        new TypeToken<List<FoodVisionModels.Component>>() { }.getType());
            } catch (RuntimeException malformedComponents) {
                item.components = null;
            }
        }
        if (node.has("nutritionWarnings") && node.get("nutritionWarnings").isJsonArray()) {
            try {
                item.nutritionWarnings = GSON.fromJson(node.get("nutritionWarnings"),
                        new TypeToken<List<String>>() { }.getType());
            } catch (RuntimeException malformedWarnings) {
                item.nutritionWarnings = null;
            }
        }
        item.rebase();
        return item;
    }

    static List<FoodVisionModels.NutritionOption> parseNutritionList(String json, NutritionSearchCallback callback) {
        try {
            JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
            if (root.has("ok") && !root.get("ok").isJsonNull() && !root.get("ok").getAsBoolean()) {
                callback.onError(ApiError.parse(200, json));
                return null;
            }
            JsonObject data = root.has("data") && root.get("data").isJsonObject()
                    ? root.getAsJsonObject("data") : null;
            if (data == null) {
                callback.onError(ApiError.plain(200, "营养库响应缺少 data"));
                return null;
            }
            List<FoodVisionModels.NutritionOption> options = new ArrayList<>();
            if (data.has("items") && data.get("items").isJsonArray()) {
                for (JsonElement element : data.getAsJsonArray("items")) {
                    if (!element.isJsonObject()) continue;
                    JsonObject node = element.getAsJsonObject();
                    FoodVisionModels.NutritionOption option = new FoodVisionModels.NutritionOption();
                    option.id = optionalInt(node, "id");
                    option.name = optionalText(node, "name");
                    option.unit = optionalText(node, "unit");
                    option.category = optionalText(node, "category");
                    option.caloriesPer100g = optionalDouble(node, "caloriesPer100g");
                    option.proteinPer100g = optionalDouble(node, "proteinPer100g");
                    option.fatPer100g = optionalDouble(node, "fatPer100g");
                    option.carbPer100g = optionalDouble(node, "carbPer100g");
                    option.gramsPerUnit = optionalDouble(node, "gramsPerUnit");
                    option.caloriesPerUnit = optionalDouble(node, "caloriesPerUnit");
                    option.source = optionalText(node, "source");
                    option.verified = node.has("verified") && !node.get("verified").isJsonNull()
                            && node.get("verified").getAsBoolean();
                    options.add(option);
                }
            }
            return options;
        } catch (Exception e) {
            callback.onError(ApiError.plain(200, "营养库响应解析失败"));
            return null;
        }
    }

    private static void addNullable(JsonObject node, String key, Double value) {
        if (value == null) {
            node.add(key, JsonNull.INSTANCE);
        } else {
            node.addProperty(key, value);
        }
    }

    private static <T> T readOptional(JsonObject node, String key, Class<T> type) {
        if (!node.has(key) || !node.get(key).isJsonObject()) return null;
        try {
            return GSON.fromJson(node.get(key), type);
        } catch (RuntimeException malformedOptional) {
            return null;
        }
    }

    static String optionalText(JsonObject object, String member) {
        if (object == null || !object.has(member) || object.get(member).isJsonNull()) return null;
        JsonElement element = object.get(member);
        return element.isJsonPrimitive() ? element.getAsString() : null;
    }

    static Double optionalDouble(JsonObject object, String member) {
        if (object == null || !object.has(member) || object.get(member).isJsonNull()) return null;
        JsonElement element = object.get(member);
        if (!element.isJsonPrimitive()) return null;
        try {
            return element.getAsDouble();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Integer optionalInt(JsonObject object, String member) {
        Double value = optionalDouble(object, member);
        return value == null ? null : (int) Math.round(value);
    }
}
