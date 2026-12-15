package com.example.couplecredit.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 预算响应解析：total 为 null 表示「未设总预算」，不能当成 0；
 * used 是整数分、amount 是元；relationshipId 缺失按私人范围处理。
 */
public class BudgetApiClientTest {

    private static final class Capture implements BudgetApiClient.BudgetCallback {
        FinanceModels.BudgetSnapshot snapshot;
        ApiError error;

        @Override
        public void onSuccess(FinanceModels.BudgetSnapshot value) {
            snapshot = value;
        }

        @Override
        public void onError(ApiError value) {
            error = value;
        }
    }

    private static Capture parse(String json) {
        Capture capture = new Capture();
        FinanceModels.BudgetSnapshot snapshot = BudgetApiClient.parseSnapshot(json, 2026, 10, capture);
        if (snapshot != null) capture.snapshot = snapshot;
        return capture;
    }

    @Test
    public void readsTotalAndCategoryLines() {
        Capture capture = parse("{\"ok\":true,\"data\":{\"year\":2026,\"month\":10,\"relationshipId\":7,"
                + "\"total\":{\"amount\":2000.5,\"used\":123456},"
                + "\"categories\":[{\"categoryId\":\"c1\",\"name\":\"餐饮\",\"icon\":{\"type\":\"emoji\",\"value\":\"🍜\"},"
                + "\"status\":\"active\",\"amount\":800,\"used\":32000}]}}");

        assertNull(capture.error);
        assertNotNull(capture.snapshot);
        assertTrue(capture.snapshot.isShared());
        assertEquals(200050L, capture.snapshot.total.amountFen());
        assertEquals(123456L, capture.snapshot.total.usedFen);
        assertEquals(1, capture.snapshot.categories.size());
        FinanceModels.BudgetLine line = capture.snapshot.categories.get(0);
        assertEquals("c1", line.categoryId);
        assertEquals("餐饮", line.name);
        assertEquals("🍜", line.icon.display(""));
        assertEquals(80000L, line.amountFen());
        assertEquals(32000L, line.usedFen);
        assertEquals(line, capture.snapshot.byCategoryId().get("c1"));
    }

    @Test
    public void nullTotalMeansNoBudgetNotZero() {
        Capture capture = parse("{\"ok\":true,\"data\":{\"year\":2026,\"month\":10,\"total\":null,"
                + "\"categories\":[]}}");
        assertNull(capture.error);
        assertNull("未设总预算必须是 null，0 会被误读成已设预算", capture.snapshot.total);
        assertFalse(capture.snapshot.isShared());
        assertTrue(capture.snapshot.categories.isEmpty());
    }

    @Test
    public void missingDataIsAnErrorNotEmptyResult() {
        Capture capture = parse("{\"ok\":true}");
        assertNotNull(capture.error);
        assertNull(capture.snapshot);
    }

    @Test
    public void okFalseIsDeliveredAsError() {
        Capture capture = parse("{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"登录已失效\"}}");
        assertNotNull(capture.error);
        assertEquals("UNAUTHORIZED", capture.error.code);
    }

    @Test
    public void brokenJsonIsReportedInsteadOfCrashing() {
        Capture capture = parse("not json");
        assertNotNull(capture.error);
        assertNull(capture.snapshot);
    }

    @Test
    public void amountIsReadAsDecimalNotFloatNoise() {
        // 12.30 用 double 解析会是 12.300000000000001，必须走 BigDecimal
        Capture capture = parse("{\"ok\":true,\"data\":{\"total\":{\"amount\":12.30,\"used\":0},\"categories\":[]}}");
        assertEquals(1230L, capture.snapshot.total.amountFen());
    }
}
