package com.example.couplecredit;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.widget.FoodAnnotationView;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.action.ViewActions.swipeDown;
import static androidx.test.espresso.action.ViewActions.swipeUp;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Real local VLM/ONNX products pushed by the documented fixture command; no record POST is sent. */
@RunWith(AndroidJUnit4.class)
public class FoodVisualAcceptanceTest {
    private static final String LOCAL_BASE = "http://10.0.2.2:8765";
    private static final String API_PREFS = "api_config";
    private static final String CUSTOM_BASE_KEY = "custom_base_url";
    private final Gson gson = new Gson();
    private boolean previousCustomBaseExisted;
    private String previousBase;
    private FoodAiActivity currentActivity;

    @Before public void useLoopbackFixtureServer() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences preferences = context.getSharedPreferences(API_PREFS, Context.MODE_PRIVATE);
        // Preserve the raw key existence and string. A resolved default is not an original custom URL.
        previousCustomBaseExisted = preferences.contains(CUSTOM_BASE_KEY);
        previousBase = previousCustomBaseExisted ? preferences.getString(CUSTOM_BASE_KEY, null) : null;
        ApiConfigManager.setCustomBaseUrl(context, LOCAL_BASE);
    }

    @After public void restoreConfiguration() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences preferences = context.getSharedPreferences(API_PREFS, Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor editor = preferences.edit();
        if (previousCustomBaseExisted) editor.putString(CUSTOM_BASE_KEY, previousBase);
        else editor.remove(CUSTOM_BASE_KEY);
        try {
            assertTrue("Must synchronously restore the original raw API preference", editor.commit());
        } finally {
            if (currentActivity != null && !currentActivity.isDestroyed()) {
                currentActivity.runOnUiThread(() -> currentActivity.setRequestedOrientation(
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            }
        }
    }

    @Test public void realMaskLabelsEditRotateAndDeleteStayOnStableIds() throws Exception {
        FoodVisionModels.AnalysisResult fixture = readFixture("chicken");
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> invokeResult(activity, fixture));
            waitForCutouts(scenario, 2);
            scenario.onActivity(activity -> {
                FoodAnnotationView view = activity.findViewById(R.id.food_ai_annotation);
                AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
                assertNotNull(provider);
                assertTrue(provider.createAccessibilityNodeInfo(0).getContentDescription().toString().contains("鸡翅"));
                assertTrue(provider.createAccessibilityNodeInfo(1).getContentDescription().toString().contains("米饭"));
            });
            screenshot("food-visual-ready");

            String riceId = fixture.items.get(1).itemId;
            String chickenId = fixture.items.get(0).itemId;
            double riceBaseKcal = fixture.items.get(1).baseKcal;
            scenario.onActivity(activity -> {
                FoodAnnotationView view = activity.findViewById(R.id.food_ai_annotation);
                assertTrue(view.getAccessibilityNodeProvider().performAction(
                        1, AccessibilityNodeInfo.ACTION_CLICK, null));
            });
            onView(withId(R.id.et_food_grams_name)).inRoot(isDialog())
                    .perform(replaceText("糙米饭"), closeSoftKeyboard());
            onView(withId(R.id.et_food_grams)).inRoot(isDialog())
                    .perform(replaceText("400"), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).inRoot(isDialog()).perform(click());
            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem rice = items(activity).get(1);
                assertEquals(riceId, rice.itemId);
                assertEquals("糙米饭", rice.label());
                assertEquals(Math.round(riceBaseKcal * 2), Math.round(rice.kcal));
                assertEquals("ready", rice.visual.status);
                assertTrue(activity.findViewById(R.id.food_ai_annotation).getAccessibilityNodeProvider()
                        .createAccessibilityNodeInfo(1).getContentDescription().toString().contains("糙米饭"));
            });
            screenshot("food-visual-edited");

            scenario.onActivity(activity -> {
                currentActivity = activity;
                activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            android.os.SystemClock.sleep(500);
            waitForCutouts(scenario, 2);
            scenario.onActivity(activity -> {
                assertEquals(fixture.items.size(), items(activity).size());
                assertEquals(riceId, items(activity).get(1).itemId);
                assertEquals("糙米饭", items(activity).get(1).label());
                assertEquals("ready", items(activity).get(1).visual.status);
            });
            screenshot("food-visual-rotated");
            scenario.onActivity(activity -> activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            android.os.SystemClock.sleep(400);

            onView(withId(R.id.section_food_ai_confirm)).perform(swipeUp());
            onView(withTagValue(is("remove:" + riceId))).perform(click());
            scenario.onActivity(activity -> {
                assertEquals(fixture.items.size() - 1, items(activity).size());
                assertEquals(chickenId, items(activity).get(0).itemId);
                assertEquals(1, locatedItems(activity).size());
                assertEquals(chickenId, locatedItems(activity).get(0).itemId);
            });
            onView(withId(R.id.section_food_ai_confirm)).perform(swipeDown());
            screenshot("food-visual-after-delete");
        }
    }

    @Test public void missingBoxesKeepOriginalAndManualAnchorShowsUnknownCalories() throws Exception {
        FoodVisionModels.AnalysisResult fixture = readFixture("breakfast");
        fixture.items.get(0).kcal = null;
        fixture.items.get(0).baseKcal = null;
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> invokeResult(activity, fixture));
            waitForCutouts(scenario, 0);
            scenario.onActivity(activity -> {
                assertTrue(locatedItems(activity).isEmpty());
                String status = ((android.widget.TextView) activity.findViewById(R.id.tv_food_ai_visual_status))
                        .getText().toString();
                assertTrue(status.contains("未生成可靠像素标注"));
                assertTrue(status.contains("不影响记录"));
            });
            screenshot("food-visual-degraded");

            onView(withId(R.id.btn_food_ai_locate)).perform(scrollTo(), click());
            onView(withText("煎蛋")).inRoot(isDialog()).perform(click());
            onView(withId(R.id.food_ai_annotation)).perform(scrollTo(), click());
            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem egg = items(activity).get(0);
                assertEquals("manual", egg.visual.status);
                assertTrue(egg.visual.hasLocation());
                assertNull(egg.kcal);
                String description = activity.findViewById(R.id.food_ai_annotation).getAccessibilityNodeProvider()
                        .createAccessibilityNodeInfo(0).getContentDescription().toString();
                assertTrue(description.contains("人工定位"));
                assertTrue(description.contains("热量待补"));
            });
            screenshot("food-visual-manual");
        }
    }

    private FoodVisionModels.AnalysisResult readFixture(String name) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file = new File(context.getExternalFilesDir(null), "food-visual-fixture/" + name + "/result.json");
        assertTrue("Missing real fixture; run the documented adb push command: " + file, file.isFile());
        JsonObject root;
        try (FileReader reader = new FileReader(file)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        }
        assertEquals("real-local-vlm-and-onnx", root.get("evidenceKind").getAsString());
        FoodVisionModels.AnalysisResult result = new FoodVisionModels.AnalysisResult();
        result.source = "image";
        result.degraded = false;
        result.imageUrl = "/uploads/" + name + "-original.jpg";
        result.visual = gson.fromJson(root.get("visual"), FoodVisionModels.VisualSummary.class);
        result.items = gson.fromJson(root.get("items"),
                new TypeToken<ArrayList<FoodVisionModels.AnalysisItem>>() { }.getType());
        assertNotNull(result.items);
        assertFalse(result.items.isEmpty());
        for (FoodVisionModels.AnalysisItem item : result.items) {
            item.ensureItemId();
            item.rebase();
        }
        return result;
    }

    private void waitForCutouts(ActivityScenario<FoodAiActivity> scenario, int expected) throws Exception {
        AtomicBoolean baseReady = new AtomicBoolean();
        long deadline = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                try {
                    FoodAnnotationView view = activity.findViewById(R.id.food_ai_annotation);
                    Field base = FoodAnnotationView.class.getDeclaredField("baseBitmap");
                    base.setAccessible(true);
                    Field cutouts = FoodAnnotationView.class.getDeclaredField("cutouts");
                    cutouts.setAccessible(true);
                    baseReady.set(base.get(view) != null && ((Map<?, ?>) cutouts.get(view)).size() >= expected);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
            if (baseReady.get()) return;
            android.os.SystemClock.sleep(150);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
        fail("Timed out waiting for original and " + expected + " real RGBA cutouts");
    }

    private static void invokeResult(FoodAiActivity activity, FoodVisionModels.AnalysisResult result) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("applyResult", FoodVisionModels.AnalysisResult.class);
            method.setAccessible(true);
            method.invoke(activity, result);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked") private static List<FoodVisionModels.AnalysisItem> items(Activity activity) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField("items");
            field.setAccessible(true);
            return (List<FoodVisionModels.AnalysisItem>) field.get(activity);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked") private static List<FoodVisionModels.AnalysisItem> locatedItems(Activity activity) {
        try {
            FoodAnnotationView view = activity.findViewById(R.id.food_ai_annotation);
            Field field = FoodAnnotationView.class.getDeclaredField("locatedItems");
            field.setAccessible(true);
            return (List<FoodVisionModels.AnalysisItem>) field.get(view);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void screenshot(String name) throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        android.os.SystemClock.sleep(300);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir(null), "food-visual-acceptance");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }
}
