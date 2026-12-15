package com.example.couplecredit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.example.couplecredit.activity.FoodAiActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** No camera, account changes, network, or saved meals are needed for these lifecycle checks. */
@RunWith(AndroidJUnit4.class)
public class FoodCameraRestoreTest {
    @Test public void completedCaptureAfterRecreationEntersRecognition() {
        Uri pending = Uri.parse("content://com.example.couplecredit.fileprovider/missing-test-photo.jpg");
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> setField(activity, "cameraImageUri", pending));
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertEquals("Camera output URI survives recreation", pending, getField(activity, "cameraImageUri"));
                invokeCameraResult(activity, Activity.RESULT_OK);
                assertNull("One result consumes the output URI", getField(activity, "cameraImageUri"));
                // The URI is intentionally unreadable. Reaching the compression path proves the
                // restored capture was accepted without making any inference or record request.
                assertTrue("Returned capture enters recognition", (Boolean) getField(activity, "analysisInFlight"));
            });
        }
    }

    @Test public void mismatchedAccountDoesNotRestoreCameraOutput() {
        try (ActivityScenario<FoodAiActivity> scenario = ActivityScenario.launch(FoodAiActivity.class)) {
            scenario.onActivity(activity -> {
                Bundle state = new Bundle();
                state.putString("food_ai.identity", "different-account-and-server");
                state.putString("food_ai.camera_uri", "content://example/previous-account-photo");
                try {
                    Method restore = FoodAiActivity.class.getDeclaredMethod("restoreDraft", Bundle.class);
                    restore.setAccessible(true);
                    restore.invoke(activity, state);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
                assertNull("Prior account's photo must not be restored", getField(activity, "cameraImageUri"));
            });
        }
    }

    private static void invokeCameraResult(FoodAiActivity activity, int resultCode) {
        try {
            Method method = FoodAiActivity.class.getDeclaredMethod("handleCameraResult", int.class);
            method.setAccessible(true);
            method.invoke(activity, resultCode);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static Object getField(FoodAiActivity activity, String name) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void setField(FoodAiActivity activity, String name, Object value) {
        try {
            Field field = FoodAiActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(activity, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
