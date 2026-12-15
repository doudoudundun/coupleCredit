package com.example.couplecredit.featurehub;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

final class FeatureLayoutMigration {
    private FeatureLayoutMigration() {
    }

    static FeatureLayout fromV1(FeatureLayout source) throws LayoutFormatException {
        List<String> oldSlots = source.bottomSlotsInternal();
        if (source.getSchemaVersion() != 1 || oldSlots == null || oldSlots.size() != 5) {
            throw new LayoutFormatException("旧版布局必须包含五个槽位");
        }
        List<String> migratedSlots = new ArrayList<>(Arrays.asList(
                oldSlots.get(0), oldSlots.get(1), oldSlots.get(3), oldSlots.get(4)));
        FeatureLayout migrated = hasV1DefaultContent(source)
                ? FeatureLayout.createDefault() : source.deepCopy();
        migrated.setRevision(source.getRevision());
        migrated.setBottomSlots(migratedSlots);
        migrated.setSchemaVersion(FeatureLayout.CURRENT_SCHEMA_VERSION);
        return migrated;
    }

    private static boolean hasV1DefaultContent(FeatureLayout source) {
        List<FeatureRegistry.Group> groups = FeatureRegistry.groups();
        if (source.getGroups().size() != groups.size()) return false;
        int cardCount = 0;
        for (int i = 0; i < groups.size(); i++) {
            FeatureRegistry.Group expectedGroup = groups.get(i);
            LayoutGroup actualGroup = source.getGroups().get(i);
            if (!expectedGroup.getId().equals(actualGroup.getId())
                    || !expectedGroup.getTitle().equals(actualGroup.getTitle())
                    || actualGroup.getOrder() != i) {
                return false;
            }
            int order = 0;
            for (FeatureDef feature : FeatureRegistry.all()) {
                if (!expectedGroup.getId().equals(feature.getGroup())) continue;
                if (source.getCards().size() <= cardCount) return false;
                LayoutCard actual = source.getCards().get(cardCount++);
                CardSize expectedSize = isV1Primary(feature.getFeatureId()) ? CardSize.M : CardSize.S;
                if (!feature.getFeatureId().equals(actual.getFeatureId())
                        || !Objects.equals(actual.getGroupId(), expectedGroup.getId())
                        || actual.getOrder() != order++ || actual.getSize() != expectedSize
                        || !actual.isVisible()) {
                    return false;
                }
            }
        }
        return cardCount == source.getCards().size();
    }

    private static boolean isV1Primary(String featureId) {
        return FeatureRegistry.BILLS_HOME.equals(featureId)
                || FeatureRegistry.INVENTORY_HOME.equals(featureId)
                || FeatureRegistry.RECIPES_HOME.equals(featureId)
                || FeatureRegistry.TODOS_HOME.equals(featureId)
                || FeatureRegistry.PROFILE_HOME.equals(featureId);
    }
}
