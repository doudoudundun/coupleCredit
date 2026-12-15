package com.example.couplecredit;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.featurehub.AndroidLayoutIdentity;
import com.example.couplecredit.featurehub.LayoutCodec;
import com.example.couplecredit.featurehub.LayoutRepository;
import com.example.couplecredit.featurehub.SharedPreferencesLayoutStore;
import com.example.couplecredit.widget.liquid.LiquidBottomBar;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.Assert.*;

/** Real rendered drag lifecycle. A local listener prevents any saved shortcut edits. */
@RunWith(AndroidJUnit4.class)
public class LiquidBottomBarDragTest {
    private static final String[] IDS = {"bills.home", "inventory.home", "todos.home", "profile.home"};

    @Test public void cancelKeepsOverlayUntilLandingAndDoesNotSave() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.longPress(0, 8f);
            screenshot("01-lifted");
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                Rect slot = bounds(bar, 0);
                assertEquals("Holding off-center must not make the item jump",
                        slot.exactCenterX(), number(bar, "dragX"), 1f);
            });
            fixture.moveBy(30f, 0f);
            screenshot("02-dragging");
            fixture.end(MotionEvent.ACTION_CANCEL);
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                assertFalse(bar.isDragging());
                assertEquals("Cancel must animate the lifted item back", 0, integer(bar, "settlingSlot"));
                assertArrayEquals(IDS, bar.getSlotFeatureIds());
            });
            fixture.awaitLanding();
            assertEquals(0, fixture.edits.get());
            screenshot("03-cancel-landed");
        }
    }

    @Test public void swapCommitsOnceAndNewTouchDoesNotInheritOldShadow() {
        try (Fixture fixture = new Fixture()) {
            fixture.longPress(0, 0f);
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                fixture.x = bounds(bar, 1).exactCenterX();
                fixture.send(bar, MotionEvent.ACTION_MOVE);
            });
            fixture.end(MotionEvent.ACTION_UP);
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                assertFalse(bar.isDragging());
                assertArrayEquals(new String[]{IDS[1], IDS[0], IDS[2], IDS[3]}, bar.getSlotFeatureIds());
                assertEquals(1, integer(bar, "settlingSlot"));
                assertEquals(1, fixture.edits.get());
                // A fresh gesture must clear the previous release overlay before arming.
                Rect third = bounds(bar, 2);
                fixture.x = third.exactCenterX();
                fixture.y = third.exactCenterY();
                fixture.downTime = SystemClock.uptimeMillis();
                fixture.send(bar, MotionEvent.ACTION_DOWN);
                assertEquals(LiquidBottomBar.NONE, integer(bar, "settlingSlot"));
                fixture.send(bar, MotionEvent.ACTION_CANCEL);
            });
            fixture.awaitLanding();
            assertEquals(1, fixture.edits.get());
        }
    }

    @Test public void moveOutsideRemovesOnlyLocalSlotAndShadowFinishes() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.longPress(0, 0f);
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                fixture.y = -bar.getHeight() * 2f;
                fixture.send(bar, MotionEvent.ACTION_MOVE);
            });
            screenshot("04-removal-preview");
            fixture.end(MotionEvent.ACTION_UP);
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                assertFalse(bar.isDragging());
                assertNull(bar.getSlotFeatureIds()[0]);
                assertEquals(1, fixture.edits.get());
            });
            fixture.awaitLanding();
            screenshot("05-removal-finished");
        }
    }

    @Test public void accessibilityReorderAndRemovalDoNotReuseOldPointerCoordinates() {
        try (Fixture fixture = new Fixture()) {
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                bar.setEditing(true);
                assertTrue(bar.getAccessibilityNodeProvider().performAction(0,
                        LiquidBottomBar.ACCESSIBILITY_ACTION_MOVE_RIGHT, null));
                assertArrayEquals(new String[]{IDS[1], IDS[0], IDS[2], IDS[3]}, bar.getSlotFeatureIds());
                assertEquals(1, fixture.edits.get());
            });
            fixture.awaitLanding();
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                assertTrue(bar.getAccessibilityNodeProvider().performAction(1,
                        LiquidBottomBar.ACCESSIBILITY_ACTION_REMOVE_SLOT, null));
                assertNull(bar.getSlotFeatureIds()[1]);
                assertEquals(2, fixture.edits.get());
            });
            fixture.awaitLanding();
        }
    }

    @Test public void liftingAnotherItemDoesNotChangeTheCurrentPageSelection() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.longPress(1, 0f);
            fixture.moveBy(30f, 0f);
            screenshot("06-unselected-lifted");
            fixture.scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                AccessibilityNodeInfo current = bar.getAccessibilityNodeProvider()
                        .createAccessibilityNodeInfo(0);
                AccessibilityNodeInfo picked = bar.getAccessibilityNodeProvider()
                        .createAccessibilityNodeInfo(1);
                try {
                    assertTrue("Picked-item feedback must not navigate to another page", current.isChecked());
                    assertFalse(picked.isChecked());
                } finally {
                    current.recycle();
                    picked.recycle();
                }
            });
            fixture.end(MotionEvent.ACTION_CANCEL);
            fixture.awaitLanding();
            fixture.scenario.onActivity(activity -> assertArrayEquals(IDS,
                    ((LiquidBottomBar) activity.findViewById(R.id.bottom_nav)).getSlotFeatureIds()));
            assertEquals(0, fixture.edits.get());
            screenshot("07-unselected-cancelled");
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        final AtomicInteger edits = new AtomicInteger();
        String persistedBefore;
        long downTime;
        float x;
        float y;

        Fixture() {
            scenario.onActivity(activity -> {
                persistedBefore = saved(activity);
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                bar.setListener(new LiquidBottomBar.Listener() {
                    @Override public void onTabSelected(String id, int slot) { }
                    @Override public void onCoreClick() { }
                    @Override public void onEmptySlotClick(int slot) { }
                    @Override public void onSlotsEdited(String[] ids) { edits.incrementAndGet(); }
                });
                bar.setEditing(false);
                bar.setSlots(IDS, new String[]{"记账", "物资", "待办", "我的"},
                        new int[]{R.drawable.ic_money, R.drawable.ic_inventory,
                                R.drawable.ic_todo, R.drawable.ic_profile});
                bar.setSelectedFeature(IDS[0]);
            });
            await(scenario, bar -> bar.getWidth() > 0 && bar.getHeight() > 0);
        }

        void longPress(int slot, float grabOffset) {
            scenario.onActivity(activity -> {
                LiquidBottomBar bar = activity.findViewById(R.id.bottom_nav);
                Rect target = bounds(bar, slot);
                x = target.exactCenterX() + grabOffset;
                y = target.exactCenterY();
                downTime = SystemClock.uptimeMillis();
                send(bar, MotionEvent.ACTION_DOWN);
            });
            await(scenario, LiquidBottomBar::isDragging);
            // Let the actual lift render before capturing its shadow.
            SystemClock.sleep(350);
        }

        void moveBy(float dx, float dy) {
            scenario.onActivity(activity -> {
                x += dx;
                y += dy;
                send(activity.findViewById(R.id.bottom_nav), MotionEvent.ACTION_MOVE);
            });
        }

        void end(int action) {
            scenario.onActivity(activity -> send(activity.findViewById(R.id.bottom_nav), action));
        }

        void send(LiquidBottomBar bar, int action) {
            MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
            try { bar.dispatchTouchEvent(event); } finally { event.recycle(); }
        }

        void awaitLanding() {
            await(scenario, bar -> integer(bar, "settlingSlot") == LiquidBottomBar.NONE);
        }

        @Override public void close() {
            try { scenario.onActivity(activity -> assertEquals(persistedBefore, saved(activity))); }
            finally { scenario.close(); }
        }
    }

    private static Rect bounds(LiquidBottomBar bar, int slot) {
        AccessibilityNodeInfo node = bar.getAccessibilityNodeProvider().createAccessibilityNodeInfo(slot);
        assertNotNull(node);
        Rect rectangle = new Rect();
        node.getBoundsInParent(rectangle);
        node.recycle();
        return rectangle;
    }

    private static float number(Object object, String name) {
        try {
            Field field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return ((Number) field.get(object)).floatValue();
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    private static int integer(Object object, String name) { return (int) number(object, name); }

    private static String saved(MainActivity activity) {
        try {
            return LayoutCodec.encode(new LayoutRepository(new SharedPreferencesLayoutStore(activity))
                    .load(AndroidLayoutIdentity.current(activity)));
        } catch (Exception exception) { throw new AssertionError(exception); }
    }

    private static void await(ActivityScenario<MainActivity> scenario, Predicate<LiquidBottomBar> predicate) {
        AtomicBoolean ready = new AtomicBoolean();
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> ready.set(predicate.test(activity.findViewById(R.id.bottom_nav))));
            if (ready.get()) return;
            SystemClock.sleep(20);
        }
        fail("Drag did not reach the expected state");
    }

    private static void screenshot(String name) throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.waitForIdleSync();
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "liquid-drag-shadow");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
