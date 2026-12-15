package com.example.couplecredit.widget;

import com.example.couplecredit.api.FoodVisionModels;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Deterministic photo/label geometry without Android classes, so JVM tests exercise the real rules. */
public final class FoodAnnotationLayout {
    public static final int MAX_LABELS = 4;

    private FoodAnnotationLayout() { }

    public static final class Rect {
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        Rect(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public boolean contains(float x, float y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }

        public boolean overlaps(Rect other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }

        float width() {
            return right - left;
        }

        float height() {
            return bottom - top;
        }

        float centerX() {
            return (left + right) / 2;
        }

        float centerY() {
            return (top + bottom) / 2;
        }
    }

    public static final class Point {
        public final float x;
        public final float y;

        Point(float x, float y) {
            this.x = x;
            this.y = y;
        }
    }

    /** Production input: stable ID, actual normalized anchor and the complete calorie-line width. */
    public static final class LabelSpec {
        public final String itemId;
        public final float anchorX;
        public final float anchorY;
        public final float minimumWidth;
        public final boolean selected;

        public LabelSpec(String itemId, float anchorX, float anchorY, float minimumWidth) {
            this(itemId, anchorX, anchorY, minimumWidth, false);
        }

        public LabelSpec(String itemId, float anchorX, float anchorY, float minimumWidth,
                         boolean selected) {
            this.itemId = itemId;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.minimumWidth = minimumWidth;
            this.selected = selected;
        }
    }

    /** The exact cubic scored by the rail layout and subsequently drawn by the view. */
    public static final class Cubic {
        public final Point start;
        public final Point control1;
        public final Point control2;
        public final Point end;

        Cubic(Point start, Point control1, Point control2, Point end) {
            this.start = start;
            this.control1 = control1;
            this.control2 = control2;
            this.end = end;
        }
    }

    public static final class Label {
        public final String itemId;
        public final Rect bounds;
        /** Actual fitted-photo anchor; retained for drawing and geometry checks. */
        public final Point anchor;
        /** 0 = left edge, 1 = right edge, -1 = lower fallback rail. */
        public final int side;
        public final boolean floating;
        public final Cubic leader;

        Label(String itemId, Rect bounds) {
            this(itemId, bounds, null, -1, false);
        }

        Label(String itemId, Rect bounds, Point anchor, int side, boolean floating) {
            this(itemId, bounds, anchor, side, floating, null);
        }

        Label(String itemId, Rect bounds, Point anchor, int side, boolean floating, Cubic leader) {
            this.itemId = itemId;
            this.bounds = bounds;
            this.anchor = anchor;
            this.side = side;
            this.floating = floating;
            this.leader = leader;
        }
    }

    public static final class Result {
        public final Rect photo;
        /** Full image stage, including letterbox space that can hold nearby floating labels. */
        public final Rect stage;
        public final List<Label> labels;
        public final float height;

        Result(Rect photo, List<Label> labels, float height) {
            this(photo, photo, labels, height);
        }

        Result(Rect photo, Rect stage, List<Label> labels, float height) {
            this.photo = photo;
            this.stage = stage;
            this.labels = labels;
            this.height = height;
        }
    }

    /** Adaptive bounded label rail; retained for existing callers and JVM contract tests. */
    public static Result layout(float width, float imageWidth, float imageHeight,
                                List<String> labelItemIds, float density) {
        float d = density > 0 ? density : 1;
        return layout(width, imageWidth, imageHeight, labelItemIds, density, 48 * d);
    }

    /** The view supplies a Paint-derived height so system font scaling cannot clip either line. */
    public static Result layout(float width, float imageWidth, float imageHeight,
                                List<String> labelItemIds, float density, float measuredLabelHeight) {
        return layout(width, imageWidth, imageHeight, labelItemIds, density, measuredLabelHeight, 0);
    }

    /** Switches to one column when two cards cannot hold the Paint-measured calorie lines. */
    public static Result layout(float width, float imageWidth, float imageHeight,
                                List<String> labelItemIds, float density, float measuredLabelHeight,
                                float measuredMinLabelWidth) {
        float d = density > 0 ? density : 1;
        PhotoStage photoStage = photoStage(width, imageWidth, imageHeight, d);
        int count = Math.min(MAX_LABELS, labelItemIds == null ? 0 : labelItemIds.size());
        List<LabelSpec> specs = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            specs.add(new LabelSpec(labelItemIds.get(index), 0.5f, 0.5f, measuredMinLabelWidth));
        }
        return rail(photoStage, specs, d, measuredLabelHeight, 48 * d);
    }

    /**
     * Compatibility entry: visible anchors are protected; production uses the overload below with
     * every located anchor, including foods whose label is not currently visible.
     */
    public static Result layoutAnchored(float width, float imageWidth, float imageHeight,
                                        List<LabelSpec> source, List<Rect> normalizedObstacles,
                                        float density, float measuredLabelHeight) {
        return layoutAnchored(width, imageWidth, imageHeight, source, normalizedObstacles,
                sourceAnchors(source), density, measuredLabelHeight);
    }

    /**
     * Places compact labels near their real anchors without covering any located anchor. Per-food
     * box overlap is normalized by that food's own area and is a hard budget, not a trade-off.
     * Impossible/large-font cases use the photo-external rail. Boxes come from trusted visual data.
     */
    public static Result layoutAnchored(float width, float imageWidth, float imageHeight,
                                        List<LabelSpec> source, List<Rect> normalizedObstacles,
                                        List<Point> normalizedLocatedAnchors,
                                        float density, float measuredLabelHeight) {
        float d = density > 0 ? density : 1;
        PhotoStage photoStage = photoStage(width, imageWidth, imageHeight, d);
        int count = Math.min(MAX_LABELS, source == null ? 0 : source.size());
        List<LabelSpec> specs = new ArrayList<>();
        if (source != null) specs.addAll(source.subList(0, count));
        if (count == 0) {
            return new Result(photoStage.photo, photoStage.stage, Collections.emptyList(),
                    photoStage.stage.bottom + 8 * d);
        }

        float labelHeight = Math.max(52 * d, measuredLabelHeight);
        float edge = 4 * d;
        float centerGap = 12 * d;
        float maximumCardWidth = (photoStage.stage.width() - edge * 2 - centerGap) / 2;
        boolean canFloat = maximumCardWidth >= 76 * d && photoStage.stage.height() >= labelHeight + edge * 2;
        for (LabelSpec spec : specs) {
            if (spec.minimumWidth > maximumCardWidth) canFloat = false;
        }
        if (canFloat) {
            List<Rect> obstacles = photoObstacles(photoStage.photo, normalizedObstacles);
            List<Point> anchors = photoAnchors(photoStage.photo, normalizedLocatedAnchors);
            List<List<Candidate>> candidates = new ArrayList<>();
            for (LabelSpec spec : specs) {
                candidates.add(candidates(photoStage, spec, obstacles, anchors,
                        maximumCardWidth, labelHeight, d));
            }
            Search search = new Search(candidates, d, obstacles.size());
            search.visit(0, 0);
            if (search.best != null) {
                List<Label> labels = new ArrayList<>();
                for (int index = 0; index < count; index++) {
                    Candidate candidate = search.best[index];
                    labels.add(new Label(specs.get(index).itemId, candidate.bounds,
                            candidate.anchor, candidate.side, true));
                }
                return new Result(photoStage.photo, photoStage.stage, labels,
                        photoStage.stage.bottom + 8 * d);
            }
        }
        return rail(photoStage, specs, d, measuredLabelHeight, 52 * d);
    }

    private static List<Point> sourceAnchors(List<LabelSpec> source) {
        List<Point> anchors = new ArrayList<>();
        if (source != null) {
            for (LabelSpec spec : source) anchors.add(new Point(spec.anchorX, spec.anchorY));
        }
        return anchors;
    }

    private static final class PhotoStage {
        final Rect photo;
        final Rect stage;

        PhotoStage(Rect photo, Rect stage) {
            this.photo = photo;
            this.stage = stage;
        }
    }

    private static PhotoStage photoStage(float width, float imageWidth, float imageHeight, float d) {
        float padding = 8 * d;
        if (width <= padding * 2 + 1) throw new IllegalArgumentException("width too small");
        float safeImageWidth = imageWidth > 0 ? imageWidth : 4;
        float safeImageHeight = imageHeight > 0 ? imageHeight : 3;
        float availableWidth = width - padding * 2;
        float photoAreaHeight = availableWidth * safeImageHeight / safeImageWidth;
        // Landscape phones have little vertical space; annotation controls remain reachable.
        float maxPhotoHeight = Math.min(width * 0.95f, 320 * d);
        photoAreaHeight = Math.max(Math.min(180 * d, maxPhotoHeight),
                Math.min(maxPhotoHeight, photoAreaHeight));
        float scale = Math.min(availableWidth / safeImageWidth, photoAreaHeight / safeImageHeight);
        float photoWidth = safeImageWidth * scale;
        float photoHeight = safeImageHeight * scale;
        float photoLeft = (width - photoWidth) / 2;
        float photoTop = padding + (photoAreaHeight - photoHeight) / 2;
        Rect photo = new Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight);
        Rect stage = new Rect(padding, padding, width - padding, padding + photoAreaHeight);
        return new PhotoStage(photo, stage);
    }

    private static Result rail(PhotoStage photoStage, List<LabelSpec> specs, float d,
                               float measuredLabelHeight, float minimumLabelHeight) {
        float gap = 8 * d;
        int count = specs.size();
        int columns = count == 1 ? 1 : 2;
        float availableWidth = photoStage.stage.width();
        float twoColumnWidth = (availableWidth - gap) / 2;
        float maximumMinimumWidth = 0;
        for (LabelSpec spec : specs) maximumMinimumWidth = Math.max(maximumMinimumWidth, spec.minimumWidth);
        if (count > 1 && maximumMinimumWidth > twoColumnWidth) columns = 1;
        float labelHeight = measuredLabelHeight > 0
                ? Math.max(minimumLabelHeight, measuredLabelHeight) : minimumLabelHeight;
        float labelWidth = (availableWidth - (columns - 1) * gap) / columns;
        float firstTop = photoStage.stage.bottom + gap;
        List<Rect> slots = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            int row = index / columns;
            int column = index % columns;
            float left = photoStage.stage.left + column * (labelWidth + gap);
            float top = firstTop + row * (labelHeight + gap);
            slots.add(new Rect(left, top, left + labelWidth, top + labelHeight));
        }

        RailSearch search = new RailSearch(photoStage, specs, slots, d);
        search.visit(0, 0, 0);
        Label[] labelsBySpec = new Label[count];
        for (int slot = 0; slot < count; slot++) {
            RailRoute choice = search.best[slot];
            LabelSpec spec = specs.get(choice.specIndex);
            labelsBySpec[choice.specIndex] = new Label(spec.itemId, slots.get(slot),
                    choice.cubic.end, -1, false, choice.cubic);
        }
        List<Label> labels = new ArrayList<>();
        Collections.addAll(labels, labelsBySpec);
        int rows = count == 0 ? 0 : (count + columns - 1) / columns;
        float height = count == 0 ? photoStage.stage.bottom + 8 * d
                : firstTop + rows * labelHeight + (rows - 1) * gap + 8 * d;
        return new Result(photoStage.photo, photoStage.stage, labels, height);
    }

    private static final class RailRoute {
        final int specIndex;
        final int slotIndex;
        final int id;
        final Cubic cubic;
        final Point[] samples;
        final double cost;

        RailRoute(int specIndex, int slotIndex, int id, Cubic cubic, Point[] samples, double cost) {
            this.specIndex = specIndex;
            this.slotIndex = slotIndex;
            this.id = id;
            this.cubic = cubic;
            this.samples = samples;
            this.cost = cost;
        }
    }

    /** At most 4! assignments and three ports per card; normal floating labels never enter here. */
    private static final class RailSearch {
        static final double CROSSING_COST = 100000;
        static final double INVALID_ROUTE_COST = 1000000;
        final List<Rect> slots;
        final float density;
        final float viewWidth;
        final RailRoute[][][] routes;
        final boolean[][] crossings;
        final RailRoute[] current;
        RailRoute[] best;
        double bestCost = Double.MAX_VALUE;

        RailSearch(PhotoStage photoStage, List<LabelSpec> specs, List<Rect> slots, float d) {
            this.slots = slots;
            density = d;
            viewWidth = photoStage.stage.right + 8 * d;
            routes = new RailRoute[specs.size()][slots.size()][];
            current = new RailRoute[slots.size()];
            List<RailRoute> allRoutes = new ArrayList<>();
            for (int specIndex = 0; specIndex < specs.size(); specIndex++) {
                LabelSpec spec = specs.get(specIndex);
                Point anchor = toPhotoPoint(photoStage.photo, spec.anchorX, spec.anchorY);
                for (int slotIndex = 0; slotIndex < slots.size(); slotIndex++) {
                    List<RailRoute> candidates = new ArrayList<>();
                    Rect bounds = slots.get(slotIndex);
                    float startX = clamp(anchor.x, bounds.left + 16 * d, bounds.right - 16 * d);
                    Point topStart = new Point(startX, bounds.top);
                    addRoute(candidates, allRoutes, specIndex, slotIndex, new Cubic(topStart,
                            new Point(startX, bounds.top - 18 * d),
                            new Point(anchor.x, Math.min(anchor.y + 18 * d, bounds.top - 2 * d)), anchor));
                    for (int side = 0; side <= 1; side++) {
                        float sideX = side == 0 ? bounds.left : bounds.right;
                        float corridorX = corridorX(bounds, side, viewWidth);
                        Point sideStart = new Point(sideX, bounds.top + 16 * d);
                        addRoute(candidates, allRoutes, specIndex, slotIndex, new Cubic(sideStart,
                                new Point(corridorX, sideStart.y),
                                new Point(corridorX, Math.min(anchor.y + 18 * d, sideStart.y - 2 * d)), anchor));
                    }
                    routes[specIndex][slotIndex] = candidates.toArray(new RailRoute[0]);
                }
            }
            crossings = new boolean[allRoutes.size()][allRoutes.size()];
            for (int first = 0; first < allRoutes.size(); first++) {
                for (int second = first + 1; second < allRoutes.size(); second++) {
                    boolean intersect = sampledRoutesIntersect(allRoutes.get(first).samples,
                            allRoutes.get(second).samples);
                    crossings[first][second] = intersect;
                    crossings[second][first] = intersect;
                }
            }
        }

        private float corridorX(Rect bounds, int side, float viewWidth) {
            float boundary = side == 0 ? 0 : viewWidth;
            for (Rect other : slots) {
                if (other == bounds || other.top >= bounds.bottom || other.bottom <= bounds.top) continue;
                if (side == 0 && other.right <= bounds.left) {
                    boundary = Math.max(boundary, other.right);
                } else if (side == 1 && other.left >= bounds.right) {
                    boundary = Math.min(boundary, other.left);
                }
            }
            float cardEdge = side == 0 ? bounds.left : bounds.right;
            // Leave room for Canvas's approximating chords at upper-card corners. The outer
            // gutter can lean toward the view edge; shared gutters retain their middle lane.
            float gutterFraction = boundary == 0 || boundary == viewWidth ? 0.25f : 0.5f;
            return boundary + (cardEdge - boundary) * gutterFraction;
        }

        private void addRoute(List<RailRoute> candidates, List<RailRoute> allRoutes,
                              int specIndex, int slotIndex, Cubic cubic) {
            Point[] samples = sample(cubic, 32);
            int cardHits = 0;
            for (int other = 0; other < slots.size(); other++) {
                Rect bounds = slots.get(other);
                if (other != slotIndex) {
                    // Avoid near-tangent routes that a coarser Canvas approximation can cut
                    // across. Keep the intentional port on its own card unexpanded.
                    bounds = new Rect(bounds.left - density, bounds.top - density,
                            bounds.right + density, bounds.bottom + density);
                }
                if (routeEntersRect(samples, bounds)) cardHits++;
            }
            boolean outside = false;
            double length = 0;
            for (int index = 0; index < samples.length; index++) {
                Point point = samples[index];
                if (point.x < 0 || point.x > viewWidth || point.y < 0) outside = true;
                if (index > 0) {
                    Point previous = samples[index - 1];
                    length += Math.hypot(point.x - previous.x, point.y - previous.y) / density;
                }
            }
            double cost = length + (cardHits > 0 || outside ? INVALID_ROUTE_COST : 0);
            RailRoute route = new RailRoute(specIndex, slotIndex, allRoutes.size(), cubic, samples, cost);
            candidates.add(route);
            allRoutes.add(route);
        }

        void visit(int slot, int usedSpecs, double cost) {
            if (cost >= bestCost) return;
            if (slot == slots.size()) {
                bestCost = cost;
                best = current.clone();
                return;
            }
            for (int specIndex = 0; specIndex < routes.length; specIndex++) {
                if ((usedSpecs & (1 << specIndex)) != 0) continue;
                for (RailRoute route : routes[specIndex][slot]) {
                    double candidateCost = cost + route.cost;
                    for (int previous = 0; previous < slot; previous++) {
                        if (crossings[route.id][current[previous].id]) candidateCost += CROSSING_COST;
                    }
                    if (candidateCost >= bestCost) continue;
                    current[slot] = route;
                    visit(slot + 1, usedSpecs | (1 << specIndex), candidateCost);
                }
            }
        }
    }

    private static Point[] sample(Cubic cubic, int segments) {
        Point[] points = new Point[segments + 1];
        for (int index = 0; index <= segments; index++) {
            float t = (float) index / segments;
            float u = 1 - t;
            float a = u * u * u;
            float b = 3 * u * u * t;
            float c = 3 * u * t * t;
            float e = t * t * t;
            points[index] = new Point(
                    a * cubic.start.x + b * cubic.control1.x + c * cubic.control2.x + e * cubic.end.x,
                    a * cubic.start.y + b * cubic.control1.y + c * cubic.control2.y + e * cubic.end.y);
        }
        return points;
    }

    static boolean leadersCross(Cubic first, Cubic second) {
        return sampledRoutesIntersect(sample(first, 32), sample(second, 32));
    }

    static boolean leaderEntersRect(Cubic cubic, Rect bounds) {
        return routeEntersRect(sample(cubic, 32), bounds);
    }

    private static boolean sampledRoutesIntersect(Point[] first, Point[] second) {
        for (int a = 1; a < first.length; a++) {
            for (int b = 1; b < second.length; b++) {
                if (segmentsIntersect(first[a - 1], first[a], second[b - 1], second[b])) return true;
            }
        }
        return false;
    }

    private static boolean routeEntersRect(Point[] samples, Rect bounds) {
        // Match Canvas diagnostics: an intentional edge port is not a card intersection.
        Rect inset = new Rect(bounds.left + Math.min(1, bounds.width() / 4),
                bounds.top + Math.min(1, bounds.height() / 4),
                bounds.right - Math.min(1, bounds.width() / 4),
                bounds.bottom - Math.min(1, bounds.height() / 4));
        for (int index = 1; index < samples.length; index++) {
            if (segmentTouchesRect(samples[index - 1], samples[index], inset)) return true;
        }
        return false;
    }

    private static List<Rect> photoObstacles(Rect photo, List<Rect> normalized) {
        List<Rect> result = new ArrayList<>();
        if (normalized == null) return result;
        for (Rect obstacle : normalized) {
            if (obstacle == null) continue;
            Point topLeft = toPhotoPoint(photo, obstacle.left, obstacle.top);
            Point bottomRight = toPhotoPoint(photo, obstacle.right, obstacle.bottom);
            result.add(new Rect(Math.min(topLeft.x, bottomRight.x), Math.min(topLeft.y, bottomRight.y),
                    Math.max(topLeft.x, bottomRight.x), Math.max(topLeft.y, bottomRight.y)));
        }
        return result;
    }

    private static List<Point> photoAnchors(Rect photo, List<Point> normalized) {
        List<Point> result = new ArrayList<>();
        if (normalized == null) return result;
        for (Point anchor : normalized) {
            if (anchor != null) result.add(toPhotoPoint(photo, anchor.x, anchor.y));
        }
        return result;
    }

    /** Total per-food box budget shared by all labels; relative area treats small foods equally. */
    private static final float MAX_FOOD_BOX_OCCLUSION = 0.08f;
    private static final float ANCHOR_CLEARANCE_DP = 4;

    private static final class Candidate {
        final Rect bounds;
        final Point anchor;
        final Point start;
        final int side;
        final float cost;
        final float[] foodOcclusion;

        Candidate(Rect bounds, Point anchor, Point start, int side, float cost,
                  float[] foodOcclusion) {
            this.bounds = bounds;
            this.anchor = anchor;
            this.start = start;
            this.side = side;
            this.cost = cost;
            this.foodOcclusion = foodOcclusion;
        }
    }

    private static List<Candidate> candidates(PhotoStage photoStage, LabelSpec spec,
                                               List<Rect> obstacles, List<Point> locatedAnchors,
                                               float maximumCardWidth, float labelHeight, float d) {
        float edge = 4 * d;
        float gap = 7 * d;
        float comfortableWidth = Math.min(maximumCardWidth,
                Math.max(Math.min(132 * d, maximumCardWidth), spec.minimumWidth));
        float compactWidth = Math.min(comfortableWidth, Math.max(76 * d, spec.minimumWidth));
        List<Float> widths = new ArrayList<>();
        widths.add(comfortableWidth);
        if (comfortableWidth - compactWidth >= d) widths.add(compactWidth);
        Point anchor = toPhotoPoint(photoStage.photo, spec.anchorX, spec.anchorY);
        float minTop = photoStage.stage.top + edge;
        float maxTop = photoStage.stage.bottom - edge - labelHeight;
        List<Float> tops = new ArrayList<>();
        tops.add(clamp(anchor.y - labelHeight / 2, minTop, maxTop));
        int slots = Math.min(MAX_LABELS, Math.max(1,
                (int) Math.floor((photoStage.stage.height() - edge * 2 + gap) / (labelHeight + gap))));
        for (int slot = 0; slot < slots; slot++) {
            float top = slots == 1 ? (minTop + maxTop) / 2
                    : minTop + slot * (maxTop - minTop) / (slots - 1);
            if (!containsNear(tops, top, d)) tops.add(top);
        }

        List<Candidate> result = new ArrayList<>();
        for (float cardWidth : widths) {
            float minLeft = photoStage.stage.left + edge;
            float maxLeft = photoStage.stage.right - edge - cardWidth;
            float left = clamp(photoStage.photo.left - 6 * d - cardWidth, minLeft, maxLeft);
            float right = clamp(photoStage.photo.right + 6 * d, minLeft, maxLeft);
            for (int side = 0; side <= 1; side++) {
                for (float top : tops) {
                    Rect bounds = new Rect(side == 0 ? left : right, top,
                            (side == 0 ? left : right) + cardWidth, top + labelHeight);
                    if (coversLocatedAnchor(bounds, locatedAnchors, d)) continue;
                    float startX = side == 0 ? bounds.right : bounds.left;
                    float startY = clamp(anchor.y, bounds.top + 13 * d, bounds.bottom - 13 * d);
                    Point start = new Point(startX, startY);
                    float distance = (float) Math.hypot(anchor.x - startX, anchor.y - startY) / d;
                    float cost = distance * 1.1f + Math.abs(bounds.centerY() - anchor.y) / d * 0.25f;
                    cost += (comfortableWidth - cardWidth) / d * 0.2f;
                    int naturalSide = anchor.x <= photoStage.photo.centerX() ? 0 : 1;
                    if (side != naturalSide) cost += 18;
                    float[] foodOcclusion = new float[obstacles.size()];
                    boolean withinFoodBudget = true;
                    for (int index = 0; index < obstacles.size(); index++) {
                        Rect obstacle = obstacles.get(index);
                        float ratio = intersectionArea(bounds, obstacle)
                                / Math.max(1, obstacle.width() * obstacle.height());
                        foodOcclusion[index] = ratio;
                        cost += ratio * 1800;
                        if (ratio > MAX_FOOD_BOX_OCCLUSION + 0.0001f) {
                            withinFoodBudget = false;
                            break;
                        }
                    }
                    if (withinFoodBudget) {
                        result.add(new Candidate(bounds, anchor, start, side, cost, foodOcclusion));
                    }
                }
            }
        }
        result.sort(Comparator.comparingDouble(candidate -> candidate.cost));
        return result;
    }

    private static boolean coversLocatedAnchor(Rect bounds, List<Point> anchors, float d) {
        float clearance = ANCHOR_CLEARANCE_DP * d;
        Rect protectedBounds = new Rect(bounds.left - clearance, bounds.top - clearance,
                bounds.right + clearance, bounds.bottom + clearance);
        for (Point anchor : anchors) {
            if (protectedBounds.contains(anchor.x, anchor.y)) return true;
        }
        return false;
    }

    /** Exhaustive over at most four small candidate sets; deterministic and bounded. */
    private static final class Search {
        final List<List<Candidate>> candidates;
        final Candidate[] current;
        final float gap;
        final float[] foodOcclusion;
        Candidate[] best;
        double bestCost = Double.MAX_VALUE;

        Search(List<List<Candidate>> candidates, float d, int foodCount) {
            this.candidates = candidates;
            this.current = new Candidate[candidates.size()];
            this.gap = 6 * d;
            this.foodOcclusion = new float[foodCount];
        }

        void visit(int index, double cost) {
            if (cost >= bestCost) return;
            if (index == candidates.size()) {
                bestCost = cost;
                best = current.clone();
                return;
            }
            for (Candidate candidate : candidates.get(index)) {
                double candidateCost = cost + candidate.cost;
                if (candidateCost >= bestCost) continue;
                boolean valid = true;
                for (int food = 0; food < foodOcclusion.length; food++) {
                    if (foodOcclusion[food] + candidate.foodOcclusion[food]
                            > MAX_FOOD_BOX_OCCLUSION + 0.0001f) {
                        valid = false;
                        break;
                    }
                }
                for (int other = 0; valid && other < index; other++) {
                    Candidate previous = current[other];
                    if (tooClose(candidate.bounds, previous.bounds, gap)) {
                        valid = false;
                        break;
                    }
                    if (segmentsCross(candidate.start, candidate.anchor, previous.start, previous.anchor)) {
                        candidateCost += 140;
                    }
                    if (segmentTouchesRect(candidate.start, candidate.anchor, previous.bounds)
                            || segmentTouchesRect(previous.start, previous.anchor, candidate.bounds)) {
                        candidateCost += 180;
                    }
                }
                if (!valid || candidateCost >= bestCost) continue;
                current[index] = candidate;
                for (int food = 0; food < foodOcclusion.length; food++) {
                    foodOcclusion[food] += candidate.foodOcclusion[food];
                }
                visit(index + 1, candidateCost);
                for (int food = 0; food < foodOcclusion.length; food++) {
                    foodOcclusion[food] -= candidate.foodOcclusion[food];
                }
            }
        }
    }

    private static boolean containsNear(List<Float> values, float value, float tolerance) {
        for (float existing : values) if (Math.abs(existing - value) < tolerance) return true;
        return false;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static boolean tooClose(Rect a, Rect b, float gap) {
        return a.left < b.right + gap && a.right + gap > b.left
                && a.top < b.bottom + gap && a.bottom + gap > b.top;
    }

    private static float intersectionArea(Rect a, Rect b) {
        float width = Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left));
        float height = Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
        return width * height;
    }

    private static float orientation(Point a, Point b, Point c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    private static boolean segmentsCross(Point a, Point b, Point c, Point d) {
        return orientation(a, b, c) * orientation(a, b, d) < 0
                && orientation(c, d, a) * orientation(c, d, b) < 0;
    }

    private static boolean onSegment(Point a, Point b, Point point) {
        return point.x >= Math.min(a.x, b.x) - 0.001 && point.x <= Math.max(a.x, b.x) + 0.001
                && point.y >= Math.min(a.y, b.y) - 0.001 && point.y <= Math.max(a.y, b.y) + 0.001
                && Math.abs(orientation(a, b, point)) < 0.01;
    }

    private static boolean segmentsIntersect(Point a, Point b, Point c, Point d) {
        if (segmentsCross(a, b, c, d)) return true;
        return onSegment(a, b, c) || onSegment(a, b, d) || onSegment(c, d, a) || onSegment(c, d, b);
    }

    private static boolean segmentTouchesRect(Point start, Point end, Rect rect) {
        if (rect.contains(start.x, start.y) || rect.contains(end.x, end.y)) return true;
        Point topLeft = new Point(rect.left, rect.top);
        Point topRight = new Point(rect.right, rect.top);
        Point bottomLeft = new Point(rect.left, rect.bottom);
        Point bottomRight = new Point(rect.right, rect.bottom);
        return segmentsIntersect(start, end, topLeft, topRight)
                || segmentsIntersect(start, end, topRight, bottomRight)
                || segmentsIntersect(start, end, bottomRight, bottomLeft)
                || segmentsIntersect(start, end, bottomLeft, topLeft);
    }

    public static Point toPhotoPoint(Rect photo, float normalizedX, float normalizedY) {
        float x = Math.max(0, Math.min(1, normalizedX));
        float y = Math.max(0, Math.min(1, normalizedY));
        return new Point(photo.left + x * (photo.right - photo.left),
                photo.top + y * (photo.bottom - photo.top));
    }

    /** Ray-casting against the actual mask contour, never the rectangle prompt. */
    public static boolean pointInPolygon(float x, float y, List<FoodVisionModels.VisualPoint> polygon) {
        if (polygon == null || polygon.size() < 3) return false;
        boolean inside = false;
        for (int i = 0, j = polygon.size() - 1; i < polygon.size(); j = i++) {
            FoodVisionModels.VisualPoint a = polygon.get(i);
            FoodVisionModels.VisualPoint b = polygon.get(j);
            if (a == null || b == null) return false;
            boolean crosses = (a.y > y) != (b.y > y)
                    && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x;
            if (crosses) inside = !inside;
        }
        return inside;
    }

    public static List<String> ids(List<FoodVisionModels.AnalysisItem> items) {
        if (items == null) return Collections.emptyList();
        List<String> ids = new ArrayList<>();
        for (FoodVisionModels.AnalysisItem item : items) ids.add(item.ensureItemId());
        return ids;
    }
}
