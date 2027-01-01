package com.example.couplecredit.utils;

import java.util.Locale;

/**
 * 记账键盘纯整数分表达式计算器（与 iOS billCalculator.ts 口径完全对齐）。
 * 支持数字、小数点（每项最多两位小数）、加减运算符与退格删除，保存时以精确整数分求值。
 */
public final class BillCalculator {

    private static final long MAX_CENTS = 999_999_999_99L; // ~10 亿元上限，防止溢出

    private BillCalculator() {}

    /**
     * 按键编辑当前表达式；返回规范化后的表达式字符串（清空后返回空串 ""）。
     */
    public static String applyKey(String rawExpression, String key) {
        String expression = rawExpression == null ? "" : rawExpression.trim();
        if (key == null || key.isEmpty()) {
            return expression;
        }
        if ("delete".equals(key)) {
            if (expression.isEmpty()) {
                return "";
            }
            return expression.substring(0, expression.length() - 1);
        }

        String term = currentTerm(expression);
        if (key.length() == 1 && key.charAt(0) >= '0' && key.charAt(0) <= '9') {
            int dotIndex = term.indexOf('.');
            if (dotIndex >= 0 && term.length() - dotIndex - 1 >= 2) {
                return expression;
            }
            // 整数部分超过 9 位则忽略，防止输入过长导致溢出
            int intDigits = dotIndex >= 0 ? dotIndex : term.length();
            if (dotIndex < 0 && intDigits >= 9 && !"0".equals(term)) {
                return expression;
            }
            if ("0".equals(term)) {
                return expression.substring(0, expression.length() - 1) + key;
            }
            return expression + key;
        }

        if (".".equals(key)) {
            if (term.contains(".")) {
                return expression;
            }
            return expression + (term.isEmpty() ? "0." : ".");
        }

        if ("+".equals(key) || "-".equals(key)) {
            if (expression.isEmpty() || "0".equals(expression)) {
                return expression;
            }
            String trimmed = expression.endsWith(".")
                    ? expression.substring(0, expression.length() - 1)
                    : expression;
            if (trimmed.isEmpty()) {
                return "";
            }
            char last = trimmed.charAt(trimmed.length() - 1);
            if (last == '+' || last == '-') {
                return trimmed.substring(0, trimmed.length() - 1) + key;
            }
            return trimmed + key;
        }

        return expression;
    }

    /** 是否包含加减运算符。 */
    public static boolean hasOperator(String expression) {
        if (expression == null || expression.isEmpty()) {
            return false;
        }
        for (int i = 0; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (c == '+' || c == '-') {
                return true;
            }
        }
        return false;
    }

    /**
     * 以精确整数分求值金额表达式（如 "12.5+8.3-2" -> 1880）。
     * 表达式为空、以运算符结尾或格式非法时抛出 IllegalArgumentException。
     */
    public static long evaluateCents(String rawExpression) {
        String normalized = rawExpression == null ? "" : rawExpression.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("请输入金额");
        }
        char lastChar = normalized.charAt(normalized.length() - 1);
        if (lastChar == '+' || lastChar == '-') {
            throw new IllegalArgumentException("请完成金额表达式");
        }

        long total = 0L;
        int sign = 1;
        int termStart = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            boolean atEnd = (i == normalized.length());
            char c = atEnd ? 0 : normalized.charAt(i);
            if (atEnd || c == '+' || c == '-') {
                if (i == termStart) {
                    throw new IllegalArgumentException("金额表达式格式不正确");
                }
                String token = normalized.substring(termStart, i);
                long cents = parseYuanTokenToCents(token);
                total += sign * cents;
                if (Math.abs(total) > MAX_CENTS) {
                    throw new IllegalArgumentException("金额超出支持范围");
                }
                if (!atEnd) {
                    sign = (c == '-') ? -1 : 1;
                    termStart = i + 1;
                }
            }
        }
        return total;
    }

    /**
     * 当表达式包含运算符且末尾完整时，返回实时计算预览文本（例如 "21.5"），否则返回 null。
     */
    public static String expressionResultText(String rawExpression) {
        if (rawExpression == null) {
            return null;
        }
        String normalized = rawExpression.trim();
        if (!hasOperator(normalized)) {
            return null;
        }
        char last = normalized.charAt(normalized.length() - 1);
        if (last == '+' || last == '-') {
            return null;
        }
        try {
            long cents = evaluateCents(normalized);
            return centsToYuanCompact(cents);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** 整数分转简洁元字符串（1800 -> "18"，1850 -> "18.5"，1855 -> "18.55"，-500 -> "-5"）。 */
    public static String centsToYuanCompact(long cents) {
        boolean negative = cents < 0;
        long abs = Math.abs(cents);
        long yuan = abs / 100L;
        long rem = abs % 100L;
        String sign = negative ? "-" : "";
        if (rem == 0L) {
            return sign + yuan;
        }
        if (rem % 10L == 0L) {
            return String.format(Locale.US, "%s%d.%d", sign, yuan, rem / 10L);
        }
        return String.format(Locale.US, "%s%d.%02d", sign, yuan, rem);
    }

    /** 整数分转标准两位小数 double（精确到分）。 */
    public static double centsToYuanDouble(long cents) {
        return cents / 100.0;
    }

    /** 将单个非负元字面量（如 "12", "12.5", "12.50", "12."）解析为整数分。 */
    public static long parseYuanTokenToCents(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("金额格式不正确");
        }
        int dotIndex = token.indexOf('.');
        String intPart;
        String fracPart;
        if (dotIndex < 0) {
            intPart = token;
            fracPart = "";
        } else {
            if (token.indexOf('.', dotIndex + 1) >= 0) {
                throw new IllegalArgumentException("金额格式不正确");
            }
            intPart = token.substring(0, dotIndex);
            fracPart = token.substring(dotIndex + 1);
        }
        if (intPart.isEmpty() && fracPart.isEmpty()) {
            throw new IllegalArgumentException("金额格式不正确");
        }
        if (fracPart.length() > 2) {
            throw new IllegalArgumentException("金额最多支持两位小数");
        }
        long yuan = 0L;
        if (!intPart.isEmpty()) {
            for (int i = 0; i < intPart.length(); i++) {
                char c = intPart.charAt(i);
                if (c < '0' || c > '9') {
                    throw new IllegalArgumentException("金额格式不正确");
                }
                yuan = yuan * 10L + (c - '0');
                if (yuan > MAX_CENTS / 100L) {
                    throw new IllegalArgumentException("金额超出支持范围");
                }
            }
        }
        long fracCents = 0L;
        if (fracPart.length() == 1) {
            char c0 = fracPart.charAt(0);
            if (c0 < '0' || c0 > '9') {
                throw new IllegalArgumentException("金额格式不正确");
            }
            fracCents = (c0 - '0') * 10L;
        } else if (fracPart.length() == 2) {
            char c0 = fracPart.charAt(0);
            char c1 = fracPart.charAt(1);
            if (c0 < '0' || c0 > '9' || c1 < '0' || c1 > '9') {
                throw new IllegalArgumentException("金额格式不正确");
            }
            fracCents = (c0 - '0') * 10L + (c1 - '0');
        }
        return yuan * 100L + fracCents;
    }

    private static String currentTerm(String expression) {
        int plus = expression.lastIndexOf('+');
        int minus = expression.lastIndexOf('-');
        int split = Math.max(plus, minus);
        return split < 0 ? expression : expression.substring(split + 1);
    }
}
