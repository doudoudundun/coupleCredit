package com.example.couplecredit.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class FeatureRegistryTest {
    @Test
    public void registryHasUniqueIdsGroupsAndExplicitRoutes() {
        Set<String> ids = new HashSet<>();
        for (FeatureDef feature : FeatureRegistry.all()) {
            assertTrue(ids.add(feature.getFeatureId()));
            assertEquals(FeatureDef.Availability.READY, feature.getAvailability());
            assertTrue(groupExists(feature.getGroup()));
            assertTrue(FeatureRegistry.routeIds().contains(feature.getRouteId()));
            assertTrue(FeatureRouter.registeredRouteIds().contains(feature.getRouteId()));
            assertFalse(feature.getFeatureId().equals(feature.getRouteId()));
        }
        assertEquals(FeatureRegistry.routeIds(), FeatureRouter.registeredRouteIds());
        assertEquals(ids.size(), FeatureRegistry.all().size());
    }

    @Test
    public void registryContainsOnlyRealRoutableFeatures() {
        assertFalse(FeatureRegistry.contains("goals.home"));
        assertFalse(FeatureRegistry.contains("space.home"));
        // diary 已实现（DiaryHomeActivity / DiaryAlbumActivity 均有路由），不再算「占位未实现」，
        // 与 beads / eatout / vault 一样断言存在；上面两个仍是纯占位 id
        assertTrue(FeatureRegistry.contains(FeatureRegistry.DIARY_HOME));
        assertTrue(FeatureRegistry.contains(FeatureRegistry.DIARY_ALBUM));
        assertTrue(FeatureRegistry.contains(FeatureRegistry.BEADS_HOME));
        assertTrue(FeatureRegistry.contains(FeatureRegistry.EATOUT_HOME));
        assertTrue(FeatureRegistry.contains(FeatureRegistry.VAULT_HOME));
        for (FeatureDef feature : FeatureRegistry.pinnableFeatures()) {
            assertEquals(FeatureDef.Kind.ROOT, feature.getKind());
            assertTrue(feature.isPinnable());
        }
        assertFalse(FeatureRegistry.get(FeatureRegistry.BILLS_CREATE).isPinnable());
    }

    @Test
    public void definitionsAndCollectionsAreImmutable() {
        FeatureDef feature = FeatureRegistry.get(FeatureRegistry.BILLS_HOME);
        try {
            feature.getAliases().add("changed");
            fail("aliases must be immutable");
        } catch (UnsupportedOperationException expected) {
        }
        try {
            feature.getRelatedFeatureIds().clear();
            fail("related features must be immutable");
        } catch (UnsupportedOperationException expected) {
        }
        try {
            FeatureRegistry.all().clear();
            fail("registry must be immutable");
        } catch (UnsupportedOperationException expected) {
        }
        try {
            FeatureRouter.registeredRouteIds().clear();
            fail("route table must be immutable");
        } catch (UnsupportedOperationException expected) {
        }
    }

    @Test
    public void legacyNotificationValuesResolveToStableFeatureIds() {
        assertEquals(FeatureRegistry.TODOS_HOME,
                FeatureRegistry.featureIdForLegacyNavigation("todo"));
        assertEquals(FeatureRegistry.TODOS_HOME,
                FeatureRegistry.featureIdForLegacyNavigation("todos.home"));
        assertEquals(FeatureRegistry.BILLS_HOME,
                FeatureRegistry.featureIdForLegacyNavigation("home"));
        assertEquals(FeatureRegistry.INVENTORY_HOME,
                FeatureRegistry.featureIdForLegacyNavigation("inventory"));
        assertEquals(FeatureRegistry.BEADS_HOME,
                FeatureRegistry.featureIdForLegacyNavigation("beads"));
        assertEquals(null, FeatureRegistry.featureIdForLegacyNavigation("unknown.page"));
    }

    @Test
    public void searchUsesTitlesAliasesAndSubOperations() {
        assertTrue(FeatureRegistry.matches(FeatureRegistry.get(FeatureRegistry.BILLS_PLANS), "小钱包"));
        assertTrue(FeatureRegistry.matches(FeatureRegistry.get(FeatureRegistry.RECIPES_HOME), "今天吃什么"));
        assertTrue(FeatureRegistry.matches(FeatureRegistry.get(FeatureRegistry.TODOS_HOME), "todo"));
        assertFalse(FeatureRegistry.matches(FeatureRegistry.get(FeatureRegistry.TODOS_HOME), "保险箱"));
    }

    @Test
    public void legacyLoginGatesArePreserved() {
        assertTrue(FeatureRegistry.get(FeatureRegistry.BEADS_HOME).requiresLogin());
        assertTrue(FeatureRegistry.get(FeatureRegistry.CALORIES_HOME).requiresLogin());
        assertTrue(FeatureRegistry.get(FeatureRegistry.ASSETS_HOME).requiresLogin());
        assertTrue(FeatureRegistry.get(FeatureRegistry.VAULT_HOME).requiresLogin());
        assertTrue(FeatureRegistry.get(FeatureRegistry.PERIOD_HOME).requiresLogin());
        assertTrue(FeatureRegistry.get(FeatureRegistry.SETTINGS_HOME).requiresLogin());
        assertTrue(FeatureRegistry.get(FeatureRegistry.COUPLE_MANAGE).requiresLogin());
        assertFalse(FeatureRegistry.get(FeatureRegistry.RECIPES_CART).requiresLogin());
        assertFalse(FeatureRegistry.get(FeatureRegistry.EATOUT_HOME).requiresLogin());
    }

    private static boolean groupExists(String groupId) {
        for (FeatureRegistry.Group group : FeatureRegistry.groups()) {
            if (group.getId().equals(groupId)) return true;
        }
        return false;
    }
}
