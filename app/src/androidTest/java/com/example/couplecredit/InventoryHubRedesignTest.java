package com.example.couplecredit;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.adapter.RecentActivityAdapter;
import com.example.couplecredit.fragment.InventoryFragment;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.view.InventoryDeckLayoutManager;
import com.example.couplecredit.view.InventoryDeckGeometry;
import com.example.couplecredit.viewmodel.InventoryViewModel;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.*;

/** UI-only fixtures live in Fragment lists; they are never stored in ViewModel/cache or sent to APIs. */
@RunWith(AndroidJUnit4.class)
public class InventoryHubRedesignTest {
    @Test public void categoriesSummaryCycleAndTotalResetUseOneConsistentResultList() {
        try (Fixture fixture = new Fixture()) {
            fixture.action(fragment -> {
                clickCategory(fragment, "食材");
                assertEquals(10, list(fragment).getAdapter().getItemCount());
                clickCategory(fragment, "日用品");
                assertEquals(20, list(fragment).getAdapter().getItemCount());
                fragment.requireView().findViewById(R.id.card_low_stock).performClick();
                assertEquals(1, list(fragment).getAdapter().getItemCount());
                fragment.requireView().findViewById(R.id.card_total).performClick();
                assertEquals(20, list(fragment).getAdapter().getItemCount());
                View expiration = fragment.requireView().findViewById(R.id.card_expiration);
                expiration.performClick();
                assertEquals(1, list(fragment).getAdapter().getItemCount());
                expiration.performClick();
                assertEquals(1, list(fragment).getAdapter().getItemCount());
                expiration.performClick();
                assertEquals(20, list(fragment).getAdapter().getItemCount());
                EditText search = fragment.requireView().findViewById(R.id.et_search);
                search.setText("needle");
                assertEquals(1, list(fragment).getAdapter().getItemCount());
                fragment.requireView().findViewById(R.id.card_total).performClick();
                assertEquals("", search.getText().toString());
                assertEquals(20, list(fragment).getAdapter().getItemCount());
            });
        }
    }

    @Test public void emptySearchAndEmptyActivityHaveDistinctSharedEmptyStates() {
        try (Fixture fixture = new Fixture()) {
            fixture.action(fragment -> {
                ((EditText) fragment.requireView().findViewById(R.id.et_search)).setText("no-fixture-matches");
                assertEquals(View.VISIBLE, fragment.requireView().findViewById(R.id.ll_empty_state).getVisibility());
                assertEquals("没有匹配的物资", text(fragment, R.id.tv_inventory_empty_title));
                fragment.requireView().findViewById(R.id.btn_recent_activity).performClick();
                assertEquals("最近动态", text(fragment, R.id.tv_inventory_list_title));
                assertEquals("暂无最近动态", text(fragment, R.id.tv_inventory_empty_title));
                assertEquals(View.GONE, fragment.requireView().findViewById(R.id.rv_recent_activity).getVisibility());
                fragment.requireView().findViewById(R.id.card_total).performClick();
                assertEquals("物资清单", text(fragment, R.id.tv_inventory_list_title));
                assertEquals(View.GONE, fragment.requireView().findViewById(R.id.ll_empty_state).getVisibility());
                assertEquals(20, list(fragment).getAdapter().getItemCount());
            });
        }
    }

    @Test public void rearActionsFocusFirstAndFrontActionsOpenCancelableForms() {
        try (Fixture fixture = new Fixture()) {
            fixture.awaitRow(0);
            fixture.action(fragment -> {
                int[] actionPosition = new int[2];
                int[] navigationPosition = new int[2];
                View action = fragment.requireView().findViewById(R.id.fab_add_inventory);
                View navigation = fragment.requireActivity().findViewById(R.id.bottom_nav);
                action.getLocationOnScreen(actionPosition);
                navigation.getLocationOnScreen(navigationPosition);
                assertTrue("Add action must stay above the unchanged bottom navigation",
                        actionPosition[1] + action.getHeight() <= navigationPosition[1]);
                RecyclerView recycler = list(fragment);
                assertTrue(recycler.getLayoutManager() instanceof InventoryDeckLayoutManager);
                View first = recycler.getLayoutManager().findViewByPosition(0);
                assertNotNull(first);
                float density = fragment.getResources().getDisplayMetrics().density;
                float fontScale = InventoryDeckGeometry.layoutScaleForFont(
                        fragment.getResources().getConfiguration().fontScale);
                assertEquals(112f * fontScale, first.getHeight() / density, 1f);
                View rear = recycler.getLayoutManager().findViewByPosition(2);
                assertNotNull(rear);
                assertEquals("Rear cards retain a readable summary height",
                        40f * fontScale, rear.getHeight() / density, 1f);
                assertEquals("Rear cards keep most of the full card width", 0.94f, rear.getScaleX(), 0.005f);
                for (int id : new int[]{R.id.tv_inventory_compact_name, R.id.tv_inventory_compact_quantity}) {
                    TextView label = rear.findViewById(id);
                    assertTrue("Rear summary text must fit without vertical clipping",
                            label.getLayout() != null
                                    && label.getLayout().getHeight() <= rear.getHeight());
                }
                assertEquals(48f, first.findViewById(R.id.btn_consume).getHeight() / density, 1f);
                View category = first.findViewById(R.id.layout_inventory_head_row);
                TextView recent = first.findViewById(R.id.tv_last_consumed);
                assertTrue("Recent activity appears below category rather than beside it",
                        recent.getTop() >= category.getBottom());
                assertTrue("Metadata must not be vertically clipped: view=" + recent.getHeight()
                                + ", text=" + (recent.getLayout() == null ? -1 : recent.getLayout().getHeight())
                                + ", fontScale=" + fontScale,
                        recent.getLayout() != null && recent.getLayout().getHeight() <= recent.getHeight() + 1);
                TextView note = first.findViewById(R.id.tv_note);
                assertTrue("Optional notes must keep their full text line",
                        note.getLayout() != null && note.getLayout().getHeight() <= note.getHeight() + 1);
                int[] notePosition = new int[2];
                int[] consumePosition = new int[2];
                note.getLocationOnScreen(notePosition);
                View consume = first.findViewById(R.id.btn_consume);
                consume.getLocationOnScreen(consumePosition);
                Rect actionInsets = new Rect();
                consume.getBackground().getPadding(actionInsets);
                assertTrue("Notes stay above the visible action pill",
                        notePosition[1] + note.getHeight() <= consumePosition[1] + actionInsets.top + 1f);
                View refresh = fragment.requireView().findViewById(R.id.fab_refresh_inventory);
                assertTrue("Inline refresh remains wired", refresh.hasOnClickListeners());
                assertTrue("Compact refresh retains touch space", refresh.getWidth() / density >= 39.5f
                        && refresh.getHeight() / density >= 31.5f);
                tapControl(recycler, 1, R.id.btn_consume);
            });
            fixture.awaitRow(1);
            onView(withId(R.id.et_amount)).check(doesNotExist());
            fixture.action(fragment -> tapControl(list(fragment), 1, R.id.btn_consume));
            awaitAmountDialog();
            onView(withId(R.id.btn_cancel)).inRoot(isDialog()).perform(click());
            fixture.awaitRow(1);
            fixture.action(fragment -> tapControl(list(fragment), 1, R.id.btn_replenish));
            awaitAmountDialog();
            onView(withId(R.id.btn_cancel)).inRoot(isDialog()).perform(click());
            fixture.awaitRow(1);
            fixture.action(fragment -> list(fragment).scrollToPosition(19));
            fixture.awaitRow(19);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);

        Fixture() {
            scenario.onActivity(MainActivity::navigateToInventory);
            // An empty inventory hides the RecyclerView until fixtures are injected.
            await(scenario, fragment -> list(fragment).getAdapter() != null);
            action(fragment -> {
                // Keep real remote reads from replacing this explicitly in-memory UI fixture.
                InventoryViewModel model = (InventoryViewModel) field(fragment, "viewModel");
                model.getDataVersion().removeObservers(fragment.getViewLifecycleOwner());
                DataRefreshBus.unsubscribe((DataRefreshBus.Listener) field(fragment, "refreshListener"));
                ArrayList<InventoryFragment.InventoryItem> fixtures = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    InventoryFragment.InventoryItem item = new InventoryFragment.InventoryItem();
                    item.id = 900000 + i;
                    item.name = "界面验收物资 " + i;
                    item.category = i % 2 == 0 ? "日用品" : "食材";
                    item.unit = "包";
                    item.quantity = i == 1 ? 1 : 10 + i;
                    item.threshold = i == 1 ? 2 : 0;
                    item.isLowStock = i == 1;
                    item.isExpiring = i == 2;
                    item.isExpired = i == 3;
                    item.note = i == 0 ? "needle" : "";
                    fixtures.add(item);
                }
                replaceList(fragment, "inventoryList", fixtures);
                replaceList(fragment, "lowStockList", java.util.Collections.singletonList(fixtures.get(1)));
                replaceList(fragment, "recentActivityList", java.util.Collections.emptyList());
                setField(fragment, "isLoggedIn", true);
                invoke(fragment, "updateLoginStateUI");
                invoke(fragment, "updateSummary");
                ((RecentActivityAdapter) field(fragment, "recentActivityAdapter"))
                        .updateData(java.util.Collections.emptyList());
                invoke(fragment, "applyFilters");
            });
            awaitRow(0);
        }

        void action(Consumer<InventoryFragment> action) {
            scenario.onActivity(activity -> action.accept(fragment(activity)));
        }

        void awaitRow(int row) {
            await(scenario, fragment -> {
                RecyclerView recycler = list(fragment);
                if (!(recycler.getLayoutManager() instanceof InventoryDeckLayoutManager)) return false;
                InventoryDeckLayoutManager manager = (InventoryDeckLayoutManager) recycler.getLayoutManager();
                return manager.getFocusedRow() == row
                        && Math.abs(manager.getScrollRowOffset() - row) < 0.03f
                        && fragment.requireView().hasWindowFocus()
                        && !recycler.isLayoutRequested()
                        && manager.findViewByPosition(row) != null;
            });
        }

        @Override public void close() { scenario.close(); }
    }

    private static void awaitAmountDialog() {
        long deadline = SystemClock.uptimeMillis() + 7000;
        do {
            try {
                onView(withId(R.id.et_amount)).inRoot(isDialog()).check(matches(isDisplayed()));
                return;
            } catch (androidx.test.espresso.NoMatchingViewException exception) {
                if (SystemClock.uptimeMillis() >= deadline) throw exception;
                SystemClock.sleep(25);
            }
        } while (true);
    }

    private static void tapControl(RecyclerView recycler, int position, int controlId) {
        View card = recycler.getLayoutManager().findViewByPosition(position);
        assertNotNull(card);
        View control = card.findViewById(controlId);
        Rect rectangle = new Rect(0, 0, control.getWidth(), control.getHeight());
        ((ViewGroup) card).offsetDescendantRectToMyCoords(control, rectangle);
        float[] point = {rectangle.exactCenterX(), rectangle.exactCenterY()};
        card.getMatrix().mapPoints(point);
        point[0] += card.getLeft();
        point[1] += card.getTop();
        assertTrue("Control must be within the actual list viewport", point[1] >= 0 && point[1] < recycler.getHeight());
        long time = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, point[0], point[1], 0);
        MotionEvent up = MotionEvent.obtain(time, time + 30, MotionEvent.ACTION_UP, point[0], point[1], 0);
        try { recycler.dispatchTouchEvent(down); recycler.dispatchTouchEvent(up); }
        finally { down.recycle(); up.recycle(); }
    }

    private static RecyclerView list(InventoryFragment fragment) {
        return fragment.requireView().findViewById(R.id.rv_inventory_list);
    }

    private static String text(InventoryFragment fragment, int id) {
        return ((TextView) fragment.requireView().findViewById(id)).getText().toString();
    }

    private static void clickCategory(InventoryFragment fragment, String label) {
        ViewGroup categories = fragment.requireView().findViewById(R.id.ll_category_tags);
        for (int i = 0; i < categories.getChildCount(); i++) {
            View child = categories.getChildAt(i);
            if (child instanceof TextView && label.contentEquals(((TextView) child).getText())) {
                child.performClick(); return;
            }
        }
        fail("Missing category " + label);
    }

    @SuppressWarnings("unchecked") private static void replaceList(Object object, String name, List<?> values) {
        List<Object> list = (List<Object>) field(object, name);
        list.clear(); list.addAll(values);
    }

    private static Object field(Object object, String name) {
        try { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object); }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    private static void setField(Object object, String name, Object value) {
        try { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); field.set(object, value); }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    private static void invoke(Object object, String name) {
        try { Method method = object.getClass().getDeclaredMethod(name); method.setAccessible(true); method.invoke(object); }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    private static InventoryFragment fragment(MainActivity activity) {
        return (InventoryFragment) activity.getSupportFragmentManager().findFragmentByTag("inventory");
    }

    private static void await(ActivityScenario<MainActivity> scenario,
                              java.util.function.Predicate<InventoryFragment> predicate) {
        long deadline = SystemClock.uptimeMillis() + 7000;
        AtomicBoolean ready = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                InventoryFragment fragment = fragment(activity);
                ready.set(fragment != null && fragment.getView() != null && predicate.test(fragment));
            });
            if (ready.get()) return;
            SystemClock.sleep(25);
        }
        fail("Inventory view did not reach its expected rendered state");
    }
}
