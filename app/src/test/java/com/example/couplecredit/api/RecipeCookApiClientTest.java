package com.example.couplecredit.api;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Contract fixtures only. No Context, network calls, inventory writes, or meal inserts. */
public class RecipeCookApiClientTest {
    @Test public void requestIncludesStableKeyAndExactExplicitInventoryIds() {
        Map<String, Integer> choices = new LinkedHashMap<>();
        choices.put("31", 82);
        choices.put("19", 91);
        JsonObject body = RecipeCookApiClient.requestBody(7, "cook_stable-key-123", choices);
        assertEquals(7, body.get("userId").getAsInt());
        assertEquals("cook_stable-key-123", body.get("idempotencyKey").getAsString());
        assertEquals(82, body.getAsJsonObject("inventoryChoices").get("31").getAsInt());
        assertEquals(91, body.getAsJsonObject("inventoryChoices").get("19").getAsInt());
        choices.put("31", 999);
        assertEquals(82, body.getAsJsonObject("inventoryChoices").get("31").getAsInt());
    }

    @Test public void nullAndEmptyChoicesHaveTheSameIdempotentPayload() {
        assertEquals(RecipeCookApiClient.requestBody(7, "cook_stable-key-123", null),
                RecipeCookApiClient.requestBody(7, "cook_stable-key-123", Collections.emptyMap()));
        assertTrue(RecipeCookApiClient.requestBody(7, "cook_stable-key-123", null)
                .get("inventoryChoices").isJsonNull());
    }

    @Test public void requestRejectsMissingKeyAndInvalidChoiceRatherThanGuessing() {
        assertThrows(IllegalArgumentException.class, () -> RecipeCookApiClient.requestBody(7, null, null));
        assertThrows(IllegalArgumentException.class, () -> RecipeCookApiClient.requestBody(7, "cook_stable-key-123",
                Collections.singletonMap("ingredient-name", 91)));
        assertThrows(IllegalArgumentException.class, () -> RecipeCookApiClient.requestBody(7, "cook_stable-key-123",
                Collections.singletonMap("19", 0)));
    }

    @Test public void structuredAmbiguityPreservesEveryCandidateIncludingSameNames() {
        ApiError error = ApiError.parse(409, "{\"ok\":false,\"error\":{\"code\":\"INGREDIENT_AMBIGUOUS\","
                + "\"message\":\"please choose\",\"requestId\":\"r-1\",\"ambiguous\":[{\"ingredientId\":19,"
                + "\"ingredientName\":\"鸡蛋\",\"quantity\":2,\"unit\":\"个\",\"candidates\":["
                + "{\"inventoryId\":91,\"name\":\"鸡蛋\",\"quantity\":6,\"unit\":\"个\"},"
                + "{\"inventoryId\":92,\"name\":\"鸡蛋\",\"quantity\":1,\"unit\":\"盒\"}]}]}}");
        List<RecipeCookModels.AmbiguousIngredient> items = RecipeCookModels.ambiguities(error);
        assertEquals("r-1", error.requestId);
        assertEquals(1, items.size());
        assertEquals(19, items.get(0).ingredientId);
        assertEquals(2, items.get(0).candidates.size());
        assertEquals(91, items.get(0).candidates.get(0).inventoryId);
        assertEquals(92, items.get(0).candidates.get(1).inventoryId);
        assertEquals("盒", items.get(0).candidates.get(1).unit);
    }

    @Test public void receiptPreservesSkippedShortageConversionWarningsAndMeal() {
        RecipeCookModels.Result result = RecipeCookModels.parseResult("{\"ok\":true,\"data\":{\"results\":["
                + "{\"name\":\"鸡蛋\",\"consumed\":0,\"unit\":\"盒\",\"hadEnough\":false,\"inventoryId\":92,\"skipped\":\"unit_mismatch\"},"
                + "{\"name\":\"米\",\"consumed\":300,\"unit\":\"g\",\"recipeUnit\":\"kg\",\"converted\":true,\"hadEnough\":false,\"inventoryId\":93},"
                + "{\"name\":\"油\",\"consumed\":20,\"unit\":\"ml\",\"hadEnough\":true,\"inventoryId\":94}],"
                + "\"warnings\":[\"单位无法换算，未扣减\",\"库存不足\"],\"mealRecord\":{\"recordId\":81,\"title\":\"炒饭\",\"calories\":420.5,\"calorieSource\":\"manual\"}}}");
        assertEquals("unit_mismatch", result.results.get(0).skipped);
        assertFalse(result.results.get(0).consumptionConfirmed());
        assertEquals(300, result.results.get(1).consumed, 0);
        assertTrue(result.results.get(1).converted);
        assertFalse(result.results.get(1).consumptionConfirmed());
        assertTrue(result.results.get(2).consumptionConfirmed());
        assertEquals(2, result.warnings.size());
        assertEquals(81, result.mealRecord.recordId);
        assertEquals(420.5, result.mealRecord.calories, 0);
    }

    @Test public void malformedSuccessCannotDiscardPendingKeyAsAnEmptyReceipt() {
        assertThrows(RuntimeException.class, () -> RecipeCookModels.parseResult("{\"ok\":true,\"data\":{}}"));
        assertThrows(RuntimeException.class, () -> RecipeCookModels.parseResult("{\"ok\":false,\"error\":{}}"));
    }
}
