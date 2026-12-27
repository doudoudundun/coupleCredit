package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.core.content.ContextCompat;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 搜索输入框（规范 6.5 Search Bar — 捏出按钮 Pinch Out）。
 *
 * <p>标准 {@code 40dp} 全胶囊液态玻璃搜索栏：
 * <ul>
 *   <li>无输入时呈现纯净整颗全胶囊玻璃搜索栏；</li>
 *   <li>输入文字后，右侧边缘通过模拟 SDF 液滴表面张力“液桥”融合过渡，弹性捏出一颗独立的
 *       {@code 28dp}（视觉芯径 24dp）圆形液态玻璃清除按钮（{@code ×}），并与主胶囊保持规范 {@code 8dp} 间距；</li>
 *   <li>支持聚焦态品牌绿 {@code #07C160} 135° 菲涅尔高光边框与可选实时背景模糊折射。</li>
 * </ul>
 */
public class LiquidSearchBar extends LinearLayout {

    public interface OnQueryChangeListener {
        void onQueryChanged(@NonNull String query);
    }

    private final LiquidGlassSurface barSurface;
    private final LiquidGlassSurface clearBtnSurface;
    private final LiquidBackdropHelper backdropHelper;
    private final SpringValue pinchSpring = new SpringValue(0f);
    private final SpringValue focusSpring = new SpringValue(0f);
    private final SpringValue clearPressSpring = new SpringValue(1f);

    private final RectF barRect = new RectF();
    private final RectF clearRect = new RectF();
    private final Path bridgePath = new Path();
    private final Paint bridgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final ImageView searchIcon;
    private final AppCompatEditText editText;

    private final float density;
    private final float gapPx;
    private final float clearSizePx;
    private boolean clearPressed;
    @Nullable
    private OnQueryChangeListener queryListener;

    public LiquidSearchBar(@NonNull Context context) {
        this(context, null);
    }

    public LiquidSearchBar(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidSearchBar(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);

        this.density = getResources().getDisplayMetrics().density;
        this.gapPx = getResources().getDimension(R.dimen.lg_min_gap); // 8dp
        this.clearSizePx = 32f * density;

        barSurface = new LiquidGlassSurface(context);
        barSurface.setStyle(LiquidGlassSurface.STYLE_FROSTED);

        clearBtnSurface = new LiquidGlassSurface(context);
        clearBtnSurface.setStyle(LiquidGlassSurface.STYLE_FROSTED);

        backdropHelper = new LiquidBackdropHelper(this);

        bridgePaint.setStyle(Paint.Style.FILL);
        crossPaint.setStyle(Paint.Style.STROKE);
        crossPaint.setStrokeCap(Paint.Cap.ROUND);
        crossPaint.setStrokeWidth(1.8f * density);

        int accentOverride = 0;
        boolean liveBlur = false;
        CharSequence hintText = "搜索...";
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidSearchBar, defStyleAttr, 0);
            accentOverride = a.getColor(R.styleable.LiquidSearchBar_lgAccentColor, 0);
            liveBlur = a.getBoolean(R.styleable.LiquidSearchBar_lgLiveBlur, false);
            CharSequence attrHint = a.getText(R.styleable.LiquidSearchBar_android_hint);
            if (attrHint != null) {
                hintText = attrHint;
            }
            a.recycle();
        }
        if (accentOverride != 0) {
            barSurface.setAccentColor(accentOverride);
            clearBtnSurface.setAccentColor(accentOverride);
        }
        backdropHelper.setEnabled(liveBlur);

        int padStart = Math.round(14f * density);
        int padEnd = Math.round(14f * density);
        setPaddingRelative(padStart, 0, padEnd, 0);
        setMinimumHeight(getResources().getDimensionPixelSize(R.dimen.lg_height_regular));

        searchIcon = new ImageView(context);
        int iconSize = Math.round(18f * density);
        LayoutParams iconLp = new LayoutParams(iconSize, iconSize);
        iconLp.setMarginEnd(Math.round(8f * density));
        searchIcon.setLayoutParams(iconLp);
        searchIcon.setImageResource(R.drawable.ic_chat_search);
        searchIcon.setColorFilter(ContextCompat.getColor(context, R.color.lg_text_secondary));
        searchIcon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(searchIcon);

        editText = new AppCompatEditText(context);
        LayoutParams etLp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        editText.setLayoutParams(etLp);
        editText.setBackgroundColor(Color.TRANSPARENT);
        editText.setSingleLine(true);
        editText.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        editText.setHint(hintText);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        boolean night = isNightMode();
        editText.setTextColor(ContextCompat.getColor(context,
                night ? R.color.lg_text_primary_night : R.color.lg_text_primary));
        editText.setHintTextColor(ContextCompat.getColor(context,
                night ? R.color.lg_text_secondary_night : R.color.lg_text_secondary));
        editText.setPadding(0, 0, 0, 0);
        editText.setGravity(Gravity.CENTER_VERTICAL);
        addView(editText);

        editText.setOnFocusChangeListener((v, hasFocus) ->
                focusSpring.animateTo(hasFocus ? 1f : 0f, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING));

        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                boolean hasText = !TextUtils.isEmpty(s);
                pinchSpring.animateTo(hasText ? 1f : 0f, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
                if (queryListener != null) {
                    queryListener.onQueryChanged(s != null ? s.toString() : "");
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        pinchSpring.setListener(v -> {
            updateEditTextRightMargin(v);
            invalidate();
        });
        focusSpring.setListener(v -> {
            barSurface.setFocusProgress(v);
            invalidate();
        });
        clearPressSpring.setListener(v -> invalidate());
    }

    private void updateEditTextRightMargin(float pinch) {
        float clamped = LiquidMotion.clamp(pinch, 0f, 1f);
        int reserve = Math.round((clearSizePx + gapPx) * clamped);
        LayoutParams lp = (LayoutParams) editText.getLayoutParams();
        if (lp != null && lp.getMarginEnd() != reserve) {
            lp.setMarginEnd(reserve);
            editText.setLayoutParams(lp);
        }
    }

    @NonNull
    public EditText getEditText() {
        return editText;
    }

    public void setHint(@Nullable CharSequence hint) {
        editText.setHint(hint);
    }

    public void setQuery(@Nullable CharSequence query) {
        editText.setText(query != null ? query : "");
    }

    @NonNull
    public String getQuery() {
        Editable e = editText.getText();
        return e != null ? e.toString() : "";
    }

    public void setOnQueryChangeListener(@Nullable OnQueryChangeListener listener) {
        this.queryListener = listener;
    }

    private boolean isNightMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        backdropHelper.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        backdropHelper.onDetachedFromWindow();
        pinchSpring.stop();
        focusSpring.stop();
        clearPressSpring.stop();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (pinchSpring.get() > 0.35f && isPointInClearButton(ev.getX(), ev.getY())) {
            return true;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        if (pinchSpring.get() > 0.35f) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (isPointInClearButton(x, y)) {
                        clearPressed = true;
                        clearPressSpring.animateTo(0.86f, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (clearPressed) {
                        clearPressed = false;
                        clearPressSpring.animateTo(1f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
                        if (isPointInClearButton(x, y)) {
                            editText.setText("");
                            playSoundEffect(android.view.SoundEffectConstants.CLICK);
                        }
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (clearPressed) {
                        clearPressed = false;
                        clearPressSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, 0.78f);
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        return super.onTouchEvent(event);
    }

    private boolean isPointInClearButton(float x, float y) {
        float pad = 6f * density;
        return x >= clearRect.left - pad && x <= clearRect.right + pad
                && y >= clearRect.top - pad && y <= clearRect.bottom + pad;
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

        float pinch = LiquidMotion.clamp(pinchSpring.get(), 0f, 1.05f);
        float effPinch = LiquidMotion.clamp(pinch, 0f, 1f);
        float clearD = Math.min(clearSizePx, h - 4f * density);
        float clearReserve = (clearD + gapPx) * effPinch;

        float barRight = Math.max(h, w - clearReserve);
        barRect.set(0f, 0f, barRight, h);
        float barRadius = h * 0.5f;
        float motion = LiquidMotion.clamp(Math.abs(pinchSpring.getVelocity()) * 0.08f + focusSpring.get() * 0.25f, 0f, 1f);

        boolean hasLiveBackdrop = backdropHelper.drawBackdrop(canvas, barRect, barRadius, motion);
        barSurface.setBackdropActive(hasLiveBackdrop);
        barSurface.draw(canvas, barRect, barRadius, motion);

        // SDF 捏出液滴过渡液桥（0.08 < pinch < 0.72 时呈现表面张力拉丝液桥，随后拉断分离为独立 8dp 间距圆钮）
        if (effPinch > 0.05f) {
            float cy = h * 0.5f;
            float clearCx = barRight + gapPx * effPinch + clearD * 0.5f * effPinch;
            float scale = Math.min(1f, effPinch * 1.15f) * clearPressSpring.get();
            float r = clearD * 0.5f * scale;
            clearRect.set(clearCx - r, cy - r, clearCx + r, cy + r);

            if (effPinch < 0.72f) {
                float bridgeAlpha = 1f - Math.abs(effPinch - 0.36f) / 0.36f;
                bridgeAlpha = LiquidMotion.clamp(bridgeAlpha, 0f, 1f);
                if (bridgeAlpha > 0.05f) {
                    boolean night = isNightMode();
                    bridgePaint.setColor(night
                            ? Color.argb(Math.round(140 * bridgeAlpha), 46, 48, 56)
                            : Color.argb(Math.round(185 * bridgeAlpha), 255, 255, 255));
                    float leftX = barRight - 6f * density;
                    float rightX = clearCx;
                    float neckHalf = Math.max(2f, r * 0.42f * bridgeAlpha);
                    bridgePath.reset();
                    bridgePath.moveTo(leftX, cy - r * 0.65f);
                    bridgePath.quadTo((leftX + rightX) * 0.5f, cy - neckHalf, rightX, cy - r * 0.55f);
                    bridgePath.lineTo(rightX, cy + r * 0.55f);
                    bridgePath.quadTo((leftX + rightX) * 0.5f, cy + neckHalf, leftX, cy + r * 0.65f);
                    bridgePath.close();
                    canvas.drawPath(bridgePath, bridgePaint);
                }
            }

            if (clearRect.width() > 4f) {
                clearBtnSurface.setBackdropActive(hasLiveBackdrop);
                clearBtnSurface.draw(canvas, clearRect, r, motion);

                // 绘制 × 符号
                boolean night = isNightMode();
                crossPaint.setColor(ContextCompat.getColor(getContext(),
                        night ? R.color.lg_text_primary_night : R.color.lg_text_secondary));
                crossPaint.setAlpha(Math.round(255 * Math.min(1f, effPinch * 1.4f)));
                float arm = r * 0.34f;
                canvas.drawLine(clearCx - arm, cy - arm, clearCx + arm, cy + arm, crossPaint);
                canvas.drawLine(clearCx + arm, cy - arm, clearCx - arm, cy + arm, crossPaint);
            }
        } else {
            clearRect.setEmpty();
        }

        super.onDraw(canvas);
    }
}
