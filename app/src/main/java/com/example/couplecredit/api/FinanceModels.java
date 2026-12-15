package com.example.couplecredit.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 财务领域模型（分类集合 / 分类 / 预算）。
 *
 * <p>口径固定，不要在 UI 里各自换算：
 * <ul>
 * <li>预算 {@code amount} 服务端出入参为「元」（DECIMAL(10,2)），已用 {@code used} 为整数分；</li>
 * <li>分类身份是 {@code categoryId}（char36），名称只用于展示，不能当键；</li>
 * <li>账单 {@code categoryId} 为空表示历史遗留的字符串分类行，计入总预算但不计入任何分类预算。</li>
 * </ul>
 */
public final class FinanceModels {

    private FinanceModels() {
    }

    /** 集合范围：个人 / 情侣共享 */
    public static final String SCOPE_PERSONAL = "personal";
    public static final String SCOPE_COUPLE = "couple";

    /** 收支方向 */
    public static final String DIRECTION_EXPENSE = "expense";
    public static final String DIRECTION_INCOME = "income";

    /** 分类状态 */
    public static final String STATUS_ACTIVE = "active";
    public static final String STATUS_ARCHIVED = "archived";

    /** 分类图标：{type:'iconKey'|'emoji', value:'...'} */
    public static final class Icon {
        public final String type;
        public final String value;

        public Icon(String type, String value) {
            this.type = type;
            this.value = value;
        }

        /** 可直接绘制的字符（emoji）；iconKey 需要查表，本模块只做 emoji/首字兜底 */
        public String display(String fallback) {
            if (value == null || value.isEmpty()) return fallback;
            if ("emoji".equals(type)) return value;
            return fallback;
        }
    }

    /** 分类集合：一个 (domain, direction, scope) 一条，服务端按用户惰性创建 */
    public static final class CategoryCollection {
        public final String collectionId;
        public final String domain;
        /** 物资集合没有 direction，为 null */
        public final String direction;
        public final String scope;
        public final int version;
        public final String status;
        public final boolean canWrite;

        public CategoryCollection(String collectionId, String domain, String direction, String scope,
                                  int version, String status, boolean canWrite) {
            this.collectionId = collectionId;
            this.domain = domain;
            this.direction = direction;
            this.scope = scope;
            this.version = version;
            this.status = status;
            this.canWrite = canWrite;
        }

        public boolean isCouple() {
            return SCOPE_COUPLE.equals(scope);
        }

        public boolean isExpense() {
            return DIRECTION_EXPENSE.equals(direction);
        }

        /** 是否可写入：集合本身 active 且服务端给出 canWrite */
        public boolean writable() {
            return canWrite && "active".equals(status);
        }
    }

    /** 分类 */
    public static final class Category {
        public final String categoryId;
        public final String collectionId;
        public final String name;
        public final Icon icon;
        public final String color;
        public final int sortOrder;
        public final String status;
        public final int version;

        public Category(String categoryId, String collectionId, String name, Icon icon, String color,
                        int sortOrder, String status, int version) {
            this.categoryId = categoryId;
            this.collectionId = collectionId;
            this.name = name;
            this.icon = icon;
            this.color = color;
            this.sortOrder = sortOrder;
            this.status = status;
            this.version = version;
        }

        public boolean isArchived() {
            return !STATUS_ACTIVE.equals(status);
        }

        /** 列表左侧的字符图标：emoji 优先，其次名称首字 */
        public String glyph() {
            String emoji = icon != null ? icon.display("") : "";
            if (!emoji.isEmpty()) return emoji;
            return name == null || name.isEmpty() ? "🏷" : name.substring(0, 1);
        }
    }

    /** 分类列表分页结果 */
    public static final class CategoryPage {
        public final List<Category> items;
        public final String nextCursor;
        public final int collectionVersion;
        public final boolean canWrite;

        public CategoryPage(List<Category> items, String nextCursor, int collectionVersion, boolean canWrite) {
            this.items = items == null ? Collections.emptyList() : items;
            this.nextCursor = nextCursor;
            this.collectionVersion = collectionVersion;
            this.canWrite = canWrite;
        }
    }

    /** 预算行：amount 元，used 整数分 */
    public static final class BudgetLine {
        public final String categoryId;
        public final String name;
        public final Icon icon;
        public final double amount;
        public final long usedFen;

        public BudgetLine(String categoryId, String name, Icon icon, double amount, long usedFen) {
            this.categoryId = categoryId;
            this.name = name;
            this.icon = icon;
            this.amount = amount;
            this.usedFen = usedFen;
        }

        public long amountFen() {
            return Math.round(amount * 100d);
        }
    }

    /** 某月的预算总览 */
    public static final class BudgetSnapshot {
        public final int year;
        public final int month;
        /** 有效预算所属关系；null 表示当前为私人范围 */
        public final Long relationshipId;
        /** null = 未设总预算 */
        public final BudgetLine total;
        public final List<BudgetLine> categories;

        public BudgetSnapshot(int year, int month, Long relationshipId, BudgetLine total, List<BudgetLine> categories) {
            this.year = year;
            this.month = month;
            this.relationshipId = relationshipId;
            this.total = total;
            this.categories = categories == null ? Collections.emptyList() : categories;
        }

        public boolean isShared() {
            return relationshipId != null;
        }

        /** categoryId → 预算行，便于按分类合并展示 */
        public Map<String, BudgetLine> byCategoryId() {
            Map<String, BudgetLine> map = new LinkedHashMap<>();
            for (BudgetLine line : categories) {
                if (line.categoryId != null) map.put(line.categoryId, line);
            }
            return map;
        }

        public static BudgetSnapshot empty(int year, int month) {
            return new BudgetSnapshot(year, month, null, null, new ArrayList<>());
        }
    }
}
