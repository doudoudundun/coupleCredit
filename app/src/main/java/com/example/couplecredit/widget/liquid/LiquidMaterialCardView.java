package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.card.MaterialCardView;

/**
 * Apple 柔瓷轻玻 Material 卡片（用于「所有功能」网格磁贴）：
 * <ul>
 *   <li>纯净柔瓷微透白底（夜间深石玻）浮于暖石磨砂面板之上，自然拉开层次；</li>
 *   <li>顶部晶润白高光内切边 + 极柔半透明轮廓（取代生硬灰框）；</li>
 *   <li>内置弹簧按压反馈与触点微光，按下松手轻盈跟手且不干扰编辑态长按拖拽。</li>
 * </ul>
 */
public class LiquidMaterialCardView extends MaterialCardView {

    @Nullable
    private LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();
    private final RectF rimRect = new RectF();
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint contourPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    private boolean darkSurface;
    private boolean nightMode;
    private LinearGradient topHighlightShader;
    private int cachedH = -1;
    private boolean cachedNight;

    public LiquidMaterialCardView(@NonNull Context context) {
        this(context, null);
    }

    public LiquidMaterialCardView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.materialCardViewStyle);
    }

    public LiquidMaterialCardView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        nightMode = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, 0.95f * density));
        contourPaint.setStyle(Paint.Style.STROKE);
        contourPaint.setStrokeWidth(Math.max(1f, 0.65f * density));

        float minRadius = 20f * density;
        if (getRadius() < minRadius) {
            setRadius(minRadius);
        }
        if (getCardElevation() <= 0f) {
            setCardElevation(1.2f * density);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            setOutlineAmbientShadowColor(nightMode ? Color.argb(90, 0, 0, 0) : Color.argb(54, 14, 22, 18));
            setOutlineSpotShadowColor(nightMode ? Color.argb(120, 0, 0, 0) : Color.argb(82, 14, 22, 18));
        } else {
            LiquidGlassSurface.applySoftShadowColors(this);
        }
        syncGlassTint(getCardBackgroundColor());
    }

    @NonNull
    private LiquidPressHelper ensurePressHelper() {
        if (pressHelper == null) {
            pressHelper = new LiquidPressHelper(this);
            pressHelper.setPressedScale(0.955f);
            pressHelper.setDriveElevation(false);
            pressHelper.setOnVisualStateChangedListener(this::invalidate);
        }
        return pressHelper;
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        nightMode = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        topHighlightShader = null;
        invalidate();
    }

    @Override
    public void setCardBackgroundColor(@ColorInt int color) {
        super.setCardBackgroundColor(adaptColor(color));
        darkSurface = ColorUtils.calculateLuminance(color) < 0.55;
    }

    @Override
    public void setCardBackgroundColor(@Nullable ColorStateList color) {
        if (color != null) {
            int def = color.getDefaultColor();
            super.setCardBackgroundColor(ColorStateList.valueOf(adaptColor(def)));
            darkSurface = ColorUtils.calculateLuminance(def) < 0.55;
        } else {
            super.setCardBackgroundColor(color);
        }
    }

    private void syncGlassTint(@Nullable ColorStateList current) {
        if (current == null) {
            return;
        }
        int def = current.getDefaultColor();
        darkSurface = ColorUtils.calculateLuminance(def) < 0.55;
        super.setCardBackgroundColor(ColorStateList.valueOf(adaptColor(def)));
    }

    @ColorInt
    private int adaptColor(@ColorInt int raw) {
        if (Color.alpha(raw) == 0) {
            return raw;
        }
        if (nightMode && ColorUtils.calculateLuminance(raw) > 0.85) {
            return 0xE6262A30;
        }
        if (!nightMode && ColorUtils.calculateLuminance(raw) > 0.90) {
            return 0xF7FFFFFF;
        }
        return raw;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (isClickable() && isEnabled()) {
            ensurePressHelper().onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pressHelper != null) {
            pressHelper.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        drawBounds.set(0f, 0f, w, h);
        float r = Math.min(getRadius(), Math.min(w, h) * 0.5f);
        if (topHighlightShader == null || cachedH != h || cachedNight != nightMode) {
            cachedH = h;
            cachedNight = nightMode;
            topHighlightShader = new LinearGradient(0f, 0f, 0f, h * 0.55f,
                    new int[]{nightMode ? 0x38FFFFFF : 0xE8FFFFFF, Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        }

        // 1. 顶部晶润白高光内切边
        float rimInset = rimPaint.getStrokeWidth() * 0.5f + 0.35f * density;
        rimRect.set(drawBounds.left + rimInset, drawBounds.top + rimInset,
                drawBounds.right - rimInset, drawBounds.bottom - rimInset);
        rimPaint.setShader(topHighlightShader);
        canvas.drawRoundRect(rimRect, Math.max(0f, r - rimInset), Math.max(0f, r - rimInset), rimPaint);
        rimPaint.setShader(null);

        // 2. 若 XML 未声明描边，则补一层极轻半透明瓷砖外廓（避免与 MaterialCardView 自带 stroke 重复绘制）
        if (getStrokeWidth() <= 0) {
            float cInset = contourPaint.getStrokeWidth() * 0.5f;
            rimRect.set(drawBounds.left + cInset, drawBounds.top + cInset,
                    drawBounds.right - cInset, drawBounds.bottom - cInset);
            contourPaint.setColor(darkSurface || nightMode
                    ? Color.argb(34, 255, 255, 255)
                    : Color.argb(24, 18, 28, 22));
            canvas.drawRoundRect(rimRect, Math.max(0f, r - cInset), Math.max(0f, r - cInset), contourPaint);
        }

        // 3. 按压触点微光（仅在被触摸后按需绘制）
        if (pressHelper != null) {
            pressHelper.drawTouchSheen(canvas, drawBounds, r);
        }
    }
}
