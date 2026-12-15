package com.example.couplecredit.autobill;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.AutoBillSettingsActivity;

/**
 * 自动记账通知助手：独立通知渠道，收到新待确认本地草稿后弹通知，
 * 点击跳入 {@link AutoBillSettingsActivity}。不使用 {@code setFullScreenIntent} 抢占屏幕。
 */
public final class AutoBillNotificationHelper {

    public static final String CHANNEL_ID = "auto_bill_captures";
    private static final String CHANNEL_NAME = "自动记账提醒";

    private static final int ID_DRAFT = 7101;
    private static final int ID_PROBE = 7103;

    private AutoBillNotificationHelper() {
    }

    public static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null || manager.getNotificationChannel(CHANNEL_ID) != null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("自动记账捕获与待确认草稿提醒");
            channel.enableLights(true);
            channel.enableVibration(false);
            channel.setSound(null, null);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            manager.createNotificationChannel(channel);
        }
    }

    /** 新待确认草稿。 */
    public static void notifyDraft(Context context, String amountText, String title) {
        createChannel(context);
        notifySafely(context, ID_DRAFT, "待确认账单",
                describe(title, amountText));
    }

    /** 探针模式捕获提示（未写入草稿）。 */
    public static void notifyProbe(Context context, String amountText, String title) {
        createChannel(context);
        notifySafely(context, ID_PROBE, "已捕获账单（探针模式，未入草稿）",
                describe(title, amountText));
    }

    private static String describe(String title, String amountText) {
        String t = title == null || title.trim().isEmpty() ? "" : title.trim();
        String a = amountText == null ? "" : amountText;
        return t.isEmpty() ? a : (t + " " + a);
    }

    private static void notifySafely(Context context, int id, String title, String body) {
        Intent intent = new Intent(context, AutoBillSettingsActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setDefaults(0)
                .setVibrate(null)
                .setSound(null)
                .setContentIntent(pendingIntent);

        try {
            NotificationManagerCompat.from(context).notify(id, builder.build());
        } catch (SecurityException e) {
            // 未授予通知权限时静默
        }
    }
}
