package com.example.couplecredit.config;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.example.couplecredit.BuildConfig;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * API 配置管理器
 * 管理服务器地址配置，支持运行时动态更新
 */
public class ApiConfigManager {
    private static final String TAG = "ApiConfigManager";
    private static final String PREFS_NAME = "api_config";
    private static final String KEY_CUSTOM_BASE_URL = "custom_base_url";
    private static final String STABLE_BASE_URL = "https://api.couplecredit.top";
    private static final ExecutorService CONNECTION_TEST_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CoupleCredit-ConnTest");
        t.setDaemon(true);
        return t;
    });
    private static volatile Handler mainHandler;

    private static Handler mainHandler() {
        Handler handler = mainHandler;
        if (handler == null) {
            handler = new Handler(Looper.getMainLooper());
            mainHandler = handler;
        }
        return handler;
    }

    public interface ConnectionTestCallback {
        void onSuccess(String url);
        void onError(String error);
    }

    /**
     * 获取当前 API 基础 URL
     * 优先使用用户自定义的地址，如果没有则使用 BuildConfig 默认值
     * @param context 上下文
     * @return API 基础 URL
     */
    public static String getBaseUrl(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String customUrl = prefs.getString(KEY_CUSTOM_BASE_URL, null);
        if (isValidCustomUrl(customUrl)) {
            return customUrl.trim();
        }
        if (customUrl != null && !customUrl.trim().isEmpty()) {
            Log.w(TAG, "忽略旧 tunnel 地址，回退到稳定域名: " + customUrl);
            prefs.edit().remove(KEY_CUSTOM_BASE_URL).apply();
        }
        return getDefaultUrl();
    }

    /**
     * 设置自定义 API 基础 URL
     * @param context 上下文
     * @param url 自定义 URL
     */
    public static void setCustomBaseUrl(Context context, String url) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_CUSTOM_BASE_URL, url).apply();
    }

    /**
     * 清除自定义 URL，恢复使用 BuildConfig 默认值
     * @param context 上下文
     */
    public static void clearCustomBaseUrl(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().remove(KEY_CUSTOM_BASE_URL).apply();
    }

    /**
     * 检查是否设置了自定义 URL
     * @param context 上下文
     * @return 是否有自定义 URL
     */
    public static boolean hasCustomUrl(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String customUrl = prefs.getString(KEY_CUSTOM_BASE_URL, null);
        return isValidCustomUrl(customUrl);
    }

    /**
     * 获取默认 URL（BuildConfig 中的值）
     * @return 默认 URL
     */
    public static String getDefaultUrl() {
        String buildConfigUrl = BuildConfig.PRIVATE_API_BASE_URL;
        if (buildConfigUrl != null && !buildConfigUrl.trim().isEmpty()) {
            return buildConfigUrl.trim();
        }
        return STABLE_BASE_URL;
    }

    private static boolean isValidCustomUrl(String customUrl) {
        if (customUrl == null || customUrl.trim().isEmpty()) {
            return false;
        }
        return true;
    }

    public static String resolveResourceUrl(Context context, String resourceUrl) {
        if (resourceUrl == null || resourceUrl.isEmpty()) return null;
        if (resourceUrl.startsWith("http://") || resourceUrl.startsWith("https://")
                || resourceUrl.startsWith("content://") || resourceUrl.startsWith("file://")
                || resourceUrl.startsWith("data:")) {
            return resourceUrl;
        }
        return getBaseUrl(context) + resourceUrl;
    }

    /**
     * 测试服务器连接
     * @param context 上下文
     * @param callback 回调
     */
    public static void testConnection(Context context, ConnectionTestCallback callback) {
        testConnection(context, getBaseUrl(context), callback);
    }

    /**
     * 测试指定地址，不修改当前 API 配置。设置页面可以用输入框中的临时地址做探测，
     * 而不让测试请求改变正在使用的服务端地址。
     */
    public static void testConnection(Context context, String testUrl, ConnectionTestCallback callback) {
        String url = testUrl == null ? "" : testUrl.trim();
        if (url.isEmpty() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            if (callback != null) {
                callback.onError("请输入有效的服务器地址");
            }
            return;
        }
        executeConnectionTest(url, callback);
    }

    private static void executeConnectionTest(String url, ConnectionTestCallback callback) {
        String normalizedUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        CONNECTION_TEST_EXECUTOR.execute(() -> {
            boolean success = false;
            String errorMessage = "连接失败";
            HttpURLConnection connection = null;
            try {
                URL testUrl = new URL(normalizedUrl + "/api/auth/healthz");
                connection = (HttpURLConnection) testUrl.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);

                int status = connection.getResponseCode();
                if (status == 200) {
                    InputStream stream = connection.getInputStream();
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream))) {
                        String response = reader.readLine();
                        if (response != null && response.contains("\"ok\":true")) {
                            success = true;
                        }
                    }
                }
                if (!success) {
                    errorMessage = "服务器响应异常 (HTTP " + status + ")";
                }
            } catch (Exception e) {
                errorMessage = "无法连接服务器: " + e.getMessage();
                Log.e(TAG, "连接测试失败: " + e.getClass().getSimpleName());
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }

            final boolean finalSuccess = success;
            final String finalError = errorMessage;
            if (callback != null) {
                mainHandler().post(() -> {
                    if (finalSuccess) {
                        callback.onSuccess(normalizedUrl);
                    } else {
                        callback.onError(finalError);
                    }
                });
            }
        });
    }
}
