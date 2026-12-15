package com.example.couplecredit.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import com.example.couplecredit.api.FoodVisionModels;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** History photo with true, cropped coordinates and in-photo calorie cards. */
public class MealPhotoAnnotationView extends View {
    public interface Listener { void onFoodClick(String itemId); }

    private final List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
    private final Map<String, Cutout> cutouts = new HashMap<>();
    private final Map<String, Integer> virtualIds = new HashMap<>();
    private final Map<Integer, String> virtualItems = new HashMap<>();
    private int nextVirtualId;
    private final MealPhotoAnnotationLayout.ColorRegistry colors = new MealPhotoAnnotationLayout.ColorRegistry();
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path path = new Path();
    private final float density;
    private final float scaledDensity;
    private final int touchSlop;
    private float touchDownX, touchDownY;
    private boolean touchMoved;
    private float headerInsetPx;
    private Bitmap baseBitmap;
    private boolean baseLoadFailed, cutoutMode;
    private String selectedItemId;
    private Listener listener;
    private MealPhotoAnnotationLayout.Result layout;

    private static final class Cutout {
        final String url;
        final Bitmap bitmap;
        Cutout(String url, Bitmap bitmap) { this.url = url; this.bitmap = bitmap; }
    }

    private static final class CardMetrics {
        float width, height, nameBaseline, calorieBaseline;
    }

    private static final float CARD_HORIZONTAL_DP = 8;
    private static final float CARD_VERTICAL_DP = 4;
    private static final float CARD_LINE_GAP_DP = 1;
    private static final float CARD_UNIT_GAP_DP = 3;
    private static final float CARD_NAME_SP = 12;
    private static final float CARD_NUMBER_SP = 18;
    private static final float CARD_UNIT_SP = 10;

    public MealPhotoAnnotationView(Context context) { this(context, null); }
    public MealPhotoAnnotationView(Context context, @Nullable AttributeSet attrs) { this(context, attrs, 0); }
    public MealPhotoAnnotationView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float fontScale = density > 0 ? scaledDensity / density : 1;
        headerInsetPx = (64 + 86 * Math.max(0, fontScale - 1)) * density;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        setClickable(true);
        setFocusable(true);
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper);
    }

    public void setListener(Listener listener) { this.listener = listener; }

    public void setItems(List<FoodVisionModels.AnalysisItem> source) {
        items.clear();
        if (source != null) for (FoodVisionModels.AnalysisItem item : source) {
            if (item == null) continue;
            String id = item.ensureItemId();
            if (!virtualIds.containsKey(id)) {
                int virtualId = nextVirtualId++;
                virtualIds.put(id, virtualId);
                virtualItems.put(virtualId, id);
            }
            colors.colorFor(id);
            items.add(item);
        }
        Set<String> retained = new HashSet<>();
        for (FoodVisionModels.AnalysisItem item : items) {
            Cutout cutout = cutouts.get(item.itemId);
            if (cutout != null && item.visual != null && item.visual.isReady()
                    && TextUtils.equals(item.visual.cutoutUrl, cutout.url)) retained.add(item.itemId);
        }
        cutouts.keySet().retainAll(retained);
        rebuild();
    }

    public void setBaseBitmap(Bitmap bitmap) {
        baseBitmap = bitmap;
        baseLoadFailed = false;
        rebuild();
    }

    public void setBaseLoadFailed(boolean failed) {
        baseLoadFailed = failed;
        invalidate();
    }

    public void setCutoutBitmap(String itemId, String url, Bitmap bitmap) {
        FoodVisionModels.AnalysisItem item = findItem(itemId);
        if (item == null || item.visual == null || !item.visual.isReady()
                || TextUtils.isEmpty(url) || !TextUtils.equals(item.visual.cutoutUrl, url)) return;
        if (bitmap == null || bitmap.isRecycled()) cutouts.remove(itemId);
        else cutouts.put(itemId, new Cutout(url, bitmap));
        rebuild();
    }

    public void setCutoutMode(boolean enabled) { cutoutMode = enabled; rebuild(); }
    public void setSelectedItemId(String itemId) { selectedItemId = itemId; rebuild(); }
    public int getItemColor(String itemId) { return colors.colorFor(itemId); }

    /** Actual bottom of the overlaid title controls, measured from the top of this view. */
    public void setHeaderInsetPx(float insetPx) {
        if (Float.isNaN(insetPx) || Float.isInfinite(insetPx)) return;
        float safe = Math.max(0, insetPx);
        if (Math.abs(headerInsetPx - safe) < 0.5f) return;
        headerInsetPx = safe;
        rebuild();
    }

    public int getLoadedCutoutCount() {
        int count = 0;
        for (FoodVisionModels.AnalysisItem item : items) if (hasLoadedCutout(item.itemId)) count++;
        return count;
    }

    public boolean hasLoadedCutout(String itemId) {
        FoodVisionModels.AnalysisItem item = findItem(itemId);
        Cutout cutout = cutouts.get(itemId);
        if (item == null || item.visual == null || !item.visual.isReady() || cutout == null
                || cutout.bitmap == null || cutout.bitmap.isRecycled()
                || !TextUtils.equals(item.visual.cutoutUrl, cutout.url) || !compatibleGeometry(item)) return false;
        // Full-image RGBA assets must have the original image's aspect ratio, not a cropped thumbnail.
        float expected = imageWidth() / imageHeight();
        float actual = (float) cutout.bitmap.getWidth() / cutout.bitmap.getHeight();
        return Math.abs(actual / expected - 1) < 0.02f;
    }

    private boolean compatibleGeometry(FoodVisionModels.AnalysisItem item) {
        if (item.visual == null) return false;
        if (item.visual.imageWidth <= 0 || item.visual.imageHeight <= 0) return true;
        float recordedAspect = (float) item.visual.imageWidth / item.visual.imageHeight;
        return Math.abs(recordedAspect / (imageWidth() / imageHeight()) - 1) < 0.02f;
    }

    private float imageWidth() {
        if (baseBitmap != null && !baseBitmap.isRecycled()) return baseBitmap.getWidth();
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.imageWidth > 0 && item.visual.imageHeight > 0)
                return item.visual.imageWidth;
        }
        return 4;
    }

    private float imageHeight() {
        if (baseBitmap != null && !baseBitmap.isRecycled()) return baseBitmap.getHeight();
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.imageWidth > 0 && item.visual.imageHeight > 0)
                return item.visual.imageHeight;
        }
        return 3;
    }

    private CardMetrics metrics(FoodVisionModels.AnalysisItem item) {
        float horizontal = CARD_HORIZONTAL_DP * density;
        float vertical = CARD_VERTICAL_DP * density, gap = CARD_LINE_GAP_DP * density;
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(CARD_NAME_SP * scaledDensity);
        Paint.FontMetrics name = textPaint.getFontMetrics();
        float nameWidth = textPaint.measureText(item.label());
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize((item.hasKcal() ? CARD_NUMBER_SP : 13) * scaledDensity);
        Paint.FontMetrics number = textPaint.getFontMetrics();
        float numberWidth = textPaint.measureText(calorieText(item));
        float lineTop = number.top, lineBottom = number.bottom;
        if (item.hasKcal()) {
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setTextSize(CARD_UNIT_SP * scaledDensity);
            Paint.FontMetrics unit = textPaint.getFontMetrics();
            lineTop = Math.min(lineTop, unit.top);
            lineBottom = Math.max(lineBottom, unit.bottom);
            numberWidth += CARD_UNIT_GAP_DP * density + textPaint.measureText("kcal");
        }
        CardMetrics result = new CardMetrics();
        result.nameBaseline = vertical - name.top;
        result.calorieBaseline = result.nameBaseline + name.bottom + gap - lineTop;
        result.height = result.calorieBaseline + lineBottom + vertical;
        // The complete calorie number and unit take priority; only the name can ellipsize.
        result.width = Math.max(numberWidth + horizontal * 2,
                Math.min(150 * density, nameWidth + horizontal * 2));
        return result;
    }

    private String calorieText(FoodVisionModels.AnalysisItem item) {
        return item.hasKcal() ? FoodVisionModels.nutrientText(item.kcal,
                item.nutritionCoverage == null ? null : item.nutritionCoverage.calories, "") : "待估";
    }

    private void rebuild() {
        if (getWidth() > 0 && getHeight() > 0) {
            List<MealPhotoAnnotationLayout.Spec> specs = new ArrayList<>();
            boolean originalVisible = baseBitmap != null && !baseBitmap.isRecycled();
            for (FoodVisionModels.AnalysisItem item : items) {
                if (item.visual == null || !item.visual.hasLocation() || !compatibleGeometry(item)) continue;
                CardMetrics m = metrics(item);
                specs.add(new MealPhotoAnnotationLayout.Spec(item.itemId, item.visual.anchor.x,
                        item.visual.anchor.y, m.width, m.height, item.visual.box,
                        TextUtils.equals(item.itemId, selectedItemId),
                        cutoutMode ? hasLoadedCutout(item.itemId) : originalVisible));
            }
            layout = MealPhotoAnnotationLayout.layout(imageWidth(), imageHeight(), getWidth(), getHeight(),
                    headerInsetPx, density, specs);
        } else {
            layout = null;
        }
        invalidate();
        accessibilityHelper.invalidateRoot();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.round(360 * density), widthMeasureSpec);
        int height = resolveSize(Math.round(360 * density), heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuild();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (layout == null) return;
        canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        boolean originalVisible = baseBitmap != null && !baseBitmap.isRecycled();
        if (cutoutMode) {
            canvas.drawColor(Color.rgb(237, 242, 238));
            if (getLoadedCutoutCount() == 0) drawPlaceholder(canvas, "暂无可用抠图");
            for (FoodVisionModels.AnalysisItem item : items) {
                if (hasLoadedCutout(item.itemId)) drawBitmap(canvas, cutouts.get(item.itemId).bitmap);
            }
        } else if (originalVisible) {
            drawBitmap(canvas, baseBitmap);
        } else {
            canvas.drawColor(Color.rgb(230, 235, 231));
            drawPlaceholder(canvas, baseLoadFailed ? "照片暂不可用" : "照片加载中…");
        }

        FoodVisionModels.AnalysisItem selected = findItem(selectedItemId);
        if (selected != null && selected.visual != null && selected.visual.isReady()
                && compatibleGeometry(selected)
                && (cutoutMode ? hasLoadedCutout(selectedItemId) : originalVisible)) {
            canvas.save();
            canvas.clipRect(0, Math.min(headerInsetPx, getHeight()), getWidth(), getHeight());
            drawContour(canvas, selected);
            canvas.restore();
        }
        for (MealPhotoAnnotationLayout.Label label : layout.labels) {
            FoodVisionModels.AnalysisItem item = findItem(label.id);
            if (item == null) continue;
            int color = getItemColor(label.id);
            strokePaint.setColor(Color.argb(100, 255, 255, 255));
            strokePaint.setStrokeWidth(3.6f * density);
            canvas.drawLine(label.lineStart.x, label.lineStart.y, label.anchor.x, label.anchor.y, strokePaint);
            strokePaint.setColor(color);
            strokePaint.setStrokeWidth(1.8f * density);
            canvas.drawLine(label.lineStart.x, label.lineStart.y, label.anchor.x, label.anchor.y, strokePaint);
            fillPaint.setColor(Color.WHITE);
            canvas.drawCircle(label.anchor.x, label.anchor.y, 5 * density, fillPaint);
            fillPaint.setColor(color);
            canvas.drawCircle(label.anchor.x, label.anchor.y, 3.2f * density, fillPaint);
        }
        for (MealPhotoAnnotationLayout.Label label : layout.labels) {
            FoodVisionModels.AnalysisItem item = findItem(label.id);
            if (item != null) drawCard(canvas, label, item);
        }
        canvas.restore();
    }

    private void drawBitmap(Canvas canvas, Bitmap bitmap) {
        MealPhotoAnnotationLayout.Rect source = layout.crop.source;
        float width = getWidth() / source.width(), height = getHeight() / source.height();
        RectF destination = new RectF(-source.left * width, -source.top * height,
                (1 - source.left) * width, (1 - source.top) * height);
        canvas.drawBitmap(bitmap, null, destination, bitmapPaint);
    }

    private void drawPlaceholder(Canvas canvas, String message) {
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(14 * scaledDensity);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(Color.rgb(96, 107, 100));
        canvas.drawText(message, getWidth() / 2f, getHeight() / 2f, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawContour(Canvas canvas, FoodVisionModels.AnalysisItem item) {
        if (item.visual.contours == null) return;
        strokePaint.setColor(getItemColor(item.itemId));
        strokePaint.setAlpha(160);
        strokePaint.setStrokeWidth(1 * density);
        for (List<FoodVisionModels.VisualPoint> polygon : item.visual.contours) {
            if (polygon == null || polygon.size() < 3) continue;
            path.reset();
            boolean valid = true;
            for (int i = 0; i < polygon.size(); i++) {
                FoodVisionModels.VisualPoint p = polygon.get(i);
                if (p == null || !unit(p.x) || !unit(p.y)) { valid = false; break; }
                MealPhotoAnnotationLayout.Point mapped = layout.crop.map(p.x, p.y);
                if (i == 0) path.moveTo(mapped.x, mapped.y); else path.lineTo(mapped.x, mapped.y);
            }
            if (valid) { path.close(); canvas.drawPath(path, strokePaint); }
        }
        strokePaint.setAlpha(255);
    }

    private void drawCard(Canvas canvas, MealPhotoAnnotationLayout.Label label,
                          FoodVisionModels.AnalysisItem item) {
        RectF rect = new RectF(label.bounds.left, label.bounds.top, label.bounds.right, label.bounds.bottom);
        float radius = 11 * density, padding = CARD_HORIZONTAL_DP * density;
        fillPaint.setColor(Color.argb(218, 20, 20, 18));
        canvas.drawRoundRect(rect, radius, radius, fillPaint);
        strokePaint.setColor(getItemColor(item.itemId));
        strokePaint.setStrokeWidth(1.25f * density);
        canvas.drawRoundRect(rect, radius, radius, strokePaint);
        CardMetrics m = metrics(item);
        float left = rect.left + padding;
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(CARD_NAME_SP * scaledDensity);
        textPaint.setColor(Color.WHITE);
        CharSequence name = TextUtils.ellipsize(item.label(), textPaint,
                Math.max(0, rect.width() - padding * 2), TextUtils.TruncateAt.END);
        canvas.drawText(name.toString(), left, rect.top + m.nameBaseline, textPaint);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize((item.hasKcal() ? CARD_NUMBER_SP : 13) * scaledDensity);
        textPaint.setColor(getItemColor(item.itemId));
        String number = calorieText(item);
        canvas.drawText(number, left, rect.top + m.calorieBaseline, textPaint);
        if (item.hasKcal()) {
            float numberWidth = textPaint.measureText(number);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setTextSize(CARD_UNIT_SP * scaledDensity);
            textPaint.setColor(Color.WHITE);
            canvas.drawText("kcal", left + numberWidth + CARD_UNIT_GAP_DP * density,
                    rect.top + m.calorieBaseline, textPaint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchDownX = event.getX();
            touchDownY = event.getY();
            touchMoved = false;
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            touchMoved |= event.getPointerCount() != 1
                    || Math.hypot(event.getX() - touchDownX, event.getY() - touchDownY) > touchSlop;
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            touchMoved = true;
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (touchMoved || Math.hypot(event.getX() - touchDownX, event.getY() - touchDownY) > touchSlop) return true;
            String id = hitFood(event.getX(), event.getY());
            if (id != null) { select(id); return true; }
            return true;
        }
        return super.onTouchEvent(event);
    }

    private String hitFood(float x, float y) {
        if (layout == null) return null;
        // A card itself wins over another card's expanded touch area.
        for (int i = layout.labels.size() - 1; i >= 0; i--) {
            MealPhotoAnnotationLayout.Label label = layout.labels.get(i);
            if (label.bounds.contains(x, y)) return label.id;
        }
        for (int i = layout.labels.size() - 1; i >= 0; i--) {
            MealPhotoAnnotationLayout.Label label = layout.labels.get(i);
            if (labelTouchBounds(label).contains(Math.round(x), Math.round(y))
                    || Math.hypot(x - label.anchor.x, y - label.anchor.y) <= 24 * density)
                return label.id;
        }
        if (x < 0 || y < headerInsetPx || x > getWidth() || y > getHeight()) return null;
        MealPhotoAnnotationLayout.Point point = layout.crop.unmap(x, y);
        for (int i = items.size() - 1; i >= 0; i--) {
            FoodVisionModels.AnalysisItem item = items.get(i);
            if (item.visual == null || !item.visual.isReady() || item.visual.contours == null
                    || !compatibleGeometry(item)
                    || (cutoutMode ? !hasLoadedCutout(item.itemId) : baseBitmap == null)) continue;
            for (List<FoodVisionModels.VisualPoint> polygon : item.visual.contours) {
                if (FoodAnnotationLayout.pointInPolygon(point.x, point.y, polygon)) return item.itemId;
            }
        }
        return null;
    }

    /** Keep compact visible cards comfortable to tap and expose the same area to accessibility. */
    private Rect labelTouchBounds(MealPhotoAnnotationLayout.Label label) {
        float width = Math.min(getWidth(), Math.max(48 * density, label.bounds.width()));
        float availableHeight = Math.max(0, getHeight() - headerInsetPx);
        float height = Math.min(availableHeight, Math.max(48 * density, label.bounds.height()));
        float left = Math.max(0, Math.min(getWidth() - width,
                (label.bounds.left + label.bounds.right - width) / 2));
        float top = Math.max(headerInsetPx, Math.min(getHeight() - height,
                (label.bounds.top + label.bounds.bottom - height) / 2));
        return new Rect((int) Math.floor(left), (int) Math.floor(top),
                (int) Math.ceil(left + width), (int) Math.ceil(top + height));
    }

    private void select(String id) {
        performClick();
        selectedItemId = id;
        rebuild();
        if (listener != null) listener.onFoodClick(id);
    }

    @Override public boolean performClick() { return super.performClick(); }

    private FoodVisionModels.AnalysisItem findItem(String id) {
        if (id == null) return null;
        for (FoodVisionModels.AnalysisItem item : items) if (id.equals(item.itemId)) return item;
        return null;
    }

    private static boolean unit(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value) && value >= 0 && value <= 1;
    }

    private final ExploreByTouchHelper accessibilityHelper = new ExploreByTouchHelper(this) {
        @Override protected int getVirtualViewAt(float x, float y) {
            String id = hitFood(x, y);
            if (layout != null && id != null) for (MealPhotoAnnotationLayout.Label label : layout.labels) {
                if (id.equals(label.id)) return virtualIds.get(id);
            }
            return INVALID_ID;
        }
        @Override protected void getVisibleVirtualViews(List<Integer> ids) {
            if (layout != null) for (MealPhotoAnnotationLayout.Label label : layout.labels) {
                Integer id = virtualIds.get(label.id);
                if (id != null) ids.add(id);
            }
        }
        @Override protected void onPopulateNodeForHost(@NonNull AccessibilityNodeInfoCompat node) {
            super.onPopulateNodeForHost(node);
            node.setClassName("android.view.ViewGroup");
            node.setContentDescription("食物照片与热量标注");
        }
        @Override protected void onPopulateNodeForVirtualView(int id, @NonNull AccessibilityNodeInfoCompat node) {
            MealPhotoAnnotationLayout.Label label = labelForVirtualId(id);
            if (label == null) {
                node.setBoundsInParent(new Rect());
                node.setContentDescription("");
                node.setVisibleToUser(false);
                return;
            }
            FoodVisionModels.AnalysisItem item = findItem(label.id);
            node.setBoundsInParent(labelTouchBounds(label));
            node.setClassName("android.widget.Button");
            node.setContentDescription(item == null ? "食物" : item.label() + "，"
                    + (item.hasKcal() ? calorieText(item) + "千卡" : "热量待估"));
            node.setClickable(true);
            node.setSelected(TextUtils.equals(label.id, selectedItemId));
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
        }
        @Override protected boolean onPerformActionForVirtualView(int id, int action, @Nullable Bundle args) {
            MealPhotoAnnotationLayout.Label label = labelForVirtualId(id);
            if (action != AccessibilityNodeInfo.ACTION_CLICK || label == null) return false;
            select(label.id);
            return true;
        }
    };

    private MealPhotoAnnotationLayout.Label labelForVirtualId(int virtualId) {
        String itemId = virtualItems.get(virtualId);
        if (layout != null && itemId != null) for (MealPhotoAnnotationLayout.Label label : layout.labels) {
            if (itemId.equals(label.id)) return label;
        }
        return null;
    }

    @Override public boolean dispatchHoverEvent(MotionEvent event) {
        return accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return accessibilityHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event);
    }
    @Override protected void onFocusChanged(boolean gainFocus, int direction, Rect previous) {
        super.onFocusChanged(gainFocus, direction, previous);
        accessibilityHelper.onFocusChanged(gainFocus, direction, previous);
    }
}
