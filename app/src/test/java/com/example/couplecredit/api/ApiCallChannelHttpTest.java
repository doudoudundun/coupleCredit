package com.example.couplecredit.api;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * 走生产传输路径（ApiHttpTransport + HttpURLConnection）打真实本地 HTTP 服务，
 * 覆盖 body 发送规则、结构化错误、401 单次续期与会话/空间代次失配。
 * 本地服务用纯 java.net 实现（AGP 单测编译看不到 com.sun.net.httpserver）。
 */
public class ApiCallChannelHttpTest {

    private static final ApiCallChannel.Logger SILENT = new ApiCallChannel.Logger() {
        @Override
        public void debug(String message) {
        }

        @Override
        public void error(String message, Exception e) {
        }
    };

    private static final class Recorded {
        final String method;
        final String path;
        final String authorization;
        final String contentType;
        final String body;

        Recorded(String method, String path, String authorization, String contentType, String body) {
            this.method = method;
            this.path = path;
            this.authorization = authorization;
            this.contentType = contentType;
            this.body = body;
        }
    }

    private interface Responder {
        ApiCallChannel.RawResponse respond(Recorded request);
    }

    /** 与生产 UserInfoManager 等价的内存会话存储（代次/baseUrl/token + 续期失效标记） */
    private static final class SessionStore implements ApiCallChannel.SessionSource {
        SessionRefreshCoordinator.Session session;
        long invalidatedGeneration = -1L;
        String invalidatedBaseUrl;

        SessionStore(String baseUrl) {
            this(baseUrl, "old-access");
        }

        SessionStore(String baseUrl, String accessToken) {
            session = new SessionRefreshCoordinator.Session(1, accessToken, "refresh-token", baseUrl);
        }

        public synchronized SessionRefreshCoordinator.Session current() {
            return session;
        }

        /** 续期失效标记：仅 refresh 清理路径设置（对应 UserInfoManager.clearSessionIfCurrent） */
        @Override
        public synchronized boolean authInvalidated(SessionRefreshCoordinator.Session captured) {
            return captured != null
                    && captured.generation == invalidatedGeneration
                    && java.util.Objects.equals(captured.baseUrl, invalidatedBaseUrl);
        }

        synchronized void changeAccount() {
            session = new SessionRefreshCoordinator.Session(2, "other-access", "other-refresh", session.baseUrl);
            resetInvalidation(); // 登录/换号清除标记（对应 saveUserInfo/saveTokens）
        }

        synchronized void changeServer(String baseUrl) {
            session = new SessionRefreshCoordinator.Session(session.generation,
                    session.accessToken, session.refreshToken, baseUrl);
        }

        synchronized void rotateTokens(String access) {
            session = new SessionRefreshCoordinator.Session(session.generation,
                    access, session.refreshToken, session.baseUrl);
        }

        /** 主动登出（对应 UserInfoManager.clearUserInfo）：不带续期失效标记 */
        synchronized void clear() {
            session = new SessionRefreshCoordinator.Session(session.generation + 1, null, null, session.baseUrl);
            resetInvalidation();
        }

        /** 续期被服务端明确拒绝（对应协调器经 clearSessionIfCurrent 清理）：带标记 */
        synchronized void refreshDrivenClear() {
            invalidatedGeneration = session.generation;
            invalidatedBaseUrl = session.baseUrl;
            session = new SessionRefreshCoordinator.Session(session.generation + 1, null, null, session.baseUrl);
        }

        private synchronized void resetInvalidation() {
            invalidatedGeneration = -1L;
            invalidatedBaseUrl = null;
        }
    }

    /** 纯 java.net 的极简 HTTP/1.1 服务：按字节读请求体（Content-Length），逐次连接关闭 */
    private static final class MiniHttpServer {
        private final ServerSocket serverSocket;
        private final List<Recorded> requests;
        private final AtomicReference<Responder> responder;
        private volatile boolean running = true;

        MiniHttpServer(List<Recorded> requests, AtomicReference<Responder> responder) throws IOException {
            this.requests = requests;
            this.responder = responder;
            serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            Thread acceptor = new Thread(this::acceptLoop, "mini-http-server");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + serverSocket.getLocalPort();
        }

        void stop() throws IOException {
            running = false;
            serverSocket.close();
        }

        private void acceptLoop() {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    Thread worker = new Thread(() -> serve(socket), "mini-http-connection");
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException ignored) {
                    return;
                }
            }
        }

        private void serve(Socket socket) {
            try (Socket s = socket) {
                InputStream in = s.getInputStream();
                String requestLine = readLine(in);
                if (requestLine == null || requestLine.isEmpty()) return;
                String[] parts = requestLine.split(" ");
                Map<String, String> headers = new LinkedHashMap<>();
                String line;
                while ((line = readLine(in)) != null && !line.isEmpty()) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                                line.substring(colon + 1).trim());
                    }
                }
                int contentLength = 0;
                try {
                    contentLength = Integer.parseInt(headers.getOrDefault("content-length", "0"));
                } catch (NumberFormatException ignored) {
                }
                String body = "";
                if (contentLength > 0) {
                    byte[] bytes = new byte[contentLength];
                    new DataInputStream(in).readFully(bytes);
                    body = new String(bytes, StandardCharsets.UTF_8);
                }
                Recorded request = new Recorded(parts[0], parts.length > 1 ? parts[1] : "/",
                        headers.get("authorization"), headers.get("content-type"), body);
                requests.add(request);
                ApiCallChannel.RawResponse response = responder.get().respond(request);
                byte[] payload = response.body.getBytes(StandardCharsets.UTF_8);
                OutputStream out = s.getOutputStream();
                String head = "HTTP/1.1 " + response.status + " " + reason(response.status) + "\r\n"
                        + "Content-Type: application/json; charset=UTF-8\r\n"
                        + "Content-Length: " + payload.length + "\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.US_ASCII));
                out.write(payload);
                out.flush();
            } catch (Exception ignored) {
            }
        }

        private static String readLine(InputStream in) throws IOException {
            StringBuilder text = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\n') break;
                text.append((char) c);
            }
            int length = text.length();
            if (length > 0 && text.charAt(length - 1) == '\r') {
                text.setLength(length - 1);
            }
            return c == -1 && text.length() == 0 ? null : text.toString();
        }

        private static String reason(int status) {
            switch (status) {
                case 200: return "OK";
                case 401: return "Unauthorized";
                case 409: return "Conflict";
                case 503: return "Service Unavailable";
                default: return "Status";
            }
        }
    }

    private MiniHttpServer server;
    private String baseUrl;
    private final List<Recorded> requests = new ArrayList<>();
    private final AtomicReference<Responder> responder =
            new AtomicReference<>(request -> new ApiCallChannel.RawResponse(200, "{\"ok\":true}"));

    @Before
    public void startServer() throws Exception {
        server = new MiniHttpServer(requests, responder);
        baseUrl = server.baseUrl();
    }

    @After
    public void stopServer() throws Exception {
        server.stop();
    }

    private ApiCallChannel channelFor(SessionStore store, ApiCallChannel.Refresher refresher) {
        // 直接传 store：保留其 authInvalidated 标记实现（store::current 会丢掉覆写）
        return new ApiCallChannel(store, refresher, ApiHttpTransport.INSTANCE, SILENT);
    }

    private ApiCallChannel.Refresher noRefresh() {
        return failed -> {
            throw new AssertionError("本用例不应触发续期");
        };
    }

    private ApiCallChannel.Config config(String method, String path, String bodyJson) {
        return config(method, path, bodyJson, 0);
    }

    private ApiCallChannel.Config config(String method, String path, String bodyJson, long proactiveWindowMs) {
        return new ApiCallChannel.Config(method, path, bodyJson, 5000, 5000, false, proactiveWindowMs);
    }

    /** 有效但临期的 JWT（exp = now + seconds），让 SessionExpiry 的主动续期判定为真 */
    private static String nearExpiryJwt(long seconds) {
        String header = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
        String payload = "{\"exp\":" + (System.currentTimeMillis() / 1000 + seconds) + "}";
        return b64(header) + "." + b64(payload) + ".sig";
    }

    private static String b64(String text) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** 经真实 SessionRefreshCoordinator 的续期器：Store 行为与生产 UserInfoManager 一致 */
    private static ApiCallChannel.Refresher coordinatorRefresher(SessionStore store, AtomicInteger calls,
            SessionRefreshCoordinator.Transport refreshTransport) {
        SessionRefreshCoordinator coordinator = new SessionRefreshCoordinator();
        return failed -> {
            calls.incrementAndGet();
            return coordinator.afterUnauthorized(failed, new SessionRefreshCoordinator.Store() {
                @Override
                public SessionRefreshCoordinator.Session current() {
                    return store.current();
                }

                @Override
                public boolean replace(SessionRefreshCoordinator.Session expected, String access, String refresh) {
                    if (!expected.sameCredentials(store.current())) return false;
                    store.rotateTokens(access);
                    return true;
                }

                @Override
                public boolean clear(SessionRefreshCoordinator.Session expected) {
                    if (!expected.sameCredentials(store.current())) return false;
                    store.refreshDrivenClear(); // 续期路径的清理带失效标记
                    return true;
                }
            }, refreshTransport);
        };
    }

    private ApiCallChannel.Outcome call(SessionStore store, String method, String path, String bodyJson) {
        return call(store, method, path, bodyJson, null, noRefresh());
    }

    private ApiCallChannel.Outcome call(SessionStore store, String method, String path, String bodyJson,
            ApiScope scope, ApiCallChannel.Refresher refresher) {
        return channelFor(store, refresher).call(
                ApiRequestContext.of(store.current()), config(method, path, bodyJson), scope);
    }

    private ApiCallChannel.Refresher tokenRotatingRefresher(SessionStore store, AtomicInteger calls) {
        return coordinatorRefresher(store, calls,
                session -> new SessionRefreshCoordinator.Response(200, "new-access", null));
    }

    // ===== body 发送规则（BASE-01） =====

    @Test
    public void emptyObjectArrayAndNullFieldBodiesAreSentVerbatim() {
        SessionStore store = new SessionStore(baseUrl);
        String[] bodies = {
                "{}",
                "[]",
                "{\"amount\":null,\"items\":[null,1]}",
                "{\"note\":\"价格写的是 :null 不代表清空\"}",
                "{\"photos\":[],\"receipts\":null}",
                "{\"a\":{\"b\":null}}"
        };
        for (String body : bodies) {
            requests.clear();
            ApiCallChannel.Outcome outcome = call(store, "POST", "/api/echo", body);
            assertTrue(outcome.success);
            assertEquals("body 必须原样发送: " + body, body, requests.get(0).body);
        }
        assertEquals("Bearer old-access", requests.get(0).authorization);
    }

    /** 食物识别上传：multipart 定长体、UTF-8 文本字段、文件名与文件字节都要原样到达 */
    @Test
    public void multipartBodyCarriesUtf8FieldsAndFileBytes() {
        SessionStore store = new SessionStore(baseUrl);
        byte[] image = new byte[]{(byte) 0xFF, (byte) 0xD8, 0x00, 0x41, 0x42, 0x43};
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("note", "两人份 少油");
        ApiCallChannel.Multipart multipart =
                new ApiCallChannel.Multipart(image, "image", "meal_1.jpg", "image/jpeg", fields);
        ApiCallChannel.Config multipartConfig = new ApiCallChannel.Config(
                "POST", "/api/calorie/analyze", null, 5000, 5000, false, 0, multipart);

        requests.clear();
        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh()).call(
                ApiRequestContext.of(store.current()), multipartConfig, null);
        assertTrue(outcome.success);

        Recorded request = requests.get(0);
        String prefix = "multipart/form-data; boundary=";
        assertTrue("multipart 必须自带 boundary: " + request.contentType,
                request.contentType != null && request.contentType.startsWith(prefix));
        String boundary = request.contentType.substring(prefix.length());

        assertTrue("中文补充说明必须按 UTF-8 传输: " + request.body, request.body.contains("两人份 少油"));
        assertTrue("文件字段名与文件名要正确: " + request.body,
                request.body.contains("name=\"image\"; filename=\"meal_1.jpg\""));
        assertTrue(request.body.contains("Content-Type: image/jpeg"));
        assertTrue(request.body.contains("Content-Type: text/plain; charset=UTF-8"));
        // 收尾 boundary 说明 Content-Length 算对了（服务端按该长度读取，短一字节就会截断）
        assertTrue("multipart 未正确收尾", request.body.endsWith("--" + boundary + "--\r\n"));
    }

    @Test
    public void missingBodyAndJsonLiteralNullAreNotSent() {
        SessionStore store = new SessionStore(baseUrl);

        requests.clear();
        ApiCallChannel.Outcome outcome = call(store, "GET", "/api/echo", null);
        assertTrue(outcome.success);
        assertEquals("", requests.get(0).body);

        requests.clear();
        outcome = call(store, "DELETE", "/api/echo", "null");
        assertTrue(outcome.success);
        assertEquals("DELETE", requests.get(0).method);
        assertEquals("", requests.get(0).body);
    }

    @Test
    public void oldSuppressedShapesNowReachTheServer() {
        // 迁移前 {} 与含 “:null” 的 body 会被整份吞掉；现在必须完整到服务器
        SessionStore store = new SessionStore(baseUrl);

        requests.clear();
        call(store, "PUT", "/api/bills/9", "{\"photos\":[],\"note\":\"清除:all\"}");
        assertEquals("{\"photos\":[],\"note\":\"清除:all\"}", requests.get(0).body);
    }

    // ===== 结构化错误（BASE-02） =====

    @Test
    public void structuredErrorSurvivesRealTransport() {
        responder.set(request -> new ApiCallChannel.RawResponse(409,
                "{\"ok\":false,\"error\":{\"code\":\"VERSION_CONFLICT\",\"message\":\"内容已被修改，请刷新后重试\","
                        + "\"requestId\":\"req-7\",\"currentVersion\":5,\"entityType\":\"goal\","
                        + "\"fieldErrors\":{\"title\":\"标题不能为空\"}}}"));
        SessionStore store = new SessionStore(baseUrl);

        // 注：桌面 JDK 的 HttpURLConnection 不接受 PATCH（Android 端可用，与迁移前一致），这里用 PUT 验证错误结构
        ApiCallChannel.Outcome outcome = call(store, "PUT", "/api/goals/1", "{\"expectedVersion\":4}");

        assertFalse(outcome.dropped);
        assertTrue(outcome.error != null);
        assertEquals(409, outcome.error.httpStatus);
        assertTrue(outcome.error.hasCode("VERSION_CONFLICT"));
        assertEquals("req-7", outcome.error.requestId);
        assertEquals(Long.valueOf(5), outcome.error.currentVersion);
        assertEquals("标题不能为空", outcome.error.fieldErrors.get("title"));
        assertEquals("goal", outcome.error.details().get("entityType").getAsString());
        assertEquals("内容已被修改，请刷新后重试", outcome.error.legacyMessage());
    }

    @Test
    public void emptyErrorBodyKeepsHttpStatusFallbackText() {
        responder.set(request -> new ApiCallChannel.RawResponse(503, ""));
        SessionStore store = new SessionStore(baseUrl);

        ApiCallChannel.Outcome outcome = call(store, "GET", "/api/budgets", null);

        assertEquals(503, outcome.error.httpStatus);
        assertEquals("HTTP 503", outcome.error.legacyMessage());
    }

    // ===== 401 续期一次（BASE-04） =====

    @Test
    public void unauthorizedRefreshesOnceAndRetriesSamePayload() {
        AtomicInteger refreshCalls = new AtomicInteger();
        AtomicInteger hits = new AtomicInteger();
        SessionStore store = new SessionStore(baseUrl);

        responder.set(request -> hits.incrementAndGet() == 1
                ? new ApiCallChannel.RawResponse(401, "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"token 过期\"}}")
                : new ApiCallChannel.RawResponse(200, "{\"ok\":true,\"data\":{\"saved\":true}}"));

        ApiCallChannel.Outcome outcome = call(store, "POST", "/api/budgets", "{\"amount\":null}",
                null, tokenRotatingRefresher(store, refreshCalls));

        assertTrue(outcome.success);
        assertEquals("{\"ok\":true,\"data\":{\"saved\":true}}", outcome.body);
        assertEquals(2, requests.size());
        assertEquals("{\"amount\":null}", requests.get(0).body);
        assertEquals("{\"amount\":null}", requests.get(1).body);
        assertEquals("Bearer old-access", requests.get(0).authorization);
        assertEquals("Bearer new-access", requests.get(1).authorization);
        assertEquals(1, refreshCalls.get());
    }

    @Test
    public void retryStillUnauthorizedDoesNotRefreshAgain() {
        AtomicInteger refreshCalls = new AtomicInteger();
        SessionStore store = new SessionStore(baseUrl);

        responder.set(request -> new ApiCallChannel.RawResponse(401,
                "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"仍然过期\"}}"));

        ApiCallChannel.Outcome outcome = call(store, "POST", "/api/budgets", "{\"amount\":1}",
                null, tokenRotatingRefresher(store, refreshCalls));

        assertTrue(outcome.error != null);
        assertEquals(401, outcome.error.httpStatus);
        assertTrue(outcome.error.hasCode("UNAUTHORIZED"));
        assertEquals(2, requests.size());
        assertEquals(1, refreshCalls.get());
    }

    // ===== 主动续期与终态语义 =====

    @Test
    public void proactiveRefreshWithNearExpiryJwtRenewsBeforeSend() {
        AtomicInteger refreshCalls = new AtomicInteger();
        String jwt = nearExpiryJwt(60);
        SessionStore store = new SessionStore(baseUrl, jwt);

        ApiCallChannel.Outcome outcome = channelFor(store, tokenRotatingRefresher(store, refreshCalls))
                .call(ApiRequestContext.of(store.current()),
                        config("GET", "/api/diary", null, 120_000), null);

        assertTrue(outcome.success);
        assertEquals(1, requests.size());
        assertEquals("Bearer new-access", requests.get(0).authorization);
        assertEquals(1, refreshCalls.get());
    }

    @Test
    public void proactiveUnauthorizedDeliversTerminalErrorExactlyOnce() {
        AtomicInteger refreshCalls = new AtomicInteger();
        String jwt = nearExpiryJwt(60);
        SessionStore store = new SessionStore(baseUrl, jwt);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls,
                session -> new SessionRefreshCoordinator.Response(401, null, null));

        ApiCallChannel.Outcome outcome = channelFor(store, refresher)
                .call(captured, config("GET", "/api/diary", null, 120_000), null);

        // 终态清空（续期被拒并 clear）不得按换号丢弃：恰好一次可交付的错误
        assertFalse(outcome.dropped);
        assertTrue(outcome.error != null);
        assertEquals(401, outcome.error.httpStatus);
        assertEquals(ApiCallChannel.MSG_SESSION_EXPIRED, outcome.error.legacyMessage());
        assertTrue(requests.isEmpty());
        assertEquals(1, refreshCalls.get());
        // AuthApiClient 主线程装配（onPostExecute 等价路径）不得吞掉合法续期终态
        ApiCallChannel.Outcome delivered = channelFor(store, refresher).recheckBeforeCallback(
                captured, null, store.current(), outcome);
        assertFalse(delivered.dropped);
        assertSame(outcome, delivered);
    }

    @Test
    public void warmupConcurrentClearIsTerminalNotSilent() {
        // warmup/另一请求的续期被拒（经 clearSessionIfCurrent，带失效标记）：
        // 在途请求在下个检查点交付登录失效，而不是静默丢弃
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        store.refreshDrivenClear();

        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);

        assertFalse(outcome.dropped);
        assertEquals(401, outcome.error.httpStatus);
        assertEquals(ApiCallChannel.MSG_SESSION_EXPIRED, outcome.error.legacyMessage());
        assertTrue(requests.isEmpty());
        ApiCallChannel.Outcome delivered = channelFor(store, noRefresh()).recheckBeforeCallback(
                captured, null, store.current(), outcome);
        assertFalse(delivered.dropped);
        assertSame(outcome, delivered);
    }

    @Test
    public void proactiveTemporaryFailureContinuesWithOriginalToken() {
        AtomicInteger refreshCalls = new AtomicInteger();
        String jwt = nearExpiryJwt(60);
        SessionStore store = new SessionStore(baseUrl, jwt);
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls,
                session -> new SessionRefreshCoordinator.Response(503, null, null));

        ApiCallChannel.Outcome outcome = channelFor(store, refresher)
                .call(ApiRequestContext.of(store.current()),
                        config("GET", "/api/diary", null, 120_000), null);

        // 主动续期临时失败不致命：沿用原 token 发送，401 被动路径兜底
        assertTrue(outcome.success);
        assertEquals(1, requests.size());
        assertEquals("Bearer " + jwt, requests.get(0).authorization);
        assertEquals(1, refreshCalls.get());
    }

    @Test
    public void passiveUnauthorizedDeliversTerminalErrorWithLegacyText() {
        AtomicInteger refreshCalls = new AtomicInteger();
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        responder.set(request -> new ApiCallChannel.RawResponse(401,
                "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"token 过期\"}}"));
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls,
                session -> new SessionRefreshCoordinator.Response(401, null, null));

        ApiCallChannel.Outcome outcome = call(store, "POST", "/api/diary", "{\"body\":\"x\"}", null, refresher);

        assertFalse(outcome.dropped);
        assertEquals(401, outcome.error.httpStatus);
        assertEquals(ApiCallChannel.MSG_SESSION_EXPIRED, outcome.error.legacyMessage());
        assertEquals(1, requests.size()); // 不重试
        assertEquals(1, refreshCalls.get());
        ApiCallChannel.Outcome delivered = channelFor(store, refresher).recheckBeforeCallback(
                captured, null, store.current(), outcome);
        assertFalse(delivered.dropped);
    }

    // ===== 主动登出 ≠ 续期失效（AC06/7.3） =====

    @Test
    public void explicitLogoutBeforeSendDropsWithoutHttpRequest() {
        // clearUserInfo（主动登出）不带续期失效标记：不发送、不回调
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        store.clear();

        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void explicitLogoutDropsInFlightSuccessBeforeCallback() {
        // 成功结果已在途中（后台已拿到 2xx），主线程回调前用户主动登出：必须丢弃，不得回传旧数据
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);
        assertTrue(outcome.success);

        store.clear(); // 主动登出（无标记）
        ApiCallChannel.Outcome delivered = channelFor(store, noRefresh()).recheckBeforeCallback(
                captured, null, store.current(), outcome);

        assertTrue(delivered.dropped);
    }

    @Test
    public void refreshInvalidationDeliversInFlightSuccessInsteadOfDropping() {
        // 对照组：同样是“generation 前进+token 清空”，续期失效（带标记）已在途成功照常交付
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);
        assertTrue(outcome.success);

        store.refreshDrivenClear(); // warmup/其他请求的续期被拒
        ApiCallChannel.Outcome delivered = channelFor(store, noRefresh()).recheckBeforeCallback(
                captured, null, store.current(), outcome);

        assertFalse(delivered.dropped);
        assertSame(outcome, delivered);
    }

    @Test
    public void explicitLogoutDuringRefreshDropsWithoutRetry() {
        // 被动 401 后、续期往返期间用户主动登出：协调器看到凭证变化返回 SESSION_CHANGED，
        // 无失效标记 → 丢弃且不重试
        SessionStore store = new SessionStore(baseUrl);
        responder.set(request -> new ApiCallChannel.RawResponse(401,
                "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"token 过期\"}}"));
        AtomicInteger refreshCalls = new AtomicInteger();
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls, session -> {
            store.clear();
            return new SessionRefreshCoordinator.Response(200, "stale-access", null);
        });

        ApiCallChannel.Outcome outcome = call(store, "POST", "/api/diary", "{\"body\":\"x\"}", null, refresher);

        assertTrue(outcome.dropped);
        assertEquals(1, requests.size());
        assertEquals(1, refreshCalls.get());
    }

    @Test
    public void refreshInvalidationMarkerDoesNotSurviveRelogin() {
        // 续期失效后用户重新登录（saveUserInfo/saveTokens 清除标记）：旧请求按用户切换丢弃，
        // 不会因为残留标记误交付
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        store.refreshDrivenClear();
        store.changeAccount(); // 重新登录：代次前进+带新 token+标记清除

        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
        ApiCallChannel.Outcome delivered = channelFor(store, noRefresh()).recheckBeforeCallback(
                captured, null, store.current(), outcome);
        assertTrue(delivered.dropped);
    }

    @Test
    public void refreshInvalidationThenServerChangeStillDrops() {
        // 失效标记命中的是旧服务器；用户已切服务器：按用户切换丢弃，不交付旧服务器的终态
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        store.refreshDrivenClear();
        store.changeServer("https://other.example.com");

        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void passiveTemporaryFailureIsTerminal() {
        AtomicInteger refreshCalls = new AtomicInteger();
        SessionStore store = new SessionStore(baseUrl);
        responder.set(request -> new ApiCallChannel.RawResponse(401,
                "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"token 过期\"}}"));
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls,
                session -> new SessionRefreshCoordinator.Response(503, null, null));

        ApiCallChannel.Outcome outcome = call(store, "POST", "/api/diary", "{\"body\":\"x\"}", null, refresher);

        assertFalse(outcome.dropped);
        assertEquals(-1, outcome.error.httpStatus);
        assertEquals(ApiCallChannel.MSG_REFRESH_UNAVAILABLE, outcome.error.legacyMessage());
        assertEquals(1, requests.size());
        assertEquals(1, refreshCalls.get());
    }

    @Test
    public void spaceSwitchDuringProactiveRefreshDropsWithoutSending() {
        AtomicInteger refreshCalls = new AtomicInteger();
        String jwt = nearExpiryJwt(60);
        SessionStore store = new SessionStore(baseUrl, jwt);
        AtomicReference<String> currentSpace = new AtomicReference<>("sp-1");
        ApiScope spaceScope = captured -> captured.spaceMatches(currentSpace.get(), "cyc-1");
        ApiRequestContext captured = ApiRequestContext.of(store.current(), "sp-1", "cyc-1");
        // 续期网络往返期间关系重绑：续期成功返回后、真正发出前核对空间代次
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls, session -> {
            currentSpace.set("sp-2");
            return new SessionRefreshCoordinator.Response(200, "new-access", null);
        });

        ApiCallChannel.Outcome outcome = channelFor(store, refresher)
                .call(captured, config("GET", "/api/diary", null, 120_000), spaceScope);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
        assertEquals(1, refreshCalls.get());
    }

    @Test
    public void accountSwitchDuringProactiveRefreshDrops() {
        AtomicInteger refreshCalls = new AtomicInteger();
        String jwt = nearExpiryJwt(60);
        SessionStore store = new SessionStore(baseUrl, jwt);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        // 续期期间明确换号（新 token 非空）：不是终态清空，必须丢弃
        ApiCallChannel.Refresher refresher = coordinatorRefresher(store, refreshCalls, session -> {
            store.changeAccount();
            return new SessionRefreshCoordinator.Response(200, "stale-access", null);
        });

        ApiCallChannel.Outcome outcome = channelFor(store, refresher)
                .call(captured, config("GET", "/api/diary", null, 120_000), null);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
        assertEquals(1, refreshCalls.get());
    }

    // ===== 会话/空间代次失配（BASE-04） =====

    @Test
    public void accountSwitchBeforeSendDropsWithoutHttpRequest() {
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        store.changeAccount();

        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void serverSwitchBeforeSendDropsWithoutHttpRequest() {
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());
        store.changeServer("https://other.example.com");

        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), null);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void accountSwitchDuringRefreshDropsWithoutRetry() {
        SessionStore store = new SessionStore(baseUrl);
        SessionRefreshCoordinator coordinator = new SessionRefreshCoordinator();
        ApiCallChannel.Refresher refresher = failed -> coordinator.afterUnauthorized(failed,
                new SessionRefreshCoordinator.Store() {
                    @Override
                    public SessionRefreshCoordinator.Session current() {
                        return store.current();
                    }

                    @Override
                    public boolean replace(SessionRefreshCoordinator.Session expected, String access, String refresh) {
                        return false;
                    }

                    @Override
                    public boolean clear(SessionRefreshCoordinator.Session expected) {
                        return false;
                    }
                },
                // 续期成功返回前换了账号：服务端结果不得写入新账号，请求也不得重试
                session -> {
                    store.changeAccount();
                    return new SessionRefreshCoordinator.Response(200, "stale-access", null);
                });

        responder.set(request -> new ApiCallChannel.RawResponse(401,
                "{\"ok\":false,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"token 过期\"}}"));

        ApiCallChannel.Outcome outcome = call(store, "POST", "/api/diary", "{\"body\":\"x\"}", null, refresher);

        assertTrue(outcome.dropped);
        assertEquals(1, requests.size());
    }

    @Test
    public void spaceScopeMismatchBeforeSendDropsWithoutHttpRequest() {
        SessionStore store = new SessionStore(baseUrl);
        AtomicReference<String> currentSpace = new AtomicReference<>("sp-1");
        ApiScope spaceScope = captured -> captured.spaceMatches(currentSpace.get(), "cyc-1");
        ApiRequestContext captured = ApiRequestContext.of(store.current(), "sp-1", "cyc-1");

        currentSpace.set("sp-2"); // 请求未发出前空间已切换
        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), spaceScope);

        assertTrue(outcome.dropped);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void spaceScopeMismatchDuringRequestDropsLateResponse() {
        SessionStore store = new SessionStore(baseUrl);
        AtomicReference<String> currentSpace = new AtomicReference<>("sp-1");
        ApiScope spaceScope = captured -> captured.spaceMatches(currentSpace.get(), "cyc-1");
        ApiRequestContext captured = ApiRequestContext.of(store.current(), "sp-1", "cyc-1");

        responder.set(request -> {
            currentSpace.set("sp-9"); // 响应返回前关系已重绑
            return new ApiCallChannel.RawResponse(200, "{\"ok\":true,\"data\":{}}");
        });
        ApiCallChannel.Outcome outcome = channelFor(store, noRefresh())
                .call(captured, config("GET", "/api/diary", null), spaceScope);

        assertTrue(outcome.dropped);
        assertEquals(1, requests.size());
    }

    @Test
    public void unboundSpaceAndBoundSpaceAreDifferentGenerations() {
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext unbound = ApiRequestContext.of(store.current());
        ApiRequestContext bound = ApiRequestContext.of(store.current(), "sp-1", "cyc-1");

        assertTrue(unbound.spaceMatches(null, null));
        assertFalse(unbound.spaceMatches("sp-1", "cyc-1"));
        assertTrue(bound.spaceMatches("sp-1", "cyc-1"));
        assertFalse(bound.spaceMatches("sp-1", null));
        assertFalse(bound.spaceMatches("sp-1", "cyc-2"));
    }

    @Test
    public void tokenRotationIsNotAnIdentityChange() {
        SessionStore store = new SessionStore(baseUrl);
        ApiRequestContext captured = ApiRequestContext.of(store.current());

        store.rotateTokens("rotated-access");
        assertTrue(captured.sessionMatches(store.current()));

        store.changeAccount();
        assertFalse(captured.sessionMatches(store.current()));
    }

    // ===== 传输失败 =====

    @Test
    public void connectionFailureProducesTransportError() throws Exception {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        SessionStore store = new SessionStore("http://127.0.0.1:" + unusedPort);

        ApiCallChannel.Outcome outcome = call(store, "GET", "/api/ping", null);

        assertTrue(outcome.error != null);
        assertEquals(-1, outcome.error.httpStatus);
        assertNull(outcome.error.code);
        assertFalse(outcome.error.legacyMessage().isEmpty());
    }
}
