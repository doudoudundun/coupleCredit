package com.example.couplecredit;

import android.view.View;
import android.widget.TextView;
import android.os.SystemClock;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.featurehub.AndroidLayoutIdentity;
import com.example.couplecredit.featurehub.LayoutCodec;
import com.example.couplecredit.featurehub.LayoutRepository;
import com.example.couplecredit.featurehub.SharedPreferencesLayoutStore;

import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.concurrent.atomic.AtomicBoolean;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/** Exercises the actual host geometry and draft controls without writing saved navigation. */
@RunWith(AndroidJUnit4.class)
public class FeatureHubRedesignTest {
    @Test public void browseStaysHalfSheetWhileManagementUsesFullHeight() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> activity.showFeatureSpace(false));
            awaitOpen(scenario);
            onView(withId(R.id.layout_manage_navigation)).check((view, error) -> {
                if (error != null) throw error;
                View layer = view.getRootView().findViewById(R.id.feature_space_layer);
                View host = view.getRootView().findViewById(R.id.feature_space_host);
                assertEquals(0.74f, host.getHeight() / (float) layer.getHeight(), 0.015f);
                assertTrue("Management entry must be a compact header action",
                        view.getWidth() < host.getWidth() * 0.4f);
            });
            onView(withId(R.id.layout_manage_navigation)).perform(click());
            awaitHeight(scenario, true);
            onView(withId(R.id.btn_save_layout)).check((view, error) -> {
                if (error != null) throw error;
                View layer = view.getRootView().findViewById(R.id.feature_space_layer);
                View host = view.getRootView().findViewById(R.id.feature_space_host);
                assertEquals(layer.getHeight(), host.getHeight());
                View list = view.getRootView().findViewById(R.id.rv_features);
                assertTrue("Expanded editor must retain a useful list viewport",
                        list.getHeight() > host.getHeight() * 0.3f);
            });
            scenario.recreate();
            awaitOpen(scenario);
            onView(withId(R.id.btn_cancel_layout)).perform(click());
            awaitHeight(scenario, false);
            onView(withId(R.id.layout_manage_navigation)).check((view, error) -> {
                if (error != null) throw error;
                View layer = view.getRootView().findViewById(R.id.feature_space_layer);
                View host = view.getRootView().findViewById(R.id.feature_space_host);
                assertEquals(0.74f, host.getHeight() / (float) layer.getHeight(), 0.015f);
            });
        }
    }

    @Test public void compactCardMenuStillEditsAndUndoCancelPreserveSavedLayout() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            String[] before = new String[1];
            scenario.onActivity(activity -> {
                before[0] = savedLayout(activity);
                activity.showFeatureSpace(true);
            });
            awaitOpen(scenario);
            // One visible card's menu replaces the previous stack of three large buttons.
            String[] targetSize = new String[1];
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.rv_features);
                View more = null;
                for (int i = 0; i < list.getChildCount() && more == null; i++) {
                    more = list.getChildAt(i).findViewById(R.id.btn_card_more);
                    if (more != null) {
                        TextView size = list.getChildAt(i).findViewById(R.id.tv_feature_size);
                        targetSize[0] = "M".contentEquals(size.getText())
                                ? "S" : "M";
                    }
                }
                assertNotNull(more);
                more.performClick();
            });
            onView(withText(targetSize[0])).inRoot(isDialog()).perform(click());
            SystemClock.sleep(350);
            onView(withId(R.id.btn_undo_layout)).check((view, error) -> {
                if (error != null) throw error;
                assertTrue("Changing a card must create a reversible draft", view.isEnabled());
            }).perform(click());
            onView(withId(R.id.btn_cancel_layout)).perform(click());
            scenario.onActivity(activity -> assertEquals(before[0], savedLayout(activity)));
        }
    }

    private static String savedLayout(MainActivity activity) {
        try {
            return LayoutCodec.encode(new LayoutRepository(new SharedPreferencesLayoutStore(activity))
                    .load(AndroidLayoutIdentity.current(activity)));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static void awaitHeight(ActivityScenario<MainActivity> scenario, boolean full) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean ready = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                View host = activity.findViewById(R.id.feature_space_host);
                View layer = activity.findViewById(R.id.feature_space_layer);
                float expected = full ? 1f : 0.74f;
                ready.set(Math.abs(host.getHeight() / (float) layer.getHeight() - expected) < 0.005f);
            });
            if (ready.get()) { SystemClock.sleep(100); return; }
            SystemClock.sleep(25);
        }
        fail("Management size transition did not settle");
    }

    private static void awaitOpen(ActivityScenario<MainActivity> scenario) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean ready = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                View host = activity.findViewById(R.id.feature_space_host);
                ready.set(host != null && host.isShown() && host.getHeight() > 0
                        && Math.abs(host.getTranslationY()) < 0.1f && host.getAlpha() > 0.99f);
            });
            if (ready.get()) return;
            SystemClock.sleep(25);
        }
        fail("Feature sheet did not finish its rendered entry transition");
    }
}
