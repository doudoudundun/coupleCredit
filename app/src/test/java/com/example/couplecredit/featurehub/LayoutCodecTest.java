package com.example.couplecredit.featurehub;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class LayoutCodecTest {
    @Test
    public void gsonRoundTripPreservesSchemaGroupsCardsAndSlots() throws Exception {
        FeatureLayout original = FeatureLayout.createDefault();
        String json = LayoutCodec.encode(original);
        FeatureLayout decoded = LayoutCodec.decode(json);
        assertEquals(json, LayoutCodec.encode(decoded));
        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION, decoded.getSchemaVersion());
        assertEquals(original.getGroups().size(), decoded.getGroups().size());
        assertEquals(original.getCards().size(), decoded.getCards().size());
        assertEquals(original.getBottomSlots(), decoded.getBottomSlots());
    }

    @Test
    public void malformedUnknownDuplicateAndDanglingConfigurationsAreRejected() throws Exception {
        expectInvalid("{not-json");
        JsonObject unknownVersion = defaultObject();
        unknownVersion.addProperty("schemaVersion", 99);
        expectInvalid(unknownVersion.toString());

        JsonObject duplicate = defaultObject();
        JsonArray cards = duplicate.getAsJsonArray("cards");
        cards.add(cards.get(0).deepCopy());
        expectInvalid(duplicate.toString());

        JsonObject unknownFeature = defaultObject();
        unknownFeature.getAsJsonArray("cards").get(0).getAsJsonObject()
                .addProperty("featureId", "future.home");
        expectInvalid(unknownFeature.toString());

        JsonObject dangling = defaultObject();
        dangling.getAsJsonArray("cards").get(0).getAsJsonObject()
                .addProperty("groupId", "missing-group");
        expectInvalid(dangling.toString());

        JsonObject duplicateGroup = defaultObject();
        JsonArray groups = duplicateGroup.getAsJsonArray("groups");
        groups.add(groups.get(0).deepCopy());
        expectInvalid(duplicateGroup.toString());
    }

    @Test
    public void legacyMigrationIsIdempotentAndKeepsDefaultSlots() throws Exception {
        JsonObject legacy = defaultObject();
        legacy.remove("schemaVersion");
        legacy.remove("bottomSlots");
        FeatureLayout migrated = LayoutCodec.decode(legacy.toString());
        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION, migrated.getSchemaVersion());
        assertEquals(FeatureLayout.defaultBottomSlots(), migrated.getBottomSlots());
        String once = LayoutCodec.encode(migrated);
        String twice = LayoutCodec.encode(LayoutCodec.decode(once));
        assertEquals(once, twice);
    }

    @Test
    public void schema1DefaultContentBecomesCompactDefaultWithFourSlots() throws Exception {
        FeatureLayout migrated = LayoutCodec.decode(v1Json(v1Layout(v1DefaultSlots())));
        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION, migrated.getSchemaVersion());
        assertEquals(FeatureLayout.defaultBottomSlots(), migrated.getBottomSlots());
        assertEquals(LayoutCodec.encode(FeatureLayout.createDefault()), LayoutCodec.encode(migrated));
    }

    @Test
    public void schema1CustomContentKeepsGroupsOrderSizesHiddenAndSlotMapping() throws Exception {
        List<String> slots = Arrays.asList(FeatureRegistry.TODOS_HOME, FeatureRegistry.BILLS_HOME,
                FeatureRegistry.RECIPES_HOME, FeatureRegistry.EATOUT_HOME, FeatureRegistry.INVENTORY_HOME);
        FeatureLayout v1 = v1Layout(slots);
        card(v1, FeatureRegistry.BILLS_REPORT).setSize(CardSize.L);
        card(v1, FeatureRegistry.VAULT_HOME).setVisible(false);
        card(v1, FeatureRegistry.TODOS_HOME).setGroupId("custom-1");
        v1.groupsInternal().add(new LayoutGroup("custom-1", "我的常用", v1.getGroups().size()));

        FeatureLayout migrated = LayoutCodec.decode(v1Json(v1));

        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION, migrated.getSchemaVersion());
        assertEquals(Arrays.asList(FeatureRegistry.TODOS_HOME, FeatureRegistry.BILLS_HOME,
                FeatureRegistry.EATOUT_HOME, FeatureRegistry.INVENTORY_HOME),
                migrated.getBottomSlots());
        assertEquals(FeatureRegistry.all().size(), migrated.getCards().size());
        assertEquals(featureIdsInGroup(v1, "money"), featureIdsInGroup(migrated, "money"));
        assertEquals(CardSize.L, card(migrated, FeatureRegistry.BILLS_REPORT).getSize());
        assertFalse(card(migrated, FeatureRegistry.VAULT_HOME).isVisible());
        assertEquals("custom-1", card(migrated, FeatureRegistry.TODOS_HOME).getGroupId());
        assertTrue(hasGroup(migrated, "custom-1"));
        assertEquals(v1.getRevision(), migrated.getRevision());
    }

    @Test
    public void schema1MigrationIsIdempotentAndNotRequiredAfterwards() throws Exception {
        String v1 = v1Json(v1Layout(v1DefaultSlots()));
        assertTrue(LayoutCodec.requiresV1Migration(v1));
        String once = LayoutCodec.encode(LayoutCodec.decode(v1));
        assertFalse(LayoutCodec.requiresV1Migration(once));
        assertEquals(once, LayoutCodec.encode(LayoutCodec.decode(once)));
    }

    @Test
    public void schema1WithWrongSlotCountOrFutureVersionIsRejected() throws Exception {
        List<String> fourSlots = new ArrayList<>(v1DefaultSlots());
        fourSlots.remove(2);
        expectInvalid(v1Json(v1Layout(fourSlots)));

        JsonObject future = defaultObject();
        future.addProperty("schemaVersion", FeatureLayout.CURRENT_SCHEMA_VERSION + 1);
        expectInvalid(future.toString());
    }

    private static JsonObject defaultObject() throws Exception {
        return JsonParser.parseString(LayoutCodec.encode(FeatureLayout.createDefault())).getAsJsonObject();
    }

    private static void expectInvalid(String json) throws Exception {
        try {
            LayoutCodec.decode(json);
            fail("invalid layout must be rejected: " + json);
        } catch (LayoutFormatException expected) {
        }
    }

    private static List<String> v1DefaultSlots() {
        return Arrays.asList(FeatureRegistry.BILLS_HOME, FeatureRegistry.INVENTORY_HOME,
                FeatureRegistry.RECIPES_HOME, FeatureRegistry.TODOS_HOME, FeatureRegistry.PROFILE_HOME);
    }

    private static FeatureLayout v1Layout(List<String> slots) {
        List<LayoutGroup> groups = new ArrayList<>();
        List<LayoutCard> cards = new ArrayList<>();
        int groupOrder = 0;
        for (FeatureRegistry.Group group : FeatureRegistry.groups()) {
            groups.add(new LayoutGroup(group.getId(), group.getTitle(), groupOrder++));
            int cardOrder = 0;
            for (FeatureDef feature : FeatureRegistry.all()) {
                if (!group.getId().equals(feature.getGroup())) continue;
                cards.add(new LayoutCard(feature.getFeatureId(), group.getId(), cardOrder++,
                        isV1Primary(feature.getFeatureId()) ? CardSize.M : CardSize.S, true));
            }
        }
        FeatureLayout layout = new FeatureLayout(1, groups, cards, slots);
        layout.setSchemaVersion(1);
        return layout;
    }

    private static boolean isV1Primary(String featureId) {
        return FeatureRegistry.BILLS_HOME.equals(featureId)
                || FeatureRegistry.INVENTORY_HOME.equals(featureId)
                || FeatureRegistry.RECIPES_HOME.equals(featureId)
                || FeatureRegistry.TODOS_HOME.equals(featureId)
                || FeatureRegistry.PROFILE_HOME.equals(featureId);
    }

    private static String v1Json(FeatureLayout layout) {
        return new Gson().toJson(layout);
    }

    private static LayoutCard card(FeatureLayout layout, String featureId) {
        for (LayoutCard card : layout.cardsInternal()) {
            if (featureId.equals(card.getFeatureId())) return card;
        }
        throw new IllegalArgumentException("card not found: " + featureId);
    }

    private static List<String> featureIdsInGroup(FeatureLayout layout, String groupId) {
        List<String> ids = new ArrayList<>();
        for (LayoutCard card : layout.cardsInternal()) {
            if (groupId.equals(card.getGroupId())) ids.add(card.getFeatureId());
        }
        return ids;
    }

    private static boolean hasGroup(FeatureLayout layout, String groupId) {
        for (LayoutGroup group : layout.groupsInternal()) {
            if (groupId.equals(group.getId())) return true;
        }
        return false;
    }
}
