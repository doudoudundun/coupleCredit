package com.example.couplecredit.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 预算金额口径：服务端 amount 为「元」、used 为「分」，null/0 = 删除。
 * 这里固定住三条容易写错的行为：留空是清空而不是 0 元、超两位小数必须拦下、
 * 进度条不因超支而溢出。
 */
public class BudgetMathTest {

    @Test
    public void blankMeansClearNotZero() {
        assertEquals(BudgetMath.Status.EMPTY, BudgetMath.parse(null).status);
        assertEquals(BudgetMath.Status.EMPTY, BudgetMath.parse("").status);
        assertEquals(BudgetMath.Status.EMPTY, BudgetMath.parse("   ").status);
        assertNull("空输入必须作为清空提交（null），不能变成 0", BudgetMath.parse("").yuanOrNull());
    }

    @Test
    public void zeroAndNegativeAreInvalidNotClear() {
        // 0 元预算没有意义；服务端会把 0 当删除，如果界面接受 0 就会出现「保存成功但其实删了」
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("0").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("0.00").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("-1").status);
    }

    @Test
    public void rejectsMoreThanTwoDecimalsAndNonNumeric() {
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("1.005").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("12.345").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("abc").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("1,000").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse(".5").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("1.").status);
    }

    @Test
    public void enforcesServerDecimalUpperBound() {
        assertEquals(BudgetMath.Status.OK, BudgetMath.parse("99999999.99").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("100000000").status);
        assertEquals(BudgetMath.Status.INVALID, BudgetMath.parse("99999999.999").status);
    }

    @Test
    public void convertsYuanTextToFenExactly() {
        assertEquals(1L, BudgetMath.parse("0.01").fen);
        assertEquals(1230L, BudgetMath.parse("12.3").fen);
        assertEquals(1234L, BudgetMath.parse("12.34").fen);
        assertEquals(123000L, BudgetMath.parse("1230").fen);
        assertEquals(BudgetMath.Status.OK, BudgetMath.parse(" 12.30 ").status);
        assertEquals(1230L, BudgetMath.parse(" 12.30 ").fen);
    }

    @Test
    public void formatsWithoutFloatRoundingNoise() {
        assertEquals("12.30", BudgetMath.toYuan(1230).toPlainString());
        assertEquals("12.30", BudgetMath.editText(1230));
        assertEquals("0.01", BudgetMath.editText(1));
        assertEquals("", BudgetMath.editText(0));
        assertEquals("1,234.56", BudgetMath.display(123456));
        assertEquals("0.00", BudgetMath.display(0));
    }

    @Test
    public void progressCapsBarButKeepsRealPercent() {
        assertEquals(50, BudgetMath.percent(500, 1000));
        assertEquals(62, BudgetMath.percent(618, 1000));
        assertEquals(150, BudgetMath.percent(1500, 1000));
        assertEquals(100, BudgetMath.barPercent(1500, 1000));
        assertEquals(0, BudgetMath.percent(100, 0));
        assertEquals(0, BudgetMath.barPercent(100, 0));
    }

    @Test
    public void overBudgetUsesFenDifference() {
        assertFalse(BudgetMath.isOver(1000, 1000));
        assertEquals(0L, BudgetMath.overFen(1000, 1000));
        assertTrue(BudgetMath.isOver(1001, 1000));
        assertEquals(1L, BudgetMath.overFen(1001, 1000));
        assertEquals(500L, BudgetMath.remainingFen(500, 1000));
        assertEquals(-1L, BudgetMath.remainingFen(1001, 1000));
        // 未设预算时不显示超支
        assertFalse(BudgetMath.isOver(500, 0));
        assertEquals(0L, BudgetMath.overFen(500, 0));
    }
}
