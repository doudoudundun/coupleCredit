package com.example.couplecredit.featurehub;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LayoutCodec {
    private static final Gson GSON = new Gson();

    private LayoutCodec() {
    }

    public static FeatureLayout decode(String json) throws LayoutFormatException {
        if (json == null || json.trim().isEmpty()) {
            throw new LayoutFormatException("布局配置为空");
        }
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            boolean legacy = !object.has("schemaVersion")
                    || object.get("schemaVersion").getAsInt() == 0;
            int version = legacy ? 0 : object.get("schemaVersion").getAsInt();
            if (!legacy && version != 1 && version != FeatureLayout.CURRENT_SCHEMA_VERSION) {
                throw new LayoutFormatException("未知布局版本: " + version);
            }
            FeatureLayout layout = GSON.fromJson(object, FeatureLayout.class);
            if (layout == null) throw new LayoutFormatException("布局配置无效");
            if (legacy && layout.bottomSlotsInternal() == null) {
                layout.setBottomSlots(FeatureLayout.defaultBottomSlots());
            } else if (version == 1) {
                layout = FeatureLayoutMigration.fromV1(layout);
            }
            return validateAndNormalize(layout, legacy);
        } catch (LayoutFormatException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new LayoutFormatException("布局 JSON 无法解析", error);
        }
    }

    public static boolean requiresV1Migration(String json) {
        if (json == null) return false;
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            return object.has("schemaVersion") && object.get("schemaVersion").getAsInt() == 1;
        } catch (RuntimeException error) {
            return false;
        }
    }

    public static String encode(FeatureLayout layout) throws LayoutFormatException {
        return GSON.toJson(validateAndNormalize(layout, false));
    }

    public static FeatureLayout validateAndNormalize(FeatureLayout source) throws LayoutFormatException {
        return validateAndNormalize(source, false);
    }

    private static FeatureLayout validateAndNormalize(FeatureLayout source, boolean legacy)
            throws LayoutFormatException {
        if (source == null) throw new LayoutFormatException("布局配置为空");
        FeatureLayout layout = source.deepCopy();
        if (layout.getRevision() < 0) throw new LayoutFormatException("布局修订号无效");
        if (layout.groupsInternal() == null || layout.groupsInternal().isEmpty()) {
            throw new LayoutFormatException("布局至少需要一个分组");
        }
        if (layout.cardsInternal() == null) throw new LayoutFormatException("缺少卡片列表");

        layout.groupsInternal().sort(Comparator.comparingInt(LayoutGroup::getOrder));
        Set<String> groupIds = new HashSet<>();
        Map<String, Integer> groupOrders = new HashMap<>();
        int groupOrder = 0;
        for (LayoutGroup group : layout.groupsInternal()) {
            if (group == null || isBlank(group.getId()) || isBlank(group.getTitle())) {
                throw new LayoutFormatException("分组 ID 或名称为空");
            }
            if (!groupIds.add(group.getId())) {
                throw new LayoutFormatException("重复分组 ID: " + group.getId());
            }
            group.setOrder(groupOrder);
            groupOrders.put(group.getId(), groupOrder);
            groupOrder++;
        }

        Set<String> cardIds = new HashSet<>();
        for (LayoutCard card : layout.cardsInternal()) {
            if (card == null || isBlank(card.getFeatureId())) {
                throw new LayoutFormatException("卡片功能 ID 为空");
            }
            FeatureDef feature = FeatureRegistry.get(card.getFeatureId());
            if (feature == null || feature.getAvailability() != FeatureDef.Availability.READY) {
                throw new LayoutFormatException("未知功能 ID: " + card.getFeatureId());
            }
            if (!cardIds.add(card.getFeatureId())) {
                throw new LayoutFormatException("重复功能 ID: " + card.getFeatureId());
            }
            if (!groupIds.contains(card.getGroupId())) {
                throw new LayoutFormatException("卡片指向不存在的分组: " + card.getFeatureId());
            }
            if (card.getSize() == null) {
                if (!legacy) throw new LayoutFormatException("卡片尺寸为空: " + card.getFeatureId());
                card.setSize(CardSize.S);
            }
        }

        List<LayoutCard> normalizedCards = new ArrayList<>();
        for (LayoutGroup group : layout.groupsInternal()) {
            List<LayoutCard> inGroup = new ArrayList<>();
            for (LayoutCard card : layout.cardsInternal()) {
                if (group.getId().equals(card.getGroupId())) inGroup.add(card);
            }
            inGroup.sort(Comparator.comparingInt(LayoutCard::getOrder));
            int cardOrder = 0;
            for (LayoutCard card : inGroup) {
                card.setOrder(cardOrder++);
                normalizedCards.add(card);
            }
        }
        layout.cardsInternal().clear();
        layout.cardsInternal().addAll(normalizedCards);

        List<String> slots = layout.bottomSlotsInternal();
        if (slots == null) throw new LayoutFormatException("缺少常用底栏配置");
        if (slots.size() != FeatureLayout.BOTTOM_SLOT_COUNT) {
            if (!legacy || slots.size() > FeatureLayout.BOTTOM_SLOT_COUNT) {
                throw new LayoutFormatException("常用底栏必须包含四个槽位");
            }
            while (slots.size() < FeatureLayout.BOTTOM_SLOT_COUNT) slots.add(null);
        }
        Set<String> pinned = new HashSet<>();
        for (String featureId : slots) {
            if (featureId == null) continue;
            FeatureDef feature = FeatureRegistry.get(featureId);
            if (feature == null || !feature.isPinnable()) {
                throw new LayoutFormatException("功能不能固定到底栏: " + featureId);
            }
            if (!pinned.add(featureId)) {
                throw new LayoutFormatException("底栏功能重复: " + featureId);
            }
        }
        layout.setSchemaVersion(FeatureLayout.CURRENT_SCHEMA_VERSION);
        return layout;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
