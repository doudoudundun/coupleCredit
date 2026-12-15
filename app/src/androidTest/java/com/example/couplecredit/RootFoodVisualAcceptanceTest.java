package com.example.couplecredit;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoMatchingRootException;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.activity.CalorieActivity;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.FoodAnnotationLayout;
import com.example.couplecredit.widget.FoodAnnotationView;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/** Independent local-fixture acceptance; never calls analyze/record or writes a meal record. */
@RunWith(AndroidJUnit4.class)
public class RootFoodVisualAcceptanceTest {
    private static final String ARG_IMAGE = "food_visual_image";
    private static final String ARG_RESULT = "food_visual_result";
    private static final String ARG_VISUAL_BASE = "food_visual_base";
    private static final String ARG_LIVE_ANALYZE_BASE = "food_visual_live_base";

    /** Uses the actual locally generated photo and VLM+ONNX JSON passed by adb instrumentation args. */
    @Test public void realLocalFixtureLoadsAndAnnotationEditsStayBoundToItemId() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        String imagePath = args.getString(ARG_IMAGE);
        String resultPath = args.getString(ARG_RESULT);
        Assume.assumeTrue("Pass local prepared photo/result paths with instrumentation arguments",
                imagePath != null && resultPath != null);

        Bitmap image = BitmapFactory.decodeFile(imagePath);
        assertNotNull("Local prepared source photo must be readable on the emulator", image);
        FoodVisionModels.AnalysisResult result = readResult(resultPath);
        assertNotNull(result);
        assertNotNull(result.items);
        assertFalse("Fixture must contain real model food results", result.items.isEmpty());
        for (FoodVisionModels.AnalysisItem fixtureItem : result.items) {
            if (fixtureItem != null) {
                fixtureItem.ensureItemId();
                fixtureItem.rebase(); // Local JSON omits transient scaling anchors by design.
            }
        }
        result.imageUrl = null; // Keep the test fully local; inject the decoded bitmap directly.
        FoodVisionModels.AnalysisItem target = firstReadyPriced(result.items);
        assertNotNull("Fixture must contain a ready mask with a known calorie value", target);
        Bitmap cutout = BitmapFactory.decodeFile(localCutoutPath(resultPath, target));
        assertNotNull("The result's real alpha PNG must be readable on the emulator", cutout);
        String stableId = target.ensureItemId();
        FoodVisionModels.VisualInfo beforeVisual = target.visual.copy();
        double beforeKcal = target.kcal;
        double beforeGrams = target.grams;
        assertTrue("Expected fixture photo to be a real local image", image.getWidth() >= 16 && image.getHeight() >= 16);

        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                invokeResult(activity, result);
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                annotation.setVisibility(View.VISIBLE);
                annotation.setBaseBitmap(image);
                annotation.setCutoutBitmap(stableId, target.visual.cutoutUrl, cutout);
                assertTrue("Real cutout bitmap should be attached by stable item ID",
                        hasCutoutBitmap(annotation, stableId));
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            capture("real-local-food-annotation");

            // Exercise the real image-area touch path using this food's real mask anchor.
            scenario.onActivity(activity -> {
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                FoodAnnotationLayout.Result layout = (FoodAnnotationLayout.Result) field(annotation, "layout");
                assertNotNull("The measured photo layout is needed to map the real anchor", layout);
                FoodAnnotationLayout.Point tap = FoodAnnotationLayout.toPhotoPoint(layout.photo,
                        target.visual.anchor.x, target.visual.anchor.y);
                long downTime = SystemClock.uptimeMillis();
                MotionEvent down = MotionEvent.obtain(downTime, downTime,
                        MotionEvent.ACTION_DOWN, tap.x, tap.y, 0);
                MotionEvent up = MotionEvent.obtain(downTime, downTime + 1,
                        MotionEvent.ACTION_UP, tap.x, tap.y, 0);
                try {
                    assertTrue("The annotation view must accept the food-anchor touch",
                            annotation.dispatchTouchEvent(down));
                    assertTrue("The image-area tap must be handled", annotation.dispatchTouchEvent(up));
                } finally {
                    down.recycle();
                    up.recycle();
                }
                assertEquals("The touch anchor must select the food with its stable itemId",
                        stableId, field(activity, "selectedItemId"));
            });
            onView(withId(R.id.et_food_grams_name)).inRoot(isDialog())
                    .check(matches(withText(target.label())));
            onView(withId(R.id.btn_food_grams_cancel)).inRoot(isDialog()).perform(
                    androidx.test.espresso.action.ViewActions.click());
            waitForEditorDialog(false);

            // Confirm that the separate accessibility action still opens the same food editor.
            scenario.onActivity(activity -> {
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                AccessibilityNodeProvider provider = annotation.getAccessibilityNodeProvider();
                assertNotNull("Annotation needs accessible virtual targets", provider);
                AccessibilityNodeInfo found = null;
                int foundId = -1;
                for (int index = 0; index < result.items.size(); index++) {
                    AccessibilityNodeInfo candidate = provider.createAccessibilityNodeInfo(index);
                    if (candidate != null && candidate.getContentDescription() != null
                            && candidate.getContentDescription().toString().startsWith(target.label())) {
                        found = candidate;
                        foundId = index;
                        break;
                    }
                }
                assertNotNull("Real model item must be exposed as an annotation target", found);
                assertTrue(found.isClickable());
                assertTrue("Virtual annotation click should enter editing", provider.performAction(
                        foundId, AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals("Accessibility activation must preserve the same stable itemId",
                        stableId, field(activity, "selectedItemId"));
            });
            waitForEditorDialog(true);

            onView(withId(R.id.et_food_grams_name)).inRoot(isDialog()).check(matches(isDisplayed()))
                    .check(matches(withText(target.label())));
            onView(withId(R.id.et_food_grams_name)).inRoot(isDialog()).perform(replaceText("验收改名"));
            onView(withId(R.id.et_food_grams)).inRoot(isDialog()).perform(replaceText(
                    Long.toString(Math.round(beforeGrams * 2))), closeSoftKeyboard());
            onView(withId(R.id.btn_food_grams_confirm)).inRoot(isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());

            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem edited = findItem(activity, stableId);
                assertNotNull("Editing must not detach the food from its stable ID", edited);
                assertEquals("验收改名", edited.label());
                assertEquals("Renaming/resizing must retain that food's real mask", beforeVisual.status, edited.visual.status);
                assertEquals(beforeVisual.cutoutUrl, edited.visual.cutoutUrl);
                assertEquals(beforeVisual.anchor.x, edited.visual.anchor.x, 0.00001);
                assertEquals("Resizing should update the arrow kcal label from the edited item",
                        Math.round(beforeKcal * 2), Math.round(edited.kcal));
                assertTrue("The renamed food should remain visually located",
                        edited.visual.hasLocation());
                boolean updatedAnnotationFound = false;
                AccessibilityNodeProvider provider = annotationProvider(activity);
                for (int index = 0; index < result.items.size(); index++) {
                    AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(index);
                    if (node != null && node.getContentDescription() != null
                            && node.getContentDescription().toString().startsWith("验收改名")
                            && node.getContentDescription().toString().contains(
                                    FoodVisionModels.formatNumber(edited.kcal) + "千卡")) {
                        updatedAnnotationFound = true;
                    }
                }
                assertTrue("The annotation label must immediately reflect edited name and kcal",
                        updatedAnnotationFound);

                int position = findPosition(activity, stableId);
                assertTrue(position >= 0);
                activity.onRemove(position);
                assertNull("Deleting a food must remove its visual annotation too", findItem(activity, stableId));
                assertFalse("Deleting the food must release its cutout from the annotation view",
                        hasCutoutBitmap((FoodAnnotationView) activity.findViewById(R.id.food_ai_annotation), stableId));
                assertFalse("Deleted labels must disappear from annotation accessibility nodes",
                        hasAccessibleLabel(activity, "验收改名"));
            });
        } finally {
            image.recycle();
            cutout.recycle();
        }
    }

    /** Complete Android image-preprocess -> multipart -> local VLM/ONNX -> decoded result -> Glide path. */
    @Test public void realLocalImageAnalyzeUsesAndroidClientAndRendersMasks() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Bundle args = InstrumentationRegistry.getArguments();
        String imagePath = args.getString(ARG_IMAGE);
        String liveBase = args.getString(ARG_LIVE_ANALYZE_BASE);
        Assume.assumeTrue("Pass a prepared on-device breakfast image and loopback analyze base",
                imagePath != null && liveBase != null
                        && liveBase.matches("http://10\\.0\\.2\\.2:[0-9]+/?"));
        File imageFile = new File(imagePath);
        Assume.assumeTrue("The prepared breakfast image must exist on the device", imageFile.isFile());
        Assume.assumeTrue("Image analysis requires the signed-in fixture account",
                UserInfoManager.getCurrentUserId(context) > 0);

        SharedPreferences apiPrefs = context.getSharedPreferences("api_config", Context.MODE_PRIVATE);
        boolean hadCustomBase = apiPrefs.contains("custom_base_url");
        String previousCustomBase = apiPrefs.getString("custom_base_url", null);
        String normalizedBase = liveBase.endsWith("/")
                ? liveBase.substring(0, liveBase.length() - 1) : liveBase;
        List<FoodVisionModels.AnalysisItem> readyTargets = new ArrayList<>();
        String[] latestState = {"not started"};
        String[] latestError = {""};
        String[] latestVisualStatus = {""};
        long deadline = SystemClock.uptimeMillis() + 115_000;
        try {
            assertTrue("The temporary analyze base must be installed before launching the activity",
                    apiPrefs.edit().putString("custom_base_url", normalizedBase).commit());
            try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
                scenario.onActivity(activity -> {
                    try {
                        Method method = FoodAiActivity.class.getDeclaredMethod("startRecognizeImage", Uri.class);
                        method.setAccessible(true);
                        method.invoke(activity, Uri.fromFile(imageFile));
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError("Could not invoke the real image recognition entry point", e);
                    }
                });

                boolean confirmed = false;
                boolean errored = false;
                while (SystemClock.uptimeMillis() < deadline && !confirmed && !errored) {
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    boolean[] terminal = {false, false};
                    scenario.onActivity(activity -> {
                        boolean errorVisible = activity.findViewById(R.id.section_food_ai_error).getVisibility()
                                == View.VISIBLE;
                        boolean confirmVisible = activity.findViewById(R.id.section_food_ai_confirm).getVisibility()
                                == View.VISIBLE;
                        if (errorVisible) {
                            terminal[0] = true;
                            latestState[0] = "error";
                            latestError[0] = ((android.widget.TextView) activity.findViewById(
                                    R.id.tv_food_ai_error)).getText().toString();
                        } else if (confirmVisible) {
                            terminal[1] = true;
                            latestState[0] = "confirm";
                        } else {
                            latestState[0] = String.valueOf(field(activity, "screenState"));
                        }
                    });
                    errored = terminal[0];
                    confirmed = terminal[1];
                    if (!confirmed && !errored) SystemClock.sleep(250);
                }
                if (errored) {
                    fail("Real local analyze returned an Activity error: " + latestError[0]);
                }
                assertTrue("Real image analysis did not reach confirmation within 115 seconds; state="
                        + latestState[0] + "; tvError=" + latestError[0], confirmed);

                scenario.onActivity(activity -> {
                    List<FoodVisionModels.AnalysisItem> items = list(activity);
                    assertNotNull(items);
                    assertFalse("The live local response must contain decoded foods", items.isEmpty());
                    Set<String> itemIds = new HashSet<>();
                    int readyCount = 0;
                    readyTargets.clear();
                    for (FoodVisionModels.AnalysisItem item : items) {
                        assertNotNull("Every server item needs a stable item ID", item.itemId);
                        assertTrue("Every server item ID must be unique", itemIds.add(item.itemId));
                        assertTrue("Stable item IDs must be 16 lowercase hex characters",
                                item.itemId.matches("[a-f0-9]{16}"));
                        assertNotNull("Every response item must retain its visual state", item.visual);
                        if (item.visual.isReady()) {
                            readyCount++;
                            assertNotNull("Ready mask needs its corresponding cutout URL", item.visual.cutoutUrl);
                            assertTrue("Cutout URLs must stay on the controlled uploads path",
                                    item.visual.cutoutUrl.matches("/uploads/mealv_[a-f0-9]{16}_"
                                            + item.itemId + "\\.png"));
                            if (readyTargets.size() < 2) readyTargets.add(item);
                        }
                    }
                    assertTrue("The live image response must segment at least two actual foods", readyCount >= 2);
                    assertEquals(2, readyTargets.size());
                    Object visualSummary = field(activity, "visualSummary");
                    assertNotNull("The response visual summary must be parsed", visualSummary);
                    String imageUrl = (String) field(activity, "imageUrl");
                    assertNotNull("The analysis response must return its prepared original image URL", imageUrl);
                    assertTrue("The original image URL must stay within /uploads", imageUrl.startsWith("/uploads/"));
                    assertFalse(imageUrl.contains("..") || imageUrl.contains("?"));
                    latestVisualStatus[0] = String.valueOf(field(visualSummary, "status"));
                });

                boolean rendered = false;
                while (SystemClock.uptimeMillis() < deadline && !rendered) {
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    boolean[] ready = {false};
                    scenario.onActivity(activity -> {
                        FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                        if (annotation.getVisibility() != View.VISIBLE || annotation.getWidth() <= 0
                                || annotation.getHeight() <= 0 || field(annotation, "layout") == null) return;
                        Bitmap photo = (Bitmap) field(annotation, "baseBitmap");
                        if (photo == null || photo.isRecycled()) return;
                        Map<?, ?> cutouts = (Map<?, ?>) field(annotation, "cutouts");
                        for (FoodVisionModels.AnalysisItem item : readyTargets) {
                            Object cutoutRef = cutouts.get(item.itemId);
                            if (cutoutRef == null) return;
                            Bitmap cutout = (Bitmap) field(cutoutRef, "bitmap");
                            if (cutout == null || cutout.isRecycled() || !cutout.hasAlpha()
                                    || cutout.getWidth() != photo.getWidth()
                                    || cutout.getHeight() != photo.getHeight()) return;
                        }
                        AccessibilityNodeProvider provider = annotation.getAccessibilityNodeProvider();
                        if (provider == null) return;
                        List<?> located = (List<?>) field(annotation, "locatedItems");
                        boolean allAccessible = true;
                        for (FoodVisionModels.AnalysisItem item : readyTargets) {
                            boolean accessible = false;
                            for (int index = 0; index < located.size(); index++) {
                                AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(index);
                                if (node == null || node.getContentDescription() == null) continue;
                                String description = node.getContentDescription().toString();
                                String expectedKcal = item.hasKcal()
                                        ? FoodVisionModels.formatNumber(item.kcal) + "千卡" : "热量待补";
                                if (description.contains(item.label()) && description.contains(expectedKcal)) {
                                    accessible = true;
                                }
                            }
                            if (!accessible) { allAccessible = false; break; }
                        }
                        if (allAccessible) ready[0] = true;
                        else latestVisualStatus[0] = "pixels loaded; accessible labels still pending";
                    });
                    rendered = ready[0];
                    if (!rendered) SystemClock.sleep(250);
                }
                assertTrue("API analysis succeeded, but the original photo/cutouts/a11y labels did not load; "
                        + "visual=" + latestVisualStatus[0] + "; tvError=" + latestError[0], rendered);
                capture("live-android-analyze-food-visual");
            }
        } finally {
            SharedPreferences.Editor restore = apiPrefs.edit();
            if (hadCustomBase) restore.putString("custom_base_url", previousCustomBase);
            else restore.remove("custom_base_url");
            assertTrue("The original custom API base preference must be restored exactly", restore.commit());
        }
    }

    @Test public void visualGeometrySurvivesRecreationAndUnknownCaloriesStayUnknown() throws Exception {
        FoodVisionModels.AnalysisResult result = new FoodVisionModels.AnalysisResult();
        result.source = "image";
        result.visual = new FoodVisionModels.VisualSummary();
        result.visual.status = "partial";
        result.visual.reason = "TEST_LOCAL_ONLY";

        FoodVisionModels.AnalysisItem manual = new FoodVisionModels.AnalysisItem();
        manual.itemId = "1111111111111111";
        manual.name = "手动定位食物";
        manual.grams = 100;
        manual.kcal = null;
        manual.visual = FoodVisionModels.VisualInfo.manual(0.4f, 0.6f);
        manual.rebase();
        result.items.add(manual);

        FoodVisionModels.AnalysisItem unavailable = new FoodVisionModels.AnalysisItem();
        unavailable.itemId = "2222222222222222";
        unavailable.name = "未定位食物";
        unavailable.grams = 100;
        unavailable.kcal = 0d;
        unavailable.visual = new FoodVisionModels.VisualInfo();
        unavailable.visual.status = "unavailable";
        unavailable.visual.reason = "BOX_MISSING_OR_INVALID";
        unavailable.rebase();
        result.items.add(unavailable);

        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                invokeResult(activity, result);
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                annotation.setVisibility(View.VISIBLE);
                annotation.setBaseBitmap(testBitmap());
                setField(activity, "imageUrl", "/uploads/local-fixture.jpg");
                invokeNoArgs(activity, "updateVisualStatus");
            });
            waitForAnnotationLayout(scenario);
            scenario.onActivity(activity -> {
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                assertTrue("The local annotation frame must be laid out before querying virtual-node bounds",
                        annotation.getWidth() > 0 && annotation.getHeight() > 0);
                AccessibilityNodeProvider provider = annotation.getAccessibilityNodeProvider();
                assertNotNull(provider);
                AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(0);
                assertNotNull(node);
                assertTrue(node.getContentDescription().toString().contains("热量待补"));
                assertTrue(node.getContentDescription().toString().contains("人工定位"));
                assertFalse("Unknown calories must not be rendered as zero", node.getContentDescription()
                        .toString().contains("0千卡"));
                android.widget.TextView visualStatus = activity.findViewById(R.id.tv_food_ai_visual_status);
                assertEquals("Unlocated foods need a readable visual state", View.VISIBLE,
                        visualStatus.getVisibility());
                String statusText = visualStatus.getText().toString().trim();
                assertFalse("The visual state cannot be blank", statusText.isEmpty());
                assertTrue("The visual state should describe missing positions",
                        statusText.contains("位置") || statusText.contains("定位") || statusText.contains("标注"));
                assertEquals("Users need a visible way to place the unlocated food",
                        View.VISIBLE, activity.findViewById(R.id.btn_food_ai_locate).getVisibility());
                List<?> located = (List<?>) field(annotation, "locatedItems");
                assertEquals("Only the user-positioned food may have an image label", 1, located.size());
                assertEquals(manual.itemId, field(located.get(0), "itemId"));
                FoodAnnotationLayout.Result visualLayout = (FoodAnnotationLayout.Result) field(annotation, "layout");
                assertEquals("The unavailable food cannot receive a label or arrow", 1,
                        visualLayout.labels.size());
                assertEquals(manual.itemId, visualLayout.labels.get(0).itemId);
                Map<?, ?> cutouts = (Map<?, ?>) field(annotation, "cutouts");
                assertFalse("An unavailable item cannot retain another mask", cutouts.containsKey(unavailable.itemId));
            });
            // Reset the image URL before recreation so no network request can be started.
            scenario.onActivity(activity -> setField(activity, "imageUrl", null));
            scenario.recreate();
            scenario.onActivity(activity -> {
                FoodVisionModels.AnalysisItem restored = findItem(activity, "1111111111111111");
                assertNotNull(restored);
                assertEquals("manual", restored.visual.status);
                assertEquals(0.4f, restored.visual.anchor.x, 0.00001f);
                assertEquals(0.6f, restored.visual.anchor.y, 0.00001f);
                assertNull("A missing kcal value must survive the draft snapshot", restored.kcal);
                FoodVisionModels.AnalysisItem stillUnknown = findItem(activity, "2222222222222222");
                assertNotNull(stillUnknown);
                assertEquals("unavailable", stillUnknown.visual.status);
                assertEquals("0 kcal remains a known zero and must not be conflated with null",
                        Double.valueOf(0), stillUnknown.kcal);
            });
        }
    }

    /** History-detail acceptance against a local-only photo/cutout server; never records a meal. */
    @Test public void savedHistoryDetailRestoresRealVisualItemsAndCutout() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Bundle args = InstrumentationRegistry.getArguments();
        String resultPath = args.getString(ARG_RESULT);
        String visualBase = args.getString(ARG_VISUAL_BASE);
        Assume.assumeTrue("Pass the local breakfast result and loopback static server base",
                resultPath != null && visualBase != null
                        && visualBase.matches("http://10\\.0\\.2\\.2:[0-9]+/?"));
        Assume.assumeTrue("History detail requires an already signed-in test account",
                UserInfoManager.getCurrentUserId(context) > 0);

        Gson gson = new Gson();
        FoodVisionModels.AnalysisResult source = readResult(resultPath);
        assertNotNull(source);
        assertNotNull(source.items);
        AuthApiModels.MealRecord record = new AuthApiModels.MealRecord();
        record.id = 908172;
        record.userId = UserInfoManager.getCurrentUserId(context);
        record.userName = "本地视觉验收";
        record.mealType = "cook";
        record.title = "真实早餐视觉详情";
        record.calorieSource = "ai";
        record.imageUrl = "/uploads/original.jpg";
        record.note = "本地历史详情验收，不写入服务端";
        record.eatenAt = LocalDate.now() + " 08:20:00";
        record.items = new ArrayList<>();
        double total = 0;
        for (FoodVisionModels.AnalysisItem item : source.items) {
            AuthApiModels.MealRecordItem savedItem = gson.fromJson(
                    gson.toJson(item), AuthApiModels.MealRecordItem.class);
            record.items.add(savedItem);
            if (savedItem.kcal != null) total += savedItem.kcal;
        }
        record.calories = total;
        FoodVisionModels.AnalysisItem sourceTarget = firstReadyPriced(source.items);
        assertNotNull("The real history fixture needs a ready priced food", sourceTarget);
        String targetId = sourceTarget.ensureItemId();
        AuthApiModels.MealRecordItem target = null;
        for (AuthApiModels.MealRecordItem item : record.items) {
            if (targetId.equals(field(item, "itemId"))) {
                target = item;
                break;
            }
        }
        assertNotNull("Gson must carry the stable item ID into the history model", target);
        Object savedVisual = field(target, "visual");
        assertNotNull("Gson must carry visual geometry into the history model", savedVisual);
        assertEquals(sourceTarget.visual.status, field(savedVisual, "status"));
        assertNotNull(field(savedVisual, "anchor"));
        String targetStatus = (String) field(savedVisual, "status");

        Type itemListType = new TypeToken<ArrayList<AuthApiModels.MealRecordItem>>() { }.getType();
        List<AuthApiModels.MealRecordItem> roundTrip = gson.fromJson(gson.toJson(record.items), itemListType);
        AuthApiModels.MealRecordItem restoredTarget = null;
        for (AuthApiModels.MealRecordItem item : roundTrip) {
            if (targetId.equals(field(item, "itemId"))) restoredTarget = item;
        }
        assertNotNull("History item ID must survive Gson serialization", restoredTarget);
        Object roundTripVisual = field(restoredTarget, "visual");
        assertNotNull("History visual geometry must survive Gson serialization", roundTripVisual);
        Object roundTripAnchor = field(roundTripVisual, "anchor");
        assertNotNull(roundTripAnchor);
        assertEquals(sourceTarget.visual.anchor.x,
                ((Number) field(roundTripAnchor, "x")).floatValue(), 0.0001f);
        assertEquals(sourceTarget.visual.anchor.y,
                ((Number) field(roundTripAnchor, "y")).floatValue(), 0.0001f);

        SharedPreferences apiPrefs = context.getSharedPreferences("api_config", Context.MODE_PRIVATE);
        boolean hadCustomBase = apiPrefs.contains("custom_base_url");
        String previousCustomBase = apiPrefs.getString("custom_base_url", null);
        String normalizedBase = visualBase.endsWith("/")
                ? visualBase.substring(0, visualBase.length() - 1) : visualBase;
        try {
            assertTrue("The temporary loopback-only base URL must be persisted before launch",
                    apiPrefs.edit().putString("custom_base_url", normalizedBase).commit());
            try (ActivityScenario<CalorieActivity> scenario = ActivityScenario.launch(CalorieActivity.class)) {
                scenario.onActivity(activity -> {
                    assertFalse("Calorie screen must remain active for the signed-in fixture account",
                            activity.isFinishing());
                    try {
                        Method method = CalorieActivity.class.getDeclaredMethod(
                                "showRecordDetail", AuthApiModels.MealRecord.class);
                        method.setAccessible(true);
                        method.invoke(activity, record);
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError("Could not invoke the real history-detail renderer", e);
                    }
                });
                waitForHistoryAnnotation(targetId, targetStatus, target.name,
                        FoodVisionModels.formatNumber(target.kcal) + "千卡",
                        sourceTarget.visual.imageWidth, sourceTarget.visual.imageHeight,
                        sourceTarget.visual.anchor.x, sourceTarget.visual.anchor.y);
                onView(isAssignableFrom(FoodAnnotationView.class)).inRoot(isDialog())
                        .check(matches(isDisplayed()));
                capture("history-detail-real-food-annotation");
            }
        } finally {
            SharedPreferences.Editor restore = apiPrefs.edit();
            if (hadCustomBase) restore.putString("custom_base_url", previousCustomBase);
            else restore.remove("custom_base_url");
            assertTrue("The original custom API base preference must be restored exactly", restore.commit());
        }
    }

    /** Semantic render guard using the actual view/layout and fontScale-2 Paint, independent of text draw grouping. */
    @Test public void fontScaleTwoKeepsAnnotationTextInsideItsMeasuredLabel() throws Exception {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.fontScale = 2f;
        Context largeFont = base.createConfigurationContext(configuration);
        DisplayMetrics metrics = largeFont.getResources().getDisplayMetrics();
        assertEquals(2f, largeFont.getResources().getConfiguration().fontScale, 0.01f);

        FoodAnnotationView view = new FoodAnnotationView(largeFont);
        List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
        FoodVisionModels.AnalysisItem ready = fontItem("3333333333333333",
                "烤鸡胸肉配香草和柠檬汁沙拉", 458d, "ready", 0.2f, 0.3f);
        FoodVisionModels.AnalysisItem highKcal = fontItem("4444444444444444",
                "手填午餐极高热量", 20000d, "manual", 0.4f, 0.4f);
        FoodVisionModels.AnalysisItem zeroKcal = fontItem("5555555555555555",
                "手填零热量", 0d, "manual", 0.6f, 0.5f);
        FoodVisionModels.AnalysisItem unknownKcal = fontItem("6666666666666666",
                "手填未知热量", null, "manual", 0.8f, 0.6f);
        Collections.addAll(items, ready, highKcal, zeroKcal, unknownKcal);
        view.setItems(items);
        Bitmap basePhoto = testBitmap();
        view.setBaseBitmap(basePhoto);

        int width = Math.round(360 * metrics.density);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(1200 * metrics.density), View.MeasureSpec.AT_MOST));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
        FoodAnnotationLayout.Result productionLayout = (FoodAnnotationLayout.Result) field(view, "layout");
        assertNotNull("The actual view must produce its production label geometry", productionLayout);
        assertEquals("All four located foods need visible labels", items.size(), productionLayout.labels.size());

        Bitmap rendered = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            RecordingCanvas canvas = new RecordingCanvas(rendered);
            view.draw(canvas);
            List<List<TextCall>> callsByItem = new ArrayList<>();
            for (int index = 0; index < items.size(); index++) callsByItem.add(new ArrayList<>());
            int attachedCalls = 0;
            for (TextCall call : canvas.textCalls) {
                float centerX = (call.inkBounds.left + call.inkBounds.right) / 2f;
                float centerY = (call.inkBounds.top + call.inkBounds.bottom) / 2f;
                int match = -1;
                for (int index = 0; index < productionLayout.labels.size(); index++) {
                    if (!productionLayout.labels.get(index).bounds.contains(centerX, centerY)) continue;
                    assertEquals("Drawn text may belong to only one stable-ID label; "
                            + textEvidence(call, productionLayout), -1, match);
                    match = index;
                }
                assertTrue("Visible text needs an item hit target; "
                        + textEvidence(call, productionLayout), match >= 0);
                TextCall labelText = call;
                FoodAnnotationLayout.Rect bounds = productionLayout.labels.get(match).bounds;
                assertTextInsideLabel(labelText, bounds);
                callsByItem.get(match).add(labelText);
                attachedCalls++;
            }
            assertEquals("Every label text fragment must remain associated with an item ID",
                    canvas.textCalls.size(), attachedCalls);
            for (int index = 0; index < items.size(); index++) {
                FoodAnnotationLayout.Label actualLabel = productionLayout.labels.get(index);
                assertEquals("Actual label order must stay bound to stable item IDs",
                        items.get(index).itemId, actualLabel.itemId);
                String renderedText = compactText(callsByItem.get(index));
                String visibleNameHint = firstCodePoints(items.get(index).label(), 2);
                assertTrue("Each label must retain a visible food-name hint",
                        renderedText.contains(visibleNameHint));
                FoodVisionModels.AnalysisItem item = items.get(index);
                if (item.hasKcal()) {
                    String calorieCore = compactText(FoodVisionModels.formatNumber(item.kcal)) + "kcal";
                    assertTrue("Calorie number and unit must render in full",
                            renderedText.contains(calorieCore));
                } else {
                    assertTrue("Unknown calories need an explicit pending state",
                            hasUnknownCalorieMarker(renderedText));
                    assertFalse("Unknown calories must not render as legal zero",
                            renderedText.contains("0千卡") || renderedText.contains("0kcal"));
                }
                for (int other = index + 1; other < productionLayout.labels.size(); other++) {
                    assertFalse("Food label cards must not overlap",
                            actualLabel.bounds.overlaps(productionLayout.labels.get(other).bounds));
                }
            }
            AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
            assertNotNull(provider);
            for (int index = 0; index < items.size(); index++) {
                AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(index);
                assertNotNull("Each positioned food must have an accessibility node", node);
                String description = String.valueOf(node.getContentDescription());
                assertTrue(description.contains(items.get(index).label()));
                if (items.get(index).hasKcal()) {
                    assertTrue("Accessibility must read the entire calorie value",
                            description.contains(FoodVisionModels.formatNumber(items.get(index).kcal) + "千卡"));
                } else {
                    assertTrue("Unknown calories must remain distinct from zero in accessibility",
                            hasUnknownCalorieMarker(compactText(description))
                                    && !compactText(description).contains("0千卡")
                                    && !compactText(description).contains("0kcal"));
                }
                if ("manual".equals(items.get(index).visual.status)) {
                    assertTrue("Manual positioning must remain explicit to assistive technology",
                            description.contains("人工定位"));
                }
            }
        } finally {
            rendered.recycle();
            basePhoto.recycle();
        }
    }

    private static String compactText(List<TextCall> calls) {
        StringBuilder compact = new StringBuilder();
        for (TextCall call : calls) {
            for (int offset = 0; offset < call.text.length();) {
                int codePoint = call.text.codePointAt(offset);
                if (!Character.isWhitespace(codePoint)) compact.appendCodePoint(codePoint);
                offset += Character.charCount(codePoint);
            }
        }
        return compact.toString();
    }

    private static String compactText(String text) {
        StringBuilder compact = new StringBuilder();
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            if (!Character.isWhitespace(codePoint)) compact.appendCodePoint(codePoint);
            offset += Character.charCount(codePoint);
        }
        return compact.toString();
    }

    private static boolean hasUnknownCalorieMarker(String text) {
        return text.contains("热量待补") || text.contains("热量待确认")
                || text.contains("待确认") || text.contains("待补录") || text.contains("未计算");
    }

    private static String firstCodePoints(String text, int count) {
        if (text == null || text.isEmpty()) return "";
        int end = text.offsetByCodePoints(0, Math.min(count, text.codePointCount(0, text.length())));
        return text.substring(0, end);
    }

    private static FoodVisionModels.AnalysisItem fontItem(String itemId, String name, Double kcal,
                                                           String status, float x, float y) {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        item.itemId = itemId;
        item.name = name;
        item.grams = 100;
        item.kcal = kcal;
        if ("manual".equals(status)) {
            item.visual = FoodVisionModels.VisualInfo.manual(x, y);
        } else {
            item.visual = new FoodVisionModels.VisualInfo();
            item.visual.status = status;
            item.visual.source = "font-scale-fixture";
            item.visual.anchor = new FoodVisionModels.VisualPoint(x, y);
        }
        return item;
    }

    private static FoodVisionModels.AnalysisResult readResult(String path) throws Exception {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(path), StandardCharsets.UTF_8))) {
            return new Gson().fromJson(reader, FoodVisionModels.AnalysisResult.class);
        }
    }

    private static FoodVisionModels.AnalysisItem firstReadyPriced(List<FoodVisionModels.AnalysisItem> items) {
        if (items == null) return null;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item != null && item.visual != null && item.visual.isReady()
                    && item.visual.hasLocation() && item.hasKcal() && item.grams > 0 && item.grams < 2500) return item;
        }
        return null;
    }

    private static String localCutoutPath(String resultPath, FoodVisionModels.AnalysisItem item) {
        assertNotNull("Ready item needs a cutout URL", item.visual.cutoutUrl);
        String basename = item.visual.cutoutUrl.substring(item.visual.cutoutUrl.lastIndexOf('/') + 1);
        assertTrue("Only a controlled meal cutout filename can be read",
                basename.matches("mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png"));
        File parent = new File(resultPath).getAbsoluteFile().getParentFile();
        File cutout = new File(parent, basename);
        assertTrue("The PNG beside result.json must exist", cutout.isFile());
        return cutout.getAbsolutePath();
    }

    private static void assertTextInsideLabel(TextCall text, FoodAnnotationLayout.Rect label) {
        String evidence = "text='" + text.text + "' ink=" + text.inkBounds + " label="
                + label.left + "," + label.top + "," + label.right + "," + label.bottom;
        assertTrue("Text ink must stay inside the real measured label's left edge; " + evidence,
                text.inkBounds.left >= label.left - 1);
        assertTrue("Text ink must stay inside the real measured label's right edge; " + evidence,
                text.inkBounds.right <= label.right + 1);
        assertTrue("Text ink must stay inside the real measured label's top edge; " + evidence,
                text.inkBounds.top >= label.top - 1);
        assertTrue("Text ink must stay inside the real measured label's bottom edge; " + evidence,
                text.inkBounds.bottom <= label.bottom + 1);
    }

    private static String textEvidence(TextCall text, FoodAnnotationLayout.Result layout) {
        return "text='" + text.text + "' ink=" + text.inkBounds + " labels=" + describeLabels(layout);
    }

    private static String describeLabels(FoodAnnotationLayout.Result layout) {
        StringBuilder value = new StringBuilder();
        for (FoodAnnotationLayout.Label label : layout.labels) {
            if (value.length() > 0) value.append(';');
            value.append(label.itemId).append('=')
                    .append(label.bounds.left).append(',').append(label.bounds.top).append(',')
                    .append(label.bounds.right).append(',').append(label.bounds.bottom);
        }
        return value.toString();
    }

    private static final class TextCall {
        final String text;
        final RectF inkBounds;

        TextCall(String text, RectF inkBounds) {
            this.text = text;
            this.inkBounds = inkBounds;
        }
    }

    /** Records actual production drawText calls and their Paint-derived ink bounds. */
    private static final class RecordingCanvas extends Canvas {
        final java.util.ArrayList<TextCall> textCalls = new java.util.ArrayList<>();

        RecordingCanvas(Bitmap target) { super(target); }

        @Override public void drawText(String text, float x, float y, Paint paint) {
            Rect bounds = new Rect();
            paint.getTextBounds(text, 0, text.length(), bounds);
            float originX = x;
            if (paint.getTextAlign() == Paint.Align.CENTER) originX -= paint.measureText(text) / 2f;
            else if (paint.getTextAlign() == Paint.Align.RIGHT) originX -= paint.measureText(text);
            RectF ink = new RectF(originX + bounds.left, y + bounds.top,
                    originX + bounds.right, y + bounds.bottom);
            android.graphics.Matrix matrix = new android.graphics.Matrix();
            getMatrix(matrix);
            matrix.mapRect(ink);
            textCalls.add(new TextCall(text, ink));
            super.drawText(text, x, y, paint);
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean hasCutoutBitmap(FoodAnnotationView view, String itemId) {
        try {
            Field field = FoodAnnotationView.class.getDeclaredField("cutouts");
            field.setAccessible(true);
            return ((java.util.Map<String, ?>) field.get(view)).containsKey(itemId);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static boolean hasAccessibleLabel(FoodAiActivity activity, String prefix) {
        AccessibilityNodeProvider provider = annotationProvider(activity);
        if (provider == null) return false;
        for (int index = 0; index < list(activity).size(); index++) {
            AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(index);
            if (node != null && node.getContentDescription() != null
                    && node.getContentDescription().toString().startsWith(prefix)) return true;
        }
        return false;
    }

    /** Wait for a dialog window to finish showing/dismissing instead of racing the prior window. */
    private static void waitForEditorDialog(boolean expectedVisible) {
        for (int attempt = 0; attempt < 40; attempt++) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            try {
                if (expectedVisible) {
                    onView(withId(R.id.et_food_grams_name)).inRoot(isDialog())
                            .check(matches(isDisplayed()));
                } else {
                    try {
                        onView(withId(R.id.et_food_grams_name)).inRoot(isDialog())
                                .check(doesNotExist());
                    } catch (NoMatchingRootException dismissedDialogRoot) {
                        return;
                    }
                }
                return;
            } catch (NoMatchingRootException | NoMatchingViewException | AssertionError windowNotSettled) {
                SystemClock.sleep(50);
            }
        }
        fail(expectedVisible ? "Food editor dialog did not appear" : "Prior food editor dialog did not close");
    }

    /** Wait until the real historical image and at least one decoded alpha cutout reach the dialog view. */
    private static void waitForHistoryAnnotation(String expectedItemId, String expectedStatus,
                                                 String expectedName, String expectedKcal,
                                                 int expectedImageWidth, int expectedImageHeight,
                                                 float expectedAnchorX, float expectedAnchorY) {
        long deadline = SystemClock.uptimeMillis() + 30_000;
        String[] lastCaught = {"Dialog annotation has not been queried yet"};
        boolean[] diagnosticPrinted = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            boolean[] satisfied = {false};
            try {
                onView(isAssignableFrom(FoodAnnotationView.class)).inRoot(isDialog())
                        .check((view, noViewFound) -> {
                    assertNull("The history annotation view must remain in the dialog", noViewFound);
                    FoodAnnotationView annotation = (FoodAnnotationView) view;
                    Bitmap photo = (Bitmap) field(annotation, "baseBitmap");
                    Map<?, ?> cutouts = (Map<?, ?>) field(annotation, "cutouts");
                    boolean idInMap = cutouts.containsKey(expectedItemId);
                    Object firstCutout = cutouts.get(expectedItemId);
                    Bitmap cutout = firstCutout == null ? null : (Bitmap) field(firstCutout, "bitmap");

                    List<?> located = (List<?>) field(annotation, "locatedItems");
                    boolean targetRetained = false;
                    for (Object item : located) {
                        if (expectedItemId.equals(field(item, "itemId"))
                                && expectedName.equals(field(item, "name"))
                                && expectedStatus.equals(field(field(item, "visual"), "status"))) {
                            Object anchor = field(field(item, "visual"), "anchor");
                            assertEquals(expectedAnchorX, ((Number) field(anchor, "x")).floatValue(), 0.0001f);
                            assertEquals(expectedAnchorY, ((Number) field(anchor, "y")).floatValue(), 0.0001f);
                            targetRetained = true;
                        }
                    }

                    AccessibilityNodeProvider provider = annotation.getAccessibilityNodeProvider();
                    boolean accessibleTarget = false;
                    if (provider != null) {
                        for (int index = 0; index < located.size(); index++) {
                            AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(index);
                            if (node != null && node.getContentDescription() != null) {
                                String description = node.getContentDescription().toString();
                                if (description.contains(expectedName) && description.contains(expectedKcal)) {
                                    accessibleTarget = true;
                                }
                            }
                        }
                    }

                    boolean layoutReady = annotation.getWidth() > 0 && annotation.getHeight() > 0
                            && field(annotation, "layout") != null;
                    String photoSize = bitmapSize(photo);
                    String cutoutSize = bitmapSize(cutout);
                    String diagnostic = "photo=" + photoSize + " cutout=" + cutoutSize
                            + " expected=" + expectedImageWidth + "x" + expectedImageHeight
                            + " idInMap=" + idInMap + " idLocated=" + targetRetained
                            + " descMatches=" + accessibleTarget + " layout=" + layoutReady;
                    lastCaught[0] = diagnostic;
                    if (photo == null || photo.isRecycled() || cutout == null || cutout.isRecycled()
                            || !layoutReady) return;

                    if (!diagnosticPrinted[0]) {
                        System.out.println("ROOT_UI_HISTORY_DIAG " + diagnostic);
                        diagnosticPrinted[0] = true;
                    }
                    assertTrue("The history cutout map must retain this item's stable ID; " + diagnostic,
                            idInMap);
                    assertTrue("The restored located item must preserve ID/name/status; " + diagnostic,
                            targetRetained);
                    assertTrue("The history accessibility node must match the saved name and kcal; " + diagnostic,
                            accessibleTarget);
                    assertTrue("Historical source image aspect ratio must match saved normalized geometry",
                            matchesAspectWithinOnePixel(photo.getWidth(), photo.getHeight(),
                                    expectedImageWidth, expectedImageHeight));
                    assertTrue("Historical cutout aspect ratio must match the displayed source image",
                            matchesAspectWithinOnePixel(cutout.getWidth(), cutout.getHeight(),
                                    photo.getWidth(), photo.getHeight()));
                    assertTrue("The real cutout must retain its alpha channel", cutout.hasAlpha());
                    assertTrue("The corresponding cutout bitmap must be usable", !cutout.isRecycled());
                    satisfied[0] = true;
                });
            } catch (NoMatchingViewException pendingDialogRoot) {
                lastCaught[0] = pendingDialogRoot.getClass().getSimpleName() + ": "
                        + String.valueOf(pendingDialogRoot.getMessage());
            }
            if (satisfied[0]) return;
            SystemClock.sleep(100);
        }
        String detail = lastCaught[0] == null ? "no diagnostic" : lastCaught[0];
        if (detail.length() > 500) detail = detail.substring(0, 500);
        fail("History annotation did not become ready; last=" + detail);
    }

    private static String bitmapSize(Bitmap bitmap) {
        return bitmap == null ? "missing" : bitmap.getWidth() + "x" + bitmap.getHeight();
    }

    /** Cross-product aspect comparison tolerates a one-pixel rounding difference in either dimension. */
    private static boolean matchesAspectWithinOnePixel(int actualWidth, int actualHeight,
                                                       int expectedWidth, int expectedHeight) {
        if (actualWidth <= 0 || actualHeight <= 0 || expectedWidth <= 0 || expectedHeight <= 0) return false;
        long delta = Math.abs((long) actualWidth * expectedHeight - (long) expectedWidth * actualHeight);
        return delta <= (long) actualHeight + expectedHeight;
    }

    /** Let the newly visible local annotation receive a real measure/layout pass before bounds queries. */
    private static void waitForAnnotationLayout(ActivityScenario<FoodAiActivity> scenario) {
        for (int attempt = 0; attempt < 40; attempt++) {
            boolean[] ready = {false};
            scenario.onActivity(activity -> {
                FoodAnnotationView view = activity.findViewById(R.id.food_ai_annotation);
                view.requestLayout();
                ready[0] = view.getWidth() > 0 && view.getHeight() > 0 && field(view, "layout") != null;
            });
            if (ready[0]) return;
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            SystemClock.sleep(50);
        }
        fail("FoodAnnotationView did not receive a layout pass");
    }

    private static Bitmap testBitmap() {
        Bitmap bitmap = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(235, 235, 235));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(210, 130, 60));
        canvas.drawOval(145, 115, 335, 270, paint);
        return bitmap;
    }

    private static void invokeResult(FoodAiActivity activity, FoodVisionModels.AnalysisResult result) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("applyResult", FoodVisionModels.AnalysisResult.class);
            method.setAccessible(true);
            method.invoke(activity, result);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void invokeNoArgs(FoodAiActivity activity, String methodName) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod(methodName);
            method.setAccessible(true);
            method.invoke(activity);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void setField(FoodAiActivity activity, String name, Object value) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(activity, value);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static Object field(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static FoodVisionModels.AnalysisItem findItem(FoodAiActivity activity, String itemId) {
        return list(activity).stream().filter(item -> itemId.equals(item.itemId)).findFirst().orElse(null);
    }

    private static int findPosition(FoodAiActivity activity, String itemId) {
        List<FoodVisionModels.AnalysisItem> items = list(activity);
        for (int index = 0; index < items.size(); index++) if (itemId.equals(items.get(index).itemId)) return index;
        return -1;
    }

    private static AccessibilityNodeProvider annotationProvider(FoodAiActivity activity) {
        return ((FoodAnnotationView) activity.findViewById(R.id.food_ai_annotation))
                .getAccessibilityNodeProvider();
    }

    @SuppressWarnings("unchecked")
    private static List<FoodVisionModels.AnalysisItem> list(FoodAiActivity activity) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField("items");
            field.setAccessible(true);
            return (List<FoodVisionModels.AnalysisItem>) field.get(activity);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private void capture(String name) throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        File externalFiles = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null);
        File directory;
        if (args.containsKey("food_visual_screenshot_tag")) {
            String tag = args.getString("food_visual_screenshot_tag");
            assertNotNull("Screenshot tag must not be null when provided", tag);
            assertTrue("Screenshot tag must match root-ui-[A-Za-z0-9_-]+",
                    tag.matches("root-ui-[A-Za-z0-9_-]+"));
            directory = new File(externalFiles, tag);
        } else {
            directory = new File(externalFiles, "android-review-food-visual");
        }
        assertTrue(directory.isDirectory() || directory.mkdirs());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { screenshot.recycle(); }
    }
}
