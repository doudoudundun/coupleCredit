package com.example.couplecredit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.model.BillBean;

import org.junit.Test;

import java.math.BigDecimal;
import java.util.Arrays;

public class ReportBillListLogicTest {
    @Test
    public void categoryAndIncomeTypeMustBothMatch() {
        AuthApiModels.BillData bill = bill("餐饮", 0, 1);

        assertTrue(ReportBillListLogic.matches(bill, "餐饮", 0, "all", 1));
        assertFalse("同名收入分类不能混入支出钻取", ReportBillListLogic.matches(
                bill, "餐饮", 1, "all", 1));
        assertFalse(ReportBillListLogic.matches(bill, "购物", 0, "all", 1));
    }

    @Test
    public void memberFiltersUseTheSameRoleSemanticsAsTheReport() {
        assertTrue(ReportBillListLogic.matches(bill("餐饮", 0, 1),
                "餐饮", 0, "self", 1));
        assertFalse(ReportBillListLogic.matches(bill("餐饮", 0, 1),
                "餐饮", 0, "partner", 1));
        assertTrue(ReportBillListLogic.matches(bill("餐饮", 0, 1),
                "餐饮", 0, "partner", 2));
        assertTrue(ReportBillListLogic.matches(bill("餐饮", 0, 3),
                "餐饮", 0, "shared", 1));
        assertFalse(ReportBillListLogic.matches(bill("餐饮", 0, 3),
                "餐饮", 0, "self", 1));
        assertTrue(ReportBillListLogic.matches(bill("餐饮", 0, 2),
                "餐饮", 0, "all", 1));
    }

    @Test
    public void decimalSummaryIsExactAndFullyFormatted() {
        BillBean first = bean(0.1d, 1L);
        BillBean second = bean(0.2d, 2L);
        BillBean large = bean(100000000.01d, 3L);

        BigDecimal total = ReportBillListLogic.sum(Arrays.asList(first, second, large));

        assertEquals(new BigDecimal("100000000.31"), total);
        assertEquals("¥100,000,000.31", ReportBillListLogic.formatMoney(total));
        assertEquals("¥0.30", ReportBillListLogic.formatMoney(
                ReportBillListLogic.sum(Arrays.asList(first, second))));
    }

    private static AuthApiModels.BillData bill(String category, int incomeType, int owner) {
        AuthApiModels.BillData bill = new AuthApiModels.BillData();
        bill.type = category;
        bill.incomeType = incomeType;
        bill.owner = owner;
        return bill;
    }

    private static BillBean bean(double amount, long id) {
        return new BillBean(id, amount, 2026, 10, 30, 1, 1,
                "餐饮", "", 0, 0, "12:00:00", "早餐", 0);
    }
}
