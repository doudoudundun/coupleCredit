package com.example.couplecredit.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

/**
 * 分类集合协议解析：集合身份、可写判定、分类的稳定 ID 与归档状态。
 * 这些字段决定了「预算里能不能写这个分类」，解析错会直接变成写入被服务端拒绝。
 */
public class CategoryApiClientTest {

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    public void readsCoupleExpenseCollection() {
        FinanceModels.CategoryCollection collection = CategoryApiClient.readCollection(json(
                "{\"collectionId\":\"col-1\",\"domain\":\"bills\",\"direction\":\"expense\","
                        + "\"scope\":\"couple\",\"version\":3,\"status\":\"active\",\"canWrite\":true}"));
        assertNotNull(collection);
        assertEquals("col-1", collection.collectionId);
        assertTrue(collection.isCouple());
        assertTrue(collection.isExpense());
        assertTrue(collection.writable());
        assertEquals(3, collection.version);
    }

    @Test
    public void readOnlyCollectionIsNotWritable() {
        FinanceModels.CategoryCollection collection = CategoryApiClient.readCollection(json(
                "{\"collectionId\":\"col-2\",\"direction\":\"expense\",\"scope\":\"couple\","
                        + "\"status\":\"closed\",\"canWrite\":false}"));
        assertFalse(collection.writable());
    }

    @Test
    public void collectionWithoutIdIsRejected() {
        // 集合 ID 缺失时不能返回半成品对象，否则后续请求会拼出 /category-collections/null
        assertNull(CategoryApiClient.readCollection(json("{\"direction\":\"expense\"}")));
        assertNull(CategoryApiClient.readCollection(json("{\"collectionId\":\"\"}")));
    }

    @Test
    public void readsCategoryWithEmojiIconAndVersion() {
        FinanceModels.Category category = CategoryApiClient.readCategory(json(
                "{\"categoryId\":\"cat-1\",\"collectionId\":\"col-1\",\"name\":\"餐饮\","
                        + "\"icon\":{\"type\":\"emoji\",\"value\":\"🍜\"},\"color\":\"#FF0000\","
                        + "\"sortOrder\":2,\"status\":\"active\",\"version\":5}"));
        assertNotNull(category);
        assertEquals("cat-1", category.categoryId);
        assertEquals("餐饮", category.name);
        assertEquals("🍜", category.glyph());
        assertEquals("🍜", category.icon.display(""));
        assertEquals(5, category.version);
        assertEquals(2, category.sortOrder);
        assertFalse(category.isArchived());
    }

    @Test
    public void archivedCategoryIsFlagged() {
        FinanceModels.Category category = CategoryApiClient.readCategory(json(
                "{\"categoryId\":\"cat-2\",\"name\":\"旧分类\",\"status\":\"archived\",\"version\":1}"));
        assertTrue(category.isArchived());
    }

    @Test
    public void missingIconFallsBackToFirstCharacter() {
        FinanceModels.Category category = CategoryApiClient.readCategory(json(
                "{\"categoryId\":\"cat-3\",\"name\":\"交通\",\"status\":\"active\"}"));
        assertEquals("交", category.glyph());
    }

    @Test
    public void missingVersionDefaultsToOneForOptimisticLock() {
        // expectedVersion 必须是正整数，否则 PATCH 会被服务端 400 拒绝
        FinanceModels.Category category = CategoryApiClient.readCategory(json(
                "{\"categoryId\":\"cat-4\",\"name\":\"购物\",\"status\":\"active\"}"));
        assertEquals(1, category.version);
    }

    @Test
    public void unwrapRejectsOkFalseInsteadOfReturningEmptyData() {
        try {
            CategoryApiClient.unwrap("{\"ok\":false,\"error\":{\"code\":\"VERSION_CONFLICT\"}}");
            fail("ok=false 不能当成功数据");
        } catch (IllegalStateException expected) {
            // 预期：调用方走解析失败分支，而不是把空对象当成功
        }
    }

    @Test
    public void unwrapReturnsEmptyObjectWhenDataMissing() {
        JsonObject data = CategoryApiClient.unwrap("{\"ok\":true,\"message\":\"保存成功\"}");
        assertNotNull(data);
        assertTrue(data.entrySet().isEmpty());
    }
}
