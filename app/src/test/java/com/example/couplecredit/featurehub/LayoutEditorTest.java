package com.example.couplecredit.featurehub;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;

import org.junit.Before;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class LayoutEditorTest {
    private LayoutEditor editor;

    @Before
    public void setUp() {
        editor = new LayoutEditor(FeatureLayout.createDefault());
    }

    @Test
    public void crossGroupMoveKeepsEveryCardExactlyOnceAndUndoRestores() throws Exception {
        String before = LayoutCodec.encode(editor.getDraft());
        int originalCount = editor.getDraft().getCards().size();
        assertTrue(editor.moveCard(FeatureRegistry.BILLS_HOME, "life", 1));
        LayoutCard moved = editor.getCard(FeatureRegistry.BILLS_HOME);
        assertEquals("life", moved.getGroupId());
        assertEquals(1, moved.getOrder());
        assertEquals(originalCount, editor.getDraft().getCards().size());
        Set<String> ids = new HashSet<>();
        for (LayoutCard card : editor.getDraft().getCards()) {
            assertTrue(ids.add(card.getFeatureId()));
        }
        assertTrue(editor.undo());
        assertEquals(before, LayoutCodec.encode(editor.getDraft()));
    }

    @Test
    public void moveBeforeAndMoveLaterUseFullGroupOrder() {
        assertTrue(editor.moveLater(FeatureRegistry.BILLS_HOME));
        assertEquals(1, editor.getCard(FeatureRegistry.BILLS_HOME).getOrder());
        assertTrue(editor.moveCardBefore(FeatureRegistry.BILLS_HOME, FeatureRegistry.CHAT_HOME));
        assertEquals(0, editor.getCard(FeatureRegistry.BILLS_HOME).getOrder());
        assertTrue(editor.moveCardToEnd(FeatureRegistry.BILLS_HOME, "food"));
        assertEquals("food", editor.getCard(FeatureRegistry.BILLS_HOME).getGroupId());
    }

    @Test
    public void defaultDraftContainsOnlyPanelFeaturesAllAtSizeS() {
        FeatureLayout layout = editor.getDraft();
        // 数量是故意硬编码的守卫：新增/删除功能必须显式改这里，避免默认布局悄悄多卡或少卡。
        // 当前 23 = 17 个模块级入口 + 6 个子操作；diary 于 2026-10-28 接入（home + album 两个入口）
        assertEquals(23, FeatureRegistry.all().size());
        assertEquals(17, FeatureRegistry.panelFeatures().size());
        assertEquals(FeatureRegistry.panelFeatures().size(), layout.getCards().size());
        assertEquals(FeatureLayout.defaultBottomSlots(), layout.getBottomSlots());
        Set<String> panelIds = new HashSet<>();
        for (FeatureDef feature : FeatureRegistry.panelFeatures()) {
            panelIds.add(feature.getFeatureId());
        }
        for (LayoutCard card : layout.getCards()) {
            assertTrue(panelIds.remove(card.getFeatureId()));
            assertEquals(CardSize.S, card.getSize());
            assertTrue(card.isVisible());
        }
        assertTrue(panelIds.isEmpty());
        assertNull("action features are no longer default cards", editor.getCard(FeatureRegistry.BILLS_CREATE));
        assertTrue(editor.addFeature(FeatureRegistry.BILLS_CREATE));
        assertEquals(CardSize.S, editor.getCard(FeatureRegistry.BILLS_CREATE).getSize());
    }

    @Test
    public void sizeHideAndCancelRestoreCompleteSnapshot() {
        CardSize originalSize = editor.getCard(FeatureRegistry.BILLS_HOME).getSize();
        assertTrue(editor.cycleSize(FeatureRegistry.BILLS_HOME));
        assertEquals(originalSize.next(), editor.getCard(FeatureRegistry.BILLS_HOME).getSize());
        assertTrue(editor.setVisible(FeatureRegistry.BILLS_HOME, false));
        assertFalse(editor.getCard(FeatureRegistry.BILLS_HOME).isVisible());
        assertTrue(FeatureRegistry.contains(FeatureRegistry.BILLS_HOME));
        assertTrue(editor.getSavedLayout().getCards().get(0).isVisible());

        editor.cancel();
        assertEquals(originalSize, editor.getCard(FeatureRegistry.BILLS_HOME).getSize());
        assertTrue(editor.getCard(FeatureRegistry.BILLS_HOME).isVisible());
        assertFalse(editor.isDirty());
        assertFalse(editor.canUndo());
    }

    @Test
    public void restoreDefaultOnlyChangesDraftAndCanBeUndone() throws Exception {
        editor.setVisible(FeatureRegistry.INVENTORY_HOME, false);
        editor.save();
        String saved = LayoutCodec.encode(editor.getSavedLayout());
        editor.setVisible(FeatureRegistry.TODOS_HOME, false);
        String customized = LayoutCodec.encode(editor.getDraft());
        assertTrue(editor.restoreDefaultPreview());
        assertEquals(FeatureLayout.defaultBottomSlots(), editor.getDraft().getBottomSlots());
        assertTrue(editor.getCard(FeatureRegistry.INVENTORY_HOME).isVisible());
        assertEquals(saved, LayoutCodec.encode(editor.getSavedLayout()));
        assertTrue(editor.isDirty());
        assertTrue(editor.undo());
        assertEquals(customized, LayoutCodec.encode(editor.getDraft()));
    }

    @Test
    public void saveAdvancesRevisionAndClearsHistory() {
        int revision = editor.getSavedLayout().getRevision();
        editor.moveLater(FeatureRegistry.BILLS_HOME);
        FeatureLayout saved = editor.save();
        assertEquals(revision + 1, saved.getRevision());
        assertEquals(saved.getRevision(), editor.getDraft().getRevision());
        assertFalse(editor.isDirty());
        assertFalse(editor.canUndo());
    }

    @Test
    public void groupEditingAndBottomSlotsSwapDuplicatesAndRejectActions() {
        String groupId = editor.createGroup(" 自定义 ");
        assertNotNull(groupId);
        assertTrue(editor.renameGroup(groupId, "我的分组"));
        assertTrue(editor.moveGroupEarlier(groupId));
        assertTrue(editor.moveCardToEnd(FeatureRegistry.BILLS_HOME, groupId));

        assertTrue(editor.setBottomSlot(0, null));
        assertNull(editor.getDraft().getBottomSlots().get(0));
        assertTrue(editor.setBottomSlot(0, FeatureRegistry.BEADS_HOME));
        assertTrue(editor.setBottomSlot(1, FeatureRegistry.BEADS_HOME));
        assertEquals(FeatureRegistry.INVENTORY_HOME, editor.getDraft().getBottomSlots().get(0));
        assertEquals(FeatureRegistry.BEADS_HOME, editor.getDraft().getBottomSlots().get(1));
        assertTrue(editor.undo());
        assertEquals(FeatureRegistry.BEADS_HOME, editor.getDraft().getBottomSlots().get(0));
        assertEquals(FeatureRegistry.INVENTORY_HOME, editor.getDraft().getBottomSlots().get(1));
        assertFalse(editor.setBottomSlot(1, FeatureRegistry.BILLS_CREATE));
        assertFalse(editor.setBottomSlot(9, FeatureRegistry.BILLS_HOME));
    }

    @Test
    public void hiddenOrNewFeaturesCanRejoinWithoutCatalogRemoval() {
        editor.setVisible(FeatureRegistry.BILLS_HOME, false);
        assertTrue(editor.addFeature(FeatureRegistry.BILLS_HOME));
        assertTrue(editor.getCard(FeatureRegistry.BILLS_HOME).isVisible());
        assertTrue(editor.canDrag(null));
        assertTrue(editor.canDrag("  "));
        assertFalse(editor.canDrag("账"));
    }

    @Test
    public void cardDragCoalescesReordersAndPreservesEarlierUndo() throws Exception {
        assertTrue(editor.setVisible(FeatureRegistry.ASSETS_HOME, false));
        String beforeDrag = LayoutCodec.encode(editor.getDraft());
        assertTrue(editor.beginCardDrag());
        assertFalse(editor.beginCardDrag());
        assertTrue(editor.moveLater(FeatureRegistry.BILLS_HOME));
        assertTrue(editor.moveCardToEnd(FeatureRegistry.BILLS_HOME, "life"));
        assertTrue(editor.finishCardDrag(true));
        assertTrue(editor.undo());
        assertEquals(beforeDrag, LayoutCodec.encode(editor.getDraft()));
        assertTrue(editor.undo());
        assertTrue(editor.getCard(FeatureRegistry.ASSETS_HOME).isVisible());
        assertFalse(editor.canUndo());
    }

    @Test
    public void canceledCardDragRestoresPreviewWithoutChangingUndoHistory() throws Exception {
        assertTrue(editor.setVisible(FeatureRegistry.ASSETS_HOME, false));
        String beforeDrag = LayoutCodec.encode(editor.getDraft());
        assertTrue(editor.beginCardDrag());
        assertTrue(editor.moveCardToEnd(FeatureRegistry.BILLS_HOME, "life"));
        assertTrue(editor.finishCardDrag(false));
        assertEquals(beforeDrag, LayoutCodec.encode(editor.getDraft()));
        assertTrue(editor.undo());
        assertTrue(editor.getCard(FeatureRegistry.ASSETS_HOME).isVisible());
        assertFalse(editor.canUndo());
    }

    @Test
    public void pinAfterReorderPreviewRestoresOrderAndIsOneUndo() throws Exception {
        String beforeDrag = LayoutCodec.encode(editor.getDraft());
        assertTrue(editor.beginCardDrag());
        assertTrue(editor.moveCardToEnd(FeatureRegistry.BEADS_HOME, "life"));
        assertTrue(editor.finishCardDrag(false));
        assertTrue(editor.setBottomSlot(0, FeatureRegistry.BEADS_HOME));
        assertEquals(FeatureRegistry.BEADS_HOME, editor.getDraft().getBottomSlots().get(0));
        assertEquals("inventory", editor.getCard(FeatureRegistry.BEADS_HOME).getGroupId());
        assertTrue(editor.undo());
        assertEquals(beforeDrag, LayoutCodec.encode(editor.getDraft()));
        assertFalse(editor.canUndo());
    }

    @Test
    public void replacedSlotFeatureIsRestoredToGridInSameUndoStep() {
        assertTrue(editor.setVisible(FeatureRegistry.BILLS_HOME, false));
        editor.save();
        assertTrue(editor.setBottomSlot(0, FeatureRegistry.BEADS_HOME));
        assertTrue(editor.getCard(FeatureRegistry.BILLS_HOME).isVisible());
        assertEquals(FeatureRegistry.BEADS_HOME, editor.getDraft().getBottomSlots().get(0));
        assertTrue(editor.undo());
        assertFalse(editor.getCard(FeatureRegistry.BILLS_HOME).isVisible());
        assertEquals(FeatureRegistry.BILLS_HOME, editor.getDraft().getBottomSlots().get(0));
        assertFalse(editor.canUndo());

        assertTrue(editor.setBottomSlot(0, FeatureRegistry.CHAT_BACKGROUND));
        editor.save();
        assertNull(editor.getCard(FeatureRegistry.CHAT_BACKGROUND));
        assertTrue(editor.setBottomSlot(0, FeatureRegistry.BEADS_HOME));
        assertTrue(editor.getCard(FeatureRegistry.CHAT_BACKGROUND).isVisible());
        assertTrue(editor.undo());
        assertNull(editor.getCard(FeatureRegistry.CHAT_BACKGROUND));
        assertEquals(FeatureRegistry.CHAT_BACKGROUND, editor.getDraft().getBottomSlots().get(0));
    }

    @Test
    public void pinnedCardAndEmptySlotsSwapAsOneEdit() {
        assertTrue(editor.setBottomSlot(0, FeatureRegistry.TODOS_HOME));
        assertEquals(FeatureRegistry.TODOS_HOME, editor.getDraft().getBottomSlots().get(0));
        assertEquals(FeatureRegistry.BILLS_HOME, editor.getDraft().getBottomSlots().get(2));
        assertTrue(editor.undo());
        assertEquals(FeatureLayout.defaultBottomSlots(), editor.getDraft().getBottomSlots());

        assertTrue(editor.setBottomSlot(0, null));
        editor.save();
        assertTrue(editor.swapBottomSlots(0, 1));
        assertEquals(FeatureRegistry.INVENTORY_HOME, editor.getDraft().getBottomSlots().get(0));
        assertNull(editor.getDraft().getBottomSlots().get(1));
        assertTrue(editor.undo());
        assertNull(editor.getDraft().getBottomSlots().get(0));
        assertEquals(FeatureRegistry.INVENTORY_HOME, editor.getDraft().getBottomSlots().get(1));
        assertFalse(editor.canUndo());
    }
}
