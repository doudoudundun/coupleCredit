package com.example.couplecredit.autobill;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 的支付通知解析与去重引擎，无任何 Android Framework 依赖，可在 JVM 单测直接运行。
 *
 * <p>职责：
 * <ul>
 * <li>包名白名单（微信 / 支付宝），其他包直接丢弃；</li>
 * <li>从微信 / 支付宝系统通知文案中提取金额、渠道、商户、收支类型；</li>
 * <li>过滤营销、优惠券、立减金、验证码、群聊数字消息、余额宝收益等噪音；</li>
 * <li>标注敏感交易（转账、红包、退款、信用卡还款、理财转入）；</li>
 * <li>对 13–19 位卡号与 11 位手机号做脱敏；</li>
 * <li>提供 120 秒时间窗内存去重器 {@link DedupeCache}。</li>
 * </ul>
 */
public final class PaymentNotificationParser {

    public static final String PACKAGE_WECHAT = "com.tencent.mm";
    public static final String PACKAGE_ALIPAY = "com.eg.android.AlipayGphone";

    private PaymentNotificationParser() {
    }

    /** 解析结果类别。 */
    public enum Kind {
        /** 非白名单包名等，直接丢弃，不做任何处理。 */
        DISCARD,
        /** 噪音通知（营销 / 验证码 / 群聊等），忽略。 */
        IGNORE,
        /** 有效消费候选，交由上层上传或探针。 */
        CANDIDATE
    }

    /** 解析结果（不可变）。 */
    public static final class Result {
        public final Kind kind;
        /** discard / ignore 的原因，如 NON_WHITELIST_PACKAGE、MARKETING_NOISE。 */
        public final String reason;
        public final String packageName;
        /** wechat | alipay | bank | unknown。 */
        public final String payChannel;
        /** 金额（分）。 */
        public final long amountCents;
        public final String merchant;
        public final String title;
        /** 0 = 支出，1 = 收入。 */
        public final int incomeType;
        /** 敏感交易原因，如「转账」「红包」「退款」；普通消费为 null。 */
        public final String needsReviewReason;
        /** 未脱敏的原始文本（用于上报给服务端做 AI 归类）。 */
        public final String rawText;
        /** 脱敏后的通知标题（用于本地探针日志与上报）。 */
        public final String redactedTitle;
        /** 脱敏后的文本（用于本地探针日志与上报）。 */
        public final String redactedText;
        /** 归一化后的标题/商户键，用于兼容旧去重键。 */
        public final String normalizedKey;

        private Result(Kind kind, String reason, String packageName, String payChannel, long amountCents,
                       String merchant, String title, String redactedTitle, int incomeType,
                       String needsReviewReason, String rawText, String redactedText, String normalizedKey) {
            this.kind = kind;
            this.reason = reason;
            this.packageName = packageName;
            this.payChannel = payChannel;
            this.amountCents = amountCents;
            this.merchant = merchant;
            this.title = title;
            this.redactedTitle = redactedTitle;
            this.incomeType = incomeType;
            this.needsReviewReason = needsReviewReason;
            this.rawText = rawText;
            this.redactedText = redactedText;
            this.normalizedKey = normalizedKey;
        }

        public boolean isCandidate() {
            return kind == Kind.CANDIDATE;
        }

        /** 金额（元）。 */
        public double amount() {
            return amountCents / 100.0;
        }

        /** 去重键：packageName + "|" + amountCents + "|" + normalizedKey。 */
        public String dedupeKey() {
            return packageName + "|" + amountCents + "|" + normalizedKey;
        }

        /** 稳定事件去重标识：notif:<sha256前32位>。 */
        public String eventDedupeKey(String sbnKey, long postTime) {
            return buildNotificationEventRef(packageName, sbnKey, postTime, amountCents);
        }

        static Result discard(String reason) {
            return new Result(Kind.DISCARD, reason, null, null, 0, null, null, null, 0, null, null, null, null);
        }

        static Result ignore(String reason, String packageName, String title, String rawText) {
            return new Result(Kind.IGNORE, reason, packageName, null, 0, null, title, redactSensitiveText(title),
                    0, null, rawText, redactSensitiveText(rawText), null);
        }

        static Result candidate(String packageName, String payChannel, long amountCents, String merchant,
                                String title, String redactedTitle, int incomeType, String needsReviewReason,
                                String rawText, String redactedText, String normalizedKey) {
            return new Result(Kind.CANDIDATE, null, packageName, payChannel, amountCents, merchant,
                    title, redactedTitle, incomeType, needsReviewReason, rawText, redactedText, normalizedKey);
        }
    }

    /**
     * 解析一条通知。
     *
     * @param packageName 通知来源包名（微信 / 支付宝）
     * @param title       EXTRA_TITLE
     * @param text        EXTRA_TEXT
     * @param bigText     EXTRA_BIG_TEXT
     * @param subText     EXTRA_SUB_TEXT
     */
    public static Result parse(String packageName, String title, String text, String bigText, String subText) {
        String pkg = packageName == null ? "" : packageName;
        if (!PACKAGE_WECHAT.equals(pkg) && !PACKAGE_ALIPAY.equals(pkg)) {
            return Result.discard("NON_WHITELIST_PACKAGE");
        }

        String bodyOnly = join(text, bigText, subText);
        String rawText = join(title, text, bigText, subText);
        String redactedTitle = redactSensitiveText(title);
        String redacted = redactSensitiveText(rawText);

        if (isMarketingNoise(rawText)) {
            return Result.ignore("MARKETING_NOISE", pkg, title, rawText);
        }

        boolean hasForeignCurrency = FOREIGN_CURRENCY_PATTERN.matcher(rawText).find();
        boolean hasExplicitRmb = RMB_EXPLICIT_PATTERN.matcher(rawText).find();
        if (hasForeignCurrency && !hasExplicitRmb) {
            return Result.ignore("FOREIGN_CURRENCY", pkg, title, rawText);
        }

        AmountScan amountScan = scanAmounts(rawText);
        boolean paymentSignal = hasPaymentSignal(pkg, title, bodyOnly, rawText);

        if (amountScan.primaryCents == null || !paymentSignal) {
            // 群聊普通数字消息、无金额的凭证标题等
            String reason = amountScan.primaryCents == null ? "NO_AMOUNT" : "NOT_PAYMENT";
            return Result.ignore(reason, pkg, title, rawText);
        }

        String channel = PACKAGE_WECHAT.equals(pkg) ? "wechat" : "alipay";
        String merchant = extractMerchant(rawText);
        DirectionResult direction = detectDirection(rawText);
        String needsReview = detectSensitiveReason(rawText);
        if (needsReview == null && hasForeignCurrency) {
            needsReview = "含外币信息需核对";
        }
        if (needsReview == null && direction.conflict) {
            needsReview = "收支方向需核对";
        }
        if (needsReview == null && amountScan.multiple) {
            needsReview = "识别出多个金额";
        }
        String normalizedKey = normalizeKey(title, merchant);

        return Result.candidate(pkg, channel, amountScan.primaryCents, merchant, title, redactedTitle,
                direction.incomeType, needsReview, rawText, redacted, normalizedKey);
    }

    // ===== 脱敏 =====

    private static final Pattern CARD_PATTERN = Pattern.compile("(?<!\\d)(?:\\d[\\s-]?){12,18}\\d(?!\\d)");
    private static final Pattern PHONE_PATTERN = Pattern.compile("(?<!\\d)(1[3-9]\\d)[\\s-]?\\d{4}[\\s-]?(\\d{4})(?!\\d)");

    /** 对 13–19 位卡号（含空格/连字符）和 11 位手机号做掩码处理。先脱敏卡号，避免卡号内部子串误判。 */
    public static String redactSensitiveText(String text) {
        if (text == null) {
            return "";
        }
        String out = toAsciiDigits(text);
        Matcher card = CARD_PATTERN.matcher(out);
        StringBuffer cardBuf = new StringBuffer();
        while (card.find()) {
            String digits = card.group().replaceAll("[\\s-]+", "");
            String replacement = (digits.length() >= 13 && digits.length() <= 19)
                    ? maskCard(digits)
                    : card.group();
            card.appendReplacement(cardBuf, Matcher.quoteReplacement(replacement));
        }
        card.appendTail(cardBuf);
        out = cardBuf.toString();

        Matcher phone = PHONE_PATTERN.matcher(out);
        StringBuffer phoneBuf = new StringBuffer();
        while (phone.find()) {
            phone.appendReplacement(phoneBuf, Matcher.quoteReplacement(phone.group(1) + "****" + phone.group(2)));
        }
        phone.appendTail(phoneBuf);
        return phoneBuf.toString();
    }

    private static String toAsciiDigits(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '\uFF10' && c <= '\uFF19') {
                sb.append((char) ('0' + (c - '\uFF10')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String maskCard(String digits) {
        if (digits.length() <= 8) {
            return digits;
        }
        return digits.substring(0, 4) + "****" + digits.substring(digits.length() - 4);
    }

    // ===== 金额提取 / 外币过滤 =====

    private static final String FOREIGN_SUFFIX =
            "(?!(?i)[ \\t]*(?:(?:JPY|USD|EUR|GBP|HKD|MOP|TWD|KRW|SGD|AUD|CAD|THB|CHF|NZD|MYR|CNH)(?=$|[^A-Za-z])"
                    + "|日元|美元|美金|欧元|英镑|港币|港元|澳元|加元|韩元|新台币|台币|泰铢|新加坡元))";
    private static final Pattern FOREIGN_CURRENCY_PATTERN = Pattern.compile(
            "(?i)(?:^|[^A-Za-z])(?:JPY|USD|EUR|GBP|HKD|MOP|TWD|KRW|SGD|AUD|CAD|THB|CHF|NZD|MYR|CNH)(?=$|[^A-Za-z])"
                    + "|日元|美元|美金|欧元|英镑|港币|港元|澳元|加元|韩元|新台币|台币|泰铢|新加坡元|(?:US|HK|NT|AU|CA|SG)\\$|[€£₩฿]");
    private static final Pattern RMB_EXPLICIT_PATTERN = Pattern.compile(
            "(?i)(?:人民币|CNY|RMB)[：: \\t]*[¥￥]?[ \\t]*(?:\\d{1,3}(?:,\\d{3})+|\\d{1,7})(?:\\.\\d{1,2})?"
                    + "|(?<![\\d.,])(?:[¥￥][ \\t]*)?(?:\\d{1,3}(?:,\\d{3})+|\\d{1,7})(?:\\.\\d{1,2})?[ \\t]*(?:元人民币|人民币|CNY|RMB|元"
                    + FOREIGN_SUFFIX + ")");
    /** 人民币符号前缀（仅 ¥ / ￥，排除紧跟外币代码/单位的金额，避免把美元 $ / 日元 ¥ JPY 当成人民币）。 */
    private static final Pattern CURRENCY_SYMBOL = Pattern.compile(
            "[¥￥]\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d{1,7})(?:\\.\\d{1,2})?)(?![\\d.]|,\\d)" + FOREIGN_SUFFIX);
    private static final Pattern YUAN_SUFFIX = Pattern.compile(
            "(?<![\\d.,])((?:\\d{1,3}(?:,\\d{3})+|\\d{1,7})(?:\\.\\d{1,2})?)\\s*元" + FOREIGN_SUFFIX);

    private static final class AmountMatch {
        final int start;
        final long cents;

        AmountMatch(int start, long cents) {
            this.start = start;
            this.cents = cents;
        }
    }

    private static final class AmountScan {
        final Long primaryCents;
        final boolean multiple;

        AmountScan(Long primaryCents, boolean multiple) {
            this.primaryCents = primaryCents;
            this.multiple = multiple;
        }
    }

    static Long parseAmountCents(String text) {
        return scanAmounts(text).primaryCents;
    }

    static AmountScan scanAmounts(String text) {
        if (text == null) {
            return new AmountScan(null, false);
        }
        List<AmountMatch> matches = new ArrayList<>();
        collectMatches(CURRENCY_SYMBOL.matcher(text), matches);
        collectMatches(YUAN_SUFFIX.matcher(text), matches);
        if (matches.isEmpty()) {
            return new AmountScan(null, false);
        }
        Collections.sort(matches, Comparator.comparingInt(m -> m.start));
        Set<Long> distinct = new LinkedHashSet<>();
        for (AmountMatch match : matches) {
            if (match.cents > 0) {
                distinct.add(match.cents);
            }
        }
        if (distinct.isEmpty()) {
            return new AmountScan(null, false);
        }
        Long first = distinct.iterator().next();
        return new AmountScan(first, distinct.size() > 1);
    }

    private static void collectMatches(Matcher matcher, List<AmountMatch> out) {
        while (matcher.find()) {
            Long cents = toCents(matcher.group(1));
            if (cents != null && cents > 0) {
                out.add(new AmountMatch(matcher.start(), cents));
            }
        }
    }

    private static Long toCents(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            String cleaned = raw.replace(",", "");
            return new BigDecimal(cleaned)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
        } catch (Exception e) {
            return null;
        }
    }

    // ===== 支付信号 / 噪音 =====

    private static final String[] OFFICIAL_WECHAT_PAYMENT_TITLES = {
            "微信支付", "微信支付凭证", "微信收款助手", "微信收款商业版", "服务通知", "微信转账", "支付助手"
    };
    private static final Pattern WECHAT_TITLE_FOLD_PREFIX = Pattern.compile("^\\[\\d+条\\]\\s*");
    private static final Pattern WECHAT_TITLE_COUNT_SUFFIX = Pattern.compile("\\s*[（(]\\d+[）)]$");
    private static final String[] STRONG_SERVICE_NOTICE_PHRASES = {
            "已支付", "支付成功", "成功支付", "付款成功", "实付款", "实付金额",
            "收款到账", "收款成功", "收到转账", "收到红包", "收到一个红包",
            "退款成功", "退款到账", "扣款成功", "消费成功"
    };
    private static final String[] WECHAT_TX_KEYWORDS = {
            "已支付", "支付成功", "成功支付", "付款", "收款成功", "收款到账", "已收款", "收款方",
            "支付凭证", "转账", "红包", "退款", "还款", "入账", "到账", "支出", "扣款"
    };
    private static final Pattern WECHAT_PREFIX_PATTERN = Pattern.compile(
            "^(?:\\[\\d+条\\]\\s*)?微信支付[：:]\\s*(?:已支付|支付成功|付款|收款(?:成功|到账)|已收款|退款|转账|向)");
    private static final String[] ALIPAY_TX_KEYWORDS = {
            "支出", "付款", "已支付", "支付成功", "收款成功", "收款到账", "已收款", "收款方",
            "到账", "入账", "退款", "转账", "红包", "还款", "扣款", "交易提醒", "账单详情"
    };

    private static String normalizeWechatTitle(String title) {
        if (title == null) {
            return "";
        }
        String normalized = WECHAT_TITLE_FOLD_PREFIX.matcher(title.trim()).replaceFirst("");
        return WECHAT_TITLE_COUNT_SUFFIX.matcher(normalized).replaceFirst("").trim();
    }

    private static boolean isOfficialWechatTitle(String title) {
        String normalized = normalizeWechatTitle(title);
        if (normalized.isEmpty()) {
            return false;
        }
        for (String official : OFFICIAL_WECHAT_PAYMENT_TITLES) {
            if (normalized.equals(official)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPaymentSignal(String pkg, String title, String bodyOnly, String rawText) {
        if (rawText == null) {
            return false;
        }
        if (PACKAGE_WECHAT.equals(pkg)) {
            boolean hasTitle = title != null && !title.trim().isEmpty();
            if (hasTitle) {
                if (!isOfficialWechatTitle(title)) {
                    return false;
                }
                if ("服务通知".equals(normalizeWechatTitle(title))) {
                    return containsAny(bodyOnly, STRONG_SERVICE_NOTICE_PHRASES);
                }
                return containsAny(bodyOnly, WECHAT_TX_KEYWORDS);
            }
            return WECHAT_PREFIX_PATTERN.matcher(bodyOnly).find();
        }
        return containsAny(bodyOnly, ALIPAY_TX_KEYWORDS)
                || containsAny(title == null ? "" : title, "交易提醒", "账单详情", "支付凭证");
    }

    /** 为同一通知事件生成跨时间桶稳定的 SHA-256 事件标识。 */
    public static String buildNotificationEventRef(String packageName, String sbnKey, long postTime, long amountCents) {
        String pkg = packageName == null ? "" : packageName;
        String safeKey = sbnKey == null ? "" : sbnKey;
        String payload = pkg + "|" + safeKey + "|" + postTime + "|" + amountCents;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return "notif:" + hex.substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            return "notif:" + Math.abs(payload.hashCode());
        }
    }

    private static final String[] NOISE_KEYWORDS = {
            "优惠券", "优惠", "立减", "立减金", "满减", "折扣", "抵用券", "代金券", "领券", "抢券",
            "抽奖", "中奖", "秒杀", "抢购", "活动", "广告", "营销", "推荐", "关注", "订阅",
            "保险", "贷款", "提额", "办卡", "验证码", "群聊", "余额宝", "收益", "到账收益",
            "花呗提额", "借呗", "网商贷"
    };

    private static boolean isMarketingNoise(String text) {
        if (text == null) {
            return false;
        }
        for (String keyword : NOISE_KEYWORDS) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    // ===== 敏感交易 =====

    private static String detectSensitiveReason(String text) {
        if (containsAny(text, "红包")) {
            return "红包";
        }
        if (containsAny(text, "退款")) {
            return "退款";
        }
        if (containsAny(text, "转账", "转出")) {
            return "转账";
        }
        if (containsAny(text, "信用卡还款", "还款", "还信用卡")) {
            return "信用卡还款";
        }
        if (containsAny(text, "理财", "基金", "转入", "购买理财")) {
            return "理财转入";
        }
        return null;
    }

    private static final class DirectionResult {
        final int incomeType;
        final boolean conflict;

        DirectionResult(int incomeType, boolean conflict) {
            this.incomeType = incomeType;
            this.conflict = conflict;
        }
    }

    private static final String[] INCOME_PHRASES = {
            "收款成功", "收款到账", "收到转账", "收到红包", "收到一个红包", "收到款项",
            "已收款", "收入金额", "入账金额", "已入账", "到账金额", "退款到账", "退款成功", "向你转账"
    };
    private static final String[] EXPENSE_PHRASES = {
            "已支付", "支付成功", "成功支付", "付款成功", "实付款", "实付金额",
            "支出金额", "扣款成功", "消费成功", "的支出"
    };
    private static final Pattern TO_EXPENSE_MERCHANT = Pattern.compile("向[^\\n]{1,30}?(?:付款|支付)");

    private static DirectionResult detectDirection(String text) {
        boolean incomeDetected = containsAny(text, INCOME_PHRASES);
        boolean expenseDetected = containsAny(text, EXPENSE_PHRASES)
                || TO_EXPENSE_MERCHANT.matcher(text).find();
        if (incomeDetected && expenseDetected) {
            return new DirectionResult(0, true);
        }
        return new DirectionResult(incomeDetected ? 1 : 0, false);
    }

    // ===== 商户 / 归一化 =====

    private static final Pattern TO_MERCHANT = Pattern.compile("向(.{1,20}?)(?:付款|转账|收款)");

    private static String extractMerchant(String text) {
        Matcher m = TO_MERCHANT.matcher(text);
        if (m.find()) {
            String merchant = m.group(1).trim();
            if (!merchant.isEmpty()) {
                return merchant;
            }
        }
        return null;
    }

    private static String normalizeKey(String title, String merchant) {
        StringBuilder raw = new StringBuilder();
        if (title != null) {
            raw.append(title);
        }
        raw.append('|');
        if (merchant != null) {
            raw.append(merchant);
        }
        String lower = raw.toString().toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(c);
            }
        }
        String result = out.toString().trim();
        return result.isEmpty() ? "nokey" : result;
    }

    // ===== 工具 =====

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.trim().isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(part.trim());
            }
        }
        return sb.toString();
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 时间窗内存去重器：120 秒窗口内，相同键只放行一次。
     * 避免红米折叠通知刷新（同一条支付通知被系统反复投递）导致重复上传。
     */
    public static final class DedupeCache {
        private final long windowMs;
        private final Map<String, Long> seen = new HashMap<>();

        public DedupeCache() {
            this(120_000L);
        }

        public DedupeCache(long windowMs) {
            this.windowMs = windowMs;
        }

        /**
         * @return true 表示该键在时间窗内已出现过（应跳过）；false 表示首次出现（记录并放行）。
         */
        public synchronized boolean isDuplicate(String key, long nowMs) {
            Long previous = seen.get(key);
            if (previous != null && nowMs - previous <= windowMs) {
                return true;
            }
            seen.put(key, nowMs);
            return false;
        }

        /** 清理过期键，返回清理后仍存活的键数量。 */
        public synchronized int purge(long nowMs) {
            seen.entrySet().removeIf(e -> nowMs - e.getValue() > windowMs);
            return seen.size();
        }

        public synchronized int size() {
            return seen.size();
        }
    }

    /**
     * 对称式分组摘要与子通知 5 秒去重器：
     * <ul>
     * <li>仅收到携带真实交易的摘要通知时放行，绝不静默漏单；</li>
     * <li>若子通知先到、同交易摘要在窗口内随后到达，跳过摘要；</li>
     * <li>若摘要先到、同交易子通知在窗口内随后到达，跳过重复子通知（1:1 消费）；</li>
     * <li>连续两笔独立非摘要子通知之间互不拦截。</li>
     * </ul>
     */
    public static final class GroupSummaryDeduper {
        private final long windowMs;
        private final Map<String, Long> recentChildren = new HashMap<>();
        private final Map<String, Long> recentSummaries = new HashMap<>();

        public GroupSummaryDeduper() {
            this(5_000L);
        }

        public GroupSummaryDeduper(long windowMs) {
            this.windowMs = windowMs;
        }

        public synchronized boolean isDuplicateSummaryPair(String contentKey, boolean isGroupSummary, long nowMs) {
            if (contentKey == null || contentKey.trim().isEmpty()) {
                return false;
            }
            purgeExpired(nowMs);
            if (isGroupSummary) {
                Long childTs = recentChildren.get(contentKey);
                if (childTs != null && nowMs >= childTs && nowMs - childTs <= windowMs) {
                    recentChildren.remove(contentKey);
                    return true;
                }
                recentSummaries.put(contentKey, nowMs);
                return false;
            } else {
                Long summaryTs = recentSummaries.get(contentKey);
                if (summaryTs != null && nowMs >= summaryTs && nowMs - summaryTs <= windowMs) {
                    recentSummaries.remove(contentKey);
                    return true;
                }
                recentChildren.put(contentKey, nowMs);
                return false;
            }
        }

        private void purgeExpired(long nowMs) {
            recentChildren.entrySet().removeIf(e -> nowMs < e.getValue() || nowMs - e.getValue() > windowMs);
            recentSummaries.entrySet().removeIf(e -> nowMs < e.getValue() || nowMs - e.getValue() > windowMs);
        }
    }
}
