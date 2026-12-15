package com.example.couplecredit;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.featurehub.FeatureSpaceDialogFragment;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.*;

/** Real host/lifecycle regressions; never changes saved shortcuts or business records. */
@RunWith(AndroidJUnit4.class)
public class FeatureSheetMotionTest {
    @Test public void centralButtonSlidesPanelAndScrimThenCloses() throws Exception {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            AtomicBoolean sawTransition = new AtomicBoolean();
            ViewTreeObserver.OnPreDrawListener[] observer = new ViewTreeObserver.OnPreDrawListener[1];
            scenario.onActivity(activity -> {
                View host = activity.findViewById(R.id.feature_space_host);
                View scrim = activity.findViewById(R.id.feature_space_scrim);
                observer[0] = () -> {
                    if (host.getTranslationY() > 1f
                            && host.getTranslationY() < host.getHeight() - 1f
                            && scrim.getAlpha() > 0f && scrim.getAlpha() < 1f) {
                        sawTransition.set(true);
                    }
                    return true;
                };
                host.getViewTreeObserver().addOnPreDrawListener(observer[0]);
            });
            // The center of the custom bar is the real + button hit target.
            onView(withId(R.id.bottom_nav)).perform(click());
            await(scenario, FeatureSheetMotionTest::isOpen);
            scenario.onActivity(activity -> {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue("Expected a rendered slide/fade frame", sawTransition.get());
                }
                activity.findViewById(R.id.feature_space_host).getViewTreeObserver()
                        .removeOnPreDrawListener(observer[0]);
            });
            screenshot("expanded");
            onView(withId(R.id.bottom_nav)).perform(click());
            await(scenario, FeatureSheetMotionTest::isClosed);
            screenshot("collapsed");
        }
    }

    @Test public void repeatedCloseDuringEntryDoesNotLeaveAnEmptyOverlay() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                activity.showFeatureSpace(false);
                FeatureSpaceDialogFragment sheet = sheet(activity);
                assertNotNull(sheet);
                sheet.requestClose();
                sheet.requestClose();
                sheet.dismiss();
            });
            await(scenario, FeatureSheetMotionTest::isClosed);
            scenario.onActivity(activity -> activity.showFeatureSpace(false));
            await(scenario, FeatureSheetMotionTest::isOpen);
            // The layout hides its legacy close button; exercise the shared close request.
            scenario.onActivity(activity -> sheet(activity).requestClose());
            await(scenario, FeatureSheetMotionTest::isClosed);
            scenario.onActivity(activity -> activity.showFeatureSpace(false));
            await(scenario, FeatureSheetMotionTest::isOpen);
            scenario.onActivity(activity ->
                    activity.findViewById(R.id.feature_space_scrim).performClick());
            await(scenario, FeatureSheetMotionTest::isClosed);
        }
    }

    @Test public void recreationRestoresAnOpenPanelThatCanStillClose() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> activity.showFeatureSpace(false));
            await(scenario, FeatureSheetMotionTest::isOpen);
            scenario.recreate();
            await(scenario, FeatureSheetMotionTest::isOpen);
            scenario.onActivity(activity -> activity.getOnBackPressedDispatcher().onBackPressed());
            await(scenario, FeatureSheetMotionTest::isClosed);
        }
    }

    private static FeatureSpaceDialogFragment sheet(MainActivity activity) {
        return (FeatureSpaceDialogFragment) activity.getSupportFragmentManager()
                .findFragmentByTag("feature_space");
    }

    private static boolean isOpen(MainActivity activity) {
        View host = activity.findViewById(R.id.feature_space_host);
        View layer = activity.findViewById(R.id.feature_space_layer);
        View scrim = activity.findViewById(R.id.feature_space_scrim);
        return sheet(activity) != null && layer.getVisibility() == View.VISIBLE
                && host.getHeight() > 0 && Math.abs(host.getTranslationY()) < 0.1f
                && host.getAlpha() > 0.99f && scrim.getAlpha() > 0.99f;
    }

    private static boolean isClosed(MainActivity activity) {
        return sheet(activity) == null
                && activity.findViewById(R.id.feature_space_layer).getVisibility() == View.GONE;
    }

    private static void await(ActivityScenario<MainActivity> scenario,
                              Predicate<MainActivity> condition) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean ready = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> ready.set(condition.test(activity)));
            if (ready.get()) return;
            SystemClock.sleep(25);
        }
        fail("Sheet did not reach its expected visible/removed state");
    }

    private static void screenshot(String name) throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.waitForIdleSync();
        SystemClock.sleep(100);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "feature-sheet-motion");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }
}
