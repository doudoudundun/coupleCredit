package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 圆形/胶囊悬浮图标按钮（全局自动替换 {@code <ImageButton>}）。
 *
 * <p>智能适配全应用 56+ 处返回、刷新、关闭、切换、删除、发送等图标按钮：
 * <ul>
 *   <li>在浅色界面上默认呈现清透水晶磨砂圆囊 + 135° 双重菲涅尔高光环 + 柔和悬浮阴影；</li>
 *   <li>在彩色/深色顶栏上（检测到纯白图标着色 {@code app:tint="@color/white"}）自动呈现半透明白雾玻璃圆囊；</li>
 *   <li>全系标配弹簧按压（ω=16, ζ=0.60）、触点辐射光斑与非对称双轴水滴回弹。</li>
 * </ul>
 */
public class LiquidImageButton extends AppCompatImageButton {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private final LiquidGlassSurface glassSurface;
    private final LiquidBackdropHelper backdropHelper;
    private final LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();

    private boolean glassEnabled = true;
    private boolean renderFullGlass = true;
    private int requestedStyle = LiquidButton.STYLE_AUTO;

    public LiquidImageButton(@NonNull Context context) {
        this(context, null);
    }

    public LiquidImageButton(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, androidx.appcompat.R.attr.imageButtonStyle);
    }

    public LiquidImageButton(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);
        backdropHelper = new LiquidBackdropHelper(this);
        pressHelper = new LiquidPressHelper(this);
        pressHelper.setOnVisualStateChangedListener(this::invalidate);

        int accentOverride = 0;
        boolean liveBlur = false;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidImageButton, defStyleAttr, 0);
            requestedStyle = a.getInt(R.styleable.LiquidImageButton_lgGlassStyle, LiquidButton.STYLE_AUTO);
            glassEnabled = a.getBoolean(R.styleable.LiquidImageButton_lgGlassEnabled, true);
            accentOverride = a.getColor(R.styleable.LiquidImageButton_lgAccentColor, 0);
            liveBlur = a.getBoolean(R.styleable.LiquidImageButton_lgLiveBlur, false);
            a.recycle();
        }
        if (accentOverride != 0) {
            glassSurface.setAccentColor(accentOverride);
        }

        configureAppearance(attrs);
        backdropHelper.setEnabled(liveBlur);
    }

    private void configureAppearance(@Nullable AttributeSet attrs) {
        setStateListAnimator(null);
        if (!glassEnabled) {
            renderFullGlass = false;
            pressHelper.setDriveElevation(false);
            return;
        }

        String bgAttr = attrs != null ? attrs.getAttributeValue(ANDROID_NS, "background") : null;
        boolean hasCustomDrawableBg = bgAttr != null
                && !bgAttr.contains("selectableItemBackground")
                && !bgAttr.contains("transparent")
                && !bgAttr.equals("@null");

        if (requestedStyle == LiquidButton.STYLE_ACCENT) {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_ACCENT);
            renderFullGlass = true;
        } else if (requestedStyle == LiquidButton.STYLE_FROSTED) {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_FROSTED);
            renderFullGlass = true;
        } else if (requestedStyle == LiquidButton.STYLE_OUTLINED) {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_OUTLINED);
            renderFullGlass = true;
        } else if (hasCustomDrawableBg) {
            // 已有定制圆/色底背景（如发送绿底、删除红底等），保留原色语义叠加玻璃光层与弹簧
            renderFullGlass = false;
            pressHelper.setDriveElevation(false);
            pressHelper.setPressedScale(0.92f);
            return;
        } else {
            // 默认无底/波纹图标按钮：保持通透无框（避免全应用被套满大灰圈），保留丝滑弹簧按压与轻柔触点微光
            renderFullGlass = false;
            pressHelper.setDriveElevation(false);
            pressHelper.setPressedScale(0.88f);
            return;
        }

        if (renderFullGlass) {
            setBackgroundColor(Color.TRANSPARENT);
            float restElev = getResources().getDimension(R.dimen.lg_elevation_card);
            float pressedElev = getResources().getDimension(R.dimen.lg_elevation_card_pressed);
            LiquidGlassSurface.configurePillOutlineAndShadow(this, restElev);
            pressHelper.setDriveElevation(true);
            pressHelper.setElevationRange(restElev, pressedElev);
            pressHelper.setPressedScale(0.92f);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        backdropHelper.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        backdropHelper.onDetachedFromWindow();
        pressHelper.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (renderFullGlass) {
            invalidateOutline();
        }
        backdropHelper.markDirty();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        pressHelper.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    @Override
    public void draw(Canvas canvas) {
        if (LiquidBackdropHelper.shouldSkipForCapture(this)) {
            return;
        }
        super.draw(canvas);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.onDraw(canvas);
            return;
        }
        float inset = Math.min(w, h) >= 34f * getResources().getDisplayMetrics().density ? 1f : 0.5f;
        drawBounds.set(inset, inset, w - inset, h - inset);
        float radius = Math.min(drawBounds.width(), drawBounds.height()) * 0.5f;
        float motion = LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress());

        if (renderFullGlass) {
            boolean hasLiveBackdrop = backdropHelper.drawBackdrop(canvas, drawBounds, radius, motion);
            glassSurface.setBackdropActive(hasLiveBackdrop);
            glassSurface.draw(canvas, drawBounds, radius, motion);
            pressHelper.drawTouchSheen(canvas, drawBounds, radius);
            super.onDraw(canvas);
        } else {
            super.onDraw(canvas);
        }
    }
}
