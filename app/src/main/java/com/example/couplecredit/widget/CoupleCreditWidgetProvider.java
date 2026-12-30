package com.example.couplecredit.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;

import androidx.core.content.ContextCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.utils.OfflineBillOutbox;

import java.util.Locale;

/**
 * 共同账本桌面 4×2 柔瓷小组件：展示本月支出、剩余预算（或本月结余）、可选经期倒计时，
 * 并提供一键 "+ 记一笔" 快捷入口。
 */
public class CoupleCreditWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (context == null || appWidgetManager == null || appWidgetIds == null) return;
        for (int widgetId : appWidgetIds) {
            updateWidget(context, appWidgetManager, widgetId);
        }
    }

    public static void requestRefresh(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        AppWidgetManager manager = AppWidgetManager.getInstance(app);
        if (manager == null) return;
        int[] ids = manager.getAppWidgetIds(new ComponentName(app, CoupleCreditWidgetProvider.class));
        if (ids == null || ids.length == 0) return;
        for (int widgetId : ids) {
            updateWidget(app, manager, widgetId);
        }
    }

    private static void updateWidget(Context context, AppWidgetManager manager, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_couple_credit);
        WidgetSnapshotStore.Snapshot snap = WidgetSnapshotStore.read(context);

        if (!snap.loggedIn) {
            views.setTextViewText(R.id.tv_widget_title, "共同账本");
            views.setViewVisibility(R.id.tv_widget_period_pill, View.GONE);
            views.setTextViewText(R.id.tv_widget_left_label, "本月支出");
            views.setTextViewText(R.id.tv_widget_left_value, "—");
            views.setTextViewText(R.id.tv_widget_right_label, "本月结余");
            views.setTextViewText(R.id.tv_widget_right_value, "—");
            views.setTextColor(R.id.tv_widget_right_value,
                    ContextCompat.getColor(context, R.color.text_muted));
            views.setTextViewText(R.id.tv_widget_footer, "点击登录并同步共同账本");
        } else {
            views.setTextViewText(R.id.tv_widget_title,
                    String.format(Locale.US, "共同账本 · %d月", snap.month));

            String periodText = WidgetSnapshotStore.formatPeriodCountdown(
                    snap.periodPredictedStartYmd, WidgetSnapshotStore.todayYmd());
            if (periodText != null) {
                views.setViewVisibility(R.id.tv_widget_period_pill, View.VISIBLE);
                views.setTextViewText(R.id.tv_widget_period_pill, periodText);
            } else {
                views.setViewVisibility(R.id.tv_widget_period_pill, View.GONE);
            }

            views.setTextViewText(R.id.tv_widget_left_label, "本月支出");
            views.setTextViewText(R.id.tv_widget_left_value,
                    WidgetSnapshotStore.formatMoney(snap.expense));

            if (snap.hasBudget) {
                double remaining = snap.budgetYuan - snap.expense;
                if (remaining < -0.005) {
                    views.setTextViewText(R.id.tv_widget_right_label, "预算超支");
                    views.setTextViewText(R.id.tv_widget_right_value,
                            WidgetSnapshotStore.formatMoney(-remaining));
                    views.setTextColor(R.id.tv_widget_right_value,
                            ContextCompat.getColor(context, R.color.expense_red));
                } else {
                    views.setTextViewText(R.id.tv_widget_right_label, "剩余预算");
                    views.setTextViewText(R.id.tv_widget_right_value,
                            WidgetSnapshotStore.formatMoney(remaining));
                    views.setTextColor(R.id.tv_widget_right_value,
                            ContextCompat.getColor(context, R.color.brand_green_deep));
                }
            } else {
                double balance = snap.income - snap.expense;
                views.setTextViewText(R.id.tv_widget_right_label, "本月结余");
                views.setTextViewText(R.id.tv_widget_right_value,
                        WidgetSnapshotStore.formatMoney(balance));
                views.setTextColor(R.id.tv_widget_right_value, ContextCompat.getColor(
                        context, balance < -0.005 ? R.color.expense_red : R.color.brand_green_deep));
            }

            int pendingCount = OfflineBillOutbox.list(context).size();
            StringBuilder footer = new StringBuilder();
            footer.append("收入 ").append(WidgetSnapshotStore.formatMoney(snap.income));
            footer.append(" · ").append(snap.billCount).append(" 笔");
            if (pendingCount > 0) {
                footer.append(" · 待同步 ").append(pendingCount).append(" 笔");
            }
            views.setTextViewText(R.id.tv_widget_footer, footer.toString());
        }

        // 点击主体打开首页
        Intent homeIntent = new Intent(context, MainActivity.class);
        homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent homePi = PendingIntent.getActivity(
                context, 9101, homeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_root, homePi);

        // 点击 + 记一笔 跳转快速记账
        Intent quickAddIntent = new Intent(context, MainActivity.class);
        quickAddIntent.putExtra(MainActivity.EXTRA_QUICK_ACTION, MainActivity.QUICK_ACTION_BILL);
        quickAddIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent quickAddPi = PendingIntent.getActivity(
                context, 9102, quickAddIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.btn_widget_quick_add, quickAddPi);

        // 点击经期胶囊跳转经期记录
        Intent periodIntent = new Intent(context, MainActivity.class);
        periodIntent.putExtra(MainActivity.EXTRA_QUICK_ACTION, MainActivity.QUICK_ACTION_PERIOD);
        periodIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent periodPi = PendingIntent.getActivity(
                context, 9103, periodIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.tv_widget_period_pill, periodPi);

        manager.updateAppWidget(widgetId, views);
    }
}
