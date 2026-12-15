package com.example.couplecredit.api;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 预算金额的纯计算：解析、格式化、进度与超支。无 Android 依赖，便于 JVM 单测。
 *
 * <p>服务端口径（server/src/routes/budgets.js）：
 * <ul>
 * <li>入参 amount 为「元」，必须是数字且最多两位小数、&gt;0、≤99,999,999.99；</li>
 * <li>出参 used 为整数分；</li>
 * <li>{@code null}/0 表示删除该条预算，不是「设为 0 元预算」。</li>
 * </ul>
 * 因此 UI 里「输入框留空」= 清空预算，输入 0 视为非法，避免把「0 元预算」误当成已设置。
 */
public final class BudgetMath {

    public static final BigDecimal MAX_YUAN = new BigDecimal("99999999.99");
    public static final String RANGE_HINT = "需在 0.01 - 99,999,999.99 元之间";

    private static final java.util.regex.Pattern AMOUNT_PATTERN =
            java.util.regex.Pattern.compile("^\\d+(\\.\\d{1,2})?$");

    /** 解析结果状态 */
    public enum Status {
        /** 有金额，可用于保存 */
        OK,
        /** 空输入：表示清空该条预算 */
        EMPTY,
        /** 非法金额（0、负数、超两位小数、超上限、非数字） */
        INVALID
    }

    public static final class Amount {
        public final Status status;
        /** 仅 status == OK 时有意义 */
        public final long fen;

        private Amount(Status status, long fen) {
            this.status = status;
            this.fen = fen;
        }

        public boolean isOk() {
            return status == Status.OK;
        }

        /** 保存用「元」值；EMPTY 返回 null（= 清空），INVALID 返回 null 且调用方必须先拦下 */
        public BigDecimal yuanOrNull() {
            return status == Status.OK ? toYuan(fen) : null;
        }
    }

    private BudgetMath() {
    }

    public static Amount parse(String text) {
        if (text == null) return new Amount(Status.EMPTY, 0L);
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return new Amount(Status.EMPTY, 0L);
        if (!AMOUNT_PATTERN.matcher(trimmed).matches()) return new Amount(Status.INVALID, 0L);
        BigDecimal value = new BigDecimal(trimmed);
        if (value.compareTo(MAX_YUAN) > 0) return new Amount(Status.INVALID, 0L);
        if (value.signum() <= 0) return new Amount(Status.INVALID, 0L);
        return new Amount(Status.OK, value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact());
    }

    /** 分 → 元（BigDecimal，避免 double 误差进入请求体） */
    public static BigDecimal toYuan(long fen) {
        return BigDecimal.valueOf(fen, 2);
    }

    /** 输入框回显：有值返回两位小数，无值返回空串（不显示 0.00） */
    public static String editText(long fen) {
        return fen > 0 ? toYuan(fen).setScale(2, RoundingMode.HALF_UP).toPlainString() : "";
    }

    /** 展示金额：千分位 + 两位小数，不带货币符号 */
    public static String display(long fen) {
        return String.format(java.util.Locale.ROOT, "%,.2f", toYuan(fen));
    }

    /** 进度百分比；未设预算返回 0，超额时仍返回真实比例（可大于 100，供文案判断） */
    public static int percent(long usedFen, long amountFen) {
        if (amountFen <= 0) return 0;
        return (int) Math.round(usedFen * 100d / amountFen);
    }

    /** 进度条填充宽度：封顶 100，避免溢出绘制 */
    public static int barPercent(long usedFen, long amountFen) {
        return Math.min(100, Math.max(0, percent(usedFen, amountFen)));
    }

    /** 超支金额（分）；未超支返回 0 */
    public static long overFen(long usedFen, long amountFen) {
        return amountFen > 0 && usedFen > amountFen ? usedFen - amountFen : 0L;
    }

    public static boolean isOver(long usedFen, long amountFen) {
        return overFen(usedFen, amountFen) > 0;
    }

    /** 剩余金额（分），可为负 */
    public static long remainingFen(long usedFen, long amountFen) {
        return amountFen - usedFen;
    }

}
