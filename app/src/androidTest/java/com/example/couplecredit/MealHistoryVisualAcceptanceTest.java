package com.example.couplecredit;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowInsetsController;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.CalorieActivity;
import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.widget.MealPhotoAnnotationLayout;
import com.example.couplecredit.widget.MealPhotoAnnotationView;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.Assert.*;

/**
 * Replay only on the isolated AVD with the companion read-only HTTP fixture server.
 * No bitmap injection, analyze, save, update or delete call is made by this test.
 * Run twice externally (font_scale=1 and 2); production rendering is not reconfigured in-process.
 */
@RunWith(AndroidJUnit4.class)
public class MealHistoryVisualAcceptanceTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Gson gson = new Gson();
    private String base;
    private AuthApiModels.MealRecord fixture;
    private File output;
    private View lastRoot;

    @Rule public final TestWatcher failureEvidence = new TestWatcher() {
        @Override protected void failed(Throwable error, Description description) {
            try { capture("FAIL-" + description.getMethodName(), lastRoot); } catch (Throwable ignored) { }
            try {
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("test", description.getMethodName());
                failure.put("failure", error.toString());
                writeJson("FAIL-" + description.getMethodName(), failure);
            } catch (Throwable ignored) { }
        }
    };

    @Before public void requireIsolatedReadOnlyFixture() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        base = args.getString("meal_fixture_base");
        org.junit.Assume.assumeNotNull("Use the fixture-only runner, never a production session", base);
        assertTrue("Only Android emulator host-loopback HTTP is accepted",
                base.matches("http://10\\.0\\.2\\.2:[0-9]{1,5}"));
        assertEquals("The real image/API client must also point at the fixture server", base,
                ApiConfigManager.getBaseUrl(instrumentation.getTargetContext()));
        String expectedFont = args.getString("meal_fixture_font");
        assertNotNull("Runner must state the actual external font setting", expectedFont);
        assertEquals("The launched native resources must use the requested font scale",
                Float.parseFloat(expectedFont), instrumentation.getTargetContext().getResources()
                        .getConfiguration().fontScale, .01f);
        JsonObject identity = gson.fromJson(httpGet("/__fixture/identity"), JsonObject.class);
        assertEquals("meal-history-read-only-v1", identity.get("kind").getAsString());
        String tag = args.getString("meal_fixture_tag", "unlabelled");
        assertTrue(tag.matches("[A-Za-z0-9_-]{1,80}"));
        output = new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "meal-history-acceptance/" + tag);
        assertTrue(output.isDirectory() || output.mkdirs());
        fixture = gson.fromJson(httpGet("/__fixture/record"), AuthApiModels.MealRecord.class);
        assertNotNull(fixture);
        assertEquals("The real RGBA fixture is intentionally a three-food gate", 3, fixture.items.size());
        assertNotNull(fixture.imageUrl);
        for (AuthApiModels.MealRecordItem item : fixture.items) {
            assertTrue(item.itemId.matches("[a-f0-9]{16}"));
            assertTrue(item.visual.isReady());
            assertTrue(item.visual.cutoutUrl.startsWith("/uploads/"));
        }
    }

    @Test public void realHttpHistoryPhotoLabelsAndRowsAreBoundToSavedIds() throws Exception {
        String inputBefore = gson.toJson(fixture);
        try (ActivityScenario<CalorieActivity> scenario = ActivityScenario.launch(CalorieActivity.class)) {
            try {
            awaitSummary(scenario);
            AtomicReference<AuthApiModels.MealRecord> actualSavedRecord = new AtomicReference<>();
            scenario.onActivity(activity -> actualSavedRecord.set(((AuthApiModels.CalorieSummaryData)
                    field(activity, "currentSummary")).records.get(0)));
            String savedBefore = gson.toJson(actualSavedRecord.get());
            captureHome(scenario, "home-real-summary");
            clickRecordCard(scenario);
            View root = detailRoot();
            lastRoot = root;
            MealPhotoAnnotationView photo = root.findViewById(R.id.iv_meal_detail_photo);
            awaitRealImages(photo);
            capture("history-photo-three-foods", root);
            assertPhotoGeometry(photo, "history-photo-geometry");
            assertRows(root, fixture);
            Map<String, Integer> virtualIds = virtualIds(photo);

            // Activate the actual image label touch target, then verify the production row callback.
            String firstId = fixture.items.get(0).itemId;
            onMain(() -> {
                MealPhotoAnnotationLayout.Label label = labelFor(photo, firstId);
                assertNotNull("Every real food needs a drawn label", label);
                touch(photo, (label.bounds.left + label.bounds.right) / 2,
                        (label.bounds.top + label.bounds.bottom) / 2);
                assertEquals(firstId, field(photo, "selectedItemId"));
                assertOnlySelectedRow(root, 0);
            });
            scrollTo(root.findViewById(R.id.ll_meal_detail_items));
            capture("history-three-ingredient-rows-first-selected", root);

            // A row click must resolve its stable ID, independent of the label's spatial order.
            View secondRow = ((LinearLayout) root.findViewById(R.id.ll_meal_detail_items)).getChildAt(1);
            scrollTo(secondRow);
            onView(withText(fixture.items.get(1).name)).inRoot(isDialog()).perform(click());
            waitUntil("Second row selection must reach the photo's stable item ID", () ->
                    fixture.items.get(1).itemId.equals(field(photo, "selectedItemId")));
            onMain(() -> assertOnlySelectedRow(root, 1));
            scrollTop(root);
            capture("history-photo-second-selected", root);
            assertPhotoGeometry(photo, "history-photo-selected-geometry");
            onMain(() -> {
                assertEquals("Selecting/reordering labels must retain the same virtual IDs", virtualIds, virtualIds(photo));
                assertAccessibleCalories(photo, fixture.items.get(0).name, plain(fixture.items.get(0).kcal) + "千卡");
                AccessibilityNodeProvider provider = photo.getAccessibilityNodeProvider();
                assertTrue("A previously exposed virtual ID must still activate that same saved food",
                        provider.performAction(virtualIds.get(firstId), AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals(firstId, field(photo, "selectedItemId"));
                assertOnlySelectedRow(root, 0);
            });
            scrollTop(root);
            dragPhotoAndAssertNoSelection(root, photo, firstId);
            scrollTop(root);
            capture("history-after-real-scroll-stable-selection", root);

            scrollTo(root.findViewById(R.id.btn_meal_detail_close));
            onView(withId(R.id.btn_meal_detail_close)).inRoot(isDialog())
                    .check(matches(isDisplayed())).perform(click());
            onView(withId(R.id.meal_detail_root)).check(doesNotExist());
            assertEquals("Read-only review must not mutate the source record", inputBefore, gson.toJson(fixture));
            assertEquals("The real production dialog must leave its actual bound saved-record object unchanged",
                    savedBefore, gson.toJson(actualSavedRecord.get()));
            assertEquals("Server-side fixture remains byte-for-byte semantically unchanged",
                    inputBefore, gson.toJson(gson.fromJson(httpGet("/__fixture/record"), AuthApiModels.MealRecord.class)));
            } catch (Exception | AssertionError error) {
                captureAtFailure("history-current-failure");
                throw error;
            }
        }
    }

    @Test public void zeroAndUnknownStayDistinctAndReorderedRowsSelectStableIds() throws Exception {
        AuthApiModels.MealRecord copy = gson.fromJson(gson.toJson(fixture), AuthApiModels.MealRecord.class);
        Collections.reverse(copy.items);
        copy.items.get(0).kcal = 0d;
        copy.items.get(0).grams = 0;
        copy.items.get(0).count = 0d;
        copy.items.get(0).unit = "个";
        copy.items.get(1).kcal = null;
        copy.items.get(1).grams = 0;
        copy.items.get(1).count = null;
        String before = gson.toJson(copy);
        try (ActivityScenario<CalorieActivity> scenario = ActivityScenario.launch(CalorieActivity.class)) {
            try {
            awaitSummary(scenario);
            scenario.onActivity(activity -> invokeDetail(activity, copy));
            View root = detailRoot();
            lastRoot = root;
            MealPhotoAnnotationView photo = root.findViewById(R.id.iv_meal_detail_photo);
            awaitRealImages(photo);
            capture("history-zero-unknown-photo", root);
            assertPhotoGeometry(photo, "history-zero-unknown-geometry");
            assertRows(root, copy);
            LinearLayout rows = root.findViewById(R.id.ll_meal_detail_items);
            onMain(() -> {
                assertEquals("0 kcal", text(rows.getChildAt(0), R.id.tv_detail_row_kcal));
                assertEquals("0 个", text(rows.getChildAt(0), R.id.tv_detail_row_meta));
                assertEquals("— kcal", text(rows.getChildAt(1), R.id.tv_detail_row_kcal));
                assertEquals("份量待补", text(rows.getChildAt(1), R.id.tv_detail_row_meta));
                assertAccessibleCalories(photo, copy.items.get(0).name, "0千卡");
                assertAccessibleCalories(photo, copy.items.get(1).name, "热量待估");
            });
            scrollTo(rows.getChildAt(0));
            onView(withText(copy.items.get(0).name)).inRoot(isDialog()).perform(click());
            waitUntil("Reordered row must select its own saved itemId", () ->
                    copy.items.get(0).itemId.equals(field(photo, "selectedItemId")));
            onMain(() -> assertOnlySelectedRow(root, 0));
            scrollTo(rows);
            capture("history-zero-unknown-rows", root);
            scrollTop(root);
            onView(withId(R.id.btn_meal_detail_back)).inRoot(isDialog())
                    .check(matches(isDisplayed())).perform(click());
            onView(withId(R.id.meal_detail_root)).check(doesNotExist());
            assertEquals("Viewing/selecting must preserve nullable/zero fields and visuals", before, gson.toJson(copy));
            } catch (Exception | AssertionError error) {
                captureAtFailure("zero-unknown-current-failure");
                throw error;
            }
        }
    }

    /**
     * Quantifies the approved 851px-wide reference on the native rendered layout. At font 1,
     * the complete 792px photo is scaled to the actual width; the status bar is inside it.
     * Font 2 deliberately uses readability/reachability gates instead of forcing font-1 sizes.
     */
    @Test public void historyReferenceProportionsAndLargeTextRemainReadable() throws Exception {
        String before = gson.toJson(fixture);
        try (ActivityScenario<CalorieActivity> scenario = ActivityScenario.launch(CalorieActivity.class)) {
            try {
                awaitSummary(scenario);
                clickRecordCard(scenario);
                View root = detailRoot();
                lastRoot = root;
                MealPhotoAnnotationView photo = root.findViewById(R.id.iv_meal_detail_photo);
                awaitRealImages(photo);
                scrollTop(root);
                capture("fidelity-reference-top", root);
                assertPhotoGeometry(photo, "fidelity-three-labels-real-http");
                assertHistoryFidelity(root, photo);
                assertRows(root, fixture);

                LinearLayout rows = root.findViewById(R.id.ll_meal_detail_items);
                for (int i = 0; i < rows.getChildCount(); i++) {
                    View row = rows.getChildAt(i);
                    scrollTo(row);
                    onMain(() -> {
                        assertTextNotClipped(row.findViewById(R.id.tv_detail_row_name));
                        assertTextNotClipped(row.findViewById(R.id.tv_detail_row_kcal));
                        assertTextNotClipped(row.findViewById(R.id.tv_detail_row_meta));
                        assertFullyVisible(row.findViewById(R.id.tv_detail_row_name));
                        assertFullyVisible(row.findViewById(R.id.tv_detail_row_kcal));
                        assertFullyVisible(row.findViewById(R.id.tv_detail_row_meta));
                    });
                    capture("fidelity-readable-row-" + i, root);
                }
                View close = root.findViewById(R.id.btn_meal_detail_close);
                scrollTo(close);
                onMain(() -> {
                    assertFullyVisible(close);
                    assertTextNotClipped((TextView) close);
                    assertEquals(fixture.title, text(root, R.id.tv_meal_detail_record_title));
                });
                capture("fidelity-reachable-footer", root);
                onView(withId(R.id.btn_meal_detail_close)).inRoot(isDialog()).perform(click());
                onView(withId(R.id.meal_detail_root)).check(doesNotExist());
                assertEquals("Proportion/readability inspection must preserve the saved fixture", before, gson.toJson(fixture));
            } catch (Exception | AssertionError error) {
                captureAtFailure("fidelity-current-failure");
                throw error;
            }
        }
    }

    private void assertHistoryFidelity(View root, MealPhotoAnnotationView photo) throws Exception {
        Map<String, Object> evidence = new LinkedHashMap<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        onMain(() -> {
            try {
                float density = root.getResources().getDisplayMetrics().density;
                float font = root.getResources().getConfiguration().fontScale;
                boolean normal = Math.abs(font - 1f) < .01f;
                View hero = root.findViewById(R.id.meal_detail_hero);
                View header = root.findViewById(R.id.meal_detail_header);
                View back = root.findViewById(R.id.btn_meal_detail_back);
                LinearLayout summary = root.findViewById(R.id.meal_detail_summary);
                View calorieCard = summary.getChildAt(0);
                LinearLayout rows = root.findViewById(R.id.ll_meal_detail_items);
                WindowInsetsCompat windowInsets = ViewCompat.getRootWindowInsets(root);
                assertNotNull("Measure the actual applied window insets", windowInsets);
                Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                Rect photoRect = screenRect(photo), headerRect = screenRect(header);
                float actualFullPhotoHeight = photoRect.height() / density;
                float expectedFullPhotoHeight = photo.getWidth() * (792f / 851f) / density;
                evidence.put("reference", "approved-history-reference.png (851x1847)");
                evidence.put("measurementDefinition", "v8.1-full-photo-includes-status-inset");
                evidence.put("referenceFullPhotoHeightToWidthRatio", 792f / 851f);
                evidence.put("actualFullPhotoHeightToWidthRatio", (float) photoRect.height() / photo.getWidth());
                evidence.put("fontScale", font);
                evidence.put("density", density);
                evidence.put("systemInsetsPx", new int[]{bars.left, bars.top, bars.right, bars.bottom});
                evidence.put("normalFontProportionGateApplied", normal);
                evidence.put("fullPhotoHeightDp", actualFullPhotoHeight);
                evidence.put("referenceFullPhotoHeightAtActualWidthDp", expectedFullPhotoHeight);
                evidence.put("fullPhotoRelativeError", Math.abs(actualFullPhotoHeight / expectedFullPhotoHeight - 1));
                evidence.put("statusInsetIsWithinFullPhoto", true);
                evidence.put("root", viewGeometry(root, root));
                evidence.put("photo", viewGeometry(root, photo));
                evidence.put("hero", viewGeometry(root, hero));
                evidence.put("header", viewGeometry(root, header));
                evidence.put("back", viewGeometry(root, back));
                evidence.put("summaryContainer", viewGeometry(root, summary));
                evidence.put("calorieCard", viewGeometry(root, calorieCard));
                evidence.put("itemsTitle", viewGeometry(root, root.findViewById(R.id.tv_meal_detail_items_title)));
                evidence.put("rowsContainer", viewGeometry(root, rows));
                evidence.put("recordTitle", viewGeometry(root, root.findViewById(R.id.tv_meal_detail_record_title)));
                evidence.put("macros", viewGeometry(root, root.findViewById(R.id.tv_meal_detail_macros)));
                evidence.put("footer", viewGeometry(root, root.findViewById(R.id.btn_meal_detail_close)));
                List<Map<String, Object>> rowEvidence = new ArrayList<>();
                evidence.put("rows", rowEvidence);
                for (int i = 0; i < rows.getChildCount(); i++) {
                    View row = rows.getChildAt(i);
                    Map<String, Object> item = viewGeometry(root, row);
                    item.put("itemId", fixture.items.get(i).itemId);
                    item.put("name", text(row, R.id.tv_detail_row_name));
                    item.put("calories", text(row, R.id.tv_detail_row_kcal));
                    item.put("quantity", text(row, R.id.tv_detail_row_meta));
                    item.put("thumbnail", viewGeometry(root, row.findViewById(R.id.iv_detail_row_photo)));
                    rowEvidence.add(item);
                }
                MealPhotoAnnotationLayout.Result layout = (MealPhotoAnnotationLayout.Result) field(photo, "layout");
                List<Map<String, Object>> labelEvidence = new ArrayList<>();
                evidence.put("labels", labelEvidence);
                for (MealPhotoAnnotationLayout.Label label : layout.labels) labelEvidence.add(labelTextFitEvidence(photo, label));
                assertTrue("Edge-to-edge photo must actually draw behind the status bar", Math.abs(photoRect.top) <= 2);
                assertEquals("The photo and hero must share the screen origin", screenRect(hero).top, photoRect.top);
                assertTrue("Status bar inset is measured, never inferred from screen density", bars.top > 0);
                assertTrue("Header must add the status inset once and retain a small content gap",
                        header.getPaddingTop() >= bars.top + 8 * density - 1
                                && header.getPaddingTop() <= bars.top + 20 * density + 1);
                assertTrue("Header back control must clear the real status/cutout inset",
                        screenRect(back).top >= bars.top);
                assertTrue("Header must stay inside the actual photo", headerRect.bottom <= photoRect.bottom);
                assertTextNotClipped(root.findViewById(R.id.tv_meal_detail_title));
                assertTextNotClipped(root.findViewById(R.id.tv_meal_detail_total));
                assertTextNotClipped(root.findViewById(R.id.tv_meal_detail_source));
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController controller = root.getWindowInsetsController();
                    assertNotNull(controller);
                    int appearance = controller.getSystemBarsAppearance();
                    evidence.put("systemBarsAppearance", appearance);
                    assertEquals("Photo header requires light status-bar glyphs", 0,
                            appearance & WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
                }
                if (normal) {
                    assertEquals("Full photo including the status area must match 792/851 of the actual width within 3% plus rounding",
                            expectedFullPhotoHeight, actualFullPhotoHeight, expectedFullPhotoHeight * .03f + 1 / density);
                    assertTrue("Normal-font calorie summary must remain near the reference's 97dp block",
                            calorieCard.getHeight() / density <= 102f + 1 / density);
                    TextView footer = root.findViewById(R.id.btn_meal_detail_close);
                    Rect footerVisible = new Rect();
                    boolean fullyVisible = footer.getGlobalVisibleRect(footerVisible)
                            && footerVisible.height() >= footer.getHeight() - 1;
                    evidence.put("initialFooterFullyVisible", fullyVisible);
                    if ((float) root.getHeight() / photo.getWidth() >= 1847f / 851f) {
                        assertTrue("Reference-shaped portrait must show the full primary button on the first screen",
                                fullyVisible);
                        assertTextNotClipped(footer);
                    }
                    assertTrue("Primary button keeps a 48dp touch height", footer.getHeight() / density >= 48f);
                }
                assertTrue("Saved record title must follow the complete ingredient list",
                        screenRect(root.findViewById(R.id.tv_meal_detail_record_title)).top >= screenRect(rows).bottom);
                for (int i = 0; i < rows.getChildCount(); i++) {
                    View row = rows.getChildAt(i), thumb = row.findViewById(R.id.iv_detail_row_photo);
                    if (normal) {
                        assertEquals("Normal-font food row should be 70dp, allowing genuine quantities and a divider",
                                70f, row.getHeight() / density, 8f + 1 / density);
                        assertEquals("Reference thumbnail remains 60dp wide", 60f, thumb.getWidth() / density, 1f);
                        assertEquals("Reference thumbnail is a landscape crop, 54dp tall", 54f, thumb.getHeight() / density, 1f);
                    }
                }
                for (int i = 0; i < layout.labels.size(); i++) {
                    MealPhotoAnnotationLayout.Label label = layout.labels.get(i);
                    Map<String, Object> item = labelEvidence.get(i);
                    assertEquals("Complete calorie digits and kcal unit must fit the actual drawn card at either font scale",
                            Boolean.TRUE, item.get("completeCalorieRunFits"));
                    assertEquals("All three short saved food names must fit the actual drawn cards at either font scale",
                            Boolean.TRUE, item.get("completeNameRunFits"));
                    if (normal) {
                        assertTrue("Reference calorie cards must not return to the oversized 94dp design",
                                label.bounds.width() / density <= 82f);
                        assertTrue("Reference calorie cards should remain a compact 44-48dp block",
                                label.bounds.height() / density >= 40f && label.bounds.height() / density <= 51f);
                    }
                }
            } catch (Throwable error) { failure.set(error); }
        });
        writeJson("fidelity-native-metrics", evidence);
        if (failure.get() != null) {
            if (failure.get() instanceof AssertionError) throw (AssertionError) failure.get();
            throw new RuntimeException(failure.get());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> labelTextFitEvidence(MealPhotoAnnotationView photo, MealPhotoAnnotationLayout.Label label) {
        FoodVisionModels.AnalysisItem item = null;
        for (FoodVisionModels.AnalysisItem candidate : (List<FoodVisionModels.AnalysisItem>) field(photo, "items")) {
            if (label.id.equals(candidate.itemId)) item = candidate;
        }
        assertNotNull(item);
        float density = photo.getResources().getDisplayMetrics().density;
        float scaledDensity = ((Number) field(photo, "scaledDensity")).floatValue();
        float padding = ((Number) field(photo, "CARD_HORIZONTAL_DP")).floatValue() * density;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(((Number) field(photo, "CARD_NUMBER_SP")).floatValue() * scaledDensity);
        float requiredNumberWidth = paint.measureText(plain(item.kcal));
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        paint.setTextSize(((Number) field(photo, "CARD_UNIT_SP")).floatValue() * scaledDensity);
        requiredNumberWidth += ((Number) field(photo, "CARD_UNIT_GAP_DP")).floatValue() * density + paint.measureText("kcal");
        paint.setTextSize(((Number) field(photo, "CARD_NAME_SP")).floatValue() * scaledDensity);
        float requiredNameWidth = paint.measureText(item.label());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("itemId", label.id);
        result.put("name", item.label());
        result.put("calorieText", plain(item.kcal) + " kcal");
        result.put("boundsPx", new float[]{label.bounds.left, label.bounds.top, label.bounds.right, label.bounds.bottom});
        result.put("sizeDp", new float[]{label.bounds.width() / density, label.bounds.height() / density});
        result.put("requiredCalorieRunPx", requiredNumberWidth);
        result.put("requiredNameRunPx", requiredNameWidth);
        result.put("completeCalorieRunFits", requiredNumberWidth + padding * 2 <= label.bounds.width() + 1);
        result.put("completeNameRunFits", requiredNameWidth + padding * 2 <= label.bounds.width() + 1);
        return result;
    }

    private Map<String, Object> viewGeometry(View root, View view) {
        float density = view.getResources().getDisplayMetrics().density;
        Rect bounds = screenRect(view);
        ScrollView scroll = root.findViewById(R.id.scroll_meal_detail);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("visibility", view.getVisibility());
        result.put("screenBoundsPx", new int[]{bounds.left, bounds.top, bounds.right, bounds.bottom});
        result.put("contentTopPx", bounds.top + (scroll == null ? 0 : scroll.getScrollY()));
        result.put("sizeDp", new float[]{view.getWidth() / density, view.getHeight() / density});
        result.put("paddingPx", new int[]{view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(), view.getPaddingBottom()});
        return result;
    }

    private static Rect screenRect(View view) {
        int[] origin = new int[2];
        view.getLocationOnScreen(origin);
        return new Rect(origin[0], origin[1], origin[0] + view.getWidth(), origin[1] + view.getHeight());
    }

    private static void assertFullyVisible(View view) {
        Rect visible = new Rect();
        assertTrue("Native target must be reachable after scrolling", view.getGlobalVisibleRect(visible));
        assertTrue("Native target must be completely visible after scrolling",
                visible.width() >= view.getWidth() - 1 && visible.height() >= view.getHeight() - 1);
    }

    private static void assertTextNotClipped(TextView text) {
        assertNotNull(text);
        assertNotNull("Text must have an actual native Layout", text.getLayout());
        assertTrue("Text must have usable width", text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight() > 0);
        for (int line = 0; line < text.getLayout().getLineCount(); line++) {
            assertEquals("Saved text must not be ellipsized: " + text.getText(), 0, text.getLayout().getEllipsisCount(line));
            assertTrue("Saved text must fit its native width: " + text.getText(), text.getLayout().getLineMax(line)
                    <= text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight() + 1);
        }
        assertTrue("Saved text must fit its native height: " + text.getText(), text.getLayout().getHeight()
                <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }

    @Test public void homeSummaryAndEntryClicksOpenInputsWithoutSubmitting() throws Exception {
        try (ActivityScenario<CalorieActivity> scenario = ActivityScenario.launch(CalorieActivity.class)) {
            try {
            awaitSummary(scenario);
            scenario.onActivity(activity -> {
                AuthApiModels.CalorieSummaryData summary = (AuthApiModels.CalorieSummaryData) field(activity, "currentSummary");
                assertEquals(plain(summary.totalCalories) + " kcal", text(activity.getWindow().getDecorView(), R.id.tv_calorie_total));
                assertTrue(text(activity.getWindow().getDecorView(), R.id.tv_calorie_goal_summary).contains(plain(summary.dailyGoal) + " kcal"));
                ProgressBar progress = activity.findViewById(R.id.progress_calorie_total);
                assertEquals((int) Math.round(Math.min(100, summary.progress)), progress.getProgress());
                assertEquals(plain(summary.sourceTotals.eatOut) + " kcal", text(activity.getWindow().getDecorView(), R.id.tv_calorie_source_eat_out));
                RecyclerView records = activity.findViewById(R.id.rv_calorie_records);
                assertEquals(1, records.getAdapter().getItemCount());
            });
            captureHome(scenario, "home-binding-and-entry-layout");
            AtomicReference<View> dateBack = new AtomicReference<>();
            scenario.onActivity(activity -> dateBack.set(activity.findViewById(R.id.btn_prev_date)));
            scrollTo(dateBack.get());
            onView(withId(R.id.btn_prev_date)).perform(click());
            awaitSummary(scenario, LocalDate.now().minusDays(1));
            scenario.onActivity(activity -> {
                LocalDate yesterday = LocalDate.now().minusDays(1);
                String pattern = yesterday.getYear() == LocalDate.now().getYear() ? "M月d日 · E" : "yyyy年M月d日 · E";
                assertEquals(yesterday.format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA)),
                        text(activity.getWindow().getDecorView(), R.id.tv_calorie_date_subtitle));
                assertEquals("当天摄入", text(activity.getWindow().getDecorView(), R.id.tv_calorie_intake_label));
            });
            captureHome(scenario, "home-yesterday-real-date-binding");
            onView(withId(R.id.btn_next_date)).perform(click());
            awaitSummary(scenario);
            for (int id : new int[]{R.id.btn_record_manual, R.id.btn_record_eat_out}) {
                AtomicReference<View> entry = new AtomicReference<>();
                scenario.onActivity(activity -> entry.set(activity.findViewById(id)));
                scrollTo(entry.get());
                onView(withId(id)).check(matches(isDisplayed())).perform(click());
                onView(withId(R.id.tv_dialog_calorie_record_title)).inRoot(isDialog()).check(matches(withText(
                        id == R.id.btn_record_manual ? "手动记录" : "记录外食")));
                onView(withId(R.id.et_calorie_value)).inRoot(isDialog()).check(matches(withText("")));
                capture(id == R.id.btn_record_manual ? "home-manual-input" : "home-eat-out-input", dialogRoot(R.id.et_calorie_value));
                pressBack();
                onView(withId(R.id.btn_save_calorie_record)).check(doesNotExist());
            }
            Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(FoodAiActivity.class.getName(), null, false);
            try {
                AtomicReference<View> entry = new AtomicReference<>();
                scenario.onActivity(activity -> entry.set(activity.findViewById(R.id.btn_record_ai)));
                scrollTo(entry.get());
                onView(withId(R.id.btn_record_ai)).check(matches(isDisplayed())).perform(click());
                Activity input = instrumentation.waitForMonitorWithTimeout(monitor, 10000);
                assertNotNull("Photo entry should open the real FoodAiActivity input", input);
                lastRoot = input.getWindow().getDecorView();
                capture("home-photo-input-no-inference", lastRoot);
                onMain(input::finish);
            } finally {
                instrumentation.removeMonitor(monitor);
            }
            awaitSummary(scenario);
            JsonObject stats = gson.fromJson(httpGet("/__fixture/stats"), JsonObject.class);
            assertEquals("Opening inputs must not attempt a business write or analyze", 0,
                    stats.get("businessWriteAttempts").getAsInt());
            writeJson("home-entry-read-only-network", stats);
            } catch (Exception | AssertionError error) {
                captureAtFailure("home-current-failure");
                throw error;
            }
        }
    }

    @Test public void homeEdgeBindingKeepsUnknownValuesAndFallbacksHonest() throws Exception {
        AuthApiModels.MealRecord noPhoto = gson.fromJson(gson.toJson(fixture), AuthApiModels.MealRecord.class);
        noPhoto.id += 1;
        noPhoto.title = "无图边界样例";
        noPhoto.imageUrl = null;
        noPhoto.proteinG = 12d;
        noPhoto.fatG = null;
        noPhoto.carbG = 0d;
        noPhoto.items.get(0).kcal = 0d;
        noPhoto.items.get(1).kcal = null;
        AuthApiModels.MealRecord failedPhoto = gson.fromJson(gson.toJson(fixture), AuthApiModels.MealRecord.class);
        failedPhoto.id += 2;
        failedPhoto.title = "照片失败边界样例";
        failedPhoto.imageUrl = "/uploads/meal_fixture_missing.jpg";
        AuthApiModels.CalorieSummaryData edge = new AuthApiModels.CalorieSummaryData();
        edge.dailyGoal = 1730;
        edge.totalCalories = edge.dailyGoal + 125.5;
        edge.progress = edge.totalCalories / edge.dailyGoal * 100;
        edge.sourceTotals = null;
        edge.records = Arrays.asList(noPhoto, failedPhoto);
        String inputBefore = gson.toJson(edge);
        try (ActivityScenario<CalorieActivity> scenario = ActivityScenario.launch(CalorieActivity.class)) {
            try {
            awaitSummary(scenario);
            scenario.onActivity(activity -> {
                invokeSummary(activity, edge);
                View root = activity.getWindow().getDecorView();
                assertEquals("已超出 125.5 kcal", text(root, R.id.tv_calorie_remaining));
                for (int id : new int[]{R.id.tv_calorie_source_cook, R.id.tv_calorie_source_eat_out, R.id.tv_calorie_source_manual}) {
                    assertEquals("— kcal", text(root, id));
                }
                String macros = text(root, R.id.tv_calorie_macros);
                assertTrue(macros.contains("蛋白 12g（部分）"));
                assertTrue(macros.contains("脂肪 —"));
                assertTrue(macros.contains("碳水 0g（部分）"));
                assertEquals(100, ((ProgressBar) root.findViewById(R.id.progress_calorie_total)).getProgress());
            });
            View firstCard = recordCard(scenario, 0);
            onMain(() -> {
                assertEquals(View.GONE, firstCard.findViewById(R.id.meal_photo_container).getVisibility());
                List<String> preview = descendantTexts(firstCard.findViewById(R.id.ll_meal_preview));
                assertTrue("Known zero must remain visible on the real home preview", preview.contains("0 kcal"));
                assertTrue("Unknown calories must remain unknown on the real home preview", preview.contains("— kcal"));
            });
            scrollTo(firstCard);
            captureHome(scenario, "home-edge-known-zero-unknown-and-no-photo");
            View failedCard = recordCard(scenario, 1);
            scrollTo(failedCard);
            waitUntil("Actual failed HTTP request must leave an honest photo fallback", () -> {
                AtomicReference<Boolean> failed = new AtomicReference<>(false);
                onMain(() -> failed.set("照片加载失败".equals(text(failedCard, R.id.tv_meal_photo_status))));
                return failed.get();
            });
            captureHome(scenario, "home-edge-real-http-photo-failure");
            View delete = failedCard.findViewById(R.id.btn_delete_meal);
            scrollTo(delete);
            onView(sameInstance(delete)).perform(click());
            onView(withText("删除这条记录？")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(R.id.meal_detail_root)).check(doesNotExist());
            capture("home-delete-confirm-only-no-detail", dialogRoot(android.R.id.button1));
            pressBack();
            onView(withId(R.id.meal_detail_root)).check(doesNotExist());
            assertEquals("No entry/fallback/delete-cancel action may persist or normalize the input", inputBefore, gson.toJson(edge));
            JsonObject stats = gson.fromJson(httpGet("/__fixture/stats"), JsonObject.class);
            assertEquals(0, stats.get("businessWriteAttempts").getAsInt());
            writeJson("home-edge-read-only-network", stats);
            } catch (Exception | AssertionError error) {
                captureAtFailure("home-edge-current-failure");
                throw error;
            }
        }
    }

    private void awaitSummary(ActivityScenario<CalorieActivity> scenario) throws Exception {
        awaitSummary(scenario, LocalDate.now());
    }

    private void awaitSummary(ActivityScenario<CalorieActivity> scenario, LocalDate date) throws Exception {
        waitUntil("Real GET /api/calorie/history must bind the fixture record", () -> {
            AtomicReference<Boolean> bound = new AtomicReference<>(false);
            scenario.onActivity(activity -> {
                AuthApiModels.CalorieSummaryData summary = (AuthApiModels.CalorieSummaryData) field(activity, "currentSummary");
                bound.set(summary != null && summary.records != null && summary.records.size() == 1
                        && summary.records.get(0).id == fixture.id && summary.totalCalories == fixture.calories
                        && date.toString().equals(summary.date));
                lastRoot = activity.getWindow().getDecorView();
            });
            return bound.get();
        });
    }

    private void clickRecordCard(ActivityScenario<CalorieActivity> scenario) throws Exception {
        View card = recordCard(scenario, 0);
        scrollTo(card);
        onView(withId(R.id.tv_meal_title)).check(matches(withText(fixture.title))).perform(click());
    }

    private View recordCard(ActivityScenario<CalorieActivity> scenario, int position) throws Exception {
        AtomicReference<View> card = new AtomicReference<>();
        waitUntil("Summary's actual RecyclerView card must be laid out", () -> {
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.rv_calorie_records);
                list.scrollToPosition(position);
                RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
                AuthApiModels.CalorieSummaryData summary = (AuthApiModels.CalorieSummaryData) field(activity, "currentSummary");
                String expectedTitle = summary.records.get(position).title;
                card.set(holder != null && expectedTitle.equals(text(holder.itemView, R.id.tv_meal_title)) ? holder.itemView : null);
            });
            return card.get() != null;
        });
        return card.get();
    }

    private void awaitRealImages(MealPhotoAnnotationView photo) throws Exception {
        waitUntil("Glide must load the real HTTP original and all three RGBA cutouts", () -> {
            AtomicReference<Boolean> ready = new AtomicReference<>(false);
            onMain(() -> {
                Bitmap bitmap = (Bitmap) field(photo, "baseBitmap");
                ready.set(bitmap != null && !bitmap.isRecycled() && bitmap.getWidth() >= 600
                        && bitmap.getHeight() >= 400 && photo.getLoadedCutoutCount() == 3
                        && photo.isShown() && photo.getWidth() > 0 && photo.getHeight() > 0);
            });
            return ready.get();
        });
        awaitCommittedFrame(photo);
    }

    private void assertPhotoGeometry(MealPhotoAnnotationView photo, String name) throws Exception {
        Map<String, Object> evidence = new LinkedHashMap<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        onMain(() -> {
            try {
                MealPhotoAnnotationLayout.Result layout = (MealPhotoAnnotationLayout.Result) field(photo, "layout");
                Bitmap bitmap = (Bitmap) field(photo, "baseBitmap");
                View hero = (View) photo.getParent();
                View summary = photo.getRootView().findViewById(R.id.meal_detail_summary);
                Rect localVisible = new Rect(), globalVisible = new Rect();
                boolean photoVisible = photo.getLocalVisibleRect(localVisible);
                photo.getGlobalVisibleRect(globalVisible);
                int[] photoOrigin = new int[2], summaryOrigin = new int[2];
                photo.getLocationOnScreen(photoOrigin);
                summary.getLocationOnScreen(summaryOrigin);
                float headerInset = ((Number) field(photo, "headerInsetPx")).floatValue();
                float summaryTopInPhoto = summaryOrigin[1] - photoOrigin[1];
                float visibleBottom = Math.min(localVisible.bottom, summaryTopInPhoto);
                evidence.put("fontScale", photo.getResources().getConfiguration().fontScale);
                evidence.put("viewPixels", new int[]{photo.getWidth(), photo.getHeight()});
                evidence.put("photoMeasuredPixels", new int[]{photo.getMeasuredWidth(), photo.getMeasuredHeight()});
                evidence.put("heroActualHeight", hero.getHeight());
                evidence.put("heroMeasuredHeight", hero.getMeasuredHeight());
                evidence.put("heroLayoutHeight", hero.getLayoutParams().height);
                evidence.put("headerInsetPx", headerInset);
                evidence.put("photoLocalVisibleRect", new int[]{localVisible.left, localVisible.top, localVisible.right, localVisible.bottom});
                evidence.put("photoGlobalVisibleRect", new int[]{globalVisible.left, globalVisible.top, globalVisible.right, globalVisible.bottom});
                evidence.put("photoScreenOrigin", photoOrigin);
                evidence.put("summaryScreenOrigin", summaryOrigin);
                evidence.put("summaryTopInPhotoPx", summaryTopInPhoto);
                evidence.put("basePixels", new int[]{bitmap.getWidth(), bitmap.getHeight()});
                evidence.put("loadedCutouts", photo.getLoadedCutoutCount());
                evidence.put("selectedItemId", field(photo, "selectedItemId"));
                evidence.put("layout", layout);
                assertNotNull(layout);
                assertEquals("This three-food fixture must show all three real in-photo labels, including font 2", 3, layout.labels.size());
                assertEquals("Hero LayoutParams and actual first measure must agree", hero.getLayoutParams().height, hero.getHeight());
                assertEquals("Photo must fill the actually measured hero", hero.getHeight(), photo.getHeight());
                assertTrue("Photo must be visible in the real dialog viewport", photoVisible);
                assertTrue("Summary must not cover any part of the photo", summaryTopInPhoto >= photo.getHeight());
                Set<String> ids = new HashSet<>();
                Set<Integer> colors = new HashSet<>();
                for (MealPhotoAnnotationLayout.Label label : layout.labels) {
                    assertTrue(ids.add(label.id));
                    colors.add(photo.getItemColor(label.id));
                    assertTrue("Label left/right inside actual photo", label.bounds.left >= 0 && label.bounds.right <= photo.getWidth());
                    assertTrue("Label top/bottom inside actual photo", label.bounds.top >= 0 && label.bounds.bottom <= photo.getHeight());
                    assertTrue("Complete label must be visible, below the header and above the real summary boundary",
                            label.bounds.left >= localVisible.left && label.bounds.right <= localVisible.right
                                    && label.bounds.top >= Math.max(localVisible.top, headerInset)
                                    && label.bounds.bottom <= visibleBottom);
                    assertTrue("Leader anchor inside actual photo", label.anchor.x >= 0 && label.anchor.x <= photo.getWidth()
                            && label.anchor.y >= 0 && label.anchor.y <= photo.getHeight());
                    assertTrue("Ready label must have real decoded cutout", photo.hasLoadedCutout(label.id));
                }
                assertEquals("Three foods use three different leader/card colors", 3, colors.size());
                assertTrue("Crop must perform a real fill/zoom rather than a letterboxed full image",
                        layout.crop.source.width() < .999f || layout.crop.source.height() < .999f);
                float cropAspect = bitmap.getWidth() * layout.crop.source.width() /
                        (bitmap.getHeight() * layout.crop.source.height());
                assertEquals("Image crop exactly fills the measured photo", (float) photo.getWidth() / photo.getHeight(), cropAspect, .002f);
            } catch (Throwable error) { failure.set(error); }
        });
        writeJson(name, evidence); // Preserve actual counts/crop even when the following assertion fails.
        if (failure.get() != null) {
            if (failure.get() instanceof AssertionError) throw (AssertionError) failure.get();
            throw new RuntimeException(failure.get());
        }
    }

    private void assertRows(View root, AuthApiModels.MealRecord record) {
        onMain(() -> {
            LinearLayout rows = root.findViewById(R.id.ll_meal_detail_items);
            assertEquals(record.items.size(), rows.getChildCount());
            for (int i = 0; i < record.items.size(); i++) {
                AuthApiModels.MealRecordItem item = record.items.get(i);
                View row = rows.getChildAt(i);
                assertEquals(item.name, text(row, R.id.tv_detail_row_name));
                String kcal = item.kcal == null ? "— kcal" : plain(item.kcal) + " kcal";
                assertEquals(kcal, text(row, R.id.tv_detail_row_kcal));
                if (item.grams > 0) assertTrue(text(row, R.id.tv_detail_row_meta).contains(plain(item.grams) + " g"));
                assertNotNull("Reliable food row uses a real photo thumbnail", ((android.widget.ImageView)
                        row.findViewById(R.id.iv_detail_row_photo)).getDrawable());
            }
        });
    }

    private void assertAccessibleCalories(MealPhotoAnnotationView photo, String name, String expected) {
        AccessibilityNodeProvider provider = photo.getAccessibilityNodeProvider();
        assertNotNull(provider);
        MealPhotoAnnotationLayout.Result layout = (MealPhotoAnnotationLayout.Result) field(photo, "layout");
        Map<String, Integer> virtualIds = virtualIds(photo);
        for (MealPhotoAnnotationLayout.Label label : layout.labels) {
            AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(virtualIds.get(label.id));
            if (node != null && node.getContentDescription() != null && node.getContentDescription().toString().startsWith(name + "，")) {
                assertTrue(node.getContentDescription().toString().contains(expected));
                return;
            }
        }
        fail("Missing real accessible label for " + name);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> virtualIds(MealPhotoAnnotationView photo) {
        AtomicReference<Map<String, Integer>> result = new AtomicReference<>();
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return new LinkedHashMap<>((Map<String, Integer>) field(photo, "virtualIds"));
        }
        onMain(() -> result.set(new LinkedHashMap<>((Map<String, Integer>) field(photo, "virtualIds"))));
        return result.get();
    }

    private void dragPhotoAndAssertNoSelection(View root, MealPhotoAnnotationView photo, String selectedId) throws Exception {
        Rect visible = new Rect();
        AtomicReference<Float> density = new AtomicReference<>();
        onMain(() -> {
            assertTrue(photo.getGlobalVisibleRect(visible));
            density.set(photo.getResources().getDisplayMetrics().density);
        });
        float x = visible.centerX(), y = visible.bottom - 24 * density.get();
        float endY = Math.max(visible.top + 24 * density.get(), y - 160 * density.get());
        long start = SystemClock.uptimeMillis();
        sendPointer(start, start, MotionEvent.ACTION_DOWN, x, y);
        for (int step = 1; step <= 10; step++) {
            SystemClock.sleep(16);
            sendPointer(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y + (endY - y) * step / 10);
        }
        sendPointer(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, endY);
        waitUntil("A real swipe on the photo should scroll the production detail", () -> {
            AtomicReference<Boolean> scrolled = new AtomicReference<>(false);
            onMain(() -> scrolled.set(((ScrollView) root.findViewById(R.id.scroll_meal_detail)).getScrollY() > 0));
            return scrolled.get();
        });
        onMain(() -> assertEquals("Dragging a photo is not a new food selection", selectedId, field(photo, "selectedItemId")));
    }

    private void sendPointer(long downTime, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, time, action, x, y, 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { instrumentation.sendPointerSync(event); } finally { event.recycle(); }
    }

    private List<String> descendantTexts(View view) {
        List<String> values = new ArrayList<>();
        if (view instanceof TextView) values.add(((TextView) view).getText().toString());
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) values.addAll(descendantTexts(group.getChildAt(i)));
        }
        return values;
    }

    private void assertOnlySelectedRow(View root, int target) {
        LinearLayout rows = root.findViewById(R.id.ll_meal_detail_items);
        for (int i = 0; i < rows.getChildCount(); i++) assertEquals("Selected row " + i, i == target, rows.getChildAt(i).isSelected());
    }

    private void scrollTop(View root) throws Exception {
        awaitScrollSettled(root.findViewById(R.id.scroll_meal_detail));
        onMain(() -> ((ScrollView) root.findViewById(R.id.scroll_meal_detail)).scrollTo(0, 0));
        awaitCommittedFrame(root);
    }

    private void scrollTo(View view) throws Exception {
        assertNotNull("Target must exist", view);
        onMain(() -> view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true));
        awaitCommittedFrame(view.getRootView());
    }

    private View detailRoot() { return dialogRoot(R.id.meal_detail_root); }

    private View dialogRoot(int id) {
        AtomicReference<View> root = new AtomicReference<>();
        onView(withId(id)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            root.set(id == R.id.meal_detail_root ? view : view.getRootView());
        });
        return root.get();
    }

    private void captureHome(ActivityScenario<CalorieActivity> scenario, String name) throws Exception {
        scenario.onActivity(activity -> lastRoot = activity.getWindow().getDecorView());
        capture(name, lastRoot);
    }

    private void captureAtFailure(String name) {
        try { capture("FAIL-" + name, lastRoot); } catch (Throwable ignored) { }
    }

    private void capture(String name, View root) throws Exception {
        if (output == null) return;
        if (root != null) awaitScrollSettled(root.findViewById(R.id.scroll_meal_detail));
        if (root != null && root.isAttachedToWindow()) awaitCommittedFrame(root);
        instrumentation.waitForIdleSync();
        Bitmap screenshot = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull("Capture the real composed screen", screenshot);
        try (FileOutputStream stream = new FileOutputStream(new File(output, name + ".png"))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally { screenshot.recycle(); }
    }

    private void awaitScrollSettled(View scroll) throws Exception {
        if (scroll == null || !scroll.isAttachedToWindow()) return;
        int[] previous = {-1}, stable = {0};
        waitUntil("Detail scroll should settle before composed-screen evidence", () -> {
            AtomicReference<Integer> y = new AtomicReference<>();
            onMain(() -> y.set(scroll.getScrollY()));
            stable[0] = y.get() == previous[0] ? stable[0] + 1 : 0;
            previous[0] = y.get();
            return stable[0] >= 3;
        });
    }

    /** Two actual draws, followed by renderer frame commit (API 29+), prevent stale pre-dialog captures. */
    private void awaitCommittedFrame(View view) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        onMain(() -> {
            assertTrue("Capture target must be attached and visible", view.isAttachedToWindow() && view.isShown());
            ViewTreeObserver observer = view.getViewTreeObserver();
            final int[] draws = {0};
            ViewTreeObserver.OnDrawListener listener = new ViewTreeObserver.OnDrawListener() {
                @Override public void onDraw() {
                    if (++draws[0] < 2) {
                        view.postOnAnimation(view::invalidate);
                        return;
                    }
                    view.post(() -> {
                        if (observer.isAlive()) observer.removeOnDrawListener(this);
                        if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated()) {
                            view.getViewTreeObserver().registerFrameCommitCallback(latch::countDown);
                            view.invalidate();
                        } else view.postOnAnimation(() -> view.postOnAnimation(latch::countDown));
                    });
                }
            };
            observer.addOnDrawListener(listener);
            view.invalidate();
        });
        assertTrue("A real visible frame must be drawn and committed before evidence", latch.await(6, TimeUnit.SECONDS));
    }

    private interface Probe { boolean ready() throws Exception; }
    private void waitUntil(String message, Probe probe) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 15000;
        do {
            if (probe.ready()) return;
            SystemClock.sleep(75);
        } while (SystemClock.uptimeMillis() < deadline);
        fail(message);
    }

    private void writeJson(String name, Object data) throws Exception {
        if (output == null) return;
        try (FileOutputStream stream = new FileOutputStream(new File(output, name + ".json"))) {
            stream.write(gson.toJson(data).getBytes(StandardCharsets.UTF_8));
        }
    }

    private String httpGet(String path) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setRequestMethod("GET");
        try {
            assertEquals("Read-only fixture GET " + path, 200, connection.getResponseCode());
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
                return bytes.toString(StandardCharsets.UTF_8.name());
            }
        } finally { connection.disconnect(); }
    }

    private static String text(View root, int id) { return ((TextView) root.findViewById(id)).getText().toString(); }
    private static String plain(double value) { return com.example.couplecredit.api.FoodVisionModels.formatNumber(value); }
    private void onMain(Runnable action) { instrumentation.runOnMainSync(action); }
    private static Object field(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (Exception error) { throw new AssertionError("Cannot inspect actual " + name, error); }
    }

    private static MealPhotoAnnotationLayout.Label labelFor(MealPhotoAnnotationView photo, String id) {
        MealPhotoAnnotationLayout.Result layout = (MealPhotoAnnotationLayout.Result) field(photo, "layout");
        for (MealPhotoAnnotationLayout.Label label : layout.labels) if (id.equals(label.id)) return label;
        return null;
    }

    private static void invokeDetail(CalorieActivity activity, AuthApiModels.MealRecord record) {
        try {
            Method method = CalorieActivity.class.getDeclaredMethod("showRecordDetail", AuthApiModels.MealRecord.class);
            method.setAccessible(true);
            method.invoke(activity, record);
        } catch (Exception error) { throw new AssertionError("Cannot open the production saved-record dialog", error); }
    }

    private static void invokeSummary(CalorieActivity activity, AuthApiModels.CalorieSummaryData summary) {
        try {
            Method method = CalorieActivity.class.getDeclaredMethod("renderSummary", AuthApiModels.CalorieSummaryData.class);
            method.setAccessible(true);
            method.invoke(activity, summary);
        } catch (Exception error) { throw new AssertionError("Cannot exercise production summary binding", error); }
    }

    private static void touch(View view, float x, float y) {
        long time = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(time, time + 1, MotionEvent.ACTION_UP, x, y, 0);
        try {
            assertTrue(view.dispatchTouchEvent(down));
            assertTrue(view.dispatchTouchEvent(up));
        } finally { down.recycle(); up.recycle(); }
    }
}
