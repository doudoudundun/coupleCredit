package com.example.couplecredit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class BillQuickTemplatesTest {

    @Test
    public void ranksByFrequencyThenRecencyAndDeduplicatesSlot() {
        List<BillQuickTemplates.Record> records = Arrays.asList(
                new BillQuickTemplates.Record(0, "饮品", "美式", 990L, "自己", 1000L, "1"),
                new BillQuickTemplates.Record(0, "饮品", "美式", 990L, "自己", 2000L, "2"),
                new BillQuickTemplates.Record(0, "饮品", "美式", 1500L, "自己", 9000L, "3"), // 同名不同价，低频应被折叠
                new BillQuickTemplates.Record(0, "餐品", "午饭", 3200L, "共同", 5000L, "4"),
                new BillQuickTemplates.Record(0, "交通", "交通", 500L, "自己", 8000L, "5"), // 备注与分类相同 -> 归一化为空
                new BillQuickTemplates.Record(1, "工资", "月薪", 1000000L, "自己", 9999L, "6") // 收入不混入支出
        );

        List<BillQuickTemplates.Template> expense = BillQuickTemplates.rankTemplates(records, 0, 5);
        assertEquals(3, expense.size());
        assertEquals("美式 ¥9.9", expense.get(0).displayLabel());
        assertEquals(2, expense.get(0).count);
        assertEquals("交通 ¥5", expense.get(1).displayLabel());
        assertEquals("", expense.get(1).title);
        assertEquals("午饭 ¥32", expense.get(2).displayLabel());
        assertEquals("共同", expense.get(2).owner);

        List<BillQuickTemplates.Template> income = BillQuickTemplates.rankTemplates(records, 1, 5);
        assertEquals(1, income.size());
        assertEquals("月薪 ¥10000", income.get(0).displayLabel());
    }

    @Test
    public void respectsLimitAndIgnoresInvalidRecords() {
        List<BillQuickTemplates.Record> records = Arrays.asList(
                new BillQuickTemplates.Record(0, "", "无分类", 1000L, "自己", 1000L, "1"),
                new BillQuickTemplates.Record(0, "餐品", "零元", 0L, "自己", 2000L, "2"),
                new BillQuickTemplates.Record(0, "餐品", "早餐", 1200L, "自己", 3000L, "3"),
                new BillQuickTemplates.Record(0, "饮品", "奶茶", 1800L, "对方", 4000L, "4")
        );

        List<BillQuickTemplates.Template> limited = BillQuickTemplates.rankTemplates(records, 0, 1);
        assertEquals(1, limited.size());
        assertEquals("奶茶 ¥18", limited.get(0).displayLabel());
        assertTrue(BillQuickTemplates.rankTemplates(Collections.emptyList(), 0, 5).isEmpty());
    }
}
