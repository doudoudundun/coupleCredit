package com.example.couplecredit.api;

import java.util.Objects;

/**
 * 鉴权请求通道核心：会话代次守卫、临期主动续期、401 单次续期重试。
 * 纯 Java，无 Android 依赖；AuthApiClient 负责 AsyncTask 包装与主线程分发，JVM 单测直接驱动。
 *
 * <p>代次失配的终态语义（各检查点一致适用）：
 * <ul>
 * <li><b>续期失效（refresh-driven invalidation）</b>——本次续期被服务端明确拒绝（UNAUTHORIZED），或
 * 捕获的会话代次被协调器经 clearSessionIfCurrent 终结（请求内刷新/warmup 同一路径，带显式标记）：
 * 交付 {@link #MSG_SESSION_EXPIRED} 结构化错误（或照常交付已在途取得的结果），<b>绝不静默</b>。</li>
 * <li><b>用户主动登出</b>——clearUserInfo 不带标记：任意检查点（含已在途的成功结果、主线程回调前）
 * 一律 {@link Outcome#dropped} 丢弃，旧响应不得写入旧页面（AC06/7.3）。</li>
 * <li><b>用户明确切换</b>——generation 前进且带新 token（重登录/换号）、baseUrl 变化（换服务器）、
 * 空间代次变化：同样丢弃。</li>
 * <li><b>TEMPORARY_FAILURE</b>——主动续期阶段不致命（沿用原 token 发送，401 被动路径兜底）；
 * 被动 401 续期阶段为终态错误 {@link #MSG_REFRESH_UNAVAILABLE}。</li>
 * </ul>
 */
public final class ApiCallChannel {
    public static final String MSG_SESSION_EXPIRED = "登录已失效，请重新登录";
    public static final String MSG_REFRESH_UNAVAILABLE = "暂时无法更新登录状态，请稍后重试";

    public static final class Config {
        public final String method;
        public final String path;
        public final String bodyJson;
        public final int connectTimeoutMs;
        public final int readTimeoutMs;
        /** 登录/注册/refresh 自身：不带 token，也绝不触发续期 */
        public final boolean credentialPath;
        public final long proactiveRefreshWindowMs;
        /** 非空时按 multipart/form-data 发送，bodyJson 被忽略 */
        public final Multipart multipart;

        public Config(String method, String path, String bodyJson, int connectTimeoutMs,
                      int readTimeoutMs, boolean credentialPath, long proactiveRefreshWindowMs) {
            this(method, path, bodyJson, connectTimeoutMs, readTimeoutMs, credentialPath,
                    proactiveRefreshWindowMs, null);
        }

        public Config(String method, String path, String bodyJson, int connectTimeoutMs,
                      int readTimeoutMs, boolean credentialPath, long proactiveRefreshWindowMs,
                      Multipart multipart) {
            this.method = method;
            this.path = path;
            this.bodyJson = bodyJson;
            this.connectTimeoutMs = connectTimeoutMs;
            this.readTimeoutMs = readTimeoutMs;
            this.credentialPath = credentialPath;
            this.proactiveRefreshWindowMs = proactiveRefreshWindowMs;
            this.multipart = multipart;
        }
    }

    /**
     * 单文件 + 若干文本字段的 multipart 体（如食物识别上传图片）。
     * 401 续期重试会重放同一份字节，因此这里持有的是不可变副本的引用，不做二次编码。
     */
    public static final class Multipart {
        public final byte[] fileBytes;
        /** 表单字段名，如 "image" */
        public final String fileField;
        public final String fileName;
        public final String mimeType;
        /** 文本字段（可为空），key → value；值为 null 的条目会被跳过 */
        public final java.util.Map<String, String> textFields;

        public Multipart(byte[] fileBytes, String fileField, String fileName, String mimeType,
                         java.util.Map<String, String> textFields) {
            this.fileBytes = fileBytes;
            this.fileField = fileField;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.textFields = textFields;
        }
    }

    /** 单次 HTTP 传输：注入 Authorization、按规则写 body；不含任何续期逻辑 */
    public interface Transport {
        RawResponse transmit(SessionRefreshCoordinator.Session session, Config config) throws Exception;
    }

    public static final class RawResponse {
        public final int status;
        /** 空响应体为 ""，不为 null */
        public final String body;

        public RawResponse(int status, String body) {
            this.status = status;
            this.body = body == null ? "" : body;
        }
    }

    public interface SessionSource {
        SessionRefreshCoordinator.Session current();

        /**
         * 捕获的会话是否因续期被服务端明确终结（refresh-driven invalidation）。
         * 仅协调器经 clearSessionIfCurrent 清理时成立；主动登出不成立。默认无标记。
         */
        default boolean authInvalidated(SessionRefreshCoordinator.Session captured) {
            return false;
        }
    }

    public interface Refresher {
        SessionRefreshCoordinator.Result refresh(SessionRefreshCoordinator.Session failed);
    }

    /** 只记录方法/路径/状态等非敏感信息，不落响应体与 token */
    public interface Logger {
        void debug(String message);
        void error(String message, Exception e);
    }

    public static final class Outcome {
        public final boolean success;
        public final String body;
        public final ApiError error;
        /** true = 用户明确换号/换服务器/换空间，调用方不得触发任何回调 */
        public final boolean dropped;

        private Outcome(boolean success, String body, ApiError error, boolean dropped) {
            this.success = success;
            this.body = body;
            this.error = error;
            this.dropped = dropped;
        }

        public static Outcome success(String body) {
            return new Outcome(true, body, null, false);
        }

        public static Outcome failure(ApiError error) {
            return new Outcome(false, null, error, false);
        }

        public static final Outcome DROPPED = new Outcome(false, null, null, true);
    }

    private final SessionSource sessions;
    private final Refresher refresher;
    private final Transport transport;
    private final Logger logger;

    public ApiCallChannel(SessionSource sessions, Refresher refresher, Transport transport, Logger logger) {
        this.sessions = sessions;
        this.refresher = refresher;
        this.transport = transport;
        this.logger = logger;
    }

    public Outcome call(ApiRequestContext captured, Config config, ApiScope extraScope) {
        if (captured == null || config == null) {
            return Outcome.DROPPED;
        }
        // 发出前核对：终态清空交付登录失效；明确换号/换服务器不发送
        SessionRefreshCoordinator.Session current = sessions.current();
        if (!captured.sessionMatches(current)) {
            return identityMismatch(captured, current);
        }
        if (!stillCurrent(extraScope, captured)) {
            return Outcome.DROPPED;
        }
        SessionRefreshCoordinator.Session effective = current;

        // 主动续期：access token 临期先静默刷新；TEMPORARY_FAILURE 不致命（沿用原 session，401 兜底）
        if (!config.credentialPath && effective.refreshToken != null
                && SessionExpiry.expiresWithin(effective.accessToken,
                        System.currentTimeMillis(), config.proactiveRefreshWindowMs)) {
            SessionRefreshCoordinator.Result refreshed = refresher.refresh(effective);
            if (refreshed.state == SessionRefreshCoordinator.State.UNAUTHORIZED) {
                // 本次续期被服务端明确拒绝并清空会话：终态错误，不再发送注定 401 的请求
                return Outcome.failure(authExpired());
            }
            current = sessions.current();
            if (!captured.sessionMatches(current)) {
                return identityMismatch(captured, current);
            }
            effective = current;
            // 续期耗时期间空间可能已切换：真正发出前再核对空间代次
            if (!stillCurrent(extraScope, captured)) {
                return Outcome.DROPPED;
            }
        }

        RawResponse response;
        try {
            response = transmitOnce(effective, config);
        } catch (Exception e) {
            return Outcome.failure(ApiError.transport(e.getMessage()));
        }

        // 401 被动续期：同一次请求、同一 payload 只续期并重试一次
        if (response.status == 401 && !config.credentialPath) {
            SessionRefreshCoordinator.Result refreshed = refresher.refresh(effective);
            if (refreshed.state == SessionRefreshCoordinator.State.SESSION_CHANGED) {
                return identityMismatch(captured, sessions.current());
            }
            if (refreshed.state != SessionRefreshCoordinator.State.READY || refreshed.session == null) {
                return Outcome.failure(refreshFailure(refreshed.state));
            }
            // 续期后核对：续出的会话或期间切换的会话不再属于本次请求
            current = sessions.current();
            if (!captured.sessionMatches(current) || !captured.sessionMatches(refreshed.session)) {
                return identityMismatch(captured, current);
            }
            if (!stillCurrent(extraScope, captured)) {
                return Outcome.DROPPED;
            }
            try {
                response = transmitOnce(current, config);
            } catch (Exception e) {
                return Outcome.failure(ApiError.transport(e.getMessage()));
            }
            // 重试仍 401 时不再续期，按错误返回
        }

        // 返回前核对空间代次；会话的最终分类在主线程回调前由 recheckBeforeCallback 完成
        if (!stillCurrent(extraScope, captured)) {
            return Outcome.DROPPED;
        }
        if (response.status >= 200 && response.status < 300) {
            return Outcome.success(response.body);
        }
        return Outcome.failure(ApiError.parse(response.status, response.body));
    }

    /**
     * 主线程回调前的最终分类：空间失配、用户主动登出（无续期失效标记）或明确换号/换服务器 → 丢弃，
     * 包括已在途的成功结果；捕获会话被续期失效终结 → 照常交付，不得静默吞掉登录失效终态。
     */
    public Outcome recheckBeforeCallback(ApiRequestContext captured, ApiScope extraScope,
            SessionRefreshCoordinator.Session current, Outcome pending) {
        if (pending == null || pending.dropped) {
            return pending;
        }
        if (!stillCurrent(extraScope, captured)) {
            return Outcome.DROPPED;
        }
        if (captured.sessionMatches(current)) {
            return pending;
        }
        return isRefreshInvalidation(captured, current) ? pending : Outcome.DROPPED;
    }

    /** 续期失效 = 捕获代次带终结标记，且当前仍在同一服务器（失效后换服务器按用户切换丢弃） */
    private boolean isRefreshInvalidation(ApiRequestContext captured,
            SessionRefreshCoordinator.Session current) {
        return sessions.authInvalidated(captured.session)
                && Objects.equals(captured.session.baseUrl, current.baseUrl);
    }

    private Outcome identityMismatch(ApiRequestContext captured,
            SessionRefreshCoordinator.Session current) {
        return isRefreshInvalidation(captured, current)
                ? Outcome.failure(authExpired())
                : Outcome.DROPPED;
    }

    private static ApiError authExpired() {
        return ApiError.plain(401, MSG_SESSION_EXPIRED);
    }

    private RawResponse transmitOnce(SessionRefreshCoordinator.Session session, Config config) throws Exception {
        logger.debug("发起请求: " + config.method + " " + config.path);
        long startMs = System.currentTimeMillis();
        try {
            RawResponse response = transport.transmit(session, config);
            logger.debug("请求完成: " + config.method + " " + config.path + " "
                    + (System.currentTimeMillis() - startMs) + "ms status=" + response.status);
            return response;
        } catch (Exception e) {
            logger.error("请求失败: " + config.method + " " + config.path, e);
            throw e;
        }
    }

    private static boolean stillCurrent(ApiScope scope, ApiRequestContext captured) {
        return scope == null || scope.stillCurrent(captured);
    }

    private static ApiError refreshFailure(SessionRefreshCoordinator.State state) {
        if (state == SessionRefreshCoordinator.State.UNAUTHORIZED) {
            return authExpired();
        }
        return ApiError.plain(-1, MSG_REFRESH_UNAVAILABLE);
    }
}
