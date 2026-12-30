package com.example.couplecredit.widget;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.couplecredit.utils.UserInfoManager;

import java.text.NumberFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * 桌面小组件轻量快照缓存（SharedPreferences）。
 * 仅在用户查看首页/预算/经期时由前景页面顺带更新，零后台轮询耗电；登出时自动清空。
 */
public final class WidgetSnapshotStore {
    private static final String PREFS_NAME = "couple_credit_widget_snapshot_v1";
    private static final String KEY_LOGGED_IN = "logged_in";
    private static final String KEY_YEAR = "year";
    private static final String KEY_MONTH = "month";
    private static final String KEY_EXPENSE = "expense";
    private static final String KEY_INCOME = "income";
    private static final String KEY_BILL_COUNT = "bill_count";
    private static final String KEY_BUDGET_YEAR = "budget_year";
    private static final String KEY_BUDGET_MONTH = "budget_month";
    private static final String KEY_BUDGET_YUAN = "budget_yuan";
    private static final String KEY_PERIOD_START = "period_start_ymd";

    private WidgetSnapshotStore() {}

    public static final class Snapshot {
        public final boolean loggedIn;
        public final int year;
        public final int month;
        public final double expense;
        public final double income;
        public final int billCount;
        public final boolean hasBudget;
        public final double budgetYuan;
        @Nullable
        public final String periodPredictedStartYmd;

        public Snapshot(boolean loggedIn, int year, int month, double expense, double income,
                        int billCount, boolean hasBudget, double budgetYuan,
                        @Nullable String periodPredictedStartYmd) {
            this.loggedIn = loggedIn;
            this.year = year;
            this.month = month;
            this.expense = expense;
            this.income = income;
            this.billCount = billCount;
            this.hasBudget = hasBudget;
            this.budgetYuan = budgetYuan;
            this.periodPredictedStartYmd = periodPredictedStartYmd;
        }
    }

    public static void updateMonthlyBills(
            @Nullable Context context,
            int year,
            int month,
            double expense,
            double income,
            int billCount) {
        if (context == null || !UserInfoManager.isUserLoggedIn(context)) return;
        Calendar now = Calendar.getInstance();
        int curYear = now.get(Calendar.YEAR);
        int curMonth = now.get(Calendar.MONTH) + 1;
        // 仅同步当前自然月账单到桌面小组件，避免翻看历史月份把“本月支出”覆盖成去年数据
        if (year != curYear || month != curMonth) return;

        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit()
                .putBoolean(KEY_LOGGED_IN, true)
                .putInt(KEY_YEAR, year)
                .putInt(KEY_MONTH, month)
                .putFloat(KEY_EXPENSE, (float) Math.max(0.0, expense))
                .putFloat(KEY_INCOME, (float) Math.max(0.0, income))
                .putInt(KEY_BILL_COUNT, Math.max(0, billCount))
                .apply();
        CoupleCreditWidgetProvider.requestRefresh(context);
    }

    public static void updateMonthlyBudget(@Nullable Context context, int year, int month, double totalBudgetYuan) {
        if (context == null || !UserInfoManager.isUserLoggedIn(context)) return;
        Calendar now = Calendar.getInstance();
        if (year != now.get(Calendar.YEAR) || month != now.get(Calendar.MONTH) + 1) return;

        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sp.edit()
                .putBoolean(KEY_LOGGED_IN, true)
                .putInt(KEY_BUDGET_YEAR, year)
                .putInt(KEY_BUDGET_MONTH, month);
        if (totalBudgetYuan > 0.005) {
            editor.putFloat(KEY_BUDGET_YUAN, (float) totalBudgetYuan);
        } else {
            editor.remove(KEY_BUDGET_YUAN);
        }
        editor.apply();
        CoupleCreditWidgetProvider.requestRefresh(context);
    }

    public static void updatePeriodPrediction(@Nullable Context context, @Nullable String predictedStartYmd) {
        if (context == null || !UserInfoManager.isUserLoggedIn(context)) return;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sp.edit().putBoolean(KEY_LOGGED_IN, true);
        if (predictedStartYmd != null && predictedStartYmd.trim().length() >= 10) {
            editor.putString(KEY_PERIOD_START, predictedStartYmd.trim().substring(0, 10));
        } else {
            editor.remove(KEY_PERIOD_START);
        }
        editor.apply();
        CoupleCreditWidgetProvider.requestRefresh(context);
    }

    public static void clear(@Nullable Context context) {
        if (context == null) return;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().clear().apply();
        CoupleCreditWidgetProvider.requestRefresh(context);
    }

    @NonNull
    public static Snapshot read(@NonNull Context context) {
        boolean loggedIn = UserInfoManager.isUserLoggedIn(context);
        Calendar now = Calendar.getInstance();
        int curYear = now.get(Calendar.YEAR);
        int curMonth = now.get(Calendar.MONTH) + 1;
        if (!loggedIn) {
            return new Snapshot(false, curYear, curMonth, 0.0, 0.0, 0, false, 0.0, null);
        }
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int savedYear = sp.getInt(KEY_YEAR, curYear);
        int savedMonth = sp.getInt(KEY_MONTH, curMonth);
        boolean sameMonth = (savedYear == curYear && savedMonth == curMonth);
        double expense = sameMonth ? sp.getFloat(KEY_EXPENSE, 0f) : 0.0;
        double income = sameMonth ? sp.getFloat(KEY_INCOME, 0f) : 0.0;
        int billCount = sameMonth ? sp.getInt(KEY_BILL_COUNT, 0) : 0;

        int budgetYear = sp.getInt(KEY_BUDGET_YEAR, -1);
        int budgetMonth = sp.getInt(KEY_BUDGET_MONTH, -1);
        boolean hasBudget = (budgetYear == curYear && budgetMonth == curMonth && sp.contains(KEY_BUDGET_YUAN));
        double budgetYuan = hasBudget ? sp.getFloat(KEY_BUDGET_YUAN, 0f) : 0.0;
        if (budgetYuan <= 0.005) hasBudget = false;

        String periodYmd = sp.getString(KEY_PERIOD_START, null);
        return new Snapshot(true, curYear, curMonth, expense, income, billCount, hasBudget, budgetYuan, periodYmd);
    }

    /** 解析 YYYY-MM-DD 距 todayYmd 的自然日差（future > 0，today == 0，past < 0；非法返回 null）。 */
    @Nullable
    public static Integer computeDaysUntil(@Nullable String targetYmd, @Nullable String todayYmd) {
        long targetDay = parseEpochDay(targetYmd);
        long todayDay = parseEpochDay(todayYmd);
        if (targetDay == Long.MIN_VALUE || todayDay == Long.MIN_VALUE) {
            return null;
        }
        return (int) (targetDay - todayDay);
    }

    @Nullable
    public static String formatPeriodCountdown(@Nullable String predictedStartYmd, @Nullable String todayYmd) {
        Integer days = computeDaysUntil(predictedStartYmd, todayYmd);
        if (days == null) return null;
        if (days < -7 || days > 60) return null;
        if (days > 0) return "经期 " + days + "天后";
        if (days == 0) return "经期预计今天";
        return "经期已推迟 " + (-days) + "天";
    }

    @NonNull
    public static String formatMoney(double amount) {
        boolean negative = amount < -0.005;
        double abs = Math.abs(amount) < 0.005 ? 0.0 : Math.abs(amount);
        NumberFormat fmt = NumberFormat.getNumberInstance(Locale.CHINA);
        fmt.setGroupingUsed(true);
        fmt.setMinimumFractionDigits(2);
        fmt.setMaximumFractionDigits(2);
        return (negative ? "-¥" : "¥") + fmt.format(abs);
    }

    @NonNull
    public static String todayYmd() {
        Calendar c = Calendar.getInstance();
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static long parseEpochDay(@Nullable String ymd) {
        if (ymd == null) return Long.MIN_VALUE;
        String clean = ymd.trim();
        if (clean.length() < 10) return Long.MIN_VALUE;
        try {
            int y = Integer.parseInt(clean.substring(0, 4));
            int m = Integer.parseInt(clean.substring(5, 7));
            int d = Integer.parseInt(clean.substring(8, 10));
            if (m < 1 || m > 12 || d < 1 || d > 31) return Long.MIN_VALUE;
            Calendar cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            cal.clear();
            cal.set(y, m - 1, d, 0, 0, 0);
            return cal.getTimeInMillis() / 86_400_000L;
        } catch (Exception ignored) {
            return Long.MIN_VALUE;
        }
    }
}
