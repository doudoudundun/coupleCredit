package com.example.couplecredit.api;

import com.google.gson.JsonObject;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ApiErrorTest {

    @Test
    public void parseKeepsStructuredContractFields() {
        ApiError error = ApiError.parse(409, "{\"ok\":false,\"error\":{\"code\":\"VERSION_CONFLICT\","
                + "\"message\":\"内容已被修改，请刷新后重试\",\"requestId\":\"req-42\","
                + "\"currentVersion\":7,\"entityType\":\"goal\","
                + "\"fieldErrors\":{\"title\":\"标题不能为空\"}}}");

        assertEquals(409, error.httpStatus);
        assertTrue(error.hasCode("VERSION_CONFLICT"));
        assertEquals("内容已被修改，请刷新后重试", error.message);
        assertEquals("req-42", error.requestId);
        assertEquals(Long.valueOf(7), error.currentVersion);
        assertEquals("标题不能为空", error.fieldErrors.get("title"));
        assertEquals("goal", error.details().get("entityType").getAsString());
        assertEquals("VERSION_CONFLICT", error.details().get("code").getAsString());
        assertEquals("内容已被修改，请刷新后重试", error.legacyMessage());
    }

    @Test
    public void newCodeBranchesByCodeInsteadOfChineseText() {
        ApiError conflict = ApiError.parse(409, "{\"ok\":false,\"error\":{\"code\":\"VERSION_CONFLICT\",\"message\":\"任意文案\"}}");
        ApiError validation = ApiError.parse(422, "{\"ok\":false,\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"任意文案\"}}");

        assertTrue(conflict.hasCode("VERSION_CONFLICT"));
        assertTrue(validation.hasCode("VALIDATION_ERROR"));
        assertFalse(conflict.hasCode(validation.code));
        assertEquals("任意文案", conflict.message); // 同文案也能按 code 区分
    }

    @Test
    public void nonJsonBodyDegradesToFallbackWithoutCode() {
        ApiError error = ApiError.parse(502, "<html>Bad Gateway</html>");

        assertEquals(502, error.httpStatus);
        assertNull(error.code);
        assertNull(error.message);
        assertTrue(error.fieldErrors.isEmpty());
        assertNull(error.details());
        assertEquals("<html>Bad Gateway</html>", error.legacyMessage());
    }

    @Test
    public void emptyBodyFallsBackToHttpStatusText() {
        assertEquals("HTTP 500", ApiError.parse(500, "").legacyMessage());
        assertEquals("HTTP 500", ApiError.parse(500, null).legacyMessage());
        assertEquals(500, ApiError.parse(500, null).httpStatus);
    }

    @Test
    public void transportErrorCarriesExceptionMessage() {
        assertEquals("Connection refused", ApiError.transport("Connection refused").legacyMessage());
        assertEquals(-1, ApiError.transport("Connection refused").httpStatus);
        assertEquals(ApiError.DEFAULT_ERROR, ApiError.transport(null).legacyMessage());
        assertEquals(ApiError.DEFAULT_ERROR, ApiError.transport("  ").legacyMessage());
    }

    @Test
    public void immutableStructuresRejectMutation() {
        ApiError error = ApiError.parse(422, "{\"ok\":false,\"error\":{\"code\":\"VALIDATION_ERROR\","
                + "\"message\":\"字段校验失败\",\"fieldErrors\":{\"title\":\"不能为空\"}}}");

        try {
            error.fieldErrors.put("title", "x");
            throw new AssertionError("fieldErrors 必须不可变");
        } catch (UnsupportedOperationException expected) {
        }

        JsonObject first = error.details();
        first.addProperty("entityType", "mutated");
        assertNotSame(first, error.details());
        assertNull(error.details().get("entityType"));
    }

    @Test
    public void legacyMessageKeepsHistoricalTexts() throws Exception {
        // 旧领域回调依赖的精确文案（与迁移前 AuthApiClient.normalizeErrorMessage 逐字一致）
        assertEquals("库存不足", ApiError.parse(409,
                "{\"ok\":false,\"error\":{\"code\":\"X\",\"message\":\"库存不足\"}}").legacyMessage());
        assertEquals("{\"ok\":false,\"error\":{\"code\":\"X\"}}", ApiError.parse(409,
                "{\"ok\":false,\"error\":{\"code\":\"X\"}}").legacyMessage());
        assertEquals("HTTP 503", ApiError.parse(503, "HTTP 503").legacyMessage());
        assertEquals("服务器响应异常，请重试", ApiError.normalizeErrorMessage("null"));
        assertEquals("服务器响应异常，请重试", ApiError.normalizeErrorMessage(null));
        assertEquals("服务器连接失败，请稍后重试", ApiError.normalizeErrorMessage("  "));
        assertEquals("Connection reset by peer", ApiError.parse(-1, "Connection reset by peer").legacyMessage());
        assertEquals("嵌套", ApiError.parse(200,
                "\"{\\\"ok\\\":false,\\\"error\\\":{\\\"message\\\":\\\"嵌套\\\"}}\"").legacyMessage());
        // 超过 60 字符的非 JSON 兜底被截断
        String longText = new String(new char[80]).replace('\0', 'x');
        assertEquals(longText.substring(0, 60) + "...", ApiError.parse(500, longText).legacyMessage());
    }

    @Test
    public void legacyRawCallbackReceivesIdenticalTextThroughDefaultMethod() {
        final String[] received = new String[1];
        AuthApiClient.RawCallback legacyOnly = new AuthApiClient.RawCallback() {
            @Override
            public void onSuccess(String json) {
            }

            @Override
            public void onError(String message) {
                received[0] = message;
            }
        };

        ApiError error = ApiError.parse(409, "{\"ok\":false,\"error\":{\"code\":\"VERSION_CONFLICT\","
                + "\"message\":\"内容已被修改，请刷新后重试\",\"currentVersion\":3}}");
        legacyOnly.onError(error);

        assertEquals("内容已被修改，请刷新后重试", received[0]);
    }
}
