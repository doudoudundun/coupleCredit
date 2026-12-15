package com.example.couplecredit.api;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SpaceApiClientDiaryContextTest {

    private static final class Captured implements SpaceApiClient.DiaryContextCallback {
        final AtomicReference<SpaceApiClient.DiaryContext> context = new AtomicReference<>();
        final AtomicReference<ApiError> error = new AtomicReference<>();
        boolean successCalled;

        @Override
        public void onSuccess(SpaceApiClient.DiaryContext context) {
            successCalled = true;
            this.context.set(context);
        }

        @Override
        public void onError(ApiError error) {
            this.error.set(error);
        }
    }

    @Test
    public void boundContextParsesTypedFields() {
        Captured captured = new Captured();
        SpaceApiClient.wrapDiaryContext(captured).onSuccess(
                "{\"ok\":true,\"data\":{\"spaceId\":\"sp-abc\",\"cycleId\":\"cyc-123\","
                        + "\"relationshipVersion\":\"cyc-123\"}}");

        assertTrue(captured.successCalled);
        assertNull(captured.error.get());
        assertEquals("sp-abc", captured.context.get().spaceId);
        assertEquals("cyc-123", captured.context.get().cycleId);
        // 服务端契约：relationshipVersion 当前即 cycleId
        assertEquals("cyc-123", captured.context.get().relationshipVersion);
    }

    @Test
    public void unboundDataIsNullAndDistinctFromError() {
        Captured captured = new Captured();
        SpaceApiClient.wrapDiaryContext(captured).onSuccess("{\"ok\":true,\"data\":null}");

        assertTrue(captured.successCalled);
        assertNull(captured.context.get());
        assertNull(captured.error.get());
    }

    @Test
    public void nonObjectNonNullDataIsRejectedInsteadOfUnbound() {
        // data 为字符串/数字：协议破坏，必须报响应异常，不能误判成“未绑定”
        for (String json : new String[]{
                "{\"ok\":true,\"data\":\"sp-abc\"}",
                "{\"ok\":true,\"data\":5}",
                "{\"ok\":true,\"data\":true}"}) {
            Captured captured = new Captured();
            SpaceApiClient.wrapDiaryContext(captured).onSuccess(json);

            assertTrue("非对象 data 必须报错: " + json, captured.error.get() != null);
            assertTrue("不能回调未绑定: " + json, !captured.successCalled);
            assertTrue(captured.error.get().legacyMessage().contains("diary-context"));
        }
    }

    @Test
    public void cycleIdMayBeNullForSpacesWithoutCycle() {
        Captured captured = new Captured();
        SpaceApiClient.wrapDiaryContext(captured).onSuccess(
                "{\"ok\":true,\"data\":{\"spaceId\":\"sp-personal\",\"cycleId\":null}}");

        assertEquals("sp-personal", captured.context.get().spaceId);
        assertNull(captured.context.get().cycleId);
    }

    @Test
    public void errorEnvelopeDeliversStructuredError() {
        Captured captured = new Captured();
        SpaceApiClient.wrapDiaryContext(captured).onSuccess(
                "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"未登录\"}}");

        assertTrue(!captured.successCalled);
        assertTrue(captured.error.get().hasCode("UNAUTHORIZED"));
        assertEquals("未登录", captured.error.get().message);
    }

    @Test
    public void transportErrorPassesStructuredObjectThrough() {
        Captured captured = new Captured();
        ApiError error = ApiError.parse(503, "");
        SpaceApiClient.wrapDiaryContext(captured).onError(error);

        assertSame(error, captured.error.get());
    }

    @Test
    public void missingSpaceIdIsRejectedInsteadOfFabricated() {
        Captured captured = new Captured();
        SpaceApiClient.wrapDiaryContext(captured).onSuccess(
                "{\"ok\":true,\"data\":{\"cycleId\":\"cyc-1\"}}");

        assertNull(captured.context.get());
        assertTrue(captured.error.get() != null);
        assertTrue(captured.error.get().legacyMessage().contains("diary-context"));
    }

    @Test
    public void garbageBodyIsARecoverableError() {
        Captured captured = new Captured();
        SpaceApiClient.wrapDiaryContext(captured).onSuccess("<html>502</html>");

        assertNull(captured.context.get());
        assertTrue(captured.error.get() != null);
        assertTrue(captured.error.get().legacyMessage().contains("diary-context"));
    }
}
