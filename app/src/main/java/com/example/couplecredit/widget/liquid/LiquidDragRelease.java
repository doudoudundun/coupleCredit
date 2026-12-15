package com.example.couplecredit.widget.liquid;

/** The release pose shared by the dragged content and its shadow; no Android dependency. */
final class LiquidDragRelease {
    private boolean active;
    private boolean removing;
    private float startX;
    private float startY;
    private float startLift;
    private float startScale;
    private float x;
    private float y;
    private float lift;
    private float scale;
    private float alpha;

    void begin(float x, float y, float lift, float scale, boolean removing) {
        active = true;
        this.removing = removing;
        startX = this.x = x;
        startY = this.y = y;
        startLift = this.lift = unit(lift);
        startScale = this.scale = scale;
        alpha = 1f;
    }

    void update(float progress, float restX, float restY, float restScale) {
        if (!active) return;
        float t = unit(progress);
        // Removal fades at the last held position. Other releases converge on the
        // current slot pose, including an edit-mode exit that is still animating.
        x = removing ? startX : mix(startX, restX, t);
        y = removing ? startY : mix(startY, restY, t);
        lift = startLift * (1f - t);
        scale = mix(startScale, removing ? restScale * 0.9f : restScale, t);
        alpha = removing ? 1f - t : 1f;
    }

    void clear() {
        active = false;
        removing = false;
        startX = startY = startLift = startScale = 0f;
        x = y = lift = scale = alpha = 0f;
    }

    boolean isActive() { return active; }
    float getX() { return x; }
    float getY() { return y; }
    float getLift() { return lift; }
    float getScale() { return scale; }
    float getAlpha() { return alpha; }

    private static float unit(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static float mix(float from, float to, float t) {
        return from + (to - from) * t;
    }
}
