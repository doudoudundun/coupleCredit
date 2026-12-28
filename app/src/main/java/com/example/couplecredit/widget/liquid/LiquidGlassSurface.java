package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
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
 * 柔瓷轻玻（Silk & Ceramic）材质绘制器（零 {@code onDraw} 分配）。
 *
 * <p>核心原则：把真正的玻璃通透与高光克制地留给悬浮层（面板、浮窗、底栏、深色烟熏徽章），
 * 静态卡片与输入槽采用纯净无厚重灰边的温润柔瓷与凹陷暖石材质，彻底消除双重描边与脏灰感。
 */
public final class LiquidGlassSurface {

    public static final int STYLE_FROSTED = 0;
    public static final int STYLE_ACCENT = 1;
    public static final int STYLE_TRACK = 2;
    public static final int STYLE_INDICATOR = 3;
    public static final int STYLE_OUTLINED = 4;
    public static final int STYLE_PANEL = 5;
    public static final int STYLE_CARD = 6;
    public static final int STYLE_INPUT = 7;
    public static final int STYLE_CHIP = 8;
    public static final int STYLE_CLEAR = 9;

    private final Context context;
    private final float density;
    @ColorInt
    private final int overlayHairlineLight;
    @ColorInt
    private final int overlayHairlineNight;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF workRect = new RectF();
    private final RectF rimRect = new RectF();

    private int style = STYLE_FROSTED;
    @ColorInt
    private int accentColor;
    @ColorInt
    private int customBaseColor = 0;
    @ColorInt
    private int tintColor = 0;
    private float rimStrokePx;
    private float hairlineStrokePx;
    private float focusProgress = 0f;
    private boolean backdropActive = false;

    // Shader 缓存键
    private float cachedL = Float.NaN;
    private float cachedT = Float.NaN;
    private float cachedR = Float.NaN;
    private float cachedB = Float.NaN;
    private int cachedStyle = -1;
    private int cachedAccent = 0;
    private int cachedCustomBase = 0;
    private int cachedTint = 0;
    private boolean cachedNight = false;
    private boolean cachedBackdropActive = false;

    private LinearGradient fillShader;
    @ColorInt
    private int fillColor = Color.TRANSPARENT;
    @ColorInt
    private int hairlineColor = 0;
    private LinearGradient sheenShader;
    private LinearGradient rimShader;
    private LinearGradient trackInnerShadowShader;

    public LiquidGlassSurface(@NonNull Context context) {
        // 保留传入的 View/Activity Context，使 AppCompatDelegate.setDefaultNightMode 的深色覆盖能实时生效
        this.context = context;
        this.density = context.getResources().getDisplayMetrics().density;
        this.overlayHairlineLight = ContextCompat.getColor(context, R.color.lg_glass_outer_hairline_light);
        this.overlayHairlineNight = ContextCompat.getColor(context, R.color.lg_glass_outer_hairline_night);
        this.accentColor = ContextCompat.getColor(context, R.color.lg_accent);
        this.rimStrokePx = Math.max(1f, 0.75f * density);
        this.hairlineStrokePx = Math.max(1f, 0.85f * density);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setDither(true);

        sheenPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setDither(true);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(rimStrokePx);
        rimPaint.setStrokeJoin(Paint.Join.ROUND);

        focusRimPaint.setStyle(Paint.Style.STROKE);
        focusRimPaint.setStrokeWidth(Math.max(1.5f, 1.5f * density));
        focusRimPaint.setStrokeJoin(Paint.Join.ROUND);

        hairlinePaint.setStyle(Paint.Style.STROKE);
        hairlinePaint.setStrokeWidth(hairlineStrokePx);

        innerShadowPaint.setStyle(Paint.Style.FILL);
        focusFillPaint.setStyle(Paint.Style.FILL);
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

    public void setCustomBaseColor(@ColorInt int baseColor) {
        if (this.customBaseColor != baseColor) {
            this.customBaseColor = baseColor;
            invalidateShaders();
        }
    }

    public void setTintColor(@ColorInt int tintColor) {
        if (this.tintColor != tintColor) {
            this.tintColor = tintColor;
            invalidateShaders();
        }
    }

    public void setFocusProgress(float progress) {
        this.focusProgress = LiquidMotion.clamp(progress, 0f, 1f);
    }

    public void setBackdropActive(boolean active) {
        if (this.backdropActive != active) {
            this.backdropActive = active;
            invalidateShaders();
        }
    }

    public void setRimStrokePx(float strokePx) {
        this.rimStrokePx = Math.max(0.75f, strokePx);
        rimPaint.setStrokeWidth(this.rimStrokePx);
    }

    public void invalidateShaders() {
        cachedStyle = -1;
    }

    public boolean isNightMode() {
        int mode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    public void draw(@NonNull Canvas canvas, @NonNull RectF bounds, float cornerRadius, float motionIntensity) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        boolean night = isNightMode();
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        ensureShaders(bounds, night);

        // 1. 基底填充（纯色直接走快速实心路径，仅真渐变才绑定 Shader）
        if (fillShader != null) {
            fillPaint.setShader(fillShader);
            fillPaint.setAlpha(255);
        } else {
            fillPaint.setShader(null);
            fillPaint.setColor(fillColor);
        }
        canvas.drawRoundRect(bounds, r, r, fillPaint);
        if (fillShader != null) {
            fillPaint.setShader(null);
        }

        // 2. 输入槽聚焦态平滑提亮至纯白（告别死板灰框）
        if (style == STYLE_INPUT && focusProgress > 0.01f) {
            int focusedFill = night ? Color.rgb(34, 36, 41) : Color.WHITE;
            focusFillPaint.setColor(ColorUtils.setAlphaComponent(focusedFill, Math.round(focusProgress * 255f)));
            canvas.drawRoundRect(bounds, r, r, focusFillPaint);
        }

        // 3. 凹陷轨道极轻顶部内影（无外框，靠微弱明暗建立凹槽质感）
        if (style == STYLE_TRACK && trackInnerShadowShader != null) {
            innerShadowPaint.setShader(trackInnerShadowShader);
            canvas.drawRoundRect(bounds, r, r, innerShadowPaint);
            innerShadowPaint.setShader(null);
        }

        // 4. 克制顶部微光（仅用于悬浮面板与深色烟熏玻璃，静态白卡保持纯粹哑光柔瓷）
        if (sheenShader != null) {
            sheenPaint.setShader(sheenShader);
            sheenPaint.setAlpha(255);
            canvas.drawRoundRect(bounds, r, r, sheenPaint);
            sheenPaint.setShader(null);
        }

        // 5. 极细单层高光边（绝不与外黑边叠成廉价双层描边）
        if (rimShader != null) {
            float inset = rimStrokePx * 0.5f;
            rimRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            if (rimRect.width() > 0f && rimRect.height() > 0f) {
                rimPaint.setShader(rimShader);
                rimPaint.setAlpha(255);
                float rr = Math.max(0f, r - inset);
                canvas.drawRoundRect(rimRect, rr, rr, rimPaint);
                rimPaint.setShader(null);
            }
        }

        // 6. 极弱外轮廓（使用 ensureShaders 中缓存的描边色，避免每帧查资源表）
        if (hairlineColor != 0) {
            float inset = hairlineStrokePx * 0.5f;
            workRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            hairlinePaint.setColor(hairlineColor);
            canvas.drawRoundRect(workRect, Math.max(0f, r - inset), Math.max(0f, r - inset), hairlinePaint);
        }

        // 7. 输入槽聚焦态单层品牌绿描边
        if (focusProgress > 0.01f) {
            float fInset = focusRimPaint.getStrokeWidth() * 0.5f;
            workRect.set(bounds.left + fInset, bounds.top + fInset,
                    bounds.right - fInset, bounds.bottom - fInset);
            float fr = Math.max(0f, r - fInset);
            focusRimPaint.setColor(ColorUtils.setAlphaComponent(accentColor,
                    Math.round(focusProgress * (night ? 220f : 230f))));
            canvas.drawRoundRect(workRect, fr, fr, focusRimPaint);
        }
    }

    /**
     * 为已有自定义背景的卡片/FAB 叠加极克制的光影轮廓（不再画厚重灰框或塑料反光）。
     */
    public void drawGlassOverlay(@NonNull Canvas canvas, @NonNull RectF bounds, float cornerRadius,
                                 float motionIntensity, boolean darkSurface) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        boolean night = isNightMode();
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        if (darkSurface) {
            float inset = rimStrokePx * 0.5f;
            rimRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            if (rimRect.width() > 0f && rimRect.height() > 0f) {
                rimPaint.setShader(null);
                rimPaint.setColor(Color.argb(42, 255, 255, 255));
                canvas.drawRoundRect(rimRect, Math.max(0f, r - inset), Math.max(0f, r - inset), rimPaint);
            }
        } else {
            float inset = hairlineStrokePx * 0.5f;
            workRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            hairlinePaint.setColor(night ? overlayHairlineNight : overlayHairlineLight);
            canvas.drawRoundRect(workRect, Math.max(0f, r - inset), Math.max(0f, r - inset), hairlinePaint);
        }
    }

    @ColorInt
    private int resolveHairlineColor(boolean night) {
        if (style == STYLE_PANEL) {
            return night ? Color.argb(40, 255, 255, 255) : Color.argb(32, 20, 28, 24);
        } else if (style == STYLE_CARD || style == STYLE_FROSTED) {
            return ContextCompat.getColor(context,
                    night ? R.color.lg_glass_outer_hairline_night : R.color.lg_glass_outer_hairline_light);
        } else if (style == STYLE_INPUT) {
            if (customBaseColor != 0 && Color.alpha(customBaseColor) < 255) {
                return night ? Color.argb(26, 255, 255, 255) : Color.argb(20, 20, 28, 24);
            }
            return night ? Color.argb(28, 255, 255, 255) : Color.rgb(222, 219, 211);
        } else if (style == STYLE_CHIP) {
            return tintColor != 0
                    ? ColorUtils.setAlphaComponent(
                            ColorUtils.blendARGB(tintColor | 0xFF000000, Color.WHITE, night ? 0.1f : 0.72f),
                            night ? 68 : 255)
                    : (night ? Color.argb(28, 255, 255, 255) : Color.rgb(227, 224, 216));
        } else if (style == STYLE_TRACK && !night && customBaseColor == 0) {
            return Color.rgb(211, 208, 200);
        }
        return 0;
    }

    private void ensureShaders(@NonNull RectF bounds, boolean night) {
        if (cachedStyle == style
                && cachedAccent == accentColor
                && cachedCustomBase == customBaseColor
                && cachedTint == tintColor
                && cachedNight == night
                && cachedBackdropActive == backdropActive
                && cachedL == bounds.left
                && cachedT == bounds.top
                && cachedR == bounds.right
                && cachedB == bounds.bottom) {
            return;
        }
        cachedStyle = style;
        cachedAccent = accentColor;
        cachedCustomBase = customBaseColor;
        cachedTint = tintColor;
        cachedNight = night;
        cachedBackdropActive = backdropActive;
        cachedL = bounds.left;
        cachedT = bounds.top;
        cachedR = bounds.right;
        cachedB = bounds.bottom;

        float l = bounds.left;
        float t = bounds.top;
        float r = bounds.right;
        float b = bounds.bottom;

        fillShader = null;
        fillColor = Color.TRANSPARENT;
        hairlineColor = resolveHairlineColor(night);
        sheenShader = null;
        rimShader = null;
        trackInnerShadowShader = null;

        if (style == STYLE_ACCENT) {
            int base = customBaseColor != 0 ? customBaseColor : accentColor;
            int top = ColorUtils.blendARGB(base, Color.WHITE, night ? 0.08f : 0.10f);
            int bottom = ColorUtils.blendARGB(base, Color.BLACK, night ? 0.16f : 0.12f);
            fillShader = new LinearGradient(l, t, l, b,
                    new int[]{top, base, bottom},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);

            // 仅在顶部极轻一抹柔光，绝不画整圈白边
            rimShader = new LinearGradient(l, t, l, t + bounds.height() * 0.45f,
                    new int[]{Color.argb(night ? 44 : 64, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        } else if (style == STYLE_OUTLINED) {
            fillColor = night
                    ? ColorUtils.blendARGB(Color.rgb(32, 34, 38), accentColor, 0.22f)
                    : ColorUtils.blendARGB(Color.WHITE, accentColor, 0.11f);
        } else if (style == STYLE_TRACK) {
            int trackBase = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_track_fill_night : R.color.lg_track_fill_light);
            if (backdropActive && customBaseColor == 0) {
                trackBase = ColorUtils.setAlphaComponent(trackBase, night ? 196 : 226);
            }
            fillColor = trackBase;

            trackInnerShadowShader = new LinearGradient(l, t, l, t + Math.min(bounds.height() * 0.22f, 4f * density),
                    new int[]{Color.argb(night ? 28 : 11, 0, 0, 0), Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        } else if (style == STYLE_INDICATOR) {
            fillColor = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_indicator_pill_night : R.color.lg_indicator_pill_light);
        } else if (style == STYLE_INPUT) {
            fillColor = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_glass_input_night : R.color.lg_glass_input_light);
        } else if (style == STYLE_CHIP) {
            int chipBase = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    night ? R.color.lg_glass_chip_night : R.color.lg_glass_chip_light);
            if (tintColor != 0) {
                chipBase = night
                        ? ColorUtils.blendARGB(Color.rgb(38, 40, 45), tintColor | 0xFF000000, 0.24f)
                        : ColorUtils.blendARGB(Color.WHITE, tintColor | 0xFF000000, 0.11f);
            }
            if (backdropActive) {
                chipBase = ColorUtils.setAlphaComponent(chipBase, night ? 184 : 210);
            }
            fillColor = chipBase;
        } else if (style == STYLE_CLEAR) {
            // 深色烟熏玻璃（如首页暖色插画上的「我们的12月 ›」胶囊）
            if (tintColor != 0 && ColorUtils.calculateLuminance(tintColor | 0xFF000000) < 0.25) {
                int alpha = backdropActive ? 132 : 186;
                int darkBase = ColorUtils.setAlphaComponent(tintColor | 0xFF000000, alpha);
                fillShader = new LinearGradient(l, t, l, b,
                        new int[]{darkBase, ColorUtils.setAlphaComponent(
                                ColorUtils.blendARGB(tintColor | 0xFF000000, Color.BLACK, 0.20f), alpha)},
                        null, Shader.TileMode.CLAMP);
                rimShader = new LinearGradient(l, t, l, b,
                        new int[]{Color.argb(105, 255, 255, 255), Color.argb(28, 255, 255, 255),
                                Color.argb(52, 255, 255, 255)},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            } else {
                int clearBase = customBaseColor != 0 ? customBaseColor
                        : ContextCompat.getColor(context,
                        night ? R.color.lg_glass_fill_clear_night : R.color.lg_glass_fill_clear_light);
                if (backdropActive) {
                    clearBase = ColorUtils.setAlphaComponent(clearBase, night ? 168 : 188);
                }
                fillColor = clearBase;
                rimShader = new LinearGradient(l, t, l, b,
                        new int[]{Color.argb(night ? 70 : 190, 255, 255, 255),
                                Color.argb(night ? 18 : 60, 255, 255, 255)},
                        null, Shader.TileMode.CLAMP);
            }
        } else if (style == STYLE_PANEL) {
            if (backdropActive && customBaseColor == 0) {
                // Apple 悬浮磨砂暖石玻璃面板（同步 iOS 功能空间抽屉通透度）：清晰透出底层 34dp 柔焦色彩，
                // 同时让内部纯白柔瓷功能卡片立体浮出
                if (night) {
                    fillShader = new LinearGradient(l, t, l, b,
                            new int[]{0xC822262B, 0xB8181B1F, 0xC21C2025},
                            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
                    rimShader = new LinearGradient(l, t, l, b,
                            new int[]{0x52FFFFFF, 0x1AFFFFFF, 0x2CFFFFFF},
                            new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
                } else {
                    fillShader = new LinearGradient(l, t, l, b,
                            new int[]{0xC8FAF9F6, 0xB8F1EFEA, 0xC2F4F2ED},
                            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
                    sheenShader = new LinearGradient(l, t, l, t + Math.min(bounds.height() * 0.22f, 44f * density),
                            new int[]{0x75FFFFFF, 0x20FFFFFF, 0x00FFFFFF},
                            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
                    rimShader = new LinearGradient(l, t, l, b,
                            new int[]{0xF5FFFFFF, 0x64FFFFFF, 0xB2FFFFFF},
                            new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
                }
            } else {
                // 无实时模糊兜底：100% 不透明温润柔瓷暖石底，杜绝未模糊的底层按钮重影透出
                fillColor = customBaseColor != 0 ? customBaseColor
                        : (night ? 0xFF1A1D21 : 0xFFF4F3EE);
                rimShader = new LinearGradient(l, t, l, b,
                        new int[]{night ? 0x36FFFFFF : 0xE8FFFFFF, Color.TRANSPARENT},
                        new float[]{0f, 0.35f}, Shader.TileMode.CLAMP);
            }
        } else {
            // STYLE_CARD & STYLE_FROSTED：纯净温润柔瓷白（绝不画脏灰粉底）
            int cardBase = customBaseColor != 0 ? customBaseColor
                    : ContextCompat.getColor(context,
                    style == STYLE_FROSTED
                            ? (night ? R.color.lg_glass_fill_night : R.color.lg_glass_fill_light)
                            : (night ? R.color.lg_glass_card_night : R.color.lg_glass_card_light));
            if (backdropActive && style == STYLE_FROSTED) {
                cardBase = ColorUtils.setAlphaComponent(cardBase, night ? 204 : 222);
            }
            fillColor = cardBase;
            if (style == STYLE_FROSTED && !night && backdropActive) {
                rimShader = new LinearGradient(l, t, l, t + bounds.height() * 0.5f,
                        new int[]{Color.argb(180, 255, 255, 255), Color.TRANSPARENT},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            }
        }
    }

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

    public static void configureRoundedOutlineAndShadow(@NonNull View view, float cornerRadiusPx, float elevationPx) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                int w = v.getWidth();
                int h = v.getHeight();
                if (w <= 0 || h <= 0) {
                    return;
                }
                float r = Math.min(cornerRadiusPx, Math.min(w, h) * 0.5f);
                outline.setRoundRect(0, 0, w, h, r);
            }
        });
        applySoftShadowColors(view);
        view.setElevation(elevationPx);
    }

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

    /** 为主色 CTA 按钮/Hero 卡片施加柔和同色光晕阴影（API 28+）。 */
    public static void applyTintedShadowColor(@NonNull View view, @ColorInt int tintColor) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setOutlineAmbientShadowColor(ColorUtils.setAlphaComponent(tintColor, 24));
            view.setOutlineSpotShadowColor(ColorUtils.setAlphaComponent(tintColor, 78));
        }
    }
}
