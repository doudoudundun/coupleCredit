package com.example.couplecredit.api;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.example.couplecredit.BuildConfig;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public class AuthApiClient {
    private static final String TAG = "AuthApiClient";
    private static final SessionRefreshCoordinator TOKEN_REFRESH = new SessionRefreshCoordinator();
    public static final Gson GSON = new Gson();
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 8000;
    // access token 剩余有效期不足 2 分钟时主动续期（服务端默认签发 15 分钟）
    private static final long PROACTIVE_REFRESH_WINDOW_MS = 120_000L;
    private static final AtomicInteger API_THREAD_COUNTER = new AtomicInteger(1);
    private static final ExecutorService API_EXECUTOR = Executors.newFixedThreadPool(6, runnable -> {
        Thread thread = new Thread(runnable, "CoupleCredit-Api-" + API_THREAD_COUNTER.getAndIncrement());
        thread.setDaemon(true);
        return thread;
    });
    private static volatile Handler mainHandler;

    private static Handler mainHandler() {
        Handler handler = mainHandler;
        if (handler == null) {
            handler = new Handler(Looper.getMainLooper());
            mainHandler = handler;
        }
        return handler;
    }

    public interface Callback {
        void onSuccess(AuthApiModels.AuthResponse response);
        void onError(String message);
    }

    public interface BillCallback {
        void onSuccess(AuthApiModels.BillResponse response);
        void onError(String message);
    }

    public interface BillDetailedCallback {
        void onSuccess(AuthApiModels.BillResponse response);
        void onError(ApiError error);
    }

    public interface BillsQueryCallback {
        void onSuccess(AuthApiModels.BillsQueryResponse response);
        void onError(String message);
    }

    public interface CsvExportCallback {
        void onSuccess(String csvContent);
        void onError(String message);
    }


    public interface InventoryListCallback {
        void onSuccess(AuthApiModels.InventoryListResponse response);
        void onError(String message);
    }

    public interface BeadInventoryListCallback {
        void onSuccess(AuthApiModels.BeadInventoryListResponse response);
        void onError(String message);
    }

    public interface BeadSettingsCallback {
        void onSuccess(AuthApiModels.BeadSettingsResponse response);
        void onError(String message);
    }

    public interface BeadBlueprintListCallback {
        void onSuccess(AuthApiModels.BeadBlueprintListResponse response);
        void onError(String message);
    }

    public interface BeadBlueprintDetailCallback {
        void onSuccess(AuthApiModels.BeadBlueprintResponse response);
        void onError(String message);
    }

    public interface BeadBlueprintCreateCallback {
        void onSuccess(AuthApiModels.BeadBlueprintCreateResponse response);
        void onError(String message);
    }

    public interface BeadRecognizeColorsCallback {
        void onSuccess(AuthApiModels.BeadRecognizeColorsResponse response);
        void onError(String message);
    }

    public interface BuildBeadBlueprintCallback {
        void onSuccess(AuthApiModels.BuildBeadBlueprintResponse response);
        void onError(String message);
    }

    public interface DeleteBillCallback {
        void onSuccess();
        void onError(String message);
    }

    public interface BeadMutationCallback {
        void onSuccess();
        void onError(String message);
    }

    public interface UpdateBillCallback {
        void onSuccess();
        void onError(String message);
    }

    public interface MutationCallback {
        void onSuccess();
        void onError(String message);
    }

    public interface InventoryMutationCallback extends MutationCallback {
    }

    public interface ImageUploadCallback {
        void onSuccess(String imageUrl);
        void onError(String message);
    }

    public interface GenerateImageCallback {
        void onSuccess(String imageUrl);
        void onError(String message);
    }

    public interface CoupleInfoCallback {
        void onCoupleFound(int partnerId, String partnerName, String partnerNickname, String partnerAvatarUrl, int relationshipId);
        void onNoCoupleFound();
        void onError(String message);
    }

    public interface RecipeListCallback {
        void onSuccess(AuthApiModels.RecipeListResponse response);
        void onError(String message);
    }

    public interface RecipeDetailCallback {
        void onSuccess(AuthApiModels.RecipeDetailResponse response);
        void onError(String message);
    }

    public interface RecipeMutationCallback extends MutationCallback {
    }

    public interface CookCallback {
        void onSuccess(AuthApiModels.CookResponse response);
        void onError(String message);
    }

    public interface RecipeRecommendCallback {
        void onSuccess(AuthApiModels.RecipeRecommendResponse response);
        void onError(String message);
    }

    public interface SimpleCallback {
        void onSuccess();
        void onError(String message);
    }

    public interface SecurityCheckCallback {
        void onResult(boolean pass, boolean degraded, String message);
        void onError(String message);
    }

    public interface AvatarStatusCallback {
        void onLoaded(String avatarStatus, boolean shouldNotify);
        void onError(String message);
    }

    public interface AvatarUpdateCallback {
        void onSuccess(String avatarStatus, String message);
        void onError(String message);
    }

    public interface RecipeCategoryListCallback {
        void onSuccess(AuthApiModels.RecipeCategoryListResponse response);
        void onError(String message);
    }

    public interface SharedPlanListCallback {
        void onSuccess(AuthApiModels.SharedPlanListResponse response);
        void onError(String message);
    }

    public interface SharedPlanMutationCallback extends MutationCallback {
    }

    public interface TodoListCallback {
        void onSuccess(AuthApiModels.TodoListResponse response);
        void onError(String message);
    }

    public interface RestaurantListCallback {
        void onSuccess(AuthApiModels.RestaurantListResponse response);
        void onError(String message);
    }

    public interface RestaurantMutationCallback extends MutationCallback {
    }

    public interface CalorieSummaryCallback {
        void onSuccess(AuthApiModels.CalorieSummaryResponse response);
        void onError(String message);
    }

    public interface CalorieGoalCallback {
        void onSuccess(AuthApiModels.CalorieGoalResponse response);
        void onError(String message);
    }

    public interface NutritionCallback {
        void onSuccess(AuthApiModels.NutritionResponse response);
        void onError(String message);
    }

    public interface NutritionSearchCallback {
        void onSuccess(AuthApiModels.NutritionSearchResponse response);
        void onError(String message);
    }

    public interface CalorieMutationCallback extends MutationCallback {
    }

    // Asset callbacks
    public interface AssetListCallback {
        void onSuccess(AuthApiModels.AssetListResponse response);
        void onError(String message);
    }

    public interface AssetStatsCallback {
        void onSuccess(AuthApiModels.AssetStatsResponse response);
        void onError(String message);
    }

    public interface AssetCategoryListCallback {
        void onSuccess(AuthApiModels.AssetCategoryListResponse response);
        void onError(String message);
    }

    public interface AssetMutationCallback {
        void onSuccess(AuthApiModels.AssetMutationResponse response);
        void onError(String message);
    }

    public interface AssetDetailCallback {
        void onSuccess(AuthApiModels.AssetItemData asset);
        void onError(String message);
    }

    public interface RemoveBgCallback {
        void onSuccess(AuthApiModels.RemoveBgResponse response);
        void onError(String message);
    }

    // Password account (账号保险箱) callbacks
    public interface PasswordAccountListCallback {
        void onSuccess(AuthApiModels.PasswordAccountListResponse response);
        void onError(String message);
    }

    public interface PasswordAccountDetailCallback {
        void onSuccess(AuthApiModels.PasswordAccountItemData account);
        void onError(String message);
    }

    public interface PasswordAccountCategoryListCallback {
        void onSuccess(AuthApiModels.PasswordAccountCategoryListResponse response);
        void onError(String message);
    }

    public interface PasswordAccountMutationCallback {
        void onSuccess(AuthApiModels.PasswordAccountMutationResponse response);
        void onError(String message);
    }

    // AssetStatusCallback and AssetDeleteCallback replaced by SimpleCallback

    // 包级可见：同包的新 API 客户端（如 SpaceApiClient）复用同一套带 JWT 续期的请求通道
    interface RawCallback {
        void onSuccess(String json);
        void onError(String message);

        /**
         * 结构化错误分发：新代码覆写此方法按 code 分支处理；
         * 旧实现保持不动，自动回落到与历史一致的错误文案。
         */
        default void onError(ApiError error) {
            onError(error.legacyMessage());
        }
    }

    /**
     * 后台解析回调：在 API_EXECUTOR 工作线程完成 JSON 反序列化，
     * 返回主线程派发的 Runnable（仅在主线程会话/空间二次核对通过后执行）。
     */
    interface ParsedRawCallback extends RawCallback {
        Runnable parseInBackground(String json);

        @Override
        default void onSuccess(String json) {
            Runnable delivery = parseInBackground(json);
            if (delivery != null) {
                delivery.run();
            }
        }
    }

    private static <T> RawCallback backgroundJson(
            final String operation,
            final Class<T> responseClass,
            final Predicate<T> isOk,
            final Function<T, AuthApiModels.ErrorBody> errorExtractor,
            final Consumer<T> onSuccess,
            final Consumer<String> onError) {
        return new ParsedRawCallback() {
            @Override
            public Runnable parseInBackground(String json) {
                if (onSuccess == null && onError == null) return null;
                try {
                    T response = GSON.fromJson(normalizeJsonPayload(json), responseClass);
                    if (response != null && isOk.test(response)) {
                        return onSuccess != null ? () -> onSuccess.accept(response) : null;
                    }
                    String errMsg = extractError(response != null && errorExtractor != null
                            ? errorExtractor.apply(response) : null, json);
                    return onError != null ? () -> onError.accept(errMsg) : null;
                } catch (Exception e) {
                    Log.e(TAG, operation + "响应解析失败", e);
                    String parseErr = buildParseError(operation, json);
                    return onError != null ? () -> onError.accept(parseErr) : null;
                }
            }

            @Override
            public void onError(String message) {
                if (onError != null) onError.accept(message);
            }
        };
    }

    private static class RequestResult {
        final boolean success;
        final String text;
        final int statusCode;

        RequestResult(boolean success, String text, int statusCode) {
            this.success = success;
            this.text = text;
            this.statusCode = statusCode;
        }
    }

    public static void register(Context context, String username, String email, String password, String inviteCode, Callback callback) {
        doRequest(context, "POST", "/api/auth/register",
                GSON.toJson(new AuthApiModels.RegisterRequest(username, email, password, inviteCode)),
                backgroundJson("注册", AuthApiModels.AuthResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void login(Context context, String username, String password, Callback callback) {
        doRequest(context, "POST", "/api/auth/login",
                GSON.toJson(new AuthApiModels.LoginRequest(username, password)),
                backgroundJson("登录", AuthApiModels.AuthResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createBill(Context context, int userId, String billOwner, String title, String type, double amount, String date, String time, int incomeType, BillCallback callback) {
        createBill(context, userId, billOwner, null, title, type, amount, date, time, incomeType, callback);
    }

    public static void createBill(Context context, int userId, String billOwner, Integer sharedPlanId, String title, String type, double amount, String date, String time, int incomeType, BillCallback callback) {
        createBill(context, userId, billOwner, sharedPlanId, title, type, amount, date, time, incomeType, null, null, callback);
    }

    /** photos/receipts：账单图片地址列表（/uploads/... 相对路径或 https 绝对地址），null = 不传 */
    public static void createBill(Context context, int userId, String billOwner, Integer sharedPlanId, String title, String type, double amount, String date, String time, int incomeType, List<String> photos, List<String> receipts, BillCallback callback) {
        AuthApiModels.CreateBillRequest request = new AuthApiModels.CreateBillRequest(
                userId, billOwner, sharedPlanId, title, type, amount, date, time, incomeType, photos, receipts);
        createBillWithKey(context, request, new BillDetailedCallback() {
            @Override
            public void onSuccess(AuthApiModels.BillResponse response) {
                if (callback != null) callback.onSuccess(response);
            }

            @Override
            public void onError(ApiError error) {
                if (callback != null) callback.onError(error != null ? error.legacyMessage() : ApiError.DEFAULT_ERROR);
            }
        });
    }

    /** 携带幂等键的账单创建（返回结构化 ApiError，供离线队列识别可重试弱网异常）。 */
    public static void createBillWithKey(Context context, AuthApiModels.CreateBillRequest request, BillDetailedCallback callback) {
        if (request == null) {
            if (callback != null) callback.onError(ApiError.plain(400, "账单数据为空"));
            return;
        }
        if (request.categoryId == null) {
            request.categoryId = BillCategoryCatalog.categoryIdFor(context, request.incomeType, request.type);
        }
        if (request.idempotencyKey == null || request.idempotencyKey.trim().isEmpty()) {
            request.idempotencyKey = "bill-" + java.util.UUID.randomUUID().toString().replace("-", "");
        }
        doRequest(context, "POST", "/api/bills",
                GSON.toJson(request),
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            AuthApiModels.BillResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.BillResponse.class);
                            if (response != null && response.ok) {
                                return () -> callback.onSuccess(response);
                            }
                            String msg = response != null && response.error != null && response.error.message != null
                                    ? response.error.message : "账单保存失败";
                            ApiError parsed = ApiError.parse(400, json);
                            ApiError finalErr = parsed.message != null ? parsed : ApiError.plain(400, msg);
                            return () -> callback.onError(finalErr);
                        } catch (Exception e) {
                            Log.e(TAG, "账单响应解析失败", e);
                            return () -> callback.onError(ApiError.plain(200, "账单响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.transport(message));
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (callback != null) callback.onError(error != null ? error : ApiError.transport(ApiError.DEFAULT_ERROR));
                    }
                });
    }

    public static void queryBills(Context context, int userId, int year, int month, BillsQueryCallback callback) {
        doRequest(context, "GET", "/api/bills?userId=" + userId + "&year=" + year + "&month=" + month,
                null,
                backgroundJson("账单查询", AuthApiModels.BillsQueryResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void searchBills(Context context, String query, int limit, BillsQueryCallback callback) {
        String encoded = ApiEncoding.query(query != null ? query.trim() : "");
        int clampedLimit = Math.max(1, Math.min(100, limit));
        doRequest(context, "GET", "/api/bills/search?q=" + encoded + "&limit=" + clampedLimit,
                null,
                backgroundJson("账单搜索", AuthApiModels.BillsQueryResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void exportBillsCsv(Context context, int year, int month, CsvExportCallback callback) {
        doRequest(context, "GET", "/api/bills/export?year=" + year + "&month=" + month,
                null,
                new RawCallback() {
                    @Override
                    public void onSuccess(String body) {
                        if (callback == null) return;
                        if (body == null || body.trim().isEmpty()) {
                            callback.onError("导出内容为空");
                            return;
                        }
                        if (body.trim().startsWith("{")) {
                            callback.onError(extractError(null, body));
                            return;
                        }
                        callback.onSuccess(body);
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void queryInventory(Context context, int userId, InventoryListCallback callback) {
        doRequest(context, "GET", "/api/inventory?userId=" + userId,
                null,
                inventoryListCallback("物资列表查询", callback));
    }

    public static void queryLowStockInventory(Context context, int userId, InventoryListCallback callback) {
        doRequest(context, "GET", "/api/inventory/low-stock?userId=" + userId,
                null,
                inventoryListCallback("告急物资查询", callback));
    }

    public static void queryBeadInventory(Context context, int userId, BeadInventoryListCallback callback) {
        doRequest(context, "GET", "/api/beads/inventory?userId=" + userId,
                null,
                beadInventoryListCallback("串珠库存查询", callback));
    }

    public static void queryBeadSettings(Context context, int userId, BeadSettingsCallback callback) {
        doRequest(context, "GET", "/api/beads/settings?userId=" + userId,
                null,
                beadSettingsCallback("串珠设置查询", callback));
    }

    public static void updateBeadInventory(Context context, String colorCode, AuthApiModels.UpdateBeadInventoryRequest request, BeadMutationCallback callback) {
        doRequest(context, "PUT", "/api/beads/inventory/" + colorCode,
                GSON.toJson(request),
                beadMutationCallback("更新串珠库存", callback));
    }

    @Deprecated
    public static void updateBeadInventory(Context context, String colorCode, AuthApiModels.BeadInventoryUpdateRequest request, BeadMutationCallback callback) {
        updateBeadInventory(context, colorCode, (AuthApiModels.UpdateBeadInventoryRequest) request, callback);
    }

    public static void updateBeadSettings(Context context, AuthApiModels.BeadSettingsUpdateRequest request, BeadMutationCallback callback) {
        doRequest(context, "PUT", "/api/beads/settings",
                GSON.toJson(request),
                beadMutationCallback("更新串珠设置", callback));
    }

    public static void consumeBeadInventory(Context context, String colorCode, int userId, int consumeAmount, BeadMutationCallback callback) {
        doRequest(context, "POST", "/api/beads/inventory/" + colorCode + "/consume",
                GSON.toJson(new AuthApiModels.BeadInventoryAmountRequest(userId, consumeAmount, null)),
                beadMutationCallback("消耗串珠库存", callback));
    }

    public static void replenishBeadInventory(Context context, String colorCode, int userId, int addAmount, BeadMutationCallback callback) {
        doRequest(context, "POST", "/api/beads/inventory/" + colorCode + "/replenish",
                GSON.toJson(new AuthApiModels.BeadInventoryAmountRequest(userId, null, addAmount)),
                beadMutationCallback("补充串珠库存", callback));
    }

    public static void queryBeadBlueprints(Context context, int userId, BeadBlueprintListCallback callback) {
        doRequest(context, "GET", "/api/beads/blueprints?userId=" + userId,
                null,
                beadBlueprintListCallback("串珠图纸列表查询", callback));
    }

    public static void getBeadBlueprintDetail(Context context, int blueprintId, int userId, BeadBlueprintDetailCallback callback) {
        doRequest(context, "GET", "/api/beads/blueprints/" + blueprintId + "?userId=" + userId,
                null,
                beadBlueprintDetailCallback("串珠图纸详情查询", callback));
    }

    public static void createBeadBlueprint(Context context, AuthApiModels.CreateBeadBlueprintRequest request, BeadBlueprintCreateCallback callback) {
        doRequest(context, "POST", "/api/beads/blueprints",
                GSON.toJson(request),
                beadBlueprintCreateCallback("创建串珠图纸", callback));
    }

    public static void updateBeadBlueprint(Context context, int blueprintId, AuthApiModels.UpdateBeadBlueprintRequest request, BeadMutationCallback callback) {
        doRequest(context, "PUT", "/api/beads/blueprints/" + blueprintId,
                GSON.toJson(request),
                beadMutationCallback("更新串珠图纸", callback));
    }

    public static void deleteBeadBlueprint(Context context, int blueprintId, int userId, BeadMutationCallback callback) {
        doRequest(context, "DELETE", "/api/beads/blueprints/" + blueprintId + "?userId=" + userId,
                null,
                beadMutationCallback("删除串珠图纸", callback));
    }

    public static void buildBeadBlueprint(Context context, int blueprintId, int userId, Integer count, BuildBeadBlueprintCallback callback) {
        doRequest(context, "POST", "/api/beads/blueprints/" + blueprintId + "/build",
                GSON.toJson(new AuthApiModels.BuildBeadBlueprintRequest(userId, count)),
                buildBeadBlueprintCallback("记录串珠制作", callback));
    }

    public static void batchDeductInventory(Context context, int userId, List<AuthApiModels.BatchDeductItem> items, BeadMutationCallback callback) {
        doRequest(context, "POST", "/api/beads/inventory/batch-deduct",
                GSON.toJson(new AuthApiModels.BatchDeductRequest(userId, items)),
                beadMutationCallback("批量扣减库存", callback));
    }

    public interface AiAnalyzeCallback {
        void onSuccess(AuthApiModels.AiAnalyzeResponse response);
        void onError(String error);
    }

    public static void analyzeAiChat(Context context, int userId, List<AuthApiModels.AiChatMessage> messages, AiAnalyzeCallback callback) {
        doRequest(context, "POST", "/api/ai-chat/analyze",
                GSON.toJson(new AuthApiModels.AiAnalyzeRequest(userId, messages)),
                30000, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback != null) {
                    try {
                        AuthApiModels.AiAnalyzeResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.AiAnalyzeResponse.class);
                        if (response != null && response.ok) callback.onSuccess(response);
                        else callback.onError(extractError(response != null ? response.error : null, json));
                    } catch (Exception e) {
                        callback.onError("解析失败");
                    }
                }
            }
            @Override public void onError(String message) { if (callback != null) callback.onError(message); }
        });
    }

    public static void confirmAiExtraction(Context context, int extractionId, int userId, Map<String, Object> overrides, ConfirmCallback callback) {
        String path = "/api/ai-chat/extractions/" + extractionId + "/confirm";
        doRequest(context, "POST", path, GSON.toJson(new AuthApiModels.AiExtractionActionRequest(userId, overrides)),
                new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback != null) {
                    try {
                        AuthApiModels.AiExtractionActionResponse resp = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.AiExtractionActionResponse.class);
                        if (resp != null && resp.ok) callback.onSuccess(resp);
                        else callback.onError(resp != null && resp.error != null ? resp.error.message : "确认失败");
                    } catch (Exception e) { callback.onError("解析失败"); }
                }
            }
            @Override public void onError(String message) { if (callback != null) callback.onError(message); }
        });
    }

    public static void dismissAiExtraction(Context context, int extractionId, int userId, ConfirmCallback callback) {
        doRequest(context, "POST", "/api/ai-chat/extractions/" + extractionId + "/dismiss",
                GSON.toJson(new AuthApiModels.AiExtractionActionRequest(userId)),
                new RawCallback() {
            @Override public void onSuccess(String json) { if (callback != null) callback.onSuccess(null); }
            @Override public void onError(String message) { if (callback != null) callback.onError(message); }
        });
    }

    public interface ConfirmCallback {
        void onSuccess(AuthApiModels.AiExtractionActionResponse response);
        void onError(String error);
    }

    private static final int AI_REQUEST_TIMEOUT_MS = 120000;

    public static void recognizeBeadColors(Context context, String imageUrl, BeadRecognizeColorsCallback callback) {
        doRequest(context, "POST", "/api/beads/recognize-colors",
                GSON.toJson(new AuthApiModels.BeadRecognizeColorsRequest(imageUrl)),
                AI_REQUEST_TIMEOUT_MS,
                new RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback != null) {
                            try {
                                AuthApiModels.BeadRecognizeColorsResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.BeadRecognizeColorsResponse.class);
                                if (response != null && response.ok) {
                                    callback.onSuccess(response);
                                } else {
                                    callback.onError(extractError(response != null ? response.error : null, json));
                                }
                            } catch (Exception e) {
                                Log.e(TAG, "AI识图响应解析失败", e);
                                callback.onError(buildParseError("AI识图", json));
                            }
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public interface BeadConvertCallback {
        void onSuccess(AuthApiModels.BeadConvertResponse response);
        void onError(String error);
    }

    public static void convertToBeadImage(Context context, String imageUrl, Integer cols, BeadConvertCallback callback) {
        convertToBeadImage(context, imageUrl, cols, null, null, null, callback);
    }

    public static void convertToBeadImage(Context context, String imageUrl, Integer cols, Integer rows, Integer matchThreshold, Integer smoothExtra, BeadConvertCallback callback) {
        doRequest(context, "POST", "/api/beads/convert-to-bead",
                GSON.toJson(new AuthApiModels.BeadConvertRequest(imageUrl, cols, rows, null, false, matchThreshold, smoothExtra)),
                AI_REQUEST_TIMEOUT_MS,
                new RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback != null) {
                            try {
                                AuthApiModels.BeadConvertResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.BeadConvertResponse.class);
                                if (response != null && response.ok) {
                                    callback.onSuccess(response);
                                } else {
                                    callback.onError(extractError(response != null ? response.error : null, json));
                                }
                            } catch (Exception e) {
                                Log.e(TAG, "转拼豆响应解析失败", e);
                                callback.onError(buildParseError("转拼豆", json));
                            }
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void createInventory(Context context, AuthApiModels.CreateInventoryRequest request, InventoryMutationCallback callback) {
        doRequest(context, "POST", "/api/inventory",
                GSON.toJson(request),
                simpleMutationCallback("新增物资", callback));
    }

    public static void updateInventory(Context context, int inventoryId, AuthApiModels.UpdateInventoryRequest request, InventoryMutationCallback callback) {
        doRequest(context, "PUT", "/api/inventory/" + inventoryId,
                GSON.toJson(request),
                simpleMutationCallback("更新物资", callback));
    }

    public static void consumeInventory(Context context, int inventoryId, int userId, double consumeAmount, InventoryMutationCallback callback) {
        doRequest(context, "POST", "/api/inventory/" + inventoryId + "/consume",
                GSON.toJson(new AuthApiModels.InventoryAmountRequest(userId, consumeAmount, 0)),
                simpleMutationCallback("消耗物资", callback));
    }

    public static void replenishInventory(Context context, int inventoryId, int userId, double addAmount, InventoryMutationCallback callback) {
        doRequest(context, "POST", "/api/inventory/" + inventoryId + "/replenish",
                GSON.toJson(new AuthApiModels.InventoryAmountRequest(userId, 0, addAmount)),
                simpleMutationCallback("补货", callback));
    }

    public static void deleteInventory(Context context, int inventoryId, int userId, InventoryMutationCallback callback) {
        doRequest(context, "DELETE", "/api/inventory/" + inventoryId + "?userId=" + userId,
                null,
                simpleMutationCallback("删除物资", callback));
    }

    public static void queryCoupleInfo(Context context, int userId, CoupleInfoCallback callback) {
        doRequest(context, "GET", "/api/auth/couple-info?userId=" + userId,
                null,
                new RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                            if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                                com.google.gson.JsonObject data = obj.getAsJsonObject("data");
                                boolean hasCouple = data.has("hasCouple") && data.get("hasCouple").getAsBoolean();
                                if (hasCouple) {
                                    int partnerId = data.get("partnerId").getAsInt();
                                    String partnerName = data.get("partnerName").getAsString();
                                    String partnerNickname = data.has("partnerNickname") && !data.get("partnerNickname").isJsonNull() ? data.get("partnerNickname").getAsString() : null;
                                    String partnerAvatarUrl = data.has("partnerAvatarUrl") && !data.get("partnerAvatarUrl").isJsonNull() ? data.get("partnerAvatarUrl").getAsString() : null;
                                    int relationshipId = data.get("relationshipId").getAsInt();
                                    callback.onCoupleFound(partnerId, partnerName, partnerNickname, partnerAvatarUrl, relationshipId);
                                } else {
                                    callback.onNoCoupleFound();
                                }
                            } else {
                                callback.onError(extractError(null, json));
                            }
                        } catch (Exception e) {
                            Log.e(TAG, "couple-info 响应解析失败", e);
                            callback.onError("情侣信息查询失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void uploadImage(Context context, InputStream imageStream, String fileName, ImageUploadCallback callback) {
        uploadImage(context, imageStream, fileName, "image/jpeg", callback);
    }

    public static void uploadImage(Context context, InputStream imageStream, String fileName, String mime, ImageUploadCallback callback) {
        if (!"image/jpeg".equals(mime) && !"image/png".equals(mime)) {
            if (callback != null) callback.onError("不支持的图片格式");
            return;
        }
        final Context appContext = context.getApplicationContext();
        API_EXECUTOR.execute(() -> {
            String uploadedUrl = null;
            String errorMsg = null;
            try (InputStream source = imageStream; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = source.read(buffer)) != -1) {
                    if (bytes.size() + read > 5 * 1024 * 1024) {
                        errorMsg = "图片不能超过 5 MB";
                        break;
                    }
                    bytes.write(buffer, 0, read);
                }
                if (errorMsg == null) {
                    byte[] payload = bytes.toByteArray();
                    SessionRefreshCoordinator.Session session = UserInfoManager.authSession(appContext);
                    // 上传前同样主动续期临期 token，避免大图传输先白跑一轮 401
                    if (session.refreshToken != null && SessionExpiry.expiresWithin(session.accessToken,
                            System.currentTimeMillis(), PROACTIVE_REFRESH_WINDOW_MS)) {
                        refreshSession(appContext, session);
                        session = UserInfoManager.authSession(appContext);
                    }
                    RequestResult result = uploadImageOnce(payload, fileName, mime, session);
                    if (result.statusCode == 401) {
                        SessionRefreshCoordinator.Result refresh = refreshSession(appContext, session);
                        result = refresh.state == SessionRefreshCoordinator.State.READY
                                ? uploadImageOnce(payload, fileName, mime, refresh.session) : refreshFailure(refresh.state);
                    }
                    if (result.success) {
                        try {
                            String json = normalizeJsonPayload(result.text);
                            JsonObject obj = GSON.fromJson(json, JsonObject.class);
                            String imageUrl = obj != null && obj.has("data") && obj.get("data").isJsonObject()
                                    && obj.getAsJsonObject("data").has("imageUrl")
                                    && !obj.getAsJsonObject("data").get("imageUrl").isJsonNull()
                                    ? obj.getAsJsonObject("data").get("imageUrl").getAsString() : null;
                            if (imageUrl != null) {
                                uploadedUrl = imageUrl;
                            } else {
                                errorMsg = "上传响应解析失败";
                            }
                        } catch (Exception e) {
                            errorMsg = "上传响应解析失败";
                        }
                    } else {
                        errorMsg = normalizeErrorMessage(result.text);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "图片上传失败", e);
                errorMsg = "图片上传失败，请重试";
            }

            if (callback == null) return;
            final String finalUrl = uploadedUrl;
            final String finalError = errorMsg != null ? errorMsg : "上传响应解析失败";
            mainHandler().post(() -> {
                if (finalUrl != null) {
                    callback.onSuccess(finalUrl);
                } else {
                    callback.onError(finalError);
                }
            });
        });
    }

    private static RequestResult uploadImageOnce(byte[] image, String fileName, String mime, SessionRefreshCoordinator.Session session) {
        HttpURLConnection connection = null;
        try {
            String boundary = "----UploadBoundary" + java.util.UUID.randomUUID();
            connection = (HttpURLConnection) new URL(session.baseUrl + "/api/upload/image").openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (session.accessToken != null) connection.setRequestProperty("Authorization", "Bearer " + session.accessToken);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(AI_REQUEST_TIMEOUT_MS);
            String safeName = fileName == null ? "image.jpg" : fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
            try (DataOutputStream output = new DataOutputStream(connection.getOutputStream())) {
                output.writeBytes("--" + boundary + "\r\n");
                output.writeBytes("Content-Disposition: form-data; name=\"image\"; filename=\"" + safeName + "\"\r\n");
                output.writeBytes("Content-Type: " + mime + "\r\n\r\n");
                output.write(image);
                output.writeBytes("\r\n--" + boundary + "--\r\n");
            }
            int status = connection.getResponseCode();
            String response = readText(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            return new RequestResult(status >= 200 && status < 300, response.isEmpty() ? "HTTP " + status : response, status);
        } catch (Exception e) {
            return new RequestResult(false, "图片上传连接失败，请重试", -1);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static void generateInventoryImage(Context context, String prompt, String category, String name, GenerateImageCallback callback) {
        try {
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            if (prompt != null && !prompt.isEmpty()) body.addProperty("prompt", prompt);
            if (category != null && !category.isEmpty()) body.addProperty("category", category);
            if (name != null && !name.isEmpty()) body.addProperty("name", name);
            doRequest(context, "POST", "/api/inventory/generate-image",
                    GSON.toJson(body), AI_REQUEST_TIMEOUT_MS,
                    new RawCallback() {
                        @Override
                        public void onSuccess(String json) {
                            if (callback != null) {
                                try {
                                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                                        com.google.gson.JsonObject data = obj.getAsJsonObject("data");
                                        String imageUrl = data.has("imageUrl") && !data.get("imageUrl").isJsonNull()
                                                ? data.get("imageUrl").getAsString() : null;
                                        if (imageUrl != null) {
                                            callback.onSuccess(imageUrl);
                                        } else {
                                            callback.onError("AI 生图未返回图片");
                                        }
                                    } else {
                                        callback.onError(extractError(null, json));
                                    }
                                } catch (Exception e) {
                                    callback.onError(buildParseError("AI生图", json));
                                }
                            }
                        }
                        @Override
                        public void onError(String message) {
                            if (callback != null) callback.onError(message);
                        }
                    });
        } catch (Exception e) {
            if (callback != null) callback.onError("请求构建失败");
        }
    }

    public static void queryRecipes(Context context, int userId, RecipeListCallback callback) {
        doRequest(context, "GET", "/api/recipes?userId=" + userId, null,
                backgroundJson("菜谱列表", AuthApiModels.RecipeListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void getRecipeRecommendations(Context context, int userId, String mode, String ingredient, RecipeRecommendCallback callback) {
        String url = "/api/recipes/recommend?userId=" + userId + "&mode=" + (mode != null ? mode : "recommend");
        if (ingredient != null && !ingredient.isEmpty()) {
            url += "&ingredient=" + ApiEncoding.query(ingredient);
        }
        doRequest(context, "GET", url, null,
                backgroundJson("菜谱推荐", AuthApiModels.RecipeRecommendResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void getRecipeDetail(Context context, int recipeId, int userId, RecipeDetailCallback callback) {
        doRequest(context, "GET", "/api/recipes/" + recipeId + "?userId=" + userId, null,
                backgroundJson("菜谱详情", AuthApiModels.RecipeDetailResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createRecipe(Context context, AuthApiModels.CreateRecipeRequest req, RecipeMutationCallback callback) {
        doRequest(context, "POST", "/api/recipes", GSON.toJson(req), simpleMutationCallback("创建菜谱", callback));
    }

    public static void updateRecipe(Context context, int recipeId, AuthApiModels.UpdateRecipeRequest req, RecipeMutationCallback callback) {
        doRequest(context, "PUT", "/api/recipes/" + recipeId, GSON.toJson(req), simpleMutationCallback("更新菜谱", callback));
    }

    public static void deleteRecipe(Context context, int recipeId, int userId, RecipeMutationCallback callback) {
        doRequest(context, "DELETE", "/api/recipes/" + recipeId + "?userId=" + userId, null, simpleMutationCallback("删除菜谱", callback));
    }

    public static void cookRecipe(Context context, int recipeId, int userId, CookCallback callback) {
        doRequest(context, "POST", "/api/recipes/" + recipeId + "/cook",
                GSON.toJson(new AuthApiModels.CookRequest(userId)), new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    AuthApiModels.CookResponse r = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.CookResponse.class);
                    if (r != null && r.ok) callback.onSuccess(r);
                    else callback.onError("烹饪失败");
                } catch (Exception e) { callback.onError(buildParseError("烹饪", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void queryRecipeCategories(Context context, int userId, RecipeCategoryListCallback callback) {
        doRequest(context, "GET", "/api/recipe-categories?userId=" + userId, null,
                backgroundJson("菜谱种类", AuthApiModels.RecipeCategoryListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createRecipeCategory(Context context, int userId, String name, RecipeMutationCallback callback) {
        String body = "{\"userId\":" + userId + ",\"name\":" + GSON.toJson(name) + "}";
        doRequest(context, "POST", "/api/recipe-categories", body, simpleMutationCallback("创建种类", callback));
    }

    public static void updateRecipeCategory(Context context, int categoryId, int userId, String name, Integer sortOrder, RecipeMutationCallback callback) {
        StringBuilder body = new StringBuilder();
        body.append("{\"userId\":").append(userId);
        if (name != null) {
            body.append(",\"name\":").append(GSON.toJson(name));
        }
        if (sortOrder != null) {
            body.append(",\"sortOrder\":").append(sortOrder);
        }
        body.append("}");
        doRequest(context, "PUT", "/api/recipe-categories/" + categoryId, body.toString(), simpleMutationCallback("更新种类", callback));
    }

    public static void reorderRecipeCategories(Context context, int userId, List<Integer> orderedCategoryIds, RecipeMutationCallback callback) {
        String body = "{\"userId\":" + userId + ",\"orderedCategoryIds\":" + GSON.toJson(orderedCategoryIds) + "}";
        doRequest(context, "PUT", "/api/recipe-categories/reorder/all", body, simpleMutationCallback("排序种类", callback));
    }

    public static void deleteRecipeCategory(Context context, int categoryId, int userId, RecipeMutationCallback callback) {
        doRequest(context, "DELETE", "/api/recipe-categories/" + categoryId + "?userId=" + userId, null, simpleMutationCallback("删除种类", callback));
    }

    public static void queryRestaurants(Context context, int userId, RestaurantListCallback callback) {
        doRequest(context, "GET", "/api/restaurants?userId=" + userId, null,
                backgroundJson("商家列表", AuthApiModels.RestaurantListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createRestaurant(Context context, AuthApiModels.RestaurantRequest req, RestaurantMutationCallback callback) {
        doRequest(context, "POST", "/api/restaurants", GSON.toJson(req), simpleMutationCallback("添加商家", callback));
    }

    public static void updateRestaurant(Context context, int restaurantId, AuthApiModels.RestaurantRequest req, RestaurantMutationCallback callback) {
        doRequest(context, "PUT", "/api/restaurants/" + restaurantId, GSON.toJson(req), simpleMutationCallback("更新商家", callback));
    }

    public static void deleteRestaurant(Context context, int restaurantId, int userId, RestaurantMutationCallback callback) {
        doRequest(context, "DELETE", "/api/restaurants/" + restaurantId + "?userId=" + userId, null, simpleMutationCallback("删除商家", callback));
    }

    public static void getTodayCalories(Context context, int userId, CalorieSummaryCallback callback) {
        doRequest(context, "GET", "/api/calorie/today?userId=" + userId, null,
                backgroundJson("今日热量", AuthApiModels.CalorieSummaryResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void getCalorieHistory(Context context, int userId, String date, CalorieSummaryCallback callback) {
        String path = "/api/calorie/history?userId=" + userId + "&date=" + ApiEncoding.query(date);
        doRequest(context, "GET", path, null,
                backgroundJson("热量历史", AuthApiModels.CalorieSummaryResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void recordMeal(Context context, AuthApiModels.MealRecordRequest req, CalorieMutationCallback callback) {
        doRequest(context, "POST", "/api/calorie/record", GSON.toJson(req), simpleMutationCallback("记录热量", callback));
    }

    public static void deleteMealRecord(Context context, int recordId, int userId, CalorieMutationCallback callback) {
        doRequest(context, "DELETE", "/api/calorie/record/" + recordId + "?userId=" + userId, null, simpleMutationCallback("删除热量记录", callback));
    }

    public static void getCalorieGoal(Context context, int userId, CalorieGoalCallback callback) {
        doRequest(context, "GET", "/api/calorie/goal?userId=" + userId, null,
                backgroundJson("热量目标", AuthApiModels.CalorieGoalResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void updateCalorieGoal(Context context, int userId, double dailyGoal, CalorieMutationCallback callback) {
        doRequest(context, "PUT", "/api/calorie/goal", GSON.toJson(new AuthApiModels.CalorieGoalRequest(userId, dailyGoal)), simpleMutationCallback("更新热量目标", callback));
    }

    public static void searchNutrition(Context context, String query, NutritionSearchCallback callback) {
        String path = "/api/nutrition/search?q=" + ApiEncoding.query(query != null ? query : "");
        doRequest(context, "GET", path, null,
                backgroundJson("食材热量搜索", AuthApiModels.NutritionSearchResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void getNutrition(Context context, String name, NutritionCallback callback) {
        String path = "/api/nutrition?name=" + ApiEncoding.query(name != null ? name : "");
        doRequest(context, "GET", path, null,
                backgroundJson("食材热量", AuthApiModels.NutritionResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void upsertNutrition(Context context, AuthApiModels.NutritionItem item, CalorieMutationCallback callback) {
        doRequest(context, "POST", "/api/nutrition", GSON.toJson(item), simpleMutationCallback("保存食材热量", callback));
    }

    public interface ProfileCallback {
        void onSuccess(AuthApiModels.UserProfileData profile);
        void onError(String message);
    }

    public static void getUserProfile(Context context, int userId, ProfileCallback callback) {
        doRequest(context, "GET", "/api/auth/profile?userId=" + userId, null, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    AuthApiModels.UserProfileResponse r = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.UserProfileResponse.class);
                    if (r != null && r.ok && r.data != null) callback.onSuccess(r.data);
                    else callback.onError(extractError(r != null ? r.error : null, json));
                } catch (Exception e) { callback.onError(buildParseError("用户信息", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public interface SimpleIdCallback {
        void onSuccess(int id);
        void onError(String message);
    }

    public static void updateNickname(Context context, int userId, String nickname, SimpleCallback callback) {
        String body = "{\"userId\":" + userId + ",\"nickname\":" + GSON.toJson(nickname) + "}";
        doRequest(context, "PUT", "/api/auth/nickname", body, fireAndForgetCallback(callback));
    }

    public static void changePassword(Context context, int userId, String currentPassword, String newPassword, SimpleCallback callback) {
        String body = "{\"userId\":" + userId + ",\"currentPassword\":" + GSON.toJson(currentPassword) + ",\"newPassword\":" + GSON.toJson(newPassword) + "}";
        doRequest(context, "PUT", "/api/auth/password", body, fireAndForgetCallback(callback));
    }

    public static void deleteAccount(Context context, int userId, String password, SimpleCallback callback) {
        String body = "{\"userId\":" + userId + ",\"password\":" + GSON.toJson(password) + "}";
        doRequest(context, "DELETE", "/api/auth/account?userId=" + userId, body, fireAndForgetCallback(callback));
    }

    public interface CoupleRoleCallback {
        void onResult(boolean hasRelationship, int role, int relationshipId);
        void onError(String message);
    }

    public static void getCoupleRole(Context context, int userId, CoupleRoleCallback callback) {
        doRequest(context, "GET", "/api/couple/role?userId=" + userId, null, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                        com.google.gson.JsonObject data = obj.getAsJsonObject("data");
                        boolean has = data.get("hasRelationship").getAsBoolean();
                        if (has) {
                            callback.onResult(true, data.get("role").getAsInt(), data.get("relationshipId").getAsInt());
                        } else {
                            callback.onResult(false, 0, 0);
                        }
                    } else {
                        callback.onError("获取角色失败");
                    }
                } catch (Exception e) { callback.onError(buildParseError("情侣角色", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void getRelationshipId(Context context, int userId, SimpleIdCallback callback) {
        doRequest(context, "GET", "/api/couple/relationship-id?userId=" + userId, null, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                        com.google.gson.JsonObject data = obj.getAsJsonObject("data");
                        if (data.has("relationshipId") && !data.get("relationshipId").isJsonNull()) {
                            callback.onSuccess(data.get("relationshipId").getAsInt());
                        } else {
                            callback.onSuccess(0);
                        }
                    } else {
                        callback.onError("获取关系ID失败");
                    }
                } catch (Exception e) { callback.onError(buildParseError("关系ID", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public interface InviteCodeCallback {
        void onSuccess(String inviteCode);
        void onError(String message);
    }

    public static void generateInviteCode(Context context, int userId, InviteCodeCallback callback) {
        doRequest(context, "POST", "/api/couple/generate-invite",
                "{\"userId\":" + userId + "}", new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                        String code = obj.getAsJsonObject("data").get("inviteCode").getAsString();
                        callback.onSuccess(code);
                    } else {
                        callback.onError(extractError(null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("生成邀请码", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public interface UserSearchCallback {
        void onFound(int userId, String username, String nickname);
        void onError(String message);
    }

    public static void searchByInviteCode(Context context, String inviteCode, UserSearchCallback callback) {
        doRequest(context, "GET", "/api/couple/search?inviteCode=" + inviteCode, null, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                        com.google.gson.JsonObject data = obj.getAsJsonObject("data");
                        callback.onFound(data.get("userId").getAsInt(), data.get("username").getAsString(), data.get("nickname").getAsString());
                    } else {
                        callback.onError(extractError(null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("搜索用户", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void bindCouple(Context context, String inviteCode, SimpleIdCallback callback) {
        doRequest(context, "POST", "/api/couple/bind",
                GSON.toJson(java.util.Collections.singletonMap("inviteCode", inviteCode)), new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                        int relId = obj.getAsJsonObject("data").get("relationshipId").getAsInt();
                        callback.onSuccess(relId);
                    } else {
                        callback.onError(extractError(null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("绑定情侣", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void unbindCouple(Context context, int userId, SimpleCallback callback) {
        doRequest(context, "DELETE", "/api/couple/unbind?userId=" + userId, null, fireAndForgetCallback(callback));
    }

    public interface ChatMessageListCallback {
        void onSuccess(List<AuthApiModels.ChatMessageData> messages);
        void onError(String message);
    }

    public static void getChatMessages(Context context, int userId, int relationshipId, int limit, Long before, ChatMessageListCallback callback) {
        String path = "/api/chat/messages?userId=" + userId + "&relationshipId=" + relationshipId + "&limit=" + limit;
        if (before != null) path += "&before=" + before;
        doRequest(context, "GET", path, null,
                backgroundJson("聊天消息", AuthApiModels.ChatMessageListResponse.class,
                        r -> r.ok, null,
                        callback != null ? r -> callback.onSuccess(r.data != null && r.data.messages != null ? r.data.messages : new ArrayList<>()) : null,
                        callback != null ? callback::onError : null));
    }

    public interface ChatInsertCallback {
        void onSuccess(long messageId);
        void onError(String message);
    }

    public static void insertChatMessage(Context context, int relationshipId, int userId, String content, String messageType, String displayTime, boolean isLiked, ChatInsertCallback callback) {
        String body = "{\"relationshipId\":" + relationshipId + ",\"userId\":" + userId +
                ",\"content\":" + GSON.toJson(content) +
                ",\"messageType\":" + GSON.toJson(messageType != null ? messageType : "text") +
                (displayTime != null ? ",\"displayTime\":" + GSON.toJson(displayTime) : "") +
                ",\"isLiked\":" + isLiked + "}";
        doRequest(context, "POST", "/api/chat/messages", body, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    com.google.gson.JsonObject obj = GSON.fromJson(normalizeJsonPayload(json), com.google.gson.JsonObject.class);
                    if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                        long msgId = obj.getAsJsonObject("data").get("messageId").getAsLong();
                        callback.onSuccess(msgId);
                    } else {
                        callback.onError(extractError(null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("发送消息", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void toggleChatLike(Context context, int userId, long messageId, boolean isLiked, SimpleCallback callback) {
        doRequest(context, "PUT", "/api/chat/messages/" + messageId + "/like",
                "{\"userId\":" + userId + ",\"isLiked\":" + isLiked + "}", fireAndForgetCallback(callback));
    }

    public static void deleteChatMessage(Context context, int userId, long messageId, SimpleCallback callback) {
        doRequest(context, "DELETE", "/api/chat/messages/" + messageId + "?userId=" + userId, null, fireAndForgetCallback(callback));
    }

    public static void searchChatMessages(Context context, int userId, int relationshipId, String keyword, ChatMessageListCallback callback) {
        String encoded = ApiEncoding.query(keyword != null ? keyword : "");
        doRequest(context, "GET", "/api/chat/search?userId=" + userId + "&relationshipId=" + relationshipId + "&keyword=" + encoded, null,
                backgroundJson("搜索消息", AuthApiModels.ChatMessageListResponse.class,
                        r -> r.ok, null,
                        callback != null ? r -> callback.onSuccess(r.data != null && r.data.messages != null ? r.data.messages : new ArrayList<>()) : null,
                        callback != null ? callback::onError : null));
    }

    public static void querySharedPlans(Context context, int userId, SharedPlanListCallback callback) {
        doRequest(context, "GET", "/api/shared-plans?userId=" + userId, null,
                backgroundJson("共同计划查询", AuthApiModels.SharedPlanListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createSharedPlan(Context context, AuthApiModels.CreateSharedPlanRequest request, SharedPlanMutationCallback callback) {
        doRequest(context, "POST", "/api/shared-plans",
                GSON.toJson(request),
                simpleMutationCallback("创建共同计划", callback));
    }

    public static void adjustSharedPlan(Context context, int planId, AuthApiModels.AdjustSharedPlanRequest request, SharedPlanMutationCallback callback) {
        doRequest(context, "POST", "/api/shared-plans/" + planId + "/adjust",
                GSON.toJson(request),
                simpleMutationCallback("调整共同计划", callback));
    }
    public static void deleteSharedPlan(Context context, int planId, int userId, SharedPlanMutationCallback callback) {
        doRequest(context, "DELETE", "/api/shared-plans/" + planId + "?userId=" + userId,
                null,
                simpleMutationCallback("删除共同计划", callback));
    }

    public static void queryTodos(Context context, int userId, TodoListCallback callback) {
        doRequest(context, "GET", "/api/todos?userId=" + userId, null,
                backgroundJson("待办查询", AuthApiModels.TodoListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createTodo(Context context, AuthApiModels.CreateTodoRequest request, SimpleCallback callback) {
        doRequest(context, "POST", "/api/todos",
                GSON.toJson(request),
                fireAndForgetCallback(callback));
    }

    public static void updateTodo(Context context, int todoId, AuthApiModels.UpdateTodoRequest request, SimpleCallback callback) {
        doRequest(context, "PUT", "/api/todos/" + todoId,
                GSON.toJson(request),
                fireAndForgetCallback(callback));
    }

    public static void deleteTodo(Context context, int todoId, int userId, SimpleCallback callback) {
        doRequest(context, "DELETE", "/api/todos/" + todoId + "?userId=" + userId,
                null,
                fireAndForgetCallback(callback));
    }

    public static void duplicateTodo(Context context, int todoId, int userId, SimpleCallback callback) {
        doRequest(context, "POST", "/api/todos/" + todoId + "/duplicate",
                GSON.toJson(java.util.Collections.singletonMap("userId", userId)),
                fireAndForgetCallback(callback));
    }

    public static void updateAvatar(Context context, int userId, String avatarUrl, AvatarUpdateCallback callback) {
        String body = "{\"userId\":" + userId + ",\"avatarUrl\":" + GSON.toJson(avatarUrl) + "}";
        doRequest(context, "PUT", "/api/auth/avatar", body, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    AuthApiModels.AvatarUpdateResponse r = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.AvatarUpdateResponse.class);
                    if (r != null && r.ok) {
                        String status = (r.data != null && r.data.avatarStatus != null) ? r.data.avatarStatus : "approved";
                        callback.onSuccess(status, r.message);
                    } else {
                        callback.onError(extractError(r != null ? r.error : null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("头像更新", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    /** 资料类 UGC 文本审核（scene: 1=资料，对应服务端 SCENE.PROFILE） */
    public static void checkTextContent(Context context, String text, int scene, SecurityCheckCallback callback) {
        String body = "{\"text\":" + GSON.toJson(text) + ",\"scene\":" + scene + "}";
        doRequest(context, "POST", "/api/security/check-text", body, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    AuthApiModels.SecurityCheckResponse r = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.SecurityCheckResponse.class);
                    if (r != null && r.ok && r.data != null) {
                        callback.onResult(r.data.pass, r.data.degraded, r.message);
                    } else {
                        callback.onError(extractError(r != null ? r.error : null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("内容安全检查", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    /** 头像审核状态：pending=审核中，rejected=已驳回，approved=正常 */
    public static void getAvatarSecurityStatus(Context context, AvatarStatusCallback callback) {
        doRequest(context, "GET", "/api/security/avatar-status", null, new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    AuthApiModels.AvatarStatusResponse r = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.AvatarStatusResponse.class);
                    if (r != null && r.ok && r.data != null) {
                        callback.onLoaded(r.data.avatarStatus, r.data.shouldNotify);
                    } else {
                        callback.onError(extractError(r != null ? r.error : null, json));
                    }
                } catch (Exception e) { callback.onError(buildParseError("头像审核状态", json)); }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void deleteBill(Context context, int billId, int userId, DeleteBillCallback callback) {
        doRequest(context, "DELETE", "/api/bills/" + billId + "?userId=" + userId,
                null,
                new RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback != null) {
                            try {
                                AuthApiModels.SimpleResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.SimpleResponse.class);
                                if (response != null && response.ok) {
                                    callback.onSuccess();
                                } else {
                                    callback.onError(extractError(response != null ? response.error : null, json));
                                }
                            } catch (Exception e) {
                                Log.e(TAG, "deleteBill 响应解析失败", e);
                                callback.onError(buildParseError("删除账单", json));
                            }
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void updateBill(Context context, int billId, int userId, String title, String type, double amount, String date, String time, Integer incomeType, UpdateBillCallback callback) {
        updateBill(context, billId, userId, title, type, amount, date, time, incomeType, null, null, callback);
    }

    /**
     * photos/receipts 语义与服务端一致：null = 不传（保留原图），空数组 = 明确清空，
     * 非空列表 = 整体替换。
     */
    public static void updateBill(Context context, int billId, int userId, String title, String type, double amount, String date, String time, Integer incomeType, List<String> photos, List<String> receipts, UpdateBillCallback callback) {
        AuthApiModels.UpdateBillRequest req = new AuthApiModels.UpdateBillRequest(userId, title, type, amount, date, time, incomeType, photos, receipts);
        updateBillRequest(context, billId, req, callback);
    }

    public static void updateBill(Context context, int billId, int userId, String title, String type,
                                  double amount, String date, String time, Integer incomeType,
                                  List<String> photos, List<String> receipts, String categoryId,
                                  UpdateBillCallback callback) {
        AuthApiModels.UpdateBillRequest req = new AuthApiModels.UpdateBillRequest(
                userId, title, type, amount, date, time, incomeType, photos, receipts);
        req.categoryId = categoryId;
        updateBillRequest(context, billId, req, callback);
    }

    /** Update only a bill's stable category assignment, leaving amount, ownership, images and plan untouched. */
    public static void updateBillCategory(Context context, int billId, String categoryId,
                                         UpdateBillCallback callback) {
        JsonObject body = billCategoryUpdateBody(categoryId);
        doRequest(context, "PUT", "/api/bills/" + billId, body.toString(), new RawCallback() {
            @Override public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    AuthApiModels.SimpleResponse response = GSON.fromJson(
                            normalizeJsonPayload(json), AuthApiModels.SimpleResponse.class);
                    if (response != null && response.ok) callback.onSuccess();
                    else callback.onError(extractError(response != null ? response.error : null, json));
                } catch (Exception e) {
                    Log.e(TAG, "更新账单分类响应解析失败", e);
                    callback.onError(buildParseError("更新账单分类", json));
                }
            }

            @Override public void onError(String message) {
                if (callback != null) callback.onError(message);
            }
        });
    }

    static JsonObject billCategoryUpdateBody(String categoryId) {
        JsonObject body = new JsonObject();
        body.add("categoryId", categoryId == null ? com.google.gson.JsonNull.INSTANCE
                : new com.google.gson.JsonPrimitive(categoryId));
        return body;
    }

    private static void updateBillRequest(Context context, int billId,
                                          AuthApiModels.UpdateBillRequest req,
                                          UpdateBillCallback callback) {
        doRequest(context, "PUT", "/api/bills/" + billId,
                GSON.toJson(req),
                new RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback != null) {
                            try {
                                AuthApiModels.SimpleResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.SimpleResponse.class);
                                if (response != null && response.ok) {
                                    callback.onSuccess();
                                } else {
                                    callback.onError(extractError(response != null ? response.error : null, json));
                                }
                            } catch (Exception e) {
                                Log.e(TAG, "updateBill 响应解析失败", e);
                                callback.onError(buildParseError("更新账单", json));
                            }
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    private static RawCallback fireAndForgetCallback(final SimpleCallback callback) {
        return new RawCallback() {
            @Override
            public void onSuccess(String json) {
                if (callback != null) callback.onSuccess();
            }

            @Override
            public void onError(String message) {
                if (callback != null) callback.onError(message);
            }
        };
    }

    private static RawCallback beadInventoryListCallback(String operation, BeadInventoryListCallback callback) {
        return backgroundJson(operation, AuthApiModels.BeadInventoryListResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback beadSettingsCallback(String operation, BeadSettingsCallback callback) {
        return backgroundJson(operation, AuthApiModels.BeadSettingsResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback beadBlueprintListCallback(String operation, BeadBlueprintListCallback callback) {
        return backgroundJson(operation, AuthApiModels.BeadBlueprintListResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback beadBlueprintDetailCallback(String operation, BeadBlueprintDetailCallback callback) {
        return backgroundJson(operation, AuthApiModels.BeadBlueprintResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback beadBlueprintCreateCallback(String operation, BeadBlueprintCreateCallback callback) {
        return backgroundJson(operation, AuthApiModels.BeadBlueprintCreateResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback buildBeadBlueprintCallback(String operation, BuildBeadBlueprintCallback callback) {
        return backgroundJson(operation, AuthApiModels.BuildBeadBlueprintResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback beadMutationCallback(String operation, BeadMutationCallback callback) {
        return backgroundJson(operation, AuthApiModels.SimpleResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? r -> callback.onSuccess() : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback inventoryListCallback(String operation, InventoryListCallback callback) {
        return backgroundJson(operation, AuthApiModels.InventoryListResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? callback::onSuccess : null,
                callback != null ? callback::onError : null);
    }

    private static RawCallback simpleMutationCallback(final String operation, final MutationCallback callback) {
        return backgroundJson(operation, AuthApiModels.SimpleResponse.class,
                r -> r.ok, r -> r.error,
                callback != null ? r -> callback.onSuccess() : null,
                callback != null ? callback::onError : null);
    }

    private static String extractError(AuthApiModels.ErrorBody error, String rawBody) {
        return ApiError.extractMessage(error != null ? error.message : null, rawBody);
    }

    private static String normalizeJsonPayload(String rawBody) {
        return ApiError.normalizePayload(rawBody);
    }

    private static String buildParseError(String operation, String rawBody) {
        String sanitized = sanitizeRawBody(rawBody);
        if (sanitized.isEmpty()) {
            return operation + "响应解析失败";
        }
        return operation + "响应异常: " + sanitized;
    }

    private static String sanitizeRawBody(String rawBody) {
        return ApiError.sanitizeBody(rawBody);
    }

    private static String normalizeErrorMessage(String rawBody) {
        return ApiError.normalizeErrorMessage(rawBody);
    }

    static void doRequest(Context context, String method, String path, String bodyJson, RawCallback callback) {
        doRequest(context, method, path, bodyJson, READ_TIMEOUT_MS, callback);
    }

    static void doRequest(Context context, String method, String path, String bodyJson, int readTimeout, RawCallback callback) {
        doRequestInContext(context, captureSessionContext(context), method, path, bodyJson, readTimeout, null, callback);
    }

    /** 调用线程捕获会话（代次/baseUrl/token）；携带可选空间绑定的上下文由新领域 API 组装 */
    static ApiRequestContext captureSessionContext(Context context) {
        return ApiRequestContext.of(UserInfoManager.authSession(context));
    }

    static void doRequestInContext(Context context, final ApiRequestContext requestContext,
            String method, String path, String bodyJson, ApiScope extraScope, RawCallback callback) {
        doRequestInContext(context, requestContext, method, path, bodyJson, READ_TIMEOUT_MS, extraScope, callback);
    }

    /**
     * 在给定请求上下文中执行请求。请求逻辑由纯 Java 的 ApiCallChannel 承载：
     * 发出前、401/临期续期后核对会话/空间代次；主线程回调前由 recheckBeforeCallback 做最终分类——
     * 用户明确换号/换服务器/换空间的迟到响应被丢弃，会话终态清空（登录失效）仍照常回调。
     */
    static void doRequestInContext(Context context, final ApiRequestContext requestContext,
            String method, String path, String bodyJson, int readTimeout,
            final ApiScope extraScope, final RawCallback callback) {
        doRequestInContext(context, requestContext, method, path, bodyJson, readTimeout, extraScope, null, callback);
    }

    /**
     * 同上，但可携带 multipart 请求体（如食物识别上传图片）。
     * 续期重试会重放同一份 multipart 描述，因此 401 后无需重新编码图片。
     */
    static void doRequestInContext(Context context, final ApiRequestContext requestContext,
            String method, String path, String bodyJson, int readTimeout,
            final ApiScope extraScope, final ApiCallChannel.Multipart multipart, final RawCallback callback) {
        final Context appContext = context.getApplicationContext();
        final ApiCallChannel.SessionSource sessionSource = new ApiCallChannel.SessionSource() {
            @Override
            public SessionRefreshCoordinator.Session current() {
                return UserInfoManager.authSession(appContext);
            }

            @Override
            public boolean authInvalidated(SessionRefreshCoordinator.Session captured) {
                return UserInfoManager.isRefreshInvalidated(captured);
            }
        };
        final ApiCallChannel channel = new ApiCallChannel(
                sessionSource,
                failed -> refreshSession(appContext, failed),
                ApiHttpTransport.INSTANCE,
                ANDROID_LOGGER);
        final ApiCallChannel.Config config = new ApiCallChannel.Config(method, path, bodyJson,
                CONNECT_TIMEOUT_MS, readTimeout, isCredentialPath(path), PROACTIVE_REFRESH_WINDOW_MS, multipart);
        API_EXECUTOR.execute(() -> {
            final ApiCallChannel.Outcome result = channel.call(requestContext, config, extraScope);
            if (callback == null || result == null || result.dropped) return;
            final Runnable preParsedDelivery = (result.success && callback instanceof ParsedRawCallback)
                    ? ((ParsedRawCallback) callback).parseInBackground(result.body)
                    : null;
            mainHandler().post(() -> {
                ApiCallChannel.Outcome deliverable = channel.recheckBeforeCallback(
                        requestContext, extraScope, sessionSource.current(), result);
                if (deliverable.dropped) return;
                if (deliverable.success) {
                    if (callback instanceof ParsedRawCallback) {
                        if (preParsedDelivery != null) {
                            preParsedDelivery.run();
                        }
                    } else {
                        callback.onSuccess(deliverable.body);
                    }
                } else {
                    callback.onError(deliverable.error);
                }
            });
        });
    }

    private static final ApiCallChannel.Logger ANDROID_LOGGER = new ApiCallChannel.Logger() {
        @Override
        public void debug(String message) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, message);
            }
        }

        @Override
        public void error(String message, Exception e) {
            Log.e(TAG, message, e);
        }
    };

    private static SessionRefreshCoordinator.Result refreshSession(Context context, SessionRefreshCoordinator.Session failed) {
        return TOKEN_REFRESH.afterUnauthorized(failed, new SessionRefreshCoordinator.Store() {
            public SessionRefreshCoordinator.Session current() { return UserInfoManager.authSession(context); }
            public boolean replace(SessionRefreshCoordinator.Session expected, String access, String refresh) {
                return UserInfoManager.replaceSessionTokens(context, expected, access, refresh);
            }
            public boolean clear(SessionRefreshCoordinator.Session expected) {
                return UserInfoManager.clearSessionIfCurrent(context, expected);
            }
        }, AuthApiClient::exchangeRefreshToken);
    }

    private static boolean isCredentialPath(String path) {
        return path.equals("/api/auth/login") || path.equals("/api/auth/register")
                || path.equals("/api/auth/refresh");
    }

    /**
     * 前台预热：access token 临期（剩余不足 PROACTIVE_REFRESH_WINDOW_MS）时在后台静默续期。
     * 未登录/凭证齐全且新鲜时是纯本地判断，不发请求；续期失败静默，由请求的 401 路径兜底。
     */
    public static void warmupSession(Context context) {
        final Context appContext = context.getApplicationContext();
        API_EXECUTOR.execute(() -> {
            SessionRefreshCoordinator.Session session = UserInfoManager.authSession(appContext);
            if (session.refreshToken != null && SessionExpiry.expiresWithin(session.accessToken,
                    System.currentTimeMillis(), PROACTIVE_REFRESH_WINDOW_MS)) {
                refreshSession(appContext, session);
            }
        });
    }

    private static RequestResult refreshFailure(SessionRefreshCoordinator.State state) {
        if (state == SessionRefreshCoordinator.State.UNAUTHORIZED) {
            return new RequestResult(false, "登录已失效，请重新登录", 401);
        }
        if (state == SessionRefreshCoordinator.State.SESSION_CHANGED) {
            return new RequestResult(false, "登录状态已变化，请重试", -1);
        }
        return new RequestResult(false, "暂时无法更新登录状态，请稍后重试", -1);
    }

    private static SessionRefreshCoordinator.Response exchangeRefreshToken(SessionRefreshCoordinator.Session session) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(session.baseUrl + "/api/auth/refresh").openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);
            byte[] payload = GSON.toJson(java.util.Collections.singletonMap("refreshToken", session.refreshToken))
                    .getBytes(StandardCharsets.UTF_8);
            try (OutputStream output = connection.getOutputStream()) { output.write(payload); }
            int status = connection.getResponseCode();
            String text = readText(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            String access = null, refresh = null;
            if (status >= 200 && status < 300) {
                JsonObject object = JsonParser.parseString(text).getAsJsonObject();
                if (object.has("data") && object.get("data").isJsonObject()) {
                    JsonObject data = object.getAsJsonObject("data");
                    if (data.has("accessToken") && !data.get("accessToken").isJsonNull()) access = data.get("accessToken").getAsString();
                    if (data.has("refreshToken") && !data.get("refreshToken").isJsonNull()) refresh = data.get("refreshToken").getAsString();
                }
            }
            return new SessionRefreshCoordinator.Response(status, access, refresh);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readText(InputStream stream) throws Exception {
        return ApiHttpTransport.readText(stream);
    }

    // --- Asset API methods ---

    public static void getAssets(Context context, int userId, AssetListCallback callback) {
        getAssetsByFilter(context, userId, null, null, callback);
    }

    public static void getAssetsByFilter(Context context, int userId, String category, String status, AssetListCallback callback) {
        StringBuilder url = new StringBuilder("/api/assets?userId=").append(userId);
        if (category != null && !category.isEmpty()) url.append("&category=").append(ApiEncoding.query(category));
        if (status != null && !status.isEmpty()) url.append("&status=").append(ApiEncoding.query(status));

        doRequest(context, "GET", url.toString(), null,
                backgroundJson("资产列表", AuthApiModels.AssetListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void getAssetById(Context context, int assetId, int userId, AssetDetailCallback callback) {
        doRequest(context, "GET", "/api/assets/" + assetId + "?userId=" + userId, null,
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            JsonObject obj = GSON.fromJson(json, JsonObject.class);
                            if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                                AuthApiModels.AssetItemData asset = GSON.fromJson(obj.get("data"), AuthApiModels.AssetItemData.class);
                                return () -> callback.onSuccess(asset);
                            }
                            String error = extractError(null, json);
                            if (obj != null && obj.has("error") && obj.get("error").isJsonObject()) {
                                JsonObject err = obj.getAsJsonObject("error");
                                if (err.has("message") && !err.get("message").isJsonNull()) {
                                    error = err.get("message").getAsString();
                                }
                            }
                            final String finalError = error;
                            return () -> callback.onError(finalError);
                        } catch (Exception e) {
                            Log.e(TAG, "getAssetById 响应解析失败", e);
                            final String parseErr = buildParseError("资产详情", json);
                            return () -> callback.onError(parseErr);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void getAssetStats(Context context, int userId, AssetStatsCallback callback) {
        doRequest(context, "GET", "/api/assets/stats?userId=" + userId, null,
                backgroundJson("资产统计", AuthApiModels.AssetStatsResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void getAssetCategories(Context context, int userId, AssetCategoryListCallback callback) {
        doRequest(context, "GET", "/api/assets/categories?userId=" + userId, null,
                backgroundJson("资产分类", AuthApiModels.AssetCategoryListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createAsset(Context context, AuthApiModels.CreateAssetRequest request, AssetMutationCallback callback) {
        doRequest(context, "POST", "/api/assets", GSON.toJson(request),
                backgroundJson("创建资产", AuthApiModels.AssetMutationResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void updateAsset(Context context, int assetId, AuthApiModels.CreateAssetRequest request, SimpleCallback callback) {
        doRequest(context, "PUT", "/api/assets/" + assetId, GSON.toJson(request),
                backgroundJson("更新资产", AuthApiModels.SimpleResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? r -> callback.onSuccess() : null,
                        callback != null ? callback::onError : null));
    }

    public static void updateAssetStatus(Context context, int assetId, int userId, String status, SimpleCallback callback) {
        AuthApiModels.AssetStatusUpdateRequest request = new AuthApiModels.AssetStatusUpdateRequest(userId, status);
        doRequest(context, "PATCH", "/api/assets/" + assetId + "/status", GSON.toJson(request),
                backgroundJson("更新资产状态", AuthApiModels.SimpleResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? r -> callback.onSuccess() : null,
                        callback != null ? callback::onError : null));
    }

    public static void deleteAsset(Context context, int assetId, int userId, SimpleCallback callback) {
        doRequest(context, "DELETE", "/api/assets/" + assetId + "?userId=" + userId, null,
                backgroundJson("删除资产", AuthApiModels.SimpleResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? r -> callback.onSuccess() : null,
                        callback != null ? callback::onError : null));
    }

    public static void removeBackground(Context context, String imageUrl, RemoveBgCallback callback) {
        AuthApiModels.RemoveBgData data = new AuthApiModels.RemoveBgData();
        data.imageUrl = imageUrl;
        String bodyJson = GSON.toJson(data);
        doRequest(context, "POST", "/api/assets/remove-bg",
                bodyJson,
                120000, // The asset pipeline has a 105-second total processing budget.
                backgroundJson("抠图", AuthApiModels.RemoveBgResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public interface PeriodListCallback {
        void onSuccess(AuthApiModels.PeriodListResponse response);
        void onError(String message);
    }

    public interface PeriodCreateCallback {
        void onSuccess(int createdId);
        void onError(String message);
    }

    public interface OverviewCallback {
        void onSuccess(AuthApiModels.OverviewResponse response);
        void onError(String message);
    }

    public static void getMyOverview(Context context, int userId, int year, int month, OverviewCallback callback) {
        doRequest(context, "GET", "/api/me/overview?userId=" + userId + "&year=" + year + "&month=" + month,
                null, new ParsedRawCallback() {
            @Override public Runnable parseInBackground(String json) {
                if (callback == null) return null;
                try {
                    AuthApiModels.OverviewResponse r = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.OverviewResponse.class);
                    if (r != null && r.ok) {
                        if (r.data != null && r.data.hasCompleteSummaries()) return () -> callback.onSuccess(r);
                        return () -> callback.onError("概览数据不完整，正在重新获取统计");
                    }
                    final String err = extractError(r != null ? r.error : null, json);
                    return () -> callback.onError(err);
                } catch (Exception e) {
                    Log.e(TAG, "getMyOverview 响应解析失败", e);
                    final String err = buildParseError("概要聚合", json);
                    return () -> callback.onError(err);
                }
            }
            @Override public void onError(String m) { if (callback != null) callback.onError(m); }
        });
    }

    public static void getPeriodRecords(Context context, int userId, PeriodListCallback callback) {
        doRequest(context, "GET", "/api/period?userId=" + userId, null,
                backgroundJson("经期记录", AuthApiModels.PeriodListResponse.class,
                        r -> r.ok, r -> r.error,
                        callback != null ? callback::onSuccess : null,
                        callback != null ? callback::onError : null));
    }

    public static void createPeriodRecord(Context context, AuthApiModels.CreatePeriodRequest req, MutationCallback callback) {
        doRequest(context, "POST", "/api/period", GSON.toJson(req), simpleMutationCallback("记录经期", callback));
    }

    public static void createPeriodRecord(Context context, AuthApiModels.CreatePeriodRequest req, PeriodCreateCallback callback) {
        doRequest(context, "POST", "/api/period", GSON.toJson(req),
                backgroundJson("记录经期", AuthApiModels.CreatePeriodResponse.class,
                        r -> r.ok, r -> r.error,
                        r -> {
                            if (callback != null) {
                                int id = (r != null && r.data != null) ? r.data.id : 0;
                                callback.onSuccess(id);
                            }
                        },
                        callback != null ? callback::onError : null));
    }

    public static void updatePeriodRecord(Context context, int recordId, AuthApiModels.UpdatePeriodRequest req, MutationCallback callback) {
        doRequest(context, "PUT", "/api/period/" + recordId, GSON.toJson(req), simpleMutationCallback("更新经期", callback));
    }

    public static void deletePeriodRecord(Context context, int recordId, int userId, MutationCallback callback) {
        doRequest(context, "DELETE", "/api/period/" + recordId + "?userId=" + userId, null, simpleMutationCallback("删除经期", callback));
    }

    // --- Password account (账号保险箱) API methods ---

    public static void getPasswordAccounts(Context context, int userId, String category, PasswordAccountListCallback callback) {
        StringBuilder url = new StringBuilder("/api/password-accounts?userId=").append(userId);
        if (category != null && !category.isEmpty()) url.append("&category=").append(ApiEncoding.query(category));
        doRequest(context, "GET", url.toString(), null,
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            AuthApiModels.PasswordAccountListResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.PasswordAccountListResponse.class);
                            if (response != null && response.ok) return () -> callback.onSuccess(response);
                            final String err = response != null && response.error != null && response.error.message != null
                                    ? response.error.message : "加载账号列表失败";
                            return () -> callback.onError(err);
                        } catch (Exception e) {
                            Log.e(TAG, "getPasswordAccounts 响应解析失败", e);
                            return () -> callback.onError("账号列表响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void getPasswordAccountById(Context context, int accountId, int userId, PasswordAccountDetailCallback callback) {
        doRequest(context, "GET", "/api/password-accounts/" + accountId + "?userId=" + userId, null,
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            JsonObject obj = GSON.fromJson(json, JsonObject.class);
                            if (obj != null && obj.has("ok") && obj.get("ok").getAsBoolean()) {
                                AuthApiModels.PasswordAccountItemData account = GSON.fromJson(obj.get("data"), AuthApiModels.PasswordAccountItemData.class);
                                return () -> callback.onSuccess(account);
                            }
                            String error = "加载账号详情失败";
                            if (obj != null && obj.has("error") && obj.get("error").isJsonObject()) {
                                JsonObject err = obj.getAsJsonObject("error");
                                if (err.has("message") && !err.get("message").isJsonNull()) {
                                    error = err.get("message").getAsString();
                                }
                            }
                            final String finalError = error;
                            return () -> callback.onError(finalError);
                        } catch (Exception e) {
                            Log.e(TAG, "getPasswordAccountById 响应解析失败", e);
                            return () -> callback.onError("账号详情响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void getPasswordAccountCategories(Context context, int userId, PasswordAccountCategoryListCallback callback) {
        doRequest(context, "GET", "/api/password-accounts/categories?userId=" + userId, null,
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            AuthApiModels.PasswordAccountCategoryListResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.PasswordAccountCategoryListResponse.class);
                            if (response != null && response.ok) return () -> callback.onSuccess(response);
                            final String err = response != null && response.error != null && response.error.message != null
                                    ? response.error.message : "加载账号分类失败";
                            return () -> callback.onError(err);
                        } catch (Exception e) {
                            Log.e(TAG, "getPasswordAccountCategories 响应解析失败", e);
                            return () -> callback.onError("账号分类响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void createPasswordAccount(Context context, AuthApiModels.CreatePasswordAccountRequest request, PasswordAccountMutationCallback callback) {
        doRequest(context, "POST", "/api/password-accounts", GSON.toJson(request),
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            AuthApiModels.PasswordAccountMutationResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.PasswordAccountMutationResponse.class);
                            if (response != null && response.ok) return () -> callback.onSuccess(response);
                            final String err = response != null && response.error != null && response.error.message != null
                                    ? response.error.message : "创建账号失败";
                            return () -> callback.onError(err);
                        } catch (Exception e) {
                            Log.e(TAG, "createPasswordAccount 响应解析失败", e);
                            return () -> callback.onError("创建账号响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void updatePasswordAccount(Context context, int accountId, AuthApiModels.UpdatePasswordAccountRequest request, SimpleCallback callback) {
        doRequest(context, "PUT", "/api/password-accounts/" + accountId, GSON.toJson(request),
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            AuthApiModels.SimpleResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.SimpleResponse.class);
                            if (response != null && response.ok) return callback::onSuccess;
                            final String err = response != null && response.error != null && response.error.message != null
                                    ? response.error.message : "更新账号失败";
                            return () -> callback.onError(err);
                        } catch (Exception e) {
                            Log.e(TAG, "updatePasswordAccount 响应解析失败", e);
                            return () -> callback.onError("更新账号响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }

    public static void deletePasswordAccount(Context context, int accountId, int userId, SimpleCallback callback) {
        doRequest(context, "DELETE", "/api/password-accounts/" + accountId + "?userId=" + userId, null,
                new ParsedRawCallback() {
                    @Override
                    public Runnable parseInBackground(String json) {
                        if (callback == null) return null;
                        try {
                            AuthApiModels.SimpleResponse response = GSON.fromJson(normalizeJsonPayload(json), AuthApiModels.SimpleResponse.class);
                            if (response != null && response.ok) return callback::onSuccess;
                            final String err = response != null && response.error != null && response.error.message != null
                                    ? response.error.message : "删除账号失败";
                            return () -> callback.onError(err);
                        } catch (Exception e) {
                            Log.e(TAG, "deletePasswordAccount 响应解析失败", e);
                            return () -> callback.onError("删除账号响应解析失败");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(message);
                    }
                });
    }
}
