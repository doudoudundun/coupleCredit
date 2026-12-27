package com.example.couplecredit.utils;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.view.ViewGroup;

import androidx.annotation.ColorInt;

import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

public class DialogHelper {

    public static final int RIPPLE_EMERALD = 0xFF07C160;
    public static final int RIPPLE_CORAL = 0xFFC94A3F;
    public static final int RIPPLE_AMBER = 0xFFD97706;

    public static void showWide(AlertDialog dialog, Context context) {
        showWide(dialog, context, RIPPLE_EMERALD);
    }

    public static void showWide(AlertDialog dialog, Context context, @ColorInt int rippleTintColor) {
        showWideDialog(dialog, context, 0.85f, rippleTintColor);
    }

    public static void showWideDialog(Dialog dialog, Context context, float widthFraction, @ColorInt int rippleTintColor) {
        if (dialog == null) {
            return;
        }
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, rippleTintColor);
        if (dialog.getWindow() != null && context != null) {
            int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
            dialog.getWindow().setLayout((int) (screenWidth * widthFraction), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    public static void showLiquid(Dialog dialog) {
        showLiquid(dialog, RIPPLE_EMERALD);
    }

    public static void showLiquid(Dialog dialog, @ColorInt int rippleTintColor) {
        if (dialog == null) {
            return;
        }
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, rippleTintColor);
    }
}
