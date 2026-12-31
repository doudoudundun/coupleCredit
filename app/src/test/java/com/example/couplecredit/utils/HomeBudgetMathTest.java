package com.example.couplecredit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HomeBudgetMathTest {

    @Test
    public void returnsNullWhenNoBudgetLimit() {
        assertNull(HomeBudgetMath.compute(0L, 12000L, false, 2027, 1, 2027, 1, 10));
        assertNull(HomeBudgetMath.compute(-100L, 12000L, true, 2027, 1, 2027, 1, 10));
    }

    @Test
    public void computesOkToneAndDailyAllowanceForCurrentMonth() {
        HomeBudgetMath.Summary s = HomeBudgetMath.compute(
                300_000L, 100_000L, true,
                2027, 1, 2027, 1, 12); // 31 - 12 + 1 = 20 days
        assertNotNull(s);
        assertEquals(HomeBudgetMath.Tone.OK, s.tone);
        assertEquals(33, s.percent);
        assertEquals(33, s.barPercent);
        assertEquals(200_000L, s.remainingFen);
        assertEquals(20, s.remainingDaysInMonth);
        assertEquals(10_000L, s.dailyAllowanceFen);
        assertEquals("已用 33%", s.statusLabel);
        assertEquals("剩余 ¥2,000.00", s.headlineText);
        assertTrue(s.detailText.contains("剩 20 天日均 ¥100.00"));
    }

    @Test
    public void computesWarnAndOverTonesProperly() {
        HomeBudgetMath.Summary warn = HomeBudgetMath.compute(
                100_000L, 80_000L, false,
                2027, 1, 2027, 1, 31);
        assertNotNull(warn);
        assertEquals(HomeBudgetMath.Tone.WARN, warn.tone);
        assertEquals(1, warn.remainingDaysInMonth);
        assertEquals(20_000L, warn.dailyAllowanceFen);

        HomeBudgetMath.Summary over = HomeBudgetMath.compute(
                100_000L, 112_500L, true,
                2027, 1, 2027, 1, 20);
        assertNotNull(over);
        assertEquals(HomeBudgetMath.Tone.OVER, over.tone);
        assertEquals(100, over.barPercent);
        assertEquals(12_500L, over.overFen);
        assertEquals(-1L, over.dailyAllowanceFen);
        assertEquals("超支 13%", over.statusLabel);
        assertEquals("超支 ¥125.00", over.headlineText);
        assertEquals("已用 ¥1,125.00 / 预算 ¥1,000.00", over.detailText);
    }

    @Test
    public void omitsDailyAllowanceForPastMonths() {
        HomeBudgetMath.Summary past = HomeBudgetMath.compute(
                200_000L, 150_000L, false,
                2026, 12, 2027, 1, 5);
        assertNotNull(past);
        assertEquals(0, past.remainingDaysInMonth);
        assertEquals(-1L, past.dailyAllowanceFen);
        assertEquals("已用 ¥1,500.00 / 预算 ¥2,000.00", past.detailText);
    }

    @Test
    public void handlesLeapYearDaysInMonth() {
        assertEquals(29, HomeBudgetMath.daysInMonth(2024, 2));
        assertEquals(28, HomeBudgetMath.daysInMonth(2027, 2));
        assertEquals(31, HomeBudgetMath.daysInMonth(2027, 1));
    }
}
