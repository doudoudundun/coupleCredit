package com.example.couplecredit.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.NumberFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * 首页月度预算进度条纯计算器（整数分口径，零浮点误差）。
 * 与 iOS {@code src/domain/homeBudget.ts} 保持算法与文案完全一致。
 */
public final class HomeBudgetMath {

    public enum Tone {
        OK,
        WARN,
        OVER
    }

    public static final class Summary {
        public final long limitFen;
        public final long usedFen;
        public final long remainingFen;
        public final long overFen;
        public final int percent;
        public final int barPercent;
        @NonNull
        public final Tone tone;
        public final boolean shared;
        /** 非当月时为 0 */
        public final int remainingDaysInMonth;
        /** 无日均建议（非当月或已超支/余额为 0）时为 -1 */
        public final long dailyAllowanceFen;
        @NonNull
        public final String statusLabel;
        @NonNull
        public final String headlineText;
        @NonNull
        public final String detailText;

        public Summary(long limitFen, long usedFen, long remainingFen, long overFen,
                       int percent, int barPercent, @NonNull Tone tone, boolean shared,
                       int remainingDaysInMonth, long dailyAllowanceFen,
                       @NonNull String statusLabel, @NonNull String headlineText,
                       @NonNull String detailText) {
            this.limitFen = limitFen;
            this.usedFen = usedFen;
            this.remainingFen = remainingFen;
            this.overFen = overFen;
            this.percent = percent;
            this.barPercent = barPercent;
            this.tone = tone;
            this.shared = shared;
            this.remainingDaysInMonth = remainingDaysInMonth;
            this.dailyAllowanceFen = dailyAllowanceFen;
            this.statusLabel = statusLabel;
            this.headlineText = headlineText;
            this.detailText = detailText;
        }
    }

    private HomeBudgetMath() {}

    public static int daysInMonth(int year, int month) {
        if (month < 1 || month > 12) return 30;
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(year, month - 1, 1);
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    @Nullable
    public static Summary compute(long limitFen, long usedFen, boolean shared, int year, int month) {
        Calendar now = Calendar.getInstance();
        return compute(limitFen, usedFen, shared, year, month,
                now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH));
    }

    @Nullable
    public static Summary compute(long limitFen, long usedFen, boolean shared,
                                  int year, int month,
                                  int todayYear, int todayMonth, int todayDay) {
        if (limitFen <= 0L) return null;
        long safeUsed = Math.max(0L, usedFen);
        long remainingFen = limitFen - safeUsed;
        boolean over = safeUsed > limitFen;
        long overFen = over ? (safeUsed - limitFen) : 0L;
        int percent = (int) Math.round((safeUsed * 100.0) / limitFen);
        int barPercent = Math.max(0, Math.min(100, percent));
        Tone tone = over ? Tone.OVER : (percent >= 80 ? Tone.WARN : Tone.OK);

        int remainingDays = 0;
        long dailyAllowance = -1L;
        if (year == todayYear && month == todayMonth) {
            int totalDays = daysInMonth(year, month);
            int clampedDay = Math.max(1, Math.min(totalDays, todayDay));
            remainingDays = Math.max(1, totalDays - clampedDay + 1);
            if (!over && remainingFen > 0L) {
                dailyAllowance = remainingFen / remainingDays;
            }
        }

        String statusLabel = over
                ? (percent > 100 ? ("超支 " + (percent - 100) + "%") : "已超支")
                : ("已用 " + percent + "%");
        String headlineText = over
                ? ("超支 " + formatYuan(overFen))
                : ("剩余 " + formatYuan(remainingFen));
        String baseDetail = "已用 " + formatYuan(safeUsed) + " / 预算 " + formatYuan(limitFen);
        String detailText = (!over && remainingDays > 0 && dailyAllowance >= 0L)
                ? (baseDetail + " · 剩 " + remainingDays + " 天日均 " + formatYuan(dailyAllowance))
                : baseDetail;

        return new Summary(
                limitFen, safeUsed, remainingFen, overFen,
                percent, barPercent, tone, shared,
                remainingDays, dailyAllowance,
                statusLabel, headlineText, detailText
        );
    }

    @NonNull
    public static String formatYuan(long fen) {
        boolean negative = fen < 0L;
        long abs = Math.abs(fen);
        NumberFormat fmt = NumberFormat.getNumberInstance(Locale.CHINA);
        fmt.setGroupingUsed(true);
        fmt.setMinimumFractionDigits(2);
        fmt.setMaximumFractionDigits(2);
        return (negative ? "-¥" : "¥") + fmt.format(abs / 100.0);
    }
}
