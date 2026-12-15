package com.example.couplecredit.viewmodel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 指纹是本轮优化的唯一风险点：漏掉任何一个会显示在卡片上的字段，就会出现
 * 「服务端数据变了、界面却因为指纹相同而不重画」。所以这里逐字段锁住。
 */
public class InventoryRenderSignatureTest {

    private static final String DAY = "2026-10-31";

    private static InventoryViewModel.InventoryItem item(int id, String name) {
        InventoryViewModel.InventoryItem item = new InventoryViewModel.InventoryItem();
        item.id = id;
        item.userId = 7;
        item.relationshipId = 3;
        item.name = name;
        item.category = "食材";
        item.imageUrl = "/uploads/a.png";
        item.quantity = 2.5;
        item.unit = "斤";
        item.threshold = 1;
        item.expirationMode = "DATE";
        item.expirationDate = "2026-11-05";
        item.productionDate = "2026-10-01";
        item.shelfLifeDays = 30;
        item.createdAt = "2026-10-01 10:00:00";
        item.updatedAt = "2026-10-02 11:00:00";
        item.lastConsumedAt = "2026-10-03 12:00:00";
        item.note = "冷藏";
        item.isExpiring = false;
        item.isExpired = false;
        return item;
    }

    private static String signature(InventoryViewModel.InventoryItem... items) {
        return InventoryRenderSignature.of(Arrays.asList(items), DAY);
    }

    @Test
    public void sameContentProducesTheSameSignature() {
        // 每次刷新都会重建一份内容相同的新对象，指纹必须相等，否则优化不成立。
        assertEquals(signature(item(1, "牛奶"), item(2, "鸡蛋")),
                signature(item(1, "牛奶"), item(2, "鸡蛋")));
    }

    @Test
    public void emptyAndNullListsProduceAnEmptySignature() {
        assertEquals("", InventoryRenderSignature.of(null, DAY));
        assertEquals("", InventoryRenderSignature.of(new ArrayList<>(), DAY));
    }

    @Test
    public void orderChangeProducesADifferentSignature() {
        assertNotEquals(signature(item(1, "牛奶"), item(2, "鸡蛋")),
                signature(item(2, "鸡蛋"), item(1, "牛奶")));
    }

    @Test
    public void everyRenderedFieldChangesTheSignature() {
        List<InventoryViewModel.InventoryItem> mutations = new ArrayList<>();
        mutations.add(withItem(i -> i.name = "酸奶"));
        mutations.add(withItem(i -> i.category = "饮品"));
        mutations.add(withItem(i -> i.imageUrl = "/uploads/b.png"));
        mutations.add(withItem(i -> i.quantity = 3.5));
        mutations.add(withItem(i -> i.unit = "盒"));
        mutations.add(withItem(i -> i.threshold = 2));
        mutations.add(withItem(i -> i.expirationMode = "SHELF_LIFE"));
        mutations.add(withItem(i -> i.expirationDate = "2026-11-06"));
        mutations.add(withItem(i -> i.productionDate = "2026-10-02"));
        mutations.add(withItem(i -> i.shelfLifeDays = 31));
        mutations.add(withItem(i -> i.createdAt = "2026-10-01 10:00:01"));
        mutations.add(withItem(i -> i.updatedAt = "2026-10-02 11:00:01"));
        mutations.add(withItem(i -> i.lastConsumedAt = "2026-10-03 12:00:01"));
        mutations.add(withItem(i -> i.note = "冷冻"));
        mutations.add(withItem(i -> i.isExpiring = true));
        mutations.add(withItem(i -> i.isExpired = true));
        mutations.add(withItem(i -> i.quantity = 0.5));

        String baseline = signature(item(1, "牛奶"));
        for (InventoryViewModel.InventoryItem mutated : mutations) {
            assertNotEquals("改动后的字段没有进入指纹：" + mutated.name + "/" + mutated.quantity,
                    baseline, signature(mutated));
        }
    }

    @Test
    public void lowStockIsDetectedByQuantityEvenWithoutTheServerFlag() {
        InventoryViewModel.InventoryItem plenty = item(1, "牛奶");
        InventoryViewModel.InventoryItem scarce = item(1, "牛奶");
        scarce.quantity = 0.5; // threshold 仍为 1，数量比较即可判定告急
        assertTrue(scarce.isLowStock());
        assertNotEquals(signature(plenty), signature(scarce));
    }

    @Test
    public void imagePromptEditedWithinTheSameTimestampRefreshesTheEditableItem() {
        InventoryViewModel.InventoryItem before = item(1, "牛奶");
        before.aiImagePrompt = "玻璃瓶牛奶";
        InventoryViewModel.InventoryItem after = item(1, "牛奶");
        after.aiImagePrompt = "纸盒牛奶";
        // 服务端时间精度为秒，提示词单独编辑时更新时间可能相同。
        assertEquals(before.updatedAt, after.updatedAt);
        assertNotEquals(signature(before), signature(after));
    }

    @Test
    public void nullAndEmptyTextAreDistinct() {
        InventoryViewModel.InventoryItem nullNote = item(1, "牛奶");
        nullNote.note = null;
        InventoryViewModel.InventoryItem emptyNote = item(1, "牛奶");
        emptyNote.note = "";
        assertNotEquals(signature(nullNote), signature(emptyNote));
    }

    @Test
    public void fieldContentCannotShiftAcrossTheFieldBoundary() {
        // 长度前缀编码：字段里出现分隔符也不会让两个不同的清单拼出同一个字符串。
        InventoryViewModel.InventoryItem a = item(1, "牛奶");
        a.note = "1;x";
        InventoryViewModel.InventoryItem b = item(1, "牛奶");
        b.note = "1;";
        b.category = "x食材";
        assertNotEquals(signature(a), signature(b));
    }

    @Test
    public void crossingMidnightChangesTheSignatureEvenWhenDataIsIdentical() {
        // 卡片到期文案（今天到期 / N 天后到期）由当天日期算出，跨天必须重画一次。
        InventoryViewModel.InventoryItem item = item(1, "牛奶");
        assertNotEquals(InventoryRenderSignature.of(Arrays.asList(item), "2026-10-31"),
                InventoryRenderSignature.of(Arrays.asList(item), "2026-11-01"));
        // 空清单没有可画的东西，跨天不必重画。
        assertEquals("", InventoryRenderSignature.of(new ArrayList<>(), "2026-11-01"));
    }

    private static InventoryViewModel.InventoryItem withItem(
            java.util.function.Consumer<InventoryViewModel.InventoryItem> mutation) {
        InventoryViewModel.InventoryItem item = item(1, "牛奶");
        mutation.accept(item);
        return item;
    }
}
