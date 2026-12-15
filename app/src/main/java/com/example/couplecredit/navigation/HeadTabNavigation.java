package com.example.couplecredit.navigation;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class HeadTabNavigation {
    public static final int TAB_HOME = 0;
    public static final int TAB_ADD_BILL = 1;
    public static final int TAB_CHAT = 2;
    public static final int TAB_SHARED_PLANS = 3;
    public static final int TAB_REPORT = 4;

    private static final List<String> TITLES = Collections.unmodifiableList(Arrays.asList(
            "首页", "记账", "聊天", "计划", "报表"));
    private static final List<String> FEATURE_IDS = Collections.unmodifiableList(Arrays.asList(
            FeatureRegistry.BILLS_HOME,
            FeatureRegistry.BILLS_CREATE,
            FeatureRegistry.CHAT_HOME,
            FeatureRegistry.BILLS_PLANS,
            FeatureRegistry.BILLS_REPORT));
    private static final List<String> CHILD_TAGS = Collections.unmodifiableList(Arrays.asList(
            "classic", "addBill", "chat", "sharedPlans", "report"));

    private HeadTabNavigation() {
    }

    public static List<String> titles() {
        return TITLES;
    }

    public static int positionForFeature(String featureId) {
        int position = FEATURE_IDS.indexOf(featureId);
        return position >= 0 ? position : TAB_HOME;
    }

    public static String featureIdForPosition(int position) {
        return isValidPosition(position) ? FEATURE_IDS.get(position) : FEATURE_IDS.get(TAB_HOME);
    }

    public static String childTagForPosition(int position) {
        return isValidPosition(position) ? CHILD_TAGS.get(position) : CHILD_TAGS.get(TAB_HOME);
    }

    public static int positionForChildTag(String tag) {
        int position = CHILD_TAGS.indexOf(tag);
        return position >= 0 ? position : TAB_HOME;
    }

    private static boolean isValidPosition(int position) {
        return position >= 0 && position < FEATURE_IDS.size();
    }
}
