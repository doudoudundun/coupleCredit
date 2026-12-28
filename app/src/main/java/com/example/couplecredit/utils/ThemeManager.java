package com.example.couplecredit.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;

/**
 * 跨页面外观主题管理器（跟随系统 / 柔瓷暖白 / 暗夜玻璃）。
 *
 * <p>在 {@link com.example.couplecredit.MyApplication#onCreate()} 启动阶段立即生效，
 * 并由个人设置页的液态分段控制器实时切换。
 */
public final class ThemeManager {

    public static final String MODE_SYSTEM = "system";
    public static final String MODE_LIGHT = "light";
    public static final String MODE_DARK = "dark";

    private static final String PREFS_NAME = "couplecredit_theme_prefs";
    private static final String KEY_THEME_MODE = "theme_mode";

    private ThemeManager() {
    }

    @NonNull
    public static String normalizeMode(@NonNull String raw) {
        if (MODE_LIGHT.equals(raw)) {
            return MODE_LIGHT;
        }
        if (MODE_DARK.equals(raw)) {
            return MODE_DARK;
        }
        return MODE_SYSTEM;
    }

    @NonNull
    public static String getThemeMode(@NonNull Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY_THEME_MODE, MODE_SYSTEM);
        return normalizeMode(saved != null ? saved : MODE_SYSTEM);
    }

    public static int getThemeModeIndex(@NonNull Context context) {
        return indexForMode(getThemeMode(context));
    }

    public static int indexForMode(@NonNull String mode) {
        if (MODE_LIGHT.equals(mode)) {
            return 1;
        }
        if (MODE_DARK.equals(mode)) {
            return 2;
        }
        return 0;
    }

    @NonNull
    public static String modeForIndex(int index) {
        if (index == 1) {
            return MODE_LIGHT;
        }
        if (index == 2) {
            return MODE_DARK;
        }
        return MODE_SYSTEM;
    }

    @NonNull
    public static String displayName(@NonNull String mode) {
        if (MODE_LIGHT.equals(mode)) {
            return "柔瓷暖白";
        }
        if (MODE_DARK.equals(mode)) {
            return "暗夜玻璃";
        }
        return "跟随系统";
    }

    public static int toNightModeFlag(@NonNull String mode) {
        if (MODE_LIGHT.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_NO;
        }
        if (MODE_DARK.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_YES;
        }
        return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    /** 在 Application 启动时同步持久化主题到 AppCompatDelegate。 */
    public static void applySavedTheme(@NonNull Context context) {
        String mode = getThemeMode(context);
        AppCompatDelegate.setDefaultNightMode(toNightModeFlag(mode));
    }

    /** 保存并立即应用新的主题模式。 */
    public static void setThemeMode(@NonNull Context context, @NonNull String mode) {
        String normalized = normalizeMode(mode);
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_THEME_MODE, normalized).apply();
        int targetNightMode = toNightModeFlag(normalized);
        if (AppCompatDelegate.getDefaultNightMode() != targetNightMode) {
            AppCompatDelegate.setDefaultNightMode(targetNightMode);
        }
    }

    public static boolean isDarkActive(@NonNull Context context) {
        int mask = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }
}
