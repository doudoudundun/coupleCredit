package com.example.couplecredit.featurehub;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.Insets;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

import java.util.ArrayList;
import java.util.List;

/** A small, scrollable action panel for editing the feature layout. */
public final class FeatureEditorPanel {
    private static final int GREEN = Color.rgb(0, 126, 63);
    private static final int DARK = Color.rgb(30, 46, 37);
    private static final int MUTED = Color.rgb(95, 114, 102);
    private static final int MINT = Color.rgb(235, 249, 240);
    private static final int BORDER = Color.rgb(229, 239, 232);
    private static final int DANGER = Color.rgb(194, 72, 72);
    private static final int RIPPLE = 0x1F07C160;

    private FeatureEditorPanel() { }

    /** Return an error to keep the panel open, or null/empty to accept the value. */
    public interface Validator {
        @Nullable String validate(@NonNull String value);
    }

    public interface InputSubmitListener {
        void onSubmit(@NonNull String value);
    }

    public static final class Choice {
        final String label;
        final String detail;
        final boolean selected;
        final Runnable action;

        public Choice(@NonNull String label, @Nullable String detail, boolean selected,
                      @Nullable Runnable action) {
            this.label = label;
            this.detail = detail;
            this.selected = selected;
            this.action = action;
        }
    }

    private interface Entry {
        void addTo(Controller controller, LinearLayout content);
    }

    public static final class Builder {
        private final Context context;
        private final String title;
        private final List<Entry> entries = new ArrayList<>();
        private String subtitle;
        private int iconResId;
        private Runnable dismissListener;

        public Builder(@NonNull Context context, @NonNull String title) {
            this.context = context;
            this.title = title;
        }

        @NonNull public Builder subtitle(@Nullable String value) {
            subtitle = value;
            return this;
        }

        @NonNull public Builder icon(@DrawableRes int value) {
            iconResId = value;
            return this;
        }

        @NonNull public Builder section(@Nullable String title) {
            if (!TextUtils.isEmpty(title)) entries.add((panel, content) -> panel.addSection(content, title));
            return this;
        }

        /** iconResId may be 0. The action runs after the panel has dismissed. */
        @NonNull public Builder action(@NonNull String label, @Nullable String detail,
                                       @DrawableRes int iconResId, boolean selected,
                                       boolean danger, @Nullable Runnable action) {
            entries.add((panel, content) -> panel.addAction(content, label, detail,
                    iconResId, selected, danger, action));
            return this;
        }

        /** Choice actions also run after dismissal. Large fonts use a vertical arrangement. */
        @NonNull public Builder choices(@Nullable String title, @NonNull List<Choice> choices) {
            List<Choice> copy = new ArrayList<>(choices);
            if (!TextUtils.isEmpty(title)) section(title);
            entries.add((panel, content) -> panel.addChoices(content, copy));
            return this;
        }

        /** Validation runs before dismissal; an invalid value remains editable in the panel. */
        @NonNull public Builder input(@Nullable String initial, @NonNull String hint,
                                      @NonNull String positiveLabel, @Nullable Validator validator,
                                      @NonNull InputSubmitListener onSubmit) {
            entries.add((panel, content) -> panel.addInput(content, initial, hint,
                    positiveLabel, validator, onSubmit));
            return this;
        }

        /** Called for any dismissal, including Back and dismissal by the host. */
        @NonNull public Builder onDismiss(@Nullable Runnable listener) {
            dismissListener = listener;
            return this;
        }

        /** The returned Dialog may be dismissed by the host during teardown. */
        @NonNull public Dialog show() {
            return new Controller(this).show();
        }
    }

    private static final class PanelDialog extends Dialog {
        private Runnable cancelRequest;
        private Runnable dismissNotification;

        PanelDialog(Context context) {
            super(context, R.style.NavigationEditorPanelTheme);
        }

        @Override public void cancel() {
            if (cancelRequest != null) cancelRequest.run();
            else super.cancel();
        }

        @Override public void dismiss() {
            boolean wasShowing = isShowing();
            super.dismiss();
            // Dialog's listener is posted on the main queue. Notify synchronously so an
            // action can open the next panel without an old listener clearing its owner.
            if (wasShowing && dismissNotification != null) dismissNotification.run();
        }
    }

    private static final class Controller {
        final Context context;
        final Builder builder;
        final PanelDialog dialog;
        final FrameLayout root;
        final View scrim;
        final FrameLayout panelHost;
        final CappedScrollView sheet;
        final LinearLayout content;
        boolean closing;
        boolean imeVisible;
        boolean dismissNotified;
        EditText input;

        Controller(Builder builder) {
            this.builder = builder;
            context = builder.context;
            dialog = new PanelDialog(context);
            dialog.cancelRequest = () -> close(null);
            dialog.dismissNotification = this::notifyDismiss;
            dialog.setCanceledOnTouchOutside(false);
            root = new FrameLayout(context);
            scrim = new View(context);
            scrim.setBackgroundColor(0x470C2115);
            scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            scrim.setOnClickListener(v -> close(null));
            root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
            panelHost = new FrameLayout(context);
            root.addView(panelHost, new FrameLayout.LayoutParams(-1, -1));
            sheet = new CappedScrollView(context);
            sheet.setFillViewport(false);
            sheet.setVerticalScrollBarEnabled(true);
            sheet.setClipToOutline(true);
            sheet.setBackground(shape(Color.WHITE, dp(28), 0, 0));
            sheet.setClickable(true);
            content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(20), dp(10), dp(20), dp(22));
            sheet.addView(content, new ScrollView.LayoutParams(-1, -2));
            FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, -2,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            panelHost.addView(sheet, panelParams);
            addHeader();
            for (Entry entry : builder.entries) entry.addTo(this, content);
            ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                Insets keyboard = insets.getInsets(WindowInsetsCompat.Type.ime());
                imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
                int edge = dp(12);
                panelHost.setPadding(bars.left + edge, bars.top + edge, bars.right + edge,
                        Math.max(bars.bottom, keyboard.bottom) + edge);
                updateSheetBounds();
                return insets;
            });
            panelHost.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateSheetBounds());
            dialog.setContentView(root);
            dialog.setOnDismissListener(ignored -> notifyDismiss());
        }

        void notifyDismiss() {
            if (dismissNotified) return;
            dismissNotified = true;
            if (builder.dismissListener != null) builder.dismissListener.run();
        }

        Dialog show() {
            Window window = dialog.getWindow();
            if (window != null) {
                LiquidWindowStyler.applyLiquidOverlayBlur(window);
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | (input == null ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                        : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE));
                WindowCompat.setDecorFitsSystemWindows(window, false);
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
                if (LiquidWindowStyler.isCrossWindowBlurAvailable(window)) {
                    sheet.setBackground(shape(0xD6FAF9F6, dp(28), dp(1), 0xEBFFFFFF));
                }
            }
            sheet.setAlpha(0f);
            sheet.setTranslationY(dp(24));
            scrim.setAlpha(0f);
            dialog.show();
            LiquidWindowStyler.attachDialogWaterRipple(dialog, 0xFF07C160);
            if (window != null) window.setLayout(-1, -1);
            ViewCompat.requestApplyInsets(root);
            if (ValueAnimator.areAnimatorsEnabled()) {
                sheet.animate().alpha(1f).translationY(0).setDuration(300)
                        .setInterpolator(new DecelerateInterpolator(1.5f)).start();
                scrim.animate().alpha(1f).setDuration(300).start();
            } else {
                sheet.setAlpha(1f);
                sheet.setTranslationY(0);
                scrim.setAlpha(1f);
            }
            if (input != null) {
                input.requestFocus();
                input.post(() -> {
                    if (!dialog.isShowing() || closing) return;
                    InputMethodManager imm = (InputMethodManager)
                            context.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                });
            }
            return dialog;
        }

        void updateSheetBounds() {
            int availableHeight = panelHost.getHeight() - panelHost.getPaddingTop() - panelHost.getPaddingBottom();
            int availableWidth = panelHost.getWidth() - panelHost.getPaddingLeft() - panelHost.getPaddingRight();
            if (availableHeight > 0) {
                sheet.setMaximumHeight(imeVisible ? availableHeight : Math.round(availableHeight * .75f));
            }
            if (availableWidth > 0) {
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) sheet.getLayoutParams();
                int width = Math.min(dp(560), availableWidth);
                if (params.width != width) {
                    params.width = width;
                    sheet.setLayoutParams(params);
                }
            }
        }

        void close(@Nullable Runnable action) {
            if (closing || !dialog.isShowing()) return;
            closing = true;
            if (input != null) {
                InputMethodManager imm = (InputMethodManager)
                        context.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
            sheet.animate().cancel();
            scrim.animate().cancel();
            Runnable finish = () -> {
                // Host teardown may have dismissed the dialog while the animation was running.
                if (!dialog.isShowing()) return;
                dialog.dismiss();
                if (action != null) action.run();
            };
            if (!ValueAnimator.areAnimatorsEnabled()) {
                finish.run();
                return;
            }
            sheet.animate().alpha(0f).translationY(dp(20)).setDuration(240)
                    .setInterpolator(new DecelerateInterpolator()).withEndAction(finish).start();
            scrim.animate().alpha(0f).setDuration(240).start();
        }

        void addHeader() {
            View handle = new View(context);
            handle.setBackground(shape(0xFFD8E6DC, dp(3), 0, 0));
            handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(34), dp(4));
            handleParams.gravity = Gravity.CENTER_HORIZONTAL;
            handleParams.bottomMargin = dp(14);
            content.addView(handle, handleParams);

            LinearLayout header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setOrientation(LinearLayout.HORIZONTAL);
            if (builder.iconResId != 0) {
                FrameLayout icon = iconTile(builder.iconResId, false, 46, 24);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(46), dp(46));
                iconParams.setMarginEnd(dp(12));
                header.addView(icon, iconParams);
            }
            LinearLayout titles = new LinearLayout(context);
            titles.setOrientation(LinearLayout.VERTICAL);
            TextView title = text(builder.title, 20, DARK, true);
            ViewCompat.setAccessibilityHeading(title, true);
            titles.addView(title);
            if (!TextUtils.isEmpty(builder.subtitle)) {
                TextView subtitle = text(builder.subtitle, 13, MUTED, false);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                p.topMargin = dp(4);
                titles.addView(subtitle, p);
            }
            header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
            TextView close = text("×", 26, MUTED, false);
            close.setGravity(Gravity.CENTER);
            close.setContentDescription("关闭");
            close.setBackground(ripple(Color.TRANSPARENT, dp(24), 0, 0));
            close.setClickable(true);
            close.setFocusable(true);
            close.setOnClickListener(v -> close(null));
            asButton(close, false);
            LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(dp(48), dp(48));
            closeParams.setMarginEnd(-dp(8));
            header.addView(close, closeParams);
            content.addView(header, new LinearLayout.LayoutParams(-1, -2));
        }

        void addSection(LinearLayout parent, String label) {
            TextView title = text(label, 13, MUTED, true);
            ViewCompat.setAccessibilityHeading(title, true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(20);
            params.bottomMargin = dp(8);
            parent.addView(title, params);
        }

        void addAction(LinearLayout parent, String label, @Nullable String detail,
                       int iconResId, boolean selected, boolean danger, @Nullable Runnable action) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(56));
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            row.setBackground(ripple(selected ? MINT : Color.rgb(248, 251, 249), dp(16),
                    selected ? 0xFFB9E8CA : BORDER, dp(1)));
            if (iconResId != 0) {
                FrameLayout icon = iconTile(iconResId, danger, 38, 20);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(38), dp(38));
                iconParams.setMarginEnd(dp(12));
                row.addView(icon, iconParams);
            }
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            labels.addView(text(label, 15, danger ? DANGER : DARK, true));
            if (!TextUtils.isEmpty(detail)) {
                TextView description = text(detail, 12, MUTED, false);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                p.topMargin = dp(3);
                labels.addView(description, p);
            }
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            TextView trailing = text(selected ? "✓ 已选" : "›", selected ? 12 : 22,
                    selected ? GREEN : 0xFF9AAFA1, selected);
            trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams trailingParams = new LinearLayout.LayoutParams(-2, -2);
            trailingParams.setMarginStart(dp(8));
            row.addView(trailing, trailingParams);
            makeAction(row, label, detail, selected, action);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(danger ? 12 : 5);
            parent.addView(row, params);
        }

        void addChoices(LinearLayout parent, List<Choice> choices) {
            if (choices.isEmpty()) return;
            boolean vertical = context.getResources().getConfiguration().fontScale >= 1.3f
                    || context.getResources().getConfiguration().screenWidthDp < 320
                    || choices.size() > 3;
            LinearLayout group = new LinearLayout(context);
            group.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            for (int i = 0; i < choices.size(); i++) {
                Choice choice = choices.get(i);
                LinearLayout tile = new LinearLayout(context);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setMinimumHeight(dp(74));
                tile.setPadding(dp(12), dp(12), dp(12), dp(12));
                tile.setBackground(ripple(choice.selected ? MINT : Color.rgb(248, 251, 249),
                        dp(16), choice.selected ? 0xFF9FDFB7 : BORDER, dp(1)));
                TextView label = text(choice.label, 15, choice.selected ? GREEN : DARK, true);
                label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                tile.addView(label);
                if (!TextUtils.isEmpty(choice.detail)) {
                    TextView detail = text(choice.detail, 12, MUTED, false);
                    detail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                    p.topMargin = dp(5);
                    tile.addView(detail, p);
                }
                if (choice.selected) {
                    TextView selected = text("✓ 已选", 11, GREEN, true);
                    selected.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                    p.topMargin = dp(6);
                    tile.addView(selected, p);
                }
                makeAction(tile, choice.label, choice.detail, choice.selected, choice.action);
                LinearLayout.LayoutParams p = vertical
                        ? new LinearLayout.LayoutParams(-1, -2)
                        : new LinearLayout.LayoutParams(0, -1, 1);
                if (i > 0) {
                    if (vertical) p.topMargin = dp(8);
                    else p.setMarginStart(dp(8));
                }
                group.addView(tile, p);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(5);
            parent.addView(group, params);
        }

        void addInput(LinearLayout parent, @Nullable String initial, String hint, String positive,
                      @Nullable Validator validator, InputSubmitListener onSubmit) {
            input = new EditText(context);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            input.setTextColor(DARK);
            input.setHintTextColor(0xFF90A397);
            input.setHint(hint);
            input.setContentDescription(hint);
            input.setMinHeight(dp(52));
            input.setPadding(dp(14), dp(10), dp(14), dp(10));
            input.setBackground(shape(0xFFF7FBF8, dp(14), BORDER, dp(1)));
            input.setText(initial == null ? "" : initial);
            input.setSelection(input.length());
            LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, -2);
            inputParams.topMargin = dp(20);
            parent.addView(input, inputParams);

            TextView error = text("", 12, DANGER, false);
            error.setVisibility(View.GONE);
            ViewCompat.setAccessibilityLiveRegion(error, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
            LinearLayout.LayoutParams errorParams = new LinearLayout.LayoutParams(-1, -2);
            errorParams.topMargin = dp(6);
            parent.addView(error, errorParams);
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    error.setVisibility(View.GONE);
                }
                @Override public void afterTextChanged(Editable s) { }
            });
            Runnable submit = () -> {
                String value = input.getText().toString();
                String message = validator == null ? null : validator.validate(value);
                if (!TextUtils.isEmpty(message)) {
                    error.setText(message);
                    error.setVisibility(View.VISIBLE);
                    input.requestFocus();
                    error.announceForAccessibility(message);
                    return;
                }
                close(() -> onSubmit.onSubmit(value));
            };
            input.setOnEditorActionListener((view, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    submit.run();
                    return true;
                }
                return false;
            });

            LinearLayout buttons = new LinearLayout(context);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            TextView cancel = button("取消", false);
            cancel.setOnClickListener(v -> close(null));
            buttons.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1));
            TextView confirm = button(positive, true);
            confirm.setOnClickListener(v -> submit.run());
            LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(0, -2, 1);
            confirmParams.setMarginStart(dp(10));
            buttons.addView(confirm, confirmParams);
            LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(-1, -2);
            buttonsParams.topMargin = dp(20);
            parent.addView(buttons, buttonsParams);
        }

        TextView button(String label, boolean primary) {
            TextView result = text(label, 15, primary ? Color.WHITE : GREEN, true);
            result.setGravity(Gravity.CENTER);
            result.setMinHeight(dp(48));
            result.setPadding(dp(10), dp(10), dp(10), dp(10));
            result.setBackground(ripple(primary ? 0xFF00843D : MINT, dp(15), 0, 0));
            result.setClickable(true);
            result.setFocusable(true);
            asButton(result, false);
            return result;
        }

        void makeAction(View view, String label, @Nullable String detail, boolean selected,
                        @Nullable Runnable action) {
            view.setClickable(true);
            view.setFocusable(true);
            view.setSelected(selected);
            view.setContentDescription(label + (TextUtils.isEmpty(detail) ? "" : "，" + detail)
                    + (selected ? "，已选" : ""));
            asButton(view, selected);
            view.setOnClickListener(v -> close(action));
        }

        void asButton(View view, boolean selected) {
            view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                                                                         AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.Button.class.getName());
                    info.setSelected(selected);
                }
            });
        }

        FrameLayout iconTile(int resId, boolean danger, int size, int iconSize) {
            FrameLayout tile = new FrameLayout(context);
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            tile.setBackground(shape(danger ? 0xFFFCEEEE : MINT, dp(12), 0, 0));
            ImageView image = new ImageView(context);
            Drawable icon = AppCompatResources.getDrawable(context, resId);
            if (icon != null) {
                icon = DrawableCompat.wrap(icon.mutate());
                DrawableCompat.setTint(icon, danger ? DANGER : GREEN);
                image.setImageDrawable(icon);
            }
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(iconSize), dp(iconSize),
                    Gravity.CENTER);
            tile.addView(image, p);
            return tile;
        }

        TextView text(String value, int size, int color, boolean bold) {
            TextView result = new TextView(context);
            result.setText(value);
            result.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
            result.setTextColor(color);
            if (bold) result.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            return result;
        }

        GradientDrawable shape(int color, int radius, int strokeColor, int strokeWidth) {
            GradientDrawable drawable = new GradientDrawable();
            drawable.setColor(color);
            drawable.setCornerRadius(radius);
            if (strokeWidth > 0) drawable.setStroke(strokeWidth, strokeColor);
            return drawable;
        }

        Drawable ripple(int color, int radius, int strokeColor, int strokeWidth) {
            return new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                    shape(color, radius, strokeColor, strokeWidth),
                    shape(Color.WHITE, radius, 0, 0));
        }

        int dp(float value) {
            return Math.round(value * context.getResources().getDisplayMetrics().density);
        }
    }

    private static final class CappedScrollView extends ScrollView {
        private int maximumHeight = Integer.MAX_VALUE;

        CappedScrollView(Context context) {
            super(context);
        }

        void setMaximumHeight(int height) {
            if (maximumHeight != height) {
                maximumHeight = height;
                requestLayout();
            }
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int height = Math.min(MeasureSpec.getSize(heightMeasureSpec), maximumHeight);
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
        }
    }
}
