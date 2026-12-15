package com.example.couplecredit;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.CalorieActivity;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.FoodVisionModels;

import org.junit.Test;
import org.junit.Before;
import org.junit.runner.RunWith;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** Saved-detail regressions that do not call the server or mutate a saved record. */
@RunWith(AndroidJUnit4.class)
public class MealHistoryDetailDataTest {
    private CalorieActivity activity;

    @Before public void constructActivityOnMainThread() {
        // Activity/AppCompat construction attaches main-thread handlers even for these pure helpers.
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> activity = new CalorieActivity());
    }

    @Test public void stableIdsAndLocationsSurviveAnInvalidCutoutButDuplicatesDoNotInheritVisuals()
            throws Exception {
        AuthApiModels.MealRecordItem first = new AuthApiModels.MealRecordItem();
        first.itemId = "0123456789abcdef";
        first.name = "米饭";
        first.kcal = 0d;
        first.visual = FoodVisionModels.VisualInfo.manual(.2f, .3f);
        first.visual.cutoutUrl = "https://untrusted.example/food.png";
        AuthApiModels.MealRecordItem duplicate = new AuthApiModels.MealRecordItem();
        duplicate.itemId = first.itemId;
        duplicate.name = "鸡蛋";
        duplicate.kcal = null;
        duplicate.visual = FoodVisionModels.VisualInfo.manual(.7f, .8f);

        Method method = CalorieActivity.class.getDeclaredMethod("recordAnnotationItems", List.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<FoodVisionModels.AnalysisItem> items =
                (List<FoodVisionModels.AnalysisItem>) method.invoke(activity, Arrays.asList(first, duplicate));

        assertEquals(2, items.size());
        assertEquals(first.itemId, items.get(0).itemId);
        assertTrue(items.get(0).visual.hasLocation());
        assertNull(items.get(0).visual.cutoutUrl);
        assertNotEquals(items.get(0).itemId, items.get(1).itemId);
        assertNull(items.get(1).visual);
        assertTrue(items.get(0).hasKcal());
        assertEquals(0d, items.get(0).kcal, 0d);
        assertFalse(items.get(1).hasKcal());
        assertEquals("Input must not be changed", "https://untrusted.example/food.png", first.visual.cutoutUrl);
    }

    @Test public void unknownGramsDoNotBecomeZeroAndZeroCountRemainsVisible() throws Exception {
        Method method = CalorieActivity.class.getDeclaredMethod("detailRowMeta", FoodVisionModels.AnalysisItem.class);
        method.setAccessible(true);
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        assertEquals("份量待补", method.invoke(activity, item));
        item.count = 0d;
        item.unit = "个";
        assertEquals("0 个", method.invoke(activity, item));
        item.grams = 125;
        assertEquals("0 个 · 125 g", method.invoke(activity, item));
    }

    @Test public void originalPhotoMustStayOnTheControlledUploadsPath() throws Exception {
        Method method = CalorieActivity.class.getDeclaredMethod("isControlledRecordPhoto", String.class);
        method.setAccessible(true);
        assertEquals(true, method.invoke(activity, "/uploads/meal_42.JPG"));
        assertEquals(false, method.invoke(activity, "https://example.com/uploads/meal.jpg"));
        assertEquals(false, method.invoke(activity, "/uploads/../other.jpg"));
        assertEquals(false, method.invoke(activity, "/uploads/meal.jpg?remote=1"));
    }
}
