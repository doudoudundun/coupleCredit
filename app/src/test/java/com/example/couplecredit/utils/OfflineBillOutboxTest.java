package com.example.couplecredit.utils;

import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.AuthApiModels;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class OfflineBillOutboxTest {

    @Test
    public void isRetryableErrorClassifiesTransportAndServerErrors() {
        assertTrue(OfflineBillOutbox.isRetryableError(ApiError.transport("timeout")));
        assertTrue(OfflineBillOutbox.isRetryableError(ApiError.plain(503, "unavailable")));
        assertTrue(OfflineBillOutbox.isRetryableError(ApiError.plain(429, "too many requests")));
        assertTrue(OfflineBillOutbox.isRetryableError(ApiError.plain(408, "request timeout")));

        assertFalse(OfflineBillOutbox.isRetryableError(ApiError.plain(400, "validation failed")));
        assertFalse(OfflineBillOutbox.isRetryableError(ApiError.plain(401, "unauthorized")));
        assertFalse(OfflineBillOutbox.isRetryableError(ApiError.plain(403, "forbidden")));
        assertTrue(OfflineBillOutbox.isAuthInterruption(ApiError.plain(401, "unauthorized")));
    }

    @Test
    public void enqueueDeduplicatesByKeyAndSerializesRoundTrip() {
        AuthApiModels.CreateBillRequest req1 = new AuthApiModels.CreateBillRequest(
                1, "自己", null, "咖啡", "饮品", 18.5, "2026-12-30", "09:10:00", 0);
        req1.idempotencyKey = "bill-dup-1";

        AuthApiModels.CreateBillRequest req1Updated = new AuthApiModels.CreateBillRequest(
                1, "自己", null, "美式咖啡", "饮品", 21.0, "2026-12-30", "09:11:00", 0);
        req1Updated.idempotencyKey = "bill-dup-1";

        AuthApiModels.CreateBillRequest req2 = new AuthApiModels.CreateBillRequest(
                1, "共同", null, "报销", "工资", 120.0, "2026-12-30", "10:00:00", 1);
        req2.idempotencyKey = "bill-inc-2";

        List<OfflineBillOutbox.PendingBill> queue = OfflineBillOutbox.enqueueInMemory(new ArrayList<>(), req1, 1000L);
        queue = OfflineBillOutbox.enqueueInMemory(queue, req1Updated, 2000L);
        queue = OfflineBillOutbox.enqueueInMemory(queue, req2, 3000L);

        assertEquals(2, queue.size());
        assertEquals("美式咖啡", queue.get(0).payload.title);
        assertEquals(21.0, queue.get(0).payload.amount, 0.001);

        String json = OfflineBillOutbox.serializeQueueJson(queue);
        List<OfflineBillOutbox.PendingBill> parsed = OfflineBillOutbox.parseQueueJson(json);
        assertEquals(2, parsed.size());
        assertEquals("bill-dup-1", parsed.get(0).idempotencyKey);
        assertNotNull(parsed.get(1).payload);
        assertEquals(120.0, parsed.get(1).payload.amount, 0.001);

        OfflineBillOutbox.Summary summary = OfflineBillOutbox.summarize(parsed);
        assertEquals(2, summary.count);
        assertEquals(21.0, summary.expenseTotal, 0.001);
        assertEquals(120.0, summary.incomeTotal, 0.001);
        assertEquals(0, summary.permanentFailureCount);

        List<OfflineBillOutbox.PendingBill> afterRemove = OfflineBillOutbox.removeInMemory(parsed, "bill-dup-1");
        assertEquals(1, afterRemove.size());
        assertEquals("bill-inc-2", afterRemove.get(0).idempotencyKey);
    }
}
