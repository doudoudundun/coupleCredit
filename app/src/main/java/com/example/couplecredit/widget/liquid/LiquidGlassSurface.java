package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 光学材质绘制器（零 {@code onDraw} 分配）。
 *
 * <p>集中封装液态玻璃悬浮控件的光学层次：
 * <ol>
 *   <li>半透明玻璃基底或品牌绿着色玻璃基底（带 135° 左上向右下柔和明暗梯度）；</li>
 *   <li>环境高光漫射（主光源 135°，反射强度 ≤ 0.25）；</li>
 *   <li>仅在形变/滑动瞬间微弱可见的边缘 RGB 色散（红 1.12 / 蓝 0.88，严禁霓虹彩虹边）；</li>
 *   <li>1dp 双重菲涅尔内高光描边（左上角最亮 rgba(255,255,255,0.85)，右下角次级回弹高光）；</li>
 *   <li>极细外轮廓界线（确保浅色玻璃在 #FFFFFF 纯白画布上依然清晰可辨）。</li>
 * </ol>
 */
public final class LiquidGlassSurface {

    public static final int STYLE_FROSTED = 0;
    public static final int STYLE_ACCENT = 1;
    public static final int STYLE_TRACK = 2;
    public static final int STYLE_INDICATOR = 3;
    public static final int STYLE_OUTLINED = 4;

    private final Context context;
    private final float density;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dispersionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path clipPath = new Path();
    private final RectF workRect = new RectF();
    private final RectF rimRect = new RectF();
    private final RectF dispersionRect = new RectF();

    private int style = STYLE_FROSTED;
    @ColorInt
    private int accentColor;
    @ColorInt
    private int customBaseColor = 0;
    private float rimStrokePx;
    private float hairlineStrokePx;

    // Shader 缓存键
    private float cachedL = Float.NaN;
    private float cachedT = Float.NaN;
    private float cachedR = Float.NaN;
    private float cachedB = Float.NaN;
    private int cachedStyle = -1;
    private int cachedAccent = 0;
    private int cachedCustomBase = 0;
    private boolean cachedNight = false;

    private LinearGradient fillShader;
    private LinearGradient sheenShader;
    private LinearGradient rimShader;
    private LinearGradient trackInnerShadowShader;

    public LiquidGlassSurface(@NonNull Context context) {
        this.context = context.getApplicationContext();
        this.density = context.getResources().getDisplayMetrics().density;
        this.accentColor = ContextCompat.getColor(context, R.color.lg_accent);
        this.rimStrokePx = Math.max(1f, context.getResources().getDimension(R.dimen.lg_rim_stroke_width));
        this.hairlineStrokePx = Math.max(0.75f, 0.6f * density);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setDither(true);

        sheenPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setDither(true);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(rimStrokePx);
        rimPaint.setStrokeJoin(Paint.Join.ROUND);

        hairlinePaint.setStyle(Paint.Style.STROKE);
        hairlinePaint.setStrokeWidth(hairlineStrokePx);

        dispersionPaint.setStyle(Paint.Style.STROKE);
        dispersionPaint.setStrokeWidth(Math.max(1f, 0.85f * density));

        innerShadowPaint.setStyle(Paint.Style.FILL);
    }

    public void setStyle(int style) {
        if (this.style != style) {
            this.style = style;
            invalidateShaders();
        }
    }

    public int getStyle() {
        return style;
    }

    public void setAccentColor(@ColorInt int accentColor) {
        if (this.accentColor != accentColor) {
            this.accentColor = accentColor;
            invalidateShaders();
        }
    }

    @ColorInt
    public int getAccentColor() {
        return accentColor;
    }

    /** 覆盖基础填充色（传 0 恢复按 style 解析）。 */
    public void setCustomBaseColor(@ColorInt int baseColor) {
        if (this.customBaseColor != baseColor) {
            this.customBaseColor = baseColor;
            invalidateShaders();
        }
    }

    public void setRimStrokePx(float strokePx) {
        this.rimStrokePx = Math.max(1f, strokePx);
        rimPaint.setStrokeWidth(this.rimStrokePx);
    }

    public void invalidateShaders() {
        cachedStyle = -1;
    }

    public boolean isNightMode() {
        int mode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * 在给定矩形区域绘制完整液态玻璃胶囊/圆角表面。
     *
     * @param canvas          目标画布
     * @param bounds          绘制区域
     * @param cornerRadius    圆角半径（传入 {@code >= min(w,h)/2} 即完全胶囊）
     * @param motionIntensity 运动/形变强度 {@code [0, 1]}，用于仅在动态瞬间激活微弱边缘色散与高光增强
     */
    public void draw(@NonNull Canvas canvas, @NonNull RectF bounds, float cornerRadius, float motionIntensity) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        boolean night = isNightMode();
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        ensureShaders(bounds, night);

        // 1. 基底玻璃填充
        fillPaint.setShader(fillShader);
        canvas.drawRoundRect(bounds, r, r, fillPaint);
        fillPaint.setShader(null);

        // 2. 轨道顶部极淡内凹阴影，强化悬浮胶囊的层次
        if (style == STYLE_TRACK && trackInnerShadowShader != null) {
            innerShadowPaint.setShader(trackInnerShadowShader);
            canvas.drawRoundRect(bounds, r, r, innerShadowPaint);
            innerShadowPaint.setShader(null);
        }

        // 3. 135° 环境漫射与顶部玻璃液面光泽
        if (sheenShader != null && style != STYLE_TRACK) {
            sheenPaint.setShader(sheenShader);
            int baseAlpha = (style == STYLE_ACCENT) ? 255 : 220;
            int boosted = Math.min(255, Math.round(baseAlpha + motionIntensity * 35f));
            sheenPaint.setAlpha(boosted);
            canvas.drawRoundRect(bounds, r, r, sheenPaint);
            sheenPaint.setShader(null);
        }

        // 4. 仅在运动/形变瞬间可见的边缘微色散（R 1.12 / B 0.88），克制无彩虹边
        float clampedMotion = LiquidMotion.clamp(motionIntensity, 0f, 1f);
        if (clampedMotion > 0.02f && style != STYLE_TRACK) {
            drawMicroChromaticAberration(canvas, bounds, r, clampedMotion, night);
        }

        // 5. 135° 双重菲涅尔内高光描边
        float rimInset = rimStrokePx * 0.5f + hairlineStrokePx * 0.35f;
        rimRect.set(bounds.left + rimInset, bounds.top + rimInset,
                bounds.right - rimInset, bounds.bottom - rimInset);
        float rimR = Math.max(0f, r - rimInset);
        if (rimRect.width() > 0f && rimRect.height() > 0f && rimShader != null) {
            rimPaint.setShader(rimShader);
            rimPaint.setAlpha(Math.min(255, Math.round(235 + clampedMotion * 20f)));
            canvas.drawRoundRect(rimRect, rimR, rimR, rimPaint);
            rimPaint.setShader(null);
        }

        // 6. 极细外轮廓线（保证亮色玻璃在纯白画布上边界锐利干净）
        drawOuterHairline(canvas, bounds, r, night);
    }

    /**
     * 仅为已有自定义背景的悬浮控件叠加 135° 菲涅尔内高光与微弱玻璃顶光，不覆盖底层颜色。
     */
    public void drawGlassOverlay(@NonNull Canvas canvas, @NonNull RectF bounds, float cornerRadius,
                                 float motionIntensity, boolean darkSurface) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        boolean night = isNightMode();
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        int overlayStyle = darkSurface ? STYLE_ACCENT : STYLE_FROSTED;
        if (this.style != overlayStyle) {
            this.style = overlayStyle;
            invalidateShaders();
        }
        ensureShaders(bounds, night);

        if (sheenShader != null) {
            sheenPaint.setShader(sheenShader);
            sheenPaint.setAlpha(darkSurface ? 195 : 150);
            canvas.drawRoundRect(bounds, r, r, sheenPaint);
            sheenPaint.setShader(null);
        }

        float clampedMotion = LiquidMotion.clamp(motionIntensity, 0f, 1f);
        if (clampedMotion > 0.02f) {
            drawMicroChromaticAberration(canvas, bounds, r, clampedMotion, night);
        }

        float rimInset = rimStrokePx * 0.5f;
        rimRect.set(bounds.left + rimInset, bounds.top + rimInset,
                bounds.right - rimInset, bounds.bottom - rimInset);
        float rimR = Math.max(0f, r - rimInset);
        if (rimRect.width() > 0f && rimRect.height() > 0f && rimShader != null) {
            rimPaint.setShader(rimShader);
            rimPaint.setAlpha(darkSurface ? 225 : 240);
            canvas.drawRoundRect(rimRect, rimR, rimR, rimPaint);
            rimPaint.setShader(null);
        }

        if (!darkSurface) {
            drawOuterHairline(canvas, bounds, r, night);
        }
    }

    private void drawMicroChromaticAberration(@NonNull Canvas canvas, @NonNull RectF bounds,
                                              float r, float motionIntensity, boolean night) {
        float maxShift = 0.75f * density * motionIntensity;
        // 依据规范 IOR: R 1.12 (+0.12), B 0.88 (-0.12)，保持极低透明度
        float shiftR = maxShift * (LiquidMotion.IOR_RED - LiquidMotion.IOR_GREEN) / 0.12f;
        float shiftB = maxShift * (LiquidMotion.IOR_GREEN - LiquidMotion.IOR_BLUE) / 0.12f;
        int alpha = Math.round((night ? 26f : 22f) * motionIntensity);
        if (alpha <= 1) {
            return;
        }

        clipPath.reset();
        clipPath.addRoundRect(bounds, r, r, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clipPath);

        float inset = rimStrokePx * 0.8f;
        // 红通道微偏移
        dispersionRect.set(bounds.left + inset + shiftR, bounds.top + inset,
                bounds.right - inset + shiftR, bounds.bottom - inset);
        dispersionPaint.setColor(Color.argb(alpha, 255, 92, 92));
        canvas.drawRoundRect(dispersionRect, Math.max(0f, r - inset), Math.max(0f, r - inset), dispersionPaint);

        // 蓝通道反方向微偏移
        dispersionRect.set(bounds.left + inset - shiftB, bounds.top + inset,
                bounds.right - inset - shiftB, bounds.bottom - inset);
        dispersionPaint.setColor(Color.argb(alpha, 50, 145, 255));
        canvas.drawRoundRect(dispersionRect, Math.max(0f, r - inset), Math.max(0f, r - inset), dispersionPaint);

        canvas.restoreToCount(save);
    }

    private void drawOuterHairline(@NonNull Canvas canvas, @NonNull RectF bounds, float r, boolean night) {
        if (style == STYLE_ACCENT) {
            // 品牌绿玻璃外圈给极淡同色压边，增强精致感
            hairlinePaint.setColor(ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(accentColor, Color.BLACK, 0.25f), night ? 90 : 48));
        } else if (style == STYLE_OUTLINED) {
            hairlinePaint.setColor(ColorUtils.setAlphaComponent(accentColor, night ? 160 : 120));
        } else {
            hairlinePaint.setColor(ContextCompat.getColor(context,
                    night ? R.color.lg_glass_outer_hairline_night : R.color.lg_glass_outer_hairline_light));
        }
        float inset = hairlineStrokePx * 0.5f;
        workRect.set(bounds.left + inset, bounds.top + inset,
                bounds.right - inset, bounds.bottom - inset);
        float hr = Math.max(0f, r - inset);
        canvas.drawRoundRect(workRect, hr, hr, hairlinePaint);
    }

    private void ensureShaders(@NonNull RectF bounds, boolean night) {
        if (cachedStyle == style
                && cachedAccent == accentColor
                && cachedCustomBase == customBaseColor
                && cachedNight == night
                && cachedL == bounds.left
                && cachedT == bounds.top
                && cachedR == bounds.right
                && cachedB == bounds.bottom) {
            return;
        }
        cachedStyle = style;
        cachedAccent = accentColor;
        cachedCustomBase = customBaseColor;
        cachedNight = night;
        cachedL = bounds.left;
        cachedT = bounds.top;
        cachedR = bounds.right;
        cachedB = bounds.bottom;

        float l = bounds.left;
        float t = bounds.top;
        float r = bounds.right;
        float b = bounds.bottom;

        // 135° 光照向量：左上 (l, t) -> 右下 (r, b)
        if (style == STYLE_ACCENT) {
            int base = customBaseColor != 0 ? customBaseColor : accentColor;
            int topLeft = ColorUtils.blendARGB(base, Color.WHITE, night ? 0.12f : 0.16f);
            int bottomRight = ColorUtils.blendARGB(base, Color.BLACK, night ? 0.16f : 0.08f);
            fillShader = new LinearGradient(l, t, r, b,
                    new int[]{topLeft, base, bottomRight},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);

            sheenShader = new LinearGradient(l, t, l + bounds.width() * 0.45f, b,
                    new int[]{Color.argb(night ? 46 : 64, 255, 255, 255),
                            Color.argb(night ? 10 : 16, 255, 255, 255),
                            Color.TRANSPARENT},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);

            rimShader = new LinearGradient(l, t, r, b,
                    new int[]{Color.argb(night ? 140 : 196, 255, 255, 255),
                            Color.argb(night ? 32 : 56, 255, 255, 255),
                            Color.argb(night ? 68 : 112, 255, 255, 255)},
                    new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
            trackInnerShadowShader = null;
        } else if (style == STYLE_TRACK) {
            int trackBase = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_track_fill_night : R.color.lg_track_fill_light);
            int topTint = ColorUtils.blendARGB(trackBase, Color.BLACK, night ? 0.08f : 0.03f);
            fillShader = new LinearGradient(l, t, l, b,
                    new int[]{topTint, trackBase},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);

            trackInnerShadowShader = new LinearGradient(l, t, l, t + Math.min(bounds.height() * 0.45f, 12f * density),
                    new int[]{Color.argb(night ? 34 : 14, 0, 0, 0), Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);

            sheenShader = null;
            rimShader = new LinearGradient(l, t, r, b,
                    new int[]{Color.argb(night ? 38 : 148, 255, 255, 255),
                            Color.argb(night ? 16 : 64, 255, 255, 255),
                            Color.argb(night ? 52 : 184, 255, 255, 255)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        } else if (style == STYLE_INDICATOR) {
            int pillBase = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_indicator_pill_night : R.color.lg_indicator_pill_light);
            int topColor = night
                    ? ColorUtils.blendARGB(pillBase, Color.WHITE, 0.08f)
                    : Color.argb(248, 255, 255, 255);
            int bottomColor = night
                    ? pillBase
                    : Color.argb(226, 250, 251, 253);
            fillShader = new LinearGradient(l, t, r, b,
                    new int[]{topColor, bottomColor},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);

            sheenShader = new LinearGradient(l, t, l + bounds.width() * 0.4f, b,
                    new int[]{Color.argb(night ? 40 : 64, 255, 255, 255),
                            Color.TRANSPARENT},
                    new float[]{0f, 0.6f}, Shader.TileMode.CLAMP);

            rimShader = new LinearGradient(l, t, r, b,
                    new int[]{Color.argb(night ? 128 : 238, 255, 255, 255),
                            Color.argb(night ? 36 : 80, 255, 255, 255),
                            Color.argb(night ? 72 : 158, 255, 255, 255)},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
            trackInnerShadowShader = null;
        } else {
            // STYLE_FROSTED / STYLE_OUTLINED
            int base = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_glass_fill_night : R.color.lg_glass_fill_light);
            int topColor = night
                    ? ColorUtils.blendARGB(base, Color.WHITE, 0.08f)
                    : ColorUtils.setAlphaComponent(Color.WHITE, Math.min(255, Color.alpha(base) + 26));
            int bottomColor = night
                    ? base
                    : ColorUtils.blendARGB(base, Color.rgb(242, 244, 247), 0.25f);
            fillShader = new LinearGradient(l, t, r, b,
                    new int[]{topColor, bottomColor},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);

            sheenShader = new LinearGradient(l, t, l + bounds.width() * 0.45f, b,
                    new int[]{Color.argb(night ? 36 : 64, 255, 255, 255),
                            Color.argb(night ? 10 : 18, 255, 255, 255),
                            Color.TRANSPARENT},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);

            rimShader = new LinearGradient(l, t, r, b,
                    new int[]{Color.argb(night ? 115 : 228, 255, 255, 255),
                            Color.argb(night ? 30 : 72, 255, 255, 255),
                            Color.argb(night ? 64 : 148, 255, 255, 255)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            trackInnerShadowShader = null;
        }
    }

    /** 为胶囊形悬浮控件配置柔和系统轮廓与低透明度接触投影。 */
    public static void configurePillOutlineAndShadow(@NonNull View view, float elevationPx) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                int w = v.getWidth();
                int h = v.getHeight();
                if (w <= 0 || h <= 0) {
                    return;
                }
                outline.setRoundRect(0, 0, w, h, Math.min(w, h) * 0.5f);
            }
        });
        applySoftShadowColors(view);
        view.setElevation(elevationPx);
    }

    /** 配置低饱和、柔和的接触阴影色（API 28+），贴合规范 0px 8px 24px rgba(0,0,0,0.06)。 */
    public static void applySoftShadowColors(@NonNull View view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Context ctx = view.getContext();
            int mode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            boolean night = (mode == Configuration.UI_MODE_NIGHT_YES);
            view.setOutlineAmbientShadowColor(ContextCompat.getColor(ctx,
                    night ? R.color.lg_shadow_ambient_night : R.color.lg_shadow_ambient_light));
            view.setOutlineSpotShadowColor(ContextCompat.getColor(ctx,
                    night ? R.color.lg_shadow_spot_night : R.color.lg_shadow_spot_light));
        }
    }
}
