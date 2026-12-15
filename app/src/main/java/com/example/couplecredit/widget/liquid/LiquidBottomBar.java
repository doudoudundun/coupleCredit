package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.MotionEvent;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.os.Bundle;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import com.example.couplecredit.R;

/**
 * 液态底部导航栏 —— 带中央「熔核」的可编辑版本。
 *
 * <h3>与逆向原型（{@link LiquidGlassBar}）的关系</h3>
 * 底衬 BC、20 段超流体描边、弹簧参数全部沿用原厂数值；本类在此之上做了三处原创：
 *
 * <ol>
 *   <li><b>熔核融合（Liquid Core）</b>：中央 + 号不是浮在胶囊上方的独立按钮，而是一个
 *       尺寸收在胶囊内部，与胶囊做 {@link Path.Op#UNION} 合并后<b>共用同一套底衬与描边</b>。
 *       它作为中心操作入口融进导航栏，不再做成一颗抢眼的大按钮。</li>
 *   <li><b>指示器避让（Indicator Squeeze）</b>：选中态胶囊滑动跨越中央时，按与熔核的
 *       接近程度收窄，像液体被柱子挤了一下；同时熔核微微胀大回应。</li>
 *   <li><b>编辑态（Edit Mode）</b>：长按熔核进入。熔核缩回胶囊内并旋成 ×，四个槽位变为可拖拽，
 *       支持交换、移出、从功能面板补位。规则见 {@code docs/liquid-bottom-bar-交互规范.md}。</li>
 * </ol>
 *
 * <h3>槽位模型</h3>
 * 固定 4 个槽位（对应 {@code FeatureLayout.BOTTOM_SLOT_COUNT}），左右各 2 个，中央熔核不占槽。
 * 槽位可以放功能，也可以为空（空槽在编辑态渲染成虚线占位）。
 */
public class LiquidBottomBar extends View {

    // ================== 对外契约 ==================

    /** 一个槽位要显示什么。 */
    public static final class Entry {
        public final String featureId;
        public final CharSequence label;
        public final int iconResId;

        public Entry(@NonNull String featureId, @NonNull CharSequence label, int iconResId) {
            this.featureId = featureId;
            this.label = label;
            this.iconResId = iconResId;
        }
    }

    public interface Listener {
        /** 点击了某个 tab（非编辑态）。 */
        void onTabSelected(@NonNull String featureId, int slotIndex);

        /** 点击了中央熔核（非编辑态）= 打开"所有功能"面板。 */
        void onCoreClick();

        /** 点击了空槽，需要外部弹出选择器。 */
        void onEmptySlotClick(int slotIndex);

        /** 槽位内容在编辑态内发生了变化（拖拽交换 / 移出）。 */
        void onSlotsEdited(@NonNull String[] featureIds);

        /** 编辑态开关。 */
        default void onEditModeChanged(boolean editing) {
        }

        /** 编辑态结束，参数表示本次是否真的改过。 */
        default void onEditModeFinished(boolean changed) {
        }
    }

    // ================== 原厂常量 ==================

    // Short, critically damped transitions: respond to the tap without bouncing past the slot.
    private static final float SPRING_STIFFNESS = 650f;
    private static final float DAMPING_PRESS = 1f;
    private static final float DAMPING_RELEASE = 1f;
    private static final float SCALE_PRESS = 1.015f;
    private static final int GAP_ROTATION_CAPSULE_H = 12;
    private static final int CURVE_POWER = 7;
    private static final int MIX_CLEAR2 = 1;
    private static final int MIX_SMALL = 2;
    private static final int MIX_MIDDLE = 3;
    private static final int MIX_BIG = 4;

    // ================== 自身常量 ==================

    public static final int SLOT_COUNT = 4;
    /** Virtual accessibility node IDs are stable so UI automation and services can address each item. */
    public static final int VIRTUAL_ID_SLOT_0 = 0;
    public static final int VIRTUAL_ID_SLOT_1 = 1;
    public static final int VIRTUAL_ID_SLOT_2 = 2;
    public static final int VIRTUAL_ID_SLOT_3 = 3;
    public static final int VIRTUAL_ID_CORE = SLOT_COUNT;
    /** Custom accessibility actions for rearranging shortcuts while editing. */
    public static final int ACCESSIBILITY_ACTION_MOVE_LEFT = 0x01030001;
    public static final int ACCESSIBILITY_ACTION_MOVE_RIGHT = 0x01030002;
    public static final int ACCESSIBILITY_ACTION_REMOVE_SLOT = 0x01030003;
    /** 既不是槽位也不是熔核。 */
    public static final int NONE = -1;
    /** 拖拽越过胶囊边界 = 移出该槽位。 */
    private static final int DROP_REMOVE = -2;

    private static final int LONG_PRESS_EDIT_MS = 350;
    private static final float DRAG_SCALE = 1.16f;
    private static final float EDIT_CONTENT_SCALE = 0.86f;
    private static final float TOUCH_SLOP_DP = 8f;

    /**
     * 加号臂长 / 核半径。52dp 熔核上使用 0.38，横臂全长约 20dp，
     * 留出足够的绿边，避免符号压满整个中心区域。
     */
    private static final float CORE_ARM_RATIO = 0.38f;

    /**
     * 投影与珠子渐变共用同一个"单位半径"渐变：Shader 只建一次，
     * 绘制时靠 canvas 缩放适配实际半径，动画期间不会每帧重建 Shader。
     */
    private static final float HALO_UNIT = 100f;
    /** 投影椭圆相对熔核的扩散倍数：1.14 时只在珠沿外 4dp 化开，能看到一圈接触影，不会散成雾。 */
    private static final float CORE_SHADOW_SPREAD = 1.04f;

    // ================== 尺寸 ==================

    private final float barHeight;
    private final float barMaxWidth;
    private final float cornerRadius;
    private final float strokeWidth;
    private final float coreDiameter;
    private final float coreDiameterEdit;
    private final float iconSize;
    private final float labelSize;
    private final float labelGap;
    private final float indicatorInset;
    private final float indicatorRadius;
    private final float sideMargin;
    private final float touchSlop;
    private final float coreBulge;
    private final float dragLiftPx;
    private final float dragShadowDy;

    // ================== 画笔 / 路径 ==================

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coreIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coreFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dropHintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path capsulePath = new Path();
    private final Path corePath = new Path();
    /** 熔核外扩一圈的版本：画胶囊描边时用它挖洞，避免描边残段浮在珠子外面。 */
    private final Path coreClipPath = new Path();
    private final Path mergedPath = new Path();
    private final Path dashPath = new Path();
    private final RectF capsuleRect = new RectF();
    private final RectF coreRect = new RectF();
    private final RectF scratch = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private LinearGradient strokeShader;
    private int shaderW = -1;
    private int shaderH = -1;
    private int shaderLevel = -1;
    private int shaderCoreKey = Integer.MIN_VALUE;
    private boolean shaderNight = false;

    /** 投影 / 珠体渐变，按夜间模式缓存。 */
    private RadialGradient shadowShader;
    private RadialGradient dragShadowShader;
    private LinearGradient coreGradient;
    private boolean haloShaderNight;
    private boolean haloShaderReady;

    // ================== 配置 ==================

    private int mixLevel = MIX_MIDDLE;
    private boolean showOutline = true;
    private int bcColorOverride = 0;
    private int selectedColor;
    private int unselectedColor;
    private int coreIconColor;
    private int indicatorColor;
    private int editingIndicatorColor;
    private int dragIndicatorColor;
    private int dropHintColor;
    private int emptyHintColor;

    // ================== 状态 ==================

    private final Entry[] entries = new Entry[SLOT_COUNT];
    private int selectedSlot = 0;
    private boolean selectionEnabled = true;
    private boolean editing;
    private boolean editChanged;
    private boolean panelOpen;
    private Listener listener;

    // 触摸
    private int downSlot = NONE;
    private boolean downOnCore;
    private float downX;
    private float downY;
    private boolean movedBeyondSlop;
    private boolean longPressConsumed;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;

    // 拖拽
    private int dragSlot = NONE;
    /** 手指是否真的移动过 —— 编辑态里点一下也会 dragSlot，但只有移动了才算拖拽。 */
    private boolean dragArmed;
    private float dragX;
    private float dragY;
    private float dragGrabOffsetX;
    private int dropTarget = NONE;

    // 松手后保留一次独立的视觉落位；数据和 isDragging() 已经在松手当帧结束。
    // DROP_REMOVE 表示淡出，非负值表示落回该槽，NONE 表示没有收尾层。
    private int settlingSlot = NONE;
    private Entry settlingEntry;
    private Drawable settlingIcon;
    private int settlingColor;
    private int settlingBackdropColor;
    private float settlingBackdropAlpha;
    private final LiquidDragRelease dragRelease = new LiquidDragRelease();

    // 弹簧
    private final SpringValue indicatorX = new SpringValue(0f);
    private final SpringValue corePulse = new SpringValue(0f);
    private final SpringValue editT = new SpringValue(0f);
    private final SpringValue coreSpin = new SpringValue(0f);
    private final SpringValue dragLift = new SpringValue(0f);
    private final SpringValue dragSettle = new SpringValue(1f);
    private final SpringValue[] press = new SpringValue[SLOT_COUNT];
    private final SpringValue[] selectT = new SpringValue[SLOT_COUNT];
    private final SpringValue[] shiftOut = new SpringValue[SLOT_COUNT];


    private final Drawable[] iconCache = new Drawable[SLOT_COUNT];
    private final String[] iconCacheId = new String[SLOT_COUNT];

    private final ExploreByTouchHelper accessibilityHelper = new ExploreByTouchHelper(this) {
        @Override
        protected int getVirtualViewAt(float x, float y) {
            if (hitCore(x, y)) return VIRTUAL_ID_CORE;
            int slot = hitSlot(x, y);
            return slot == NONE ? ExploreByTouchHelper.INVALID_ID : slot;
        }

        @Override
        protected void getVisibleVirtualViews(java.util.List<Integer> virtualViewIds) {
            // Follow the visual order around the center button: left pair, core, right pair.
            virtualViewIds.add(VIRTUAL_ID_SLOT_0);
            virtualViewIds.add(VIRTUAL_ID_SLOT_1);
            virtualViewIds.add(VIRTUAL_ID_CORE);
            virtualViewIds.add(VIRTUAL_ID_SLOT_2);
            virtualViewIds.add(VIRTUAL_ID_SLOT_3);
        }

        @Override
        protected void onPopulateNodeForHost(@NonNull AccessibilityNodeInfoCompat node) {
            super.onPopulateNodeForHost(node);
            node.setClassName("android.view.ViewGroup");
            node.setContentDescription("常用导航栏");
        }

        @Override
        protected void onPopulateNodeForVirtualView(int virtualViewId,
                                                     @NonNull AccessibilityNodeInfoCompat node) {
            if (virtualViewId == VIRTUAL_ID_CORE) {
                Rect bounds = coreAccessibilityBounds();
                node.setBoundsInParent(bounds);
                node.setClassName("android.widget.Button");
                node.setContentDescription(coreAccessibilityLabel());
                node.setClickable(true);
                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
                if (!editing) {
                    node.setLongClickable(true);
                    node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK);
                }
                return;
            }
            if (virtualViewId < VIRTUAL_ID_SLOT_0 || virtualViewId > VIRTUAL_ID_SLOT_3) {
                node.setBoundsInParent(new Rect());
                node.setContentDescription("");
                return;
            }

            int slot = virtualViewId;
            Entry entry = entries[slot];
            node.setBoundsInParent(slotAccessibilityBounds(slot));
            node.setClassName("android.widget.RadioButton");
            node.setCheckable(true);
            boolean selected = selectionEnabled && selectedSlot == slot && entry != null;
            node.setChecked(selected);
            node.setSelected(selected);
            node.setClickable(true);
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
            if (!editing) {
                node.setLongClickable(true);
                node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK);
            }
            String position = "第" + (slot + 1) + "个常用槽位";
            if (entry == null) {
                node.setContentDescription(position + "，空，点按添加功能");
            } else {
                String label = entry.label == null || entry.label.length() == 0
                        ? "功能" : entry.label.toString();
                node.setContentDescription(position + "，" + label + (selected ? "，已选中" : ""));
            }

            if (editing && entry != null) {
                if (slot > 0) addAction(node, ACCESSIBILITY_ACTION_MOVE_LEFT, "移到左侧槽位");
                if (slot < SLOT_COUNT - 1) addAction(node, ACCESSIBILITY_ACTION_MOVE_RIGHT, "移到右侧槽位");
                addAction(node, ACCESSIBILITY_ACTION_REMOVE_SLOT, "移出常用栏");
            }
        }

        @Override
        protected boolean onPerformActionForVirtualView(int virtualViewId, int action,
                                                         @Nullable Bundle arguments) {
            if (virtualViewId == VIRTUAL_ID_CORE) {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    if (editing) setEditing(false);
                    else if (listener != null) listener.onCoreClick();
                    else return false;
                    return true;
                }
                if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK && !editing) {
                    setEditing(true);
                    return true;
                }
                return false;
            }
            if (virtualViewId < VIRTUAL_ID_SLOT_0 || virtualViewId > VIRTUAL_ID_SLOT_3) return false;
            int slot = virtualViewId;
            if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK && !editing) {
                setEditing(true);
                return true;
            }
            if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                if (getWidth() <= 0 || getHeight() <= 0) return false;
                Rect bounds = slotAccessibilityBounds(slot);
                handleTap(bounds.exactCenterX(), bounds.exactCenterY());
                notifyAccessibilityStateChanged();
                return true;
            }
            if (!editing || entries[slot] == null) return false;
            if (action == ACCESSIBILITY_ACTION_MOVE_LEFT && slot > 0) {
                return performAccessibleDrop(slot, slot - 1);
            }
            if (action == ACCESSIBILITY_ACTION_MOVE_RIGHT && slot < SLOT_COUNT - 1) {
                return performAccessibleDrop(slot, slot + 1);
            }
            if (action == ACCESSIBILITY_ACTION_REMOVE_SLOT) return performAccessibleDrop(slot, DROP_REMOVE);
            return false;
        }
    };

    private final Runnable enterEditRunnable = () -> {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID || movedBeyondSlop || editing) return;
        longPressConsumed = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        setEditing(true);
        if (downSlot != NONE && entries[downSlot] != null) {
            beginDrag(downSlot, downX, downY);
        }
    };

    public LiquidBottomBar(Context context) {
        this(context, null);
    }

    public LiquidBottomBar(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidBottomBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        barHeight = dim(R.dimen.lbar_height);
        barMaxWidth = dim(R.dimen.lbar_max_width);
        cornerRadius = dim(R.dimen.lbar_radius);
        strokeWidth = dim(R.dimen.lbar_stroke_width);
        coreDiameter = dim(R.dimen.lbar_core_diameter);
        coreDiameterEdit = dim(R.dimen.lbar_core_diameter_edit);
        iconSize = dim(R.dimen.lbar_icon_size);
        labelSize = dim(R.dimen.lbar_label_size);
        labelGap = dim(R.dimen.lbar_label_gap);
        indicatorInset = dim(R.dimen.lbar_indicator_inset);
        indicatorRadius = dim(R.dimen.lbar_indicator_radius);
        sideMargin = dim(R.dimen.lbar_side_margin);
        coreBulge = Math.max(0f, (coreDiameter - barHeight) / 2f);
        dragLiftPx = dim(R.dimen.lbar_drag_lift);
        dragShadowDy = dim(R.dimen.lbar_drag_shadow_dy);
        touchSlop = TOUCH_SLOP_DP * getResources().getDisplayMetrics().density;

        selectedColor = ContextCompat.getColor(context, R.color.brand_green);
        unselectedColor = ContextCompat.getColor(context, R.color.text_secondary);
        coreIconColor = ContextCompat.getColor(context, R.color.lbar_core_icon);
        indicatorColor = resolveIndicatorColor();
        editingIndicatorColor = ContextCompat.getColor(context, isNightMode()
                ? R.color.lbar_indicator_edit_night : R.color.lbar_indicator_edit_light);
        dragIndicatorColor = ContextCompat.getColor(context, isNightMode()
                ? R.color.lbar_drag_indicator_night : R.color.lbar_drag_indicator_light);
        dropHintColor = ContextCompat.getColor(context, isNightMode()
                ? R.color.lbar_drop_hint_night : R.color.lbar_drop_hint_light);
        emptyHintColor = ContextCompat.getColor(context, R.color.lbar_empty_hint);

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidBottomBar);
            mixLevel = a.getInt(R.styleable.LiquidBottomBar_lbMixLevel, mixLevel);
            showOutline = a.getBoolean(R.styleable.LiquidBottomBar_lbShowOutline, showOutline);
            bcColorOverride = a.getColor(R.styleable.LiquidBottomBar_lbBcColor, 0);
            selectedColor = a.getColor(R.styleable.LiquidBottomBar_lbSelectedColor, selectedColor);
            unselectedColor = a.getColor(R.styleable.LiquidBottomBar_lbUnselectedColor, unselectedColor);
            a.recycle();
        }

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setDither(true);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(strokeWidth);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        // 当前控件复刻 BC 路径，描边应按普通覆盖绘制。PLUS 会叠亮抗锯齿边缘，产生颗粒感。
        setSrcOver(strokePaint);

        indicatorPaint.setStyle(Paint.Style.FILL);
        dropHintPaint.setStyle(Paint.Style.STROKE);
        dropHintPaint.setStrokeWidth(Math.max(1f, strokeWidth));

        labelPaint.setTextSize(labelSize);
        labelPaint.setTypeface(Typeface.DEFAULT);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setAntiAlias(true);

        coreIconPaint.setStyle(Paint.Style.STROKE);
        coreIconPaint.setStrokeWidth(dim(R.dimen.lbar_core_icon_stroke));
        coreIconPaint.setStrokeCap(Paint.Cap.ROUND);
        coreIconPaint.setColor(coreIconColor);

        coreFillPaint.setStyle(Paint.Style.FILL);
        coreFillPaint.setColor(resolveCoreFillColor());

        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStrokeWidth(dim(R.dimen.lbar_dash_width));
        dashPaint.setStrokeCap(Paint.Cap.ROUND);
        dashPaint.setColor(emptyHintColor);
        dashPaint.setPathEffect(new android.graphics.DashPathEffect(
                new float[]{dim(R.dimen.lbar_dash_len), dim(R.dimen.lbar_dash_gap)}, 0f));

        for (int i = 0; i < SLOT_COUNT; i++) {
            press[i] = new SpringValue(0f);
            selectT[i] = new SpringValue(0f);
            shiftOut[i] = new SpringValue(0f);
            press[i].setListener(v -> invalidate());
            selectT[i].setListener(v -> invalidate());
            shiftOut[i].setListener(v -> invalidate());
            iconCacheId[i] = null;
        }

        indicatorX.setListener(v -> {
            updateCorePulse();
            invalidate();
        });
        corePulse.setListener(v -> invalidate());
        editT.setListener(v -> {
            strokeShader = null;
            updateGeometry();
            invalidate();
        });
        coreSpin.setListener(v -> invalidate());
        dragLift.setListener(v -> invalidate());
        dragSettle.setListener(v -> {
            if (v >= 1f && dragSettle.isIdle()) clearSettlingVisual();
            invalidate();
        });

        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper);

        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                applyOutline(outline);
            }
        });
        setElevation(dim(R.dimen.lbar_shadow_elevation));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Suppress the all-around ambient halo; keep only a light cast shadow below.
            setOutlineAmbientShadowColor(Color.TRANSPARENT);
            setOutlineSpotShadowColor(Color.argb(110, 35, 48, 41));
        }
    }

    private void applyOutline(Outline outline) {
        if (mergedPath.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                outline.setPath(mergedPath);
                return;
            } catch (RuntimeException ignored) {
                // 非凸路径会抛异常，退化为圆角矩形
            }
        }
        float r = Math.min(cornerRadius, capsuleRect.height() / 2f);
        outline.setRoundRect(0, (int) coreBulge, getWidth(),
                (int) (getHeight() - coreBulge), r);
    }

    // ==================================================================
    // 对外 API
    // ==================================================================

    public void setListener(@Nullable Listener l) {
        this.listener = l;
    }

    /** 一次性灌入 4 个槽位，null 表示空槽。 */
    public void setSlots(@Nullable String[] featureIds, @Nullable CharSequence[] labels,
                         @Nullable int[] iconResIds) {
        clearDragInteraction();
        String[] ids = featureIds == null ? new String[0] : featureIds;
        for (int i = 0; i < SLOT_COUNT; i++) {
            String id = i < ids.length ? ids[i] : null;
            if (id == null) {
                entries[i] = null;
            } else {
                CharSequence label = labels != null && i < labels.length && labels[i] != null
                        ? labels[i] : "";
                int res = iconResIds != null && i < iconResIds.length ? iconResIds[i] : 0;
                entries[i] = new Entry(id, label, res);
            }
            resetIconCache(i);
        }
        if (selectedSlot < 0 || selectedSlot >= SLOT_COUNT || entries[selectedSlot] == null) {
            if (selectionEnabled) selectedSlot = firstNonEmptySlot();
        }
        strokeShader = null;
        snapSelection();
        invalidate();
        notifyAccessibilityStateChanged();
    }

    /** 只更新某个槽位（空槽补位用）。 */
    public void setSlot(int index, @Nullable String featureId, @Nullable CharSequence label,
                        int iconResId) {
        if (index < 0 || index >= SLOT_COUNT) return;
        clearDragInteraction();
        entries[index] = featureId == null ? null : new Entry(featureId, label, iconResId);
        resetIconCache(index);
        if (index == selectedSlot && entries[index] == null && selectionEnabled) {
            selectedSlot = firstNonEmptySlot();
            snapSelection();
        }
        invalidate();
        notifyAccessibilityStateChanged();
    }

    @Nullable
    public String getSlotFeatureId(int index) {
        if (index < 0 || index >= SLOT_COUNT) return null;
        return entries[index] == null ? null : entries[index].featureId;
    }

    @NonNull
    public String[] getSlotFeatureIds() {
        String[] ids = new String[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            ids[i] = entries[i] == null ? null : entries[i].featureId;
        }
        return ids;
    }

    private static void addAction(@NonNull AccessibilityNodeInfoCompat node,
                                  int actionId, @NonNull String label) {
        node.addAction(new AccessibilityNodeInfoCompat.AccessibilityActionCompat(actionId, label));
    }

    private String coreAccessibilityLabel() {
        if (editing) return "退出导航编辑";
        return panelOpen ? "关闭所有功能" : "打开所有功能";
    }

    private Rect coreAccessibilityBounds() {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f + currentCoreOffsetY();
        float minHalfTarget = accessibilityMinHalfTarget();
        float halfW = Math.max(currentCoreRadiusX() + strokeWidth, minHalfTarget);
        float halfH = Math.max(currentCoreRadiusY() + strokeWidth, minHalfTarget);
        int left = Math.max(0, Math.round(cx - halfW));
        int top = Math.max(0, Math.round(cy - halfH));
        int right = Math.min(getWidth(), Math.round(cx + halfW));
        int bottom = Math.min(getHeight(), Math.round(cy + halfH));
        return new Rect(left, top, right, bottom);
    }

    private Rect slotAccessibilityBounds(int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) return new Rect();
        float center = slotCenterX(slot);
        float halfWidth = tabWidth() / 2f;
        float centerY = capsuleRect.isEmpty() ? getHeight() / 2f : capsuleRect.centerY();
        float halfHeight = capsuleRect.isEmpty()
                ? Math.max(accessibilityMinHalfTarget(), getHeight() / 2f)
                : Math.max(accessibilityMinHalfTarget(), capsuleRect.height() / 2f);
        int left = Math.max(0, Math.round(center - halfWidth));
        int top = Math.max(0, Math.round(centerY - halfHeight));
        int right = Math.min(getWidth(), Math.round(center + halfWidth));
        int bottom = Math.min(getHeight(), Math.round(centerY + halfHeight));
        return new Rect(left, top, right, bottom);
    }

    private float accessibilityMinHalfTarget() {
        return 24f * getResources().getDisplayMetrics().density;
    }

    /** Use the same swap/removal commit path as a drag so preference persistence stays centralized. */
    private boolean performAccessibleDrop(int from, int to) {
        if (!editing || from < 0 || from >= SLOT_COUNT || entries[from] == null) return false;
        if (to != DROP_REMOVE && (to < 0 || to >= SLOT_COUNT || from == to)) return false;
        armDrag(from, slotCenterX(from), capsuleRect.centerY());
        dragArmed = true;
        dropTarget = to;
        commitDrop();
        notifyAccessibilityStateChanged();
        return true;
    }

    private void notifyAccessibilityStateChanged() {
        accessibilityHelper.invalidateRoot();
    }

    /** 外部把选中态同步进来。传 null 表示当前页面不对应任何 tab（全部高亮取消）。 */
    public void setSelectedFeature(@Nullable String featureId) {
        int target = NONE;
        if (featureId != null) {
            for (int i = 0; i < SLOT_COUNT; i++) {
                if (entries[i] != null && entries[i].featureId.equals(featureId)) {
                    target = i;
                    break;
                }
            }
        }
        if (target == NONE) {
            selectionEnabled = false;
            for (int i = 0; i < SLOT_COUNT; i++) selectT[i].animateTo(0f, 320f, 0.9f);
            invalidate();
            notifyAccessibilityStateChanged();
            return;
        }
        boolean wasDisabled = !selectionEnabled;
        selectionEnabled = true;
        if (target == selectedSlot && !wasDisabled) {
            invalidate();
            return;
        }
        selectedSlot = target;
        indicatorX.animateTo(slotCenterX(target), SPRING_STIFFNESS, DAMPING_RELEASE);
        for (int i = 0; i < SLOT_COUNT; i++) {
            selectT[i].animateTo(i == target ? 1f : 0f, 320f, 0.9f);
        }
        invalidate();
        notifyAccessibilityStateChanged();
    }

    public void setSelectionEnabled(boolean enabled) {
        selectionEnabled = enabled;
        if (!enabled) {
            for (int i = 0; i < SLOT_COUNT; i++) selectT[i].animateTo(0f, 320f, 0.9f);
        }
        invalidate();
        notifyAccessibilityStateChanged();
    }

    public boolean isEditing() {
        return editing;
    }

    public void setEditing(boolean value) {
        if (editing == value) return;
        if (!value) {
            cancelDrag();
            releasePress();
        }
        editing = value;
        // 先取出"这一轮是否改过"再清零，否则回调里永远拿到 false
        boolean changedThisRound = editChanged;
        if (!value) editChanged = false;
        removeCallbacks(enterEditRunnable);
        editT.animateTo(value ? 1f : 0f, SPRING_STIFFNESS, 0.82f);
        updateCoreSpin();
        if (value) startBreathing(); else stopBreathing();
        if (listener != null) listener.onEditModeChanged(value);
        if (!value && listener != null) listener.onEditModeFinished(changedThisRound);
        invalidate();
        notifyAccessibilityStateChanged();
    }

    /**
     * 功能面板是否展开。展开时熔核旋成 ×，与"编辑态"共用同一套形态，
     * 因为这两个状态下点击熔核都表示"退出"。
     */
    public void setCoreExpanded(boolean expanded) {
        if (panelOpen == expanded) return;
        panelOpen = expanded;
        updateCoreSpin();
        invalidate();
        notifyAccessibilityStateChanged();
    }

    private void updateCoreSpin() {
        coreSpin.animateTo(panelOpen || editing ? 1f : 0f, 500f, 1f);
    }

    /** 返回键 / 点击外部：编辑态先吞掉返回。 */
    public boolean handleBackPressed() {
        if (!editing) return false;
        setEditing(false);
        return true;
    }

    /** 当前是否正在拖拽某个槽位（供外部屏蔽侧滑）。 */
    public boolean isDragging() {
        return dragSlot != NONE;
    }

    /** 外部已经代为保存时调用，避免退出编辑态时重复提交。 */
    public void clearEditFlag() {
        editChanged = false;
    }

    // ==================================================================
    // 测量 / 几何
    // ==================================================================

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int desiredW = (int) Math.min(barMaxWidth, screenW - 2 * sideMargin);
        int width = resolveSize(desiredW, widthMeasureSpec);
        int height = resolveSize((int) (barHeight + 2 * coreBulge + strokeWidth * 2),
                heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w == 0 || h == 0) return;
        float inset = strokeWidth / 2f;
        float vPad = coreBulge + strokeWidth;
        capsuleRect.set(inset, vPad, w - inset, h - vPad);
        float r = Math.min(cornerRadius, capsuleRect.height() / 2f);
        capsulePath.reset();
        capsulePath.addRoundRect(capsuleRect, r, r, Path.Direction.CW);
        updateGeometry();
        strokeShader = null;
        snapSelection();
    }

    private void updateGeometry() {
        float t = editT.get();
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        // 熔核是正圆：直径独立于胶囊高度，上下各留一点白，看起来才是"嵌在胶囊里"，
        // 而不是把胶囊从中间切断。
        // （旧实现让 ry = (barHeight + coreBulge)/2，核高度被胶囊撑满，
        //   直径缩小时会变成竖椭圆，上下直接顶到胶囊边线。）
        float rx = lerp(coreDiameter / 2f, coreDiameterEdit / 2f, t);
        float ry = rx;
        float dy = 0f;
        coreRect.set(cx - rx, cy + dy - ry, cx + rx, cy + dy + ry);
        corePath.reset();
        corePath.addOval(coreRect, Path.Direction.CW);

        // 20 段高光是"居中"描在路径上的，只挖到 r 的话每条描边还会剩半个笔宽露在外面；
        // 挖洞用的路径比熔核大半个笔宽再多半像素，吃掉抗锯齿。
        float pad = strokeWidth * 0.5f + 0.5f;
        coreRect.set(cx - rx - pad, cy + dy - ry - pad, cx + rx + pad, cy + dy + ry + pad);
        coreClipPath.reset();
        coreClipPath.addOval(coreRect, Path.Direction.CW);

        mergedPath.reset();
        mergedPath.op(capsulePath, corePath, Path.Op.UNION);
        invalidateOutline();

        int key = Math.round(rx * 10f) * 31 + Math.round(ry * 10f);
        if (key != shaderCoreKey) {
            shaderCoreKey = key;
            strokeShader = null;
        }
    }

    private float contentWidth() {
        return getWidth() - strokeWidth;
    }

    private float tabWidth() {
        return Math.max(0f, (contentWidth() - coreDiameter) / (float) SLOT_COUNT);
    }

    private float slotCenterX(int index) {
        if (index < 0 || index >= SLOT_COUNT) return getWidth() / 2f;
        float tabW = tabWidth();
        float coreHalf = coreDiameter / 2f;
        if (index < 2) {
            return strokeWidth / 2f + tabW * (index + 0.5f);
        }
        return getWidth() / 2f + coreHalf + tabW * (index - 2 + 0.5f);
    }

    private float currentCoreRadiusX() {
        return lerp(coreDiameter / 2f, coreDiameterEdit / 2f, editT.get());
    }

    private float currentCoreRadiusY() {
        // 正圆：纵半径跟横半径走。旧实现用 (barHeight + coreBulge) / 2，
        // 只要直径小于胶囊高度就会变成竖椭圆，视觉上像被拉长的胶囊。
        return currentCoreRadiusX();
    }

    private float currentCoreOffsetY() {
        return 0f;
    }

    private float indicatorFullWidth() {
        return Math.max(0f, tabWidth() - 2 * indicatorInset);
    }

    private float indicatorHeight() {
        return Math.max(0f, capsuleRect.height() - 2 * indicatorInset);
    }

    // ==================================================================
    // 绘制
    // ==================================================================

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() == 0 || getHeight() == 0) return;
        drawBackdrop(canvas);
        drawIndicator(canvas);
        drawSlots(canvas);
        drawCore(canvas);
        drawDragLayer(canvas);
    }

    @Override
    public boolean dispatchHoverEvent(MotionEvent event) {
        return accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
    }

    private void drawBackdrop(Canvas canvas) {
        fillPaint.setColor(resolveBcColor());
        canvas.drawPath(mergedPath, fillPaint);

        // One light source at the upper left: bright rim above, faint shade below.
        if (!showOutline) return;
        ensureShader();
        if (strokeShader == null) return;
        strokePaint.setShader(strokeShader);
        strokePaint.setAlpha(255);
        int restore = canvas.save();
        if (!coreClipPath.isEmpty()) canvas.clipOutPath(coreClipPath);
        canvas.drawPath(mergedPath, strokePaint);
        canvas.restoreToCount(restore);
        strokePaint.setShader(null);
    }

    /**
     * 指示器。宽度按与熔核的接近程度收窄 —— 选中态从左半边跳到右半边时，
     * 会像液体穿过柱子一样被"挤"一下，同时熔核胀大回应。
     */
    private void drawIndicator(Canvas canvas) {
        if (!selectionEnabled) return;
        if (selectedSlot < 0 || selectedSlot >= SLOT_COUNT) return;
        if (dragSlot != NONE && dragArmed) return;
        float focusAlpha = 1f;
        if (settlingSlot != NONE) {
            // A selected release carries its own plate all the way home. For a different
            // item, restore the real page selection only after the picked plate recedes.
            if (settlingSlot == selectedSlot) return;
            focusAlpha = clampF((dragSettle.get() - 0.65f) / 0.35f, 0f, 1f);
            if (focusAlpha <= 0f) return;
        }
        float contentScale = lerp(1f, EDIT_CONTENT_SCALE, clampF(editT.get(), 0f, 1f));
        float fullW = indicatorFullWidth() * contentScale;
        float h = indicatorHeight() * contentScale;
        if (fullW <= 0f || h <= 0f) return;

        float x = indicatorX.isIdle() ? slotCenterX(selectedSlot) : indicatorX.get();
        float squeeze = coreSqueeze(x);
        float w = Math.max(coreDiameter * 0.44f * contentScale, fullW * (1f - 0.25f * squeeze));
        float r = Math.min(indicatorRadius * contentScale, h / 2f);
        float top = capsuleRect.centerY() + slotBreath(selectedSlot) - h / 2f;
        scratch.set(x - w / 2f, top, x + w / 2f, top + h);

        // Keep the resting mint opaque so page content cannot muddy the selected plate.
        int color = currentIndicatorColor();
        indicatorPaint.setColor(ColorUtils.setAlphaComponent(color,
                Math.round(Color.alpha(color) * focusAlpha)));
        canvas.drawRoundRect(scratch, r, r, indicatorPaint);
    }

    /** 0 = 与熔核无重叠，1 = 完全落在熔核上。 */
    private float coreSqueeze(float indicatorCenterX) {
        float fullW = indicatorFullWidth();
        float contact = currentCoreRadiusX() + fullW / 2f;
        if (contact <= 0f) return 0f;
        float d = Math.abs(indicatorCenterX - getWidth() / 2f);
        float t = 1f - Math.min(1f, d / contact);
        return t * t;
    }

    private void updateCorePulse() {
        if (!selectionEnabled || editing) {
            if (corePulse.get() > 0.01f) corePulse.animateTo(0f, 320f, 0.9f);
            return;
        }
        float squeeze = coreSqueeze(indicatorX.get());
        if (Math.abs(corePulse.get() - squeeze) > 0.02f) {
            corePulse.animateTo(squeeze, 650f, 1f);
        }
    }

    private void drawSlots(Canvas canvas) {
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (i == dragSlot && dragArmed) continue;
            if (i == settlingSlot) continue;
            drawSlot(canvas, i, slotCenterX(i) + shiftOut[i].get(), false);
        }
    }

    /**
     * @param lifted true 表示这是"被手指捏住"的那一项（放大 + 投影 + 上浮）
     */
    private void drawSlot(Canvas canvas, int index, float cx, boolean lifted) {
        Entry entry = entries[index];
        float cy = getHeight() / 2f;

        if (entry == null) {
            if (editing) drawEmptySlot(canvas, cx);
            return;
        }

        float pressT = press[index].isIdle() ? 0f : press[index].get();
        float baseScale = lerp(1f, EDIT_CONTENT_SCALE, editT.get());
        float lift = lifted ? clampF(dragLift.get(), 0f, 1f) : 0f;
        float scale = lifted ? lerp(baseScale, DRAG_SCALE, lift)
                : baseScale * (1f + (SCALE_PRESS - 1f) * pressT);
        int color = slotContentColor(index, lifted);
        float contentY = cy + slotBreath(index) - lift * dragLiftPx;
        if (lifted) {
            drawEntry(canvas, entry, obtainIcon(index), cx, contentY, scale, color, 1f,
                    ColorUtils.blendARGB(currentIndicatorColor(), dragIndicatorColor, lift),
                    selectionEnabled && index == selectedSlot ? 1f : lift);
        } else {
            drawEntry(canvas, entry, obtainIcon(index), cx, contentY, scale, color, 1f);
        }

        // 编辑态在图标上方点一个"可拖拽"把手
        if (!lifted && editing) {
            float a = clampF((editT.get() - 0.45f) / 0.55f, 0f, 1f);
            if (a > 0.01f) {
                solidPaint.setColor(ColorUtils.setAlphaComponent(color, (int) (140 * a)));
                canvas.drawCircle(cx, cy - (iconSize * 0.5f + dim(R.dimen.lbar_grip_offset)),
                        dim(R.dimen.lbar_grip_dot) / 2f, solidPaint);
            }
        }
    }

    private float slotBreath(int index) {
        if (!editing || editT.get() <= 0.05f) return 0f;
        return (float) Math.sin(SystemClock.uptimeMillis() / 520.0 + index * 1.35)
                * 1.6f * editT.get();
    }

    private int slotContentColor(int index, boolean lifted) {
        // Pickup is a visual focus, independent of the page's actual selectedSlot.
        if (lifted) return selectedColor;
        float selectedT = selectT[index].isIdle()
                ? (selectionEnabled && index == selectedSlot ? 1f : 0f)
                : selectT[index].get();
        return ColorUtils.blendARGB(unselectedColor, selectedColor, clampF(selectedT, 0f, 1f));
    }

    private void drawEntry(Canvas canvas, Entry entry, @Nullable Drawable icon,
                           float cx, float cy, float scale, int color, float alpha) {
        drawEntry(canvas, entry, icon, cx, cy, scale, color, alpha, Color.TRANSPARENT, 0f);
    }

    private void drawEntry(Canvas canvas, Entry entry, @Nullable Drawable icon,
                           float cx, float cy, float scale, int color, float alpha,
                           int backdropColor, float backdropAlpha) {
        int contentAlpha = clamp(Math.round(255f * alpha), 0, 255);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(scale, scale);

        // The plate uses exactly the content transform, during pickup and release alike.
        float plateAlpha = clampF(alpha * backdropAlpha, 0f, 1f);
        if (plateAlpha > 0f) {
            float w = indicatorFullWidth();
            float h = indicatorHeight();
            float r = Math.min(indicatorRadius, h / 2f);
            scratch.set(-w / 2f, -h / 2f, w / 2f, h / 2f);
            indicatorPaint.setColor(ColorUtils.setAlphaComponent(backdropColor,
                    Math.round(Color.alpha(backdropColor) * plateAlpha)));
            canvas.drawRoundRect(scratch, r, r, indicatorPaint);
        }

        float textH = labelPaint.descent() - labelPaint.ascent();
        float contentH = iconSize + labelGap + textH;
        float top = -contentH / 2f;
        float iconCenterY = top + iconSize / 2f;
        float labelCenterY = top + iconSize + labelGap + textH / 2f;
        float baseline = labelCenterY - (labelPaint.ascent() + labelPaint.descent()) / 2f;
        if (icon != null) {
            int half = (int) (iconSize / 2f);
            icon.setBounds(-half, (int) (iconCenterY - half), half, (int) (iconCenterY + half));
            DrawableCompat.setTint(icon, color);
            icon.setAlpha(contentAlpha);
            icon.draw(canvas);
            icon.setAlpha(255);
        }
        labelPaint.setColor(ColorUtils.setAlphaComponent(color,
                Math.round(Color.alpha(color) * alpha)));
        canvas.drawText(entry.label, 0, entry.label.length(), 0f, baseline, labelPaint);
        canvas.restore();
    }

    private void drawEmptySlot(Canvas canvas, float cx) {
        float w = Math.max(0f, tabWidth() - 2 * indicatorInset);
        float h = indicatorHeight();
        if (w <= 0f || h <= 0f) return;
        float r = Math.min(indicatorRadius, h / 2f);
        float top = capsuleRect.centerY() - h / 2f;
        scratch.set(cx - w / 2f, top, cx + w / 2f, top + h);

        dashPath.reset();
        dashPath.addRoundRect(scratch, r, r, Path.Direction.CW);
        int a = (int) (200 * editT.get());
        dashPaint.setAlpha(a);
        canvas.drawPath(dashPath, dashPaint);

        float arm = dim(R.dimen.lbar_empty_plus_arm);
        // 空槽的 + 画在白色胶囊上，必须用暗色；熔核的 + 现在是白的，不能共用同一套色
        coreIconPaint.setColor(emptyHintColor);
        coreIconPaint.setAlpha((int) (a * 0.8f));
        float cy = capsuleRect.centerY();
        canvas.drawLine(cx - arm, cy, cx + arm, cy, coreIconPaint);
        canvas.drawLine(cx, cy - arm, cx, cy + arm, coreIconPaint);
        coreIconPaint.setAlpha(255);
        coreIconPaint.setColor(coreIconColor);
    }

    /** 中央熔核：嵌在胶囊内的品牌绿圆核，+ 随编辑态旋成 ×。 */
    private void drawCore(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float rx = currentCoreRadiusX();
        float ry = currentCoreRadiusY();
        float oy = currentCoreOffsetY();
        float pulse = corePulse.get();
        float t = editT.get();

        ensureHaloShaders();

        // 投影裁剪在「胶囊 ∪ 熔核」里：影子只落在胶囊表面，
        // 不会糊到胶囊下面的页面上去，否则底部会多出一块脏印。
        canvas.save();
        canvas.clipPath(mergedPath);

        // 1) Cast the shadow down and right so the lit edge stays clean.
        float shadowDy = dim(R.dimen.lbar_core_shadow_dy) * lerp(1f, 0.45f, t);
        shadowPaint.setShader(shadowShader);
        drawSoftCircle(canvas, cx + shadowDy * 0.6f, cy + oy + shadowDy,
                rx * CORE_SHADOW_SPREAD, ry * CORE_SHADOW_SPREAD,
                shadowPaint, lerp(1f, 0.6f, t));
        shadowPaint.setShader(null);
        shadowPaint.setAlpha(255);

        canvas.restore();

        // 2) 熔核本体：左上亮、右下深，与投影方向一致。
        //    半径只多给 0.5px 吃掉抗锯齿，不做外扩 ——
        //    外扩会在珠子与胶囊上边线的交界处顶出一个白色小台阶。
        float rxo = rx + 0.5f;
        float ryo = ry + 0.5f;
        coreFillPaint.setShader(coreGradient);
        canvas.save();
        canvas.translate(cx, cy + oy);
        canvas.scale(rxo / HALO_UNIT, ryo / HALO_UNIT);
        canvas.drawCircle(0f, 0f, HALO_UNIT, coreFillPaint);
        canvas.restore();
        coreFillPaint.setShader(null);

        // 3) The core needs no extra ring; its shading defines the edge.

        // 4) + → ×：整组旋转 45°，+ 自然成为 ×。图标与圆核同心。
        float arm = rx * lerp(CORE_ARM_RATIO, 0.26f, t);
        float bump = 1f + 0.02f * pulse;
        canvas.save();
        canvas.rotate(coreSpin.get() * 45f, cx, cy);
        canvas.scale(bump, bump, cx, cy);
        coreIconPaint.setAlpha((int) (255 * lerp(1f, 0.94f, t)));
        canvas.drawLine(cx - arm, cy, cx + arm, cy, coreIconPaint);
        canvas.drawLine(cx, cy - arm, cx, cy + arm, coreIconPaint);
        coreIconPaint.setAlpha(255);
        canvas.restore();
    }

    /**
     * 用"单位半径渐变 + canvas 缩放"画一个椭圆软边圆：
     * Shader 只按 {@link #HALO_UNIT} 建一次，尺寸变化靠矩阵搞定，动画期间零重建。
     */
    private void drawSoftCircle(Canvas canvas, float cx, float cy, float rx, float ry,
                                Paint paint, float alphaScale) {
        paint.setAlpha(clamp((int) (255 * alphaScale), 0, 255));
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(rx / HALO_UNIT, ry / HALO_UNIT);
        canvas.drawCircle(0f, 0f, HALO_UNIT, paint);
        canvas.restore();
    }

    /**
     * 超流体描边用 SRC_OVER，不是 PLUS。
     *
     * 原厂 OSLiquidDrawable 有两条绘制路径：drawOpenGlassEffect（仅 SA/GL 平台）会按
     * strokePlatformDecision().applyPlusBlend 决定是否 PLUS；而默认的 drawBCPlatFormBg
     * 里写死 setBlendMode(null)，也就是 SRC_OVER。横胶囊底栏走的是后者。
     *
     * PLUS 是叠加：白描边会把底下的白胶囊、暗边一起加亮，边缘抗锯齿处又按覆盖率
     * 部分叠加，放大后就是明暗不匀的颗粒。SRC_OVER 是按 alpha 正常覆盖，
     * 白描边只会在胶囊上"提亮一层"，不会溢出，也不会和暗边打架。
     */
    private static void setSrcOver(Paint paint) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            paint.setBlendMode(android.graphics.BlendMode.SRC_OVER);
        } else {
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_OVER));
        }
    }

    private void drawDragLayer(Canvas canvas) {
        float cy = capsuleRect.centerY();
        boolean dragging = dragSlot != NONE && dragArmed && entries[dragSlot] != null;
        if (!dragging && settlingSlot == NONE) return;

        // A light outline marks the destination without competing with the picked plate.
        if (dragging && dropTarget >= 0 && dropTarget != dragSlot) {
            float tx = slotCenterX(dropTarget);
            float baseScale = lerp(1f, EDIT_CONTENT_SCALE, clampF(editT.get(), 0f, 1f));
            float tw = indicatorFullWidth() * baseScale;
            float th = indicatorHeight() * baseScale;
            float r = Math.min(indicatorRadius * baseScale, th / 2f);
            dropHintPaint.setColor(ColorUtils.setAlphaComponent(dropHintColor,
                    Math.round(Color.alpha(dropHintColor) * clampF(dragLift.get(), 0f, 1f))));
            scratch.set(tx - tw / 2f, cy - th / 2f, tx + tw / 2f, cy + th / 2f);
            canvas.drawRoundRect(scratch, r, r, dropHintPaint);
        }

        if (dragging) {
            float lift = clampF(dragLift.get(), 0f, 1f);
            float contentY = getHeight() / 2f + slotBreath(dragSlot) - lift * dragLiftPx;
            drawDragShadow(canvas, dragX, contentY, lift, 1f);
            drawSlot(canvas, dragSlot, dragX, true);
        } else if (settlingEntry != null) {
            float t = clampF(dragSettle.get(), 0f, 1f);
            boolean removing = settlingSlot == DROP_REMOVE;
            float baseScale = lerp(1f, EDIT_CONTENT_SCALE, editT.get());
            dragRelease.update(t, slotCenterX(settlingSlot),
                    getHeight() / 2f + (removing ? 0f : slotBreath(settlingSlot)), baseScale);
            int color = removing ? settlingColor
                    : ColorUtils.blendARGB(settlingColor, slotContentColor(settlingSlot, false), t);
            boolean restsSelected = !removing && selectionEnabled && settlingSlot == selectedSlot;
            int backdropColor = removing ? settlingBackdropColor
                    : ColorUtils.blendARGB(settlingBackdropColor, currentIndicatorColor(), t);
            float backdropAlpha = removing ? settlingBackdropAlpha
                    : lerp(settlingBackdropAlpha, restsSelected ? 1f : 0f, t);
            drawDragShadow(canvas, dragRelease.getX(), dragRelease.getY(),
                    dragRelease.getLift(), dragRelease.getAlpha());
            drawEntry(canvas, settlingEntry, settlingIcon, dragRelease.getX(), dragRelease.getY(),
                    dragRelease.getScale(), color, dragRelease.getAlpha(),
                    backdropColor, backdropAlpha);
        }
    }

    private void drawDragShadow(Canvas canvas, float cx, float cy, float lift, float alpha) {
        if (lift <= 0f || alpha <= 0f) return;
        ensureHaloShaders();
        // Hardware Canvas supports this cached gradient on every API level. The former
        // P+ path had no blur and drew an opaque-looking rounded tray beneath the icon.
        float dy = dragShadowDy * lift;
        float rx = Math.max(0f, tabWidth() - indicatorInset) * lerp(0.40f, 0.49f, lift);
        float ry = indicatorHeight() * lerp(0.20f, 0.30f, lift);
        if (rx <= 0f || ry <= 0f) return;
        canvas.save();
        canvas.clipPath(mergedPath);
        shadowPaint.setShader(dragShadowShader);
        drawSoftCircle(canvas, cx + dy * 0.45f, cy + dy, rx, ry,
                shadowPaint, lift * alpha);
        shadowPaint.setShader(null);
        shadowPaint.setAlpha(255);
        canvas.restore();
    }

    // ==================================================================
    // 图标 / 颜色
    // ==================================================================

    @Nullable
    private Drawable obtainIcon(int index) {
        Entry e = entries[index];
        if (e == null || e.iconResId == 0) return null;
        if (iconCache[index] != null && e.featureId.equals(iconCacheId[index])) {
            return iconCache[index];
        }
        Drawable d = ContextCompat.getDrawable(getContext(), e.iconResId);
        if (d != null) d = DrawableCompat.wrap(d).mutate();
        iconCache[index] = d;
        iconCacheId[index] = e.featureId;
        return d;
    }

    private void resetIconCache(int index) {
        if (index < 0 || index >= SLOT_COUNT) return;
        iconCache[index] = null;
        iconCacheId[index] = null;
    }

    private boolean isNightMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /** 编辑态把底衬降一档，透出后面的内容，暗示"这一层正在被操作"。 */
    private int effectiveMixLevel() {
        int level = mixLevel;
        if (editT.get() > 0.5f) {
            if (level == MIX_MIDDLE) level = MIX_SMALL;
            else if (level == MIX_BIG) level = MIX_MIDDLE;
        }
        return level;
    }

    @ColorInt
    private int resolveBcColor() {
        if (bcColorOverride != 0) return bcColorOverride;
        boolean night = isNightMode();
        switch (effectiveMixLevel()) {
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
    private int resolveCoreFillColor() {
        return ContextCompat.getColor(getContext(),
                isNightMode() ? R.color.lbar_core_fill_night : R.color.lbar_core_fill_light);
    }

    /** 投影与珠体渐变只在日夜切换时重建一次，动画期间直接复用。 */
    private void ensureHaloShaders() {
        boolean night = isNightMode();
        if (haloShaderReady && haloShaderNight == night) return;

        shadowShader = softRing(ContextCompat.getColor(getContext(),
                night ? R.color.lbar_core_shadow_night : R.color.lbar_core_shadow_light));
        int dragShade = night ? 0x24000000 : 0x1C23382D;
        dragShadowShader = new RadialGradient(0f, 0f, HALO_UNIT,
                new int[]{dragShade, ColorUtils.setAlphaComponent(dragShade, 20),
                        ColorUtils.setAlphaComponent(dragShade, 7),
                        ColorUtils.setAlphaComponent(dragShade, 0)},
                new float[]{0f, 0.35f, 0.70f, 1f}, Shader.TileMode.CLAMP);

        // The core and capsule share an upper-left light source.
        // 坐标用单位半径写死，实际大小由 drawSoftCircle 的缩放负责。
        coreGradient = new LinearGradient(-HALO_UNIT * 0.7f, -HALO_UNIT,
                HALO_UNIT * 0.7f, HALO_UNIT,
                ContextCompat.getColor(getContext(),
                        night ? R.color.lbar_core_top_night : R.color.lbar_core_top_light),
                ContextCompat.getColor(getContext(),
                        night ? R.color.lbar_core_fill_night : R.color.lbar_core_fill_light),
                Shader.TileMode.CLAMP);

        haloShaderNight = night;
        haloShaderReady = true;
    }

    /**
     * Soft fade under the core, without a hard dark ring at the perimeter.
     */
    private static RadialGradient softRing(@ColorInt int color) {
        return new RadialGradient(0f, 0f, HALO_UNIT,
                new int[]{color, color, ColorUtils.setAlphaComponent(color, 0)},
                new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP);
    }

    @ColorInt
    private int resolveIndicatorColor() {
        return ContextCompat.getColor(getContext(),
                isNightMode() ? R.color.lbar_indicator_night : R.color.lbar_indicator_light);
    }

    private int currentIndicatorColor() {
        return ColorUtils.blendARGB(indicatorColor, editingIndicatorColor,
                clampF(editT.get(), 0f, 1f));
    }

    private float dim(int resId) {
        return getResources().getDimension(resId);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float clampF(float v, float min, float max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    // ==================================================================
    // 超流体描边（20 段 SweepGradient）
    // ==================================================================

    private void ensureShader() {
        int w = getWidth();
        int h = getHeight();
        int level = effectiveMixLevel();
        if (strokeShader != null && shaderW == w && shaderH == h
                && shaderLevel == level && shaderNight == isNightMode()) {
            return;
        }
        shaderW = w;
        shaderH = h;
        shaderLevel = level;
        shaderNight = isNightMode();
        boolean night = isNightMode();
        strokeShader = new LinearGradient(0f, 0f, h * 0.65f, h,
                new int[]{night ? 0x40FFFFFF : 0xF2FFFFFF,
                        night ? 0x14FFFFFF : 0x50FFFFFF,
                        night ? 0x12000000 : 0x0A23382D},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
    }

    private SweepGradient buildSweepShader(float width, float height, int level) {
        boolean night = isNightMode();
        float mainPeak;
        float secondaryRatio;
        float gapBrightness;
        if (night) {
            mainPeak = 0.20f;
            secondaryRatio = 0.70f;
            gapBrightness = 0.05f;
        } else if (level == MIX_MIDDLE || level == MIX_BIG) {
            // 采用原厂默认描边资源的低亮度基线。A/B/C 平台白天会按 mixLevel 把它覆盖到
            // 1.0/0.75/0.35，但普通 Android View 走不到那套平台能力；复制该覆盖值会变成硬白边。
            mainPeak = 0.20f;
            secondaryRatio = 0.70f;
            gapBrightness = 0.05f;
        } else if (level == MIX_SMALL) {
            mainPeak = 0.70f;
            secondaryRatio = 0.25f;
            gapBrightness = 0.80f;
        } else {
            mainPeak = 0.40f;
            secondaryRatio = 0.25f;
            gapBrightness = 1.0f;
        }
        // 编辑态提亮暗口，让可操作轮廓更清楚
        if (editT.get() > 0.01f && !night) {
            gapBrightness = lerp(gapBrightness, 0.52f, editT.get());
        }

        float widthHalf = width * 0.5f;
        float heightHalf = height * 0.5f;
        double tau = 6.2831854820251465d;
        float aBottomRight = (float) (Math.atan2(heightHalf, widthHalf) / tau);
        float aBottomLeft = (float) (Math.atan2(heightHalf, -widthHalf) / tau);
        float aTopLeft = (float) ((Math.atan2(-heightHalf, -widthHalf) + tau) / tau);
        float aTopRight = (float) ((Math.atan2(-heightHalf, widthHalf) + tau) / tau);

        float gapSizeRatio = 0.0f;
        float oneMinusTopRight = 1.0f - aTopRight;
        float minEdge = Math.min(Math.min(oneMinusTopRight, aTopRight - aTopLeft),
                Math.min(aTopLeft - aBottomLeft, aBottomLeft - aBottomRight));
        float gap = Math.max(1.0E-4f, minEdge * 0.98f * gapSizeRatio);

        int mainAlpha = Math.round(mainPeak * 255f);
        int secondAlpha = Math.round(secondaryRatio * mainAlpha);
        int gapAlpha = clamp(Math.min(Math.round(255f * gapBrightness), secondAlpha), 0, 255);

        float midFactor = 0.75f;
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

    private static float[] sanitizePositions(float[] raw) {
        float[] out = new float[raw.length];
        float prev = 0f;
        for (int i = 0; i < raw.length; i++) {
            float v = raw[i];
            if (i == 0) v = 0f;
            else if (i == raw.length - 1) v = 1f;
            else {
                if (v <= prev) v = prev + 1e-4f;
                if (v >= 1f) v = 1f - 1e-4f;
            }
            out[i] = v;
            prev = v;
        }
        return out;
    }

    // ==================================================================
    // 选中 / 弹簧
    // ==================================================================

    private int firstNonEmptySlot() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (entries[i] != null) return i;
        }
        return 0;
    }

    private void snapSelection() {
        if (selectedSlot < 0 || selectedSlot >= SLOT_COUNT) return;
        indicatorX.snapTo(slotCenterX(selectedSlot));
        for (int i = 0; i < SLOT_COUNT; i++) {
            selectT[i].snapTo(selectionEnabled && i == selectedSlot ? 1f : 0f);
        }
    }

    /**
     * 编辑态的"呼吸"重绘循环。不用 ValueAnimator —— 系统动画缩放为 0 时它不会循环，
     * 呼吸和呼吸相位都会冻住。
     */
    private final Runnable breathTick = new Runnable() {
        @Override
        public void run() {
            if (!editing) return;
            invalidate();
            postOnAnimation(this);
        }
    };

    private void startBreathing() {
        stopBreathing();
        postOnAnimation(breathTick);
    }

    private void stopBreathing() {
        removeCallbacks(breathTick);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopBreathing();
        clearDragInteraction();
        indicatorX.stop();
        corePulse.stop();
        editT.stop();
        coreSpin.stop();
        dragLift.stop();
        dragSettle.stop();
        for (int i = 0; i < SLOT_COUNT; i++) {
            press[i].stop();
            selectT[i].stop();
            shiftOut[i].stop();
        }
        removeCallbacks(enterEditRunnable);
    }

    // ==================================================================
    // 触摸 / 拖拽
    // ==================================================================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL
                || (action == MotionEvent.ACTION_POINTER_UP
                && event.getPointerId(event.getActionIndex()) == activePointerId)) {
            removeCallbacks(enterEditRunnable);
            cancelDrag();
            releasePress();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            // A fresh finger owns a fresh drag. Never reuse a previous release snapshot.
            if (dragSlot != NONE) cancelDrag();
            finishDragSettle();
            for (SpringValue shift : shiftOut) shift.snapTo(0f);
            activePointerId = event.getPointerId(0);
        } else if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return true;
        }
        int pointerIndex = event.findPointerIndex(activePointerId);
        if (pointerIndex < 0) {
            cancelDrag();
            releasePress();
            return true;
        }
        float x = event.getX(pointerIndex);
        float y = event.getY(pointerIndex);

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                movedBeyondSlop = false;
                longPressConsumed = false;
                downSlot = hitSlot(x, y);
                downOnCore = hitCore(x, y);
                if (downSlot != NONE) press[downSlot].animateTo(1f, 420f, DAMPING_PRESS);
                if (editing) {
                    // 编辑态不需要长按再拖：点按本身没有任何副作用，直接进入"预备拖拽"，
                    // 手指一动就开始跟手。这样"按下去就拖"和"按住等一下再拖"都能用。
                    if (downSlot != NONE && entries[downSlot] != null) {
                        armDrag(downSlot, x, y);
                    }
                } else {
                    postDelayed(enterEditRunnable, LONG_PRESS_EDIT_MS);
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (!movedBeyondSlop) {
                    float dx = x - downX;
                    float dy = y - downY;
                    if (dx * dx + dy * dy > touchSlop * touchSlop) {
                        movedBeyondSlop = true;
                        removeCallbacks(enterEditRunnable);
                        if (downSlot != NONE && dragSlot == NONE) {
                            press[downSlot].animateTo(0f, SPRING_STIFFNESS, DAMPING_RELEASE);
                        }
                    }
                }
                if (dragSlot != NONE) {
                    dragX = x + dragGrabOffsetX;
                    dragY = y;
                    if (!dragArmed && movedBeyondSlop) {
                        liftDrag();
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    if (dragArmed) {
                        updateDropTarget();
                        invalidate();
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
                removeCallbacks(enterEditRunnable);
                if (dragSlot != NONE) {
                    if (dragArmed) {
                        dragX = x + dragGrabOffsetX;
                        dragY = y;
                        updateDropTarget();
                        commitDrop();
                    } else {
                        // 编辑态里的纯点按：不做任何事
                        cancelDrag();
                    }
                    releasePress();
                    return true;
                }
                if (!movedBeyondSlop && !longPressConsumed) handleTap(x, y);
                releasePress();
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void releasePress() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            press[i].animateTo(0f, SPRING_STIFFNESS, DAMPING_RELEASE);
        }
        resetTouch();
    }

    private void resetTouch() {
        removeCallbacks(enterEditRunnable);
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        downSlot = NONE;
        downOnCore = false;
        movedBeyondSlop = false;
        longPressConsumed = false;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    private int hitSlot(float x, float y) {
        if (capsuleRect.isEmpty()) return NONE;
        if (y < capsuleRect.top - coreBulge || y > capsuleRect.bottom + coreBulge) return NONE;
        float tabW = tabWidth();
        if (tabW <= 0f) return NONE;
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (Math.abs(x - slotCenterX(i)) <= tabW / 2f) return i;
        }
        return NONE;
    }

    private boolean hitCore(float x, float y) {
        float rx = currentCoreRadiusX();
        float ry = currentCoreRadiusY();
        if (rx <= 0f || ry <= 0f) return false;
        float nx = (x - getWidth() / 2f) / (rx + strokeWidth);
        float ny = (y - (getHeight() / 2f + currentCoreOffsetY())) / (ry + strokeWidth);
        return nx * nx + ny * ny <= 1f;
    }

    private void handleTap(float x, float y) {
        if (hitCore(x, y)) {
            if (editing) {
                setEditing(false);
            } else if (listener != null) {
                listener.onCoreClick();
            }
            notifyAccessibilityStateChanged();
            return;
        }
        int slot = hitSlot(x, y);
        if (slot == NONE) return;

        if (editing) {
            if (entries[slot] == null && listener != null) listener.onEmptySlotClick(slot);
            return;
        }

        Entry entry = entries[slot];
        if (entry == null) {
            if (listener != null) listener.onEmptySlotClick(slot);
            notifyAccessibilityStateChanged();
            return;
        }
        if (!selectionEnabled || selectedSlot != slot) {
            selectionEnabled = true;
            selectedSlot = slot;
            indicatorX.animateTo(slotCenterX(slot), SPRING_STIFFNESS, DAMPING_RELEASE);
            for (int i = 0; i < SLOT_COUNT; i++) {
                selectT[i].animateTo(i == slot ? 1f : 0f, 320f, 0.9f);
            }
        }
        if (listener != null) listener.onTabSelected(entry.featureId, slot);
        invalidate();
        notifyAccessibilityStateChanged();
    }

    /** 编辑态按下即"预备拖拽"：还没升起，手指一动才算真正开始。 */
    private void armDrag(int slot, float x, float y) {
        finishDragSettle();
        dragSlot = slot;
        dragArmed = false;
        // Keep the original grasp point, including presses away from the icon center.
        dragGrabOffsetX = slotCenterX(slot) - x;
        dragX = x + dragGrabOffsetX;
        dragY = y;
        dropTarget = NONE;
        dragLift.snapTo(0f);
    }

    private void beginDrag(int slot, float x, float y) {
        if (slot < 0 || slot >= SLOT_COUNT || entries[slot] == null) return;
        armDrag(slot, x, y);
        liftDrag();
        invalidate();
    }

    private void liftDrag() {
        dragArmed = true;
        dragLift.animateTo(1f, 320f, 1f);
        selectT[dragSlot].animateTo(0f, 300f, 1f);
        press[dragSlot].snapTo(0f);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
    }

    private void updateDropTarget() {
        if (dragSlot == NONE) return;
        int best = NONE;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (i == dragSlot) continue;
            float d = Math.abs(dragX - slotCenterX(i));
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        float threshold = Math.max(tabWidth() * 0.55f, coreDiameter * 0.45f);
        boolean outside = isOutsideBar(dragX, dragY);
        int target = outside ? DROP_REMOVE : (bestDist <= threshold ? best : NONE);
        if (target != dropTarget) {
            dropTarget = target;
            applyShiftPreview();
        }
    }

    /** 让其它槽位腾位置：目标槽让到源槽，其余不动。 */
    private void applyShiftPreview() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            float target = 0f;
            if (dropTarget >= 0 && dropTarget != dragSlot && i == dropTarget) {
                target = slotCenterX(dragSlot) - slotCenterX(dropTarget);
            }
            if (Math.abs(shiftOut[i].get() - target) > 0.5f) {
                shiftOut[i].animateTo(target, 340f, 0.86f);
            }
        }
    }

    private boolean isOutsideBar(float x, float y) {
        float tol = barHeight * 0.6f;
        return y < capsuleRect.top - coreBulge - tol || y > capsuleRect.bottom + coreBulge + tol;
    }

    private void commitDrop() {
        int from = dragSlot;
        if (from == NONE || entries[from] == null) return;
        int to = dropTarget;
        boolean removed = to == DROP_REMOVE;
        if (!removed && to < 0) {
            // 没有明确目标：回到原位
            cancelDrag();
            return;
        }

        float displacedX = to >= 0 ? slotCenterX(to) + shiftOut[to].get() : 0f;
        startDragSettle(from, removed ? DROP_REMOVE : to);
        endActiveDrag();

        boolean changed = false;
        if (removed) {
            entries[from] = null;
            resetIconCache(from);
            changed = true;
            if (selectedSlot == from) {
                selectedSlot = firstNonEmptySlot();
                if (entries[selectedSlot] == null) selectionEnabled = false;
            }
        } else if (to != from) {
            Entry tmp = entries[from];
            entries[from] = entries[to];
            entries[to] = tmp;
            resetIconCache(from);
            resetIconCache(to);
            // The target's entry is now in the source slot. Preserve where its preview
            // was actually drawn before animating home, rather than jumping it twice.
            shiftOut[from].snapTo(displacedX - slotCenterX(from));
            shiftOut[to].snapTo(0f);
            changed = true;
            if (selectedSlot == from) selectedSlot = to;
            else if (selectedSlot == to) selectedSlot = from;
        }

        dropTarget = NONE;
        for (int i = 0; i < SLOT_COUNT; i++) {
            shiftOut[i].animateTo(0f, 340f, 1f);
            selectT[i].animateTo(selectionEnabled && i == selectedSlot ? 1f : 0f, 320f, 1f);
        }
        if (changed) {
            editChanged = true;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (listener != null) listener.onSlotsEdited(getSlotFeatureIds());
        }
        if (selectionEnabled && selectedSlot >= 0) {
            indicatorX.animateTo(slotCenterX(selectedSlot), SPRING_STIFFNESS, DAMPING_RELEASE);
        }
        invalidate();
        notifyAccessibilityStateChanged();
    }

    private void cancelDrag() {
        if (dragSlot == NONE) return;
        int slot = dragSlot;
        if (dragArmed && entries[slot] != null) startDragSettle(slot, slot);
        endActiveDrag();
        for (int i = 0; i < SLOT_COUNT; i++) {
            selectT[i].animateTo(selectionEnabled && i == selectedSlot ? 1f : 0f, 300f, 1f);
            shiftOut[i].animateTo(0f, 340f, 1f);
        }
        invalidate();
    }

    private void endActiveDrag() {
        dragSlot = NONE;
        dragArmed = false;
        dropTarget = NONE;
        dragGrabOffsetX = 0f;
        dragX = dragY = 0f;
        dragLift.snapTo(0f);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    private void startDragSettle(int from, int destination) {
        finishDragSettle();
        settlingSlot = destination;
        settlingEntry = entries[from];
        settlingIcon = obtainIcon(from);
        settlingColor = slotContentColor(from, true);
        float lift = clampF(dragLift.get(), 0f, 1f);
        settlingBackdropColor = ColorUtils.blendARGB(currentIndicatorColor(), dragIndicatorColor, lift);
        settlingBackdropAlpha = selectionEnabled && from == selectedSlot ? 1f : lift;
        float baseScale = lerp(1f, EDIT_CONTENT_SCALE, editT.get());
        dragRelease.begin(dragX, getHeight() / 2f + slotBreath(from) - lift * dragLiftPx,
                lift, lerp(baseScale, DRAG_SCALE, lift), destination == DROP_REMOVE);
        dragSettle.snapTo(0f);
        dragSettle.animateTo(1f, SPRING_STIFFNESS, DAMPING_RELEASE);
    }

    private void finishDragSettle() {
        clearSettlingVisual();
        dragSettle.snapTo(1f);
    }

    private void clearSettlingVisual() {
        settlingSlot = NONE;
        settlingEntry = null;
        settlingIcon = null;
        settlingColor = 0;
        settlingBackdropColor = Color.TRANSPARENT;
        settlingBackdropAlpha = 0f;
        dragRelease.clear();
    }

    /** External data updates and detach must not retain an old touch or drawable. */
    private void clearDragInteraction() {
        endActiveDrag();
        finishDragSettle();
        resetTouch();
        for (int i = 0; i < SLOT_COUNT; i++) {
            press[i].snapTo(0f);
            shiftOut[i].snapTo(0f);
            selectT[i].snapTo(selectionEnabled && i == selectedSlot ? 1f : 0f);
        }
    }
}
