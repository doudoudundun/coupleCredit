package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatEditText;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 液态玻璃输入框（全局自动替换 {@code <EditText>}）。
 *
 * <p>智能兼容全应用 101 处输入框：
 * <ul>
 *   <li>对于透明/无底内嵌输入框（如金额大号数字、{@link LiquidSearchBar} 内部输入框）自动保持透明不破版；</li>
 *   <li>对于常规表单与搜索输入框，自动渲染通透液态玻璃输入槽 + 顶部极淡内凹光影 + 菲涅尔底边高光；</li>
 *   <li>获得焦点时以物理弹簧平滑点亮品牌绿（{@code #07C160}）135° 菲涅尔高光边框。</li>
 * </ul>
 */
public class LiquidEditText extends AppCompatEditText {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private final LiquidGlassSurface glassSurface;
    private final SpringValue focusSpring = new SpringValue(0f);
    private final RectF drawBounds = new RectF();

    private boolean glassEnabled = true;
    private boolean renderGlassSlot = true;
    private float cornerRadiusPx;

    public LiquidEditText(@NonNull Context context) {
        this(context, null);
    }

    public LiquidEditText(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, androidx.appcompat.R.attr.editTextStyle);
    }

    public LiquidEditText(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);
        glassSurface.setStyle(LiquidGlassSurface.STYLE_INPUT);

        float density = getResources().getDisplayMetrics().density;
        float defaultRadius = 14f * density;
        int accentOverride = 0;

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidEditText, defStyleAttr, 0);
            glassEnabled = a.getBoolean(R.styleable.LiquidEditText_lgGlassEnabled, true);
            accentOverride = a.getColor(R.styleable.LiquidEditText_lgAccentColor, 0);
            cornerRadiusPx = a.getDimension(R.styleable.LiquidEditText_lgCornerRadius, -1f);
            a.recycle();
        } else {
            cornerRadiusPx = -1f;
        }

        if (accentOverride != 0) {
            glassSurface.setAccentColor(accentOverride);
        }

        focusSpring.setListener(v -> {
            glassSurface.setFocusProgress(v);
            invalidate();
        });

        configureSlotMode(attrs, defaultRadius);
    }

    private void configureSlotMode(@Nullable AttributeSet attrs, float defaultRadius) {
        if (!glassEnabled) {
            renderGlassSlot = false;
            return;
        }
        String bgAttr = attrs != null ? attrs.getAttributeValue(ANDROID_NS, "background") : null;
        if (bgAttr != null && (bgAttr.equals("@null") || bgAttr.contains("transparent"))) {
            renderGlassSlot = false;
            return;
        }
        Drawable bg = getBackground();
        if (bg == null || (bg instanceof ColorDrawable && Color.alpha(((ColorDrawable) bg).getColor()) == 0)) {
            if (bgAttr != null) {
                renderGlassSlot = false;
                return;
            }
        }

        renderGlassSlot = true;
        // 判断是否为单行搜索栏：采用全胶囊圆角 9999dp + 纯白柔瓷底；多行或表单输入框采用利落 14dp 圆角
        int bgResId = attrs != null ? attrs.getAttributeResourceValue(ANDROID_NS, "background", 0) : 0;
        String bgResName = null;
        if (bgResId != 0) {
            try {
                bgResName = getResources().getResourceEntryName(bgResId);
            } catch (Exception ignored) {
            }
        }
        boolean isFeatureSearch = "feature_hub_search_field".equals(bgResName);
        boolean isSearchLike = isFeatureSearch
                || (bgAttr != null && (bgAttr.contains("search") || bgAttr.contains("chat_input")))
                || (bgResName != null && (bgResName.contains("search") || bgResName.contains("chat_input")));
        if (isFeatureSearch) {
            // 功能空间磨砂玻璃面板内采用微凹半透石玻搜索槽，与纯白卡片形成优雅明暗层级
            glassSurface.setCustomBaseColor(glassSurface.isNightMode() ? 0x26FFFFFF : 0x1319201C);
        } else if (isSearchLike) {
            glassSurface.setCustomBaseColor(glassSurface.isNightMode() ? Color.rgb(34, 36, 41) : Color.WHITE);
        }
        if (cornerRadiusPx < 0f) {
            cornerRadiusPx = isSearchLike
                    ? getResources().getDimension(R.dimen.lg_radius_pill)
                    : defaultRadius;
        }

        // 保留既有 padding，替换生硬底线/灰框背景为透明，由 LiquidGlassSurface 绘制玻璃槽
        int pl = getPaddingLeft();
        int pt = getPaddingTop();
        int pr = getPaddingRight();
        int pb = getPaddingBottom();
        float density = getResources().getDisplayMetrics().density;
        int minHPad = Math.round(12f * density);
        int minVPad = Math.round(8f * density);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(
                pl == 0 ? minHPad : pl,
                pt == 0 ? minVPad : pt,
                pr == 0 ? minHPad : pr,
                pb == 0 ? minVPad : pb
        );
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, @Nullable Rect previouslyFocusedRect) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        if (renderGlassSlot) {
            focusSpring.animateTo(focused ? 1f : 0f, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (renderGlassSlot) {
            int w = getWidth();
            int h = getHeight();
            if (w > 0 && h > 0) {
                // EditText 在横向/纵向滚动时 Canvas 已平移 scrollX/scrollY，须补偿以确保背景槽静止贴合视图边界
                int sx = getScrollX();
                int sy = getScrollY();
                drawBounds.set(sx, sy, sx + w, sy + h);
                float r = Math.min(cornerRadiusPx, Math.min(w, h) * 0.5f);
                glassSurface.draw(canvas, drawBounds, r, focusSpring.get() * 0.35f);
            }
        }
        super.onDraw(canvas);
    }

    @Override
    protected void onDetachedFromWindow() {
        focusSpring.stop();
        super.onDetachedFromWindow();
    }
}
