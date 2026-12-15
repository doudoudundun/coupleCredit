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
 * Apple Liquid Glass 风格胶囊按钮（兼容全局 {@code <Button>} 自动升级与独立复用）。
 *
 * <p>特性：
 * <ul>
 *   <li>标准按钮与显式声明的 {@code LiquidButton} 自动采用完全胶囊圆角（9999dp）、
 *       135° 双重菲涅尔内高光、柔和接触阴影（悬浮 8dp → 按压 2dp）与品牌绿着色玻璃/磨砂玻璃材质；</li>
 *   <li>保留已有自定义业务背景（如报表/计划/经期等专属按钮背景）的语义色，同时统一叠加
 *       弹簧按压（ω=16, ζ=0.60）、触点辐射高光、非对称双轴液体回弹（ωx=17/ζx=0.42, ωy=12/ζy=0.34）
 *       与轻盈菲涅尔高光边；</li>
 *   <li>对无边框文字按钮（如弹窗取消按钮）保持通透无底色，仅提供克制的弹簧按压反馈。</li>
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
        boolean hasExplicitBackgroundAttr = bgAttr != null && !bgAttr.isEmpty();
        boolean isBorderless = !explicitStyle && isLikelyBorderless(attrs, bgAttr);

        if (isBorderless) {
            renderFullGlassSurface = false;
            renderGlassOverlay = false;
            pressHelper.setPressedScale(LiquidMotion.PRESS_BORDERLESS_SCALE);
            pressHelper.setDriveElevation(false);
            pressHelper.setWobbleEnabled(false);
            return;
        }

        if (explicitStyle || !hasExplicitBackgroundAttr) {
            // 完整液态玻璃胶囊表面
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
        } else {
            // 已有自定义 background drawable：保留其语义色，叠加轻盈液态玻璃高光与弹簧反馈
            renderFullGlassSurface = false;
            renderGlassOverlay = true;
            darkOverlaySurface = isDarkTextBackground();
            pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);
            float baseElev = getElevation();
            if (baseElev > 0f) {
                pressHelper.setDriveElevation(true);
                pressHelper.setElevationRange(baseElev, Math.min(baseElev * 0.35f,
                        getResources().getDimension(R.dimen.lg_elevation_pressed)));
                LiquidGlassSurface.applySoftShadowColors(this);
            } else {
                pressHelper.setDriveElevation(false);
            }
        }
    }

    private void enableFullGlassSurface(int surfaceStyle, @ColorInt int customFill) {
        renderFullGlassSurface = true;
        renderGlassOverlay = false;
        glassSurface.setStyle(surfaceStyle);
        if (customFill != 0) {
            glassSurface.setCustomBaseColor(customFill);
        }

        // 清掉 MaterialButton 的实心底与默认水波纹，改由 LiquidGlassSurface + 触点高光统一绘制
        setInsetTop(0);
        setInsetBottom(0);
        setCornerRadius(getResources().getDimensionPixelSize(R.dimen.lg_radius_pill));
        setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));
        setStrokeWidth(0);

        float restElev = getResources().getDimension(R.dimen.lg_elevation_rest);
        float pressedElev = getResources().getDimension(R.dimen.lg_elevation_pressed);
        if (surfaceStyle == LiquidGlassSurface.STYLE_OUTLINED) {
            restElev *= 0.5f;
            pressedElev *= 0.5f;
        }
        LiquidGlassSurface.configurePillOutlineAndShadow(this, restElev);
        pressHelper.setDriveElevation(true);
        pressHelper.setElevationRange(restElev, pressedElev);
        pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);

        // 若显式切换为磨砂浅色或描边玻璃且文字仍是默认白色，则同步高可读深色文字
        if (requestedStyle == STYLE_FROSTED || requestedStyle == STYLE_OUTLINED) {
            boolean night = glassSurface.isNightMode();
            int defaultText = ContextCompat.getColor(getContext(),
                    requestedStyle == STYLE_OUTLINED
                            ? R.color.lg_accent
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

    private boolean isLikelyBorderless(@Nullable AttributeSet attrs, @Nullable String bgAttr) {
        if (bgAttr != null) {
            if (bgAttr.contains("selectableItemBackground") || bgAttr.contains("transparent")) {
                return true;
            }
        }
        Drawable bg = getBackground();
        if (bg instanceof ColorDrawable && Color.alpha(((ColorDrawable) bg).getColor()) == 0) {
            return true;
        }
        ColorStateList tint = getBackgroundTintList();
        if (tint != null && Color.alpha(tint.getDefaultColor()) == 0 && bgAttr == null) {
            // Material TextButton / AlertDialog buttonBarButtonStyle 默认背景透明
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

    private boolean isDarkTextBackground() {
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
