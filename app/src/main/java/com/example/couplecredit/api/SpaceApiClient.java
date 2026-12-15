package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * v0.2 共同空间 API 客户端（共同目标 / 情境邀请 / 解绑 / 共同小记 / 空间背景）。
 * 端点与小程序端 api/goals.js、api/diary.js 一一对应；请求通道复用
 * AuthApiClient.doRequest（统一注入 JWT，401 自动续期）。
 * 当前为空壳配套：页面骨架尚未接线，方法供后续迭代直接调用。
 */
public class SpaceApiClient {
    private static final String TAG = "SpaceApiClient";

    public interface JsonCallback {
        void onSuccess(JsonObject data);
        void onError(String message);
    }

    // ===== 共同目标 =====

    /** 当前空间目标：GET /api/spaces/current/goal */
    public static void getCurrentGoal(Context context, JsonCallback callback) {
        AuthApiClient.doRequest(context, "GET", "/api/spaces/current/goal", null, wrap(callback));
    }

    /** 创建目标：POST /api/goals { title, targetAmountFen, targetDate?, idempotencyKey } */
    public static void createGoal(Context context, JsonObject payload, JsonCallback callback) {
        AuthApiClient.doRequest(context, "POST", "/api/goals", payload.toString(), wrap(callback));
    }

    /** 目标流水：POST /api/goals/{goalId}/entries { type, amountFen, note?, idempotencyKey } */
    public static void addGoalEntry(Context context, String goalId, JsonObject payload, JsonCallback callback) {
        AuthApiClient.doRequest(context, "POST", "/api/goals/" + goalId + "/entries", payload.toString(), wrap(callback));
    }

    /** 流水冲正：POST /api/entries/{entryId}/reverse */
    public static void reverseEntry(Context context, String entryId, JsonCallback callback) {
        AuthApiClient.doRequest(context, "POST", "/api/entries/" + entryId + "/reverse", "{}", wrap(callback));
    }

    // ===== 情境邀请 =====

    /** 发起邀请：POST /api/invitations { goalId } */
    public static void createInvitation(Context context, String goalId, JsonCallback callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("goalId", goalId);
        AuthApiClient.doRequest(context, "POST", "/api/invitations", payload.toString(), wrap(callback));
    }

    /** 邀请预览（允许未登录）：GET /api/invitations/preview?token= */
    public static void previewInvitation(Context context, String token, JsonCallback callback) {
        AuthApiClient.doRequest(context, "GET", "/api/invitations/preview?token=" + ApiEncoding.query(token), null, wrap(callback));
    }

    /** 接受邀请：POST /api/invitations/accept { token, idempotencyKey } */
    public static void acceptInvitation(Context context, String token, String idempotencyKey, JsonCallback callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("token", token);
        payload.addProperty("idempotencyKey", idempotencyKey);
        AuthApiClient.doRequest(context, "POST", "/api/invitations/accept", payload.toString(), wrap(callback));
    }

    // ===== 解除关系 =====

    /** 解绑（目标冻结+小记私有归档）：POST /api/relationships/{id}/unbind */
    public static void unbindRelationship(Context context, String relationshipId, String idempotencyKey, JsonCallback callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("idempotencyKey", idempotencyKey);
        AuthApiClient.doRequest(context, "POST", "/api/relationships/" + relationshipId + "/unbind", payload.toString(), wrap(callback));
    }

    // ===== 共同小记 =====

    /** 小记时间线：GET /api/diary（query 可空，如 "month=2026-10"） */
    public static void listDiary(Context context, String query, JsonCallback callback) {
        String path = "/api/diary" + (query == null || query.isEmpty() ? "" : "?" + query);
        AuthApiClient.doRequest(context, "GET", path, null, wrap(callback));
    }

    /** 发小记：POST /api/diary { body, occurredOn, moodCode?, mediaIds?, idempotencyKey } */
    public static void createDiary(Context context, JsonObject payload, JsonCallback callback) {
        AuthApiClient.doRequest(context, "POST", "/api/diary", payload.toString(), wrap(callback));
    }

    /** 空间背景：GET /api/spaces/current/diary-theme */
    public static void getDiaryTheme(Context context, JsonCallback callback) {
        AuthApiClient.doRequest(context, "GET", "/api/spaces/current/diary-theme", null, wrap(callback));
    }

    // ===== 当前空间上下文 =====

    /** 当前共享空间绑定（GET /api/spaces/current/diary-context 的 data）；未绑定为 null，不伪造默认空间 */
    public static final class DiaryContext {
        public final String spaceId;
        /** 个人空间/未开周期时为 null */
        public final String cycleId;
        /** 服务端契约：relationshipVersion 当前即 cycleId */
        public final String relationshipVersion;

        private DiaryContext(String spaceId, String cycleId, String relationshipVersion) {
            this.spaceId = spaceId;
            this.cycleId = cycleId;
            this.relationshipVersion = relationshipVersion;
        }

        /** data 缺少 spaceId 视为异常响应，返回 null 交由调用方按错误处理 */
        static DiaryContext fromData(JsonObject data) {
            if (data == null) return null;
            String spaceId = optionalText(data, "spaceId");
            if (spaceId == null || spaceId.isEmpty()) return null;
            return new DiaryContext(spaceId, optionalText(data, "cycleId"), optionalText(data, "relationshipVersion"));
        }
    }

    public interface DiaryContextCallback {
        /** context 为 null 表示当前没有绑定的共同空间（data: null），与错误严格区分 */
        void onSuccess(DiaryContext context);
        void onError(ApiError error);
    }

    /**
     * 当前共享空间绑定：GET /api/spaces/current/diary-context。
     * 调用线程捕获会话代次，换号/换服务器后的迟到响应不会触发回调。
     */
    public static void getDiaryContext(Context context, DiaryContextCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                "GET", "/api/spaces/current/diary-context", null, null, wrapDiaryContext(callback));
    }

    static AuthApiClient.RawCallback wrapDiaryContext(final DiaryContextCallback callback) {
        return new AuthApiClient.RawCallback() {
            @Override
            public void onSuccess(String json) {
                if (callback == null) return;
                try {
                    JsonObject body = JsonParser.parseString(json).getAsJsonObject();
                    boolean ok = body.has("ok") && !body.get("ok").isJsonNull() && body.get("ok").getAsBoolean();
                    if (!ok) {
                        callback.onError(ApiError.parse(200, json));
                        return;
                    }
                    if (body.has("data") && body.get("data").isJsonObject()) {
                        DiaryContext parsed = DiaryContext.fromData(body.getAsJsonObject("data"));
                        if (parsed == null) {
                            callback.onError(ApiError.plain(200, "diary-context 响应异常"));
                            return;
                        }
                        callback.onSuccess(parsed);
                    } else if (body.has("data") && !body.get("data").isJsonNull()) {
                        // data 非对象且非 null（如字符串/数字）：协议破坏，不能误判成“未绑定”
                        callback.onError(ApiError.plain(200, "diary-context 响应异常"));
                    } else {
                        callback.onSuccess(null);
                    }
                } catch (Exception e) {
                    callback.onError(ApiError.plain(200, "diary-context 响应解析失败"));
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
        };
    }

    private static String optionalText(JsonObject object, String member) {
        return object.has(member) && object.get(member).isJsonPrimitive()
                ? object.get(member).getAsString() : null;
    }

    /** 保存背景：PATCH /api/spaces/current/diary-theme { kind, templateId?, overlay?, expectedVersion } */
    public static void saveDiaryTheme(Context context, JsonObject payload, JsonCallback callback) {
        AuthApiClient.doRequest(context, "PATCH", "/api/spaces/current/diary-theme", payload.toString(), wrap(callback));
    }

    // ===== 内部 =====

    /** 拆 { ok, data } 信封；空 data（如解绑返回）兜底为空对象 */
    private static AuthApiClient.RawCallback wrap(JsonCallback callback) {
        return new AuthApiClient.RawCallback() {
            @Override
            public void onSuccess(String json) {
                try {
                    JsonObject body = JsonParser.parseString(json).getAsJsonObject();
                    if (body.has("data") && body.get("data").isJsonObject()) {
                        callback.onSuccess(body.getAsJsonObject("data"));
                    } else {
                        callback.onSuccess(new JsonObject());
                    }
                } catch (Exception e) {
                    callback.onError("响应解析失败");
                }
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        };
    }
}
