package com.example.couplecredit.widget;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pure geometry for the history photo. Coordinates supplied by recognition are never moved. */
public final class MealPhotoAnnotationLayout {
    public static final int MAX_LABELS = 4;
    private static final int[] COLORS = {
            0xffff7900, 0xff00b9ed, 0xff00c36a, 0xffb779ff,
            0xffff6799, 0xffffc83d, 0xff5a9dff, 0xffe888d0,
            0xffa9d536, 0xffffa467, 0xff39d6c6, 0xffee6f71
    };

    private MealPhotoAnnotationLayout() { }

    /** Assign once per ID; selection and reordering do not recolor a food. */
    public static final class ColorRegistry {
        private final Map<String, Integer> colors = new HashMap<>();

        public int colorFor(String id) {
            if (id == null) return COLORS[0];
            Integer color = colors.get(id);
            if (color == null) {
                int index = colors.size();
                // An unbounded deterministic palette for unusually large meals.
                color = index < COLORS.length ? COLORS[index] : generatedColor(index - COLORS.length);
                colors.put(id, color);
            }
            return color;
        }

        private static int generatedColor(int index) {
            double hue = (index * 137.50776405 + 28) % 360;
            double chroma = 0.72;
            double x = chroma * (1 - Math.abs((hue / 60) % 2 - 1));
            double r = 0, g = 0, b = 0;
            if (hue < 60) { r = chroma; g = x; }
            else if (hue < 120) { r = x; g = chroma; }
            else if (hue < 180) { g = chroma; b = x; }
            else if (hue < 240) { g = x; b = chroma; }
            else if (hue < 300) { r = x; b = chroma; }
            else { r = chroma; b = x; }
            int red = (int) Math.round((r + 0.22) * 255);
            int green = (int) Math.round((g + 0.22) * 255);
            int blue = (int) Math.round((b + 0.22) * 255);
            return 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    public static final class Point {
        public final float x, y;
        public Point(float x, float y) { this.x = x; this.y = y; }
    }

    public static final class Rect {
        public final float left, top, right, bottom;
        public Rect(float left, float top, float right, float bottom) {
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
        }
        public float width() { return right - left; }
        public float height() { return bottom - top; }
        public boolean contains(float x, float y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }
        public boolean overlaps(Rect other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }
    }

    /** Box is normalized x1,y1,x2,y2; it may be null if no reliable box was saved. */
    public static final class Spec {
        public final String id;
        public final float x, y, width, height;
        public final float[] box;
        public final boolean selected, labelEligible;
        public Spec(String id, float x, float y, float width, float height, float[] box, boolean selected) {
            this(id, x, y, width, height, box, selected, true);
        }
        public Spec(String id, float x, float y, float width, float height, float[] box,
                    boolean selected, boolean labelEligible) {
            this.id = id; this.x = x; this.y = y; this.width = width; this.height = height;
            this.box = box; this.selected = selected; this.labelEligible = labelEligible;
        }
    }

    /** Normalized source crop. Drawing pixels and mapping geometry use this same rectangle. */
    public static final class Crop {
        public final Rect source;
        public final float viewWidth, viewHeight;
        Crop(Rect source, float viewWidth, float viewHeight) {
            this.source = source; this.viewWidth = viewWidth; this.viewHeight = viewHeight;
        }
        public Point map(float x, float y) {
            return new Point((x - source.left) / source.width() * viewWidth,
                    (y - source.top) / source.height() * viewHeight);
        }
        public Point unmap(float x, float y) {
            return new Point(source.left + x / viewWidth * source.width(),
                    source.top + y / viewHeight * source.height());
        }
    }

    public static final class Label {
        public final String id;
        public final Rect bounds;
        public final Point anchor, lineStart;
        Label(String id, Rect bounds, Point anchor, Point lineStart) {
            this.id = id; this.bounds = bounds; this.anchor = anchor; this.lineStart = lineStart;
        }
    }

    public static final class Result {
        public final Crop crop;
        public final List<Label> labels;
        Result(Crop crop, List<Label> labels) { this.crop = crop; this.labels = labels; }
    }

    public static Result layout(float imageWidth, float imageHeight, float viewWidth, float viewHeight,
                                float headerHeight, float density, List<Spec> source) {
        float w = Math.max(1, viewWidth), h = Math.max(1, viewHeight);
        float d = density > 0 ? density : 1;
        float header = clamp(headerHeight, 0, h);
        List<Spec> specs = new ArrayList<>();
        if (source != null) for (Spec spec : source) {
            if (spec != null && spec.id != null && unit(spec.x) && unit(spec.y)) specs.add(spec);
        }
        Crop crop = crop(imageWidth, imageHeight, w, h, header, d, specs);
        List<Point> anchors = new ArrayList<>();
        for (Spec spec : specs) anchors.add(crop.map(spec.x, spec.y));

        List<Spec> ordered = new ArrayList<>();
        for (Spec spec : specs) if (spec.selected) ordered.add(spec);
        for (Spec spec : specs) if (!spec.selected) ordered.add(spec);
        List<List<Label>> candidates = new ArrayList<>();
        List<Spec> eligible = new ArrayList<>();
        for (Spec spec : ordered) {
            if (!spec.labelEligible) continue;
            Point point = crop.map(spec.x, spec.y);
            // A marker that would be clipped or covered by the header is not drawn elsewhere.
            float margin = 7 * d;
            if (point.x < margin || point.x > w - margin || point.y < header + margin
                    || point.y > h - margin) continue;
            List<Label> options = candidates(spec, point, anchors, crop, w, h, header, d, specs);
            if (!options.isEmpty()) {
                eligible.add(spec);
                candidates.add(options);
                if (eligible.size() == MAX_LABELS) break;
            }
        }
        Search search = new Search(eligible, candidates, d);
        search.visit(0);
        return new Result(crop, search.best == null ? Collections.emptyList() : search.best);
    }

    private static Crop crop(float imageWidth, float imageHeight, float w, float h,
                             float header, float d, List<Spec> specs) {
        float iw = imageWidth > 0 ? imageWidth : 4;
        float ih = imageHeight > 0 ? imageHeight : 3;
        float ratio = w * ih / (h * iw); // normalized crop width / height
        float maxW = Math.min(1, ratio), maxH = maxW / ratio;
        float left = 1, top = 1, right = 0, bottom = 0;
        boolean any = false, hasBox = false;
        for (Spec spec : specs) {
            left = Math.min(left, spec.x); right = Math.max(right, spec.x);
            top = Math.min(top, spec.y); bottom = Math.max(bottom, spec.y); any = true;
            if (validBox(spec.box)) {
                left = Math.min(left, spec.box[0]); top = Math.min(top, spec.box[1]);
                right = Math.max(right, spec.box[2]); bottom = Math.max(bottom, spec.box[3]);
                hasBox = true;
            }
        }
        float cropW = maxW;
        if (hasBox) {
            float wanted = Math.max((right - left) * 1.12f, (bottom - top) * 1.12f * ratio);
            cropW = Math.min(maxW, Math.max(maxW * 0.72f, wanted));
        }
        float cropH = cropW / ratio;
        float centerX = any ? (left + right) / 2 : 0.5f;
        float centerY = any ? (top + bottom) / 2 : 0.5f;
        List<Float> xs = new ArrayList<>(), ys = new ArrayList<>();
        addPosition(xs, centerX - cropW / 2, 1 - cropW);
        addPosition(xs, 0, 1 - cropW); addPosition(xs, 1 - cropW, 1 - cropW);
        addPosition(ys, centerY - cropH / 2, 1 - cropH);
        addPosition(ys, 0, 1 - cropH); addPosition(ys, 1 - cropH, 1 - cropH);
        float mx = 8 * d / w * cropW, my = (header + 8 * d) / h * cropH;
        float mb = 8 * d / h * cropH;
        for (Spec spec : specs) {
            addPosition(xs, spec.x - mx, 1 - cropW);
            addPosition(xs, spec.x - cropW + mx, 1 - cropW);
            addPosition(xs, spec.x - cropW / 2, 1 - cropW);
            addPosition(ys, spec.y - my, 1 - cropH);
            addPosition(ys, spec.y - cropH + mb, 1 - cropH);
            addPosition(ys, spec.y - cropH / 2, 1 - cropH);
        }
        float best = -Float.MAX_VALUE, bestX = xs.get(0), bestY = ys.get(0);
        for (float x : xs) for (float y : ys) {
            float score = -0.01f * (Math.abs(x + cropW / 2 - centerX)
                    + Math.abs(y + cropH / 2 - centerY));
            for (Spec spec : specs) {
                if (spec.x >= x + mx && spec.x <= x + cropW - mx
                        && spec.y >= y + my && spec.y <= y + cropH - mb) score += spec.selected ? 110 : 10;
                else if (spec.x >= x && spec.x <= x + cropW && spec.y >= y && spec.y <= y + cropH) score += 1;
                if (validBox(spec.box)) {
                    float overlap = Math.max(0, Math.min(x + cropW, spec.box[2]) - Math.max(x, spec.box[0]))
                            * Math.max(0, Math.min(y + cropH, spec.box[3]) - Math.max(y, spec.box[1]));
                    score += 0.1f * overlap / ((spec.box[2] - spec.box[0]) * (spec.box[3] - spec.box[1]));
                }
            }
            if (score > best) { best = score; bestX = x; bestY = y; }
        }
        return new Crop(new Rect(bestX, bestY, bestX + cropW, bestY + cropH), w, h);
    }

    private static List<Label> candidates(Spec spec, Point anchor, List<Point> anchors, Crop crop,
                                          float w, float h, float header, float d, List<Spec> specs) {
        float edge = 6 * d, topEdge = header + edge;
        if (spec.width <= 0 || spec.height <= 0 || spec.width > w - 2 * edge
                || spec.height > h - topEdge - edge) return Collections.emptyList();
        float maxX = w - edge - spec.width, maxY = h - edge - spec.height;
        List<Float> xs = new ArrayList<>(), ys = new ArrayList<>();
        for (int i = 0; i <= 8; i++) {
            xs.add(edge + (maxX - edge) * i / 8);
            ys.add(topEdge + (maxY - topEdge) * i / 8);
        }
        addPositionInRange(xs, anchor.x - spec.width - 18 * d, edge, maxX);
        addPositionInRange(xs, anchor.x + 18 * d, edge, maxX);
        addPositionInRange(xs, anchor.x - spec.width / 2, edge, maxX);
        addPositionInRange(ys, anchor.y - spec.height - 18 * d, topEdge, maxY);
        addPositionInRange(ys, anchor.y + 18 * d, topEdge, maxY);
        addPositionInRange(ys, anchor.y - spec.height / 2, topEdge, maxY);
        List<ScoredLabel> scored = new ArrayList<>();
        for (float x : xs) for (float y : ys) {
            Rect rect = new Rect(x, y, x + spec.width, y + spec.height);
            boolean clear = true;
            for (Point point : anchors) {
                if (distanceToRect(point, rect) < 9 * d) { clear = false; break; }
            }
            if (!clear) continue;
            Point start = new Point(clamp(anchor.x, rect.left, rect.right),
                    clamp(anchor.y, rect.top, rect.bottom));
            int ownIndex = specs.indexOf(spec);
            for (int i = 0; i < anchors.size(); i++) {
                if (i != ownIndex && distanceToSegment(anchors.get(i), start, anchor) < 8 * d) {
                    clear = false; break;
                }
            }
            if (!clear) continue;
            float score = distance(start, anchor);
            for (Spec obstacle : specs) if (validBox(obstacle.box)) {
                Point a = crop.map(obstacle.box[0], obstacle.box[1]);
                Point b = crop.map(obstacle.box[2], obstacle.box[3]);
                float overlap = Math.max(0, Math.min(rect.right, b.x) - Math.max(rect.left, a.x))
                        * Math.max(0, Math.min(rect.bottom, b.y) - Math.max(rect.top, a.y));
                score += overlap / (d * d) * 0.035f;
            }
            scored.add(new ScoredLabel(new Label(spec.id, rect, anchor, start), score));
        }
        scored.sort(Comparator.comparingDouble(value -> value.score));
        List<Label> result = new ArrayList<>();
        for (int i = 0; i < Math.min(48, scored.size()); i++) result.add(scored.get(i).label);
        return result;
    }

    private static final class ScoredLabel {
        final Label label; final float score;
        ScoredLabel(Label label, float score) { this.label = label; this.score = score; }
    }

    private static final class Search {
        final List<Spec> specs;
        final List<List<Label>> candidates;
        final List<Label> current = new ArrayList<>();
        final float gap;
        List<Label> best;
        boolean bestHasSelected;
        int visits;
        Search(List<Spec> specs, List<List<Label>> candidates, float d) {
            this.specs = specs; this.candidates = candidates; gap = 3 * d;
        }
        boolean visit(int index) {
            if (++visits > 50000) return false;
            if (index == specs.size()) {
                boolean hasSelected = false;
                for (Label label : current) for (Spec spec : specs) {
                    if (spec.selected && spec.id.equals(label.id)) hasSelected = true;
                }
                if (best == null || (hasSelected && !bestHasSelected)
                        || (hasSelected == bestHasSelected && current.size() > best.size())) {
                    best = new ArrayList<>(current); bestHasSelected = hasSelected;
                }
                return current.size() == specs.size();
            }
            for (Label candidate : candidates.get(index)) {
                boolean clear = true;
                for (Label placed : current) {
                    if (inflate(candidate.bounds, gap).overlaps(placed.bounds)
                            || segmentRect(candidate.lineStart, candidate.anchor, inflate(placed.bounds, gap))
                            || segmentRect(placed.lineStart, placed.anchor, inflate(candidate.bounds, gap))
                            || intersect(candidate.lineStart, candidate.anchor, placed.lineStart, placed.anchor)) {
                        clear = false; break;
                    }
                }
                if (clear) {
                    current.add(candidate);
                    if (visit(index + 1)) return true;
                    current.remove(current.size() - 1);
                }
            }
            return visit(index + 1);
        }
    }

    private static Rect inflate(Rect r, float amount) {
        return new Rect(r.left - amount, r.top - amount, r.right + amount, r.bottom + amount);
    }
    private static boolean segmentRect(Point a, Point b, Rect r) {
        if (r.contains(a.x, a.y) || r.contains(b.x, b.y)) return true;
        Point tl = new Point(r.left, r.top), tr = new Point(r.right, r.top);
        Point bl = new Point(r.left, r.bottom), br = new Point(r.right, r.bottom);
        return intersect(a, b, tl, tr) || intersect(a, b, tr, br)
                || intersect(a, b, br, bl) || intersect(a, b, bl, tl);
    }
    public static boolean intersect(Point a, Point b, Point c, Point d) {
        float abC = cross(a, b, c), abD = cross(a, b, d);
        float cdA = cross(c, d, a), cdB = cross(c, d, b);
        if (Math.abs(abC) < 0.001f && onSegment(a, b, c)) return true;
        if (Math.abs(abD) < 0.001f && onSegment(a, b, d)) return true;
        if (Math.abs(cdA) < 0.001f && onSegment(c, d, a)) return true;
        if (Math.abs(cdB) < 0.001f && onSegment(c, d, b)) return true;
        return ((abC > 0) != (abD > 0)) && ((cdA > 0) != (cdB > 0));
    }
    private static float cross(Point a, Point b, Point c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }
    private static boolean onSegment(Point a, Point b, Point p) {
        return p.x >= Math.min(a.x, b.x) - 0.001f && p.x <= Math.max(a.x, b.x) + 0.001f
                && p.y >= Math.min(a.y, b.y) - 0.001f && p.y <= Math.max(a.y, b.y) + 0.001f;
    }
    private static float distanceToSegment(Point p, Point a, Point b) {
        float dx = b.x - a.x, dy = b.y - a.y, length = dx * dx + dy * dy;
        if (length == 0) return distance(p, a);
        float t = clamp(((p.x - a.x) * dx + (p.y - a.y) * dy) / length, 0, 1);
        return distance(p, new Point(a.x + t * dx, a.y + t * dy));
    }
    private static float distanceToRect(Point p, Rect r) {
        return distance(p, new Point(clamp(p.x, r.left, r.right), clamp(p.y, r.top, r.bottom)));
    }
    private static float distance(Point a, Point b) {
        return (float) Math.hypot(a.x - b.x, a.y - b.y);
    }
    private static boolean validBox(float[] box) {
        return box != null && box.length >= 4 && unit(box[0]) && unit(box[1]) && unit(box[2])
                && unit(box[3]) && box[2] > box[0] && box[3] > box[1];
    }
    private static boolean unit(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value) && value >= 0 && value <= 1;
    }
    private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(max, value)); }
    private static void addPosition(List<Float> values, float value, float maximum) {
        values.add(clamp(value, 0, Math.max(0, maximum)));
    }
    private static void addPositionInRange(List<Float> values, float value, float min, float max) {
        values.add(clamp(value, min, max));
    }
}
