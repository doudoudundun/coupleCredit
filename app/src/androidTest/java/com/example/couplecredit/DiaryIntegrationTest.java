package com.example.couplecredit;

import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.DiaryAlbumExportActivity;
import com.example.couplecredit.activity.DiaryDetailActivity;
import com.example.couplecredit.activity.DiaryEditActivity;
import com.example.couplecredit.activity.DiaryHomeActivity;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DiaryIntegrationTest {
    private String baseUrl;
    private String token;
    private String month;
    private String originalBaseUrl;
    private String username;
    private int userId;
    private boolean originalBasePresent;
    private boolean fixtureBaseInstalled;
    private boolean fixtureSessionInstalled;

    @Before public void setUp() {
        Bundle args = InstrumentationRegistry.getArguments();
        IsolatedTestGuard.requireOptInEmulator(args.getString("diary_test_isolated"),
                "diary_test_isolated");
        baseUrl = args.getString("diary_test_base_url");
        token = args.getString("diary_test_access_token");
        month = args.getString("diary_test_month");
        username = args.getString("diary_test_username");
        userId = Integer.parseInt(args.getString("diary_test_user_id", "0"));
        assertTrue("A local isolated fixture server is required", IsolatedTestGuard.isLoopbackBase(baseUrl));
        assertTrue("An isolated fixture account and access token are required", userId > 0
                && username != null && !username.trim().isEmpty()
                && token != null && !token.isEmpty());
        assertTrue("A fixture month and diary ID are required", month != null && !month.isEmpty()
                && args.getString("diary_test_post_id") != null);
        SharedPreferences user = context().getSharedPreferences("user_prefs", Context.MODE_PRIVATE);
        Assume.assumeTrue("Use a fresh emulator without any existing login", user.getAll().isEmpty());
        SharedPreferences api = context().getSharedPreferences("api_config", Context.MODE_PRIVATE);
        originalBasePresent = api.contains("custom_base_url");
        originalBaseUrl = api.getString("custom_base_url", null);
        ApiConfigManager.setCustomBaseUrl(context(), baseUrl);
        fixtureBaseInstalled = true;
        assertTrue("Could not install fixture account", UserInfoManager.saveUserInfo(context(), username, userId));
        fixtureSessionInstalled = true;
        UserInfoManager.saveTokens(context(), token, args.getString("diary_test_refresh_token"));
    }

    @After public void tearDown() {
        if (fixtureSessionInstalled && userId == UserInfoManager.getCurrentUserId(context())
                && username.trim().equals(UserInfoManager.getCurrentUsername(context()))
                && token.equals(UserInfoManager.getAccessToken(context()))) {
            UserInfoManager.clearUserInfo(context());
        }
        if (fixtureBaseInstalled) {
            SharedPreferences api = context().getSharedPreferences("api_config", Context.MODE_PRIVATE);
            if (baseUrl.equals(api.getString("custom_base_url", null))) {
                SharedPreferences.Editor edit = api.edit();
                if (originalBasePresent) edit.putString("custom_base_url", originalBaseUrl);
                else edit.remove("custom_base_url");
                assertTrue("Restore original fixture URL", edit.commit());
            }
        }
    }

    @Test public void seededDiaryAppearsInHomeAndDetail() {
        ActivityScenario<DiaryHomeActivity> scenario = ActivityScenario.launch(DiaryHomeActivity.class);
        scenario.onActivity(activity -> {
            android.view.ViewGroup refresh = activity.findViewById(R.id.swipe_refresh);
            ((androidx.core.widget.NestedScrollView) refresh.getChildAt(0))
                    .fullScroll(android.view.View.FOCUS_DOWN);
        });
        waitForText("今天的落日很普通，但一起看到就很值得记住。");
        onView(withText("今天的落日很普通，但一起看到就很值得记住。")).perform(click());
        waitForText("小记详情");
        waitForText("下次也一起去看。");
        scenario.close();
    }

    @Test public void editorPublishesRealTextDiary() {
        String unique = "模拟器真实发布 " + System.currentTimeMillis();
        ActivityScenario<DiaryEditActivity> scenario = ActivityScenario.launch(DiaryEditActivity.class);
        onView(withId(R.id.et_diary_body)).perform(replaceText(unique));
        onView(withId(R.id.btn_preview_publish)).perform(click());
        onView(withText("确认")).perform(click());
        waitForServerText(unique);
        scenario.close();
    }

    @Test public void editorUploadsRealImageDiary() throws Exception {
        String unique = "模拟器图片发布 " + System.currentTimeMillis();
        ActivityScenario<DiaryEditActivity> scenario = ActivityScenario.launch(DiaryEditActivity.class);
        scenario.onActivity(activity -> {
            java.io.File image = new java.io.File(activity.getCacheDir(), "diary-upload-fixture.png");
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    320, 180, android.graphics.Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(android.graphics.Color.rgb(205, 232, 214));
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(image)) {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output);
            } catch (java.io.IOException error) {
                throw new RuntimeException(error);
            } finally {
                bitmap.recycle();
            }
            try {
                java.lang.reflect.Method readImage = activity.getClass()
                        .getDeclaredMethod("readImage", android.net.Uri.class);
                readImage.setAccessible(true);
                readImage.invoke(activity, android.net.Uri.fromFile(image));
            } catch (Exception error) {
                throw new RuntimeException(error);
            }
        });
        waitForText("已上传");
        onView(withId(R.id.et_diary_body)).perform(replaceText(unique));
        onView(withId(R.id.btn_preview_publish)).perform(click());
        onView(withText("确认")).perform(click());
        waitForServerText(unique);
        scenario.close();
    }

    @Test public void detailSendsRealComment() {
        String unique = "真实评论 " + System.currentTimeMillis();
        Intent intent = new Intent(context(), DiaryDetailActivity.class);
        intent.putExtra(DiaryDetailActivity.EXTRA_DIARY_ID,
                InstrumentationRegistry.getArguments().getString("diary_test_post_id"));
        ActivityScenario<DiaryDetailActivity> scenario = ActivityScenario.launch(intent);
        waitForText("下次也一起去看。");
        onView(withId(R.id.et_comment)).perform(replaceText(unique));
        onView(withId(R.id.btn_send_comment)).perform(click());
        waitForServerText(unique);
        scenario.close();
    }

    @Test public void albumExportCreatesRealPng() {
        Intent intent = new Intent(context(), DiaryAlbumExportActivity.class);
        intent.putExtra(DiaryAlbumExportActivity.EXTRA_MONTH, month);
        ActivityScenario<DiaryAlbumExportActivity> scenario = ActivityScenario.launch(intent);
        waitForEnabled(R.id.btn_share_export);
        scenario.onActivity(activity -> {
            File directory = new File(activity.getCacheDir(), "diary_exports");
            File[] files = directory.listFiles((dir, name) -> name.endsWith(".png"));
            assertTrue(files != null && files.length > 0);
            for (File file : files) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                assertTrue(options.outWidth == 1080);
                assertTrue(options.outHeight > 0 && options.outHeight <= 4096);
            }
        });
        scenario.close();
    }

    @Test public void captureRealDiaryScreens() {
        String seedText = "今天的落日很普通，但一起看到就很值得记住。";
        ActivityScenario<DiaryHomeActivity> home = ActivityScenario.launch(DiaryHomeActivity.class);
        home.onActivity(activity -> {
            android.view.ViewGroup refresh = activity.findViewById(R.id.swipe_refresh);
            ((androidx.core.widget.NestedScrollView) refresh.getChildAt(0))
                    .fullScroll(android.view.View.FOCUS_DOWN);
        });
        waitForText(seedText);
        capture(home, "01-home.png");
        home.close();

        Intent detailIntent = new Intent(context(), DiaryDetailActivity.class);
        detailIntent.putExtra(DiaryDetailActivity.EXTRA_DIARY_ID,
                InstrumentationRegistry.getArguments().getString("diary_test_post_id"));
        ActivityScenario<DiaryDetailActivity> detail = ActivityScenario.launch(detailIntent);
        waitForText("下次也一起去看。");
        capture(detail, "03-detail.png");
        detail.close();

        ActivityScenario<DiaryEditActivity> edit = ActivityScenario.launch(DiaryEditActivity.class);
        waitForText("预览并发布");
        capture(edit, "02-edit.png");
        edit.close();

        Intent albumIntent = new Intent(context(), com.example.couplecredit.activity.DiaryAlbumActivity.class);
        ActivityScenario<com.example.couplecredit.activity.DiaryAlbumActivity> album =
                ActivityScenario.launch(albumIntent);
        waitForText("按经历日期装订成册 · 正文超过200字时仅收录摘要");
        capture(album, "04-album.png");
        album.close();

        Intent exportIntent = new Intent(context(), DiaryAlbumExportActivity.class);
        exportIntent.putExtra(DiaryAlbumExportActivity.EXTRA_MONTH, month);
        ActivityScenario<DiaryAlbumExportActivity> export = ActivityScenario.launch(exportIntent);
        waitForEnabled(R.id.btn_share_export);
        capture(export, "05-export.png");
        export.close();
    }

    private void capture(ActivityScenario<?> scenario, String filename) {
        scenario.onActivity(activity -> {
            java.io.File directory = new java.io.File(activity.getExternalFilesDir(null), "diary-real");
            assertTrue(directory.exists() || directory.mkdirs());
            android.view.View decor = activity.getWindow().getDecorView();
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    decor.getWidth(), decor.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            decor.draw(new android.graphics.Canvas(bitmap));
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(new java.io.File(directory, filename))) {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
            } catch (java.io.IOException error) {
                throw new RuntimeException(error);
            } finally {
                bitmap.recycle();
            }
        });
    }

    private android.content.Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private void waitForText(String text) {
        long end = SystemClock.uptimeMillis() + 20_000;
        while (SystemClock.uptimeMillis() < end) {
            try {
                onView(withText(text)).check(matches(isDisplayed()));
                return;
            } catch (Throwable ignored) {
                SystemClock.sleep(300);
            }
        }
        onView(withText(text)).check(matches(isDisplayed()));
    }

    private void waitForEnabled(int id) {
        long end = SystemClock.uptimeMillis() + 30_000;
        while (SystemClock.uptimeMillis() < end) {
            try {
                onView(withId(id)).check(matches(androidx.test.espresso.matcher.ViewMatchers.isEnabled()));
                return;
            } catch (Throwable ignored) {
                SystemClock.sleep(300);
            }
        }
        onView(withId(id)).check(matches(androidx.test.espresso.matcher.ViewMatchers.isEnabled()));
    }

    private void waitForServerText(String expected) {
        long end = SystemClock.uptimeMillis() + 20_000;
        while (SystemClock.uptimeMillis() < end) {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl
                        + "/api/diary?month=" + month + "&limit=20").openConnection();
                connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setConnectTimeout(3000);
                connection.setReadTimeout(3000);
                int status = connection.getResponseCode();
                if (status == 200) {
                    StringBuilder json = new StringBuilder();
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) json.append(line);
                    }
                    if (json.toString().contains(expected)) return;
                }
            } catch (Exception ignored) {
            }
            SystemClock.sleep(400);
        }
        throw new AssertionError("Published text was not found on isolated server: " + expected);
    }
}
