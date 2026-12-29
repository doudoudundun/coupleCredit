package com.example.couplecredit.utils;

import org.junit.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SmartReminderPlannerTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Test
    public void planPeriodReminders_schedulesOwnAndPartnerTwoDaysAhead() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 12, 0);
        List<SmartReminderPlanner.PlannedReminder> planned = SmartReminderPlanner.planPeriodReminders(
                "2026-12-30", "2027-01-01", now, ZONE);
        assertEquals(2, planned.size());

        LocalDateTime ownFire = LocalDateTime.ofInstant(Instant.ofEpochMilli(planned.get(0).triggerAtMillis), ZONE);
        assertEquals(28, ownFire.getDayOfMonth());
        assertEquals(9, ownFire.getHour());
        assertTrue(planned.get(0).body.contains("12月30日"));

        LocalDateTime partnerFire = LocalDateTime.ofInstant(Instant.ofEpochMilli(planned.get(1).triggerAtMillis), ZONE);
        assertEquals(30, partnerFire.getDayOfMonth());
        assertEquals(9, partnerFire.getHour());
        assertEquals(30, partnerFire.getMinute());
        assertTrue(planned.get(1).body.contains("1月1日"));
    }

    @Test
    public void planInventoryReminders_filtersZeroAndFarAndCapsAtTenSoonest() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 8, 0);
        List<SmartReminderPlanner.InventoryItemInput> items = new ArrayList<>();
        items.add(new SmartReminderPlanner.InventoryItemInput(1, "已用完牛奶", 0, "2026-12-05"));
        items.add(new SmartReminderPlanner.InventoryItemInput(2, "已过期酸奶", 2, "2026-11-30"));
        items.add(new SmartReminderPlanner.InventoryItemInput(3, "半年后过期", 5, "2027-06-01"));
        for (int i = 0; i < 12; i++) {
            int day = 20 - i;
            items.add(new SmartReminderPlanner.InventoryItemInput(
                    100 + i, "食材" + i, 2, String.format("2026-12-%02d", day)));
        }

        List<SmartReminderPlanner.PlannedReminder> planned = SmartReminderPlanner.planInventoryReminders(items, now, ZONE);
        assertEquals(10, planned.size());
        assertTrue(planned.get(0).body.contains("12月9日"));
        LocalDateTime firstFire = LocalDateTime.ofInstant(Instant.ofEpochMilli(planned.get(0).triggerAtMillis), ZONE);
        assertEquals(6, firstFire.getDayOfMonth());
        assertEquals(10, firstFire.getHour());
    }
}
