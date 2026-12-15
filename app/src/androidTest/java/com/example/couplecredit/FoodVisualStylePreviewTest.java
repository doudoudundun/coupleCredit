package com.example.couplecredit;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.adapter.FoodAiItemAdapter;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.widget.FoodAnnotationLayout;
import com.example.couplecredit.widget.FoodAnnotationView;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/** Captures local real-image previews for visual review; never calls a network or save endpoint. */
@RunWith(AndroidJUnit4.class)
public class FoodVisualStylePreviewTest {
    private static final String ARG_BREAKFAST_DIR = "food_style_breakfast_dir";
    private static final String ARG_LANDSCAPE_DIR = "food_style_landscape_dir";
    private static final String ARG_TAG = "food_style_tag";

    @Test public void breakfastPortraitDefaultSelection() throws Exception {
        File directory = fixtureDir(ARG_BREAKFAST_DIR);
        FoodVisionModels.AnalysisResult result = readResult(directory);
        String selectedId = lastReady(result);
        renderPreview(directory, result, "food-style-breakfast-default.png", null, false);
        renderPreview(directory, readResult(directory), "food-style-breakfast-selected.png", selectedId, false);
    }

    @Test public void landscapeFoodMixSelection() throws Exception {
        File directory = fixtureDir(ARG_LANDSCAPE_DIR);
        FoodVisionModels.AnalysisResult result = readResult(directory);
        assertTrue("Landscape fixture should contain multiple usable cutouts", readyCount(result) >= 2);
        renderPreview(directory, result, "food-style-landscape-selected.png", firstReady(result), false);
    }

    @Test public void largeFontPhotoAndCallouts() throws Exception {
        File directory = fixtureDir(ARG_BREAKFAST_DIR);
        renderPreview(directory, readResult(directory), "food-style-font-scale-2.png", null, true);
    }

    private static void renderPreview(File directory, FoodVisionModels.AnalysisResult result,
                                      String filename, String selectedItemId, boolean largeFont) throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        String tag = arguments.getString(ARG_TAG);
        assertNotNull("A local screenshot output tag is required", tag);
        assertTrue("Screenshot output must be isolated to this preview run",
                tag.matches("root-style-[A-Za-z0-9_-]+"));

        File sourcePhoto = new File(directory, "original.jpg");
        assertTrue("Prepared photo fixture is missing", sourcePhoto.isFile());
        Bitmap photo = BitmapFactory.decodeFile(sourcePhoto.getAbsolutePath());
        assertNotNull("Prepared photo must decode on the emulator", photo);
        assertTrue("Fixture needs ready food masks", readyCount(result) > 0);
        result.imageUrl = null; // Inject only the parsed local result; no Glide/network request is made.

        List<Bitmap> cutoutBitmaps = new ArrayList<>();
        Map<String, Bitmap> cutoutById = new HashMap<>();
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item == null || item.visual == null || !item.visual.isReady()) continue;
            Bitmap cutout = BitmapFactory.decodeFile(controlledCutout(directory, item));
            assertNotNull("Every ready food must have its actual local RGBA PNG", cutout);
            assertTrue("The local food extraction must retain PNG alpha", cutout.hasAlpha());
            assertEquals(photo.getWidth(), cutout.getWidth());
            assertEquals(photo.getHeight(), cutout.getHeight());
            cutoutById.put(item.ensureItemId(), cutout);
            cutoutBitmaps.add(cutout);
        }

        ActivityScenario<FoodAiActivity> scenario = null;
        try {
            scenario = ActivityScenario.launch(FoodAiActivity.class);
            final String wantedId = selectedItemId;
            final Bitmap bitmap = photo;
            final Map<String, Bitmap> readyCutouts = cutoutById;
            scenario.onActivity(activity -> {
                result.source = "image";
                invokeResult(activity, result);
                FoodAnnotationView annotation = activity.findViewById(R.id.food_ai_annotation);
                annotation.setVisibility(View.VISIBLE);
                annotation.setBaseBitmap(bitmap);
                for (FoodVisionModels.AnalysisItem item : result.items) {
                    if (item == null || item.visual == null || !item.visual.isReady()) continue;
                    annotation.setCutoutBitmap(item.ensureItemId(), item.visual.cutoutUrl,
                            readyCutouts.get(item.ensureItemId()));
                }
                assertEquals("All fixture cutouts must be attached to their stable food IDs",
                        readyCount(result), bitmapCount(annotation));

                // Restore only the visible status/button state; renderPhoto is not called, so no URL is fetched.
                setField(activity, "imageUrl", "/uploads/style-preview.jpg");
                invokeNoArgs(activity, "updateVisualStatus");

                if (wantedId != null) {
                    setField(activity, "selectedItemId", wantedId);
                    ((FoodAiItemAdapter) field(activity, "adapter")).setSelectedItemId(wantedId);
                    annotation.setSelectedItemId(wantedId);
                }
                activity.getWindow().getDecorView().requestLayout();
            });

            if (largeFont) {
                ComponentSnapshot[] component = {null};
                scenario.onActivity(activity -> {
                    Context context = largeFontContext(activity);
                    FoodAnnotationView view = new FoodAnnotationView(context);
                    setupComponent(view, result, photo, cutoutBitmaps, selectedItemId);
                    int width = Math.round(360 * context.getResources().getDisplayMetrics().density);
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(Math.round(1800 * context.getResources().getDisplayMetrics().density),
                                    View.MeasureSpec.AT_MOST));
                    view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
                    component[0] = captureComponent(view, result.items);
                });
                assertNotNull(component[0]);
                saveComponent(tag, filename, component[0]);
            } else {
                FrameBounds bounds = waitForAnnotationLayout(scenario, readyCount(result));
                ComponentSnapshot[] component = {null};
                scenario.onActivity(activity -> component[0] = captureComponent(
                        activity.findViewById(R.id.food_ai_annotation), result.items));
                assertNotNull(component[0]);
                // Called on the instrumentation test thread after the main-thread layout has settled.
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                android.os.SystemClock.sleep(32);
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                saveScreenshot(tag, filename, bounds.ready, bounds);
                saveComponent(tag, filename, component[0]);
            }
        } finally {
            try {
                if (scenario != null) scenario.close();
            } finally {
                if (!photo.isRecycled()) photo.recycle();
                for (Bitmap cutout : cutoutBitmaps) {
                    if (cutout != null && !cutout.isRecycled()) cutout.recycle();
                }
            }
        }
    }

    /** The main thread applies the same local photo/masks/selection to either production view. */
    private static void setupComponent(FoodAnnotationView view, FoodVisionModels.AnalysisResult result,
                                       Bitmap photo, List<Bitmap> cutouts, String selectedId) {
        view.setItems(result.items);
        view.setBaseBitmap(photo);
        int bitmapIndex = 0;
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item == null || item.visual == null || !item.visual.isReady()) continue;
            view.setCutoutBitmap(item.ensureItemId(), item.visual.cutoutUrl, cutouts.get(bitmapIndex++));
        }
        if (selectedId != null) view.setSelectedItemId(selectedId);
    }

    /** Draws and extracts geometry from the production widget on its Activity/main thread. */
    private static ComponentSnapshot captureComponent(FoodAnnotationView view,
                                                      List<FoodVisionModels.AnalysisItem> items) {
        assertTrue("The production view must be measured", view.getWidth() > 0 && view.getHeight() > 0);
        FoodAnnotationLayout.Result layout = (FoodAnnotationLayout.Result) field(view, "layout");
        assertNotNull("The production photo/layout geometry must be available", layout);
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        RecordingCanvas canvas = new RecordingCanvas(bitmap);
        view.draw(canvas);

        float density = view.getResources().getDisplayMetrics().density;
        JsonObject geometry = new JsonObject();
        geometry.addProperty("coordinateSpace", "FoodAnnotationView-local pixels");
        geometry.addProperty("width", view.getWidth());
        geometry.addProperty("height", view.getHeight());
        geometry.addProperty("density", density);
        geometry.add("photo", rectJson(layout.photo));
        Object stage = optionalField(layout, "stage");
        if (stage instanceof FoodAnnotationLayout.Rect) {
            geometry.add("stage", rectJson((FoodAnnotationLayout.Rect) stage));
            geometry.addProperty("stageSource", "production-layout");
        } else {
            geometry.add("stage", viewBoundsJson(view));
            geometry.addProperty("stageSource", "legacy-view-bounds");
        }

        Set<String> emittedIds = new HashSet<>();
        JsonArray labels = new JsonArray();
        for (FoodAnnotationLayout.Label label : layout.labels) {
            JsonObject row = new JsonObject();
            row.addProperty("itemId", label.itemId);
            row.add("bounds", rectJson(label.bounds));
            Object side = optionalField(label, "side");
            if (side instanceof Number) row.addProperty("side", ((Number) side).intValue());
            else row.addProperty("side", "legacy-rail");
            Object floating = optionalField(label, "floating");
            row.addProperty("floating", floating instanceof Boolean && (Boolean) floating);
            FoodVisionModels.AnalysisItem item = findItem(items, label.itemId);
            if (item != null) {
                row.addProperty("name", item.label());
                row.addProperty("kcal", item.hasKcal() ? FoodVisionModels.formatNumber(item.kcal) : null);
                row.addProperty("status", item.visual == null ? "unavailable" : item.visual.status);
            }
            labels.add(row);
            emittedIds.add(label.itemId);
        }
        geometry.add("labels", labels);

        JsonArray located = new JsonArray();
        if (items != null) for (FoodVisionModels.AnalysisItem item : items) {
            if (item == null || item.visual == null || !item.visual.hasLocation()) continue;
            JsonObject row = new JsonObject();
            row.addProperty("itemId", item.ensureItemId());
            row.addProperty("status", item.visual.status);
            JsonObject anchor = new JsonObject();
            anchor.addProperty("x", item.visual.anchor.x);
            anchor.addProperty("y", item.visual.anchor.y);
            row.add("anchorNormalized", anchor);
            if (item.visual.isReady() && item.visual.cutoutUrl != null) {
                String basename = item.visual.cutoutUrl.substring(item.visual.cutoutUrl.lastIndexOf('/') + 1);
                assertTrue("Mask geometry must point to a controlled local fixture basename",
                        basename.matches("mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png"));
                row.addProperty("maskFile", basename);
                row.addProperty("contourCount", item.visual.contours.size());
            } else {
                row.add("maskFile", JsonNull.INSTANCE);
                row.addProperty("contourCount", 0);
            }
            row.addProperty("hasVisibleCallout", emittedIds.contains(item.ensureItemId()));
            located.add(row);
        }
        geometry.add("locatedItems", located);
        geometry.add("leaders", canvas.routesJson());
        return new ComponentSnapshot(bitmap, geometry);
    }

    private static JsonObject rectJson(FoodAnnotationLayout.Rect rect) {
        JsonObject json = new JsonObject();
        json.addProperty("left", rect.left);
        json.addProperty("top", rect.top);
        json.addProperty("right", rect.right);
        json.addProperty("bottom", rect.bottom);
        json.addProperty("width", rect.right - rect.left);
        json.addProperty("height", rect.bottom - rect.top);
        return json;
    }

    /** Optional geometry added by the redesigned app must not break previews on the baseline APK. */
    private static Object optionalField(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (NoSuchFieldException legacyLayout) {
            return null;
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static JsonObject viewBoundsJson(View view) {
        JsonObject json = new JsonObject();
        json.addProperty("left", 0);
        json.addProperty("top", 0);
        json.addProperty("right", view.getWidth());
        json.addProperty("bottom", view.getHeight());
        json.addProperty("width", view.getWidth());
        json.addProperty("height", view.getHeight());
        return json;
    }

    private static void saveComponent(String tag, String sourceFilename, ComponentSnapshot snapshot) throws Exception {
        String stem = sourceFilename.substring(0, sourceFilename.length() - ".png".length());
        File directory = outputDir(tag);
        File png = new File(directory, stem + "-annotation.png");
        File json = new File(directory, stem + ".geometry.json");
        // The main thread produced these artifacts; compressing PNG and writing either artifact is test-thread work.
        try (FileOutputStream stream = new FileOutputStream(png)) {
            assertTrue("Production component PNG should be saved locally",
                    snapshot.bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
        }
        try (FileOutputStream stream = new FileOutputStream(json)) {
            stream.write(snapshot.geometry.toString().getBytes(StandardCharsets.UTF_8));
        } finally {
            snapshot.bitmap.recycle();
        }
        JsonArray leaders = snapshot.geometry.getAsJsonArray("leaders");
        System.out.println("FOOD_STYLE_COMPONENT " + png.getAbsolutePath() + " " +
                snapshot.bitmap.getWidth() + "x" + snapshot.bitmap.getHeight() +
                " geometry=" + json.getAbsolutePath() + " leaders=" + leaders.size());
    }

    private static Context largeFontContext(Context base) {
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.fontScale = 2f;
        return base.createConfigurationContext(configuration);
    }

    private static FoodVisionModels.AnalysisItem findItem(List<FoodVisionModels.AnalysisItem> items, String itemId) {
        if (items != null) for (FoodVisionModels.AnalysisItem item : items) {
            if (item != null && itemId.equals(item.ensureItemId())) return item;
        }
        return null;
    }

    private static final class ComponentSnapshot {
        final Bitmap bitmap;
        final JsonObject geometry;
        ComponentSnapshot(Bitmap bitmap, JsonObject geometry) {
            this.bitmap = bitmap;
            this.geometry = geometry;
        }
    }

    /** Records the open stroked paths and lines used by actual leader rendering. */
    private static final class RecordingCanvas extends Canvas {
        private final Map<String, JsonObject> uniqueRoutes = new LinkedHashMap<>();

        RecordingCanvas(Bitmap bitmap) { super(bitmap); }

        @Override public void drawLine(float startX, float startY, float endX, float endY, Paint paint) {
            if (paint.getAlpha() > 0) recordRoute("line", new float[]{startX, startY, endX, endY}, paint);
            super.drawLine(startX, startY, endX, endY, paint);
        }

        @Override public void drawPath(Path path, Paint paint) {
            if (paint.getStyle() == Paint.Style.STROKE && paint.getAlpha() > 0) {
                float[] approximate = path.approximate(0.75f);
                // Path.approximate stores (fraction, x, y); a straight open path has two samples.
                if (approximate != null && approximate.length >= 6) {
                    List<Float> coordinates = new ArrayList<>();
                    for (int index = 0; index + 2 < approximate.length; index += 3) {
                        float x = approximate[index + 1];
                        float y = approximate[index + 2];
                        appendDistinctPoint(coordinates, x, y);
                    }
                    if (coordinates.size() >= 4 && !isClosed(coordinates)) {
                        float[] points = new float[coordinates.size()];
                        for (int index = 0; index < points.length; index++) points[index] = coordinates.get(index);
                        recordRoute("path", points, paint);
                    }
                }
            }
            super.drawPath(path, paint);
        }

        private void recordRoute(String kind, float[] coordinates, Paint paint) {
            if (coordinates.length < 4) return;
            float startX = coordinates[0], startY = coordinates[1];
            float endX = coordinates[coordinates.length - 2], endY = coordinates[coordinates.length - 1];
            if (Math.hypot(startX - endX, startY - endY) <= 0.5f) return;
            String first = quantizedEndpoint(startX, startY);
            String last = quantizedEndpoint(endX, endY);
            String key = first.compareTo(last) <= 0 ? first + ";" + last : last + ";" + first;
            JsonObject strokeStyle = strokeStyle(kind, paint);
            if (uniqueRoutes.containsKey(key)) {
                JsonObject existing = uniqueRoutes.get(key);
                JsonArray styles = existing.getAsJsonArray("strokeStyles");
                if (!containsStyle(styles, strokeStyle)) styles.add(strokeStyle);
                return;
            }

            JsonObject route = new JsonObject();
            route.addProperty("kind", kind);
            route.addProperty("closed", false);
            // Preserve legacy top-level fields while listing every overlaid halo/main stroke.
            route.addProperty("strokeWidthPx", paint.getStrokeWidth());
            route.add("rgba", strokeStyle.get("rgba").deepCopy());
            JsonArray strokeStyles = new JsonArray();
            strokeStyles.add(strokeStyle);
            route.add("strokeStyles", strokeStyles);
            JsonArray points = new JsonArray();
            for (int index = 0; index + 1 < coordinates.length; index += 2) {
                JsonObject point = new JsonObject();
                point.addProperty("x", coordinates[index]);
                point.addProperty("y", coordinates[index + 1]);
                points.add(point);
            }
            route.add("points", points);
            uniqueRoutes.put(key, route);
        }

        private static JsonObject strokeStyle(String kind, Paint paint) {
            JsonObject style = new JsonObject();
            style.addProperty("kind", kind);
            style.addProperty("strokeWidthPx", paint.getStrokeWidth());
            JsonArray rgba = new JsonArray();
            int paintColor = paint.getColor();
            rgba.add(Color.red(paintColor));
            rgba.add(Color.green(paintColor));
            rgba.add(Color.blue(paintColor));
            rgba.add(paint.getAlpha());
            style.add("rgba", rgba);
            return style;
        }

        private static boolean containsStyle(JsonArray styles, JsonObject candidate) {
            for (int index = 0; index < styles.size(); index++) {
                if (styles.get(index).equals(candidate)) return true;
            }
            return false;
        }

        JsonArray routesJson() {
            JsonArray routes = new JsonArray();
            for (JsonObject route : uniqueRoutes.values()) routes.add(route);
            return routes;
        }

        private static String quantizedEndpoint(float x, float y) {
            return Math.round(x * 2) + "," + Math.round(y * 2);
        }

        private static void appendDistinctPoint(List<Float> coordinates, float x, float y) {
            int size = coordinates.size();
            if (size >= 2 && Math.hypot(coordinates.get(size - 2) - x, coordinates.get(size - 1) - y) < 0.25) return;
            coordinates.add(x);
            coordinates.add(y);
        }

        private static boolean isClosed(List<Float> coordinates) {
            int size = coordinates.size();
            return Math.hypot(coordinates.get(0) - coordinates.get(size - 2),
                    coordinates.get(1) - coordinates.get(size - 1)) <= 0.5;
        }
    }

    private static FrameBounds waitForAnnotationLayout(ActivityScenario<FoodAiActivity> scenario, int expectedReady) {
        for (int attempt = 0; attempt < 40; attempt++) {
            FrameBounds[] frame = {null};
            scenario.onActivity(activity -> {
                FoodAnnotationView view = activity.findViewById(R.id.food_ai_annotation);
                int attachedCutouts = bitmapCount(view);
                if (view.getWidth() > 0 && view.getHeight() > 0 && !view.isLayoutRequested()
                        && field(view, "layout") != null && attachedCutouts == expectedReady) {
                    frame[0] = new FrameBounds(view.getWidth(), view.getHeight(), attachedCutouts);
                }
            });
            if (frame[0] != null) return frame[0];
            android.os.SystemClock.sleep(50);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
        fail("FoodAnnotationView did not finish measuring for visual preview");
        return null;
    }

    private static void saveScreenshot(String tag, String filename, int ready,
                                       FrameBounds bounds) throws Exception {
        File output = new File(outputDir(tag), filename);
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("The real Android screen should be captured", screenshot);
        try (FileOutputStream stream = new FileOutputStream(output)) {
            assertTrue("The real Android preview should be stored locally",
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } catch (java.io.IOException error) {
            throw new AssertionError(error);
        } finally {
            screenshot.recycle();
        }
        System.out.println("FOOD_STYLE_PREVIEW " + output.getAbsolutePath() + " view="
                + bounds.width + "x" + bounds.height + " ready=" + bounds.ready);
    }

    private static final class FrameBounds {
        final int width;
        final int height;
        final int ready;
        FrameBounds(int width, int height, int ready) {
            this.width = width; this.height = height; this.ready = ready;
        }
    }

    private static int readyCount(FoodVisionModels.AnalysisResult result) {
        int count = 0;
        if (result.items != null) for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item != null && item.visual != null && item.visual.isReady()) count++;
        }
        return count;
    }

    private static int readyCount(List<FoodVisionModels.AnalysisItem> items) {
        int count = 0;
        if (items != null) for (FoodVisionModels.AnalysisItem item : items) {
            if (item != null && item.visual != null && item.visual.isReady()) count++;
        }
        return count;
    }

    private static int bitmapCount(FoodAnnotationView view) {
        try { return ((java.util.Map<?, ?>) field(view, "cutouts")).size(); }
        catch (RuntimeException error) { throw error; }
    }

    private static String firstReady(FoodVisionModels.AnalysisResult result) {
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item != null && item.visual != null && item.visual.isReady()) return item.ensureItemId();
        }
        return null;
    }

    private static String lastReady(FoodVisionModels.AnalysisResult result) {
        String last = null;
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item != null && item.visual != null && item.visual.isReady()) last = item.ensureItemId();
        }
        assertNotNull("Breakfast selection preview requires at least one ready food", last);
        return last;
    }

    private static File fixtureDir(String argument) {
        Bundle args = InstrumentationRegistry.getArguments();
        String path = args.getString(argument);
        Assume.assumeTrue("Pass the prepared local directory using " + argument,
                path != null && new File(path).isDirectory());
        return new File(path);
    }

    private static FoodVisionModels.AnalysisResult readResult(File directory) throws Exception {
        File json = new File(directory, "result.json");
        assertTrue("The model result fixture is missing: " + json.getAbsolutePath(), json.isFile());
        FoodVisionModels.AnalysisResult result;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(json), StandardCharsets.UTF_8))) {
            result = new Gson().fromJson(reader, FoodVisionModels.AnalysisResult.class);
        }
        assertNotNull(result);
        assertNotNull(result.items);
        result.source = "image";
        for (FoodVisionModels.AnalysisItem item : result.items) {
            if (item != null) { item.ensureItemId(); item.rebase(); }
        }
        return result;
    }

    private static String controlledCutout(File directory, FoodVisionModels.AnalysisItem item) {
        String url = item.visual.cutoutUrl;
        assertNotNull(url);
        String filename = url.substring(url.lastIndexOf('/') + 1);
        assertTrue("Only controlled meal PNG names can be loaded",
                filename.matches("mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png"));
        File cutout = new File(directory, filename);
        assertTrue("Actual RGBA PNG must be next to the fixture result", cutout.isFile());
        return cutout.getAbsolutePath();
    }

    private static File outputDir(String tag) {
        assertNotNull(tag);
        assertTrue(tag.matches("root-style-[A-Za-z0-9_-]+"));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = new File(context.getExternalFilesDir(null), tag);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        return directory;
    }

    private static void invokeResult(FoodAiActivity activity, FoodVisionModels.AnalysisResult result) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("applyResult", FoodVisionModels.AnalysisResult.class);
            method.setAccessible(true);
            method.invoke(activity, result);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void invokeNoArgs(FoodAiActivity activity, String name) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod(name);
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

}
