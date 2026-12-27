package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;
import com.google.android.material.button.MaterialButton;

/**
 * Apple Liquid Glass v2.0 胶囊按钮（兼容全局 {@code <Button>} / {@code <AppCompatButton>} 自动升级）。
 *
 * <p>特性：
 * <ul>
 *   <li>标准按钮、{@code AppCompatButton} 与显式声明的 {@code LiquidButton} 自动采用完全胶囊圆角（9999dp）、
 *       顶部液面镜面弧光、135° 双重菲涅尔内高光、柔和接触阴影（悬浮 8dp → 按压 2dp）与着色/磨砂液态玻璃材质；</li>
 *   <li>通过 {@code getResourceEntryName} 智能解析历史业务按钮背景（如主绿按钮、取消白/灰按钮、描边按钮、
 *       危险红按钮与纯色背景按钮），保留其业务语义色并统一升级为完整液态玻璃胶囊；</li>
 *   <li>对无边框文字按钮（如弹窗透明取消按钮）保持通透无底色，仅提供克制的弹簧按压反馈。</li>
 * </ul>
 */
public class LiquidButton extends MaterialButton {

    public static final int STYLE_AUTO = 0;
    public static final int STYLE_ACCENT = 1;
    public static final int STYLE_FROSTED = 2;
    public static final int STYLE_OUTLINED = 3;

    public static final int SIZE_AUTO = 0;
    public static final int SIZE_COMPACT = 1;
    public static final int SIZE_REGULAR = 2;
    public static final int SIZE_PROMINENT = 3;

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private final LiquidGlassSurface glassSurface;
    private final LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();

    private boolean glassEnabled = true;
    private boolean renderFullGlassSurface;
    private boolean renderGlassOverlay;
    private boolean darkOverlaySurface;
    private int requestedStyle = STYLE_AUTO;

    public LiquidButton(@NonNull Context context) {
        this(context, null);
    }

    public LiquidButton(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.materialButtonStyle);
    }

    public LiquidButton(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);
        pressHelper = new LiquidPressHelper(this);
        pressHelper.setOnVisualStateChangedListener(this::invalidate);

        int sizeTier = SIZE_AUTO;
        int accentOverride = 0;

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidButton, defStyleAttr, 0);
            requestedStyle = a.getInt(R.styleable.LiquidButton_lgGlassStyle, STYLE_AUTO);
            sizeTier = a.getInt(R.styleable.LiquidButton_lgSizeTier, SIZE_AUTO);
            glassEnabled = a.getBoolean(R.styleable.LiquidButton_lgGlassEnabled, true);
            accentOverride = a.getColor(R.styleable.LiquidButton_lgAccentColor, 0);
            a.recycle();
        }

        if (accentOverride != 0) {
            glassSurface.setAccentColor(accentOverride);
        }

        applySizeTier(sizeTier);
        configureVisualMode(attrs);
    }

    private void applySizeTier(int sizeTier) {
        if (sizeTier == SIZE_AUTO) {
            return;
        }
        int heightRes;
        int padHRes;
        if (sizeTier == SIZE_COMPACT) {
            heightRes = R.dimen.lg_height_compact;
            padHRes = R.dimen.lg_padding_h_compact;
        } else if (sizeTier == SIZE_REGULAR) {
            heightRes = R.dimen.lg_height_regular;
            padHRes = R.dimen.lg_padding_h_regular;
        } else {
            heightRes = R.dimen.lg_height_prominent;
            padHRes = R.dimen.lg_padding_h_prominent;
        }
        int h = getResources().getDimensionPixelSize(heightRes);
        int padH = getResources().getDimensionPixelSize(padHRes);
        setMinHeight(h);
        setMinimumHeight(h);
        setPaddingRelative(padH, 0, padH, 0);
        setInsetTop(0);
        setInsetBottom(0);
    }

    private void configureVisualMode(@Nullable AttributeSet attrs) {
        setAllCaps(false);
        setStateListAnimator(null);

        if (!glassEnabled) {
            renderFullGlassSurface = false;
            renderGlassOverlay = false;
            pressHelper.setDriveElevation(false);
            return;
        }

        boolean explicitStyle = requestedStyle != STYLE_AUTO;
        String bgAttr = attrs != null ? attrs.getAttributeValue(ANDROID_NS, "background") : null;
        int bgResId = attrs != null ? attrs.getAttributeResourceValue(ANDROID_NS, "background", 0) : 0;
        String bgResName = resolveResourceEntryName(bgResId);
        boolean hasExplicitBackgroundAttr = bgAttr != null && !bgAttr.isEmpty();
        boolean isBorderless = !explicitStyle && isLikelyBorderless(attrs, bgAttr, bgResName);

        if (isBorderless) {
            renderFullGlassSurface = false;
            renderGlassOverlay = false;
            pressHelper.setPressedScale(LiquidMotion.PRESS_BORDERLESS_SCALE);
            pressHelper.setDriveElevation(false);
            pressHelper.setWobbleEnabled(false);
            return;
        }

        if (explicitStyle || !hasExplicitBackgroundAttr) {
            int resolvedStyle = resolveGlassStyle(requestedStyle);
            int customFill = 0;
            if (!explicitStyle) {
                ColorStateList tint = getBackgroundTintList();
                if (tint != null) {
                    int tintColor = tint.getDefaultColor();
                    if (Color.alpha(tintColor) > 0) {
                        if (isNearWhite(tintColor)) {
                            resolvedStyle = LiquidGlassSurface.STYLE_FROSTED;
                        } else {
                            resolvedStyle = LiquidGlassSurface.STYLE_ACCENT;
                            customFill = tintColor;
                        }
                    }
                }
            }
            enableFullGlassSurface(resolvedStyle, customFill);
            return;
        }

        // 智能识别常见旧按钮背景 / 纯色背景，直接升级为饱满的完整液态玻璃胶囊
        if (tryUpgradeLegacyBackgroundToFullGlass(bgResName)) {
            return;
        }

        // 其他定制 drawable 背景：保留原语义并叠加更清晰的液态玻璃高光、反射与弹簧反馈
        renderFullGlassSurface = false;
        renderGlassOverlay = true;
        darkOverlaySurface = isLightText();
        pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);
        float baseElev = Math.max(getElevation(), getResources().getDimension(R.dimen.lg_elevation_card));
        LiquidGlassSurface.applySoftShadowColors(this);
        pressHelper.setDriveElevation(true);
        pressHelper.setElevationRange(baseElev, Math.min(baseElev * 0.35f,
                getResources().getDimension(R.dimen.lg_elevation_pressed)));
    }

    private boolean tryUpgradeLegacyBackgroundToFullGlass(@Nullable String bgResName) {
        Drawable bg = getBackground();
        // 1. 纯色背景（如 android:background="@color/nav_selected" / "@color/couple_pink" / "@color/border_light"）
        if (bg instanceof ColorDrawable) {
            int color = ((ColorDrawable) bg).getColor();
            if (Color.alpha(color) > 20) {
                if (isNearWhite(color) || ColorUtils.calculateLuminance(color) > 0.78) {
                    enableFullGlassSurface(LiquidGlassSurface.STYLE_FROSTED, 0);
                } else {
                    enableFullGlassSurface(LiquidGlassSurface.STYLE_ACCENT, color);
                }
                return true;
            }
        }

        if (bgResName == null) {
            return false;
        }
        String lower = bgResName.toLowerCase();

        // 2. 描边按钮
        if (lower.contains("outline")) {
            enableFullGlassSurface(LiquidGlassSurface.STYLE_OUTLINED, 0);
            return true;
        }
        // 3. 取消 / 次级按钮 -> 磨砂白液态玻璃胶囊
        if (lower.contains("cancel") || lower.contains("secondary_button")
                || lower.contains("gray_rounded") || lower.contains("btn_white")) {
            enableFullGlassSurface(LiquidGlassSurface.STYLE_FROSTED, 0);
            return true;
        }
        // 4. 删除 / 危险按钮 -> 珊瑚红着色液态玻璃胶囊
        if (lower.contains("delete") || lower.contains("danger") || lower.contains("red_button")) {
            enableFullGlassSurface(LiquidGlassSurface.STYLE_ACCENT,
                    ContextCompat.getColor(getContext(), R.color.expense_red));
            return true;
        }
        // 5. 常见主操作按钮 -> 品牌绿着色液态玻璃胶囊（若文字偏暗说明原本是浅色底，改为磨砂玻璃）
        if (lower.contains("button") || lower.contains("btn_") || lower.contains("primary")
                || lower.contains("save_button") || lower.contains("green_pill")) {
            if (isLightText()) {
                int customTint = 0;
                ColorStateList tint = getBackgroundTintList();
                if (tint != null && Color.alpha(tint.getDefaultColor()) > 20 && !isNearWhite(tint.getDefaultColor())) {
                    customTint = tint.getDefaultColor();
                }
                enableFullGlassSurface(LiquidGlassSurface.STYLE_ACCENT, customTint);
            } else {
                enableFullGlassSurface(LiquidGlassSurface.STYLE_FROSTED, 0);
            }
            return true;
        }
        return false;
    }

    private void enableFullGlassSurface(int surfaceStyle, @ColorInt int customFill) {
        renderFullGlassSurface = true;
        renderGlassOverlay = false;
        glassSurface.setStyle(surfaceStyle);
        if (customFill != 0) {
            glassSurface.setCustomBaseColor(customFill);
        }

        setInsetTop(0);
        setInsetBottom(0);
        setCornerRadius(getResources().getDimensionPixelSize(R.dimen.lg_radius_pill));
        setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        setBackgroundColor(Color.TRANSPARENT);
        setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));
        setStrokeWidth(0);

        float restElev = getResources().getDimension(R.dimen.lg_elevation_rest);
        float pressedElev = getResources().getDimension(R.dimen.lg_elevation_pressed);
        if (surfaceStyle == LiquidGlassSurface.STYLE_OUTLINED) {
            restElev = 0f;
            pressedElev = 0f;
        } else if (surfaceStyle == LiquidGlassSurface.STYLE_FROSTED) {
            restElev *= 0.45f;
            pressedElev *= 0.45f;
        }
        LiquidGlassSurface.configurePillOutlineAndShadow(this, restElev);
        if (surfaceStyle == LiquidGlassSurface.STYLE_ACCENT) {
            int shadowTint = customFill != 0 ? customFill : glassSurface.getAccentColor();
            LiquidGlassSurface.applyTintedShadowColor(this, shadowTint);
        }
        pressHelper.setDriveElevation(restElev > 0f);
        pressHelper.setElevationRange(restElev, pressedElev);
        pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);

        if (requestedStyle == STYLE_FROSTED || requestedStyle == STYLE_OUTLINED) {
            boolean night = glassSurface.isNightMode();
            int defaultText = ContextCompat.getColor(getContext(),
                    requestedStyle == STYLE_OUTLINED
                            ? R.color.brand_green_deep
                            : (night ? R.color.lg_text_primary_night : R.color.lg_text_primary));
            setTextColor(defaultText);
        }
    }

    private int resolveGlassStyle(int requested) {
        switch (requested) {
            case STYLE_FROSTED:
                return LiquidGlassSurface.STYLE_FROSTED;
            case STYLE_OUTLINED:
                return LiquidGlassSurface.STYLE_OUTLINED;
            case STYLE_ACCENT:
            case STYLE_AUTO:
            default:
                return LiquidGlassSurface.STYLE_ACCENT;
        }
    }

    private boolean isLikelyBorderless(@Nullable AttributeSet attrs, @Nullable String bgAttr,
                                       @Nullable String bgResName) {
        if (bgAttr != null && (bgAttr.contains("selectableItemBackground") || bgAttr.contains("transparent"))) {
            return true;
        }
        if (bgResName != null && (bgResName.contains("selectable_item") || bgResName.contains("transparent"))) {
            return true;
        }
        Drawable bg = getBackground();
        if (bg instanceof ColorDrawable && Color.alpha(((ColorDrawable) bg).getColor()) == 0) {
            return true;
        }
        ColorStateList tint = getBackgroundTintList();
        if (tint != null && Color.alpha(tint.getDefaultColor()) == 0 && bgAttr == null) {
            return true;
        }
        if (attrs != null) {
            String styleAttr = attrs.getAttributeValue(null, "style");
            if (styleAttr != null && (styleAttr.contains("borderless")
                    || styleAttr.contains("Borderless")
                    || styleAttr.contains("TextButton")
                    || styleAttr.contains("buttonBarButtonStyle")
                    || styleAttr.contains("DialogButtonStyle"))) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private String resolveResourceEntryName(int resId) {
        if (resId == 0) {
            return null;
        }
        try {
            return getResources().getResourceEntryName(resId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean isLightText() {
        int textColor = getCurrentTextColor();
        return ColorUtils.calculateLuminance(textColor) > 0.65;
    }

    private static boolean isNearWhite(@ColorInt int color) {
        return ColorUtils.calculateLuminance(color) > 0.85;
    }

    /** 编程式切换液态玻璃样式（accent / frosted / outlined）。 */
    public void setLiquidGlassStyle(int style) {
        this.requestedStyle = style;
        this.glassEnabled = true;
        enableFullGlassSurface(resolveGlassStyle(style), 0);
        invalidate();
    }

    /** 设置着色玻璃主色（默认品牌绿 {@code @color/brand_green}）。 */
    public void setLiquidAccentColor(@ColorInt int color) {
        glassSurface.setAccentColor(color);
        if (renderFullGlassSurface && glassSurface.getStyle() == LiquidGlassSurface.STYLE_ACCENT) {
            glassSurface.setCustomBaseColor(color);
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (renderFullGlassSurface) {
            invalidateOutline();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        pressHelper.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.onDraw(canvas);
            return;
        }

        if (renderFullGlassSurface) {
            drawBounds.set(0f, 0f, w, h);
            float pillRadius = Math.min(w, h) * 0.5f;
            float motion = LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress());
            glassSurface.draw(canvas, drawBounds, pillRadius, motion);
            pressHelper.drawTouchSheen(canvas, drawBounds, pillRadius);
            super.onDraw(canvas);
        } else {
            super.onDraw(canvas);
            if (renderGlassOverlay) {
                int insetTop = getInsetTop();
                int insetBottom = getInsetBottom();
                drawBounds.set(0f, insetTop, w, Math.max(insetTop + 1, h - insetBottom));
                float radius = Math.min(drawBounds.width(), drawBounds.height()) * 0.5f;
                float motion = LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress());
                glassSurface.drawGlassOverlay(canvas, drawBounds, radius, motion, darkOverlaySurface);
                pressHelper.drawTouchSheen(canvas, drawBounds, radius);
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        pressHelper.cancel();
    }
}
