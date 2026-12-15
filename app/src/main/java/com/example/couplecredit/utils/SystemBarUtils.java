package com.example.couplecredit.utils;

import android.app.Activity;
import android.graphics.Color;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Applies edge-to-edge system bar handling consistently to standalone pages.
 */
public final class SystemBarUtils {

    private SystemBarUtils() {
    }

    public static void apply(Activity activity, View root, boolean lightBars) {
        if (activity == null || root == null) {
            return;
        }

        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
        activity.getWindow().setNavigationBarColor(Color.TRANSPARENT);

        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                activity.getWindow(), activity.getWindow().getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(lightBars);
            controller.setAppearanceLightNavigationBars(lightBars);
        }

        final int initialLeft = root.getPaddingLeft();
        final int initialTop = root.getPaddingTop();
        final int initialRight = root.getPaddingRight();
        final int initialBottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(initialLeft + systemBars.left,
                    initialTop + systemBars.top,
                    initialRight + systemBars.right,
                    initialBottom + Math.max(systemBars.bottom, ime.bottom));
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    /**
     * 主动重发一次窗口 insets。
     *
     * <p>页面从后台返回时，输入法可能正好在收起：系统若只派发了一次「键盘还在」的
     * insets，root 就会一直按旧的键盘高度留底边距，列表被压成只剩几行可见。
     * 回到前台时补一次分发，让 padding 按当前真实 insets 重算。</p>
     */
    public static void refreshInsets(View root) {
        if (root == null) {
            return;
        }
        ViewCompat.requestApplyInsets(root);
    }
}
