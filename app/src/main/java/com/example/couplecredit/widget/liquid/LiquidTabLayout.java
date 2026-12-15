package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;
import com.google.android.material.tabs.TabLayout;

/**
 * Apple Liquid Glass 风格 {@link TabLayout} 升级实现。
 *
 * <p>保持 {@code instanceof TabLayout} 与原有 API 100% 兼容（便于全局通过
 * {@link LiquidViewInflater} 无缝接管现有 {@code <TabLayout>}，不破坏外部测试与调用方），
 * 同时将扁平轨道与硬指示条升级为：
 * <ul>
 *   <li>磨砂玻璃胶囊底轨 + 悬浮液态玻璃滑动指示胶囊；</li>
 *   <li>滑块弹簧（{@code ω=14, ζ=0.72}）+ 速度横向拉伸（{@code <= 1.12}）+ 到位非对称液体微晃；</li>
 *   <li>自动根据选中文字亮度适配玻璃白胶囊或品牌绿着色玻璃胶囊，避免浅字配浅底对比度不足。</li>
 * </ul>
 */
public class LiquidTabLayout extends TabLayout {

    private final LiquidGlassSurface trackSurface;
    private final LiquidGlassSurface indicatorSurface;

    private final SpringValue slideSpring = new SpringValue(0f);
    private final SpringValue wobbleXSpring = new SpringValue(1f);
    private final SpringValue wobbleYSpring = new SpringValue(1f);

    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF shadowRect = new RectF();

    private final float density;
    private final float insetPx;
    private boolean initializedPosition;
    private boolean settleWobblePending;
    private int targetPosition = 0;

    public LiquidTabLayout(@NonNull Context context) {
        this(context, null);
    }

    public LiquidTabLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.tabStyle);
    }

    public LiquidTabLayout(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        insetPx = context.getResources().getDimension(R.dimen.lg_segmented_inset);

        trackSurface = new LiquidGlassSurface(context);
        trackSurface.setStyle(LiquidGlassSurface.STYLE_TRACK);

        indicatorSurface = new LiquidGlassSurface(context);
        int accentColor = ContextCompat.getColor(context, R.color.lg_accent);
        int indicatorMode = -1;

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidTabLayout, defStyleAttr, 0);
            accentColor = a.getColor(R.styleable.LiquidTabLayout_lgAccentColor, accentColor);
            if (a.hasValue(R.styleable.LiquidTabLayout_lgIndicatorMode)) {
                indicatorMode = a.getInt(R.styleable.LiquidTabLayout_lgIndicatorMode,
                        LiquidSegmentedControl.INDICATOR_GLASS);
            }
            a.recycle();
        }

        // 若未显式指定模式，根据选中态文字亮度智能选择：白字配品牌绿着色玻璃，深/彩字配磨砂白玻璃
        if (indicatorMode < 0) {
            indicatorMode = isSelectedTextLight()
                    ? LiquidSegmentedControl.INDICATOR_ACCENT
                    : LiquidSegmentedControl.INDICATOR_GLASS;
        }
        indicatorSurface.setAccentColor(accentColor);
        indicatorSurface.setStyle(indicatorMode == LiquidSegmentedControl.INDICATOR_ACCENT
                ? LiquidGlassSurface.STYLE_ACCENT
                : LiquidGlassSurface.STYLE_INDICATOR);

        // 接管绘制，关闭 Material 默认实心底与线性指示条
        setWillNotDraw(false);
        setBackground(null);
        setSelectedTabIndicatorColor(Color.TRANSPARENT);
        setSelectedTabIndicatorHeight(0);
        setSelectedTabIndicator(new ColorDrawable(Color.TRANSPARENT));
        setTabRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));

        shadowPaint.setStyle(Paint.Style.FILL);
        LiquidGlassSurface.configurePillOutlineAndShadow(this,
                context.getResources().getDimension(R.dimen.lg_elevation_pressed));

        slideSpring.setListener(value -> {
            if (settleWobblePending && Math.abs(value - targetPosition) < 0.045f
                    && Math.abs(slideSpring.getVelocity()) < 1.2f) {
                settleWobblePending = false;
                wobbleXSpring.setVelocity(LiquidMotion.SETTLE_WOBBLE_VX);
                wobbleYSpring.setVelocity(LiquidMotion.SETTLE_WOBBLE_VY);
                wobbleXSpring.animateTo(1f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
                wobbleYSpring.animateTo(1f, LiquidMotion.WOBBLE_Y_STIFFNESS, LiquidMotion.WOBBLE_Y_DAMPING);
            }
            invalidate();
        });
        wobbleXSpring.setListener(v -> invalidate());
        wobbleYSpring.setListener(v -> invalidate());

        addOnTabSelectedListener(new OnTabSelectedListener() {
            @Override
            public void onTabSelected(Tab tab) {
                animateToTab(tab.getPosition());
            }

            @Override
            public void onTabUnselected(Tab tab) {
            }

            @Override
            public void onTabReselected(Tab tab) {
            }
        });
    }

    private boolean isSelectedTextLight() {
        ColorStateList colors = getTabTextColors();
        if (colors == null) {
            return false;
        }
        int selectedColor = colors.getColorForState(new int[]{android.R.attr.state_selected},
                colors.getDefaultColor());
        return ColorUtils.calculateLuminance(selectedColor) > 0.75;
    }

    private boolean isNightMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private void animateToTab(int position) {
        if (position < 0) {
            return;
        }
        targetPosition = position;
        if (!initializedPosition || getWidth() <= 0) {
            initializedPosition = true;
            slideSpring.snapTo(position);
            invalidate();
        } else {
            settleWobblePending = true;
            slideSpring.animateTo(position, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
        }
    }

    public void setLiquidAccentColor(@ColorInt int color) {
        indicatorSurface.setAccentColor(color);
        invalidate();
    }

    public void setLiquidIndicatorMode(int mode) {
        indicatorSurface.setStyle(mode == LiquidSegmentedControl.INDICATOR_ACCENT
                ? LiquidGlassSurface.STYLE_ACCENT
                : LiquidGlassSurface.STYLE_INDICATOR);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        invalidateOutline();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.onDraw(canvas);
            return;
        }

        // 1. 磨砂玻璃胶囊底轨
        trackRect.set(0f, 0f, w, h);
        float trackRadius = Math.min(w, h) * 0.5f;
        trackSurface.draw(canvas, trackRect, trackRadius, 0f);

        // 2. 液态玻璃滑动指示胶囊（画在子 Tab 文案下方）
        int count = getTabCount();
        if (count > 0) {
            if (!initializedPosition) {
                int sel = Math.max(0, getSelectedTabPosition());
                targetPosition = sel;
                slideSpring.snapTo(sel);
                initializedPosition = true;
            }
            float pos = LiquidMotion.clamp(slideSpring.get(), 0f, Math.max(0, count - 1));
            float innerLeft = insetPx;
            float innerTop = insetPx;
            float innerWidth = Math.max(1f, w - insetPx * 2f);
            float innerHeight = Math.max(1f, h - insetPx * 2f);

            float pillLeft;
            float pillWidth;
            ViewGroup strip = getChildCount() > 0 && getChildAt(0) instanceof ViewGroup
                    ? (ViewGroup) getChildAt(0) : null;
            if (strip != null && strip.getChildCount() == count) {
                int floor = Math.max(0, Math.min(count - 1, (int) Math.floor(pos)));
                int ceil = Math.max(0, Math.min(count - 1, (int) Math.ceil(pos)));
                float frac = pos - floor;
                View a = strip.getChildAt(floor);
                View b = strip.getChildAt(ceil);
                float leftA = strip.getLeft() + a.getLeft() - getScrollX() + insetPx;
                float rightA = strip.getLeft() + a.getRight() - getScrollX() - insetPx;
                float leftB = strip.getLeft() + b.getLeft() - getScrollX() + insetPx;
                float rightB = strip.getLeft() + b.getRight() - getScrollX() - insetPx;
                pillLeft = leftA + (leftB - leftA) * frac;
                float pillRight = rightA + (rightB - rightA) * frac;
                pillWidth = Math.max(1f, pillRight - pillLeft);
            } else {
                float segW = innerWidth / count;
                pillLeft = innerLeft + pos * segW;
                pillWidth = segW;
            }

            float stretchX = LiquidMotion.computeSlideStretch(slideSpring.getVelocity(), 0.018f);
            float squashY = LiquidMotion.computeAreaPreservingScaleY(stretchX);
            float cx = pillLeft + pillWidth * 0.5f;
            float cy = innerTop + innerHeight * 0.5f;
            float finalW = pillWidth * stretchX * wobbleXSpring.get();
            float finalH = innerHeight * squashY * wobbleYSpring.get();

            pillRect.set(cx - finalW * 0.5f, cy - finalH * 0.5f,
                    cx + finalW * 0.5f, cy + finalH * 0.5f);
            float pillRadius = Math.min(pillRect.width(), pillRect.height()) * 0.5f;

            boolean night = isNightMode();
            shadowRect.set(pillRect.left, pillRect.top + 1.2f * density,
                    pillRect.right, pillRect.bottom + 2.8f * density);
            shadowPaint.setColor(Color.argb(night ? 40 : 16, 0, 0, 0));
            canvas.drawRoundRect(shadowRect, pillRadius, pillRadius, shadowPaint);

            float motion = LiquidMotion.computeMotionIntensity(stretchX, 0f);
            indicatorSurface.draw(canvas, pillRect, pillRadius, motion);
        }

        super.onDraw(canvas);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        slideSpring.stop();
        wobbleXSpring.stop();
        wobbleYSpring.stop();
    }
}
