package com.example.couplecredit.fragment;

import static org.junit.Assert.assertEquals;

import com.example.couplecredit.navigation.FeatureRegistry;
import com.example.couplecredit.navigation.HeadTabNavigation;

import org.junit.Test;

import java.util.Arrays;

public class HeadFragmentNavigationTest {
    @Test
    public void fiveChildTabsKeepTitlesFeaturesAndTagsAligned() {
        assertEquals(Arrays.asList("首页", "记账", "聊天", "计划", "报表"),
                HeadTabNavigation.titles());
        String[] features = {
                FeatureRegistry.BILLS_HOME,
                FeatureRegistry.BILLS_CREATE,
                FeatureRegistry.CHAT_HOME,
                FeatureRegistry.BILLS_PLANS,
                FeatureRegistry.BILLS_REPORT
        };
        String[] tags = {"classic", "addBill", "chat", "sharedPlans", "report"};
        for (int i = 0; i < features.length; i++) {
            assertEquals(i, HeadTabNavigation.positionForFeature(features[i]));
            assertEquals(features[i], HeadTabNavigation.featureIdForPosition(i));
            assertEquals(tags[i], HeadTabNavigation.childTagForPosition(i));
            assertEquals(i, HeadTabNavigation.positionForChildTag(tags[i]));
        }
    }

    @Test
    public void invalidRouteFallsBackToClassicHomeWithoutChangingOtherMappings() {
        assertEquals(HeadTabNavigation.TAB_HOME,
                HeadTabNavigation.positionForFeature("unknown.feature"));
        assertEquals(HeadTabNavigation.TAB_HOME,
                HeadTabNavigation.positionForFeature(null));
        assertEquals(FeatureRegistry.BILLS_HOME,
                HeadTabNavigation.featureIdForPosition(99));
        assertEquals("classic", HeadTabNavigation.childTagForPosition(-1));
        assertEquals(HeadTabNavigation.TAB_ADD_BILL,
                HeadTabNavigation.positionForFeature(FeatureRegistry.BILLS_CREATE));
        assertEquals(HeadTabNavigation.TAB_REPORT,
                HeadTabNavigation.positionForFeature(FeatureRegistry.BILLS_REPORT));
    }
}
