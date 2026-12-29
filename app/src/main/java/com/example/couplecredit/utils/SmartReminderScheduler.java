package com.example.couplecredit.utils;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.service.SmartReminderReceiver;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地智能提醒调度器：使用免精确闹钟权限的 AlarmManager.setAndAllowWhileIdle，
 * 在数据刷新时幂等更新经期（本人+伴侣）与物资临期提醒。
 */
public final class SmartReminderScheduler {

    private static final String PREFS = "couple_smart_reminders";
    private static final String KEY_ENABLED = "smart_reminders_enabled";
    private static final int[] PERIOD_CODES = {91001, 91002};
    private static final int INVENTORY_CODE_BASE = 91100;

    private SmartReminderScheduler() {}

    public static boolean isEnabled(Context context) {
        if (context == null) return false;
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply();
        if (!enabled) {
            cancelAll(app);
        }
    }

    public static void syncPeriod(Context context, String ownPredictedNextStart, String partnerPredictedNextStart) {
        if (context == null || !isEnabled(context)) return;
        Context app = context.getApplicationContext();
        cancelCodes(app, PERIOD_CODES);
        List<SmartReminderPlanner.PlannedReminder> planned = SmartReminderPlanner.planPeriodReminders(
                ownPredictedNextStart, partnerPredictedNextStart, LocalDateTime.now(), ZoneId.systemDefault());
        for (SmartReminderPlanner.PlannedReminder r : planned) {
            scheduleOne(app, r);
        }
    }

    public static void syncInventory(Context context, List<AuthApiModels.InventoryItemData> items) {
        if (context == null || !isEnabled(context)) return;
        Context app = context.getApplicationContext();
        cancelInventoryCodes(app);
        if (items == null || items.isEmpty()) return;
        List<SmartReminderPlanner.InventoryItemInput> inputs = new ArrayList<>(items.size());
        for (AuthApiModels.InventoryItemData item : items) {
            if (item == null) continue;
            inputs.add(new SmartReminderPlanner.InventoryItemInput(
                    item.inventoryId, item.name, item.quantity, item.expirationDate));
        }
        List<SmartReminderPlanner.PlannedReminder> planned = SmartReminderPlanner.planInventoryReminders(
                inputs, LocalDateTime.now(), ZoneId.systemDefault());
        for (SmartReminderPlanner.PlannedReminder r : planned) {
            scheduleOne(app, r);
        }
    }

    public static void cancelAll(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        cancelCodes(app, PERIOD_CODES);
        cancelInventoryCodes(app);
    }

    private static void cancelInventoryCodes(Context app) {
        int[] codes = new int[SmartReminderPlanner.MAX_INVENTORY_REMINDERS];
        for (int i = 0; i < codes.length; i++) {
            codes[i] = INVENTORY_CODE_BASE + i;
        }
        cancelCodes(app, codes);
    }

    private static void cancelCodes(Context app, int[] codes) {
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int code : codes) {
            Intent intent = new Intent(app, SmartReminderReceiver.class);
            PendingIntent pi = PendingIntent.getBroadcast(
                    app, code, intent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        }
    }

    private static void scheduleOne(Context app, SmartReminderPlanner.PlannedReminder r) {
        if (r.triggerAtMillis <= System.currentTimeMillis()) return;
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(app, SmartReminderReceiver.class);
        intent.putExtra(SmartReminderReceiver.EXTRA_NOTIFICATION_ID, r.requestCode);
        intent.putExtra(SmartReminderReceiver.EXTRA_TITLE, r.title);
        intent.putExtra(SmartReminderReceiver.EXTRA_BODY, r.body);
        intent.putExtra(SmartReminderReceiver.EXTRA_TARGET, r.targetScreen);

        PendingIntent pi = PendingIntent.getBroadcast(
                app, r.requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.triggerAtMillis, pi);
        } else {
            am.set(AlarmManager.RTC_WAKEUP, r.triggerAtMillis, pi);
        }
    }
}
