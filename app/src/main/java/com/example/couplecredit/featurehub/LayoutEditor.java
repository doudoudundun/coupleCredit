package com.example.couplecredit.featurehub;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public final class LayoutEditor {
    private static final int MAX_UNDO_STEPS = 50;

    private FeatureLayout saved;
    private FeatureLayout draft;
    private FeatureLayout cardDragStart;
    private final Deque<FeatureLayout> undoStack = new ArrayDeque<>();

    public LayoutEditor(FeatureLayout savedLayout) {
        saved = normalize(savedLayout);
        draft = saved.deepCopy();
    }

    public FeatureLayout getDraft() {
        return draft.deepCopy();
    }

    public FeatureLayout getSavedLayout() {
        return saved.deepCopy();
    }

    public LayoutCard getCard(String featureId) {
        LayoutCard card = findCard(featureId);
        return card == null ? null : card.copy();
    }

    public boolean isDirty() {
        try {
            return !LayoutCodec.encode(saved).equals(LayoutCodec.encode(draft));
        } catch (LayoutFormatException error) {
            throw new IllegalStateException(error);
        }
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canDrag(String searchQuery) {
        return searchQuery == null || searchQuery.trim().isEmpty();
    }

    public boolean moveCard(String featureId, String targetGroupId, int targetIndex) {
        LayoutCard card = findCard(featureId);
        LayoutGroup targetGroup = findGroup(targetGroupId);
        if (card == null || targetGroup == null) return false;
        String beforeGroup = card.getGroupId();
        int beforeOrder = card.getOrder();
        FeatureLayout candidate = draft.deepCopy();
        if (!moveCardInternal(candidate, featureId, targetGroupId, targetIndex)) return false;
        LayoutCard moved = findCard(candidate, featureId);
        if (beforeGroup.equals(moved.getGroupId()) && beforeOrder == moved.getOrder()) return false;
        if (cardDragStart == null) pushUndo();
        draft = candidate;
        return true;
    }

    /** Groups the live reorder previews from one gesture into a single undo step. */
    public boolean beginCardDrag() {
        if (cardDragStart != null) return false;
        cardDragStart = draft.deepCopy();
        return true;
    }

    /** Commits the reorder, or restores its complete pre-gesture draft on cancellation. */
    public boolean finishCardDrag(boolean keep) {
        if (cardDragStart == null) return false;
        FeatureLayout before = cardDragStart;
        cardDragStart = null;
        boolean changed = !layoutsEqual(before, draft);
        if (!keep) {
            draft = before;
        } else if (changed) {
            pushUndoSnapshot(before);
        }
        return changed;
    }

    public boolean moveCardBefore(String featureId, String targetFeatureId) {
        if (featureId == null || featureId.equals(targetFeatureId)) return false;
        LayoutCard target = findCard(targetFeatureId);
        if (target == null) return false;
        int targetIndex = target.getOrder();
        LayoutCard source = findCard(featureId);
        if (source != null && source.getGroupId().equals(target.getGroupId())
                && source.getOrder() < target.getOrder()) {
            targetIndex--;
        }
        return moveCard(featureId, target.getGroupId(), Math.max(0, targetIndex));
    }

    public boolean moveCardToEnd(String featureId, String targetGroupId) {
        LayoutGroup group = findGroup(targetGroupId);
        if (group == null) return false;
        return moveCard(featureId, targetGroupId, cardsInGroup(draft, targetGroupId).size());
    }

    public boolean moveEarlier(String featureId) {
        LayoutCard card = findCard(featureId);
        if (card == null || card.getOrder() <= 0) return false;
        return moveCard(featureId, card.getGroupId(), card.getOrder() - 1);
    }

    public boolean moveLater(String featureId) {
        LayoutCard card = findCard(featureId);
        if (card == null) return false;
        int lastIndex = cardsInGroup(draft, card.getGroupId()).size() - 1;
        if (card.getOrder() >= lastIndex) return false;
        return moveCard(featureId, card.getGroupId(), card.getOrder() + 1);
    }

    public boolean setSize(String featureId, CardSize size) {
        LayoutCard card = findCard(featureId);
        if (card == null || size == null || card.getSize() == size) return false;
        pushUndo();
        card.setSize(size);
        return true;
    }

    public boolean cycleSize(String featureId) {
        LayoutCard card = findCard(featureId);
        return card != null && setSize(featureId, card.getSize().next());
    }

    public boolean setVisible(String featureId, boolean visible) {
        LayoutCard card = findCard(featureId);
        if (card == null || card.isVisible() == visible) return false;
        pushUndo();
        card.setVisible(visible);
        return true;
    }

    public boolean addFeature(String featureId) {
        FeatureDef feature = FeatureRegistry.get(featureId);
        if (feature == null || feature.getAvailability() != FeatureDef.Availability.READY) return false;
        LayoutCard existing = findCard(featureId);
        if (existing != null) return setVisible(featureId, true);
        String groupId = findGroup(feature.getGroup()) != null
                ? feature.getGroup() : draft.getGroups().get(0).getId();
        pushUndo();
        draft.cardsInternal().add(new LayoutCard(featureId, groupId,
                cardsInGroup(draft, groupId).size(), CardSize.S, true));
        normalizeCardOrder(draft);
        return true;
    }

    public String createGroup(String title) {
        if (isBlank(title)) return null;
        String trimmed = title.trim();
        int suffix = 1;
        for (LayoutGroup group : draft.getGroups()) {
            if (group.getId().startsWith("custom-")) {
                try {
                    suffix = Math.max(suffix, Integer.parseInt(group.getId().substring(7)) + 1);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String id = "custom-" + suffix;
        pushUndo();
        draft.groupsInternal().add(new LayoutGroup(id, trimmed, draft.getGroups().size()));
        return id;
    }

    public boolean renameGroup(String groupId, String title) {
        LayoutGroup group = findGroup(groupId);
        if (group == null || isBlank(title) || group.getTitle().equals(title.trim())) return false;
        pushUndo();
        group.setTitle(title.trim());
        return true;
    }

    public boolean moveGroup(String groupId, int targetIndex) {
        LayoutGroup group = findGroup(groupId);
        if (group == null || targetIndex < 0 || targetIndex >= draft.getGroups().size()) return false;
        int oldIndex = group.getOrder();
        if (oldIndex == targetIndex) return false;
        pushUndo();
        draft.groupsInternal().remove(group);
        draft.groupsInternal().add(targetIndex, group);
        normalizeGroupOrder(draft);
        normalizeCardOrder(draft);
        return true;
    }

    public boolean moveGroupEarlier(String groupId) {
        LayoutGroup group = findGroup(groupId);
        return group != null && group.getOrder() > 0 && moveGroup(groupId, group.getOrder() - 1);
    }

    public boolean moveGroupLater(String groupId) {
        LayoutGroup group = findGroup(groupId);
        return group != null && group.getOrder() + 1 < draft.getGroups().size()
                && moveGroup(groupId, group.getOrder() + 1);
    }

    public boolean setBottomSlot(int index, String featureId) {
        if (index < 0 || index >= FeatureLayout.BOTTOM_SLOT_COUNT) return false;
        int existingIndex = -1;
        if (featureId != null) {
            FeatureDef feature = FeatureRegistry.get(featureId);
            if (feature == null || !feature.isPinnable()) return false;
            for (int i = 0; i < draft.bottomSlotsInternal().size(); i++) {
                if (i != index && featureId.equals(draft.bottomSlotsInternal().get(i))) {
                    existingIndex = i;
                    break;
                }
            }
        }
        String current = draft.bottomSlotsInternal().get(index);
        if (current == null ? featureId == null : current.equals(featureId)) return false;
        pushUndo();
        if (existingIndex >= 0) {
            draft.bottomSlotsInternal().set(existingIndex, current);
        } else if (current != null) {
            // A replaced or cleared shortcut must remain reachable in the panel.
            ensureCardVisible(current);
        }
        draft.bottomSlotsInternal().set(index, featureId);
        return true;
    }

    /** Swaps two slots, including empty ones, as a single draft edit. */
    public boolean swapBottomSlots(int fromIndex, int toIndex) {
        if (fromIndex < 0 || fromIndex >= FeatureLayout.BOTTOM_SLOT_COUNT
                || toIndex < 0 || toIndex >= FeatureLayout.BOTTOM_SLOT_COUNT
                || fromIndex == toIndex) return false;
        String from = draft.bottomSlotsInternal().get(fromIndex);
        String to = draft.bottomSlotsInternal().get(toIndex);
        if (from == null ? to == null : from.equals(to)) return false;
        pushUndo();
        draft.bottomSlotsInternal().set(fromIndex, to);
        draft.bottomSlotsInternal().set(toIndex, from);
        return true;
    }

    public boolean restoreDefaultPreview() {
        pushUndo();
        int revision = draft.getRevision();
        draft = FeatureLayout.createDefault();
        draft.setRevision(revision);
        return true;
    }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        draft = undoStack.pop();
        return true;
    }

    public FeatureLayout cancel() {
        cardDragStart = null;
        draft = saved.deepCopy();
        undoStack.clear();
        return getDraft();
    }

    public FeatureLayout createSave() {
        FeatureLayout candidate = draft.deepCopy();
        candidate.setRevision(saved.getRevision() + 1);
        return normalize(candidate);
    }

    public FeatureLayout save() {
        FeatureLayout result = createSave();
        markSaved(result);
        return result;
    }

    public void markSaved(FeatureLayout savedLayout) {
        cardDragStart = null;
        saved = normalize(savedLayout);
        draft = saved.deepCopy();
        undoStack.clear();
    }

    public void restoreDraft(FeatureLayout restoredDraft) {
        FeatureLayout normalized = normalize(restoredDraft);
        if (normalized.getRevision() != saved.getRevision()) {
            throw new IllegalArgumentException("Draft revision does not match saved layout");
        }
        cardDragStart = null;
        draft = normalized;
        undoStack.clear();
    }

    private void pushUndo() {
        pushUndoSnapshot(draft.deepCopy());
    }

    private void pushUndoSnapshot(FeatureLayout snapshot) {
        undoStack.push(snapshot);
        while (undoStack.size() > MAX_UNDO_STEPS) undoStack.removeLast();
    }

    private void ensureCardVisible(String featureId) {
        LayoutCard card = findCard(featureId);
        if (card != null) {
            card.setVisible(true);
            return;
        }
        FeatureDef feature = FeatureRegistry.get(featureId);
        if (feature == null) return;
        String groupId = findGroup(feature.getGroup()) != null
                ? feature.getGroup() : draft.getGroups().get(0).getId();
        draft.cardsInternal().add(new LayoutCard(featureId, groupId,
                cardsInGroup(draft, groupId).size(), CardSize.S, true));
        normalizeCardOrder(draft);
    }

    private static boolean layoutsEqual(FeatureLayout first, FeatureLayout second) {
        try {
            return LayoutCodec.encode(first).equals(LayoutCodec.encode(second));
        } catch (LayoutFormatException error) {
            throw new IllegalStateException(error);
        }
    }

    private static FeatureLayout normalize(FeatureLayout layout) {
        try {
            return LayoutCodec.validateAndNormalize(layout);
        } catch (LayoutFormatException error) {
            throw new IllegalArgumentException("Invalid feature layout", error);
        }
    }

    private LayoutCard findCard(String featureId) {
        return findCard(draft, featureId);
    }

    private static LayoutCard findCard(FeatureLayout layout, String featureId) {
        if (featureId == null) return null;
        for (LayoutCard card : layout.cardsInternal()) {
            if (featureId.equals(card.getFeatureId())) return card;
        }
        return null;
    }

    private LayoutGroup findGroup(String groupId) {
        if (groupId == null) return null;
        for (LayoutGroup group : draft.getGroups()) {
            if (groupId.equals(group.getId())) return group;
        }
        return null;
    }

    private static boolean moveCardInternal(FeatureLayout layout, String featureId,
                                            String targetGroupId, int targetIndex) {
        LayoutCard card = findCard(layout, featureId);
        if (card == null || targetIndex < 0) return false;
        layout.cardsInternal().remove(card);
        card.setGroupId(targetGroupId);
        List<LayoutCard> targetCards = cardsInGroup(layout, targetGroupId);
        int insertion = Math.min(targetIndex, targetCards.size());
        int globalIndex;
        if (insertion < targetCards.size()) {
            globalIndex = layout.cardsInternal().indexOf(targetCards.get(insertion));
        } else if (!targetCards.isEmpty()) {
            globalIndex = layout.cardsInternal().indexOf(targetCards.get(targetCards.size() - 1)) + 1;
        } else {
            globalIndex = layout.cardsInternal().size();
            for (int i = 0; i < layout.cardsInternal().size(); i++) {
                LayoutCard other = layout.cardsInternal().get(i);
                LayoutGroup otherGroup = findGroup(layout, other.getGroupId());
                LayoutGroup targetGroup = findGroup(layout, targetGroupId);
                if (otherGroup != null && targetGroup != null
                        && otherGroup.getOrder() > targetGroup.getOrder()) {
                    globalIndex = i;
                    break;
                }
            }
        }
        layout.cardsInternal().add(globalIndex, card);
        normalizeCardOrder(layout);
        return true;
    }

    private static List<LayoutCard> cardsInGroup(FeatureLayout layout, String groupId) {
        List<LayoutCard> result = new ArrayList<>();
        for (LayoutCard card : layout.cardsInternal()) {
            if (groupId.equals(card.getGroupId())) result.add(card);
        }
        return result;
    }

    private static LayoutGroup findGroup(FeatureLayout layout, String groupId) {
        for (LayoutGroup group : layout.groupsInternal()) {
            if (group.getId().equals(groupId)) return group;
        }
        return null;
    }

    private static void normalizeGroupOrder(FeatureLayout layout) {
        for (int i = 0; i < layout.groupsInternal().size(); i++) {
            layout.groupsInternal().get(i).setOrder(i);
        }
    }

    private static void normalizeCardOrder(FeatureLayout layout) {
        List<LayoutCard> normalized = new ArrayList<>();
        for (LayoutGroup group : layout.groupsInternal()) {
            List<LayoutCard> cards = cardsInGroup(layout, group.getId());
            for (int i = 0; i < cards.size(); i++) {
                cards.get(i).setOrder(i);
                normalized.add(cards.get(i));
            }
        }
        layout.cardsInternal().clear();
        layout.cardsInternal().addAll(normalized);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
