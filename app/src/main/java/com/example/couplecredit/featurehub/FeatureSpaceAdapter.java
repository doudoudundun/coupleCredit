package com.example.couplecredit.featurehub;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class FeatureSpaceAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    public interface Listener {
        void onOpenFeature(String featureId);
        void onStartDrag(RecyclerView.ViewHolder holder);
        void onMoveEarlier(String featureId);
        void onMoveLater(String featureId);
        void onCardActions(View anchor, String featureId);
        void onGroupActions(View anchor, String groupId);
    }

    public static final class Row {
        final boolean header;
        final String groupId;
        final String groupTitle;
        final FeatureDef feature;
        final LayoutCard card;
        final boolean catalog;
        final boolean editableGroup;

        private Row(boolean header, String groupId, String groupTitle, FeatureDef feature,
                    LayoutCard card, boolean catalog, boolean editableGroup) {
            this.header = header;
            this.groupId = groupId;
            this.groupTitle = groupTitle;
            this.feature = feature;
            this.card = card;
            this.catalog = catalog;
            this.editableGroup = editableGroup;
        }

        public static Row header(String groupId, String title, boolean catalog, boolean editableGroup) {
            return new Row(true, groupId, title, null, null, catalog, editableGroup);
        }

        public static Row card(String groupId, FeatureDef feature, LayoutCard card, boolean catalog) {
            return new Row(false, groupId, null, feature, card, catalog, false);
        }
    }

    private final Listener listener;
    private final float fontScale;
    private final boolean landscape;
    private final List<Row> rows = new ArrayList<>();
    private boolean editing;
    private boolean dragAllowed;
    private Set<String> pinnedFeatureIds = Collections.emptySet();

    public FeatureSpaceAdapter(Listener listener, float fontScale, boolean landscape) {
        this.listener = listener;
        this.fontScale = fontScale;
        this.landscape = landscape;
    }

    public void submit(List<Row> newRows, boolean editing, boolean dragAllowed,
                       Set<String> pinnedFeatureIds) {
        List<Row> oldRows = new ArrayList<>(rows);
        List<Row> nextRows = newRows != null ? new ArrayList<>(newRows) : new ArrayList<>();
        boolean oldEditing = this.editing;
        boolean oldDragAllowed = this.dragAllowed;
        Set<String> oldPinned = this.pinnedFeatureIds;
        Set<String> nextPinned = pinnedFeatureIds != null ? new HashSet<>(pinnedFeatureIds) : Collections.emptySet();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldRows.size(); }
            @Override public int getNewListSize() { return nextRows.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                Row a = oldRows.get(oldPos);
                Row b = nextRows.get(newPos);
                if (a.header != b.header) return false;
                if (a.header) return Objects.equals(a.groupId, b.groupId) && a.catalog == b.catalog;
                String idA = a.feature != null ? a.feature.getFeatureId() : null;
                String idB = b.feature != null ? b.feature.getFeatureId() : null;
                return Objects.equals(idA, idB) && a.catalog == b.catalog;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                if (oldEditing != editing || oldDragAllowed != dragAllowed) return false;
                Row a = oldRows.get(oldPos);
                Row b = nextRows.get(newPos);
                if (a.header) {
                    return Objects.equals(a.groupTitle, b.groupTitle) && a.editableGroup == b.editableGroup;
                }
                String id = a.feature != null ? a.feature.getFeatureId() : null;
                boolean pinChanged = oldPinned.contains(id) != nextPinned.contains(id);
                if (pinChanged) return false;
                CardSize sizeA = a.card != null ? a.card.getSize() : null;
                CardSize sizeB = b.card != null ? b.card.getSize() : null;
                return Objects.equals(a.groupId, b.groupId) && sizeA == sizeB;
            }
        });
        rows.clear();
        rows.addAll(nextRows);
        this.editing = editing;
        this.dragAllowed = dragAllowed;
        this.pinnedFeatureIds = nextPinned;
        diff.dispatchUpdatesTo(this);
    }

    public void submitAfterMove(List<Row> newRows, int oldPosition, String featureId) {
        int newPosition = -1;
        for (int i = 0; i < newRows.size(); i++) {
            Row row = newRows.get(i);
            if (!row.header && featureId.equals(row.feature.getFeatureId())) {
                newPosition = i;
                break;
            }
        }
        if (newPosition < 0) return;
        rows.clear();
        rows.addAll(newRows);
        if (oldPosition == newPosition) {
            notifyItemChanged(newPosition);
        } else {
            notifyItemMoved(oldPosition, newPosition);
        }
    }

    public Row getRow(int position) {
        return position >= 0 && position < rows.size() ? rows.get(position) : null;
    }

    public int getSpanSize(int position, int spanCount) {
        Row row = getRow(position);
        if (row == null || row.header) return spanCount;
        CardSize size = row.catalog || row.card == null ? CardSize.S : row.card.getSize();
        if (editing && fontScale >= 1.5f) return spanCount;
        if (editing) return size == CardSize.S ? Math.max(1, spanCount / 2) : spanCount;
        if (size == CardSize.S) return 1;
        return size == CardSize.M ? Math.max(1, spanCount * 2 / 3) : spanCount;
    }

    @Override
    public int getItemViewType(int position) {
        Row row = getRow(position);
        if (row != null && row.header) return 0;
        return editing && landscape ? 2 : 1;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == 0) {
            return new GroupViewHolder(inflater.inflate(R.layout.item_feature_group, parent, false));
        }
        if (viewType == 2) {
            return new CardViewHolder(inflater.inflate(R.layout.item_feature_card_landscape, parent, false));
        }
        return new CardViewHolder(inflater.inflate(R.layout.item_feature_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = getRow(position);
        if (row == null) return;
        if (holder instanceof GroupViewHolder) {
            ((GroupViewHolder) holder).bind(row, position);
        } else if (holder instanceof CardViewHolder) {
            ((CardViewHolder) holder).bind(row);
        }
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    final class GroupViewHolder extends RecyclerView.ViewHolder {
        private final View accent;
        private final TextView title;
        private final Button actions;
        private final TextView count;

        GroupViewHolder(View itemView) {
            super(itemView);
            accent = itemView.findViewById(R.id.view_group_accent);
            title = itemView.findViewById(R.id.tv_group_title);
            actions = itemView.findViewById(R.id.btn_group_actions);
            count = itemView.findViewById(R.id.tv_group_count);
        }

        void bind(Row row, int position) {
            if (accent != null) {
                accent.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        iconTintForGroup(row.groupId)));
            }
            title.setText(row.groupTitle);
            int featureCount = 0;
            for (int i = position + 1; position >= 0 && i < rows.size() && !rows.get(i).header; i++) {
                featureCount++;
            }
            count.setText(featureCount + " 个功能");
            count.setVisibility(editing && row.editableGroup ? View.GONE : View.VISIBLE);
            actions.setVisibility(editing && row.editableGroup ? View.VISIBLE : View.GONE);
            actions.setContentDescription(row.groupTitle + "，分组操作");
            actions.setOnClickListener(view -> listener.onGroupActions(view, row.groupId));
        }
    }

    public final class CardViewHolder extends RecyclerView.ViewHolder {
        private final MaterialCardView root;
        private final ImageView icon;
        private final TextView title;
        private final TextView size;
        private final TextView description;
        private final TextView state;
        private final View subfeaturesScroll;
        private final LinearLayout subfeatures;
        private final LinearLayout editControls;
        private final Button earlier;
        private final Button later;
        private final Button more;

        CardViewHolder(View itemView) {
            super(itemView);
            root = itemView.findViewById(R.id.feature_card_root);
            icon = itemView.findViewById(R.id.iv_feature_icon);
            title = itemView.findViewById(R.id.tv_feature_title);
            size = itemView.findViewById(R.id.tv_feature_size);
            description = itemView.findViewById(R.id.tv_feature_description);
            state = itemView.findViewById(R.id.tv_feature_state);
            subfeaturesScroll = itemView.findViewById(R.id.feature_subfeatures_scroll);
            subfeatures = itemView.findViewById(R.id.layout_subfeatures);
            editControls = itemView.findViewById(R.id.layout_card_edit);
            earlier = itemView.findViewById(R.id.btn_card_earlier);
            later = itemView.findViewById(R.id.btn_card_later);
            more = itemView.findViewById(R.id.btn_card_more);
        }

        void bind(Row row) {
            FeatureDef feature = row.feature;
            LayoutCard card = row.card;
            CardSize cardSize = row.catalog || card == null ? CardSize.S : card.getSize();
            boolean hidden = card != null && !card.isVisible();
            boolean pinned = pinnedFeatureIds.contains(feature.getFeatureId());
            icon.setImageResource(feature.getIconResId());
            String paletteGroup = feature.getGroup();
            icon.setBackgroundResource(iconBgForGroup(paletteGroup));
            int tint = iconTintForGroup(paletteGroup);
            icon.setImageTintList(android.content.res.ColorStateList.valueOf(tint));
            title.setText(feature.getTitle());
            size.setText(cardSize.name());
            size.setVisibility(editing && !row.catalog ? View.VISIBLE : View.GONE);
            description.setText(feature.getDescription());
            description.setVisibility(!landscape && !row.catalog && cardSize == CardSize.L
                    ? View.VISIBLE : View.GONE);
            root.setAlpha(hidden ? 0.55f : 1f);
            root.setContentDescription(feature.getTitle() + (hidden ? "，已隐藏" : "")
                    + (pinned ? "，已在常用" : "")
                    + (editing && !row.catalog ? "，尺寸 " + cardSize.name() : ""));

            String stateText = null;
            if (hidden) {
                stateText = "已隐藏";
            } else if (editing && row.catalog && card == null) {
                stateText = "尚未加入我的布局";
            } else if (pinned) {
                stateText = "已在常用";
            }
            state.setText(stateText);
            state.setVisibility(stateText == null ? View.GONE : View.VISIBLE);

            editControls.setVisibility(editing ? View.VISIBLE : View.GONE);
            // Precise ordering remains available in the menu; one compact control replaces
            // the old three-button stack without changing drag or keyboard access.
            earlier.setVisibility(View.GONE);
            later.setVisibility(View.GONE);
            earlier.setOnClickListener(view -> listener.onMoveEarlier(feature.getFeatureId()));
            later.setOnClickListener(view -> listener.onMoveLater(feature.getFeatureId()));
            more.setOnClickListener(view -> listener.onCardActions(view, feature.getFeatureId()));
            more.setContentDescription(feature.getTitle() + "，更多操作");
            root.setOnClickListener(view -> {
                if (!editing) listener.onOpenFeature(feature.getFeatureId());
                else listener.onCardActions(more, feature.getFeatureId());
            });
            root.setClickable(true);
            root.setFocusable(true);
            root.setOnLongClickListener(view -> {
                if (editing && dragAllowed) {
                    listener.onStartDrag(this);
                    return true;
                }
                return false;
            });

            subfeatures.removeAllViews();
            boolean showSubfeatures = !editing && !row.catalog && cardSize == CardSize.L
                    && !feature.getRelatedFeatureIds().isEmpty();
            subfeaturesScroll.setVisibility(showSubfeatures ? View.VISIBLE : View.GONE);
            if (showSubfeatures) {
                for (String relatedId : feature.getRelatedFeatureIds()) {
                    FeatureDef related = FeatureRegistry.get(relatedId);
                    if (related == null) continue;
                    Button button = new Button(itemView.getContext(), null,
                            android.R.attr.borderlessButtonStyle);
                    button.setText(related.getShortLabel());
                    button.setTextSize(12);
                    button.setMinHeight(dp(48));
                    button.setMinimumHeight(dp(48));
                    button.setOnClickListener(view -> listener.onOpenFeature(relatedId));
                    subfeatures.addView(button);
                }
            }
        }

        private int dp(int value) {
            return Math.round(value * itemView.getResources().getDisplayMetrics().density);
        }
    }

    private static int iconBgForGroup(String groupId) {
        if (groupId == null) return R.drawable.bg_my_chip_green;
        switch (groupId) {
            case "inventory":
                return R.drawable.bg_my_chip_teal;
            case "food":
                return R.drawable.bg_my_chip_orange;
            case "together":
                return R.drawable.bg_my_chip_rose;
            case "life":
                return R.drawable.bg_my_chip_indigo;
            case "manage":
                return R.drawable.bg_my_chip_blue;
            case "money":
            default:
                return R.drawable.bg_my_chip_green;
        }
    }

    private static int iconTintForGroup(String groupId) {
        if (groupId == null) return 0xFF067A43;
        switch (groupId) {
            case "inventory":
                return 0xFF0D9488;
            case "food":
                return 0xFFD97706;
            case "together":
                return 0xFFE05282;
            case "life":
                return 0xFF4F5FD5;
            case "manage":
                return 0xFF2F6FED;
            case "money":
            default:
                return 0xFF067A43;
        }
    }
}
