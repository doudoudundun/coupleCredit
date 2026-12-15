package com.example.couplecredit.api;

/**
 * 调用线程捕获的请求上下文：会话代次（账号+服务器）与可选的空间/周期绑定。
 * 请求发出前、401 续期后与回调前用它核对，换号/换服务器/换空间后的迟到响应必须丢弃。
 * 纯 Java，无 Android 依赖。
 */
public final class ApiRequestContext {
    public final SessionRefreshCoordinator.Session session;
    /** 可选：捕获时已知的共享空间绑定；null 表示按“未绑定/未知”语义参与核对 */
    public final String spaceId;
    public final String cycleId;

    private ApiRequestContext(SessionRefreshCoordinator.Session session, String spaceId, String cycleId) {
        if (session == null) {
            throw new IllegalArgumentException("session 不能为空");
        }
        this.session = session;
        this.spaceId = spaceId;
        this.cycleId = cycleId;
    }

    public static ApiRequestContext of(SessionRefreshCoordinator.Session session) {
        return new ApiRequestContext(session, null, null);
    }

    public static ApiRequestContext of(SessionRefreshCoordinator.Session session, String spaceId, String cycleId) {
        return new ApiRequestContext(session, spaceId, cycleId);
    }

    /** 当前会话仍属同一账号与服务器（token 轮换不算变化） */
    public boolean sessionMatches(SessionRefreshCoordinator.Session current) {
        return session.sameIdentity(current);
    }

    /** null 与已绑定互不相等：未绑定状态下发出的请求不能消费绑定后的结果，反之亦然 */
    public boolean spaceMatches(String currentSpaceId, String currentCycleId) {
        return java.util.Objects.equals(spaceId, currentSpaceId)
                && java.util.Objects.equals(cycleId, currentCycleId);
    }
}
