package com.example.couplecredit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BillCalculatorTest {

    @Test
    public void digitAndDotEditingFollowsTwoDecimalRules() {
        String expr = "";
        expr = BillCalculator.applyKey(expr, "0");
        assertEquals("0", expr);
        expr = BillCalculator.applyKey(expr, "5");
        assertEquals("5", expr);
        expr = BillCalculator.applyKey(expr, ".");
        assertEquals("5.", expr);
        expr = BillCalculator.applyKey(expr, ".");
        assertEquals("5.", expr);
        expr = BillCalculator.applyKey(expr, "2");
        expr = BillCalculator.applyKey(expr, "5");
        expr = BillCalculator.applyKey(expr, "9"); // 第三位小数被忽略
        assertEquals("5.25", expr);
    }

    @Test
    public void operatorsStripTrailingDotAndReplaceConsecutiveOperators() {
        String expr = "12.";
        expr = BillCalculator.applyKey(expr, "+");
        assertEquals("12+", expr);
        expr = BillCalculator.applyKey(expr, "-");
        assertEquals("12-", expr);
        expr = BillCalculator.applyKey(expr, ".");
        assertEquals("12-0.", expr);
        expr = BillCalculator.applyKey(expr, "5");
        assertEquals("12-0.5", expr);
        assertEquals(1150L, BillCalculator.evaluateCents(expr));
        assertEquals("11.5", BillCalculator.expressionResultText(expr));
    }

    @Test
    public void evaluateCentsAvoidsFloatingPointDrift() {
        assertEquals(30L, BillCalculator.evaluateCents("0.1+0.2"));
        assertEquals(2100L, BillCalculator.evaluateCents("12.5+8.5"));
        assertEquals(1875L, BillCalculator.evaluateCents("20-1.25"));
        assertEquals(-500L, BillCalculator.evaluateCents("10-15"));
        assertEquals("-5", BillCalculator.expressionResultText("10-15"));
    }

    @Test
    public void expressionResultTextHiddenWithoutOperatorOrWhenIncomplete() {
        assertNull(BillCalculator.expressionResultText(""));
        assertNull(BillCalculator.expressionResultText("18.5"));
        assertNull(BillCalculator.expressionResultText("18+"));
        assertNull(BillCalculator.expressionResultText("18-"));
        assertFalse(BillCalculator.hasOperator("18.5"));
        assertTrue(BillCalculator.hasOperator("18+2"));
        assertEquals("20", BillCalculator.expressionResultText("18+2"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void trailingOperatorThrowsOnEvaluate() {
        BillCalculator.evaluateCents("18+");
    }

    @Test
    public void deleteRemovesLastCharDownToEmpty() {
        assertEquals("12", BillCalculator.applyKey("12+", "delete"));
        assertEquals("", BillCalculator.applyKey("1", "delete"));
        assertEquals("", BillCalculator.applyKey("", "delete"));
    }

    @Test
    public void centsToYuanCompactFormatsCleanly() {
        assertEquals("18", BillCalculator.centsToYuanCompact(1800L));
        assertEquals("18.5", BillCalculator.centsToYuanCompact(1850L));
        assertEquals("18.05", BillCalculator.centsToYuanCompact(1805L));
        assertEquals("0", BillCalculator.centsToYuanCompact(0L));
    }
}
