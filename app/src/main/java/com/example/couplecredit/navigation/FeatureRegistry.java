package com.example.couplecredit.navigation;

import androidx.annotation.Nullable;

import com.example.couplecredit.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class FeatureRegistry {
    public static final String BILLS_HOME = "bills.home";
    public static final String BILLS_CREATE = "bills.create";
    public static final String CHAT_HOME = "chat.home";
    public static final String BILLS_PLANS = "bills.plans";
    public static final String BILLS_REPORT = "bills.report";
    public static final String BILLS_BUDGET = "bills.budget";
    public static final String BILLS_CATEGORIES = "bills.categories";
    public static final String INVENTORY_HOME = "inventory.home";
    public static final String BEADS_HOME = "beads.home";
    public static final String RECIPES_HOME = "recipes.home";
    public static final String RECIPES_CART = "recipes.cart";
    public static final String EATOUT_HOME = "eatout.home";
    public static final String CALORIES_HOME = "calories.home";
    public static final String TODOS_HOME = "todos.home";
    public static final String ASSETS_HOME = "assets.home";
    public static final String VAULT_HOME = "vault.home";
    public static final String PERIOD_HOME = "period.home";
    public static final String DIARY_HOME = "diary.home";
    public static final String DIARY_ALBUM = "diary.album";
    public static final String PROFILE_HOME = "profile.home";
    public static final String SETTINGS_HOME = "settings.home";
    public static final String COUPLE_MANAGE = "couple.manage";
    public static final String CHAT_BACKGROUND = "chat.background";

    public static final class Group {
        private final String id;
        private final String title;

        private Group(String id, String title) {
            this.id = id;
            this.title = title;
        }

        public String getId() { return id; }
        public String getTitle() { return title; }
    }

    private static final List<Group> GROUPS = Collections.unmodifiableList(Arrays.asList(
            new Group("money", "记账"),
            new Group("inventory", "物资与手工"),
            new Group("food", "饮食"),
            new Group("together", "共同生活"),
            new Group("life", "生活"),
            new Group("manage", "账号与管理")
    ));

    private static final List<FeatureDef> FEATURES;
    private static final Map<String, FeatureDef> BY_ID;
    private static final Set<String> ROUTE_IDS;

    static {
        List<FeatureDef> features = new ArrayList<>();
        features.add(feature(BILLS_HOME, "main.bills", "money", "记账", "记账",
                "查看账单、记一笔、聊天记账、共同计划与原统计报表", R.drawable.ic_money,
                Arrays.asList("首页", "账单", "流水", "账本"),
                Arrays.asList(BILLS_CREATE, CHAT_HOME, BILLS_PLANS, BILLS_REPORT),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(BILLS_CREATE, "head.addBill", "money", "记一笔", "记一笔",
                "打开现有记账表单，保留图片、小钱包和账单归属", R.drawable.ic_edit,
                Arrays.asList("新增账单", "添加账单", "记账"), Collections.emptyList(),
                FeatureDef.Kind.ACTION, false));
        features.add(feature(CHAT_HOME, "head.chat", "money", "聊天记账", "聊天",
                "保留聊天记录、AI 提取与确认流程", R.drawable.ic_chat_send,
                Arrays.asList("聊天", "AI", "智能记账", "对话"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(BILLS_PLANS, "head.sharedPlans", "money", "共同计划", "计划",
                "原有共同计划与小钱包，不与新共同目标混用", R.drawable.ic_heart_filled,
                Arrays.asList("计划", "小钱包", "存钱", "攒钱"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(BILLS_REPORT, "head.report", "money", "统计报表", "报表",
                "原月份、收支、归属、日趋势与分类统计", R.drawable.ic_grid_view,
                Arrays.asList("统计", "图表", "分析", "月报"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(BILLS_BUDGET, "activity.budget", "money", "预算", "预算",
                "月度总预算与分类预算、本月已用与超支；预算按月常设，年份只切换统计窗口",
                R.drawable.ic_money,
                Arrays.asList("预算", "月度预算", "分类预算", "超支", "还剩多少"),
                Collections.singletonList(BILLS_CATEGORIES),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(BILLS_CATEGORIES, "activity.categories", "money", "分类管理", "分类",
                "账单收支分类：新增、改名、归档恢复与排序；分类身份是稳定 ID，改名不影响历史账单",
                R.drawable.ic_grid_view,
                Arrays.asList("分类", "类别", "标签", "收支分类", "归档分类"),
                Collections.emptyList(),
                FeatureDef.Kind.ACTION, true));
        features.add(feature(INVENTORY_HOME, "main.inventory", "inventory", "物资", "物资",
                "库存、保质期、图片、入库与消耗", R.drawable.ic_inventory,
                Arrays.asList("库存", "囤货", "物品"), Collections.singletonList(BEADS_HOME),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(BEADS_HOME, "main.beads", "inventory", "拼豆", "拼豆",
                "颜色库存、图纸、识色、图片转换和制作扣料", R.drawable.ic_grid_view,
                Arrays.asList("拼豆库存", "图纸", "手工", "识色"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(RECIPES_HOME, "main.recipes", "food", "菜谱", "菜谱",
                "菜谱分类、食材步骤、库存推荐、批量烹饪与热量", R.drawable.ic_recipe,
                Arrays.asList("食谱", "菜单", "做饭", "烹饪", "今天吃什么"),
                Arrays.asList(RECIPES_CART, EATOUT_HOME, CALORIES_HOME),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(RECIPES_CART, "activity.cart", "food", "本餐选菜", "本餐选菜",
                "选择本餐菜谱，逐道烹饪并核对库存消耗", R.drawable.ic_cart,
                Arrays.asList("购物车", "待烹饪", "加入本餐", "批量烹饪"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(EATOUT_HOME, "main.eatout", "food", "外食", "外食",
                "餐厅记录、外食热量与历史", R.drawable.ic_restaurant,
                Arrays.asList("出去吃", "餐厅", "饭店", "外食记录"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(CALORIES_HOME, "activity.calories", "food", "热量", "热量",
                "热量目标、食物检索、历史与关联记录", R.drawable.ic_heart_filled,
                Arrays.asList("卡路里", "营养", "热量管理", "饮食记录"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(TODOS_HOME, "main.todos", "life", "待办", "待办",
                "待办、重复规则、完成撤销与提醒", R.drawable.ic_todo,
                Arrays.asList("待办事项", "任务", "提醒", "Todo"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(ASSETS_HOME, "activity.assets", "life", "资产", "资产",
                "原资产字段、历史、查询与编辑流程", R.drawable.ic_asset,
                Arrays.asList("我的资产", "物品资产", "价值"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(VAULT_HOME, "activity.vault", "life", "账号保险箱", "保险箱",
                "现有账号保险箱与详情编辑", R.drawable.ic_vault_lock,
                Arrays.asList("保险箱", "账号", "密码本", "凭据"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(PERIOD_HOME, "activity.period", "life", "经期", "经期",
                "经期记录、历史与预测", R.drawable.ic_calendar,
                Arrays.asList("生理期", "月经", "经期管理"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(DIARY_HOME, "activity.diary", "together", "共同小记", "小记",
                "两人的时间线、图片、评论、贴纸与已读", R.drawable.ic_heart_filled,
                Arrays.asList("共同小记", "日记", "小记", "回忆", "二人记录"),
                Collections.singletonList(DIARY_ALBUM), FeatureDef.Kind.ROOT, true));
        features.add(feature(DIARY_ALBUM, "activity.diaryAlbum", "together", "回忆册", "回忆册",
                "把当前共同空间的小记按月装订成册并导出长图", R.drawable.ic_grid_view,
                Arrays.asList("回忆册", "月度小记", "月册", "长图", "小记合集"),
                Collections.singletonList(DIARY_HOME), FeatureDef.Kind.ROOT, true));
        features.add(feature(PROFILE_HOME, "main.profile", "manage", "我的", "我的",
                "个人概览、账号状态、原快捷入口与设置", R.drawable.ic_profile,
                Arrays.asList("个人", "账号", "资料", "退出登录"),
                Arrays.asList(SETTINGS_HOME, COUPLE_MANAGE, CHAT_BACKGROUND),
                FeatureDef.Kind.ROOT, false));
        features.add(feature(SETTINGS_HOME, "activity.settings", "manage", "个人设置", "设置",
                "资料、头像、改密、服务器与账号管理", R.drawable.ic_edit,
                Arrays.asList("设置", "个人设置", "服务器", "修改密码"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(COUPLE_MANAGE, "activity.couple", "manage", "情侣绑定", "情侣",
                "邀请码、情侣绑定与关系管理入口", R.drawable.ic_heart_filled,
                Arrays.asList("情侣", "绑定", "邀请", "伴侣", "对象"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, true));
        features.add(feature(CHAT_BACKGROUND, "activity.chatBackground", "manage", "聊天背景", "背景",
                "设置现有聊天背景", R.drawable.ic_image,
                Arrays.asList("聊天背景", "背景图片", "聊天设置"), Collections.emptyList(),
                FeatureDef.Kind.ROOT, false));

        Map<String, FeatureDef> byId = new LinkedHashMap<>();
        Set<String> routeIds = new LinkedHashSet<>();
        Set<String> groupIds = new LinkedHashSet<>();
        for (Group group : GROUPS) groupIds.add(group.id);
        for (FeatureDef feature : features) {
            if (byId.put(feature.getFeatureId(), feature) != null) {
                throw new IllegalStateException("Duplicate featureId: " + feature.getFeatureId());
            }
            if (!routeIds.add(feature.getRouteId())) {
                throw new IllegalStateException("Duplicate routeId: " + feature.getRouteId());
            }
            if (!groupIds.contains(feature.getGroup())) {
                throw new IllegalStateException("Unknown feature group: " + feature.getGroup());
            }
        }
        for (FeatureDef feature : features) {
            for (String relatedId : feature.getRelatedFeatureIds()) {
                FeatureDef related = byId.get(relatedId);
                if (related == null || related == feature) {
                    throw new IllegalStateException("Invalid related feature: " + relatedId);
                }
            }
        }
        FEATURES = Collections.unmodifiableList(features);
        BY_ID = Collections.unmodifiableMap(byId);
        ROUTE_IDS = Collections.unmodifiableSet(routeIds);
    }

    private FeatureRegistry() {
    }

    private static FeatureDef feature(String id, String route, String group, String title,
                                      String shortLabel, String description, int iconResId,
                                      List<String> aliases, List<String> related,
                                      FeatureDef.Kind kind, boolean requiresLogin) {
        return new FeatureDef(id, route, group, title, shortLabel, description, iconResId,
                aliases, related, kind, requiresLogin, kind == FeatureDef.Kind.ROOT);
    }

    public static List<FeatureDef> all() {
        return FEATURES;
    }

    public static List<Group> groups() {
        return GROUPS;
    }

    @Nullable
    public static FeatureDef get(String featureId) {
        return featureId == null ? null : BY_ID.get(featureId);
    }

    public static boolean contains(String featureId) {
        return BY_ID.containsKey(featureId);
    }

    public static Set<String> routeIds() {
        return ROUTE_IDS;
    }

    /**
     * 「所有功能」面板的默认卡片：只放模块级入口。
     * 子操作（记一笔、分类管理、设置等）不进默认网格，仍可通过搜索与所属模块内入口到达，
     * 避免默认布局被表单动作占满。
     */
    public static List<FeatureDef> panelFeatures() {
        List<FeatureDef> result = new ArrayList<>();
        for (FeatureDef feature : FEATURES) {
            switch (feature.getFeatureId()) {
                case BILLS_HOME:
                case CHAT_HOME:
                case BILLS_PLANS:
                case BILLS_REPORT:
                case BILLS_BUDGET:
                case INVENTORY_HOME:
                case BEADS_HOME:
                case RECIPES_HOME:
                case EATOUT_HOME:
                case CALORIES_HOME:
                case TODOS_HOME:
                case ASSETS_HOME:
                case VAULT_HOME:
                case PERIOD_HOME:
                case DIARY_HOME:
                case DIARY_ALBUM:
                case PROFILE_HOME:
                    result.add(feature);
                    break;
                default:
                    break;
            }
        }
        return Collections.unmodifiableList(result);
    }

    public static List<FeatureDef> pinnableFeatures() {
        List<FeatureDef> result = new ArrayList<>();
        for (FeatureDef feature : FEATURES) {
            if (feature.isPinnable()) result.add(feature);
        }
        return Collections.unmodifiableList(result);
    }

    public static boolean matches(FeatureDef feature, String query) {
        if (query == null || query.trim().isEmpty()) return true;
        String needle = query.trim().toLowerCase(Locale.ROOT);
        return contains(feature.getTitle(), needle) || contains(feature.getShortLabel(), needle)
                || contains(feature.getDescription(), needle) || contains(feature.getFeatureId(), needle)
                || contains(feature.getAliases(), needle);
    }

    private static boolean contains(List<String> values, String needle) {
        for (String value : values) {
            if (contains(value, needle)) return true;
        }
        return false;
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    @Nullable
    public static String featureIdForLegacyNavigation(String legacyValue) {
        if (legacyValue == null) return null;
        switch (legacyValue) {
            case "home":
            case "bills":
            case "bills.home":
                return BILLS_HOME;
            case "inventory":
            case "inventory.home":
                return INVENTORY_HOME;
            case "recipe":
            case "recipes":
            case "recipes.home":
                return RECIPES_HOME;
            case "todo":
            case "todos":
            case "todos.home":
                return TODOS_HOME;
            case "my":
            case "profile":
            case "profile.home":
                return PROFILE_HOME;
            case "eatout":
            case "eatout.home":
                return EATOUT_HOME;
            case "beads":
            case "beads.home":
                return BEADS_HOME;
            case "budget":
            case "bills.budget":
                return BILLS_BUDGET;
            case "categories":
            case "bills.categories":
                return BILLS_CATEGORIES;
            default:
                return contains(legacyValue) ? legacyValue : null;
        }
    }
}
