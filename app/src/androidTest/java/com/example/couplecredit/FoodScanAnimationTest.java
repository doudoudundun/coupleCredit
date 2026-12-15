package com.example.couplecredit;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.widget.FoodScanView;
import com.example.couplecredit.widget.FoodScanProgressView;

import org.json.JSONArray;
import org.json.JSONObject;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

/** Local rendering/lifecycle gate only: no identity, API preference, inference or record writes. */
@RunWith(AndroidJUnit4.class)
public class FoodScanAnimationTest {
    @Test public void scanMovesAndStopsWhenHiddenAndBackgrounded() throws Exception {
        String path = InstrumentationRegistry.getArguments().getString("scan_image", "");
        Bitmap bitmap = BitmapFactory.decodeFile(path);
        assertNotNull("Explicit local photo is required", bitmap);
        float[] phase = new float[2];
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                showState(activity, "LOADING");
                FoodScanView scan = activity.findViewById(R.id.food_ai_scan);
                scan.setPreviewBitmap(bitmap);
                try {
                    Method progress = FoodAiActivity.class.getDeclaredMethod("setScanProgress",
                            boolean.class, boolean.class, boolean.class);
                    progress.setAccessible(true);
                    progress.invoke(activity, true, false, true);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
                assertFalse(scan.isClickable());
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, scan.getImportantForAccessibility());
            });
            SystemClock.sleep(500);
            scenario.onActivity(activity -> {
                assertTrue("Visible scan animates", scan(activity).isAnimating());
                phase[0] = scan(activity).getScanFraction();
            });
            capture("scan-native-top.png");
            assertFidelity(scenario);
            SystemClock.sleep(850);
            scenario.onActivity(activity -> phase[1] = scan(activity).getScanFraction());
            assertTrue("Scan position must change across rendered frames", Math.abs(phase[1] - phase[0]) > .05f);
            capture("scan-native-middle.png");
            if ("true".equals(InstrumentationRegistry.getArguments().getString("scan_capture_frames"))) {
                captureFrames();
            }
            scenario.onActivity(activity -> {
                showState(activity, "ERROR");
                assertFalse("Hidden scan stops immediately", scan(activity).isAnimating());
                assertFalse("Hidden stage stops immediately", ((FoodScanProgressView) activity.findViewById(R.id.food_scan_progress)).isAnimating());
                showState(activity, "LOADING");
            });
            SystemClock.sleep(150);
            scenario.moveToState(Lifecycle.State.CREATED);
            scenario.onActivity(activity -> assertFalse("Background scan stops", scan(activity).isAnimating()));
            scenario.moveToState(Lifecycle.State.RESUMED);
            SystemClock.sleep(200);
            scenario.onActivity(activity -> {
                assertTrue("Foreground loading resumes", scan(activity).isAnimating());
                showState(activity, "CONFIRM");
                assertFalse("Result cancels scan immediately", scan(activity).isAnimating());
                showState(activity, "ENTRY");
            });
        }
    }

    private static void assertFidelity(ActivityScenario<FoodAiActivity> scenario) {
        scenario.onActivity(activity -> {
            View root = activity.findViewById(R.id.food_ai_root);
            View hero = activity.findViewById(R.id.food_scan_photo_frame);
            Rect heroBounds = new Rect(), visible = new Rect();
            assertTrue(hero.getGlobalVisibleRect(heroBounds));
            float density = activity.getResources().getDisplayMetrics().density;
            assertTrue("Photo should fill the page width minus compact margins", hero.getWidth() >= root.getWidth() * .88f);
            assertTrue("Photo follows the approved portrait proportion", hero.getHeight() / (float) hero.getWidth() >= 1.19f);
            assertTrue("Photo does not become excessively tall", hero.getHeight() / (float) hero.getWidth() <= 1.37f);
            assertTrue("No large blank region above photo", heroBounds.top <= root.getPaddingTop() + 72 * density);
            for (int id : new int[]{R.id.tv_food_scan_headline,
                    R.id.tv_food_scan_privacy, R.id.tv_food_scan_disclaimer}) {
                TextView text = activity.findViewById(id);
                assertTrue("All primary text is initially visible: " + text.getText(), text.getGlobalVisibleRect(visible));
                assertEquals("All text lines fit the first screen: " + text.getText(), text.getHeight(), visible.height());
                if (text.getLayout() != null) for (int i = 0; i < text.getLineCount(); i++) {
                    assertEquals("No ellipsized text", 0, text.getLayout().getEllipsisCount(i));
                }
            }
            try {
                JSONObject metrics = new JSONObject();
                metrics.put("density", density);
                metrics.put("screenWidth", root.getWidth());
                metrics.put("heroBounds", new JSONArray(new int[]{heroBounds.left, heroBounds.top, heroBounds.right, heroBounds.bottom}));
                metrics.put("heroRatio", hero.getHeight() / (float) hero.getWidth());
                metrics.put("footerInitiallyVisible", true);
                for (int id : new int[]{R.id.tv_food_scan_headline, R.id.food_scan_chips,
                        R.id.food_scan_stepper, R.id.tv_food_scan_privacy, R.id.tv_food_scan_disclaimer}) {
                    View item = activity.findViewById(id);
                    Rect bounds = new Rect();
                    item.getGlobalVisibleRect(bounds);
                    metrics.put(activity.getResources().getResourceEntryName(id),
                            new JSONArray(new int[]{bounds.left, bounds.top, bounds.right, bounds.bottom}));
                }
                write("scan-fidelity.json", metrics.toString(2));
            } catch (Exception error) { throw new AssertionError(error); }
        });
    }

    /** Actual device frames with capture timestamps, not a synthesized animation. */
    private static void captureFrames() throws Exception {
        JSONArray frames = new JSONArray();
        long started = SystemClock.uptimeMillis();
        for (int i = 0; i < 18; i++) {
            Bitmap full = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
            assertNotNull(full);
            long captured = SystemClock.uptimeMillis() - started;
            int width = Math.min(628, full.getWidth());
            Bitmap small = Bitmap.createScaledBitmap(full, width,
                    Math.round(full.getHeight() * (width / (float) full.getWidth())), true);
            String name = String.format(java.util.Locale.ROOT, "frame-%02d.jpg", i);
            try (FileOutputStream file = new FileOutputStream(new File(evidenceDir(), name))) {
                assertTrue(small.compress(Bitmap.CompressFormat.JPEG, 82, file));
            }
            if (small != full) small.recycle();
            full.recycle();
            JSONObject item = new JSONObject(); item.put("file", name); item.put("capturedMs", captured); frames.put(item);
            SystemClock.sleep(100);
        }
        write("frames.json", frames.toString(2));
    }

    private static File evidenceDir() {
        File out = new File(InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir(null), "food-scan-animation");
        assertTrue(out.isDirectory() || out.mkdirs());
        return out;
    }

    private static void write(String name, String value) throws Exception {
        try (FileOutputStream out = new FileOutputStream(new File(evidenceDir(), name))) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static FoodScanView scan(FoodAiActivity activity) {
        return activity.findViewById(R.id.food_ai_scan);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void showState(FoodAiActivity activity, String name) {
        try {
            Class state = Class.forName(FoodAiActivity.class.getName() + "$State");
            Method method = FoodAiActivity.class.getDeclaredMethod("showState", state);
            method.setAccessible(true);
            method.invoke(activity, Enum.valueOf(state, name));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void capture(String name) throws Exception {
        Bitmap screen = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screen);
        File out = new File(InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir(null), "food-scan-animation");
        assertTrue(out.isDirectory() || out.mkdirs());
        try (FileOutputStream file = new FileOutputStream(new File(out, name))) {
            assertTrue(screen.compress(Bitmap.CompressFormat.PNG, 100, file));
        }
        screen.recycle();
    }
}
