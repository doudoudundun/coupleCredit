package com.example.couplecredit.featurehub;

public final class LayoutGroup {
    private String id;
    private String title;
    private int order;

    private LayoutGroup() {
    }

    public LayoutGroup(String id, String title, int order) {
        this.id = id;
        this.title = title;
        this.order = order;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public int getOrder() { return order; }

    void setTitle(String title) { this.title = title; }
    void setOrder(int order) { this.order = order; }

    LayoutGroup copy() {
        return new LayoutGroup(id, title, order);
    }
}
