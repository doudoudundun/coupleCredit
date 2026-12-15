package com.example.couplecredit.autobill;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AutoBillLocalStoreTest {

    /** 内存 Map 版 KeyValueStore，供 JVM 单测使用。 */
    private static final class MemoryKeyValueStore implements KeyValueStore {
        private final Map<String, String> map = new HashMap<>();

        @Override
        public String getString(String key, String defaultValue) {
            return map.containsKey(key) ? map.get(key) : defaultValue;
        }

        @Override
        public void putString(String key, String value) {
            map.put(key, value);
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            return map.containsKey(key) ? "true".equals(map.get(key)) : defaultValue;
        }

        @Override
        public void putBoolean(String key, boolean value) {
            map.put(key, String.valueOf(value));
        }

        @Override
        public void remove(String key) {
            map.remove(key);
        }
    }

    private static AutoBillLocalStore.LocalDraft makeDraft(String id,
                                                          String eventRef,
                                                          String channel,
                                                          long amountCents,
                                                          String merchant,
                                                          long occurredAtMs) {
        AutoBillLocalStore.LocalDraft draft = new AutoBillLocalStore.LocalDraft();
        draft.id = id;
        draft.eventRef = eventRef;
        draft.payChannel = channel;
        draft.amountCents = amountCents;
        draft.incomeType = 0;
        draft.merchant = merchant;
        draft.title = merchant != null ? merchant : "微信支付";
        draft.rawExcerpt = "已支付";
        draft.suggestedType = "其他";
        draft.occurredAtMs = occurredAtMs;
        draft.occurredDate = "2026-12-01";
        draft.occurredTime = "12:00:00";
        draft.createdAtMs = occurredAtMs;
        return draft;
    }

    @Test
    public void probeLogRingBufferCapsAtThirtyAndExports() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        for (int i = 1; i <= 35; i++) {
            store.appendProbeLog("log-" + i);
        }
        List<String> logs = store.getProbeLogs();
        assertEquals(30, logs.size());
        assertEquals("log-35", logs.get(0)); // 最新在前
        assertEquals("log-6", logs.get(logs.size() - 1)); // 最旧保留

        String exported = store.exportProbeLogsText();
        assertTrue(exported.contains("log-35"));
        assertFalse(exported.contains("log-5"));
    }

    @Test
    public void clearProbeLogsEmptiesEverything() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        store.appendProbeLog("a");
        store.appendProbeLog("b");
        store.clearProbeLogs();
        assertTrue(store.getProbeLogs().isEmpty());
        assertEquals("", store.exportProbeLogsText());
    }

    @Test
    public void defaultsAreSafe() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        assertFalse(store.isEnabled());
        assertFalse(store.isProbeOnly());
        assertTrue(store.getPendingDrafts().isEmpty());
        assertEquals(0, store.getDroppedDraftCount());
    }

    @Test
    public void saveDraftKeepsNewestFirstCapsAtHundredAndTracksDrops() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        for (int i = 1; i <= 105; i++) {
            AutoBillLocalStore.LocalDraft draft = makeDraft(
                    "id-" + i,
                    "notif:evt-" + i,
                    "wechat",
                    100L * i,
                    "商户" + i,
                    1_700_000_000_000L + i * 1_000L);
            assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(draft));
        }

        List<AutoBillLocalStore.LocalDraft> pending = store.getPendingDrafts();
        assertEquals(100, pending.size());
        assertEquals("id-105", pending.get(0).id);
        assertEquals("id-6", pending.get(pending.size() - 1).id);
        assertEquals(5, store.getDroppedDraftCount());

        store.resetDroppedDraftCount();
        assertEquals(0, store.getDroppedDraftCount());

        assertTrue(store.removeDraft("id-105"));
        assertEquals(99, store.getPendingDrafts().size());
        assertFalse(store.removeDraft("not-exist"));
    }

    @Test
    public void duplicateEventRefRejectedEvenAfterDraftRemoval() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        AutoBillLocalStore.LocalDraft first = makeDraft(
                "d-1", "notif:same-ref", "wechat", 1600L, "瑞幸咖啡", 1_700_000_000_000L);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(first));
        assertEquals(AutoBillLocalStore.SaveDraftResult.DUPLICATE_EVENT,
                store.saveDraftIfNew(makeDraft("d-2", "notif:same-ref", "wechat", 1600L, "瑞幸咖啡", 1_700_000_001_000L)));

        assertTrue(store.removeDraft("d-1"));
        assertTrue(store.getPendingDrafts().isEmpty());

        // 已确认/忽略过的同一 eventRef 不得再次入箱
        assertEquals(AutoBillLocalStore.SaveDraftResult.DUPLICATE_EVENT,
                store.saveDraftIfNew(makeDraft("d-3", "notif:same-ref", "wechat", 1600L, "瑞幸咖啡", 1_700_000_002_000L)));
    }

    @Test
    public void softDuplicateWithinTwoMinutesAddsHintWithoutDropping() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        long baseTime = 1_700_000_000_000L;

        AutoBillLocalStore.LocalDraft first = makeDraft("d-1", "notif:e1", "wechat", 1600L, "瑞幸咖啡", baseTime);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(first));
        assertNull(first.needsReviewReason);

        // 60 秒内同渠道同金额同商户：保留草稿并追加软重复提醒，不覆盖原有审阅原因
        AutoBillLocalStore.LocalDraft second = makeDraft("d-2", "notif:e2", "wechat", 1600L, " 瑞幸咖啡 ", baseTime + 60_000L);
        second.needsReviewReason = "识别出多个金额";
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(second));
        assertTrue(second.needsReviewReason.contains("识别出多个金额"));
        assertTrue(second.needsReviewReason.contains("2分钟内存在同金额记录，请核对是否重复"));

        // 超过 120 秒后不应触发软重复提醒
        AutoBillLocalStore.LocalDraft third = makeDraft("d-3", "notif:e3", "wechat", 1600L, "瑞幸咖啡", baseTime + 185_000L);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(third));
        assertNull(third.needsReviewReason);

        // 不同金额不触发软重复
        AutoBillLocalStore.LocalDraft fourth = makeDraft("d-4", "notif:e4", "wechat", 1800L, "瑞幸咖啡", baseTime + 30_000L);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(fourth));
        assertNull(fourth.needsReviewReason);

        // 两侧均无商户且 120 秒内同金额触发软重复；一侧有商户一侧无商户不触发
        AutoBillLocalStore.LocalDraft noMerchant1 = makeDraft("d-5", "notif:e5", "alipay", 2500L, null, baseTime + 10_000L);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(noMerchant1));
        assertNull(noMerchant1.needsReviewReason);

        AutoBillLocalStore.LocalDraft noMerchant2 = makeDraft("d-6", "notif:e6", "alipay", 2500L, "", baseTime + 20_000L);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(noMerchant2));
        assertEquals("2分钟内存在同金额记录，请核对是否重复", noMerchant2.needsReviewReason);

        AutoBillLocalStore.LocalDraft withMerchant = makeDraft("d-7", "notif:e7", "alipay", 2500L, "肯德基", baseTime + 25_000L);
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED, store.saveDraftIfNew(withMerchant));
        assertNull(withMerchant.needsReviewReason);
    }

    @Test
    public void merchantRulesNormalizeKeysIsolateDirectionAndOverwrite() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        store.saveMerchantCategory("  Starbucks  Coffee ", 0, "饮品");
        assertEquals("饮品", store.findMerchantCategory("starbucks coffee", 0));
        assertNull(store.findMerchantCategory("STARBUCKS COFFEE", 1));

        store.saveMerchantCategory("Starbucks Coffee", 0, "餐品");
        assertEquals("餐品", store.findMerchantCategory("  starbucks   coffee", 0));

        store.saveMerchantCategory("   ", 0, "其他");
        assertNull(store.findMerchantCategory("   ", 0));
    }

    @Test
    public void scopedStoresIsolateAccountsAndServerUrls() {
        MemoryKeyValueStore sharedBacking = new MemoryKeyValueStore();
        String scopeA = AutoBillLocalStore.buildScopePrefix(101, "https://a.example.com/");
        String scopeB = AutoBillLocalStore.buildScopePrefix(102, "https://a.example.com");
        String scopeAServer2 = AutoBillLocalStore.buildScopePrefix(101, "https://b.example.com");

        AutoBillLocalStore storeA = new AutoBillLocalStore(sharedBacking, scopeA);
        AutoBillLocalStore storeB = new AutoBillLocalStore(sharedBacking, scopeB);
        AutoBillLocalStore storeAServer2 = new AutoBillLocalStore(sharedBacking, scopeAServer2);

        storeA.setEnabled(true);
        storeA.setProbeOnly(true);
        storeA.appendProbeLog("probe-A");
        storeA.saveMerchantCategory("瑞幸咖啡", 0, "饮品");
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED,
                storeA.saveDraftIfNew(makeDraft("d-a", "notif:shared", "wechat", 1200L, "瑞幸咖啡", 1_700_000_000_000L)));

        assertFalse(storeB.isEnabled());
        assertFalse(storeB.isProbeOnly());
        assertTrue(storeB.getProbeLogs().isEmpty());
        assertTrue(storeB.getPendingDrafts().isEmpty());
        assertNull(storeB.findMerchantCategory("瑞幸咖啡", 0));
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED,
                storeB.saveDraftIfNew(makeDraft("d-b", "notif:shared", "wechat", 1200L, "瑞幸咖啡", 1_700_000_000_000L)));

        assertFalse(storeAServer2.isEnabled());
        assertTrue(storeAServer2.getPendingDrafts().isEmpty());
        assertNull(storeAServer2.findMerchantCategory("瑞幸咖啡", 0));
        assertEquals(AutoBillLocalStore.SaveDraftResult.SAVED,
                storeAServer2.saveDraftIfNew(makeDraft("d-a2", "notif:shared", "wechat", 1200L, "瑞幸咖啡", 1_700_000_000_000L)));
    }
}
