package com.example.couplecredit.navigation;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class FeatureDef {
    public enum Kind {
        ROOT,
        ACTION
    }

    public enum Availability {
        READY
    }

    private final String featureId;
    private final String routeId;
    private final String group;
    private final String title;
    private final String shortLabel;
    private final String description;
    private final int iconResId;
    private final List<String> aliases;
    private final List<String> relatedFeatureIds;
    private final Kind kind;
    private final boolean requiresLogin;
    private final boolean pinnable;
    private final Availability availability;

    FeatureDef(@NonNull String featureId, @NonNull String routeId, @NonNull String group,
               @NonNull String title, @NonNull String shortLabel, @NonNull String description,
               int iconResId, @NonNull List<String> aliases, @NonNull List<String> relatedFeatureIds,
               @NonNull Kind kind, boolean requiresLogin, boolean pinnable) {
        this.featureId = featureId;
        this.routeId = routeId;
        this.group = group;
        this.title = title;
        this.shortLabel = shortLabel;
        this.description = description;
        this.iconResId = iconResId;
        this.aliases = Collections.unmodifiableList(new ArrayList<>(aliases));
        this.relatedFeatureIds = Collections.unmodifiableList(new ArrayList<>(relatedFeatureIds));
        this.kind = kind;
        this.requiresLogin = requiresLogin;
        this.pinnable = pinnable;
        this.availability = Availability.READY;
    }

    @NonNull public String getFeatureId() { return featureId; }
    @NonNull public String getRouteId() { return routeId; }
    @NonNull public String getGroup() { return group; }
    @NonNull public String getTitle() { return title; }
    @NonNull public String getShortLabel() { return shortLabel; }
    @NonNull public String getDescription() { return description; }
    public int getIconResId() { return iconResId; }
    @NonNull public List<String> getAliases() { return aliases; }
    @NonNull public List<String> getRelatedFeatureIds() { return relatedFeatureIds; }
    @NonNull public Kind getKind() { return kind; }
    public boolean requiresLogin() { return requiresLogin; }
    public boolean isPinnable() { return pinnable && kind == Kind.ROOT; }
    @NonNull public Availability getAvailability() { return availability; }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof FeatureDef)) return false;
        FeatureDef that = (FeatureDef) other;
        return featureId.equals(that.featureId) && routeId.equals(that.routeId)
                && group.equals(that.group) && kind == that.kind;
    }

    @Override
    public int hashCode() {
        return Objects.hash(featureId, routeId, group, kind);
    }
}
