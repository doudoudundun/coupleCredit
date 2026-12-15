package com.example.couplecredit.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Cooking receipts and explicit ingredient choices. Names are display text, never identities. */
public final class RecipeCookModels {
    private RecipeCookModels() { }

    public static final class Result {
        public final List<Consumption> results;
        public final List<String> warnings;
        public final MealRecord mealRecord;

        public Result(List<Consumption> results, List<String> warnings, MealRecord mealRecord) {
            this.results = immutable(results);
            this.warnings = immutable(warnings);
            this.mealRecord = mealRecord;
        }
    }

    public static final class Consumption {
        public final String name;
        /** Converted demand, NOT the actual deducted amount when hadEnough is false. */
        public final double consumed;
        public final String unit;
        public final String recipeUnit;
        public final boolean converted;
        public final boolean hadEnough;
        public final Integer inventoryId;
        /** unit_mismatch / missing / ambiguous means inventory was not deducted for this row. */
        public final String skipped;

        public Consumption(String name, double consumed, String unit, String recipeUnit,
                           boolean converted, boolean hadEnough, Integer inventoryId, String skipped) {
            this.name = name;
            this.consumed = consumed;
            this.unit = unit;
            this.recipeUnit = recipeUnit;
            this.converted = converted;
            this.hadEnough = hadEnough;
            this.inventoryId = inventoryId;
            this.skipped = skipped;
        }

        public boolean consumptionConfirmed() {
            return (skipped == null || skipped.isEmpty()) && hadEnough;
        }
    }

    public static final class MealRecord {
        public final long recordId;
        public final String title;
        public final double calories;
        public final String calorieSource;

        public MealRecord(long recordId, String title, double calories, String calorieSource) {
            this.recordId = recordId;
            this.title = title;
            this.calories = calories;
            this.calorieSource = calorieSource;
        }
    }

    public static final class AmbiguousIngredient {
        public final int ingredientId;
        public final String ingredientName;
        public final double quantity;
        public final String unit;
        public final List<Candidate> candidates;

        public AmbiguousIngredient(int ingredientId, String ingredientName, double quantity,
                                   String unit, List<Candidate> candidates) {
            this.ingredientId = ingredientId;
            this.ingredientName = ingredientName;
            this.quantity = quantity;
            this.unit = unit;
            this.candidates = immutable(candidates);
        }
    }

    public static final class Candidate {
        public final int inventoryId;
        public final String name;
        public final double quantity;
        public final String unit;

        public Candidate(int inventoryId, String name, double quantity, String unit) {
            this.inventoryId = inventoryId;
            this.name = name;
            this.quantity = quantity;
            this.unit = unit;
        }
    }

    /** ApiError.details() contains the complete error object, including ambiguous. */
    public static List<AmbiguousIngredient> ambiguities(ApiError error) {
        if (error == null || !error.hasCode("INGREDIENT_AMBIGUOUS")) return Collections.emptyList();
        JsonObject details = error.details();
        if (details == null) return Collections.emptyList();
        if (!details.has("ambiguous") && details.has("details") && details.get("details").isJsonObject()) {
            details = details.getAsJsonObject("details");
        }
        List<AmbiguousIngredient> result = new ArrayList<>();
        for (JsonElement element : array(details, "ambiguous")) {
            if (!element.isJsonObject()) continue;
            try {
                JsonObject item = element.getAsJsonObject();
                int ingredientId = integer(item, "ingredientId");
                if (ingredientId <= 0) continue;
                List<Candidate> candidates = new ArrayList<>();
                for (JsonElement candidateElement : array(item, "candidates")) {
                    if (!candidateElement.isJsonObject()) continue;
                    JsonObject candidate = candidateElement.getAsJsonObject();
                    int inventoryId = integer(candidate, "inventoryId");
                    if (inventoryId > 0) candidates.add(new Candidate(inventoryId, text(candidate, "name"),
                            number(candidate, "quantity"), text(candidate, "unit")));
                }
                if (!candidates.isEmpty()) result.add(new AmbiguousIngredient(ingredientId,
                        text(item, "ingredientName"), number(item, "quantity"), text(item, "unit"), candidates));
            } catch (RuntimeException ignored) {
                // A malformed candidate is not permission to pick a different stock row.
            }
        }
        return immutable(result);
    }

    /** Canonical, defensive choice snapshot. Empty maps are sent as null, as on the mini program. */
    public static Map<String, Integer> normalizeChoices(Map<String, Integer> choices) {
        if (choices == null || choices.isEmpty()) return Collections.emptyMap();
        if (choices.size() > 100) throw new IllegalArgumentException("食材物资选择过多");
        java.util.TreeMap<Integer, Integer> sorted = new java.util.TreeMap<>();
        for (Map.Entry<String, Integer> entry : choices.entrySet()) {
            int ingredientId;
            try {
                ingredientId = Integer.parseInt(entry.getKey());
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("食材ID格式不正确");
            }
            if (ingredientId <= 0 || entry.getValue() == null || entry.getValue() <= 0
                    || sorted.put(ingredientId, entry.getValue()) != null) {
                throw new IllegalArgumentException("食材物资选择格式不正确");
            }
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, Integer> entry : sorted.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    public static Result parseResult(String json) {
        JsonObject root = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
        if (!root.has("ok") || !root.get("ok").getAsBoolean()
                || !root.has("data") || !root.get("data").isJsonObject()) {
            throw new IllegalStateException("烹饪响应缺少完成回执");
        }
        return readResult(root.getAsJsonObject("data"));
    }

    private static Result readResult(JsonObject data) {
        if (!data.has("results") || !data.get("results").isJsonArray()
                || !data.has("warnings") || !data.get("warnings").isJsonArray()) {
            throw new IllegalStateException("烹饪响应缺少库存明细");
        }
        List<Consumption> results = new ArrayList<>();
        for (JsonElement element : data.getAsJsonArray("results")) {
            JsonObject item = element.getAsJsonObject();
            results.add(new Consumption(text(item, "name"), number(item, "consumed"),
                    text(item, "unit"), text(item, "recipeUnit"), bool(item, "converted"),
                    bool(item, "hadEnough"), item.has("inventoryId") && !item.get("inventoryId").isJsonNull()
                    ? integer(item, "inventoryId") : null, text(item, "skipped")));
        }
        List<String> warnings = new ArrayList<>();
        for (JsonElement element : data.getAsJsonArray("warnings")) warnings.add(element.getAsString());
        MealRecord meal = null;
        if (data.has("mealRecord") && !data.get("mealRecord").isJsonNull()) {
            JsonObject item = data.getAsJsonObject("mealRecord");
            meal = new MealRecord(item.get("recordId").getAsLong(), text(item, "title"),
                    number(item, "calories"), text(item, "calorieSource"));
        }
        return new Result(results, warnings, meal);
    }

    private static <T> List<T> immutable(List<T> list) {
        return Collections.unmodifiableList(new ArrayList<>(list == null ? Collections.emptyList() : list));
    }

    private static JsonArray array(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonArray() ? object.getAsJsonArray(key) : new JsonArray();
    }

    private static String text(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : null;
    }

    private static int integer(JsonObject object, String key) { return object.get(key).getAsInt(); }
    private static double number(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsDouble() : 0;
    }
    private static boolean bool(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() && object.get(key).getAsBoolean();
    }
}
