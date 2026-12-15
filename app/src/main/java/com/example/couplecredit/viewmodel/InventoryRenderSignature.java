package com.example.couplecredit.viewmodel;

import java.util.List;

/**
 * 物资清单的渲染指纹。
 *
 * <p>清单每次收到服务端响应都会重建整份条目对象，但绝大多数刷新返回的内容与上一帧
 * 完全相同（返回物资 tab 会主动刷新一次，轮询每 30s 也会刷新）。逐个比对字段的成本
 * 只是一次字符串拼接，而重画的成本是 13 行卡片重新 measure/布局，所以先用指纹挡掉
 * 没有变化的刷新。</p>
 *
 * <p>指纹必须包含所有会出现在界面上的字段，漏一个就会出现「数据变了但界面不动」。
 * 另外卡片上的到期文案（今天到期 / N 天后到期）是按当天日期算出来的，所以指纹里还要
 * 带上当天日期，跨零点后即使服务端数据没变也必须重画。</p>
 *
 * <p>编码用「长度前缀」，因此 null 与空串可区分，字段内容里出现任何分隔符都不会串位。</p>
 */
public final class InventoryRenderSignature {

    private static final String NULL_FIELD = "-1;";
    private static final char NULL_ITEM = 'X';

    private InventoryRenderSignature() {
    }

    /**
     * @param items  当前清单，null 或空都视为没有内容
     * @param dayKey 影响到期文案的当天日期键（如 2026-10-31），null 表示调用方不关心跨天
     */
    public static String of(List<InventoryViewModel.InventoryItem> items, String dayKey) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder(items.size() * 128);
        appendField(builder, dayKey);
        for (InventoryViewModel.InventoryItem item : items) {
            if (item == null) {
                builder.append(NULL_ITEM).append(';');
                continue;
            }
            appendField(builder, Integer.toString(item.id));
            appendField(builder, Integer.toString(item.userId));
            appendField(builder, item.relationshipId == null ? null : Integer.toString(item.relationshipId));
            appendField(builder, item.name);
            appendField(builder, item.category);
            appendField(builder, item.imageUrl);
            appendField(builder, Double.toString(item.quantity));
            appendField(builder, item.unit);
            appendField(builder, Double.toString(item.threshold));
            appendField(builder, item.expirationMode);
            appendField(builder, item.expirationDate);
            appendField(builder, item.productionDate);
            appendField(builder, item.shelfLifeDays == null ? null : Integer.toString(item.shelfLifeDays));
            appendField(builder, item.createdAt);
            appendField(builder, item.updatedAt);
            appendField(builder, item.lastConsumedAt);
            appendField(builder, item.note);
            appendField(builder, item.aiImagePrompt);
            // 告急、到期两个徽标/文案既看服务端标记也看本地数量比较，两个都要进指纹。
            appendField(builder, item.isLowStock() ? "1" : "0");
            appendField(builder, item.isExpiring ? "1" : "0");
            appendField(builder, item.isExpired ? "1" : "0");
        }
        return builder.toString();
    }

    private static void appendField(StringBuilder builder, String value) {
        if (value == null) {
            builder.append(NULL_FIELD);
            return;
        }
        builder.append(value.length()).append(';').append(value);
    }
}
