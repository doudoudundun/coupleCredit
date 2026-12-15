package com.example.couplecredit;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.ScrollView;
import androidx.recyclerview.widget.RecyclerView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.widget.FoodAnnotationView;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

/** Local model-result replay that leaves the real confirmation UI open for independent GUI review. */
@RunWith(AndroidJUnit4.class)
public class FoodNoshManualReviewTest {
    private static final String ARG_DIR = "food_review_dir";
    private static final String ARG_TAG = "food_review_tag";
    private static final String ARG_HOLD_SECONDS = "food_review_hold_seconds";

    @Test public void prepareLocalReplayAndHoldForManualReview() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        String dirArg = args.getString(ARG_DIR);
        String tag = args.getString(ARG_TAG);
        String holdArg = args.getString(ARG_HOLD_SECONDS, "0");
        assertNotNull("Pass a device-local fixture directory using " + ARG_DIR, dirArg);
        assertNotNull("Pass an evidence folder name using " + ARG_TAG, tag);
        assertTrue("Evidence tag must be a simple local folder name", tag.matches("food-review-[A-Za-z0-9_-]+"));
        int holdSeconds;
        try {
            holdSeconds = Integer.parseInt(holdArg);
        } catch (NumberFormatException error) {
            throw new AssertionError(ARG_HOLD_SECONDS + " must be an integer from 0 through 300", error);
        }
        assertTrue(ARG_HOLD_SECONDS + " must be between 0 and 300", holdSeconds >= 0 && holdSeconds <= 300);

        File fixtureDir = new File(dirArg);
        assertTrue("Fixture directory does not exist: " + fixtureDir, fixtureDir.isDirectory());
        File originalFile = new File(fixtureDir, "original.jpg");
        File resultFile = new File(fixtureDir, "result.json");
        assertTrue("Missing local original.jpg: " + originalFile, originalFile.isFile());
        assertTrue("Missing local result.json: " + resultFile, resultFile.isFile());
        Bitmap original = BitmapFactory.decodeFile(originalFile.getAbsolutePath());
        assertNotNull("Local original.jpg must decode", original);
        FoodVisionModels.AnalysisResult result = readResult(resultFile);
        assertNotNull("Fixture needs a model result", result);
        assertNotNull("Fixture needs result items", result.items);
        assertFalse("Fixture result cannot be empty", result.items.isEmpty());
        result.source = "image";
        result.imageUrl = null; // Inject the local bitmap below; no URL is fetched.
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item != null) {
                item.ensureItemId();
                item.rebase();
            }
        }

        List<Bitmap> cutouts = new ArrayList<>();
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item == null || item.visual == null || !item.visual.isReady()) continue;
            String cutoutName = cutoutBasename(item.visual.cutoutUrl);
            File cutoutFile = new File(fixtureDir, cutoutName);
            assertTrue("Missing real model cutout: " + cutoutFile, cutoutFile.isFile());
            Bitmap cutout = BitmapFactory.decodeFile(cutoutFile.getAbsolutePath());
            assertNotNull("Real model cutout must decode: " + cutoutFile, cutout);
            assertTrue("Ready model cutout must retain alpha: " + cutoutFile, cutout.hasAlpha());
            cutouts.add(cutout);
        }
        assertFalse("Fixture needs at least one ready local model cutout", cutouts.isEmpty());

        File evidenceDir = new File(InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir(null), tag);
        assertTrue("Could not create evidence directory: " + evidenceDir,
                evidenceDir.isDirectory() || evidenceDir.mkdirs());
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            saveScreenshot(evidenceDir, "entry-screen.png");
            scenario.onActivity(activity -> {
                invokeApplyResult(activity, result);
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                assertNotNull("Food annotation view must exist", annotation);
                annotation.setVisibility(View.VISIBLE);
                annotation.setBaseBitmap(original);
                for (FoodVisionModels.AnalysisItem item : result.items) {
                    if (item == null || item.visual == null || !item.visual.isReady()) continue;
                    Bitmap cutout = findCutoutFor(result.items, cutouts, item);
                    annotation.setCutoutBitmap(item.ensureItemId(), item.visual.cutoutUrl, cutout);
                }
                // updateVisualStatus uses this marker only for visible page state. renderPhoto is not called.
                setField(activity, "imageUrl", "/uploads/local-food-review-only.jpg");
                invokeNoArgs(activity, "updateVisualStatus");
                activity.findViewById(R.id.food_nosh_visual_controls).setVisibility(View.VISIBLE);
                activity.findViewById(R.id.btn_food_nosh_photo).setVisibility(View.VISIBLE);
                activity.findViewById(R.id.btn_food_nosh_cutout).setVisibility(View.VISIBLE);
                activity.findViewById(R.id.section_food_ai_confirm).setVisibility(View.VISIBLE);
                activity.findViewById(R.id.food_nosh_footer).setVisibility(View.VISIBLE);
                activity.getWindow().getDecorView().requestLayout();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            saveScreenshot(evidenceDir, "initial-screen.png");
            writeReport(scenario, evidenceDir, "initial-layout.json", holdSeconds);

            if ("true".equals(args.getString("food_review_validate_list"))) {
                verifyLastRowAndEditor(scenario, result, evidenceDir);
            }

            // The app stays foreground and untouched during this interval for external CUA review.
            if (holdSeconds > 0) SystemClock.sleep(holdSeconds * 1000L);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            saveScreenshot(evidenceDir, "after-hold-screen.png");
            writeReport(scenario, evidenceDir, "after-hold-layout.json", holdSeconds);
        } finally {
            if (!original.isRecycled()) original.recycle();
            for (Bitmap cutout : cutouts) if (cutout != null && !cutout.isRecycled()) cutout.recycle();
        }
    }

    /** Exercises the actual scroll view and dialog without relying on a timed external review window. */
    private static void verifyLastRowAndEditor(ActivityScenario<FoodAiActivity> scenario,
                                               FoodVisionModels.AnalysisResult result,
                                               File evidenceDir) throws Exception {
        scenario.onActivity(activity -> activity.findViewById(R.id.btn_food_nosh_cutout).performClick());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        saveScreenshot(evidenceDir, "verified-cutout.png");
        scenario.onActivity(activity -> {
            ScrollView scroll = activity.findViewById(R.id.section_food_ai_confirm);
            scroll.setSmoothScrollingEnabled(false);
            scroll.fullScroll(View.FOCUS_DOWN);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        JsonObject geometry = new JsonObject();
        scenario.onActivity(activity -> {
            RecyclerView list = activity.findViewById(R.id.rv_food_ai_items);
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(result.items.size() - 1);
            assertNotNull("Final food row must be laid out", holder);
            View row = holder.itemView;
            View footer = activity.findViewById(R.id.food_nosh_footer);
            int[] rowLocation = new int[2], footerLocation = new int[2];
            row.getLocationOnScreen(rowLocation);
            footer.getLocationOnScreen(footerLocation);
            Rect visible = new Rect();
            assertTrue("Final food row must be visible", row.getGlobalVisibleRect(visible));
            assertTrue("Final food row must be fully visible", visible.height() >= row.getHeight() - 1);
            assertTrue("Fixed save footer must not cover the final food row",
                    rowLocation[1] + row.getHeight() <= footerLocation[1]);
            geometry.addProperty("fontScale", activity.getResources().getConfiguration().fontScale);
            geometry.addProperty("lastRowTop", rowLocation[1]);
            geometry.addProperty("lastRowBottom", rowLocation[1] + row.getHeight());
            geometry.addProperty("footerTop", footerLocation[1]);
            geometry.addProperty("itemCount", result.items.size());
            row.performClick();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        String expectedName = result.items.get(result.items.size() - 1).label();
        onView(withId(R.id.et_food_grams_name)).check(matches(withText(expectedName)));
        saveScreenshot(evidenceDir, "verified-last-row-editor.png");
        onView(withId(R.id.btn_food_grams_cancel)).perform(click());
        onView(withId(R.id.et_food_grams_name)).check(doesNotExist());
        saveScreenshot(evidenceDir, "verified-last-row-after-cancel.png");
        geometry.addProperty("lastRowName", expectedName);
        geometry.addProperty("editorCancelRoundTrip", true);
        geometry.addProperty("passed", true);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir, "verified-last-row.json"))) {
            stream.write(geometry.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static FoodVisionModels.AnalysisResult readResult(File file) throws Exception {
        JsonObject root;
        try (FileReader reader = new FileReader(file)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        }
        JsonObject payload = root.has("data") && root.get("data").isJsonObject()
                ? root.getAsJsonObject("data") : root;
        return new Gson().fromJson(payload, FoodVisionModels.AnalysisResult.class);
    }

    private static String cutoutBasename(String url) {
        assertNotNull("Ready item needs a local cutout URL", url);
        String basename = url.substring(url.lastIndexOf('/') + 1);
        assertTrue("Only controlled model meal PNG names are accepted",
                basename.matches("mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png"));
        return basename;
    }

    private static Bitmap findCutoutFor(List<FoodVisionModels.AnalysisItem> items, List<Bitmap> cutouts,
                                        FoodVisionModels.AnalysisItem wanted) {
        int index = 0;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item == null || item.visual == null || !item.visual.isReady()) continue;
            if (item == wanted) return cutouts.get(index);
            index++;
        }
        throw new AssertionError("Ready item has no corresponding local cutout");
    }

    private static void invokeApplyResult(FoodAiActivity activity, FoodVisionModels.AnalysisResult result) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("applyResult", FoodVisionModels.AnalysisResult.class);
            method.setAccessible(true);
            method.invoke(activity, result);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not load the local model replay into the real confirmation page", error);
        }
    }

    private static void invokeNoArgs(FoodAiActivity activity, String name) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not invoke " + name, error);
        }
    }

    private static void setField(FoodAiActivity activity, String name, Object value) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(activity, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not set local replay marker " + name, error);
        }
    }

    private static void saveScreenshot(File directory, String name) throws Exception {
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("Could not capture " + name, screenshot);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            assertTrue("Could not write " + name, screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            screenshot.recycle();
        }
    }

    private static void writeReport(ActivityScenario<FoodAiActivity> scenario, File directory, String name,
                                    int holdSeconds) throws Exception {
        final JsonObject[] report = {null};
        scenario.onActivity(activity -> report[0] = makeReport(activity, holdSeconds));
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            output.write(new Gson().toJson(report[0]).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static JsonObject makeReport(FoodAiActivity activity, int holdSeconds) {
        Configuration configuration = activity.getResources().getConfiguration();
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        JsonObject report = new JsonObject();
        report.addProperty("evidenceKind", "local-model-replay-only");
        report.addProperty("fontScale", configuration.fontScale);
        report.addProperty("screenWidthDp", configuration.screenWidthDp);
        report.addProperty("screenHeightDp", configuration.screenHeightDp);
        report.addProperty("density", metrics.density);
        report.addProperty("holdSeconds", holdSeconds);
        report.addProperty("capturedAtUptimeMs", SystemClock.uptimeMillis());
        View footer = activity.findViewById(R.id.food_nosh_footer);
        report.add("footer", viewEvidence(footer));
        View confirm = activity.findViewById(R.id.section_food_ai_confirm);
        report.add("confirmScroll", viewEvidence(confirm));
        com.google.gson.JsonArray texts = new com.google.gson.JsonArray();
        collectTextViews(activity.getWindow().getDecorView(), texts, activity.getResources());
        report.add("textViews", texts);
        return report;
    }

    private static void collectTextViews(View view, com.google.gson.JsonArray output,
                                         android.content.res.Resources resources) {
        if (view instanceof TextView) {
            TextView textView = (TextView) view;
            Rect visibleBounds = new Rect();
            if (textView.isShown() && textView.getGlobalVisibleRect(visibleBounds)) {
                output.add(textEvidence(textView, resources));
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectTextViews(group.getChildAt(i), output, resources);
        }
    }

    private static JsonObject textEvidence(TextView textView, android.content.res.Resources resources) {
        JsonObject row = viewEvidence(textView);
        int id = textView.getId();
        String resourceName = "no-id";
        if (id != View.NO_ID) {
            try {
                resourceName = resources.getResourceEntryName(id);
            } catch (android.content.res.Resources.NotFoundException ignored) {
                resourceName = String.format(java.util.Locale.ROOT, "#%08x", id);
            }
        }
        row.addProperty("id", resourceName);
        row.addProperty("text", textView.getText() == null ? "" : textView.getText().toString());
        row.addProperty("maxLines", textView.getMaxLines());
        android.text.Layout layout = textView.getLayout();
        com.google.gson.JsonArray lines = new com.google.gson.JsonArray();
        if (layout != null) {
            for (int line = 0; line < layout.getLineCount(); line++) {
                JsonObject lineRow = new JsonObject();
                int ellipsisCount = layout.getEllipsisCount(line);
                float lineLeft = layout.getLineLeft(line) + textView.getTotalPaddingLeft();
                float lineRight = layout.getLineRight(line) + textView.getTotalPaddingLeft();
                float contentRight = textView.getWidth() - textView.getTotalPaddingRight();
                lineRow.addProperty("line", line);
                lineRow.addProperty("ellipsisCount", ellipsisCount);
                lineRow.addProperty("ellipsized", ellipsisCount > 0);
                lineRow.addProperty("lineLeftPx", lineLeft);
                lineRow.addProperty("lineRightPx", lineRight);
                lineRow.addProperty("contentRightPx", contentRight);
                lineRow.addProperty("lineEndsWithinView", lineRight <= contentRight + 1f
                        && lineLeft >= textView.getTotalPaddingLeft() - 1f);
                lines.add(lineRow);
            }
        }
        row.add("lines", lines);
        return row;
    }

    private static JsonObject viewEvidence(View view) {
        JsonObject result = new JsonObject();
        if (view == null) {
            result.addProperty("present", false);
            return result;
        }
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        Rect bounds = new Rect(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
        Rect visibleBounds = new Rect();
        boolean visibleOnScreen = view.isShown() && view.getGlobalVisibleRect(visibleBounds);
        result.addProperty("present", true);
        result.addProperty("visibility", view.getVisibility());
        result.addProperty("visible", visibleOnScreen);
        result.addProperty("leftPx", bounds.left);
        result.addProperty("topPx", bounds.top);
        result.addProperty("rightPx", bounds.right);
        result.addProperty("bottomPx", bounds.bottom);
        result.addProperty("widthPx", view.getWidth());
        result.addProperty("heightPx", view.getHeight());
        result.addProperty("visibleLeftPx", visibleBounds.left);
        result.addProperty("visibleTopPx", visibleBounds.top);
        result.addProperty("visibleRightPx", visibleBounds.right);
        result.addProperty("visibleBottomPx", visibleBounds.bottom);
        return result;
    }
}
