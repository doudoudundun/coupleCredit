package com.example.couplecredit;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.activity.CategoriesBillViewActivity;
import com.example.couplecredit.activity.LiquidGlassDemoActivity;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.model.BillBean;
import com.example.couplecredit.widget.liquid.LiquidBottomBar;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/** Synthetic local drafts and framework accessibility actions; no business records are written. */
@RunWith(AndroidJUnit4.class)
public class ContinuationAcceptanceTest {
    @Test public void existingBillDialogExposesExplicitCategoryChoiceAndCancelPreservesBill() throws Exception {
        Intent intent = new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(),
                CategoriesBillViewActivity.class);
        intent.putExtra("categoryName", "餐品");
        intent.putExtra("year", 2026);
        intent.putExtra("month", 10);
        BillBean bill = new BillBean(987654321L, 18.50, 2026, 10, 25, 1, 810321,
                "餐品", "", R.drawable.ic_money, 0, "12:30:00", "保留原备注", 0);
        try (ActivityScenario<CategoriesBillViewActivity> scenario = ActivityScenario.launch(intent)) {
            scenario.onActivity(activity -> activity.processDialog(bill));
            onView(withId(R.id.btn_edit)).perform(click());
            onView(withId(R.id.spinner_bill_category)).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                try {
                    Field dialog = CategoriesBillViewActivity.class.getDeclaredField("dialogView");
                    dialog.setAccessible(true);
                    android.widget.Spinner spinner = ((android.view.View) dialog.get(activity))
                            .findViewById(R.id.spinner_bill_category);
                    assertEquals(0, spinner.getSelectedItemPosition());
                    assertTrue(spinner.getSelectedItem().toString().contains("保持历史分类"));
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            screenshot("bill-category-edit");
            onView(withId(R.id.btn_cancel)).perform(click());
            onView(withId(R.id.tv_category_name)).check(matches(withText("支出-餐品")));
            assertNull(bill.getCategoryId());
            assertEquals(18.50, bill.getFare(), 0.001);
            assertEquals("12:30:00", bill.getTime());
            assertEquals("保留原备注", bill.getTitle());
        }
    }

    @Test public void mismatchedIdentityDoesNotRestorePrivateNoteThroughViewHierarchy() {
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                EditText note = activity.findViewById(R.id.et_food_ai_note);
                note.setText("private prior-account memo");
                Bundle state = new Bundle();
                InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(activity, state);
                state.putString("food_ai.identity", "different-account@different-server");
                try {
                    Method restore = FoodAiActivity.class.getDeclaredMethod("restoreDraft", Bundle.class);
                    restore.setAccessible(true);
                    restore.invoke(activity, state);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                InstrumentationRegistry.getInstrumentation().callActivityOnRestoreInstanceState(activity, state);
                assertEquals("", note.getText().toString());
                assertEquals(android.view.View.VISIBLE,
                        activity.findViewById(R.id.section_food_ai_error).getVisibility());
                assertTrue(((List<?>) field(activity, "items")).isEmpty());
            });
        }
    }

    @Test public void pendingSaveRecreationRequiresHistoryCheckWithoutRetry() {
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    Field saving = FoodAiActivity.class.getDeclaredField("saving");
                    saving.setAccessible(true);
                    saving.setBoolean(activity, true);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertEquals(Boolean.TRUE, field(activity, "saving"));
                assertEquals(android.view.View.VISIBLE,
                        activity.findViewById(R.id.section_food_ai_error).getVisibility());
                assertEquals(android.view.View.GONE,
                        activity.findViewById(R.id.btn_food_ai_retry).getVisibility());
                assertTrue(((TextView) activity.findViewById(R.id.tv_food_ai_error))
                        .getText().toString().contains("核对热量历史"));
            });
        }
    }

    @Test public void foodDraftSurvivesRecreationAndManualCaloriesRemainEditable() throws Exception {
        Intent intent = new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(),
                FoodAiActivity.class);
        intent.putExtra(FoodAiActivity.EXTRA_DATE, "2026-10-25");
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(intent)) {
            onView(withId(R.id.et_food_ai_note)).perform(replaceText("retained draft memo"), closeSoftKeyboard());
            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
                item.name = "草稿回归食物";
                item.grams = 100;
                item.rebase();
                FoodVisionModels.AnalysisResult result = new FoodVisionModels.AnalysisResult();
                result.source = "text";
                result.items.add(item);
                invokeResult(activity, result);
            });
            onView(withId(R.id.btn_food_ai_type_cook)).perform(click());
            onView(withId(R.id.tv_food_item_name)).perform(click());
            onView(withId(R.id.et_food_grams_kcal)).perform(replaceText("200"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).perform(click());
            editGrams("200");
            scenario.recreate();
            onView(withId(R.id.section_food_ai_confirm)).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem item = draftItem(activity);
                assertEquals(200d, item.grams, 0.001);
                assertEquals(400d, item.kcal, 0.001);
                assertEquals(100d, item.baseGrams, 0.001);
                assertEquals(200d, item.baseKcal, 0.001);
                assertEquals("cook", field(activity, "mealType"));
                assertEquals("2026-10-25", field(activity, "selectedDate"));
                assertEquals("retained draft memo", ((EditText) activity.findViewById(
                        R.id.et_food_ai_note)).getText().toString());
            });
            onView(withId(R.id.tv_food_item_name)).perform(click());
            onView(withId(R.id.et_food_grams_kcal)).check(matches(isDisplayed()));
            onView(withId(R.id.et_food_grams_kcal)).perform(replaceText("600"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).perform(click());
            editGrams("100");
            scenario.recreate();
            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem item = draftItem(activity);
                assertEquals(300d, item.kcal, 0.001);
                assertEquals(200d, item.baseGrams, 0.001);
                assertEquals(600d, item.baseKcal, 0.001);
                assertEquals(android.view.View.GONE, activity.findViewById(
                        R.id.tv_food_ai_macros).getVisibility());
            });
            screenshot("food-restored");
        }
    }

    @Test public void liquidVirtualNodesDispatchNavigationAndEditingActions() throws Exception {
        try (ActivityScenario<LiquidGlassDemoActivity> scenario =
                     ActivityScenario.launch(LiquidGlassDemoActivity.class)) {
            LiquidBottomBar[] bar = new LiquidBottomBar[1];
            String[] selected = new String[1];
            int[] empty = {-1};
            int[] coreClicks = {0};
            String[][] edits = new String[1][];
            boolean[] finishedChanged = {false};
            scenario.onActivity(activity -> {
                FrameLayout root = new FrameLayout(activity);
                root.setBackgroundColor(Color.rgb(245, 247, 250));
                bar[0] = new LiquidBottomBar(activity);
                bar[0].setSlots(new String[]{"bills", null, "todo", "profile"},
                        new String[]{"记账", null, "待办", "我的"},
                        new int[]{R.drawable.ic_money, 0, R.drawable.ic_todo, R.drawable.ic_profile});
                bar[0].setSelectedFeature("bills");
                bar[0].setListener(new LiquidBottomBar.Listener() {
                    @Override public void onTabSelected(String featureId, int slot) {
                        selected[0] = featureId;
                        bar[0].setSelectedFeature(featureId);
                    }
                    @Override public void onCoreClick() { coreClicks[0]++; }
                    @Override public void onEmptySlotClick(int slot) { empty[0] = slot; }
                    @Override public void onSlotsEdited(String[] featureIds) { edits[0] = featureIds.clone(); }
                    @Override public void onEditModeFinished(boolean changed) { finishedChanged[0] = changed; }
                });
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2);
                params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                params.bottomMargin = Math.round(30 * activity.getResources().getDisplayMetrics().density);
                root.addView(bar[0], params);
                activity.setContentView(root);
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            android.os.SystemClock.sleep(350);
            scenario.onActivity(activity -> {
                AccessibilityNodeProvider provider = bar[0].getAccessibilityNodeProvider();
                assertNotNull(provider);
                for (int id = 0; id < 5; id++) {
                    AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(id);
                    assertNotNull(node);
                    assertNotNull(node.getContentDescription());
                    Rect bounds = new Rect();
                    node.getBoundsInParent(bounds);
                    assertFalse("Every virtual button needs a nonempty hit target", bounds.isEmpty());
                    assertTrue(node.isClickable());
                }
                assertTrue(provider.createAccessibilityNodeInfo(0).isSelected());
                assertTrue(provider.performAction(2, AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals("todo", selected[0]);
                assertTrue(provider.createAccessibilityNodeInfo(2).isSelected());
                assertTrue(provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals(1, empty[0]);
                assertTrue(provider.performAction(4, AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals(1, coreClicks[0]);
                assertTrue(provider.performAction(4, AccessibilityNodeInfo.ACTION_LONG_CLICK, null));
                assertTrue(bar[0].isEditing());
                assertTrue(provider.performAction(2, LiquidBottomBar.ACCESSIBILITY_ACTION_MOVE_LEFT, null));
                assertNotNull(edits[0]);
                assertEquals("todo", edits[0][1]);
                assertNull(edits[0][2]);
                assertTrue(provider.performAction(1, LiquidBottomBar.ACCESSIBILITY_ACTION_REMOVE_SLOT, null));
                assertNull(edits[0][1]);
                assertTrue(provider.performAction(4, AccessibilityNodeInfo.ACTION_CLICK, null));
                assertFalse(bar[0].isEditing());
                assertTrue(finishedChanged[0]);
            });
            screenshot("liquid-accessibility");
        }
    }

    private void editGrams(String grams) {
        onView(withId(R.id.tv_food_item_name)).perform(click());
        onView(withId(R.id.et_food_grams)).perform(replaceText(grams), closeSoftKeyboard());
        onView(withId(R.id.btn_food_grams_confirm)).perform(click());
    }

    private void invokeResult(FoodAiActivity activity, FoodVisionModels.AnalysisResult result) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("applyResult", FoodVisionModels.AnalysisResult.class);
            method.setAccessible(true);
            method.invoke(activity, result);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private Object field(FoodAiActivity activity, String name) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(activity);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @SuppressWarnings("unchecked") private FoodVisionModels.AnalysisItem draftItem(FoodAiActivity activity) {
        return ((List<FoodVisionModels.AnalysisItem>) field(activity, "items")).get(0);
    }

    private void screenshot(String name) throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        android.os.SystemClock.sleep(350);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir(null), "continuation-acceptance");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
