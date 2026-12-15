package com.example.couplecredit;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.FoodAiActivity;
import com.example.couplecredit.widget.FoodScanView;

import org.junit.Test;
import org.junit.Assume;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Explicit opt-in real analyze using the installed account. Never calls record or changes preferences. */
@RunWith(AndroidJUnit4.class)
public class FoodScanRealRecognitionTest {
    @Test public void realPhotoScanReachesUnsavedResult() throws Exception {
        Assume.assumeTrue("Real inference must be explicitly enabled", "true".equals(
                InstrumentationRegistry.getArguments().getString("scan_real")));
        File photo = new File(InstrumentationRegistry.getArguments().getString("scan_image", ""));
        assertTrue("Explicit on-device QA input required", photo.isFile());
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    Method entry = FoodAiActivity.class.getDeclaredMethod("startRecognizeImage", Uri.class);
                    entry.setAccessible(true);
                    entry.invoke(activity, Uri.fromFile(photo));
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            for (int i = 0; i < 3; i++) {
                SystemClock.sleep(750);
                capture("real-scan-" + i + ".png");
            }
            boolean[] complete = {false};
            String[] error = {""};
            long deadline = SystemClock.uptimeMillis() + 150_000;
            while (!complete[0] && error[0].isEmpty() && SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity(activity -> {
                    complete[0] = activity.findViewById(R.id.section_food_ai_confirm).getVisibility() == View.VISIBLE;
                    if (activity.findViewById(R.id.section_food_ai_error).getVisibility() == View.VISIBLE) {
                        error[0] = ((TextView) activity.findViewById(R.id.tv_food_ai_error)).getText().toString();
                    }
                });
                if (!complete[0] && error[0].isEmpty()) SystemClock.sleep(300);
            }
            assertTrue("Real analyze must reach result; error=" + error[0], complete[0]);
            CountDownLatch rendered = new CountDownLatch(1);
            scenario.onActivity(activity -> {
                View result = activity.findViewById(R.id.section_food_ai_confirm);
                result.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                    @Override public void onDraw() {
                        rendered.countDown();
                        result.post(() -> {
                            if (result.getViewTreeObserver().isAlive()) result.getViewTreeObserver().removeOnDrawListener(this);
                        });
                    }
                });
                result.invalidate();
            });
            assertTrue("Result must be drawn before evidence capture", rendered.await(5, TimeUnit.SECONDS));
            // The production transition is 220 ms. Capture after its frame is composited.
            SystemClock.sleep(600);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                assertTrue("Result is actually shown", activity.findViewById(R.id.section_food_ai_confirm).isShown());
                assertEquals("Result transition completed", 1f,
                        activity.findViewById(R.id.section_food_ai_confirm).getAlpha(), .01f);
                assertFalse("Loading no longer shown", activity.findViewById(R.id.section_food_ai_loading).isShown());
            });
            capture("real-result.png");
            scenario.onActivity(activity -> assertFalse("Result stops scanning",
                    ((FoodScanView) activity.findViewById(R.id.food_ai_scan)).isAnimating()));
            // Closing this unsaved draft does not call the record endpoint.
        }
    }

    private static void capture(String name) throws Exception {
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File dir = new File(InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir(null), "food-scan-animation");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        try (FileOutputStream file = new FileOutputStream(new File(dir, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
        }
        bitmap.recycle();
    }
}
