package com.example.couplecredit.recipes;

import android.content.Context;

import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.api.SessionRefreshCoordinator;
import com.example.couplecredit.utils.UserInfoManager;

import java.util.Objects;

/** Durable owner of a cooking intent. Session tokens and login epochs are deliberately not persisted. */
public final class RecipeCookScope {
    private static RecipeCookScope resolvedScope;
    private static SessionRefreshCoordinator.Session resolvedSession;
    private static RecipeCookScope observedScope;
    private static SessionRefreshCoordinator.Session observedSession;
    private static long requestEpoch;
    public final int userId;
    public final String baseUrl;
    /** 0 = personal; positive = the current relationship. Resolve against the server before resuming. */
    public final int relationshipId;

    public RecipeCookScope(int userId, String baseUrl, int relationshipId) {
        if (userId <= 0 || baseUrl == null || baseUrl.trim().isEmpty() || relationshipId < 0) {
            throw new IllegalArgumentException("烹饪范围尚未确认，请重新加载");
        }
        this.userId = userId;
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.relationshipId = relationshipId;
    }

    /** Local snapshot only. RecipeCookApiClient.resolveScope is the authoritative entry point. */
    public static RecipeCookScope capture(Context context) {
        if (context == null || !UserInfoManager.isUserLoggedIn(context)) {
            throw new IllegalStateException("请先登录后再做饭");
        }
        int relationshipId = context.getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
                .getInt("relationshipId", 0);
        return new RecipeCookScope(UserInfoManager.getCurrentUserId(context),
                ApiConfigManager.getBaseUrl(context), Math.max(relationshipId, 0));
    }

    public boolean matchesCurrent(Context context) {
        try {
            return equals(capture(context));
        } catch (RuntimeException invalidSession) {
            return false;
        }
    }

    /** No network: null until this exact login/server session has resolved its relationship. */
    public static synchronized RecipeCookScope resolvedForCurrentSession(Context context) {
        if (context == null || resolvedScope == null || resolvedSession == null
                || !resolvedSession.sameIdentity(UserInfoManager.authSession(context))
                || !resolvedScope.matchesCurrent(context)) return null;
        return resolvedScope;
    }

    /** Called only after the relationship endpoint has returned successfully. */
    public static synchronized void recordResolved(Context context, RecipeCookScope scope) {
        if (scope == null || !scope.matchesCurrent(context)) throw new IllegalStateException("做饭范围已改变");
        resolvedScope = scope;
        resolvedSession = UserInfoManager.authSession(context);
        requestIdentity(context);
    }

    /** Process-only request epoch; never used as a durable owner or an idempotency key. */
    public static synchronized String requestIdentity(Context context) {
        SessionRefreshCoordinator.Session session = UserInfoManager.authSession(context);
        RecipeCookScope current;
        try { current = capture(context); } catch (RuntimeException loggedOut) { current = null; }
        if (observedSession == null || !observedSession.sameIdentity(session)
                || !Objects.equals(observedScope, current)) {
            requestEpoch++;
            observedSession = session;
            observedScope = current;
        }
        return String.valueOf(requestEpoch);
    }

    public String storageKey() {
        return userId + ":" + baseUrl.length() + ":" + baseUrl + ":" + relationshipId;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof RecipeCookScope)) return false;
        RecipeCookScope scope = (RecipeCookScope) other;
        return userId == scope.userId && relationshipId == scope.relationshipId && baseUrl.equals(scope.baseUrl);
    }

    @Override public int hashCode() { return Objects.hash(userId, baseUrl, relationshipId); }

    private static String normalizeBaseUrl(String value) {
        String result = value.trim();
        while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
        if (result.isEmpty()) throw new IllegalArgumentException("服务器地址无效");
        return result;
    }
}
