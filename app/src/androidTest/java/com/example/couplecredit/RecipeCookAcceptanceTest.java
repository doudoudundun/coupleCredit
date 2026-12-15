package com.example.couplecredit;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.couplecredit.activity.CartActivity;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.hasSibling;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

/** Run only on an empty, dedicated emulator with -e recipe_cook_isolated true. */
@RunWith(AndroidJUnit4.class)
public class RecipeCookAcceptanceTest {
    private Context context;
    private Fixture fixture;
    private boolean isolated;

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("explicit isolated-emulator flag required", "true".equals(
                InstrumentationRegistry.getArguments().getString("recipe_cook_isolated")));
        String device = (Build.FINGERPRINT + " " + Build.HARDWARE + " " + Build.PRODUCT).toLowerCase();
        Assume.assumeTrue("emulator required", device.contains("generic") || device.contains("emulator")
                || device.contains("ranchu") || device.contains("goldfish") || device.contains("sdk_gphone"));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        for (String name : Arrays.asList("user_prefs", "api_config", "recipe_cart", "recipe_cook_intents_v1")) {
            assertTrue("Use a fresh isolated app install; nonempty " + name,
                    context.getSharedPreferences(name, Context.MODE_PRIVATE).getAll().isEmpty());
        }
        isolated = true;
        fixture = new Fixture();
        ApiConfigManager.setCustomBaseUrl(context, fixture.baseUrl());
        assertTrue(UserInfoManager.saveUserInfo(context, "isolated_fixture", 940007));
        UserInfoManager.saveTokens(context, "fixture-token", null);
    }

    @After public void tearDown() throws Exception {
        if (!isolated) return;
        String fixtureBase = fixture == null ? null : fixture.baseUrl();
        if (fixture != null) fixture.close();
        // Do not clear a session installed by someone else while this test was running.
        if (UserInfoManager.getCurrentUserId(context) != 940007
                || !"isolated_fixture".equals(UserInfoManager.getCurrentUsername(context))
                || !"fixture-token".equals(UserInfoManager.getAccessToken(context))) return;
        UserInfoManager.clearUserInfo(context);
        SharedPreferences api = context.getSharedPreferences("api_config", Context.MODE_PRIVATE);
        if (fixtureBase != null && fixtureBase.equals(api.getString("custom_base_url", null)))
            api.edit().remove("custom_base_url").commit();
        for (String name : Arrays.asList("recipe_cart", "recipe_cook_intents_v1"))
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void partialResultChoicesAndUnknownRetryPreserveIntent() throws Exception {
        SharedPreferences cart = context.getSharedPreferences("recipe_cart", Context.MODE_PRIVATE);
        cart.edit().putString("cart_items", new Gson().toJson(Arrays.asList(recipe(101, "旧蛋羹", null))))
                .putString("cart_pending_v1_999_bG9jYWw_r_0", "[{\"recipeId\":900,\"title\":\"其他账号\"}]")
                .commit();
        addToCart(101, "蛋羹", 180d);
        addToCart(102, "时蔬", null);
        try (ActivityScenario<CartActivity> scenario = ActivityScenario.launch(CartActivity.class)) {
            waitView(withId(R.id.btn_review_legacy_cart));
            waitEnabled(withId(R.id.btn_review_legacy_cart));
            assertEquals(0, fixture.cooks.size());
            assertTrue(cart.getString("cart_items", "").contains("旧蛋羹"));
            onView(withId(R.id.btn_review_legacy_cart)).perform(click());
            waitView(withText("确认加入"));
            onView(withText(containsString("旧蛋羹 → 当前菜谱：蛋羹"))).check(matches(isDisplayed()));
            assertTrue("confirmation must precede migration", cart.getString("cart_items", "").contains("旧蛋羹"));
            onView(withText("确认加入")).perform(click());
            waitView(withText("蛋羹"));
            boolean foundCategory = false;
            for (AuthApiModels.RecipeItemData item : CartActivity.getCartItems(context)) {
                if (item.recipeId == 101) {
                    assertEquals(Integer.valueOf(7), item.categoryId);
                    foundCategory = true;
                }
            }
            assertTrue("verified category retained", foundCategory);
            waitView(withText("今日热量加载失败"));
            onView(withText(containsString("部分待补"))).check(matches(isDisplayed()));
            assertEquals("[]", cart.getString("cart_items", null));
            assertTrue(cart.getString("cart_pending_v1_999_bG9jYWw_r_0", "").contains("其他账号"));
            assertTargets(scenario);
            screenshot("cart-before-cook.png");

            onView(withId(R.id.btn_cook_all)).perform(click());
            waitView(withText("鸡蛋 · 库存 2 个"));
            onView(withText("暂不选择")).perform(click());
            waitView(withText("本餐烹饪结果"));
            onView(withText(containsString("待选择库存，本次未烹饪"))).check(matches(isDisplayed()));
            onView(withText("好的")).perform(click());
            waitView(rowStatus("蛋羹", "待核对：请选择库存"));
            assertEquals("canceling choices must still process the other dish", 1, fixture.forRecipe(102).size());
            onView(allOf(withId(R.id.btn_cart_action), hasSibling(withText("蛋羹")))).perform(click());
            waitView(withText("鸡蛋 · 库存 2 个"));
            onView(withText("鸡蛋 · 库存 2 个")).perform(click());
            onView(withText("确认并烹饪")).perform(click());
            waitView(withText("本餐烹饪结果"));
            onView(withText(containsString("需求 1 勺，库存不足；实际扣减请核对物资")))
                    .check(matches(isDisplayed()));
            onView(withText(containsString("未扣减（单位无法换算）"))).check(matches(isDisplayed()));
            screenshot("partial-result.png");
            onView(withText("好的")).perform(click());
            waitView(rowStatus("蛋羹", "完成"));
            scenario.onActivity(activity -> ((androidx.recyclerview.widget.RecyclerView)
                    activity.findViewById(R.id.rv_cart_list)).scrollToPosition(1));
            waitView(rowStatus("时蔬", "待核对：结果未确认"));
            assertEquals(2, fixture.forRecipe(101).size());
            assertEquals(1, fixture.forRecipe(102).size());
            JsonObject beforeChoice = fixture.forRecipe(101).get(0);
            JsonObject afterChoice = fixture.forRecipe(101).get(1);
            assertTrue(beforeChoice.get("inventoryChoices").isJsonNull());
            assertNotEquals(beforeChoice.get("idempotencyKey").getAsString(),
                    afterChoice.get("idempotencyKey").getAsString());
            assertEquals(201, afterChoice.getAsJsonObject("inventoryChoices").get("77").getAsInt());

            onView(withId(R.id.btn_cook_all)).perform(click());
            waitView(withText("本餐烹饪结果"));
            onView(withText("好的")).perform(click());
            waitView(rowStatus("时蔬", "完成"));
            assertEquals("completed dish must not run twice", 2, fixture.forRecipe(101).size());
            List<JsonObject> retries = fixture.forRecipe(102);
            assertEquals(2, retries.size());
            assertEquals(retries.get(0).get("idempotencyKey"), retries.get(1).get("idempotencyKey"));
            assertEquals(retries.get(0).get("inventoryChoices"), retries.get(1).get("inventoryChoices"));
            onView(withId(R.id.btn_cook_all)).check(matches(not(isEnabled())));
        }
    }

    @Test public void recreatedActivityObservesInFlightReceiptWithoutResubmitting() throws Exception {
        fixture.delay103 = true;
        addToCart(103, "慢炖菜", null);
        try (ActivityScenario<CartActivity> scenario = ActivityScenario.launch(CartActivity.class)) {
            waitView(withId(R.id.btn_review_legacy_cart));
            onView(withId(R.id.btn_review_legacy_cart)).perform(click());
            waitView(withText("确认加入"));
            onView(withText("确认加入")).perform(click());
            waitView(withText("慢炖菜"));
            // Do not ask Espresso to wait for AsyncTask idleness while this fixture
            // deliberately holds the HTTP response open.
            scenario.onActivity(activity -> activity.findViewById(R.id.btn_cook_all).performClick());
            assertTrue("fixture did not receive cook", fixture.received103.await(10, TimeUnit.SECONDS));
            assertEquals(1, fixture.forRecipe(103).size());
            scenario.recreate();
            assertEquals("recreation must not submit another request", 1, fixture.forRecipe(103).size());
            fixture.release103.countDown();
            waitView(rowStatus("慢炖菜", "完成"));
            assertEquals(1, fixture.forRecipe(103).size());
            onView(withId(R.id.btn_cook_all)).check(matches(not(isEnabled())));
            screenshot("receipt-after-recreate.png");
        }
    }

    @Test public void scopeChangeClosesOldChoiceBeforeItCanWrite() throws Exception {
        addToCart(101, "蛋羹", null);
        try (ActivityScenario<CartActivity> scenario = ActivityScenario.launch(CartActivity.class)) {
            waitView(withId(R.id.btn_review_legacy_cart));
            onView(withId(R.id.btn_review_legacy_cart)).perform(click());
            waitView(withText("确认加入"));
            onView(withText("确认加入")).perform(click());
            waitView(withText("蛋羹"));
            onView(withId(R.id.btn_cook_all)).perform(click());
            waitView(withText("确认并烹饪"));
            scenario.onActivity(activity -> UserInfoManager.saveRelationshipId(activity, 31));
            waitGone(withText("确认并烹饪"));
            assertEquals("old dialog must not submit a choice in the new scope", 1, fixture.forRecipe(101).size());
        }
    }

    @Test public void scopeChangeClosesOldNewAttemptConfirmation() throws Exception {
        addToCart(103, "慢炖菜", null);
        try (ActivityScenario<CartActivity> scenario = ActivityScenario.launch(CartActivity.class)) {
            waitView(withId(R.id.btn_review_legacy_cart));
            onView(withId(R.id.btn_review_legacy_cart)).perform(click());
            waitView(withText("确认加入"));
            onView(withText("确认加入")).perform(click());
            waitView(withText("慢炖菜"));
            onView(withId(R.id.btn_cook_all)).perform(click());
            waitView(withText("本餐烹饪结果"));
            onView(withText("好的")).perform(click());
            waitView(withText("查看结果"));
            onView(withText("查看结果")).perform(click());
            waitView(withText("再次烹饪"));
            onView(withText("再次烹饪")).perform(click());
            waitView(withText("确认"));
            scenario.onActivity(activity -> UserInfoManager.saveRelationshipId(activity, 31));
            waitGone(withText("确认"));
            assertEquals("old confirmation must not start another cooking", 1, fixture.forRecipe(103).size());
        }
    }

    @Test public void abandoningReviewDoesNotSubmitOrClaimKnownResult() throws Exception {
        addToCart(102, "时蔬", null);
        try (ActivityScenario<CartActivity> scenario = ActivityScenario.launch(CartActivity.class)) {
            waitView(withId(R.id.btn_review_legacy_cart));
            onView(withId(R.id.btn_review_legacy_cart)).perform(click());
            waitView(withText("确认加入"));
            onView(withText("确认加入")).perform(click());
            waitView(withText("时蔬"));
            onView(withId(R.id.btn_cook_all)).perform(click());
            waitView(withText("本餐烹饪结果"));
            onView(withText("好的")).perform(click());
            waitView(rowStatus("时蔬", "待核对：结果未确认"));
            onView(withText("核对上次结果")).perform(click());
            waitView(withText("已检查，放弃核对"));
            onView(withText("已检查，放弃核对")).perform(click());
            waitView(withText(containsString("不会撤销可能已扣减的库存")));
            onView(withText("已检查，放弃核对")).perform(click());
            waitView(rowStatus("时蔬", "结果未知 · 已放弃核对"));
            assertEquals("abandoning review must not submit", 1, fixture.forRecipe(102).size());
            onView(withId(R.id.btn_cook_all)).check(matches(not(isEnabled())));
        }
    }

    private void addToCart(int id, String title, Double calories) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(
                () -> CartActivity.addToCart(context, recipe(id, title, calories)));
    }

    private static AuthApiModels.RecipeItemData recipe(int id, String title, Double calories) {
        AuthApiModels.RecipeItemData item = new AuthApiModels.RecipeItemData();
        item.recipeId = id;
        item.title = title;
        item.totalCalories = calories;
        item.ingredientCount = 1;
        return item;
    }

    private static Matcher<View> rowStatus(String title, String status) {
        return allOf(withId(R.id.tv_cart_status), withText(status), hasSibling(withText(title)));
    }

    private static void waitView(Matcher<View> matcher) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Throwable last = null;
        while (SystemClock.uptimeMillis() < deadline) {
            try { onView(matcher).check(matches(isDisplayed())); return; }
            catch (RuntimeException | AssertionError failure) { last = failure; SystemClock.sleep(100); }
        }
        throw new AssertionError("Timed out waiting for " + matcher, last);
    }

    private static void waitEnabled(Matcher<View> matcher) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Throwable last = null;
        while (SystemClock.uptimeMillis() < deadline) {
            try { onView(matcher).check(matches(isEnabled())); return; }
            catch (RuntimeException | AssertionError failure) { last = failure; SystemClock.sleep(100); }
        }
        throw new AssertionError("Timed out waiting for enabled " + matcher, last);
    }

    private static void waitGone(Matcher<View> matcher) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Throwable last = null;
        while (SystemClock.uptimeMillis() < deadline) {
            try { onView(matcher).check(doesNotExist()); return; }
            catch (RuntimeException | AssertionError failure) { last = failure; SystemClock.sleep(100); }
        }
        throw new AssertionError("Timed out waiting for dismissal " + matcher, last);
    }

    private static void assertTargets(ActivityScenario<CartActivity> scenario) {
        scenario.onActivity(activity -> {
            float density = activity.getResources().getDisplayMetrics().density;
            for (int id : new int[]{R.id.btn_back, R.id.btn_add_more, R.id.btn_cook_all}) {
                View view = activity.findViewById(id);
                assertTrue("target height " + id, view.getHeight() + 1 >= 48 * density);
                assertTrue("target width " + id, view.getWidth() + 1 >= 48 * density);
            }
            androidx.recyclerview.widget.RecyclerView list = activity.findViewById(R.id.rv_cart_list);
            View row = list.getChildAt(0);
            assertNotNull("recipe row laid out", row);
            for (int id : new int[]{R.id.btn_cart_remove, R.id.btn_cart_action}) {
                View target = row.findViewById(id);
                assertTrue("row target height " + id, target.getHeight() + 1 >= 48 * density);
                assertTrue("row target width " + id, target.getWidth() + 1 >= 48 * density);
            }
            for (int id : new int[]{R.id.tv_cart_title, R.id.tv_cart_status, R.id.btn_cart_action}) {
                TextView text = row.findViewById(id);
                assertNotNull(text.getLayout());
                for (int line = 0; line < text.getLayout().getLineCount(); line++) {
                    assertEquals("unexpected ellipsis " + id, 0, text.getLayout().getEllipsisCount(line));
                    assertTrue("text clipped " + id, text.getLayout().getLineRight(line)
                            <= text.getWidth() - text.getTotalPaddingRight() + 1);
                }
            }
        });
    }

    private void screenshot(String name) throws Exception {
        File dir = new File(context.getFilesDir(), "recipe-cook-acceptance");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        }
        bitmap.recycle();
    }

    /** Serves only 127.0.0.1; no production app, test server, or external network is contacted. */
    private static final class Fixture implements AutoCloseable {
        final ServerSocket server;
        final List<Request> cooks = new CopyOnWriteArrayList<>();
        final CountDownLatch received103 = new CountDownLatch(1);
        final CountDownLatch release103 = new CountDownLatch(1);
        volatile boolean delay103;
        volatile boolean closed;

        Fixture() throws Exception {
            server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            Thread accept = new Thread(() -> {
                while (!closed) try {
                    Socket socket = server.accept();
                    Thread worker = new Thread(() -> handle(socket), "recipe-fixture-request");
                    worker.setDaemon(true);
                    worker.start();
                } catch (Exception ignored) { if (closed) return; }
            }, "recipe-fixture-listener");
            accept.setDaemon(true);
            accept.start();
        }
        String baseUrl() { return "http://127.0.0.1:" + server.getLocalPort(); }
        List<JsonObject> forRecipe(int id) {
            List<JsonObject> result = new java.util.ArrayList<>();
            for (Request request : cooks) if (request.id == id) result.add(request.body);
            return result;
        }
        void handle(Socket socket) {
            try (Socket connection = socket) {
                connection.setSoTimeout(10000);
                InputStream in = new BufferedInputStream(connection.getInputStream());
                ByteArrayOutputStream headers = new ByteArrayOutputStream();
                int last = 0, next;
                while ((next = in.read()) != -1) {
                    headers.write(next);
                    last = (last << 8) | next;
                    if (last == 0x0d0a0d0a) break;
                }
                String raw = headers.toString("UTF-8");
                String[] lines = raw.split("\r\n");
                String[] first = lines[0].split(" ");
                int length = 0;
                for (String line : lines) if (line.toLowerCase().startsWith("content-length:"))
                    length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                byte[] bodyBytes = new byte[length];
                for (int count = 0; count < length;) {
                    int read = in.read(bodyBytes, count, length - count);
                    if (read < 0) throw new IllegalStateException("short request");
                    count += read;
                }
                String path = first[1];
                int status = 200;
                String response;
                if (path.startsWith("/api/couple/relationship-id")) {
                    response = "{\"ok\":true,\"data\":{\"relationshipId\":null}}";
                } else if (path.startsWith("/api/calorie/today")) {
                    status = 503;
                    response = error("UNAVAILABLE", "fixture unavailable");
                } else if (path.startsWith("/api/recipes/") && path.contains("/cook")) {
                    int id = Integer.parseInt(path.split("/")[3]);
                    JsonObject body = JsonParser.parseString(new String(bodyBytes, StandardCharsets.UTF_8)).getAsJsonObject();
                    cooks.add(new Request(id, body));
                    if (id == 101 && (body.get("inventoryChoices") == null || body.get("inventoryChoices").isJsonNull())) {
                        status = 409;
                        response = "{\"ok\":false,\"error\":{\"code\":\"INGREDIENT_AMBIGUOUS\",\"message\":\"请选择库存\","
                                + "\"ambiguous\":[{\"ingredientId\":77,\"ingredientName\":\"鸡蛋\",\"quantity\":1,\"unit\":\"个\","
                                + "\"candidates\":[{\"inventoryId\":201,\"name\":\"鸡蛋\",\"quantity\":2,\"unit\":\"个\"},"
                                + "{\"inventoryId\":202,\"name\":\"鸡蛋\",\"quantity\":4,\"unit\":\"盒\"}]}]}}";
                    } else if (id == 102 && forRecipe(102).size() == 1) {
                        status = 503;
                        response = error("UNAVAILABLE", "结果暂不可确认");
                    } else {
                        if (id == 103 && delay103) { received103.countDown(); release103.await(10, TimeUnit.SECONDS); }
                        response = receipt();
                    }
                } else if (path.startsWith("/api/recipes/")) {
                    int id = Integer.parseInt(path.split("/")[3].split("\\?")[0]);
                    String title = id == 101 ? "蛋羹" : id == 102 ? "时蔬" : "慢炖菜";
                    response = "{\"ok\":true,\"data\":{\"recipeId\":" + id + ",\"userId\":940007,\"title\":\""
                            + title + "\",\"categoryId\":" + (id == 101 ? "7" : "null")
                            + ",\"totalCalories\":" + (id == 101 ? "180" : "null") + ",\"ingredients\":[]}}";
                } else {
                    status = 404;
                    response = error("NOT_FOUND", "fixture route missing");
                }
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                String head = "HTTP/1.1 " + status + " Fixture\r\nContent-Type: application/json; charset=utf-8\r\n"
                        + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
                connection.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
                connection.getOutputStream().write(bytes);
                connection.getOutputStream().flush();
            } catch (Exception ignored) { }
        }
        static String error(String code, String message) {
            return "{\"ok\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}";
        }
        static String receipt() {
            return "{\"ok\":true,\"data\":{\"results\":["
                    + "{\"name\":\"鸡蛋\",\"consumed\":1,\"unit\":\"个\",\"hadEnough\":true},"
                    + "{\"name\":\"油\",\"consumed\":1,\"unit\":\"勺\",\"hadEnough\":false},"
                    + "{\"name\":\"豆腐\",\"consumed\":0,\"unit\":\"盒\",\"hadEnough\":false,\"skipped\":\"unit_mismatch\"}],"
                    + "\"warnings\":[\"库存不足\"],\"mealRecord\":null}}";
        }
        @Override public void close() throws Exception { closed = true; release103.countDown(); server.close(); }
    }
    private static final class Request {
        final int id;
        final JsonObject body;
        Request(int id, JsonObject body) { this.id = id; this.body = body; }
    }
}
