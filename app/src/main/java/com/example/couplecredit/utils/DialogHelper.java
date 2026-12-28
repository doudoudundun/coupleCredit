package com.example.couplecredit.utils;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

/**
 * 全应用柔瓷暖白 & 暗夜玻璃（Silk & Ceramic / Liquid Glass）统一弹窗工具。
 *
 * <p>提供：
 * <ul>
 *   <li>{@link #showConfirm}：带居中语义图标徽章、超椭圆磨砂窗体、水波纹胶囊按钮的统一确认弹窗；</li>
 *   <li>{@link #showInfo}：单按钮提示确认弹窗；</li>
 *   <li>{@link #showChoices}：统一柔瓷操作菜单 / 选项弹窗；</li>
 *   <li>{@link #showWide} / {@link #showLiquid}：为自定义表单弹窗统一开启真高斯模糊与入场/点击水波纹。</li>
 * </ul>
 */
public class DialogHelper {

    public static final int RIPPLE_EMERALD = 0xFF07C160;
    public static final int RIPPLE_CORAL = 0xFFC94A3F;
    public static final int RIPPLE_ROSE = 0xFFE05282;
    public static final int RIPPLE_AMBER = 0xFFD97706;

    public enum SilkTone {
        EMERALD,
        DANGER,
        ROSE,
        AMBER
    }

    public interface ChoiceCallback {
        void onSelected(int index);
    }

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

    /** 快捷展示标准双按钮柔瓷确认弹窗。 */
    public static AlertDialog showConfirm(
            @NonNull Context context,
            @NonNull CharSequence title,
            @Nullable CharSequence message,
            @NonNull CharSequence positiveText,
            @Nullable CharSequence negativeText,
            @NonNull SilkTone tone,
            @Nullable Runnable onConfirm) {
        return showConfirm(context, title, message, positiveText, negativeText, tone, null, onConfirm, null);
    }

    /** 展示支持取消回调与可选内嵌自定义视图（如密码输入框）的统一柔瓷确认弹窗。 */
    public static AlertDialog showConfirm(
            @NonNull Context context,
            @NonNull CharSequence title,
            @Nullable CharSequence message,
            @NonNull CharSequence positiveText,
            @Nullable CharSequence negativeText,
            @NonNull SilkTone tone,
            @Nullable View customView,
            @Nullable Runnable onConfirm,
            @Nullable Runnable onCancel) {
        View root = LayoutInflater.from(context).inflate(R.layout.dialog_silk_confirm, null);
        FrameLayout badge = root.findViewById(R.id.fl_silk_badge);
        ImageView icon = root.findViewById(R.id.iv_silk_icon);
        TextView tvTitle = root.findViewById(R.id.tv_silk_title);
        TextView tvMessage = root.findViewById(R.id.tv_silk_message);
        FrameLayout customSlot = root.findViewById(R.id.fl_silk_custom);
        TextView btnNegative = root.findViewById(R.id.btn_silk_negative);
        TextView btnPositive = root.findViewById(R.id.btn_silk_positive);

        applyToneVisuals(context, badge, icon, btnPositive, tone);

        tvTitle.setText(title);
        if (TextUtils.isEmpty(message)) {
            tvMessage.setVisibility(View.GONE);
        } else {
            tvMessage.setVisibility(View.VISIBLE);
            tvMessage.setText(message);
        }

        if (customView != null) {
            if (customView.getParent() instanceof ViewGroup) {
                ((ViewGroup) customView.getParent()).removeView(customView);
            }
            customSlot.removeAllViews();
            customSlot.addView(customView);
            customSlot.setVisibility(View.VISIBLE);
        } else {
            customSlot.setVisibility(View.GONE);
        }

        AlertDialog dialog = new AlertDialog.Builder(context, R.style.CustomDialogStyle)
                .setView(root)
                .create();

        int rippleColor = rippleColorForTone(tone);
        btnPositive.setText(positiveText);
        LiquidWaterRippleDrawable.attachTapRipple(btnPositive, 999f, 0xFFFFFFFF);
        btnPositive.setOnClickListener(v -> {
            dialog.dismiss();
            if (onConfirm != null) {
                onConfirm.run();
            }
        });

        if (TextUtils.isEmpty(negativeText)) {
            btnNegative.setVisibility(View.GONE);
        } else {
            btnNegative.setVisibility(View.VISIBLE);
            btnNegative.setText(negativeText);
            LiquidWaterRippleDrawable.attachTapRipple(btnNegative, 999f, rippleColor);
            btnNegative.setOnClickListener(v -> {
                dialog.dismiss();
                if (onCancel != null) {
                    onCancel.run();
                }
            });
        }

        showWideDialog(dialog, context, 0.86f, rippleColor);
        return dialog;
    }

    /** 快捷展示单按钮柔瓷提示弹窗。 */
    public static AlertDialog showInfo(
            @NonNull Context context,
            @NonNull CharSequence title,
            @Nullable CharSequence message,
            @NonNull CharSequence confirmText,
            @NonNull SilkTone tone) {
        return showConfirm(context, title, message, confirmText, null, tone, null, null, null);
    }

    /** 展示统一柔瓷堆叠选项弹窗（替代原生 AlertDialog.setItems 朴素列表）。 */
    public static AlertDialog showChoices(
            @NonNull Context context,
            @NonNull CharSequence title,
            @Nullable CharSequence subtitle,
            @NonNull CharSequence[] items,
            @NonNull ChoiceCallback callback) {
        return showChoices(context, title, subtitle, items, -1, "取消", RIPPLE_EMERALD, callback);
    }

    public static AlertDialog showChoices(
            @NonNull Context context,
            @NonNull CharSequence title,
            @Nullable CharSequence subtitle,
            @NonNull CharSequence[] items,
            int destructiveIndex,
            @NonNull CharSequence cancelText,
            @ColorInt int rippleTintColor,
            @NonNull ChoiceCallback callback) {
        View root = LayoutInflater.from(context).inflate(R.layout.dialog_silk_choices, null);
        TextView tvTitle = root.findViewById(R.id.tv_choices_title);
        TextView tvSubtitle = root.findViewById(R.id.tv_choices_subtitle);
        LinearLayout container = root.findViewById(R.id.ll_choices_container);
        TextView btnCancel = root.findViewById(R.id.btn_choices_cancel);

        tvTitle.setText(title);
        if (TextUtils.isEmpty(subtitle)) {
            tvSubtitle.setVisibility(View.GONE);
        } else {
            tvSubtitle.setVisibility(View.VISIBLE);
            tvSubtitle.setText(subtitle);
        }

        AlertDialog dialog = new AlertDialog.Builder(context, R.style.CustomDialogStyle)
                .setView(root)
                .create();

        float density = context.getResources().getDisplayMetrics().density;
        int itemHeight = Math.round(48f * density);
        int itemGap = Math.round(8f * density);
        int padH = Math.round(16f * density);

        for (int i = 0; i < items.length; i++) {
            final int index = i;
            boolean destructive = (i == destructiveIndex);
            TextView row = new TextView(context);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, itemHeight);
            if (i > 0) {
                lp.topMargin = itemGap;
            }
            row.setLayoutParams(lp);
            row.setGravity(Gravity.CENTER);
            row.setPadding(padH, 0, padH, 0);
            row.setText(items[i]);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            row.setTypeface(null, android.graphics.Typeface.BOLD);
            row.setClickable(true);
            row.setFocusable(true);
            if (destructive) {
                row.setBackgroundResource(R.drawable.bg_silk_badge_coral);
                row.setTextColor(ContextCompat.getColor(context, R.color.expense_red));
                LiquidWaterRippleDrawable.attachTapRipple(row, 16f, RIPPLE_CORAL);
            } else {
                row.setBackgroundResource(R.drawable.bg_silk_choice_item);
                row.setTextColor(ContextCompat.getColor(context, R.color.text_title));
                LiquidWaterRippleDrawable.attachTapRipple(row, 16f, rippleTintColor);
            }
            row.setOnClickListener(v -> {
                dialog.dismiss();
                callback.onSelected(index);
            });
            container.addView(row);
        }

        btnCancel.setText(cancelText);
        LiquidWaterRippleDrawable.attachTapRipple(btnCancel, 999f, rippleTintColor);
        btnCancel.setOnClickListener(v -> dialog.dismiss());

        showWideDialog(dialog, context, 0.86f, rippleTintColor);
        return dialog;
    }

    /** 从 Intent Extra 或 deep link URI 中解析桌面长按快捷动作 ID。 */
    @Nullable
    public static String parseQuickAction(@Nullable String extraAction, @Nullable Uri dataUri) {
        if (!TextUtils.isEmpty(extraAction)) {
            return extraAction.trim();
        }
        if (dataUri != null && "couplecredit".equalsIgnoreCase(dataUri.getScheme())
                && "quick-action".equalsIgnoreCase(dataUri.getHost())) {
            String segment = dataUri.getLastPathSegment();
            if (!TextUtils.isEmpty(segment)) {
                return segment.trim();
            }
        }
        return null;
    }

    private static void applyToneVisuals(
            @NonNull Context context,
            @NonNull View badge,
            @NonNull ImageView icon,
            @NonNull TextView btnPositive,
            @NonNull SilkTone tone) {
        switch (tone) {
            case DANGER:
                badge.setBackgroundResource(R.drawable.bg_silk_badge_coral);
                icon.setImageResource(R.drawable.ic_silk_warning);
                ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.expense_red)));
                btnPositive.setBackgroundResource(R.drawable.bg_silk_danger_button);
                break;
            case ROSE:
                badge.setBackgroundResource(R.drawable.bg_silk_badge_rose);
                icon.setImageResource(R.drawable.ic_heart_filled);
                ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.couple_pink)));
                btnPositive.setBackgroundResource(R.drawable.bg_silk_rose_button);
                break;
            case AMBER:
                badge.setBackgroundResource(R.drawable.bg_silk_badge_amber);
                icon.setImageResource(R.drawable.ic_silk_warning);
                ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.income_orange)));
                btnPositive.setBackgroundResource(R.drawable.bg_diary_button);
                break;
            case EMERALD:
            default:
                badge.setBackgroundResource(R.drawable.bg_silk_badge_emerald);
                icon.setImageResource(R.drawable.ic_silk_check_circle);
                ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.brand_green_deep)));
                btnPositive.setBackgroundResource(R.drawable.bg_diary_button);
                break;
        }
    }

    @ColorInt
    private static int rippleColorForTone(@NonNull SilkTone tone) {
        switch (tone) {
            case DANGER:
                return RIPPLE_CORAL;
            case ROSE:
                return RIPPLE_ROSE;
            case AMBER:
                return RIPPLE_AMBER;
            case EMERALD:
            default:
                return RIPPLE_EMERALD;
        }
    }
}
