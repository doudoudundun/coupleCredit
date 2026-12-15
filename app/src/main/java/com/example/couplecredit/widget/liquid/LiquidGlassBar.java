package com.example.couplecredit.widget.liquid;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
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
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 液态玻璃底部导航栏（Liquid Glass Bottom Bar）。
 *
 * <p>实现来源：Transsion HiOS 的 {@code com.transsion.widgetsliquid.view.OsLiqBottomToolBar}
 * + {@code com.transsion.widgetslib.view.liquid.effect.OSLiquidContainer*} 逆向还原。
 * 完整参数推导见 {@code docs/liquid-bottom-nav-逆向分析.md}。
 *
 * <p>视觉由四层叠出来：
 * <ol>
 *   <li><b>阴影</b>：胶囊轮廓离屏模糊一次并缓存（dy 8dp / blur 16dp）；</li>
 *   <li><b>底衬 BC（Base Color）</b>：半透明实色，把后面内容"压"成一层雾面，按 mixLevel 分 1~4 档；</li>
 *   <li><b>超流体描边</b>：20 段 SweepGradient 环绕胶囊，四个圆角处出现高光峰值、四条边中段变暗，
 *       用 {@code BlendMode.PLUS} 叠加，这是"液态感"的唯一来源；</li>
 *   <li><b>内容层</b>：选中指示器 + 图标文字，按压时整体做弹簧缩放。</li>
 * </ol>
 *
 * <p>注意：真机上的"背景模糊"用的是系统级 backdrop（Transsion 通过反射
 * {@code View#setBackdropRenderEffectWrapper} 调内部 API）。第三方应用拿不到这个能力，
 * 所以本实现的默认路径就是原厂的 <b>BC 降级路径</b>——它与液体路径的差别只有
 * "底衬是不是真的模糊了背景"，描边、阴影、动效完全一致。
 */
public class LiquidGlassBar extends FrameLayout {

    /** 选中回调。 */
    public interface OnTabSelectedListener {
        void onTabSelected(int index);
    }

    /** 一个 tab。 */
    public static final class Item {
        final Drawable icon;
        final CharSequence label;

        public Item(Drawable icon, CharSequence label) {
            this.icon = icon;
            this.label = label;
        }
    }

    // ---- 原厂常量（来自 OsLiqBottomToolBar / OSLiquidDrawable） ----
    private static final float SPRING_STIFFNESS = 250f;
    private static final float DAMPING_PRESS = 0.99f;
    private static final float DAMPING_RELEASE = 0.4f;
    private static final float SCALE_PRESS = 1.05f;
    private static final int GAP_ROTATION_CAPSULE_H = 12;
    private static final int CURVE_POWER = 7;
    private static final int MIX_CLEAR2 = 1;
    private static final int MIX_SMALL = 2;
    private static final int MIX_MIDDLE = 3;
    private static final int MIX_BIG = 4;

    // ---- 画笔与缓存 ----
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path capsulePath = new Path();
    private final RectF capsuleRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private SweepGradient strokeShader;
    private int strokeShaderWidth = -1;
    private int strokeShaderHeight = -1;
    private int strokeShaderLevel = -1;
    private boolean strokeShaderNight = false;

    // ---- 配置 ----
    private int mixLevel = MIX_MIDDLE;
    private float cornerRadius;
    private boolean showShadow = true;
    private boolean showOutline = true;
    private int bcColorOverride = 0;
    private Boolean forceNight = null;
    private int selectedColor;
    private int unselectedColor;
    private int indicatorColor;

    private final float barHeight;
    private final float barMaxWidth;
    private final float rowPadding;
    private final float strokeWidth;
    private final float shadowDy;
    private final float shadowRadius;
    private final float indicatorInset;
    private final float indicatorRadius;

    // ---- 内容 ----
    private final LinearLayout itemRow;
    private final View indicator;
    private final List<Item> items = new ArrayList<>();
    private final List<LinearLayout> itemViews = new ArrayList<>();
    private int selectedIndex = 0;
    private OnTabSelectedListener listener;

    // ---- 弹簧 ----
    private final Spring scaleSpring = new Spring(1f);
    private final Spring indicatorSpring = new Spring(0f);

    private float indicatorX;

    public LiquidGlassBar(@NonNull Context context) {
        this(context, null);
    }

    public LiquidGlassBar(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidGlassBar(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);

        barHeight = getResources().getDimension(R.dimen.lg_bar_height);
        barMaxWidth = getResources().getDimension(R.dimen.lg_bar_max_width);
        rowPadding = getResources().getDimension(R.dimen.lg_bar_padding);
        strokeWidth = getResources().getDimension(R.dimen.lg_stroke_width);
        shadowDy = getResources().getDimension(R.dimen.lg_shadow_dy);
        shadowRadius = getResources().getDimension(R.dimen.lg_shadow_radius);
        indicatorInset = getResources().getDimension(R.dimen.lg_indicator_inset);
        indicatorRadius = getResources().getDimension(R.dimen.lg_indicator_radius);

        float defRadius = getResources().getDimension(R.dimen.lg_bar_radius);
        cornerRadius = defRadius;

        selectedColor = ContextCompat.getColor(context, R.color.brand_green);
        unselectedColor = ContextCompat.getColor(context, R.color.text_secondary);
        indicatorColor = resolveIndicatorColor();

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidGlassBar);
            mixLevel = a.getInt(R.styleable.LiquidGlassBar_lgMixLevel, mixLevel);
            cornerRadius = a.getDimension(R.styleable.LiquidGlassBar_lgCornerRadius, cornerRadius);
            showShadow = a.getBoolean(R.styleable.LiquidGlassBar_lgShowShadow, showShadow);
            showOutline = a.getBoolean(R.styleable.LiquidGlassBar_lgShowOutline, showOutline);
            bcColorOverride = a.getColor(R.styleable.LiquidGlassBar_lgBcColor, 0);
            selectedColor = a.getColor(R.styleable.LiquidGlassBar_lgSelectedColor, selectedColor);
            unselectedColor = a.getColor(R.styleable.LiquidGlassBar_lgUnselectedColor, unselectedColor);
            indicatorColor = a.getColor(R.styleable.LiquidGlassBar_lgIndicatorColor, indicatorColor);
            a.recycle();
        }

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setDither(true);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(strokeWidth);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            strokePaint.setBlendMode(android.graphics.BlendMode.PLUS);
        } else {
            strokePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        }

        indicatorPaint.setStyle(Paint.Style.FILL);
        indicatorPaint.setColor(indicatorColor);

        itemRow = new LinearLayout(context);
        itemRow.setOrientation(LinearLayout.HORIZONTAL);
        itemRow.setGravity(Gravity.CENTER);
        itemRow.setPadding((int) rowPadding, 0, (int) rowPadding, 0);
        itemRow.setClipChildren(false);
        addView(itemRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        indicator = new View(context);
        indicator.setBackground(null);
        LayoutParams lp = new LayoutParams(0, 0);
        lp.gravity = Gravity.START | Gravity.TOP;
        addView(indicator, 0, lp);
        indicator.setVisibility(GONE);

        scaleSpring.setListener(new Spring.Listener() {
            @Override
            public void onUpdate(float value) {
                setScaleX(value);
                setScaleY(value);
            }
        });
        indicatorSpring.setListener(new Spring.Listener() {
            @Override
            public void onUpdate(float value) {
                indicatorX = value;
                layoutIndicator();
            }
        });

        // 阴影交给系统 elevation 绘制（等价于原厂 OSLiquidSystemShadow 的 useSystemShadow 分支）
        setClipToOutline(false);
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float r = Math.min(cornerRadius,
                        Math.min(view.getWidth(), view.getHeight()) / 2f);
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        applyShadow();
    }

    private void applyShadow() {
        setElevation(showShadow ? shadowDy : 0f);
        invalidateOutline();
    }

    // ======================================================================
    // 对外 API
    // ======================================================================

    public void setOnTabSelectedListener(OnTabSelectedListener l) {
        this.listener = l;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setItems(@NonNull List<Item> newItems) {
        items.clear();
        items.addAll(newItems);
        itemRow.removeAllViews();
        itemViews.clear();

        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            LinearLayout itemView = buildItemView(items.get(i));
            itemView.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (selectedIndex != index) {
                        select(index, true);
                        if (listener != null) listener.onTabSelected(index);
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            itemRow.addView(itemView, lp);
            itemViews.add(itemView);
        }

        if (selectedIndex >= items.size()) selectedIndex = 0;
        indicator.setVisibility(items.isEmpty() ? GONE : VISIBLE);
        requestLayout();
        invalidateAll();
    }

    /** 选中某个 tab，不触发回调。 */
    public void setSelectedIndex(int index) {
        select(index, false);
    }

    /** 切换 mixLevel（1~4），对应原厂 4 档底衬。 */
    public void setMixLevel(int level) {
        if (mixLevel == level) return;
        mixLevel = level;
        strokeShader = null;
        invalidateAll();
    }

    public int getMixLevel() {
        return mixLevel;
    }

    /** 覆盖底衬色；传 0 恢复按 mixLevel 自动取色。 */
    public void setBcColorOverride(int color) {
        bcColorOverride = color;
        invalidate();
    }

    /** 关掉描边即可得到"纯色底衬"的最简 BC 形态，方便对比。 */
    public void setShowOutline(boolean show) {
        showOutline = show;
        invalidate();
    }

    public void setShowShadow(boolean show) {
        showShadow = show;
        applyShadow();
        invalidate();
    }

    /** 夜间模式切换后调用，重新取色。 */
    public void refreshPalette() {
        indicatorColor = resolveIndicatorColor();
        indicatorPaint.setColor(indicatorColor);
        strokeShader = null;
        invalidateAll();
    }

    // ======================================================================
    // 测量 / 布局
    // ======================================================================

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desired = (int) (Math.max(1, items.size()) * getResources().getDisplayMetrics().density * 64
                + rowPadding * 2);
        desired = (int) Math.min(desired, barMaxWidth);
        int width = resolveSize(desired, widthMeasureSpec);
        int height = resolveSize((int) barHeight, heightMeasureSpec);
        setMeasuredDimension(width, height);
        int childH = (int) (height - 2 * (strokeWidth + 1));
        int childW = (int) (width - 2 * (strokeWidth + 1));
        itemRow.measure(
                MeasureSpec.makeMeasureSpec(childW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(childH, MeasureSpec.EXACTLY));
        indicator.measure(
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left;
        int h = bottom - top;
        float inset = strokeWidth + 1;

        itemRow.layout((int) inset, (int) inset, (int) (w - inset), (int) (h - inset));

        if (items.isEmpty()) {
            indicator.layout(0, 0, 0, 0);
            return;
        }
        if (indicatorSpring.isIdle() && changed) {
            indicatorX = itemCenterX(selectedIndex);
            indicatorSpring.snapTo(indicatorX);
        }
        layoutIndicator();
    }

    private void layoutIndicator() {
        if (items.isEmpty()) return;
        int idx = Math.max(0, Math.min(selectedIndex, items.size() - 1));
        float itemW = itemWidth();
        float iw = Math.max(0, itemW - 2 * indicatorInset);
        float ih = Math.max(0, getHeight() - 2 * strokeWidth - 2 * indicatorInset - 4);
        int x = (int) (indicatorX - iw / 2f);
        int y = (int) ((getHeight() - ih) / 2f);
        indicator.layout(x, y, (int) (x + iw), (int) (y + ih));
        indicator.setTranslationY(0);
        if (indicator.getBackground() == null) {
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            bg.setCornerRadius(indicatorRadius);
            bg.setColor(indicatorColor);
            indicator.setBackground(bg);
        }
    }

    private float itemWidth() {
        if (items.isEmpty()) return 0;
        return (getWidth() - 2 * (strokeWidth + 1) - 2 * rowPadding) / (float) items.size();
    }

    private float itemCenterX(int index) {
        float left = (strokeWidth + 1) + rowPadding + index * itemWidth();
        return left + itemWidth() / 2f;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w == 0 || h == 0) return;
        float inset = strokeWidth / 2f;
        capsuleRect.set(inset, inset, w - inset, h - inset);
        rebuildCapsulePath();
        strokeShader = null;
        invalidateOutline();
    }

    private void rebuildCapsulePath() {
        capsulePath.reset();
        float r = Math.min(cornerRadius, Math.min(capsuleRect.width(), capsuleRect.height()) / 2f);
        capsulePath.addRoundRect(capsuleRect, r, r, Path.Direction.CW);
    }

    // ======================================================================
    // 绘制
    // ======================================================================

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() == 0 || getHeight() == 0) return;

        // 1) 底衬（BC）—— 阴影由系统 elevation 绘制，不在这里画
        fillPaint.setColor(resolveBcColor());
        canvas.drawPath(capsulePath, fillPaint);

        // 2) 超流体描边
        if (showOutline) {
            ensureStrokeShader();
            if (strokeShader != null) {
                strokePaint.setShader(strokeShader);
                strokePaint.setAlpha(255);
                canvas.drawPath(capsulePath, strokePaint);
                strokePaint.setShader(null);
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        scaleSpring.stop();
        indicatorSpring.stop();
    }

    // ======================================================================
    // 超流体描边：20 段 SweepGradient
    //   直接对标 OSLiquidSuperfluidOutlineFactory.buildSweepStops()
    // ======================================================================

    private void ensureStrokeShader() {
        int w = getWidth();
        int h = getHeight();
        if (strokeShader != null
                && strokeShaderWidth == w
                && strokeShaderHeight == h
                && strokeShaderLevel == mixLevel
                && strokeShaderNight == isNightMode()) {
            return;
        }
        strokeShaderWidth = w;
        strokeShaderHeight = h;
        strokeShaderLevel = mixLevel;
        strokeShaderNight = isNightMode();
        strokeShader = buildSweepShader(w, h);
    }

    private SweepGradient buildSweepShader(float width, float height) {
        // ---- 峰值参数：level 3/4 最亮；夜间一律走资源默认值 ----
        float mainPeak;
        float secondaryRatio;
        float gapBrightness;
        if (isNightMode()) {
            mainPeak = 0.20f;
            secondaryRatio = 0.70f;
            gapBrightness = 0.05f;
        } else if (mixLevel == MIX_MIDDLE || mixLevel == MIX_BIG) {
            mainPeak = 1.0f;
            secondaryRatio = 0.75f;
            gapBrightness = 0.35f;
        } else if (mixLevel == MIX_SMALL) {
            mainPeak = 0.70f;
            secondaryRatio = 0.25f;
            gapBrightness = 0.80f;
        } else {
            mainPeak = 0.40f;
            secondaryRatio = 0.25f;
            gapBrightness = 1.0f;
        }

        float widthHalf = width * 0.5f;
        float heightHalf = height * 0.5f;

        // 四个圆角在 0~1 上的位置（屏幕坐标系，顺时针）
        double tau = 6.2831854820251465d;
        float aBottomRight = (float) (Math.atan2(heightHalf, widthHalf) / tau);
        float aBottomLeft = (float) (Math.atan2(heightHalf, -widthHalf) / tau);
        float aTopLeft = (float) ((Math.atan2(-heightHalf, -widthHalf) + tau) / tau);
        float aTopRight = (float) ((Math.atan2(-heightHalf, widthHalf) + tau) / tau);

        // 胶囊横版：gapSizeRatio = 0，几乎不留暗口
        float gapSizeRatio = 0.0f;
        float oneMinusTopRight = 1.0f - aTopRight;
        float minEdge = Math.min(
                Math.min(oneMinusTopRight, aTopRight - aTopLeft),
                Math.min(aTopLeft - aBottomLeft, aBottomLeft - aBottomRight));
        float gap = Math.max(1.0E-4f, minEdge * 0.98f * gapSizeRatio);

        int mainAlpha = Math.round(mainPeak * 255f);
        int secondAlpha = Math.round(secondaryRatio * mainAlpha);
        int gapAlpha = clamp(Math.min(Math.round(255f * gapBrightness), secondAlpha), 0, 255);

        float midFactor = 0.75f;  // gapHardness = 0
        int midMain = Math.round(mainAlpha * midFactor);
        int midSecond = Math.round(secondAlpha * midFactor);

        float e0 = aBottomRight - (((oneMinusTopRight) + aBottomRight) * 0.25f);
        float e1 = aBottomLeft - gap;
        float e2 = aBottomRight + ((e1 - aBottomRight) * 0.25f);
        float e3 = aBottomLeft + gap;
        float e4 = aTopLeft - ((aTopLeft - e3) * 0.25f);
        float e5 = aTopRight - gap;
        float e6 = aTopLeft + ((e5 - aTopLeft) * 0.25f);

        double power = CURVE_POWER;
        float powA = 1f - (float) Math.pow(1d / 3d, power);
        float powB = 1f - (float) Math.pow(2d / 3d, power);

        float segA0 = e2 + (e1 - e2) / 3f;
        float segA1 = e2 + (e1 - e2) * 2f / 3f;
        float segB0 = e3 + (e4 - e3) / 3f;
        float segB1 = e3 + (e4 - e3) * 2f / 3f;
        float segC0 = e6 + (e5 - e6) / 3f;
        float segC1 = e6 + (e5 - e6) * 2f / 3f;

        int a5 = Math.round(midSecond * powA);
        int a10 = Math.round(midMain * powB);
        int a11 = Math.round(midMain * powA);

        float tailStart = aTopRight + gap;
        float tailLen = 1f - tailStart;
        int tailAlpha = Math.round((tailLen <= 0f ? 0.5f : (tailLen / (tailLen + e0))) * midSecond);

        float[] pos = new float[]{
                0f, e0, aBottomRight, e2, segA0, segA1, e1, aBottomLeft,
                e3, segB0, segB1, e4, aTopLeft, e6, segC0, segC1, e5, aTopRight,
                tailStart, 1f
        };
        int[] alphas = new int[]{
                tailAlpha, Math.round(midSecond), secondAlpha, Math.round(midSecond),
                Math.max(a5, gapAlpha), gapAlpha, gapAlpha, gapAlpha,
                gapAlpha, Math.round(midMain * powB), Math.round(midMain * powA),
                midMain, mainAlpha, midMain,
                Math.max(a10, gapAlpha), Math.max(a11, gapAlpha), gapAlpha, gapAlpha,
                gapAlpha, tailAlpha
        };

        int base = ContextCompat.getColor(getContext(), R.color.lg_outline_base);
        int[] colors = new int[alphas.length];
        for (int i = 0; i < alphas.length; i++) {
            colors[i] = ColorUtils.setAlphaComponent(base, clamp(alphas[i], 0, 255));
        }
        pos = sanitizePositions(pos);

        SweepGradient gradient = new SweepGradient(widthHalf, heightHalf, colors, pos);
        shaderMatrix.reset();
        shaderMatrix.setRotate(GAP_ROTATION_CAPSULE_H, widthHalf, heightHalf);
        gradient.setLocalMatrix(shaderMatrix);
        return gradient;
    }

    /** SweepGradient 要求位置严格 0 → 1 单调递增，原厂算法在 gap≈0 时会产出重复值，这里做一次修正。 */
    private static float[] sanitizePositions(float[] raw) {
        float[] out = new float[raw.length];
        float prev = 0f;
        for (int i = 0; i < raw.length; i++) {
            float v = raw[i];
            if (i == 0) {
                v = 0f;
            } else if (i == raw.length - 1) {
                v = 1f;
            } else {
                if (v <= prev) v = prev + 1e-4f;
                if (v >= 1f) v = 1f - 1e-4f;
            }
            out[i] = v;
            prev = v;
        }
        return out;
    }

    // ======================================================================
    // 颜色
    // ======================================================================

    private boolean isNightMode() {
        if (forceNight != null) return forceNight;
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /** 仅用于效果预览：强制夜间/日间，传 null 恢复跟随系统。 */
    public void setForceNight(@Nullable Boolean night) {
        forceNight = night;
        refreshPalette();
    }

    @ColorInt
    private int resolveBcColor() {
        if (bcColorOverride != 0) return bcColorOverride;
        boolean night = isNightMode();
        switch (mixLevel) {
            case MIX_CLEAR2:
                return ContextCompat.getColor(getContext(),
                        night ? R.color.lg_bc_clear2_night : R.color.lg_bc_clear2_light);
            case MIX_SMALL:
                return ContextCompat.getColor(getContext(),
                        night ? R.color.lg_bc_small_night : R.color.lg_bc_small_light);
            case MIX_BIG:
                return ContextCompat.getColor(getContext(),
                        night ? R.color.lg_bc_big_night : R.color.lg_bc_big_light);
            case MIX_MIDDLE:
            default:
                return ContextCompat.getColor(getContext(),
                        night ? R.color.lg_bc_middle_night : R.color.lg_bc_middle_light);
        }
    }

    @ColorInt
    private int resolveIndicatorColor() {
        return ContextCompat.getColor(getContext(),
                isNightMode() ? R.color.lg_indicator_night : R.color.lg_indicator_light);
    }

    @ColorInt
    private int resolveShadowColor() {
        return ContextCompat.getColor(getContext(),
                isNightMode() ? R.color.lg_shadow_night : R.color.lg_shadow_light);
    }

    // ======================================================================
    // 条目 / 选中 / 按压
    // ======================================================================

    private LinearLayout buildItemView(Item item) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        box.setClickable(true);
        box.setFocusable(true);

        float iconSize = getResources().getDimension(R.dimen.lg_item_icon_size);
        float padTop = getResources().getDimension(R.dimen.lg_item_padding_top);

        ImageView icon = new ImageView(getContext());
        icon.setImageDrawable(item.icon);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams((int) iconSize, (int) iconSize);
        iconLp.topMargin = (int) padTop;
        box.addView(icon, iconLp);

        TextView label = new TextView(getContext());
        label.setText(item.label);
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.lg_item_text_size));
        label.setTypeface(Typeface.DEFAULT);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setIncludeFontPadding(false);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.topMargin = (int) (getResources().getDisplayMetrics().density * 2);
        box.addView(label, textLp);

        box.setTag(new Holder(icon, label));
        return box;
    }

    private static final class Holder {
        final ImageView icon;
        final TextView label;

        Holder(ImageView icon, TextView label) {
            this.icon = icon;
            this.label = label;
        }
    }

    private void select(int index, boolean animate) {
        if (items.isEmpty()) return;
        index = Math.max(0, Math.min(index, items.size() - 1));
        selectedIndex = index;
        applyItemColors();
        if (animate) {
            indicatorSpring.animateTo(itemCenterX(index), SPRING_STIFFNESS, DAMPING_RELEASE);
            bouncePress();
        } else {
            indicatorX = itemCenterX(index);
            indicatorSpring.snapTo(indicatorX);
            layoutIndicator();
        }
    }

    private void applyItemColors() {
        for (int i = 0; i < itemViews.size(); i++) {
            LinearLayout box = itemViews.get(i);
            Object tag = box.getTag();
            if (!(tag instanceof Holder)) continue;
            Holder h = (Holder) tag;
            boolean sel = i == selectedIndex;
            int color = sel ? selectedColor : unselectedColor;
            h.label.setTextColor(color);
            h.icon.setColorFilter(color);
            h.label.setAlpha(sel ? 1f : 0.9f);
        }
    }

    /** 按压与回弹：按下 1.05 近乎临界阻尼，松开 0.4 欠阻尼带一次回弹。 */
    private void bouncePress() {
        scaleSpring.animateTo(SCALE_PRESS, SPRING_STIFFNESS, DAMPING_PRESS);
        postDelayed(new Runnable() {
            @Override
            public void run() {
                scaleSpring.animateTo(1f, SPRING_STIFFNESS, DAMPING_RELEASE);
            }
        }, 110);
    }

    private void invalidateAll() {
        applyItemColors();
        if (!items.isEmpty()) {
            indicatorX = itemCenterX(selectedIndex);
            indicatorSpring.snapTo(indicatorX);
        }
        invalidate();
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    // ======================================================================
    // 极简弹簧（对标 androidx.dynamicanimation 的 SpringAnimation）
    // ======================================================================

    static final class Spring {
        interface Listener {
            void onUpdate(float value);
        }

        private float value;
        private float velocity;
        private float target;
        private float stiffness = SPRING_STIFFNESS;
        private float damping = DAMPING_RELEASE;
        private Listener listener;
        private ValueAnimator animator;

        Spring(float initial) {
            this.value = initial;
            this.target = initial;
        }

        void setListener(Listener l) {
            this.listener = l;
        }

        boolean isIdle() {
            return animator == null || !animator.isRunning();
        }

        void snapTo(float v) {
            stop();
            value = v;
            target = v;
            velocity = 0f;
            notifyUpdate();
        }

        void stop() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        void animateTo(float newTarget, float k, float zeta) {
            stop();
            this.target = newTarget;
            this.stiffness = k;
            this.damping = zeta;
            final float startVelocity = velocity;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(1400);
            final long startTime = System.nanoTime();
            final float[] state = {value, startVelocity};
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                long last = -1;

                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    long now = System.nanoTime();
                    if (last < 0) last = now;
                    float dt = Math.min((now - last) / 1e9f, 0.032f);
                    last = now;
                    int steps = Math.max(1, (int) (dt / 0.004f));
                    float h = dt / steps;
                    float c = (float) (2 * damping * Math.sqrt(stiffness));
                    for (int i = 0; i < steps; i++) {
                        float accel = -stiffness * (state[0] - target) - c * state[1];
                        state[1] += accel * h;
                        state[0] += state[1] * h;
                    }
                    value = state[0];
                    velocity = state[1];
                    notifyUpdate();
                    if (Math.abs(value - target) < 0.0005f && Math.abs(velocity) < 0.005f) {
                        value = target;
                        velocity = 0f;
                        notifyUpdate();
                        animation.cancel();
                    }
                }
            });
            animator.start();
        }

        private void notifyUpdate() {
            if (listener != null) listener.onUpdate(value);
        }
    }
}
