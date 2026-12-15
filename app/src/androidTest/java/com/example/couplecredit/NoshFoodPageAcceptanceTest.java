package com.example.couplecredit;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.TextView;
import android.widget.ScrollView;

import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Tap;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.CalorieActivity;
import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.FoodAnnotationLayout;
import com.example.couplecredit.widget.FoodAnnotationView;
import com.google.gson.Gson;

import org.junit.Test;
import org.junit.Assume;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.swipeUp;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/**
 * Real Android image preprocessing/client -> local Qwen3-VL + ONNX -> user edit/save ->
 * real history route/client/list/detail. Only identity/nutrition/JSON storage are fixtures.
 * No applyResult injection, fabricated history DTO, production database or existing login.
 * Requires -e food_e2e_isolated true on a fresh, dedicated emulator.
 */
@RunWith(AndroidJUnit4.class)
public class NoshFoodPageAcceptanceTest {
    private static final int FIXTURE_USER = 918273645;
    private static final Gson GSON = new Gson();
    private File evidence;

    @Test public void realImageEditSaveAndHistoryRoundTrip() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        IsolatedTestGuard.requireOptInEmulator(args.getString("food_e2e_isolated"),
                "food_e2e_isolated");
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String base = args.getString("food_e2e_base", "");
        String token = args.getString("food_e2e_token", "");
        String imagePath = args.getString("food_e2e_image", "");
        String tag = args.getString("food_e2e_tag", "");
        boolean useSystemPicker = "true".equals(args.getString("food_e2e_use_system_picker", "false"));
        assertTrue("Explicit loopback/emulator base is required; refusing any production address",
                IsolatedTestGuard.isLoopbackBase(base));
        assertTrue("A fresh isolated fixture token is required", token.matches("nosh-e2e-[a-f0-9]{48}"));
        assertEquals("Only the isolated fixture account is permitted", Integer.toString(FIXTURE_USER),
                args.getString("food_e2e_user"));
        assertTrue("An explicit on-device input image is required", new File(imagePath).isFile());
        assertTrue("Evidence tag must be safe", tag.matches("food-page-e2e-[A-Za-z0-9_-]+"));
        evidence = new File(context.getExternalFilesDir(null), tag);
        assertTrue(evidence.isDirectory() || evidence.mkdirs());

        SharedPreferences api = context.getSharedPreferences("api_config", Context.MODE_PRIVATE);
        SharedPreferences user = context.getSharedPreferences("user_prefs", Context.MODE_PRIVATE);
        Assume.assumeTrue("Use a fresh emulator without any existing login", user.getAll().isEmpty());
        Map<String, ?> apiBefore = new HashMap<>(api.getAll());
        Map<String, ?> userBefore = new HashMap<>(user.getAll());
        Map<String, Object> staticBefore = new HashMap<>();
        for (String key : new String[]{"cachedUserInfo", "sessionGeneration", "refreshInvalidatedGeneration", "refreshInvalidatedBaseUrl"}) {
            Field f = UserInfoManager.class.getDeclaredField(key);
            f.setAccessible(true); staticBefore.put(key, f.get(null));
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("evidenceKind", "real Android image/client/model/mask/save/history; isolated fixture identity/nutrition/JSON persistence");
        report.put("productionDatabase", "never connected");
        report.put("imageEntry", useSystemPicker ? "system photo picker operated through real GUI" : "real image entry invoked with a prepared local file URI");
        long started = SystemClock.uptimeMillis();
        try {
            assertTrue(api.edit().putString("custom_base_url", base).commit());
            assertTrue(user.edit().putString("username", "nosh-e2e-only")
                    .putString("id", Integer.toString(FIXTURE_USER)).putInt("userId", FIXTURE_USER)
                    .putBoolean("isLoggedIn", true).putString("accessToken", token).commit());
            assertTrue(UserInfoManager.saveUserInfo(context, "nosh-e2e-only", FIXTURE_USER));
            final List<FoodVisionModels.AnalysisItem> expected = new ArrayList<>();
            final String[] expectedImage = {null};
            final String[] primaryId = {null};
            final String[] manualId = {null};
            final String editedName = "本地验收改名食物";

            try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
                capture("01-entry");
                if (useSystemPicker) {
                    long pickerDeadline = SystemClock.uptimeMillis() + 180_000;
                    boolean loading = false;
                    while (!loading && SystemClock.uptimeMillis() < pickerDeadline) {
                        final boolean[] observed = {false};
                        scenario.onActivity(activity -> observed[0] = activity.findViewById(R.id.section_food_ai_loading).getVisibility() == View.VISIBLE);
                        loading = observed[0];
                        if (!loading) SystemClock.sleep(150);
                    }
                    assertTrue("A real GUI photo selection must start image analysis", loading);
                } else {
                    scenario.onActivity(activity -> invokeImageEntry(activity, Uri.fromFile(new File(imagePath))));
                }
                capture("02-analysis-loading");
                awaitConfirm(scenario, 240_000);
                scenario.onActivity(activity -> {
                    Set<String> ids = new HashSet<>();
                    List<FoodVisionModels.AnalysisItem> ready = new ArrayList<>();
                    for (FoodVisionModels.AnalysisItem item : items(activity)) {
                        assertTrue("Server stable ID must be unique and valid", item.itemId != null
                                && item.itemId.matches("[a-f0-9]{16}") && ids.add(item.itemId));
                        assertNotNull(item.visual);
                        assertTrue("Controlled nutrition fixture must supply recordable calories", item.hasKcal());
                        if (item.visual.isReady()) {
                            assertTrue(item.visual.cutoutUrl.endsWith("_" + item.itemId + ".png"));
                            ready.add(item);
                        }
                    }
                    assertTrue("Real VLM+ONNX must produce at least two ready foods for anti-mixup coverage", ready.size() >= 2);
                    primaryId[0] = ready.get(0).itemId;
                    manualId[0] = ready.get(1).itemId;
                    expectedImage[0] = (String) field(activity, "imageUrl");
                    assertNotNull(expectedImage[0]);
                    writeUnchecked("analysis-e2e-items.json", items(activity));
                });
                awaitFoodPixels(scenario, 20_000);
                capture("03-real-result-photo");

                int photoId = id(context, "btn_food_nosh_photo");
                int cutoutId = id(context, "btn_food_nosh_cutout");
                onView(withId(cutoutId)).perform(click());
                scenario.onActivity(activity -> {
                    assertTrue(activity.findViewById(cutoutId).isSelected());
                    assertTrue((Boolean) field(activity, "cutoutMode"));
                });
                capture("04-real-result-cutout");
                scenario.recreate();
                awaitFoodPixels(scenario, 20_000);
                scenario.onActivity(activity -> {
                    assertTrue("Cutout mode must survive full Activity recreation", (Boolean) field(activity, "cutoutMode"));
                    assertTrue(activity.findViewById(cutoutId).isSelected());
                    assertEquals(expectedImage[0], field(activity, "imageUrl"));
                    assertNotNull(find(items(activity), primaryId[0]));
                });
                capture("05-cutout-after-recreate");
                onView(withId(photoId)).perform(click());

                final FoodVisionModels.AnalysisItem[] original = {null};
                scenario.onActivity(activity -> original[0] = find(items(activity), primaryId[0]).copy());
                FoodVisionModels.AnalysisItem before = original[0];
                onView(withId(R.id.food_ai_annotation)).perform(anchorClick(before.visual.anchor.x, before.visual.anchor.y));
                onView(withId(R.id.et_food_grams_name)).inRoot(isDialog()).check(matches(withText(before.label())));
                capture("06-real-food-editor");
                int newGrams = (int) Math.min(5000, Math.max(1, Math.round(before.grams * 1.5)));
                onView(withId(R.id.et_food_grams_name)).inRoot(isDialog()).perform(replaceText(editedName));
                onView(withId(R.id.et_food_grams)).inRoot(isDialog()).perform(replaceText(Integer.toString(newGrams)), closeSoftKeyboard());
                onView(withId(R.id.btn_food_grams_confirm)).inRoot(isDialog()).perform(click());
                scenario.onActivity(activity -> {
                    FoodVisionModels.AnalysisItem edited = find(items(activity), primaryId[0]);
                    assertEquals(editedName, edited.label());
                    assertEquals(newGrams, Math.round(edited.grams));
                    assertEquals(Math.round(before.kcal * newGrams / before.grams), Math.round(edited.kcal));
                    assertVisualEquals(before.visual, edited.visual);
                });
                capture("07-edited-name-grams-kcal");

                // Use an actual transparent region, not a fabricated model box or injected result.
                final float[][] emptyPoint = {null};
                scenario.onActivity(activity -> emptyPoint[0] = uncoveredPoint(activity.findViewById(R.id.food_ai_annotation)));
                onView(withId(cutoutId)).perform(click());
                onView(withId(R.id.btn_food_ai_locate)).perform(click());
                final String[] manualName = {null};
                scenario.onActivity(activity -> manualName[0] = find(items(activity), manualId[0]).label());
                onView(withText(manualName[0])).inRoot(isDialog()).perform(click());
                scenario.onActivity(activity -> {
                    assertFalse("Manual placement must restore original photo mode", (Boolean) field(activity, "cutoutMode"));
                    assertTrue(activity.findViewById(photoId).isSelected());
                });
                capture("08-manual-placement-original-visible");
                onView(withId(R.id.food_ai_annotation)).perform(anchorClick(emptyPoint[0][0], emptyPoint[0][1]));
                scenario.onActivity(activity -> {
                    FoodVisionModels.AnalysisItem manual = find(items(activity), manualId[0]);
                    assertEquals("manual", manual.visual.status);
                    assertNull("A manually relocated item must lose its former mask", manual.visual.cutoutUrl);
                    Map<?, ?> masks = (Map<?, ?>) field(activity.findViewById(R.id.food_ai_annotation), "cutouts");
                    assertFalse(masks.containsKey(manualId[0]));
                    assertTrue("Other foods must retain their own mask", masks.containsKey(primaryId[0]));
                    assertVisualEquals(before.visual, find(items(activity), primaryId[0]).visual);
                    for (FoodVisionModels.AnalysisItem item : items(activity)) expected.add(item.copy());
                    writeUnchecked("confirmed-e2e-items.json", expected);
                });
                capture("09-manual-region-same-stable-id");
                // Wait for actual layout/animation, then prove the last bound row is fully reachable.
                // A successful fullScroll() call alone does not prove the viewport moved.
                Map<String, Object> scrollEvidence = proveScrollableFooter(scenario, expected);
                // The preceding production manual-placement action emits a short Toast. Allow more
                // than Android's long-Toast lifetime before photographing the save-button text.
                SystemClock.sleep(4_000);
                awaitAnimationFrames(scenario, 2);
                scenario.onActivity(activity -> {
                    Map<String, Object> finalFrame = scrollFooterEvidence(activity, expected);
                    assertScrollFooterReady(finalFrame);
                    scrollEvidence.put("finalFrameAfterToast", finalFrame);
                });
                scrollEvidence.put("toastQuietWaitMs", 4_000);
                report.put("scrollFooter", scrollEvidence);
                writeUnchecked("scroll-footer-e2e-evidence.json", scrollEvidence);
                onView(withId(R.id.btn_food_ai_save)).check(matches(isDisplayed()));
                capture("10-scroll-bottom-save-reachable");
                onView(withId(R.id.btn_food_ai_save)).perform(click());
                long saveDeadline = SystemClock.uptimeMillis() + 20_000;
                while (scenario.getState() != Lifecycle.State.DESTROYED && SystemClock.uptimeMillis() < saveDeadline) SystemClock.sleep(100);
                assertEquals("Successful real record request must close the food page", Lifecycle.State.DESTROYED, scenario.getState());
            }

            try (ActivityScenario<CalorieActivity> history = ActivityScenario.launch(CalorieActivity.class)) {
                long deadline = SystemClock.uptimeMillis() + 20_000;
                boolean loaded = false;
                while (!loaded && SystemClock.uptimeMillis() < deadline) {
                    final boolean[] now = {false};
                    history.onActivity(activity -> {
                        List<AuthApiModels.MealRecord> records = records(activity);
                        now[0] = records.size() == 1 && records.get(0).items != null;
                    });
                    loaded = now[0]; if (!loaded) SystemClock.sleep(100);
                }
                assertTrue("Actual CalorieActivity AuthApiClient history request must return the saved record", loaded);
                history.onActivity(activity -> {
                    AuthApiModels.MealRecord saved = records(activity).get(0);
                    assertEquals(FIXTURE_USER, saved.userId);
                    assertTrue(saved.id > 0);
                    assertEquals(expectedImage[0], saved.imageUrl);
                    assertEquals(expected.size(), saved.items.size());
                    double kcal = 0;
                    for (FoodVisionModels.AnalysisItem item : expected) {
                        AuthApiModels.MealRecordItem actual = findSaved(saved.items, item.itemId);
                        assertNotNull("History cannot lose or reassign a stable item ID", actual);
                        assertEquals(item.label(), actual.name);
                        assertEquals(Math.round(item.grams), Math.round(actual.grams));
                        assertEquals(Math.round(item.kcal), Math.round(actual.kcal));
                        assertVisualEquals(item.visual, actual.visual);
                        kcal += Math.round(item.kcal);
                    }
                    assertEquals(kcal, saved.calories, 0.001);
                    writeUnchecked("history-e2e-record.json", saved);
                    report.put("recordId", saved.id);
                    report.put("itemCount", saved.items.size());
                    report.put("calories", saved.calories);
                });
                capture("11-real-history-list");
                onView(withId(R.id.tv_meal_title)).perform(click()); // Real visible record row, not renderer reflection.
                awaitHistoryPixels(expected, 20_000);
                onView(withId(R.id.tv_meal_detail_title)).inRoot(isDialog()).check(matches(isDisplayed()));
                capture("12-real-history-detail-photo-mask");
                onView(withId(R.id.btn_meal_detail_close)).inRoot(isDialog()).perform(click());
                report.put("passed", true);
                report.put("manualPlacement", "actual transparent photo region; original restored; prior mask removed only for selected ID");
                report.put("modeRecreation", true);
                report.put("userSaveAndActualHistory", true);
            }
        } catch (Throwable error) {
            report.put("passed", false);
            report.put("error", error.toString());
            try { capture("failure-e2e-state"); } catch (Throwable ignored) { }
            throw error;
        } finally {
            boolean apiRestored;
            if (base.equals(api.getString("custom_base_url", null))) {
                SharedPreferences.Editor edit = api.edit();
                if (apiBefore.containsKey("custom_base_url"))
                    edit.putString("custom_base_url", (String) apiBefore.get("custom_base_url"));
                else edit.remove("custom_base_url");
                apiRestored = edit.commit() && apiBefore.equals(api.getAll());
            } else {
                apiRestored = apiBefore.equals(api.getAll());
            }
            boolean ownsSession = FIXTURE_USER == UserInfoManager.getCurrentUserId(context)
                    && "nosh-e2e-only".equals(UserInfoManager.getCurrentUsername(context))
                    && token.equals(UserInfoManager.getAccessToken(context));
            boolean userRestored = ownsSession ? restore(user, userBefore) : userBefore.equals(user.getAll());
            if (ownsSession || userRestored) {
                for (Map.Entry<String, Object> entry : staticBefore.entrySet()) {
                    Field f = UserInfoManager.class.getDeclaredField(entry.getKey());
                    f.setAccessible(true); f.set(null, entry.getValue());
                }
            }
            report.put("apiPreferencesRestored", apiRestored && apiBefore.equals(api.getAll()));
            report.put("loginPreferencesRestored", userRestored && userBefore.equals(user.getAll()));
            report.put("elapsedMs", SystemClock.uptimeMillis() - started);
            writeUnchecked("android-e2e-summary.json", report);
            assertTrue("Restore all original API preferences", apiRestored && apiBefore.equals(api.getAll()));
            assertTrue("Restore all original login preferences", userRestored && userBefore.equals(user.getAll()));
        }
    }

    private static int id(Context context, String name) {
        int result = context.getResources().getIdentifier(name, "id", context.getPackageName());
        assertTrue("Expected production control: " + name, result != 0); return result;
    }

    private static Map<String, Object> proveScrollableFooter(ActivityScenario<FoodAiActivity> scenario,
                                                             List<FoodVisionModels.AnalysisItem> expected) throws Exception {
        awaitAnimationFrames(scenario, 3);
        final Map<String, Object>[] latest = new Map[]{null};
        final int[] before = {0};
        scenario.onActivity(activity -> {
            View view = activity.findViewById(R.id.section_food_ai_confirm);
            assertTrue("Confirm content must use its actual production ScrollView", view instanceof ScrollView);
            ScrollView scroll = (ScrollView) view;
            before[0] = scroll.getScrollY();
            // Posting ensures the request follows the current manual-placement layout pass.
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        });
        int swipes = 0;
        long deadline = SystemClock.uptimeMillis() + 12_000;
        long nextGesture = SystemClock.uptimeMillis() + 1_500;
        while (SystemClock.uptimeMillis() < deadline) {
            awaitAnimationFrames(scenario, 2);
            scenario.onActivity(activity -> latest[0] = scrollFooterEvidence(activity, expected));
            if (Boolean.TRUE.equals(latest[0].get("ready"))) {
                latest[0].put("scrollYBefore", before[0]);
                latest[0].put("actualSwipeUpCount", swipes);
                assertScrollFooterReady(latest[0]);
                return latest[0];
            }
            if (SystemClock.uptimeMillis() >= nextGesture && swipes < 5) {
                // Exercise the production touch/scroll hierarchy if fullScroll did not reach the row.
                // Never force a fixed scrollTo offset or mutate measured dimensions to make it pass.
                onView(withId(R.id.section_food_ai_confirm)).perform(swipeUp());
                swipes++;
                nextGesture = SystemClock.uptimeMillis() + 1_500;
            }
            SystemClock.sleep(100);
        }
        fail("Actual confirmation content cannot reach its last food row/footer: " + GSON.toJson(latest[0]));
        return null;
    }

    private static Map<String, Object> scrollFooterEvidence(FoodAiActivity activity,
                                                            List<FoodVisionModels.AnalysisItem> expected) {
        ScrollView scroll = activity.findViewById(R.id.section_food_ai_confirm);
        RecyclerView list = activity.findViewById(R.id.rv_food_ai_items);
        View footer = activity.findViewById(R.id.btn_food_ai_save).getParent() instanceof View
                ? (View) activity.findViewById(R.id.btn_food_ai_save).getParent() : null;
        View save = activity.findViewById(R.id.btn_food_ai_save);
        Map<String, Object> result = new LinkedHashMap<>();
        assertNotNull(list.getAdapter());
        assertEquals("The production list must bind every real analysis item", expected.size(), list.getAdapter().getItemCount());
        int viewportHeight = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
        int range = scroll.getChildCount() == 0 ? 0 : Math.max(0, scroll.getChildAt(0).getHeight() - viewportHeight);
        Rect viewport = new Rect();
        Rect footerVisible = new Rect();
        Rect saveVisible = new Rect();
        boolean viewportShown = scroll.getGlobalVisibleRect(viewport);
        boolean footerShown = footer != null && footer.getGlobalVisibleRect(footerVisible);
        boolean saveShown = save.getGlobalVisibleRect(saveVisible);
        Rect saveFull = screenBounds(save);
        RecyclerView.ViewHolder last = list.findViewHolderForAdapterPosition(expected.size() - 1);
        Rect rowFull = new Rect();
        Rect rowVisible = new Rect();
        boolean lastRowVisible = false;
        if (last != null && last.itemView.getHeight() > 0) {
            rowFull = screenBounds(last.itemView);
            boolean shown = last.itemView.getGlobalVisibleRect(rowVisible);
            TextView name = last.itemView.findViewById(R.id.tv_food_item_name);
            assertEquals("Visibility evidence must refer to the actual final bound food", expected.get(expected.size() - 1).label(), name.getText().toString());
            assertEquals(Long.parseUnsignedLong(expected.get(expected.size() - 1).itemId, 16),
                    list.getAdapter().getItemId(expected.size() - 1));
            lastRowVisible = shown && containsWithinPixel(rowVisible, rowFull) && containsWithinPixel(viewport, rowFull);
        }
        boolean moved = range == 0 || scroll.getScrollY() > 0;
        boolean bottomReached = !scroll.canScrollVertically(1);
        boolean footerSeparate = viewportShown && footerShown && viewport.bottom <= footerVisible.top + 1;
        boolean saveUnclipped = saveShown && containsWithinPixel(saveVisible, saveFull)
                && footerShown && containsWithinPixel(footerVisible, saveFull);
        boolean rowAboveFooter = lastRowVisible && rowFull.bottom <= footerVisible.top + 1;
        boolean ready = viewportHeight > 0 && moved && bottomReached && lastRowVisible
                && footerSeparate && saveUnclipped && rowAboveFooter;
        result.put("ready", ready);
        result.put("scrollY", scroll.getScrollY());
        result.put("scrollRange", range);
        result.put("viewportHeight", viewportHeight);
        result.put("scrolledWhenContentExceedsViewport", moved);
        result.put("bottomReached", bottomReached);
        result.put("lastFoodRowFullyVisible", lastRowVisible);
        result.put("contentAndFooterSeparate", footerSeparate);
        result.put("lastFoodRowAboveFooter", rowAboveFooter);
        result.put("saveButtonFullyVisible", saveUnclipped);
        result.put("viewportScreenRect", viewport.toShortString());
        result.put("footerScreenRect", footerVisible.toShortString());
        result.put("lastRowFullScreenRect", rowFull.toShortString());
        result.put("lastRowVisibleScreenRect", rowVisible.toShortString());
        result.put("saveFullScreenRect", saveFull.toShortString());
        result.put("saveVisibleScreenRect", saveVisible.toShortString());
        return result;
    }

    private static void assertScrollFooterReady(Map<String, Object> evidence) {
        assertTrue("Scrollable content must have a positive actual scrollY: " + GSON.toJson(evidence),
                Boolean.TRUE.equals(evidence.get("scrolledWhenContentExceedsViewport")));
        assertTrue("The final food row and fixed save footer must be fully visible without overlap: "
                + GSON.toJson(evidence), Boolean.TRUE.equals(evidence.get("ready")));
    }

    private static Rect screenBounds(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return new Rect(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
    }

    private static boolean containsWithinPixel(Rect outer, Rect inner) {
        return !outer.isEmpty() && !inner.isEmpty() && outer.left <= inner.left + 1 && outer.top <= inner.top + 1
                && outer.right + 1 >= inner.right && outer.bottom + 1 >= inner.bottom;
    }

    private static void awaitAnimationFrames(ActivityScenario<FoodAiActivity> scenario, int frames) throws Exception {
        CountDownLatch drawn = new CountDownLatch(1);
        scenario.onActivity(activity -> {
            View decor = activity.getWindow().getDecorView();
            decor.postOnAnimation(new Runnable() {
                int remaining = frames;
                @Override public void run() {
                    if (--remaining <= 0) drawn.countDown();
                    else decor.postOnAnimation(this);
                }
            });
        });
        assertTrue("The production Activity must draw fresh animation frames", drawn.await(5, TimeUnit.SECONDS));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private static void invokeImageEntry(FoodAiActivity activity, Uri uri) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("startRecognizeImage", Uri.class);
            method.setAccessible(true); method.invoke(activity, uri);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static void awaitConfirm(ActivityScenario<FoodAiActivity> scenario, long timeout) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        String[] state = {"unknown"};
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] done = {false};
            scenario.onActivity(activity -> {
                if (activity.findViewById(R.id.section_food_ai_error).getVisibility() == View.VISIBLE) {
                    fail("Real model request failed: " + ((TextView) activity.findViewById(R.id.tv_food_ai_error)).getText());
                }
                done[0] = activity.findViewById(R.id.section_food_ai_confirm).getVisibility() == View.VISIBLE;
                state[0] = String.valueOf(field(activity, "screenState"));
            });
            if (done[0]) return;
            SystemClock.sleep(100);
        }
        fail("Real analysis timed out; state=" + state[0]);
    }

    private static void awaitFoodPixels(ActivityScenario<FoodAiActivity> scenario, long timeout) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] done = {false};
            scenario.onActivity(activity -> done[0] = pixelsReady(activity.findViewById(R.id.food_ai_annotation), items(activity)));
            if (done[0]) return;
            SystemClock.sleep(100);
        }
        fail("Real photo/alpha masks/accessibility labels did not load");
    }

    private static void awaitHistoryPixels(List<FoodVisionModels.AnalysisItem> expected, long timeout) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] done = {false};
            try {
                onView(withId(R.id.iv_meal_detail_photo)).inRoot(isDialog()).check((view, error) -> {
                    if (error == null) done[0] = pixelsReady((FoodAnnotationView) view, expected);
                });
            } catch (NoMatchingViewException ignored) { }
            if (done[0]) return;
            SystemClock.sleep(100);
        }
        fail("Actual persisted history photo/alpha masks/accessibility labels did not load");
    }

    private static boolean pixelsReady(FoodAnnotationView view, List<FoodVisionModels.AnalysisItem> expected) {
        Bitmap base = (Bitmap) field(view, "baseBitmap");
        if (base == null || base.isRecycled() || view.getWidth() <= 0 || field(view, "layout") == null) return false;
        Map<?, ?> masks = (Map<?, ?>) field(view, "cutouts");
        List<?> located = (List<?>) field(view, "locatedItems");
        AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
        if (provider == null) return false;
        for (FoodVisionModels.AnalysisItem item : expected) {
            Object mask = masks.get(item.itemId);
            if (item.visual.isReady()) {
                if (mask == null || !item.visual.cutoutUrl.equals(field(mask, "url"))) return false;
                Bitmap bitmap = (Bitmap) field(mask, "bitmap");
                if (bitmap == null || bitmap.isRecycled() || !bitmap.hasAlpha()) return false;
                long delta = Math.abs((long) bitmap.getWidth() * base.getHeight() - (long) base.getWidth() * bitmap.getHeight());
                assertTrue("Cutout aspect must match its original", delta <= (long) bitmap.getHeight() + base.getHeight());
            } else assertNull("Unavailable/manual item must never reuse another mask", mask);
            if (item.visual.hasLocation()) {
                boolean found = false;
                for (int index = 0; index < located.size(); index++) {
                    Object actual = located.get(index);
                    if (!item.itemId.equals(field(actual, "itemId"))) continue;
                    assertVisualEquals(item.visual, (FoodVisionModels.VisualInfo) field(actual, "visual"));
                    AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(index);
                    String description = node == null || node.getContentDescription() == null ? "" : node.getContentDescription().toString();
                    String expectedKcal = item.hasKcal() ? FoodVisionModels.formatNumber(item.kcal) + "千卡" : "热量待补";
                    found = description.contains(item.label()) && description.contains(expectedKcal);
                }
                if (!found) return false;
            }
        }
        return true;
    }

    private static float[] uncoveredPoint(FoodAnnotationView view) {
        Map<?, ?> masks = (Map<?, ?>) field(view, "cutouts");
        List<?> located = (List<?>) field(view, "locatedItems");
        for (float y : new float[]{0.02f, 0.98f, 0.1f, 0.9f, 0.5f}) {
            for (float x : new float[]{0.02f, 0.98f, 0.1f, 0.9f, 0.5f}) {
                boolean clear = true;
                for (Object ref : masks.values()) {
                    Bitmap b = (Bitmap) field(ref, "bitmap");
                    if (Color.alpha(b.getPixel(Math.min(b.getWidth() - 1, Math.round(x * b.getWidth())),
                            Math.min(b.getHeight() - 1, Math.round(y * b.getHeight())))) > 16) { clear = false; break; }
                }
                for (Object value : located) {
                    FoodVisionModels.AnalysisItem item = (FoodVisionModels.AnalysisItem) value;
                    if (item.visual == null || item.visual.contours == null) continue;
                    for (List<FoodVisionModels.VisualPoint> polygon : item.visual.contours) {
                        if (FoodAnnotationLayout.pointInPolygon(x, y, polygon)) { clear = false; break; }
                    }
                    if (!clear) break;
                }
                if (clear) return new float[]{x, y};
            }
        }
        throw new AssertionError("No uncovered real photo point was found for manual-placement coverage");
    }

    private static GeneralClickAction anchorClick(float x, float y) {
        return new GeneralClickAction(Tap.SINGLE, view -> {
            FoodAnnotationLayout.Result layout = (FoodAnnotationLayout.Result) field(view, "layout");
            assertNotNull(layout);
            FoodAnnotationLayout.Point point = FoodAnnotationLayout.toPhotoPoint(layout.photo, x, y);
            int[] screen = new int[2]; view.getLocationOnScreen(screen);
            return new float[]{screen[0] + point.x, screen[1] + point.y};
        }, Press.FINGER);
    }

    private static void assertVisualEquals(FoodVisionModels.VisualInfo expected, FoodVisionModels.VisualInfo actual) {
        assertNotNull(actual);
        assertEquals(expected.status, actual.status);
        assertEquals(expected.cutoutUrl, actual.cutoutUrl);
        assertEquals(expected.imageWidth, actual.imageWidth);
        assertEquals(expected.imageHeight, actual.imageHeight);
        if (expected.anchor != null) {
            assertNotNull(actual.anchor);
            assertEquals(expected.anchor.x, actual.anchor.x, 0.0001);
            assertEquals(expected.anchor.y, actual.anchor.y, 0.0001);
        }
        assertEquals("Contours cannot be reassigned to another stable ID", GSON.toJson(expected.contours), GSON.toJson(actual.contours));
    }

    @SuppressWarnings("unchecked") private static List<FoodVisionModels.AnalysisItem> items(FoodAiActivity activity) {
        return (List<FoodVisionModels.AnalysisItem>) field(activity, "items");
    }
    @SuppressWarnings("unchecked") private static List<AuthApiModels.MealRecord> records(CalorieActivity activity) {
        return (List<AuthApiModels.MealRecord>) field(activity, "records");
    }
    private static FoodVisionModels.AnalysisItem find(List<FoodVisionModels.AnalysisItem> items, String id) {
        for (FoodVisionModels.AnalysisItem item : items) if (id.equals(item.itemId)) return item;
        return null;
    }
    private static AuthApiModels.MealRecordItem findSaved(List<AuthApiModels.MealRecordItem> items, String id) {
        for (AuthApiModels.MealRecordItem item : items) if (id.equals(item.itemId)) return item;
        return null;
    }
    private static Object field(Object target, String name) {
        try { Field f = target.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(target); }
        catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
    private static boolean restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof Set) edit.putStringSet(key, new HashSet<>((Set<String>) value));
            else throw new AssertionError("Unsupported preference value type");
        }
        return edit.commit();
    }
    private void capture(String name) throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        try (FileOutputStream stream = new FileOutputStream(new File(evidence, name + ".png"))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally { screenshot.recycle(); }
    }
    private void writeUnchecked(String name, Object value) {
        try (FileOutputStream stream = new FileOutputStream(new File(evidence, name))) {
            stream.write(GSON.toJson(value).getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) { throw new AssertionError(error); }
    }
}
