package com.example.couplecredit.widget.liquid;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.example.couplecredit.R;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/**
 * 全局窗口级液态玻璃美化器。
 *
 * <p>职责：
 * <ul>
 *   <li>在 API 31+ 设备上为弹窗/BottomSheet/浮层开启系统原生硬件加速窗口高斯模糊
 *       （{@code FLAG_BLUR_BEHIND} + {@code setBackgroundBlurRadius}），让弹窗后方页面实时虚化；</li>
 *   <li>统一全局 Activity 状态栏与系统栏视觉为干净的 Apple 浅灰/深炭配色，消除老旧割裂感；</li>
 *   <li>为全应用未显式设色的对话框提供一致的 24dp 超椭圆液态玻璃窗口容器。</li>
 * </ul>
 */
public final class LiquidWindowStyler {

    public static final int DEFAULT_BLUR_BEHIND_RADIUS_PX = 48;
    public static final int DEFAULT_WINDOW_BG_BLUR_RADIUS_PX = 76;
    private static final float DEFAULT_BLUR_BEHIND_RADIUS_DP = 18f;
    private static final float DEFAULT_WINDOW_BG_BLUR_RADIUS_DP = 28f;

    /** 判断当前系统窗口管理器是否开启了硬件跨窗口高斯模糊（省电模式/老机型返回 false）。 */
    public static boolean isCrossWindowBlurAvailable(@Nullable Window window) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }
        try {
            WindowManager wm = window.getWindowManager();
            return wm != null && wm.isCrossWindowBlurEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private LiquidWindowStyler() {
    }

    /** 在 {@link Application#onCreate()} 中安装全局 Activity 系统栏与玻璃主题适配。 */
    public static void install(@NonNull Application application) {
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
                styleActivitySystemBars(activity);
            }

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
            }

            @Override
            public void onActivityResumed(@NonNull Activity activity) {
                styleActivitySystemBars(activity);
            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {
            }

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {
            }
        });
    }

    /** 统一 Activity 的状态栏与导航栏图标对比度，贴合 Apple 浅灰/深炭系统底布。 */
    public static void styleActivitySystemBars(@NonNull Activity activity) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        try {
            boolean night = (activity.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            int barColor = night ? Color.parseColor("#0B0C10")
                    : ContextCompat.getColor(activity, R.color.bg_page);
            window.setStatusBarColor(barColor);
            window.setNavigationBarColor(barColor);

            View decor = window.getDecorView();
            WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(window, decor);
            controller.setAppearanceLightStatusBars(!night);
            controller.setAppearanceLightNavigationBars(!night);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 为任意弹窗开启 Apple Liquid Glass 窗口级实时高斯模糊、超椭圆玻璃背景及入场/触控水波纹。
     */
    public static void applyLiquidDialogStyle(@Nullable Dialog dialog) {
        applyLiquidDialogStyle(dialog, 0xFF07C160);
    }

    /**
     * 为任意弹窗开启液态玻璃窗口模糊与自定义主色调水波纹（如品牌绿或经期玫瑰色）。
     */
    public static void applyLiquidDialogStyle(@Nullable Dialog dialog, @ColorInt int rippleTintColor) {
        if (dialog == null) {
            return;
        }
        applyLiquidWindowBlur(dialog.getWindow(), true);
        attachDialogWaterRipple(dialog, rippleTintColor);
    }

    /**
     * 为弹窗挂载无侵入式双环液态水波纹：打开时漾开入场涟漪，弹窗内轻触任意位置同步漾出水波。
     */
    public static void attachDialogWaterRipple(@Nullable Dialog dialog, @ColorInt int rippleTintColor) {
        if (dialog == null) {
            return;
        }
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        try {
            View decor = window.getDecorView();
            if (decor == null) {
                return;
            }
            if (Boolean.TRUE.equals(decor.getTag(R.id.tag_liquid_dialog_ripple))) {
                return;
            }
            decor.setTag(R.id.tag_liquid_dialog_ripple, Boolean.TRUE);

            View content = window.findViewById(android.R.id.content);
            View rippleHost = content != null ? content : decor;
            LiquidWaterRippleDrawable ripple =
                    LiquidWaterRippleDrawable.attachToView(rippleHost, 26f, rippleTintColor);
            rippleHost.post(ripple::triggerEntrance);

            Window.Callback orig = window.getCallback();
            if (orig != null) {
                final float slop = ViewConfiguration.get(dialog.getContext()).getScaledTouchSlop();
                final float[] downRaw = new float[2];
                final int[] hostLoc = new int[2];
                Window.Callback wrapped = (Window.Callback) Proxy.newProxyInstance(
                        Window.Callback.class.getClassLoader(),
                        new Class<?>[]{Window.Callback.class},
                        (proxy, method, args) -> {
                            if ("dispatchTouchEvent".equals(method.getName())
                                    && args != null && args.length == 1
                                    && args[0] instanceof MotionEvent) {
                                MotionEvent ev = (MotionEvent) args[0];
                                int action = ev.getActionMasked();
                                if (action == MotionEvent.ACTION_DOWN) {
                                    downRaw[0] = ev.getRawX();
                                    downRaw[1] = ev.getRawY();
                                } else if (action == MotionEvent.ACTION_UP) {
                                    float dx = ev.getRawX() - downRaw[0];
                                    float dy = ev.getRawY() - downRaw[1];
                                    if (dx * dx + dy * dy <= slop * slop * 2.25f) {
                                        rippleHost.getLocationOnScreen(hostLoc);
                                        float lx = ev.getRawX() - hostLoc[0];
                                        float ly = ev.getRawY() - hostLoc[1];
                                        if (lx >= 0f && lx <= rippleHost.getWidth()
                                                && ly >= 0f && ly <= rippleHost.getHeight()) {
                                            ripple.triggerAt(lx, ly, 0.92f);
                                        }
                                    }
                                }
                            }
                            try {
                                return method.invoke(orig, args);
                            } catch (InvocationTargetException e) {
                                Throwable cause = e.getTargetException();
                                if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                                if (cause instanceof Error) throw (Error) cause;
                                throw e;
                            }
                        });
                window.setCallback(wrapped);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 为弹窗 {@link Window} 启用 API 31+ 硬件加速实时背景高斯模糊（同步 iOS FormModal 真磨砂玻璃）。
     *
     * @param window           目标窗口
     * @param applyGlassBg     是否将窗口背景设为 26dp 超椭圆半透磨砂玻璃（不支持跨窗口模糊时自动回退纯白柔瓷）
     */
    public static void applyLiquidWindowBlur(@Nullable Window window, boolean applyGlassBg) {
        if (window == null) {
            return;
        }
        try {
            boolean crossBlur = isCrossWindowBlurAvailable(window);
            float density = window.getContext() != null
                    ? window.getContext().getResources().getDisplayMetrics().density
                    : 2.75f;
            int behindPx = Math.max(DEFAULT_BLUR_BEHIND_RADIUS_PX, Math.round(DEFAULT_BLUR_BEHIND_RADIUS_DP * density));
            int bgBlurPx = Math.max(DEFAULT_WINDOW_BG_BLUR_RADIUS_PX, Math.round(DEFAULT_WINDOW_BG_BLUR_RADIUS_DP * density));

            if (applyGlassBg) {
                window.setBackgroundDrawableResource(
                        crossBlur ? R.drawable.dialog_background_glass : R.drawable.dialog_background);
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = window.getAttributes();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && crossBlur) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                lp.setBlurBehindRadius(behindPx);
                lp.dimAmount = 0.22f;
                if (applyGlassBg) {
                    window.setBackgroundBlurRadius(bgBlurPx);
                    clearRedundantCustomBackground(window);
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    window.setBackgroundBlurRadius(0);
                }
                lp.dimAmount = 0.34f;
            }
            window.setAttributes(lp);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 清除弹窗内部自定义布局重复铺设的纯白实心底，防止遮挡窗口级硬件磨砂玻璃（等同 iOS FormModal 去双层不透明底修复）。
     */
    private static void clearRedundantCustomBackground(@NonNull Window window) {
        View decor = window.getDecorView();
        if (decor == null) {
            return;
        }
        decor.post(() -> {
            try {
                View custom = window.findViewById(android.R.id.custom);
                if (custom instanceof ViewGroup && ((ViewGroup) custom).getChildCount() > 0) {
                    stripSolidDialogCard(((ViewGroup) custom).getChildAt(0), 0);
                } else {
                    View content = window.findViewById(android.R.id.content);
                    if (content instanceof ViewGroup && ((ViewGroup) content).getChildCount() > 0) {
                        stripSolidDialogCard(((ViewGroup) content).getChildAt(0), 0);
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private static void stripSolidDialogCard(@Nullable View view, int depth) {
        if (view == null || depth > 2) {
            return;
        }
        Drawable bg = view.getBackground();
        if (bg instanceof GradientDrawable) {
            // 仅当自定义根卡片铺了不透明纯白圆角底（如旧 dialog_background）时透明化，交给窗口级磨砂玻璃绘制
            if (bg.getOpacity() == android.graphics.PixelFormat.OPAQUE
                    || bg.getAlpha() >= 250) {
                view.setBackground(null);
            }
            return;
        }
        if (bg instanceof ColorDrawable) {
            int color = ((ColorDrawable) bg).getColor();
            if (Color.alpha(color) >= 245) {
                view.setBackground(null);
            }
            return;
        }
        if (view instanceof ViewGroup && ((ViewGroup) view).getChildCount() == 1) {
            stripSolidDialogCard(((ViewGroup) view).getChildAt(0), depth + 1);
        }
    }

    /** 为透明全屏浮层弹窗（如 BottomSheet / 自定义遮罩层）开启背后实时高斯模糊。 */
    public static void applyLiquidOverlayBlur(@Nullable Window window) {
        if (window == null) {
            return;
        }
        try {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isCrossWindowBlurAvailable(window)) {
                float density = window.getContext() != null
                        ? window.getContext().getResources().getDisplayMetrics().density
                        : 2.75f;
                int behindPx = Math.max(DEFAULT_BLUR_BEHIND_RADIUS_PX, Math.round(22f * density));
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.setBlurBehindRadius(behindPx);
                lp.dimAmount = 0.20f;
                window.setAttributes(lp);
            }
        } catch (Throwable ignored) {
        }
    }
}
