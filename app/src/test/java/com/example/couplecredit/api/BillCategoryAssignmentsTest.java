package com.example.couplecredit.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.couplecredit.model.BillBean;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class BillCategoryAssignmentsTest {
    @Test public void historicalStringRemainsUnassignedUntilUserPicksAnId() {
        BillBean bill = bill("午餐", null);
        FinanceModels.Category a = category("id-a", "餐饮", FinanceModels.STATUS_ACTIVE);
        FinanceModels.Category b = category("id-b", "餐饮", FinanceModels.STATUS_ACTIVE);

        List<BillCategoryAssignments.Option> options = BillCategoryAssignments.optionsFor(
                bill, new FinanceModels.CategoryPage(Arrays.asList(a, b), null, 1, true));

        assertTrue(options.get(0).keepCurrent);
        assertEquals("保持历史分类：午餐（不计入分类预算）", options.get(0).label);
        assertEquals("id-a", options.get(1).categoryId);
        assertEquals("id-b", options.get(2).categoryId);
        assertEquals("餐饮", options.get(1).label);
        assertEquals("餐饮", options.get(2).label);
    }

    @Test public void archivedOrReadOnlyCategoriesCannotBeSelectedButExistingIdIsKept() {
        BillBean bill = bill("旧类别", "archived-id");
        FinanceModels.Category archived = category("archived-id", "已归档", FinanceModels.STATUS_ARCHIVED);
        FinanceModels.Category active = category("active-id", "可用", FinanceModels.STATUS_ACTIVE);

        List<BillCategoryAssignments.Option> readOnly = BillCategoryAssignments.optionsFor(
                bill, new FinanceModels.CategoryPage(Collections.singletonList(active), null, 1, false));
        assertEquals(1, readOnly.size());
        assertEquals("保持当前分类：旧类别", readOnly.get(0).label);

        List<BillCategoryAssignments.Option> writable = BillCategoryAssignments.optionsFor(
                bill, new FinanceModels.CategoryPage(Arrays.asList(archived, active), null, 1, true));
        assertEquals(2, writable.size());
        assertFalse(writable.get(1).keepCurrent);
        assertEquals("active-id", writable.get(1).categoryId);
    }

    private BillBean bill(String categoryName, String categoryId) {
        BillBean bill = new BillBean(1, 12, 2026, 10, 26, 1, 1,
                categoryName, "", 0, 0, "12:00:00", categoryName, 0);
        bill.setCategoryId(categoryId);
        return bill;
    }

    private FinanceModels.Category category(String id, String name, String status) {
        return new FinanceModels.Category(id, "collection", name, null, null, 0, status, 1);
    }
}
