package com.example.couplecredit.api;

import com.example.couplecredit.model.BillBean;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Builds the explicit category choices shown when editing one existing bill. */
public final class BillCategoryAssignments {
    private BillCategoryAssignments() { }

    public static final class Option {
        public final String categoryId;
        public final boolean keepCurrent;
        public final String label;

        private Option(String categoryId, boolean keepCurrent, String label) {
            this.categoryId = categoryId;
            this.keepCurrent = keepCurrent;
            this.label = label;
        }

        @Override public String toString() { return label; }
    }

    /**
     * Keeps the original row as the default. A legacy string row is only associated with a stable
     * ID after an explicit user selection; duplicate names remain distinct choices by ID.
     */
    public static List<Option> optionsFor(BillBean bill, FinanceModels.CategoryPage page) {
        List<Option> options = new ArrayList<>();
        String name = bill == null ? null : bill.getCategoryName();
        boolean alreadyAssigned = bill != null && bill.getCategoryId() != null;
        String keepLabel = alreadyAssigned
                ? "保持当前分类：" + safeName(name)
                : "保持历史分类：" + safeName(name) + "（不计入分类预算）";
        options.add(new Option(null, true, keepLabel));
        if (page == null || !page.canWrite) return options;

        Set<String> seenIds = new HashSet<>();
        for (FinanceModels.Category category : page.items) {
            if (category == null || category.categoryId == null || category.name == null
                    || category.isArchived() || !seenIds.add(category.categoryId)) continue;
            options.add(new Option(category.categoryId, false, category.name));
        }
        return options;
    }

    private static String safeName(String name) {
        return name == null || name.trim().isEmpty() ? "未分类" : name.trim();
    }
}
