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
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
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

/** Original photo + actual RGBA cutouts + restrained floating calorie annotations. */
public class FoodAnnotationView extends View {
    public interface Listener {
        void onFoodClick(String itemId);
        void onManualAnchor(String itemId, float normalizedX, float normalizedY, boolean insideExistingMask);
    }

    private static final int ACCENT = Color.rgb(76, 126, 103);
    private static final int ACCENT_SELECTED = Color.rgb(35, 111, 79);
    private static final int TEXT_PRIMARY = Color.rgb(29, 52, 43);
    private static final int TEXT_SECONDARY = Color.rgb(82, 98, 90);
    private static final int TEXT_MUTED = Color.rgb(88, 104, 96);

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint dimPaint = new Paint();
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.text.TextPaint textPaint = new android.text.TextPaint(
            Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path path = new Path();
    private final RectF labelBoundsRect = new RectF();
    private final RectF labelShadowRect = new RectF();
    private final RectF labelNearShadowRect = new RectF();
    private final List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
    private final List<FoodVisionModels.AnalysisItem> locatedItems = new ArrayList<>();
    private final List<FoodVisionModels.AnalysisItem> labelItems = new ArrayList<>();
    private final Map<String, Cutout> cutouts = new HashMap<>();
    private final float density;
    private final float scaledDensity;

    private Bitmap baseBitmap;
    private boolean baseLoadFailed;
    private FoodAnnotationLayout.Result layout;
    private Listener listener;
    private String selectedItemId;
    private String locatingItemId;
    // The confirmation page opts into the two-mode presentation; history keeps its existing rendering.
    private boolean noshPresentation;
    private boolean cutoutOnly;

    private static final class Cutout {
        final String url;
        final Bitmap bitmap;

        Cutout(String url, Bitmap bitmap) {
            this.url = url;
            this.bitmap = bitmap;
        }
    }

    public FoodAnnotationView(Context context) {
        this(context, null);
    }

    public FoodAnnotationView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        dimPaint.setColor(Color.argb(30, 18, 31, 25));
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        setClickable(true);
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setCutoutMode(boolean enabled) {
        noshPresentation = true;
        cutoutOnly = enabled;
        rebuildLayout();
    }

    public int getLoadedCutoutCount() {
        int count = 0;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (hasLoadedCutout(item.ensureItemId())) count++;
        }
        return count;
    }

    public boolean hasLoadedCutout(String itemId) {
        FoodVisionModels.AnalysisItem item = findItem(itemId);
        Cutout cutout = cutouts.get(itemId);
        return item != null && item.visual != null && item.visual.isReady() && cutout != null
                && TextUtils.equals(item.visual.cutoutUrl, cutout.url);
    }

    private int accent() {
        return noshPresentation ? Color.rgb(7, 193, 96) : ACCENT;
    }

    private int selectedAccent() {
        return noshPresentation ? Color.rgb(5, 135, 67) : ACCENT_SELECTED;
    }

    private int primaryText() {
        return noshPresentation ? Color.rgb(26, 26, 26) : TEXT_PRIMARY;
    }

    private int secondaryText() {
        return noshPresentation ? Color.rgb(51, 51, 51) : TEXT_SECONDARY;
    }

    private int mutedText() {
        return noshPresentation ? Color.rgb(102, 102, 102) : TEXT_MUTED;
    }

    public void setItems(List<FoodVisionModels.AnalysisItem> source) {
        items.clear();
        if (source != null) {
            for (FoodVisionModels.AnalysisItem item : source) {
                if (item != null) items.add(item);
            }
        }
        Set<String> valid = new HashSet<>();
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.isReady() && item.visual.cutoutUrl != null) {
                valid.add(item.ensureItemId());
            }
        }
        cutouts.keySet().removeIf(itemId -> !valid.contains(itemId));
        rebuildLayout();
    }

    public void setBaseBitmap(Bitmap bitmap) {
        baseBitmap = bitmap;
        baseLoadFailed = false;
        rebuildLayout();
    }

    public void setBaseLoadFailed() {
        baseLoadFailed = true;
        invalidate();
    }

    public void setCutoutBitmap(String itemId, String url, Bitmap bitmap) {
        FoodVisionModels.AnalysisItem item = findItem(itemId);
        if (item == null || item.visual == null || !item.visual.isReady()
                || !TextUtils.equals(item.visual.cutoutUrl, url) || bitmap == null) return;
        cutouts.put(itemId, new Cutout(url, bitmap));
        rebuildLayout();
    }

    public void removeCutout(String itemId) {
        if (cutouts.remove(itemId) != null) rebuildLayout();
    }

    public void clearBitmaps() {
        baseBitmap = null;
        baseLoadFailed = false;
        cutouts.clear();
        rebuildLayout();
    }

    public void setSelectedItemId(String itemId) {
        selectedItemId = itemId;
        rebuildLayout();
    }

    public void setLocatingItemId(String itemId) {
        locatingItemId = itemId;
        if (itemId != null) selectedItemId = itemId;
        rebuildLayout();
    }

    private float imageWidth() {
        if (baseBitmap != null) return baseBitmap.getWidth();
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.imageWidth > 0) return item.visual.imageWidth;
        }
        return 4;
    }

    private float imageHeight() {
        if (baseBitmap != null) return baseBitmap.getHeight();
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.imageHeight > 0) return item.visual.imageHeight;
        }
        return 3;
    }

    private static final class LabelTextMetrics {
        float height;
        float nameBaseline;
        float caloriesBaseline;
    }

    /** Derive every baseline and the card height from production Paint, including fontScale. */
    private LabelTextMetrics labelTextMetrics() {
        float horizontalPadding = 9 * density;
        float lineGap = 2 * density;
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(11.5f * scaledDensity);
        Paint.FontMetrics name = textPaint.getFontMetrics();
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize(18 * scaledDensity);
        Paint.FontMetrics calories = textPaint.getFontMetrics();
        LabelTextMetrics metrics = new LabelTextMetrics();
        metrics.nameBaseline = horizontalPadding - name.top;
        metrics.caloriesBaseline = metrics.nameBaseline + name.bottom + lineGap - calories.top;
        metrics.height = metrics.caloriesBaseline + calories.bottom + 9 * density;
        return metrics;
    }

    private String calorieNumberText(FoodVisionModels.AnalysisItem item) {
        return item.hasKcal() ? FoodVisionModels.nutrientText(item.kcal,
                item.nutritionCoverage == null ? null : item.nutritionCoverage.calories, "") : "热量待补";
    }

    /** Complete number and unit are measured separately and are never ellipsized. */
    private float minimumLabelWidth(FoodVisionModels.AnalysisItem item) {
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize((item.hasKcal() ? 18 : 13) * scaledDensity);
        float width = textPaint.measureText(calorieNumberText(item));
        if (item.hasKcal()) {
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setTextSize(10.5f * scaledDensity);
            width += 3 * density + textPaint.measureText("kcal");
        }
        return width + 24 * density;
    }

    private List<FoodAnnotationLayout.LabelSpec> labelSpecs() {
        List<FoodAnnotationLayout.LabelSpec> specs = new ArrayList<>();
        for (FoodVisionModels.AnalysisItem item : labelItems) {
            String itemId = item.ensureItemId();
            specs.add(new FoodAnnotationLayout.LabelSpec(itemId,
                    item.visual.anchor.x, item.visual.anchor.y, minimumLabelWidth(item),
                    itemId.equals(selectedItemId)));
        }
        return specs;
    }

    private List<FoodAnnotationLayout.Rect> obstacles() {
        List<FoodAnnotationLayout.Rect> result = new ArrayList<>();
        for (FoodVisionModels.AnalysisItem item : locatedItems) {
            if (item.visual == null || item.visual.box == null || item.visual.box.length < 4) continue;
            float[] box = item.visual.box;
            boolean valid = true;
            for (int index = 0; index < 4; index++) {
                if (Float.isNaN(box[index]) || Float.isInfinite(box[index]) || box[index] < 0 || box[index] > 1) {
                    valid = false;
                    break;
                }
            }
            if (!valid) continue;
            result.add(new FoodAnnotationLayout.Rect(
                    Math.min(box[0], box[2]), Math.min(box[1], box[3]),
                    Math.max(box[0], box[2]), Math.max(box[1], box[3])));
        }
        return result;
    }

    private List<FoodAnnotationLayout.Point> locatedAnchors() {
        List<FoodAnnotationLayout.Point> result = new ArrayList<>();
        for (FoodVisionModels.AnalysisItem item : locatedItems) {
            result.add(new FoodAnnotationLayout.Point(item.visual.anchor.x, item.visual.anchor.y));
        }
        return result;
    }

    private FoodAnnotationLayout.Result createLayout(int width) {
        return FoodAnnotationLayout.layoutAnchored(width, imageWidth(), imageHeight(),
                labelSpecs(), obstacles(), locatedAnchors(), density, labelTextMetrics().height);
    }

    private void rebuildLayout() {
        locatedItems.clear();
        labelItems.clear();
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.hasLocation()
                    && (!noshPresentation || !cutoutOnly
                    || (item.visual.isReady() && cutouts.containsKey(item.ensureItemId())))) {
                locatedItems.add(item);
            }
        }
        FoodVisionModels.AnalysisItem selected = findItem(selectedItemId);
        if (selected != null && locatedItems.contains(selected)) labelItems.add(selected);
        for (FoodVisionModels.AnalysisItem item : locatedItems) {
            if (labelItems.size() >= FoodAnnotationLayout.MAX_LABELS) break;
            if (labelItems.contains(item)) continue;
            labelItems.add(item);
        }
        int width = getWidth();
        layout = width <= 0 ? null : createLayout(width);
        requestLayout();
        invalidate();
        accessibilityHelper.invalidateRoot();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width <= 0) width = (int) (320 * density);
        FoodAnnotationLayout.Result desired = createLayout(width);
        int measuredWidth = resolveSize(width, widthMeasureSpec);
        int measuredHeight = resolveSize(Math.round(desired.height), heightMeasureSpec);
        setMeasuredDimension(measuredWidth, measuredHeight);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildLayout();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (layout == null) rebuildLayout();
        if (layout == null) return;
        canvas.drawColor(noshPresentation ? Color.rgb(245, 245, 245) : Color.rgb(246, 248, 245));
        RectF photo = rectF(layout.photo);
        path.reset();
        path.addRoundRect(photo, 16 * density, 16 * density, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(path);
        if (noshPresentation && cutoutOnly) {
            fillPaint.setColor(Color.rgb(240, 249, 244));
            canvas.drawRect(photo, fillPaint);
            if (getLoadedCutoutCount() == 0) {
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                textPaint.setColor(mutedText());
                textPaint.setTextSize(13 * scaledDensity);
                canvas.drawText("暂无可用抠图", photo.centerX(), photo.centerY(), textPaint);
            }
        } else if (baseBitmap != null) {
            bitmapPaint.setAlpha(255);
            canvas.drawBitmap(baseBitmap, null, photo, bitmapPaint);
            if (!noshPresentation && !cutouts.isEmpty()) canvas.drawRect(photo, dimPaint);
        } else {
            fillPaint.setColor(noshPresentation ? Color.rgb(240, 249, 244) : Color.rgb(232, 237, 232));
            canvas.drawRect(photo, fillPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setColor(mutedText());
            textPaint.setTextSize(13 * scaledDensity);
            canvas.drawText(baseLoadFailed ? "照片暂不可用" : "照片加载中…",
                    photo.centerX(), photo.centerY(), textPaint);
        }
        if (!noshPresentation || cutoutOnly) {
            for (FoodVisionModels.AnalysisItem item : items) {
                if (!noshPresentation && !locatedItems.contains(item)) continue;
                Cutout cutout = cutouts.get(item.ensureItemId());
                if (cutout != null && item.visual != null && item.visual.isReady()
                        && (noshPresentation || baseBitmap != null)) {
                    bitmapPaint.setAlpha(noshPresentation ? 255
                            : item.ensureItemId().equals(selectedItemId) ? 255 : 232);
                    canvas.drawBitmap(cutout.bitmap, null, photo, bitmapPaint);
                }
            }
        }
        bitmapPaint.setAlpha(255);
        for (FoodVisionModels.AnalysisItem item : locatedItems) {
            String itemId = item.ensureItemId();
            if (item.visual.isReady() && (itemId.equals(selectedItemId) || itemId.equals(locatingItemId))) {
                drawContours(canvas, item);
            }
        }
        canvas.restore();

        for (FoodAnnotationLayout.Label label : layout.labels) {
            FoodVisionModels.AnalysisItem item = findItem(label.itemId);
            if (item != null) drawLeader(canvas, label, item);
        }
        for (FoodVisionModels.AnalysisItem item : locatedItems) drawAnchor(canvas, item);
        for (FoodAnnotationLayout.Label label : layout.labels) {
            FoodVisionModels.AnalysisItem item = findItem(label.itemId);
            if (item != null) drawLabel(canvas, label, item);
        }
    }

    /** Only the active contour is shown; the default photo is not wrapped in multicolored outlines. */
    private void drawContours(Canvas canvas, FoodVisionModels.AnalysisItem item) {
        if (item.visual.contours == null) return;
        for (int pass = 0; pass < 2; pass++) {
            strokePaint.setColor(pass == 0 ? Color.argb(170, 255, 255, 255)
                    : (noshPresentation ? Color.argb(225, 7, 193, 96) : Color.argb(225, 76, 126, 103)));
            strokePaint.setStrokeWidth((pass == 0 ? 2.1f : 0.85f) * density);
            for (List<FoodVisionModels.VisualPoint> polygon : item.visual.contours) {
                if (polygon == null || polygon.size() < 3) continue;
                path.reset();
                for (int index = 0; index < polygon.size(); index++) {
                    FoodVisionModels.VisualPoint point = polygon.get(index);
                    FoodAnnotationLayout.Point mapped = FoodAnnotationLayout.toPhotoPoint(
                            layout.photo, point.x, point.y);
                    if (index == 0) path.moveTo(mapped.x, mapped.y);
                    else path.lineTo(mapped.x, mapped.y);
                }
                path.close();
                canvas.drawPath(path, strokePaint);
            }
        }
    }

    private void drawAnchor(Canvas canvas, FoodVisionModels.AnalysisItem item) {
        FoodAnnotationLayout.Point point = FoodAnnotationLayout.toPhotoPoint(layout.photo,
                item.visual.anchor.x, item.visual.anchor.y);
        String itemId = item.ensureItemId();
        boolean selected = itemId.equals(selectedItemId);
        boolean locating = itemId.equals(locatingItemId);
        fillPaint.setColor(Color.argb(225, 255, 255, 255));
        canvas.drawCircle(point.x, point.y, (selected ? 3.7f : 3.2f) * density, fillPaint);
        fillPaint.setColor(selected ? selectedAccent() : accent());
        canvas.drawCircle(point.x, point.y, (selected ? 2.1f : 1.8f) * density, fillPaint);
        if (locating) {
            strokePaint.setColor(Color.argb(220, 255, 255, 255));
            strokePaint.setStrokeWidth(1.2f * density);
            canvas.drawCircle(point.x, point.y, 6 * density, strokePaint);
            strokePaint.setColor(selectedAccent());
            strokePaint.setStrokeWidth(0.9f * density);
            canvas.drawCircle(point.x, point.y, 6.8f * density, strokePaint);
        }
    }

    /** Short cubic leaders replace the old long straight arrows and triangular heads. */
    private void drawLeader(Canvas canvas, FoodAnnotationLayout.Label label,
                            FoodVisionModels.AnalysisItem item) {
        FoodAnnotationLayout.Point target = FoodAnnotationLayout.toPhotoPoint(layout.photo,
                item.visual.anchor.x, item.visual.anchor.y);
        boolean selected = item.ensureItemId().equals(selectedItemId);
        path.reset();
        if (label.floating) {
            float startX = label.side == 0 ? label.bounds.right : label.bounds.left;
            float startY = clamp(target.y, label.bounds.top + 13 * density,
                    label.bounds.bottom - 13 * density);
            float direction = target.x >= startX ? 1 : -1;
            float lead = clamp(Math.abs(target.x - startX) * 0.35f, 6 * density, 18 * density);
            path.moveTo(startX, startY);
            path.cubicTo(startX + direction * lead, startY,
                    target.x - direction * lead, target.y, target.x, target.y);
        } else if (label.leader != null) {
            FoodAnnotationLayout.Cubic leader = label.leader;
            path.moveTo(leader.start.x, leader.start.y);
            path.cubicTo(leader.control1.x, leader.control1.y,
                    leader.control2.x, leader.control2.y, leader.end.x, leader.end.y);
        } else {
            float startX = clamp(target.x, label.bounds.left + 16 * density,
                    label.bounds.right - 16 * density);
            float startY = label.bounds.top;
            path.moveTo(startX, startY);
            path.cubicTo(startX, startY - 18 * density,
                    target.x, target.y + 18 * density, target.x, target.y);
        }
        strokePaint.setColor(Color.argb(label.floating ? 120 : 65, 255, 255, 255));
        strokePaint.setStrokeWidth(2.4f * density);
        canvas.drawPath(path, strokePaint);
        strokePaint.setColor(selected ? selectedAccent() : accent());
        strokePaint.setAlpha(selected || label.floating ? 210 : 125);
        strokePaint.setStrokeWidth((selected ? 1.2f : 0.9f) * density);
        canvas.drawPath(path, strokePaint);
        strokePaint.setAlpha(255);
    }

    private void drawLabel(Canvas canvas, FoodAnnotationLayout.Label label,
                           FoodVisionModels.AnalysisItem item) {
        String itemId = item.ensureItemId();
        boolean selected = itemId.equals(selectedItemId);
        boolean manual = "manual".equals(item.visual.status);
        labelBoundsRect.set(label.bounds.left, label.bounds.top, label.bounds.right, label.bounds.bottom);
        RectF bounds = labelBoundsRect;
        float radius = 12 * density;

        labelShadowRect.set(bounds);
        labelShadowRect.offset(0, 3 * density);
        fillPaint.setColor(Color.argb(12, 25, 47, 37));
        canvas.drawRoundRect(labelShadowRect, radius, radius, fillPaint);
        labelNearShadowRect.set(bounds);
        labelNearShadowRect.offset(0, density);
        fillPaint.setColor(Color.argb(12, 25, 47, 37));
        canvas.drawRoundRect(labelNearShadowRect, radius, radius, fillPaint);

        fillPaint.setColor(noshPresentation ? (selected ? Color.argb(248, 240, 249, 244) : Color.argb(248, 255, 255, 255))
                : selected ? Color.argb(248, 238, 248, 242) : Color.argb(240, 255, 255, 252));
        canvas.drawRoundRect(bounds, radius, radius, fillPaint);
        strokePaint.setColor(noshPresentation ? Color.argb(220, 205, 237, 220)
                : selected ? Color.argb(220, 132, 177, 153) : Color.argb(145, 211, 222, 216));
        strokePaint.setStrokeWidth((selected ? 1 : 0.7f) * density);
        canvas.drawRoundRect(bounds, radius, radius, strokePaint);

        LabelTextMetrics metrics = labelTextMetrics();
        float contentLeft = bounds.left + 12 * density;
        float contentRight = bounds.right - 12 * density;
        float nameRight = contentRight;
        if (manual) {
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setTextSize(8.5f * scaledDensity);
            textPaint.setColor(mutedText());
            canvas.drawText("人工", contentRight, bounds.top + metrics.nameBaseline, textPaint);
            nameRight -= textPaint.measureText("人工") + 8 * density;
        }

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTypeface(Typeface.create("sans-serif", selected ? Typeface.BOLD : Typeface.NORMAL));
        textPaint.setColor(selected ? primaryText() : secondaryText());
        textPaint.setTextSize(11.5f * scaledDensity);
        CharSequence name = TextUtils.ellipsize(item.label(), textPaint,
                Math.max(0, nameRight - contentLeft), TextUtils.TruncateAt.END);
        canvas.drawText(name.toString(), contentLeft, bounds.top + metrics.nameBaseline, textPaint);

        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize((item.hasKcal() ? 18 : 13) * scaledDensity);
        textPaint.setColor(noshPresentation ? selectedAccent() : selected ? ACCENT_SELECTED : TEXT_PRIMARY);
        String number = calorieNumberText(item);
        canvas.drawText(number, contentLeft, bounds.top + metrics.caloriesBaseline, textPaint);
        if (item.hasKcal()) {
            float numberWidth = textPaint.measureText(number);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setTextSize(10.5f * scaledDensity);
            textPaint.setColor(mutedText());
            canvas.drawText("kcal", contentLeft + numberWidth + 3 * density,
                    bounds.top + metrics.caloriesBaseline, textPaint);
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) return true;
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            float x = event.getX();
            float y = event.getY();
            if (locatingItemId != null && layout != null && layout.photo.contains(x, y)) {
                float nx = (x - layout.photo.left) / (layout.photo.right - layout.photo.left);
                float ny = (y - layout.photo.top) / (layout.photo.bottom - layout.photo.top);
                FoodVisionModels.AnalysisItem item = findItem(locatingItemId);
                boolean inside = item != null && hitContour(item, nx, ny);
                if (listener != null) listener.onManualAnchor(locatingItemId, nx, ny, inside);
                return true;
            }
            String itemId = hitFood(x, y);
            if (itemId != null) {
                dispatchFoodClick(itemId);
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    private String hitFood(float x, float y) {
        if (layout == null) return null;
        for (int index = layout.labels.size() - 1; index >= 0; index--) {
            FoodAnnotationLayout.Label label = layout.labels.get(index);
            if (label.bounds.contains(x, y)) return label.itemId;
        }
        if (!layout.photo.contains(x, y)) return null;
        float nx = (x - layout.photo.left) / (layout.photo.right - layout.photo.left);
        float ny = (y - layout.photo.top) / (layout.photo.bottom - layout.photo.top);
        for (int index = locatedItems.size() - 1; index >= 0; index--) {
            FoodVisionModels.AnalysisItem item = locatedItems.get(index);
            if (hitContour(item, nx, ny)) return item.ensureItemId();
            if ("manual".equals(item.visual.status)) {
                float dx = item.visual.anchor.x - nx;
                float dy = item.visual.anchor.y - ny;
                if (dx * dx + dy * dy < 0.003) return item.ensureItemId();
            }
        }
        return null;
    }

    private boolean hitContour(FoodVisionModels.AnalysisItem item, float nx, float ny) {
        if (item == null || item.visual == null || !item.visual.isReady() || item.visual.contours == null) return false;
        for (List<FoodVisionModels.VisualPoint> polygon : item.visual.contours) {
            if (FoodAnnotationLayout.pointInPolygon(nx, ny, polygon)) return true;
        }
        return false;
    }

    private void dispatchFoodClick(String itemId) {
        performClick();
        selectedItemId = itemId;
        rebuildLayout();
        if (listener != null) listener.onFoodClick(itemId);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private FoodVisionModels.AnalysisItem findItem(String itemId) {
        if (itemId == null) return null;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (itemId.equals(item.itemId)) return item;
        }
        return null;
    }

    private static RectF rectF(FoodAnnotationLayout.Rect rect) {
        return new RectF(rect.left, rect.top, rect.right, rect.bottom);
    }

    private final ExploreByTouchHelper accessibilityHelper = new ExploreByTouchHelper(this) {
        @Override
        protected int getVirtualViewAt(float x, float y) {
            String id = hitFood(x, y);
            if (id == null) return INVALID_ID;
            for (int index = 0; index < locatedItems.size(); index++) {
                if (id.equals(locatedItems.get(index).itemId)) return index;
            }
            return INVALID_ID;
        }

        @Override
        protected void getVisibleVirtualViews(List<Integer> virtualViewIds) {
            for (int index = 0; index < locatedItems.size(); index++) virtualViewIds.add(index);
        }

        @Override
        protected void onPopulateNodeForHost(@NonNull AccessibilityNodeInfoCompat node) {
            super.onPopulateNodeForHost(node);
            node.setClassName("android.view.ViewGroup");
            node.setContentDescription("食物照片与热量标注，共" + locatedItems.size() + "个可定位区域");
        }

        @Override
        protected void onPopulateNodeForVirtualView(int virtualViewId,
                                                     @NonNull AccessibilityNodeInfoCompat node) {
            if (virtualViewId < 0 || virtualViewId >= locatedItems.size() || layout == null) {
                node.setBoundsInParent(new Rect());
                node.setContentDescription("");
                return;
            }
            FoodVisionModels.AnalysisItem item = locatedItems.get(virtualViewId);
            Rect bounds = null;
            for (FoodAnnotationLayout.Label label : layout.labels) {
                if (label.itemId.equals(item.itemId)) {
                    FoodAnnotationLayout.Rect rect = label.bounds;
                    bounds = new Rect(Math.round(rect.left), Math.round(rect.top),
                            Math.round(rect.right), Math.round(rect.bottom));
                    break;
                }
            }
            if (bounds == null) {
                FoodAnnotationLayout.Point point = FoodAnnotationLayout.toPhotoPoint(layout.photo,
                        item.visual.anchor.x, item.visual.anchor.y);
                int radius = Math.round(22 * density);
                bounds = new Rect(
                        Math.max(0, Math.round(point.x) - radius),
                        Math.max(0, Math.round(point.y) - radius),
                        Math.min(getWidth(), Math.round(point.x) + radius),
                        Math.min(getHeight(), Math.round(point.y) + radius));
            }
            node.setBoundsInParent(bounds);
            node.setClassName("android.widget.Button");
            node.setContentDescription(item.label() + "，"
                    + (item.hasKcal() ? calorieNumberText(item) + "千卡" : "热量待补")
                    + ("manual".equals(item.visual.status) ? "，人工定位" : "，自动定位")
                    + (listener != null ? "，双击编辑" : "，双击选中"));
            node.setClickable(true);
            node.setSelected(item.ensureItemId().equals(selectedItemId));
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
        }

        @Override
        protected boolean onPerformActionForVirtualView(int virtualViewId, int action,
                                                         @Nullable Bundle arguments) {
            if (action != AccessibilityNodeInfo.ACTION_CLICK || virtualViewId < 0
                    || virtualViewId >= locatedItems.size()) return false;
            dispatchFoodClick(locatedItems.get(virtualViewId).ensureItemId());
            return true;
        }
    };

    @Override
    public boolean dispatchHoverEvent(MotionEvent event) {
        return accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return accessibilityHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event);
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
    }
}
