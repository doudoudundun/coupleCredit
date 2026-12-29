package com.example.couplecredit.utils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 纯 Java 智能本地提醒规划器（无 Android 依赖，便于单测）：
 * - 本人经期预测：提前 2 天 09:00
 * - 伴侣经期预测：提前 2 天 09:30
 * - 物资临期提醒：到期前 3 天 10:00（库存 > 0，未来 30 天内，最多保留最近 10 条）
 */
public final class SmartReminderPlanner {

    public static final int MAX_INVENTORY_REMINDERS = 10;
    public static final int INVENTORY_LOOKAHEAD_DAYS = 30;
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private SmartReminderPlanner() {}

    public static final class PlannedReminder {
        public final int requestCode;
        public final String targetScreen; // "period" | "inventory"
        public final String title;
        public final String body;
        public final long triggerAtMillis;

        public PlannedReminder(int requestCode, String targetScreen, String title, String body, long triggerAtMillis) {
            this.requestCode = requestCode;
            this.targetScreen = targetScreen;
            this.title = title;
            this.body = body;
            this.triggerAtMillis = triggerAtMillis;
        }
    }

    public static final class InventoryItemInput {
        public final int inventoryId;
        public final String name;
        public final double quantity;
        public final String expirationDate;

        public InventoryItemInput(int inventoryId, String name, double quantity, String expirationDate) {
            this.inventoryId = inventoryId;
            this.name = name;
            this.quantity = quantity;
            this.expirationDate = expirationDate;
        }
    }

    public static List<PlannedReminder> planPeriodReminders(
            String ownPredictedNextStart,
            String partnerPredictedNextStart,
            LocalDateTime now,
            ZoneId zoneId) {
        List<PlannedReminder> out = new ArrayList<>();
        LocalDate own = parseIsoDate(ownPredictedNextStart);
        if (own != null) {
            LocalDateTime trigger = computeTrigger(own, 2, LocalTime.of(9, 0), now);
            if (trigger != null) {
                out.add(new PlannedReminder(
                        91001,
                        "period",
                        "经期贴心提醒",
                        "预计 " + cnDate(own) + " 进入经期，记得提前做好准备哦",
                        trigger.atZone(zoneId).toInstant().toEpochMilli()
                ));
            }
        }
        LocalDate partner = parseIsoDate(partnerPredictedNextStart);
        if (partner != null) {
            LocalDateTime trigger = computeTrigger(partner, 2, LocalTime.of(9, 30), now);
            if (trigger != null) {
                out.add(new PlannedReminder(
                        91002,
                        "period",
                        "伴侣经期贴心提醒",
                        "伴侣预计 " + cnDate(partner) + " 进入经期，记得多准备热水和照顾情绪哦",
                        trigger.atZone(zoneId).toInstant().toEpochMilli()
                ));
            }
        }
        return out;
    }

    public static List<PlannedReminder> planInventoryReminders(
            List<InventoryItemInput> items,
            LocalDateTime now,
            ZoneId zoneId) {
        List<PlannedReminder> out = new ArrayList<>();
        if (items == null || items.isEmpty()) return out;

        LocalDate today = now.toLocalDate();
        LocalDate lookaheadEnd = today.plusDays(INVENTORY_LOOKAHEAD_DAYS);

        List<Candidate> candidates = new ArrayList<>();
        for (InventoryItemInput item : items) {
            if (item == null || item.name == null || item.name.trim().isEmpty()) continue;
            if (item.quantity <= 0) continue;
            LocalDate expiry = parseIsoDate(item.expirationDate);
            if (expiry == null) continue;
            if (expiry.isBefore(today) || expiry.isAfter(lookaheadEnd)) continue;

            LocalDateTime trigger = computeTrigger(expiry, 3, LocalTime.of(10, 0), now);
            if (trigger == null) continue;
            candidates.add(new Candidate(expiry, item.inventoryId, item.name.trim(),
                    trigger.atZone(zoneId).toInstant().toEpochMilli()));
        }

        candidates.sort(Comparator.comparing((Candidate c) -> c.expiry).thenComparingInt(c -> c.inventoryId));
        int count = Math.min(candidates.size(), MAX_INVENTORY_REMINDERS);
        for (int i = 0; i < count; i++) {
            Candidate c = candidates.get(i);
            out.add(new PlannedReminder(
                    91100 + i,
                    "inventory",
                    "物资临期提醒",
                    "「" + c.name + "」将于 " + cnDate(c.expiry) + " 到期，记得尽快使用",
                    c.triggerAtMillis
            ));
        }
        return out;
    }

    private static LocalDate parseIsoDate(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.length() < 10) return null;
        try {
            return LocalDate.parse(trimmed.substring(0, 10), ISO_DATE);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static LocalDateTime computeTrigger(LocalDate targetDate, int daysBefore, LocalTime time, LocalDateTime now) {
        LocalDateTime targetEnd = LocalDateTime.of(targetDate, LocalTime.of(23, 59, 59));
        if (!targetEnd.isAfter(now)) return null;

        LocalDateTime preferred = LocalDateTime.of(targetDate.minusDays(daysBefore), time);
        if (preferred.isAfter(now)) return preferred;

        LocalDateTime todaySlot = LocalDateTime.of(now.toLocalDate(), time);
        LocalDateTime fallback = todaySlot.isAfter(now) ? todaySlot : todaySlot.plusDays(1);
        LocalDateTime targetSlot = LocalDateTime.of(targetDate, time);
        if (fallback.isAfter(targetSlot)) return null;
        return fallback;
    }

    private static String cnDate(LocalDate d) {
        return d.getMonthValue() + "月" + d.getDayOfMonth() + "日";
    }

    private static final class Candidate {
        final LocalDate expiry;
        final int inventoryId;
        final String name;
        final long triggerAtMillis;

        Candidate(LocalDate expiry, int inventoryId, String name, long triggerAtMillis) {
            this.expiry = expiry;
            this.inventoryId = inventoryId;
            this.name = name;
            this.triggerAtMillis = triggerAtMillis;
        }
    }
}
