package com.example.couplecredit.autobill;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PaymentNotificationParserTest {

    @Test
    public void nonWhitelistPackageIsDiscarded() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                "com.other.app", "标题", "已支付¥16.00", null, null);
        assertEquals(PaymentNotificationParser.Kind.DISCARD, result.kind);
        assertEquals("NON_WHITELIST_PACKAGE", result.reason);
    }

    @Test
    public void wechatSinglePaymentParsed() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "已支付¥16.00", null, null);
        assertTrue(result.isCandidate());
        assertEquals("wechat", result.payChannel);
        assertEquals(1600L, result.amountCents);
        assertNull(result.needsReviewReason);
    }

    @Test
    public void wechatFoldedPaymentParsed() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "[3条]微信支付：已支付¥42.50", null, null);
        assertTrue(result.isCandidate());
        assertEquals(4250L, result.amountCents);
        assertEquals("wechat", result.payChannel);
    }

    @Test
    public void wechatTransferToMerchantParsed() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "向张三付款12.00元", null, null);
        assertTrue(result.isCandidate());
        assertEquals(1200L, result.amountCents);
        assertEquals("张三", result.merchant);
    }

    @Test
    public void alipayExpenseParsed() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_ALIPAY, "支付宝", "你有一笔12.50元的支出", null, null);
        assertTrue(result.isCandidate());
        assertEquals("alipay", result.payChannel);
        assertEquals(1250L, result.amountCents);
    }

    @Test
    public void alipayPaymentToMerchantParsed() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_ALIPAY, "支付宝", "向星巴克付款32.00元", null, null);
        assertTrue(result.isCandidate());
        assertEquals(3200L, result.amountCents);
        assertEquals("星巴克", result.merchant);
    }

    @Test
    public void marketingCouponNoiseIsIgnored() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "领券中心：5元优惠券等你来领", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, result.kind);
        assertEquals("MARKETING_NOISE", result.reason);
    }

    @Test
    public void transferMarkedNeedsReview() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "你有一笔转账，金额¥100.00", null, null);
        assertTrue(result.isCandidate());
        assertEquals("转账", result.needsReviewReason);
    }

    @Test
    public void redPacketMarkedNeedsReview() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "收到一个红包¥8.88", null, null);
        assertTrue(result.isCandidate());
        assertEquals("红包", result.needsReviewReason);
        assertEquals(1, result.incomeType);
    }

    @Test
    public void cardAndPhoneNumbersAreRedacted() {
        String input = "卡号6222 0202-0011 2233 445 手机138-1234-5678 已支付¥16.00";
        String redacted = PaymentNotificationParser.redactSensitiveText(input);
        assertFalse(redacted.contains("6222 0202"));
        assertTrue(redacted.contains("6222****3445"));
        assertFalse(redacted.contains("138-1234-5678"));
        assertTrue(redacted.contains("138****5678"));
    }

    @Test
    public void commaAmountsUsdOrdinaryChatAndMultipleAmountsHandledSafely() {
        PaymentNotificationParser.Result commaAmount = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "已支付¥1,234.56", null, null);
        assertTrue(commaAmount.isCandidate());
        assertEquals(123456L, commaAmount.amountCents);

        PaymentNotificationParser.Result usdOnly = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "已支付 $12.50", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, usdOnly.kind);
        assertEquals("NO_AMOUNT", usdOnly.reason);

        PaymentNotificationParser.Result chatMsg = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "同事群", "刚才微信支付50元吃饭", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, chatMsg.kind);
        assertEquals("NOT_PAYMENT", chatMsg.reason);

        PaymentNotificationParser.Result alipayNoise = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_ALIPAY, "支付宝", "支付宝伴你出行 ¥5.00", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, alipayNoise.kind);

        PaymentNotificationParser.Result multiAmount = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "[2条]微信支付：已支付¥12.00；已支付¥18.50", null, null);
        assertTrue(multiAmount.isCandidate());
        assertEquals(1200L, multiAmount.amountCents);
        assertEquals("识别出多个金额", multiAmount.needsReviewReason);
    }

    @Test
    public void notificationEventRefIsStableAndDistinguishesPostTime() {
        String a = PaymentNotificationParser.buildNotificationEventRef(
                PaymentNotificationParser.PACKAGE_WECHAT, "0|com.tencent.mm|1|null|10000", 1732752000000L, 1600L);
        String b = PaymentNotificationParser.buildNotificationEventRef(
                PaymentNotificationParser.PACKAGE_WECHAT, "0|com.tencent.mm|1|null|10000", 1732752000000L, 1600L);
        String c = PaymentNotificationParser.buildNotificationEventRef(
                PaymentNotificationParser.PACKAGE_WECHAT, "0|com.tencent.mm|1|null|10000", 1732752010000L, 1600L);
        assertTrue(a.startsWith("notif:"));
        assertEquals(a, b);
        assertFalse(a.equals(c));
    }

    @Test
    public void dedupeCacheUses120SecondWindow() {
        PaymentNotificationParser.DedupeCache cache = new PaymentNotificationParser.DedupeCache(120_000L);
        long base = 1_000_000L;
        assertFalse(cache.isDuplicate("k", base));
        // 窗口内重复
        assertTrue(cache.isDuplicate("k", base + 60_000L));
        // 超过窗口后放行
        assertFalse(cache.isDuplicate("k", base + 120_001L));
        // 不同键互不影响
        assertFalse(cache.isDuplicate("other", base + 120_001L));
    }

    @Test
    public void candidateExposesDedupeKey() {
        PaymentNotificationParser.Result result = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_ALIPAY, "支付宝", "你有一笔12.50元的支出", null, null);
        assertTrue(result.isCandidate());
        assertNotNull(result.dedupeKey());
        assertTrue(result.dedupeKey().contains("1250"));
        assertEquals(1250, (int) (result.amount() * 100));
    }

    @Test
    public void foreignCurrencyGroupChatPrefixAndIncomeDirectionAreGuarded() {
        // P1 #1：外币金额不得按人民币入账
        PaymentNotificationParser.Result jpy = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "向便利店付款¥12.34 JPY", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, jpy.kind);
        assertEquals("FOREIGN_CURRENCY", jpy.reason);

        // P1 #1：以官方标题开头的群名不得通过检查
        PaymentNotificationParser.Result fakeGroup = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付讨论群", "已支付¥20.00", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, fakeGroup.kind);
        assertEquals("NOT_PAYMENT", fakeGroup.reason);

        PaymentNotificationParser.Result serviceGroup = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "服务通知群", "已支付¥20.00", null, null);
        assertEquals(PaymentNotificationParser.Kind.IGNORE, serviceGroup.kind);
        assertEquals("NOT_PAYMENT", serviceGroup.reason);

        // 带折叠计数后缀的官方标题仍可通过
        PaymentNotificationParser.Result foldedOfficial = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "[2条]微信支付(2)", "已支付¥20.00", null, null);
        assertTrue(foldedOfficial.isCandidate());
        assertEquals(2000L, foldedOfficial.amountCents);

        // P1 #1：支出文案中的「收款方」不得误判为收入
        PaymentNotificationParser.Result payeeExpense = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_ALIPAY, "支付宝", "向星巴克付款¥32.00 收款方：星巴克", null, null);
        assertTrue(payeeExpense.isCandidate());
        assertEquals(0, payeeExpense.incomeType);
        assertNull(payeeExpense.needsReviewReason);

        // P1 #1：收支短语并存标人工核对
        PaymentNotificationParser.Result conflict = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "已支付¥20.00 收款到账¥20.00", null, null);
        assertTrue(conflict.isCandidate());
        assertEquals(0, conflict.incomeType);
        assertEquals("收支方向需核对", conflict.needsReviewReason);

        // 正常收入仍识别为 1
        PaymentNotificationParser.Result income = PaymentNotificationParser.parse(
                PaymentNotificationParser.PACKAGE_WECHAT, "微信支付", "收到转账¥50.00", null, null);
        assertTrue(income.isCandidate());
        assertEquals(1, income.incomeType);
    }

    @Test
    public void groupSummaryDeduperPreventsMissedOnlySummaryAndDropsDuplicatePair() {
        PaymentNotificationParser.GroupSummaryDeduper deduper =
                new PaymentNotificationParser.GroupSummaryDeduper(5_000L);
        String key = "scopeA|com.tencent.mm|1600|key1";

        // 场景 1：仅收到含真实交易的摘要通知（无子通知），必须放行
        assertFalse(deduper.isDuplicateSummaryPair(key, true, 1_000L));

        // 场景 2：随后 20ms 到达同交易子通知，1:1 消费摘要并去重跳过
        assertTrue(deduper.isDuplicateSummaryPair(key, false, 1_020L));

        // 场景 3：先到子通知，20ms 后到同交易摘要 → 子通知放行、摘要去重
        String key2 = "scopeA|com.tencent.mm|2500|key2";
        assertFalse(deduper.isDuplicateSummaryPair(key2, false, 2_000L));
        assertTrue(deduper.isDuplicateSummaryPair(key2, true, 2_020L));

        // 场景 4：连续两笔相同金额的真实非摘要子通知间隔 1 秒，均放行不误杀
        String key3 = "scopeA|com.tencent.mm|1200|key3";
        assertFalse(deduper.isDuplicateSummaryPair(key3, false, 3_000L));
        assertFalse(deduper.isDuplicateSummaryPair(key3, false, 4_000L));

        // 场景 5：超过 5 秒窗口后新摘要正常放行
        assertFalse(deduper.isDuplicateSummaryPair(key3, true, 9_500L));
    }
}
