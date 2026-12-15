package com.example.couplecredit.autobill;

import java.util.Locale;

/**
 * 纯 Java 本地分类推荐器（无 Android Framework 依赖，可在 JVM 单测直接运行）。
 *
 * <p>优先使用本地记录的「商户 → 默认分类」映射，未命中时按关键词回落到标准分类名。
 */
public final class AutoBillCategoryMatcher {

    private static final class KeywordRule {
        final String category;
        final String[] keywords;

        KeywordRule(String category, String... keywords) {
            this.category = category;
            this.keywords = keywords;
        }
    }

    private static final KeywordRule[] INCOME_RULES = {
            new KeywordRule("工资", "工资", "薪资", "薪水", "月薪", "发薪", "代发"),
            new KeywordRule("礼金", "红包", "礼金", "压岁钱"),
            new KeywordRule("理财", "理财", "收益", "利息", "分红"),
            new KeywordRule("兼职", "兼职", "外快", "副业", "报酬")
    };

    private static final KeywordRule[] EXPENSE_RULES = {
            new KeywordRule("饮品", "瑞幸", "星巴克", "喜茶", "霸王茶姬", "奈雪", "蜜雪", "茶百道", "古茗", "库迪",
                    "咖啡", "奶茶", "茶饮", "饮品", "果汁"),
            new KeywordRule("餐品", "美团外卖", "饿了么", "麦当劳", "肯德基", "汉堡", "餐厅", "饭店", "餐饮", "面馆",
                    "火锅", "烧烤", "麻辣烫", "食堂", "早餐", "午餐", "晚餐", "外卖", "快餐", "美食", "烘焙", "面包"),
            new KeywordRule("水果", "百果园", "鲜丰", "水果", "果切", "果园"),
            new KeywordRule("停车", "停车", "泊车", "车位", "捷停车", "etcp"),
            new KeywordRule("交通", "滴滴", "高德打车", "曹操", "t3出行", "哈啰", "青桔", "单车", "地铁", "公交",
                    "12306", "铁路", "高铁", "打车", "出租车", "中石化", "中石油", "加油", "高速", "etc", "机票", "航空"),
            new KeywordRule("购物", "淘宝", "天猫", "京东", "拼多多", "抖音电商", "得物", "唯品会", "盒马", "山姆",
                    "永辉", "沃尔玛", "大润发", "全家", "罗森", "7-11", "7eleven", "便利店", "超市", "百货",
                    "商场", "优衣库", "名创优品"),
            new KeywordRule("娱乐", "猫眼", "淘票票", "电影", "影城", "steam", "网易游戏", "腾讯游戏", "ktv", "游乐园", "桌游"),
            new KeywordRule("医疗", "医院", "诊所", "药房", "大药房", "体检", "牙科", "口腔", "医疗"),
            new KeywordRule("通讯", "中国移动", "中国联通", "中国电信", "话费", "流量", "宽带"),
            new KeywordRule("住宿", "酒店", "民宿", "华住", "亚朵", "如家", "全季", "房租", "水费", "电费", "燃气", "物业"),
            new KeywordRule("会员", "会员", "vip", "腾讯视频", "爱奇艺", "优酷", "哔哩哔哩", "b站", "网易云音乐", "qq音乐", "icloud"),
            new KeywordRule("日常", "日用", "洗衣", "理发", "美发", "快递", "顺丰", "菜鸟", "驿站")
    };

    private AutoBillCategoryMatcher() {
    }

    /**
     * 为捕获的支付通知推荐分类名。
     */
    public static String suggestCategory(AutoBillLocalStore store,
                                         String merchant,
                                         String fallbackText,
                                         int incomeType) {
        if (store != null && merchant != null && !merchant.trim().isEmpty()) {
            String remembered = store.findMerchantCategory(merchant, incomeType);
            if (remembered != null && !remembered.trim().isEmpty()) {
                return remembered.trim();
            }
        }

        String combined = buildMatchText(merchant, fallbackText);
        if (combined.isEmpty()) {
            return "其他";
        }
        KeywordRule[] rules = incomeType == 1 ? INCOME_RULES : EXPENSE_RULES;
        return matchKeywordRules(combined, rules);
    }

    private static String matchKeywordRules(String normalizedText, KeywordRule[] rules) {
        for (KeywordRule rule : rules) {
            for (String keyword : rule.keywords) {
                if (normalizedText.contains(keyword)) {
                    return rule.category;
                }
            }
        }
        return "其他";
    }

    private static String buildMatchText(String merchant, String fallbackText) {
        StringBuilder sb = new StringBuilder();
        if (merchant != null && !merchant.trim().isEmpty()) {
            sb.append(merchant.trim().toLowerCase(Locale.ROOT));
        }
        if (fallbackText != null && !fallbackText.trim().isEmpty()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(fallbackText.trim().toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }
}
