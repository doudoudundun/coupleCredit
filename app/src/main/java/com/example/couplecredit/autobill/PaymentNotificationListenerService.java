package com.example.couplecredit.autobill;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.core.app.NotificationManagerCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 微信 / 支付宝系统通知监听服务（纯本地草稿箱版）。
 *
 * <p>流程：白名单包名校验 → 捕获不可变会话快照 → 开关校验 → 解析 → 脱敏探针日志 →
 * 对称 5 秒分组摘要去重 → 作用域内事件去重 → 本地草稿写入与商户分类推荐 → 通知提醒。
 */
public class PaymentNotificationListenerService extends NotificationListenerService {

    private static final String TAG = "AutoBillListener";
    private static final long REBIND_THROTTLE_MS = 10_000L;
    private static final Object REBIND_LOCK = new Object();

    private static final PaymentNotificationParser.DedupeCache DEDUPE =
            new PaymentNotificationParser.DedupeCache(120_000L);
    private static final PaymentNotificationParser.GroupSummaryDeduper GROUP_SUMMARY_DEDUPER =
            new PaymentNotificationParser.GroupSummaryDeduper(5_000L);
    private static final CopyOnWriteArraySet<Runnable> CONNECTION_LISTENERS = new CopyOnWriteArraySet<>();
    private static final CopyOnWriteArraySet<Runnable> DRAFT_LISTENERS = new CopyOnWriteArraySet<>();

    private static volatile boolean listenerConnected = false;
    private static long lastRebindRequestElapsedMs = -REBIND_THROTTLE_MS;

    public enum SettingsLaunchResult {
        DIRECT_OPENED,
        FALLBACK_APP_DETAILS,
        FAILED
    }

    public static boolean isListenerConnected() {
        return listenerConnected;
    }

    public static void addConnectionStateListener(Runnable listener) {
        if (listener != null) {
            CONNECTION_LISTENERS.add(listener);
        }
    }

    public static void removeConnectionStateListener(Runnable listener) {
        if (listener != null) {
            CONNECTION_LISTENERS.remove(listener);
        }
    }

    public static void addDraftsChangedListener(Runnable listener) {
        if (listener != null) {
            DRAFT_LISTENERS.add(listener);
        }
    }

    public static void removeDraftsChangedListener(Runnable listener) {
        if (listener != null) {
            DRAFT_LISTENERS.remove(listener);
        }
    }

    private static void notifyListeners(CopyOnWriteArraySet<Runnable> listeners, String failureMessage) {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (Exception e) {
                Log.w(TAG, failureMessage, e);
            }
        }
    }

    public static void requestRebindSafely(Context context) {
        if (context == null || !isNotificationListenerEnabled(context)) {
            return;
        }
        synchronized (REBIND_LOCK) {
            long nowElapsed = SystemClock.elapsedRealtime();
            if (nowElapsed - lastRebindRequestElapsedMs < REBIND_THROTTLE_MS) {
                return;
            }
            try {
                NotificationListenerService.requestRebind(new ComponentName(
                        context.getApplicationContext(), PaymentNotificationListenerService.class));
                // 仅当调用未抛异常成功返回后才消耗节流额度
                lastRebindRequestElapsedMs = SystemClock.elapsedRealtime();
            } catch (Exception e) {
                Log.w(TAG, "请求重新绑定通知监听服务失败", e);
            }
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        listenerConnected = true;
        AutoBillNotificationHelper.createChannel(this);
        notifyListeners(CONNECTION_LISTENERS, "连接状态回调执行失败");
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        listenerConnected = false;
        notifyListeners(CONNECTION_LISTENERS, "连接状态回调执行失败");
        if (isNotificationListenerEnabled(this)) {
            requestRebindSafely(this);
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) {
            return;
        }
        String packageName = sbn.getPackageName();
        if (!PaymentNotificationParser.PACKAGE_WECHAT.equals(packageName)
                && !PaymentNotificationParser.PACKAGE_ALIPAY.equals(packageName)) {
            return;
        }
        final AutoBillLocalStore.SessionScope capturedScope = AutoBillLocalStore.captureSessionScope(this);
        if (capturedScope == null || !capturedScope.isValid()) {
            return;
        }
        AutoBillLocalStore store = AutoBillLocalStore.forScope(this, capturedScope.scopePrefix);
        if (!store.isEnabled()) {
            return;
        }

        long postTime = sbn.getPostTime();
        long eventTime = postTime > 0 ? postTime : System.currentTimeMillis();
        Notification notification = sbn.getNotification();
        boolean isGroupSummary = notification != null && (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0;

        Bundle extras = notification != null ? notification.extras : null;
        String title = extras != null ? safe(extras.getCharSequence(Notification.EXTRA_TITLE)) : null;
        String text = extras != null ? safe(extras.getCharSequence(Notification.EXTRA_TEXT)) : null;
        String bigText = extras != null ? safe(extras.getCharSequence(Notification.EXTRA_BIG_TEXT)) : null;
        String subText = extras != null ? safe(extras.getCharSequence(Notification.EXTRA_SUB_TEXT)) : null;
        String key = sbn.getKey();

        PaymentNotificationParser.Result result =
                PaymentNotificationParser.parse(packageName, title, text, bigText, subText);

        store.appendProbeLog(buildProbeLine(result, packageName, eventTime));
        Log.d(TAG, "probe: " + result.kind + " " + result.reason);

        if (!result.isCandidate()) {
            return;
        }

        final String redactedMerchant = (result.merchant == null || result.merchant.trim().isEmpty())
                ? null : PaymentNotificationParser.redactSensitiveText(result.merchant).trim();
        final String displayTitle = firstNonEmpty(redactedMerchant, result.redactedTitle);
        final String amountText = formatAmount(result.amountCents);
        if (store.isProbeOnly()) {
            store.appendProbeLog("仅探针模式未入草稿: " + result.redactedText);
            if (capturedScope.sameScope(AutoBillLocalStore.captureSessionScope(this))) {
                AutoBillNotificationHelper.notifyProbe(getApplicationContext(), amountText, displayTitle);
            }
            notifyListeners(DRAFT_LISTENERS, "草稿变更回调执行失败");
            return;
        }

        String groupContentKey = capturedScope.scopePrefix + "|" + result.dedupeKey();
        if (GROUP_SUMMARY_DEDUPER.isDuplicateSummaryPair(groupContentKey, isGroupSummary, SystemClock.elapsedRealtime())) {
            String channelName = PaymentNotificationParser.PACKAGE_WECHAT.equals(packageName) ? "微信" : "支付宝";
            store.appendProbeLog(formatDateTime(eventTime) + " | " + channelName + " | 忽略(GROUP_SUMMARY_DUPLICATE)");
            notifyListeners(DRAFT_LISTENERS, "草稿变更回调执行失败");
            return;
        }

        final String eventRef = result.eventDedupeKey(key, eventTime);
        final String scopedDedupeKey = capturedScope.scopePrefix + "|" + eventRef;
        long now = System.currentTimeMillis();
        if (DEDUPE.isDuplicate(scopedDedupeKey, now)) {
            store.appendProbeLog("去重跳过: " + eventRef);
            return;
        }

        AutoBillLocalStore.LocalDraft draft = buildLocalDraft(store, result, redactedMerchant, eventRef, eventTime);
        AutoBillLocalStore.SaveDraftResult saveResult = store.saveDraftIfNew(draft);
        if (saveResult == AutoBillLocalStore.SaveDraftResult.SAVED) {
            store.appendProbeLog("已存入本地草稿: " + displayTitle + " " + amountText + " [" + draft.suggestedType + "]");
            notifyListeners(DRAFT_LISTENERS, "草稿变更回调执行失败");
            if (capturedScope.sameScope(AutoBillLocalStore.captureSessionScope(this))) {
                AutoBillNotificationHelper.notifyDraft(getApplicationContext(), amountText, displayTitle);
            }
        } else {
            store.appendProbeLog("本地草稿去重跳过: " + eventRef);
        }
    }

    private AutoBillLocalStore.LocalDraft buildLocalDraft(AutoBillLocalStore store,
                                                         PaymentNotificationParser.Result result,
                                                         String redactedMerchant,
                                                         String eventRef,
                                                         long eventTime) {
        AutoBillLocalStore.LocalDraft draft = new AutoBillLocalStore.LocalDraft();
        draft.id = UUID.randomUUID().toString();
        draft.eventRef = eventRef;
        draft.payChannel = result.payChannel;
        draft.amountCents = result.amountCents;
        draft.incomeType = result.incomeType;
        draft.merchant = redactedMerchant;
        draft.title = result.redactedTitle;
        draft.rawExcerpt = truncate(result.redactedText, 160);
        draft.suggestedType = AutoBillCategoryMatcher.suggestCategory(
                store, redactedMerchant, result.redactedText, result.incomeType);
        draft.needsReviewReason = result.needsReviewReason;
        draft.occurredAtMs = eventTime;
        Date eventDate = new Date(eventTime);
        draft.occurredDate = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(eventDate);
        draft.occurredTime = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(eventDate);
        draft.createdAtMs = System.currentTimeMillis();
        return draft;
    }

    private String buildProbeLine(PaymentNotificationParser.Result result, String packageName, long eventTime) {
        String time = formatDateTime(eventTime);
        String channel = PaymentNotificationParser.PACKAGE_WECHAT.equals(packageName) ? "微信" : "支付宝";
        String status;
        if (result.isCandidate()) {
            status = "候选";
        } else if (result.kind == PaymentNotificationParser.Kind.IGNORE) {
            status = "忽略(" + result.reason + ")";
        } else {
            status = "丢弃(" + result.reason + ")";
        }
        String body = truncate(result.redactedText, 80);
        return time + " | " + channel + " | 标题:" + safe(result.redactedTitle) + " | " + status + " | " + body;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }

    private static String formatDateTime(long timeMs) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(timeMs));
    }

    private static String firstNonEmpty(String first, String second) {
        if (first != null && !first.trim().isEmpty()) {
            return first.trim();
        }
        return second == null ? "" : second.trim();
    }

    private static String formatAmount(long amountCents) {
        return String.format(Locale.CHINA, "¥%.2f", amountCents / 100.0);
    }

    private static String safe(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ===== 静态检测与跳转工具 =====

    public static boolean isNotificationListenerEnabled(Context context) {
        try {
            return NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isIgnoringBatteryOptimizations(Context context) {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean areAppNotificationsEnabled(Context context) {
        try {
            return NotificationManagerCompat.from(context).areNotificationsEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    public static AutoBillDeviceProfile detectCurrentDeviceProfile() {
        return AutoBillDeviceProfile.detect(Build.MANUFACTURER, Build.BRAND, Build.DISPLAY);
    }

    public static SettingsLaunchResult openAutoStartSettings(Context context) {
        if (context == null) {
            return SettingsLaunchResult.FAILED;
        }
        AutoBillDeviceProfile profile = detectCurrentDeviceProfile();
        for (AutoBillDeviceProfile.ComponentTarget target : profile.autostartTargets) {
            try {
                Intent intent = new Intent();
                intent.setComponent(new ComponentName(target.packageName, target.className));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                return SettingsLaunchResult.DIRECT_OPENED;
            } catch (Exception e) {
                Log.d(TAG, "自启动跳转候选不可用: " + target.packageName + "/" + target.className);
            }
        }
        return openAppDetailsSettings(context)
                ? SettingsLaunchResult.FALLBACK_APP_DETAILS
                : SettingsLaunchResult.FAILED;
    }

    public static SettingsLaunchResult openNotificationListenerSettings(Context context) {
        if (context == null) {
            return SettingsLaunchResult.FAILED;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return SettingsLaunchResult.DIRECT_OPENED;
        } catch (Exception e) {
            Log.w(TAG, "无法打开通知使用权设置，回落应用详情", e);
            return openAppDetailsSettings(context)
                    ? SettingsLaunchResult.FALLBACK_APP_DETAILS
                    : SettingsLaunchResult.FAILED;
        }
    }

    public static boolean openAppDetailsSettings(Context context) {
        if (context == null) {
            return false;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "无法打开应用详情设置", e);
            return false;
        }
    }

    public static SettingsLaunchResult openBatteryOptimizationSettings(Context context) {
        if (context == null) {
            return SettingsLaunchResult.FAILED;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return SettingsLaunchResult.DIRECT_OPENED;
        } catch (Exception e) {
            Log.w(TAG, "无法打开电池优化列表，回落应用详情", e);
            return openAppDetailsSettings(context)
                    ? SettingsLaunchResult.FALLBACK_APP_DETAILS
                    : SettingsLaunchResult.FAILED;
        }
    }
}
