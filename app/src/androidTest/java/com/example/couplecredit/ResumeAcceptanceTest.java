package com.example.couplecredit;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.activity.LiquidGlassDemoActivity;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.widget.liquid.LiquidBottomBar;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.*;

/** Local device regression with synthetic drafts; never sends a record to the API. */
@RunWith(AndroidJUnit4.class)
public class ResumeAcceptanceTest {
    private final android.app.Instrumentation instrumentation =
            InstrumentationRegistry.getInstrumentation();

    private <T extends Activity> T launch(Class<T> type) {
        Intent intent = new Intent(instrumentation.getTargetContext(), type);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return type.cast(instrumentation.startActivitySync(intent));
    }

    private FoodVisionModels.AnalysisItem injectUnknown(FoodAiActivity activity) {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        item.name = "测试食物";
        item.grams = 100;
        item.kcal = null;
        item.rebase();
        FoodVisionModels.AnalysisResult result = new FoodVisionModels.AnalysisResult();
        result.source = "text";
        result.items.add(item);
        instrumentation.runOnMainSync(() -> {
            try {
                Method apply = FoodAiActivity.class.getDeclaredMethod("applyResult",
                        FoodVisionModels.AnalysisResult.class);
                apply.setAccessible(true);
                apply.invoke(activity, result);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        instrumentation.waitForIdleSync();
        return item;
    }

    @Test public void missingCaloriesRequireValidInputThenRescaleFromManualAnchor() throws Exception {
        FoodAiActivity activity = launch(FoodAiActivity.class);
        try {
            FoodVisionModels.AnalysisItem item = injectUnknown(activity);
            assertMissingCaloriesBlockSave(activity);
            onView(withId(R.id.tv_food_item_name)).perform(click());
            onView(withId(R.id.et_food_grams_kcal)).check(matches(isDisplayed()));
            onView(withId(R.id.et_food_grams_kcal)).perform(replaceText("20001"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).perform(click());
            onView(withId(R.id.et_food_grams_kcal)).check(matches(isDisplayed()));
            assertNull(item.kcal);
            android.os.SystemClock.sleep(3200); // Wait for the validation toast before visual capture.
            screenshot("food-manual-dialog");
            onView(withId(R.id.et_food_grams_kcal)).perform(replaceText("200"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).perform(click());
            onView(withId(R.id.btn_food_ai_save)).check(matches(isEnabled()));
            assertEquals(200d, item.kcal, 0.001);
            editGrams("200");
            assertEquals(400d, item.kcal, 0.001);
            editGrams("150");
            assertEquals(300d, item.kcal, 0.001);
            assertEquals(100d, item.baseGrams, 0.001);
            instrumentation.runOnMainSync(() -> assertEquals(android.view.View.GONE,
                    activity.findViewById(R.id.tv_food_ai_macros).getVisibility()));
            screenshot("food-manual-confirm");
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test public void cancelPreservesUnknownAndExplicitZeroBecomesSaveable() throws Exception {
        FoodAiActivity activity = launch(FoodAiActivity.class);
        try {
            FoodVisionModels.AnalysisItem item = injectUnknown(activity);
            onView(withId(R.id.tv_food_item_name)).perform(click());
            onView(withId(R.id.et_food_grams_kcal)).perform(replaceText("200"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_cancel)).perform(click());
            assertNull(item.kcal);
            assertMissingCaloriesBlockSave(activity);
            onView(withId(R.id.tv_food_item_name)).perform(click());
            onView(withId(R.id.et_food_grams_kcal)).perform(replaceText("0"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).perform(click());
            assertEquals(0d, item.kcal, 0.001);
            onView(withId(R.id.btn_food_ai_save)).check(matches(isEnabled()));
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private void editGrams(String grams) {
        onView(withId(R.id.tv_food_item_name)).perform(click());
        onView(withId(R.id.et_food_grams)).perform(replaceText(grams), closeSoftKeyboard());
        onView(withId(R.id.btn_food_grams_confirm)).perform(click());
    }

    private void assertMissingCaloriesBlockSave(FoodAiActivity activity) throws Exception {
        onView(withId(R.id.btn_food_ai_save)).perform(click());
        onView(withId(R.id.section_food_ai_confirm)).check(matches(isDisplayed()));
        java.lang.reflect.Field saving = FoodAiActivity.class.getDeclaredField("saving");
        saving.setAccessible(true);
        assertFalse("Invalid draft must be rejected before the record request starts",
                saving.getBoolean(activity));
    }

    @Test public void liquidBarRendersRestEditAndExpandedOnDevice() throws Exception {
        LiquidGlassDemoActivity activity = launch(LiquidGlassDemoActivity.class);
        LiquidBottomBar[] bar = new LiquidBottomBar[1];
        try {
            instrumentation.runOnMainSync(() -> {
                FrameLayout root = new FrameLayout(activity);
                root.setBackgroundColor(Color.rgb(245, 247, 250));
                TextView title = new TextView(activity);
                title.setText("底栏设备回归 · 合成场景");
                title.setTextSize(22);
                title.setGravity(Gravity.CENTER);
                root.addView(title, new FrameLayout.LayoutParams(-1, -1));
                bar[0] = new LiquidBottomBar(activity);
                bar[0].setSlots(new String[]{"bills", "inventory", "todo", "profile"},
                        new String[]{"记账", "物资", "待办", "我的"},
                        new int[]{R.drawable.ic_money, R.drawable.ic_inventory,
                                R.drawable.ic_todo, R.drawable.ic_profile});
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2);
                params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                params.bottomMargin = dp(activity, 30);
                params.leftMargin = params.rightMargin = dp(activity, 16);
                root.addView(bar[0], params);
                activity.setContentView(root);
            });
            instrumentation.waitForIdleSync();
            assertFalse(bar[0].isEditing());
            screenshot("liquid-rest");
            instrumentation.runOnMainSync(() -> bar[0].setEditing(true));
            android.os.SystemClock.sleep(700);
            assertTrue(bar[0].isEditing());
            screenshot("liquid-edit");
            instrumentation.runOnMainSync(() -> {
                assertTrue(bar[0].handleBackPressed());
                bar[0].setCoreExpanded(true);
            });
            android.os.SystemClock.sleep(700);
            assertFalse(bar[0].isEditing());
            screenshot("liquid-expanded");
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void screenshot(String name) throws Exception {
        instrumentation.waitForIdleSync();
        // Main-thread idle can precede the compositor's first frame after setContentView.
        android.os.SystemClock.sleep(350);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "resume-acceptance");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }
}
