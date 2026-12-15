package com.example.couplecredit.featurehub;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.example.couplecredit.widget.liquid.LiquidBottomBar;
import com.google.android.material.tabs.TabLayout;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Real pointer tests. All edits stay in a draft and the real shortcut store is never written. */
@RunWith(AndroidJUnit4.class)
public class NavigationDragAcceptanceTest {
    @Test public void gridCardPinsToOccupiedSlotAfterRollingBackSortPreview() throws Exception {
        try (Fixture fixture = new Fixture()) {
            FeatureLayout before = fixture.draft();
            PointF source = fixture.topCard(FeatureRegistry.BILLS_PLANS);
            PointF otherCard = fixture.topCard(FeatureRegistry.BILLS_HOME);
            PointF slot = fixture.slot(0);
            try (Pointer pointer = new Pointer(source)) {
                fixture.awaitGridDrag(FeatureRegistry.BILLS_PLANS);
                pointer.moveTo(otherCard);
                fixture.awaitLayout(layout -> !cards(layout).equals(cards(before)),
                        "Dragging across another card should preview a reorder");
                pointer.moveTo(slot);
                pointer.up();
            }
            fixture.awaitLayout(layout -> FeatureRegistry.BILLS_PLANS.equals(
                    layout.getBottomSlots().get(0)), "Card was not dropped onto slot 1");
            FeatureLayout after = fixture.draft();
            assertEquals("Pinning must not keep intermediate grid moves", cards(before), cards(after));
            assertTrue(fixture.editorCardVisible(FeatureRegistry.BILLS_HOME));
            assertEquals(before.getBottomSlots().subList(1, 4), after.getBottomSlots().subList(1, 4));
            fixture.undoAndExpect(before);
        }
    }

    @Test public void slotToSlotSwapsAndOneUndoRestoresBoth() throws Exception {
        try (Fixture fixture = new Fixture()) {
            FeatureLayout before = fixture.draft();
            try (Pointer pointer = new Pointer(fixture.slot(0))) {
                pointer.moveTo(fixture.slot(2));
                pointer.up();
            }
            fixture.awaitLayout(layout -> before.getBottomSlots().get(2).equals(
                    layout.getBottomSlots().get(0)) && before.getBottomSlots().get(0).equals(
                    layout.getBottomSlots().get(2)), "Slot drag did not exchange both shortcuts");
            fixture.undoAndExpect(before);
        }
    }

    @Test public void alreadyPinnedGridCardSwapsItsSourceAndTargetSlots() throws Exception {
        try (Fixture fixture = new Fixture()) {
            FeatureLayout before = fixture.draft();
            try (Pointer pointer = new Pointer(fixture.topCard(FeatureRegistry.BILLS_HOME))) {
                fixture.awaitGridDrag(FeatureRegistry.BILLS_HOME);
                pointer.moveTo(fixture.slot(2));
                pointer.up();
            }
            fixture.awaitLayout(layout -> FeatureRegistry.BILLS_HOME.equals(
                    layout.getBottomSlots().get(2)) && FeatureRegistry.TODOS_HOME.equals(
                    layout.getBottomSlots().get(0)), "Pinned card must exchange the two slots");
            fixture.undoAndExpect(before);
        }
    }

    @Test public void slotCanBeDroppedOnAnUnpinnedGridCard() throws Exception {
        try (Fixture fixture = new Fixture()) {
            FeatureLayout before = fixture.draft();
            PointF card = fixture.card(FeatureRegistry.BEADS_HOME);
            try (Pointer pointer = new Pointer(fixture.slot(1))) {
                pointer.moveTo(card);
                pointer.up();
            }
            fixture.awaitLayout(layout -> FeatureRegistry.BEADS_HOME.equals(
                    layout.getBottomSlots().get(1)), "Dropping a slot onto a card did not pin it");
            assertTrue(fixture.editorCardVisible(FeatureRegistry.INVENTORY_HOME));
            fixture.undoAndExpect(before);
        }
    }

    @Test public void catalogCardCanBeDraggedToAnOccupiedSlot() throws Exception {
        try (Fixture fixture = new Fixture()) {
            FeatureLayout before = fixture.draft();
            fixture.selectCatalog();
            PointF source = fixture.card(FeatureRegistry.BEADS_HOME);
            try (Pointer pointer = new Pointer(source)) {
                pointer.moveTo(fixture.slot(1));
                pointer.up();
            }
            fixture.awaitLayout(layout -> FeatureRegistry.BEADS_HOME.equals(
                    layout.getBottomSlots().get(1)), "Catalog card was not pinned");
            assertTrue(fixture.editorCardVisible(FeatureRegistry.INVENTORY_HOME));
            fixture.undoAndExpect(before);
        }
    }

    @Test public void cancelAfterGridPreviewRestoresTheCompleteDraft() throws Exception {
        try (Fixture fixture = new Fixture()) {
            FeatureLayout before = fixture.draft();
            PointF source = fixture.topCard(FeatureRegistry.BILLS_PLANS);
            PointF otherCard = fixture.topCard(FeatureRegistry.BILLS_HOME);
            try (Pointer pointer = new Pointer(source)) {
                fixture.awaitGridDrag(FeatureRegistry.BILLS_PLANS);
                pointer.moveTo(otherCard);
                fixture.awaitLayout(layout -> !cards(layout).equals(cards(before)),
                        "A reorder preview is required before testing cancellation");
                pointer.cancel();
            }
            fixture.awaitLayout(layout -> sameLayout(before, layout),
                    "ACTION_CANCEL must restore the draft and its slots");
            // The preceding reset is now the next undo: cancellation adds no extra step.
            fixture.undoAndExpect(fixture.saved());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final SharedPreferences layoutPrefs = context.getSharedPreferences(
                SharedPreferencesLayoutStore.PREFS_FILE_NAME, Context.MODE_PRIVATE);
        final SharedPreferences apiPrefs = context.getSharedPreferences("api_config", Context.MODE_PRIVATE);
        final Map<String, ?> layoutBefore = new HashMap<>(layoutPrefs.getAll());
        final Map<String, ?> apiBefore = new HashMap<>(apiPrefs.getAll());
        final ActivityScenario<MainActivity> scenario;

        Fixture() throws Exception {
            // LayoutRepository.load() can migrate/repair data. Do not launch if it would write.
            String key = AndroidLayoutIdentity.current(context).getStorageKey();
            Object currentValue = layoutBefore.get(key);
            if (currentValue != null) {
                String raw = String.valueOf(currentValue);
                assumeTrue("Preserve the user's V1 layout; startup would migrate it",
                        !LayoutCodec.requiresV1Migration(raw));
                String normalized;
                try {
                    normalized = LayoutCodec.encode(LayoutCodec.decode(raw));
                } catch (LayoutFormatException error) {
                    assumeTrue("Preserve invalid layout without writing a raw backup", false);
                    throw new AssertionError(error);
                }
                assumeTrue("Preserve existing backups; startup would rewrite .previous",
                        normalized.equals(layoutBefore.get(key + ".previous")));
            }
            scenario = ActivityScenario.launch(MainActivity.class);
            try {
                scenario.onActivity(activity -> {
                    // Even an incorrectly targeted pointer must not invoke the bar's save listener.
                    LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                    bar.setListener(new LiquidBottomBar.Listener() {
                        @Override public void onTabSelected(String featureId, int index) { }
                        @Override public void onCoreClick() { }
                        @Override public void onEmptySlotClick(int index) { }
                        @Override public void onSlotsEdited(String[] featureIds) { }
                    });
                    activity.showFeatureSpace(true);
                });
                await(activity -> {
                    View host = activity.findViewById(R.id.feature_space_host);
                    ViewGroup slots = activity.findViewById(R.id.layout_bottom_slots);
                    RecyclerView list = activity.findViewById(R.id.rv_features);
                    return host != null && host.isShown() && host.getHeight() > 0
                            && Math.abs(host.getTranslationY()) < 0.1f && host.getAlpha() > 0.99f
                            && slots != null && slots.getChildCount() == 4
                            && slots.getChildAt(0).getWidth() > 0 && list != null
                            && list.getHeight() > 0 && list.getChildCount() > 0;
                }, "Management editor did not finish opening");
                scenario.onActivity(activity -> {
                    View reset = activity.findViewById(R.id.btn_reset_layout);
                    assertNotNull(reset);
                    assertTrue(reset.performClick());
                });
                await(activity -> FeatureLayout.defaultBottomSlots().equals(
                        editor(activity).getDraft().getBottomSlots()), "Default draft was not restored");
                top();
            } catch (RuntimeException | Error failure) {
                scenario.close();
                throw failure;
            }
        }

        FeatureLayout draft() {
            AtomicReference<FeatureLayout> result = new AtomicReference<>();
            scenario.onActivity(activity -> result.set(editor(activity).getDraft()));
            return result.get();
        }

        FeatureLayout saved() {
            AtomicReference<FeatureLayout> result = new AtomicReference<>();
            scenario.onActivity(activity -> result.set(editor(activity).getSavedLayout()));
            return result.get();
        }

        boolean editorCardVisible(String featureId) {
            AtomicBoolean visible = new AtomicBoolean();
            scenario.onActivity(activity -> {
                LayoutCard card = editor(activity).getCard(featureId);
                visible.set(card != null && card.isVisible());
            });
            return visible.get();
        }

        void top() {
            scenario.onActivity(activity -> ((GridLayoutManager) ((RecyclerView)
                    activity.findViewById(R.id.rv_features)).getLayoutManager())
                    .scrollToPositionWithOffset(0, 0));
            SystemClock.sleep(250);
        }

        PointF topCard(String featureId) {
            return awaitCard(featureId);
        }

        PointF card(String featureId) {
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.rv_features);
                FeatureSpaceAdapter adapter = (FeatureSpaceAdapter) list.getAdapter();
                int position = position(adapter, featureId);
                assertTrue("Missing card " + featureId, position >= 0);
                ((GridLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(position,
                        Math.round(12 * activity.getResources().getDisplayMetrics().density));
            });
            return awaitCard(featureId);
        }

        private PointF awaitCard(String featureId) {
            AtomicReference<PointF> point = new AtomicReference<>();
            await(activity -> {
                RecyclerView list = activity.findViewById(R.id.rv_features);
                FeatureSpaceAdapter adapter = (FeatureSpaceAdapter) list.getAdapter();
                int position = position(adapter, featureId);
                if (position < 0) return false;
                RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
                if (holder == null) return false;
                Rect visible = screenBounds(holder.itemView);
                if (visible == null || visible.width() < 30 || visible.height() < 30) return false;
                point.set(new PointF(visible.left + visible.width() * 0.34f,
                        visible.top + visible.height() * 0.72f));
                return true;
            }, "Card is not visible: " + featureId);
            return point.get();
        }

        PointF slot(int index) {
            AtomicReference<PointF> point = new AtomicReference<>();
            await(activity -> {
                ViewGroup slots = activity.findViewById(R.id.layout_bottom_slots);
                if (slots == null || slots.getChildCount() != 4) return false;
                Rect visible = screenBounds(slots.getChildAt(index));
                if (visible == null || visible.width() < 20 || visible.height() < 20) return false;
                point.set(new PointF(visible.exactCenterX(), visible.exactCenterY()));
                return true;
            }, "Slot is not visible: " + index);
            return point.get();
        }

        void selectCatalog() {
            scenario.onActivity(activity -> {
                TabLayout tabs = activity.findViewById(R.id.feature_tabs);
                assertNotNull(tabs.getTabAt(1));
                tabs.getTabAt(1).select();
            });
            await(activity -> ((TabLayout) activity.findViewById(R.id.feature_tabs))
                    .getSelectedTabPosition() == 1, "Catalog tab did not open");
        }

        void awaitGridDrag(String featureId) {
            await(activity -> featureId.equals(field(field(sheet(activity), "navigationDrag"),
                    "gridFeatureId")), "Grid long press did not start ItemTouchHelper drag");
        }

        void awaitLayout(Predicate<FeatureLayout> condition, String message) {
            await(activity -> condition.test(editor(activity).getDraft()), message);
        }

        void undoAndExpect(FeatureLayout expected) throws Exception {
            scenario.onActivity(activity -> {
                View undo = activity.findViewById(R.id.btn_undo_layout);
                assertTrue("A successful drop must enable undo", undo.isEnabled());
                assertTrue(undo.performClick());
            });
            awaitLayout(layout -> sameLayout(expected, layout), "One undo did not restore the draft");
        }

        private void await(Predicate<MainActivity> condition, String message) {
            AtomicBoolean ready = new AtomicBoolean();
            long deadline = SystemClock.uptimeMillis() + 6000;
            while (SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity(activity -> ready.set(condition.test(activity)));
                if (ready.get()) return;
                SystemClock.sleep(25);
            }
            fail(message);
        }

        @Override public void close() {
            try {
                scenario.onActivity(activity -> {
                    View cancel = activity.findViewById(R.id.btn_cancel_layout);
                    if (cancel != null && cancel.isShown()) cancel.performClick();
                });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                assertEquals("Navigation preferences changed", layoutBefore, layoutPrefs.getAll());
                assertEquals("API configuration changed", apiBefore, apiPrefs.getAll());
            } finally {
                scenario.close();
            }
            assertEquals("Navigation preferences changed during close", layoutBefore, layoutPrefs.getAll());
            assertEquals("API configuration changed during close", apiBefore, apiPrefs.getAll());
        }
    }

    private static final class Pointer implements AutoCloseable {
        private final long downTime = SystemClock.uptimeMillis();
        private float x;
        private float y;
        private boolean down = true;

        Pointer(PointF source) {
            x = source.x;
            y = source.y;
            send(MotionEvent.ACTION_DOWN);
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 350L);
        }

        void moveTo(PointF target) {
            float startX = x;
            float startY = y;
            for (int i = 1; i <= 20; i++) {
                float fraction = i / 20f;
                x = startX + (target.x - startX) * fraction;
                y = startY + (target.y - startY) * fraction;
                send(MotionEvent.ACTION_MOVE);
                SystemClock.sleep(18);
            }
            SystemClock.sleep(150);
        }

        void up() { send(MotionEvent.ACTION_UP); down = false; }
        void cancel() { send(MotionEvent.ACTION_CANCEL); down = false; }

        private void send(int action) {
            MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    action, x, y, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                assertTrue("Input injection failed for " + action,
                        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                                .injectInputEvent(event, true));
            } finally {
                event.recycle();
            }
        }

        @Override public void close() { if (down) cancel(); }
    }

    private static int position(FeatureSpaceAdapter adapter, String featureId) {
        for (int i = 0; i < adapter.getItemCount(); i++) {
            FeatureSpaceAdapter.Row row = adapter.getRow(i);
            if (row != null && !row.header && featureId.equals(row.feature.getFeatureId())) return i;
        }
        return -1;
    }

    private static Rect screenBounds(View view) {
        if (view == null || !view.isShown()) return null;
        Rect visible = new Rect();
        if (!view.getGlobalVisibleRect(visible)) return null;
        int[] rootLocation = new int[2];
        view.getRootView().getLocationOnScreen(rootLocation);
        visible.offset(rootLocation[0], rootLocation[1]);
        return visible;
    }

    private static FeatureSpaceDialogFragment sheet(MainActivity activity) {
        FeatureSpaceDialogFragment fragment = (FeatureSpaceDialogFragment) activity
                .getSupportFragmentManager().findFragmentByTag("feature_space");
        assertNotNull(fragment);
        return fragment;
    }

    private static LayoutEditor editor(MainActivity activity) {
        return (LayoutEditor) field(sheet(activity), "editor");
    }

    private static Object field(Object target, String name) {
        assertNotNull(target);
        try {
            Field declared = target.getClass().getDeclaredField(name);
            declared.setAccessible(true);
            return declared.get(target);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static List<String> cards(FeatureLayout layout) {
        List<String> result = new ArrayList<>();
        for (LayoutCard card : layout.getCards()) {
            result.add(card.getFeatureId() + "|" + card.getGroupId() + "|" + card.getOrder()
                    + "|" + card.getSize() + "|" + card.isVisible());
        }
        return result;
    }

    private static boolean sameLayout(FeatureLayout first, FeatureLayout second) {
        try {
            return LayoutCodec.encode(first).equals(LayoutCodec.encode(second));
        } catch (LayoutFormatException error) {
            throw new AssertionError(error);
        }
    }
}
