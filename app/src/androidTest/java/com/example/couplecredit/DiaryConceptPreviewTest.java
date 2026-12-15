package com.example.couplecredit;

import android.text.InputFilter;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.example.couplecredit.activity.DiaryConceptPreviewActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DiaryConceptPreviewTest {

    @Test public void homeEditorAndDetailFormOneVisualFlow() {
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry
                .getInstrumentation().getTargetContext();
        ActivityScenario<DiaryConceptPreviewActivity> homeScenario = ActivityScenario.launch(
                DiaryConceptPreviewActivity.intent(context, DiaryConceptPreviewActivity.HOME));
        onView(withText("共同小记")).check(matches(isDisplayed()));
        onView(withId(R.id.btn_write_diary)).perform(click());
        onView(withText("写小记")).check(matches(isDisplayed()));
        homeScenario.close();

        ActivityScenario<DiaryConceptPreviewActivity> editScenario = ActivityScenario.launch(
                DiaryConceptPreviewActivity.intent(context, DiaryConceptPreviewActivity.EDIT));
        editScenario.onActivity(activity -> {
            ((androidx.core.widget.NestedScrollView) activity.findViewById(R.id.diary_root))
                    .fullScroll(android.view.View.FOCUS_DOWN);
            activity.findViewById(R.id.btn_preview_publish).performClick();
        });
        onView(withText("小记详情")).check(matches(isDisplayed()));
        editScenario.close();
    }

    @Test public void albumOpensSegmentedExportPreview() {
        ActivityScenario<DiaryConceptPreviewActivity> scenario = ActivityScenario.launch(
                DiaryConceptPreviewActivity.intent(
                        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext(),
                        DiaryConceptPreviewActivity.ALBUM));
        onView(withText("回忆册")).check(matches(isDisplayed()));
        onView(withId(R.id.btn_generate_export)).perform(click());
        onView(withText("长图预览")).check(matches(isDisplayed()));
        onView(withText("第1/2张")).check(matches(isDisplayed()));
        onView(withText("第2/2张 · 续")).check(matches(isDisplayed()));
        onView(withId(R.id.btn_save_export)).check(matches(isDisplayed()));
        onView(withId(R.id.btn_share_export)).check(matches(isDisplayed()));
        scenario.close();
    }

    @Test public void editorUsesFiveThousandCharacterContract() {
        ActivityScenario<DiaryConceptPreviewActivity> scenario = ActivityScenario.launch(
                DiaryConceptPreviewActivity.intent(
                        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext(),
                        DiaryConceptPreviewActivity.EDIT));
        onView(withText("56 / 5000")).check(matches(isDisplayed()));
        scenario.onActivity(activity -> {
            EditText body = activity.findViewById(R.id.et_diary_body);
            boolean foundLimit = false;
            for (InputFilter filter : body.getFilters()) {
                if (filter instanceof InputFilter.LengthFilter) {
                    InputFilter.LengthFilter lengthFilter = (InputFilter.LengthFilter) filter;
                    assertEquals(5000, lengthFilter.getMax());
                    foundLimit = true;
                }
            }
            assertTrue(foundLimit);
        });
        scenario.close();
    }

    @Test public void detailUsesServerReactionEmoji() {
        ActivityScenario<DiaryConceptPreviewActivity> scenario = ActivityScenario.launch(
                DiaryConceptPreviewActivity.intent(
                        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext(),
                        DiaryConceptPreviewActivity.DETAIL));
        String[] emoji = {"❤️", "😂", "🥰", "😢", "👍", "🔥"};
        for (String value : emoji) onView(withText(value)).check(matches(isDisplayed()));
        onView(withId(R.id.btn_reaction_laugh)).perform(click());
        onView(withId(R.id.btn_reaction_laugh)).check(matches(isDisplayed()));
        scenario.onActivity(activity -> activity.findViewById(R.id.btn_back).performClick());
        onView(withText("共同小记")).check(matches(isDisplayed()));
        scenario.close();
    }

    @Test public void captureAllConceptScreens() throws Exception {
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry
                .getInstrumentation().getTargetContext();
        java.io.File directory = new java.io.File(context.getExternalFilesDir(null), "diary-concept");
        assertTrue(directory.exists() || directory.mkdirs());
        String[][] screens = {
                {DiaryConceptPreviewActivity.HOME, "01-diary-home.png"},
                {DiaryConceptPreviewActivity.EDIT, "02-diary-edit.png"},
                {DiaryConceptPreviewActivity.DETAIL, "03-diary-detail.png"},
                {DiaryConceptPreviewActivity.ALBUM, "04-diary-album.png"},
                {DiaryConceptPreviewActivity.EXPORT, "05-album-export.png"}
        };
        ActivityScenario<DiaryConceptPreviewActivity> scenario = ActivityScenario.launch(
                DiaryConceptPreviewActivity.intent(context, DiaryConceptPreviewActivity.HOME));
        for (String[] entry : screens) {
            scenario.onActivity(activity -> {
                activity.getIntent().putExtra(DiaryConceptPreviewActivity.EXTRA_SCREEN, entry[0]);
                activity.recreate();
            });
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                android.view.View decor = activity.getWindow().getDecorView();
                assertTrue(decor.getWidth() > 0 && decor.getHeight() > 0);
                android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                        decor.getWidth(), decor.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                decor.draw(new android.graphics.Canvas(bitmap));
                java.io.File output = new java.io.File(directory, entry[1]);
                try (java.io.FileOutputStream stream = new java.io.FileOutputStream(output)) {
                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream));
                } catch (java.io.IOException error) {
                    throw new RuntimeException(error);
                } finally {
                    bitmap.recycle();
                }
            });
        }
        scenario.close();
    }
}
