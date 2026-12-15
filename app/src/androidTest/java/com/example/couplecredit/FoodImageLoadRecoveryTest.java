package com.example.couplecredit;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.rules.ActivityScenarioRule;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.example.couplecredit.utils.FoodImageRequest;
import com.example.couplecredit.activity.FoodAiActivity;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Real Glide/HTTP integration; device-local server, no API preference changes or analysis calls. */
@RunWith(AndroidJUnit4.class)
public class FoodImageLoadRecoveryTest {
    @Rule public final ActivityScenarioRule<FoodAiActivity> foregroundActivity =
            new ActivityScenarioRule<>(FoodAiActivity.class);

    @Before public void requireResumedForegroundActivity() throws Exception {
        ActivityScenario<FoodAiActivity> scenario = foregroundActivity.getScenario();
        trace("foreground.scenario exists=" + (scenario != null));
        assertNotNull("Each image test requires its own foreground Activity scenario", scenario);
        trace("foreground.scenario state=" + scenario.getState().name());
        assertEquals("Image retries are tested while the food UI is RESUMED",
                Lifecycle.State.RESUMED, scenario.getState());
        AtomicBoolean focused = new AtomicBoolean();
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            main(() -> scenario.onActivity(activity -> focused.set(
                    activity.hasWindowFocus() && !activity.isFinishing())));
            if (focused.get()) break;
            Thread.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        trace("foreground.window focused=" + focused.get() + " state=" + scenario.getState().name());
        assertEquals(Lifecycle.State.RESUMED, scenario.getState());
        assertTrue("Food UI must actually receive foreground window focus", focused.get());
    }

    // Resolve the local cache once; method-entry/callback trace never calls instrumentation IPC.
    private static final File QA_TRACE = new File(InstrumentationRegistry.getInstrumentation()
            .getTargetContext().getCacheDir(), "food-image-recovery-v62.trace");
    private static final AtomicInteger MAIN_CALLS = new AtomicInteger();

    private static void trace(String stage) {
        String line = "uptime=" + SystemClock.uptimeMillis() + " pid=" + android.os.Process.myPid()
                + " thread=" + Thread.currentThread().getName().replace('\n', ' ').replace('\r', ' ')
                + " " + stage + "\n";
        // Separate O_APPEND writes, no shared Java lock, buffer, fsync or network operation.
        try (FileOutputStream output = new FileOutputStream(QA_TRACE, true)) {
            output.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (Exception unavailable) {
            System.err.println("FOOD_IMAGE_QA_TRACE_UNAVAILABLE " + unavailable.getClass().getSimpleName());
        }
    }

    private interface Response { void write(String path, OutputStream out) throws Exception; }
    private static final class HttpFixture implements AutoCloseable {
        final ServerSocket server;
        final List<String> paths = Collections.synchronizedList(new ArrayList<>());
        volatile boolean running = true;
        HttpFixture(Response response) throws Exception {
            trace("fixture.construct.enter");
            trace("fixture.socket.create.before");
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            trace("fixture.socket.create.after");
            Thread accept = new Thread(() -> {
                while (running) try {
                    trace("http.accept.before");
                    Socket socket = server.accept();
                    trace("http.accept.after");
                    Thread worker = new Thread(() -> {
                        try (Socket s = socket) {
                            s.setSoTimeout(3000);
                            BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                            String first = reader.readLine();
                            if (first == null) return;
                            String path = first.split(" ")[1];
                            String line;
                            while ((line = reader.readLine()) != null && !line.isEmpty()) { }
                            trace("http.headers.complete");
                            paths.add(path);
                            trace("http.response.write.before");
                            response.write(path, s.getOutputStream());
                            trace("http.response.write.after");
                        } catch (Exception ignored) {
                            trace("http.response.error " + ignored.getClass().getSimpleName());
                        }
                    }, "food-image-http-response");
                    worker.setDaemon(true);
                    worker.start();
                } catch (Exception ignored) {
                    trace("http.accept.error " + ignored.getClass().getSimpleName());
                }
            }, "food-image-http-accept");
            accept.setDaemon(true);
            trace("fixture.acceptThread.start.before");
            accept.start();
            trace("fixture.acceptThread.start.after");
            trace("fixture.construct.exit");
        }
        String url(String name) { return "http://127.0.0.1:" + server.getLocalPort() + "/images/" + name + ".png"; }
        @Override public void close() throws Exception {
            trace("fixture.close.enter");
            running = false;
            try { server.close(); }
            finally { trace("fixture.close.exit"); }
        }
    }

    private static byte[] png() {
        trace("png.create.before");
        Bitmap bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        trace("png.create.after");
        bitmap.eraseColor(Color.GREEN);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        trace("png.compress.before");
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        trace("png.compress.after");
        bitmap.recycle();
        trace("png.recycle.after");
        return out.toByteArray();
    }
    private static void respond(OutputStream out, byte[] png, boolean truncated) throws Exception {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + png.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(png, 0, truncated ? 16 : png.length);
        out.flush();
    }
    private static void unavailable(OutputStream out) throws Exception {
        out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }
    private static void main(Runnable action) {
        int call = MAIN_CALLS.incrementAndGet();
        trace("main." + call + ".enter");
        if (Looper.myLooper() == Looper.getMainLooper()) {
            trace("main." + call + ".action.enter");
            try { action.run(); }
            finally { trace("main." + call + ".action.exit"); }
            return;
        }
        Handler handler = new Handler(Looper.getMainLooper());
        FutureTask<Void> task = new FutureTask<>(() -> {
            trace("main." + call + ".action.enter");
            try { action.run(); }
            finally { trace("main." + call + ".action.exit"); }
        }, null);
        trace("main." + call + ".post.before");
        if (!handler.post(task)) throw new AssertionError("Main looper rejected test task");
        trace("main." + call + ".post.after");
        try {
            task.get(8, TimeUnit.SECONDS);
            trace("main." + call + ".get.complete");
        } catch (TimeoutException timeout) {
            trace("main." + call + ".get.timeout");
            task.cancel(false);
            handler.removeCallbacks(task);
            timeoutMethodStacks();
            throw new AssertionError("Test main-thread task did not complete within 8 seconds", timeout);
        } catch (InterruptedException interrupted) {
            trace("main." + call + ".get.interrupted");
            task.cancel(false);
            handler.removeCallbacks(task);
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while awaiting main-thread test task", interrupted);
        } catch (ExecutionException failed) {
            trace("main." + call + ".get.failed");
            Throwable cause = failed.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new AssertionError("Main-thread test task failed", cause);
        }
    }

    private static void timeoutMethodStacks() {
        System.err.println("FOOD_IMAGE_MAIN_TIMEOUT: method stacks only");
        Thread capture = new Thread(() -> {
            try {
                for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                    String name = entry.getKey().getName();
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (!(lower.equals("main") || lower.contains("instr") || lower.contains("junit")
                            || lower.contains("testrunner") || lower.contains("glide")
                            || lower.contains("food-image") || lower.contains("binder"))) continue;
                    System.err.println("THREAD " + name + " STATUS " + entry.getKey().getState());
                    for (StackTraceElement frame : entry.getValue()) {
                        System.err.println("  " + frame.getClassName() + "." + frame.getMethodName()
                                + ":" + frame.getLineNumber());
                    }
                }
            } catch (RuntimeException unavailable) {
                System.err.println("FOOD_IMAGE_MAIN_TIMEOUT: stack capture unavailable "
                        + unavailable.getClass().getSimpleName());
            }
        }, "food-image-timeout-stack-capture");
        capture.setDaemon(true);
        capture.start();
        try {
            capture.join(1000);
            if (capture.isAlive()) System.err.println("FOOD_IMAGE_MAIN_TIMEOUT: stack capture exceeded 1 second");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            System.err.println("FOOD_IMAGE_MAIN_TIMEOUT: stack capture interrupted");
        }
    }
    private static FoodImageRequest load(String url, FoodImageRequest.Listener listener) {
        trace("load.enter");
        AtomicReference<FoodImageRequest> result = new AtomicReference<>();
        main(() -> {
            trace("load.context.before");
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            trace("load.glide.before");
            RequestManager manager = Glide.with(context.getApplicationContext());
            trace("load.glide.after");
            FoodImageRequest request = new FoodImageRequest(manager, manager.asBitmap().load(url)
                    .override(1024).disallowHardwareConfig().skipMemoryCache(true)
                    .diskCacheStrategy(DiskCacheStrategy.NONE), listener);
            result.set(request);
            trace("load.request.start.before");
            request.start();
            trace("load.request.start.after");
        });
        trace("load.exit");
        return result.get();
    }
    private static void onlyImageGets(HttpFixture http) {
        assertFalse(http.paths.isEmpty());
        for (String path : http.paths) assertTrue("Must never issue analyze/nutrition/segmentation: " + path, path.startsWith("/images/"));
    }

    @Test public void disconnectedFirstDownloadRetriesOnceAndLoadsRealPng() throws Exception {
        byte[] image = png();
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch loaded = new CountDownLatch(1);
        try (HttpFixture http = new HttpFixture((path, out) -> respond(out, image, attempts.incrementAndGet() == 1))) {
            FoodImageRequest request = load(http.url("disconnect"), (r, state, bitmap) -> {
                if (state == FoodImageRequest.State.LOADED) {
                    assertEquals(Color.GREEN, bitmap.getPixel(16, 16));
                    loaded.countDown();
                }
            });
            try {
                assertTrue("Truncated PNG should recover without new analysis", loaded.await(10, TimeUnit.SECONDS));
                assertEquals(2, attempts.get());
                main(() -> assertFalse("Loaded images are not manually re-requested", request.retryFailed()));
                onlyImageGets(http);
            } finally { main(request::cancel); }
        }
    }

    @Test public void slowImageBeyondOldDefaultLoadsWithoutRetry() throws Exception {
        byte[] image = png();
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch loaded = new CountDownLatch(1);
        try (HttpFixture http = new HttpFixture((path, out) -> {
            attempts.incrementAndGet();
            Thread.sleep(3200);
            respond(out, image, false);
        })) {
            FoodImageRequest request = load(http.url("slow"), (r, state, bitmap) -> {
                if (state == FoodImageRequest.State.LOADED) loaded.countDown();
            });
            try {
                assertTrue(loaded.await(8, TimeUnit.SECONDS));
                assertEquals("Explicit timeout should tolerate a 3.2-second response", 1, attempts.get());
            } finally { main(request::cancel); }
        }
    }

    @Test public void persistentFailureStopsThenExplicitRetryOnlyReloadsFailedImage() throws Exception {
        trace("persistent.enter");
        trace("persistent.png.before");
        byte[] image = png();
        trace("persistent.png.after");
        AtomicBoolean healthy = new AtomicBoolean();
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch failed = new CountDownLatch(1), loaded = new CountDownLatch(1);
        trace("persistent.fixture.before");
        try (HttpFixture http = new HttpFixture((path, out) -> {
            int count = attempts.incrementAndGet();
            trace("persistent.http.response.before count=" + count);
            if (healthy.get()) respond(out, image, false); else unavailable(out);
            trace("persistent.http.response.after count=" + count);
        })) {
            trace("persistent.fixture.after");
            trace("persistent.load.before");
            FoodImageRequest request = load(http.url("manual"), (r, state, bitmap) -> {
                trace("persistent.listener state=" + state.name() + " attempts=" + attempts.get());
                if (state == FoodImageRequest.State.FAILED) failed.countDown();
                if (state == FoodImageRequest.State.LOADED) loaded.countDown();
            });
            trace("persistent.load.after");
            try {
                trace("persistent.failed.await.before");
                assertTrue(failed.await(10, TimeUnit.SECONDS));
                trace("persistent.failed.await.after");
                assertEquals("Initial plus one bounded automatic retry", 2, attempts.get());
                trace("persistent.stability.sleep.before");
                Thread.sleep(900);
                trace("persistent.stability.sleep.after");
                assertEquals("Terminal failure must not loop", 2, attempts.get());
                healthy.set(true);
                trace("persistent.manualRetry.before");
                main(() -> {
                    trace("persistent.manualRetry.main.enter");
                    try { assertTrue(request.retryFailed()); }
                    finally { trace("persistent.manualRetry.main.exit"); }
                });
                trace("persistent.manualRetry.after");
                trace("persistent.loaded.await.before");
                assertTrue(loaded.await(10, TimeUnit.SECONDS));
                trace("persistent.loaded.await.after");
                assertEquals(3, attempts.get());
                trace("persistent.onlyImageGets.before");
                onlyImageGets(http);
                trace("persistent.onlyImageGets.after");
            } finally {
                trace("persistent.cleanup.before");
                try { main(request::cancel); }
                finally { trace("persistent.cleanup.after"); }
            }
            trace("persistent.body.exit");
        }
        trace("persistent.exit");
    }

    @Test public void changedUrlCancelsOldCompletionAndLeavesNewImageLoaded() throws Exception {
        byte[] image = png();
        CountDownLatch oldEntered = new CountDownLatch(1), releaseOld = new CountDownLatch(1), loaded = new CountDownLatch(1);
        AtomicInteger staleLoaded = new AtomicInteger();
        try (HttpFixture http = new HttpFixture((path, out) -> {
            if (path.contains("old")) { oldEntered.countDown(); releaseOld.await(5, TimeUnit.SECONDS); }
            respond(out, image, false);
        })) {
            FoodImageRequest old = load(http.url("old"), (r, state, bitmap) -> {
                if (state == FoodImageRequest.State.LOADED) staleLoaded.incrementAndGet();
            });
            assertTrue(oldEntered.await(5, TimeUnit.SECONDS));
            main(old::cancel);
            FoodImageRequest current = load(http.url("new"), (r, state, bitmap) -> {
                if (state == FoodImageRequest.State.LOADED) loaded.countDown();
            });
            try {
                assertTrue(loaded.await(5, TimeUnit.SECONDS));
                releaseOld.countDown();
                Thread.sleep(900);
                assertEquals("Cancelled/removed draft target must never deliver stale pixels", 0, staleLoaded.get());
                onlyImageGets(http);
            } finally { releaseOld.countDown(); main(current::cancel); }
        }
    }

    @Test public void removedTargetCancelsPendingAutomaticRetry() throws Exception {
        CountDownLatch firstFailed = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        try (HttpFixture http = new HttpFixture((path, out) -> { attempts.incrementAndGet(); unavailable(out); })) {
            FoodImageRequest request = load(http.url("removed"), (r, state, bitmap) -> {
                if (state == FoodImageRequest.State.LOADING && attempts.get() > 0) firstFailed.countDown();
            });
            assertTrue(firstFailed.await(5, TimeUnit.SECONDS));
            main(request::cancel);
            Thread.sleep(1200);
            assertEquals(1, attempts.get());
            main(() -> assertFalse(request.retryFailed()));
            onlyImageGets(http);
        }
    }
}
