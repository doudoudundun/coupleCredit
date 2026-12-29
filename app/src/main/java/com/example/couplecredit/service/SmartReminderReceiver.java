package com.example.couplecredit.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.example.couplecredit.activity.InventoryActivity;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.activity.PeriodActivity;
import com.example.couplecredit.utils.NotificationHelper;
import com.example.couplecredit.utils.SmartReminderScheduler;

public class SmartReminderReceiver extends BroadcastReceiver {

    public static final String EXTRA_NOTIFICATION_ID = "smart_notification_id";
    public static final String EXTRA_TITLE = "smart_title";
    public static final String EXTRA_BODY = "smart_body";
    public static final String EXTRA_TARGET = "smart_target";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null || !SmartReminderScheduler.isEnabled(context)) {
            return;
        }
        int id = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 91000);
        String title = intent.getStringExtra(EXTRA_TITLE);
        String body = intent.getStringExtra(EXTRA_BODY);
        String target = intent.getStringExtra(EXTRA_TARGET);
        if (title == null || title.isEmpty() || body == null || body.isEmpty()) {
            return;
        }

        Intent launchIntent;
        if ("period".equals(target)) {
            launchIntent = new Intent(context, PeriodActivity.class);
        } else if ("inventory".equals(target)) {
            launchIntent = new Intent(context, InventoryActivity.class);
        } else {
            launchIntent = new Intent(context, MainActivity.class);
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        NotificationHelper.showNotification(context, id, title, body, launchIntent);
    }
}
