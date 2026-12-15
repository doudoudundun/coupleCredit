package com.example.couplecredit.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 结构化服务端错误：保留 HTTP 状态、业务 code、requestId、当前版本与字段错误等契约信息。
 * 不可变。新代码按 {@link #hasCode} 分支处理，禁止比较中文文案；
 * 旧回调通过 {@link #legacyMessage} 得到与历史实现完全一致的错误文本。
 */
public final class ApiError {
    public static final String DEFAULT_ERROR = "服务器连接失败，请稍后重试";
    public static final String NULL_BODY_ERROR = "服务器响应异常，请重试";

    /** -1 = 传输失败/无 HTTP 响应 */
    public final int httpStatus;
    /** 业务错误 code；服务端未提供时为 null */
    public final String code;
    /** error.message；服务端未提供时为 null */
    public final String message;
    public final String requestId;
    /** 409 版本冲突等场景由服务端带回；无则为 null */
    public final Long currentVersion;
    /** 字段级校验错误；不可变，可为空 map */
    public final Map<String, String> fieldErrors;
    private final JsonObject detailsSnapshot;
    /** 旧文案兼容：等价于旧 RequestResult.text（原始响应摘要/异常信息） */
    private final String rawText;

    private ApiError(int httpStatus, String code, String message, String requestId,
                     Long currentVersion, Map<String, String> fieldErrors, JsonObject details, String rawText) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
        this.requestId = requestId;
        this.currentVersion = currentVersion;
        this.fieldErrors = fieldErrors;
        this.detailsSnapshot = details;
        this.rawText = rawText;
    }

    public boolean hasCode(String expected) {
        return code != null && code.equals(expected);
    }

    public boolean isUnauthorized() {
        return httpStatus == 401;
    }

    /** error 信封的快照（含 requestId/currentVersion/fieldErrors 之外的未知字段）；每次返回防御副本 */
    public JsonObject details() {
        return detailsSnapshot == null ? null : detailsSnapshot.deepCopy();
    }

    /** 旧回调文案：与 AuthApiClient.normalizeErrorMessage 完全一致 */
    public String legacyMessage() {
        return normalizeErrorMessage(rawText);
    }

    /** 从 HTTP 响应体解析；body 为空时回退 “HTTP <status>”，与旧错误文案路径一致 */
    public static ApiError parse(int httpStatus, String body) {
        String rawText = body == null || body.trim().isEmpty() ? ("HTTP " + httpStatus) : body;
        try {
            JsonObject root = JsonParser.parseString(normalizePayload(rawText)).getAsJsonObject();
            if (root.has("error") && root.get("error").isJsonObject()) {
                JsonObject error = root.getAsJsonObject("error");
                Map<String, String> fieldErrors = readFieldErrors(error);
                return new ApiError(httpStatus, stringOrNull(error, "code"), stringOrNull(error, "message"),
                        stringOrNull(error, "requestId"), longOrNull(error, "currentVersion"),
                        fieldErrors, error.deepCopy(), rawText);
            }
        } catch (Exception ignored) {
        }
        return new ApiError(httpStatus, null, null, null, null, Collections.emptyMap(), null, rawText);
    }

    /** 传输失败（连接异常/超时等），无 HTTP 响应 */
    public static ApiError transport(String message) {
        String rawText = message == null || message.trim().isEmpty() ? DEFAULT_ERROR : message;
        return new ApiError(-1, null, null, null, null, Collections.emptyMap(), null, rawText);
    }

    /** 无响应体可解析的明确文案（续期失败、本地解析失败等） */
    public static ApiError plain(int httpStatus, String message) {
        return new ApiError(httpStatus, null, message, null, null, Collections.emptyMap(), null, message);
    }

    @Override
    public String toString() {
        return "ApiError{httpStatus=" + httpStatus + ", code=" + code + ", requestId=" + requestId + "}";
    }

    /** 与旧 AuthApiClient.normalizeErrorMessage 相同的规则；旧领域回调依赖此文案保持不变 */
    public static String normalizeErrorMessage(String rawBody) {
        try {
            if (rawBody == null || rawBody.trim().equals("null")) {
                return NULL_BODY_ERROR;
            }
            JsonObject root = JsonParser.parseString(normalizePayload(rawBody)).getAsJsonObject();
            String message = root.has("error") && root.get("error").isJsonObject()
                    ? stringOrNull(root.getAsJsonObject("error"), "message") : null;
            return extractMessage(message, rawBody);
        } catch (Exception ignored) {
            return extractMessage(null, rawBody);
        }
    }

    static String extractMessage(String errorMessage, String rawBody) {
        if (errorMessage != null && !errorMessage.isEmpty()) {
            return errorMessage;
        }
        String fallback = sanitizeBody(rawBody);
        if (!fallback.isEmpty()) {
            return fallback;
        }
        return DEFAULT_ERROR;
    }

    static String sanitizeBody(String rawBody) {
        if (rawBody == null) {
            return "";
        }
        String trimmed = rawBody.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        trimmed = trimmed.replace('\n', ' ').replace('\r', ' ');
        if (trimmed.length() > 60) {
            return trimmed.substring(0, 60) + "...";
        }
        return trimmed;
    }

    /** 兼容字符串包裹的 JSON 响应（与旧 normalizeJsonPayload 一致） */
    static String normalizePayload(String rawBody) {
        if (rawBody == null) {
            throw new IllegalStateException("响应为空");
        }
        String trimmed = rawBody.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalStateException("响应为空");
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return trimmed;
        }
        if (trimmed.startsWith("\"")) {
            String nested = JsonParser.parseString(trimmed).getAsString().trim();
            if (nested.startsWith("{") || nested.startsWith("[")) {
                return nested;
            }
            throw new IllegalStateException("响应不是 JSON 对象: " + nested);
        }
        throw new IllegalStateException("响应不是 JSON 对象: " + trimmed);
    }

    private static Map<String, String> readFieldErrors(JsonObject error) {
        if (!error.has("fieldErrors") || !error.get("fieldErrors").isJsonObject()) {
            return Collections.emptyMap();
        }
        JsonObject source = error.getAsJsonObject("fieldErrors");
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, com.google.gson.JsonElement> entry : source.entrySet()) {
            if (entry.getValue() != null && entry.getValue().isJsonPrimitive()) {
                result.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static String stringOrNull(JsonObject object, String member) {
        return object.has(member) && object.get(member).isJsonPrimitive()
                ? object.get(member).getAsString() : null;
    }

    private static Long longOrNull(JsonObject object, String member) {
        if (object.has(member) && object.get(member).isJsonPrimitive()) {
            try {
                return object.get(member).getAsLong();
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }
}
