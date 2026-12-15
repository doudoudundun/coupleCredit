package com.example.couplecredit.featurehub;

public final class LayoutCard {
    private String featureId;
    private String groupId;
    private int order;
    private CardSize size;
    private Boolean visible;

    private LayoutCard() {
    }

    public LayoutCard(String featureId, String groupId, int order, CardSize size, boolean visible) {
        this.featureId = featureId;
        this.groupId = groupId;
        this.order = order;
        this.size = size;
        this.visible = visible;
    }

    public String getFeatureId() { return featureId; }
    public String getGroupId() { return groupId; }
    public int getOrder() { return order; }
    public CardSize getSize() { return size; }
    public boolean isVisible() { return visible == null || visible; }

    void setGroupId(String groupId) { this.groupId = groupId; }
    void setOrder(int order) { this.order = order; }
    void setSize(CardSize size) { this.size = size; }
    void setVisible(boolean visible) { this.visible = visible; }

    LayoutCard copy() {
        LayoutCard copy = new LayoutCard(featureId, groupId, order, size, isVisible());
        copy.visible = visible;
        return copy;
    }
}
