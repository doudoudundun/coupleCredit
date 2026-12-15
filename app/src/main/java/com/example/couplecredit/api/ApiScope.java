package com.example.couplecredit.api;

/**
 * 请求代次守卫：在捕获上下文之后的各检查点回调。
 * 返回 false 表示账号/服务器/空间已切换，本次请求及其迟到响应必须整体丢弃（不回调）。
 */
public interface ApiScope {
    boolean stillCurrent(ApiRequestContext captured);

    static ApiScope allOf(ApiScope first, ApiScope second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return captured -> first.stillCurrent(captured) && second.stillCurrent(captured);
    }
}
