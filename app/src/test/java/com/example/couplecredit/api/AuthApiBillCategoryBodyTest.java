package com.example.couplecredit.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

public class AuthApiBillCategoryBodyTest {
    @Test public void categoryOnlyUpdateCarriesOnlyTheCategoryAssignment() {
        JsonObject body = AuthApiClient.billCategoryUpdateBody(
                "2c957976-c86b-44a7-81d3-d211f09225b2");

        assertEquals(1, body.size());
        assertEquals("2c957976-c86b-44a7-81d3-d211f09225b2", body.get("categoryId").getAsString());
        for (String protectedField : new String[]{"amount", "owner", "billOwner", "isHelp",
                "photos", "receipts", "sharedPlanId", "title", "incomeType", "date", "time"}) {
            assertTrue("category-only mutation must omit " + protectedField, !body.has(protectedField));
        }
    }

    @Test public void explicitRemovalIsJsonNullAndDistinguishedFromKeep() {
        JsonObject clear = AuthApiClient.billCategoryUpdateBody(null);
        JsonElement categoryId = JsonParser.parseString(clear.toString()).getAsJsonObject().get("categoryId");
        assertTrue(categoryId.isJsonNull());

        AuthApiModels.UpdateBillRequest keep = new AuthApiModels.UpdateBillRequest(
                1, "Lunch", "餐饮", 15, "2026-10-26", "12:00:00", 0);
        JsonObject keepBody = JsonParser.parseString(new com.google.gson.Gson().toJson(keep)).getAsJsonObject();
        assertTrue("Gson omits null update fields so an ordinary edit keeps the category", !keepBody.has("categoryId"));
    }
}
