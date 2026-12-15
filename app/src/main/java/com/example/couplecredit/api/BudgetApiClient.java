package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 预算 API（server/src/routes/budgets.js）。
 *
 * <p>口径：
 * <ul>
 * <li>GET /api/budgets?year&month 返回「有效预算」——关系行优先于私人行，同范围取最新；
 * total/categories 的 amount 为元，used 为整数分；</li>
 * <li>PUT 只回 {@code {saved:true}}，没有权威金额，因此保存后必须重新 GET，
 * 不能把本地输入当作保存结果（清空自己的设置可能露出另一条有效预算）；</li>
 * <li>amount 传 null/0 = 删除该条预算，不是「0 元预算」；categories 会逐个校验
 * 是否为当前范围的可写支出分类，历史字符串分类账单不计入任何分类预算。</li>
 * </ul>
 */
public final class BudgetApiClient {

    private BudgetApiClient() {
    }

    public interface BudgetCallback {
        void onSuccess(FinanceModels.BudgetSnapshot snapshot);

        void onError(ApiError error);
    }

    /** 某月预算总览 */
    public static void get(Context context, int year, int month, BudgetCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "GET", "/api/budgets?year=" + year + "&month=" + month, null, null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        FinanceModels.BudgetSnapshot snapshot = parseSnapshot(json, year, month, callback);
                        if (snapshot != null) callback.onSuccess(snapshot);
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
     * 保存预算：只提交本页可见范围的完整意图。
     *
     * @param totalFen 总预算（分）；null = 清空总预算
     * @param categoryAmounts categoryId → 分；值为 null 表示清空该分类预算
     */
    public static void save(Context context, int year, int month, Long totalFen,
                            List<CategoryAmount> categoryAmounts, BudgetCallback callback) {
        JsonObject body = new JsonObject();
        // 服务端要求 number 类型；用 BigDecimal 输出，避免 double 让 12.30 变成 12.299999
        if (totalFen == null) {
            body.add("total", com.google.gson.JsonNull.INSTANCE);
        } else {
            body.addProperty("total", BudgetMath.toYuan(totalFen));
        }
        JsonArray categories = new JsonArray();
        if (categoryAmounts != null) {
            for (CategoryAmount entry : categoryAmounts) {
                if (entry == null || entry.categoryId == null) continue;
                JsonObject item = new JsonObject();
                item.addProperty("categoryId", entry.categoryId);
                if (entry.fen == null) {
                    item.add("amount", com.google.gson.JsonNull.INSTANCE);
                } else {
                    item.addProperty("amount", BudgetMath.toYuan(entry.fen));
                }
                categories.add(item);
            }
        }
        body.add("categories", categories);

        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "PUT", "/api/budgets?year=" + year + "&month=" + month, body.toString(), null,
                new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        // PUT 只回 saved:true；必须以重新读取的权威结果为准
                        get(context, year, month, callback);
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

    /** 单个分类的预算提交项 */
    public static final class CategoryAmount {
        public final String categoryId;
        /** null = 清空该分类预算 */
        public final Long fen;

        public CategoryAmount(String categoryId, Long fen) {
            this.categoryId = categoryId;
            this.fen = fen;
        }
    }

    // ===== 解析 =====

    static FinanceModels.BudgetSnapshot parseSnapshot(String json, int year, int month, BudgetCallback callback) {
        try {
            JsonObject body = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
            if (body.has("ok") && !body.get("ok").isJsonNull() && !body.get("ok").getAsBoolean()) {
                callback.onError(ApiError.parse(200, json));
                return null;
            }
            JsonObject data = body.has("data") && body.get("data").isJsonObject()
                    ? body.getAsJsonObject("data") : null;
            if (data == null) {
                callback.onError(ApiError.plain(200, "预算响应缺少 data"));
                return null;
            }
            FinanceModels.BudgetLine total = data.has("total") && data.get("total").isJsonObject()
                    ? readLine(data.getAsJsonObject("total")) : null;
            List<FinanceModels.BudgetLine> categories = new ArrayList<>();
            if (data.has("categories") && data.get("categories").isJsonArray()) {
                for (JsonElement element : data.getAsJsonArray("categories")) {
                    if (!element.isJsonObject()) continue;
                    FinanceModels.BudgetLine line = readLine(element.getAsJsonObject());
                    if (line != null) categories.add(line);
                }
            }
            Long relationshipId = null;
            if (data.has("relationshipId") && data.get("relationshipId").isJsonPrimitive()
                    && !data.get("relationshipId").isJsonNull()) {
                try {
                    relationshipId = data.get("relationshipId").getAsLong();
                } catch (NumberFormatException ignored) {
                }
            }
            return new FinanceModels.BudgetSnapshot(year, month, relationshipId, total, categories);
        } catch (Exception e) {
            callback.onError(ApiError.plain(200, "预算响应解析失败"));
            return null;
        }
    }

    private static FinanceModels.BudgetLine readLine(JsonObject object) {
        FinanceModels.Icon icon = null;
        if (object.has("icon") && object.get("icon").isJsonObject()) {
            JsonObject raw = object.getAsJsonObject("icon");
            icon = new FinanceModels.Icon(CategoryApiClient.optionalText(raw, "type"),
                    CategoryApiClient.optionalText(raw, "value"));
        }
        BigDecimal amount = object.has("amount") && object.get("amount").isJsonPrimitive()
                ? object.get("amount").getAsBigDecimal() : BigDecimal.ZERO;
        long used = object.has("used") && object.get("used").isJsonPrimitive()
                ? object.get("used").getAsLong() : 0L;
        return new FinanceModels.BudgetLine(
                CategoryApiClient.optionalText(object, "categoryId"),
                CategoryApiClient.optionalText(object, "name"),
                icon,
                amount.doubleValue(),
                used);
    }
}
