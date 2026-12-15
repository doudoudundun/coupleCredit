package com.example.couplecredit.featurehub;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class FeatureLayout {
    public static final int CURRENT_SCHEMA_VERSION = 2;
    public static final int BOTTOM_SLOT_COUNT = 4;

    private int schemaVersion;
    private int revision;
    private List<LayoutGroup> groups;
    private List<LayoutCard> cards;
    private List<String> bottomSlots;

    private FeatureLayout() {
    }

    public FeatureLayout(int revision, List<LayoutGroup> groups, List<LayoutCard> cards,
                         List<String> bottomSlots) {
        this.schemaVersion = CURRENT_SCHEMA_VERSION;
        this.revision = revision;
        this.groups = copyGroups(groups);
        this.cards = copyCards(cards);
        this.bottomSlots = bottomSlots == null ? null : new ArrayList<>(bottomSlots);
    }

    public static FeatureLayout createDefault() {
        List<LayoutGroup> groups = new ArrayList<>();
        List<LayoutCard> cards = new ArrayList<>();
        int groupOrder = 0;
        for (FeatureRegistry.Group group : FeatureRegistry.groups()) {
            groups.add(new LayoutGroup(group.getId(), group.getTitle(), groupOrder++));
            int cardOrder = 0;
            for (FeatureDef feature : FeatureRegistry.panelFeatures()) {
                if (!group.getId().equals(feature.getGroup())) continue;
                cards.add(new LayoutCard(feature.getFeatureId(), group.getId(),
                        cardOrder++, CardSize.S, true));
            }
        }
        return new FeatureLayout(1, groups, cards, defaultBottomSlots());
    }

    public static List<String> defaultBottomSlots() {
        return Collections.unmodifiableList(Arrays.asList(
                FeatureRegistry.BILLS_HOME,
                FeatureRegistry.INVENTORY_HOME,
                FeatureRegistry.TODOS_HOME,
                FeatureRegistry.PROFILE_HOME));
    }

    public int getSchemaVersion() { return schemaVersion; }
    public int getRevision() { return revision; }

    public List<LayoutGroup> getGroups() {
        return groups == null ? Collections.emptyList() : Collections.unmodifiableList(groups);
    }

    public List<LayoutCard> getCards() {
        return cards == null ? Collections.emptyList() : Collections.unmodifiableList(cards);
    }

    public List<String> getBottomSlots() {
        return bottomSlots == null ? Collections.emptyList() : Collections.unmodifiableList(bottomSlots);
    }

    public FeatureLayout deepCopy() {
        FeatureLayout copy = new FeatureLayout(revision, groups, cards,
                bottomSlots == null ? null : new ArrayList<>(bottomSlots));
        copy.schemaVersion = schemaVersion;
        return copy;
    }

    void setSchemaVersion(int schemaVersion) { this.schemaVersion = schemaVersion; }
    void setRevision(int revision) { this.revision = revision; }
    void setBottomSlots(List<String> slots) { this.bottomSlots = new ArrayList<>(slots); }
    List<LayoutGroup> groupsInternal() { return groups; }
    List<LayoutCard> cardsInternal() { return cards; }
    List<String> bottomSlotsInternal() { return bottomSlots; }

    private static List<LayoutGroup> copyGroups(List<LayoutGroup> source) {
        if (source == null) return null;
        List<LayoutGroup> result = new ArrayList<>();
        for (LayoutGroup group : source) result.add(group == null ? null : group.copy());
        return result;
    }

    private static List<LayoutCard> copyCards(List<LayoutCard> source) {
        if (source == null) return null;
        List<LayoutCard> result = new ArrayList<>();
        for (LayoutCard card : source) result.add(card == null ? null : card.copy());
        return result;
    }
}
