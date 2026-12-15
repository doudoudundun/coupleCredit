"use strict";

// Coverage describes whether the numeric value covers the whole item/meal.  It
// does not imply that a visual estimate is precise or independently verified.
const FIELDS = ["calories", "protein", "fat", "carb"];
const ITEM_KEYS = { calories: "kcal", protein: "protein", fat: "fat", carb: "carb" };
const SOURCES = new Set(["verified_database", "unverified_database", "model_estimate", "components", "manual", "mixed"]);
const COVERAGES = new Set(["complete", "partial", "unknown"]);
const WARNINGS = new Set(["model_macro_mass_exceeds_100g", "macro_mass_exceeds_100g", "energy_macro_mismatch",
  "cooked_state_unverified", "component_weight_exceeds_parent"]);

function numberOrNull(value, min = 0, max = Infinity) {
  if (value == null || typeof value === "boolean" || (typeof value === "string" && !value.trim())) return null;
  if (typeof value !== "number" && typeof value !== "string") return null;
  const number = Number(value);
  return Number.isFinite(number) && number >= min && number <= max ? number : null;
}

function roundField(field, value) {
  return field === "calories" ? Math.round(value) : Number(value.toFixed(1));
}

function coverageForValue(value, requested) {
  if (value == null) return "unknown";
  return requested === "partial" || requested === "unknown" ? "partial" : "complete";
}

function sumNutrition(items) {
  const totals = {};
  const nutritionCoverage = {};
  for (const field of FIELDS) {
    const key = ITEM_KEYS[field];
    let sum = 0;
    let known = 0;
    let partial = false;
    for (const item of items || []) {
      const value = numberOrNull(item && item[key]);
      if (value == null) {
        partial = true;
        continue;
      }
      known++;
      sum += value;
      if (coverageForValue(value, item.nutritionCoverage?.[field]) !== "complete") partial = true;
    }
    totals[field] = known ? roundField(field, sum) : null;
    nutritionCoverage[field] = !known ? "unknown" : partial ? "partial" : "complete";
  }
  return { ...totals, nutritionCoverage };
}

function sourceMap(input) {
  const out = {};
  for (const field of FIELDS) {
    out[field] = SOURCES.has(input?.[field]) ? input[field] : null;
  }
  return out;
}

function normalizeCoverage(input, values) {
  const out = {};
  for (const field of FIELDS) {
    const requested = COVERAGES.has(input?.[field]) ? input[field] : null;
    out[field] = coverageForValue(values[ITEM_KEYS[field]], requested);
  }
  return out;
}

function modelNutrition(item) {
  const values = { calories_per_100g: numberOrNull(item.kcalPer100g, 0, 1000),
    protein_per_100g: numberOrNull(item.protein, 0, 100), fat_per_100g: numberOrNull(item.fat, 0, 100),
    carb_per_100g: numberOrNull(item.carb, 0, 100) };
  const warnings = [];
  const mass = [values.protein_per_100g, values.fat_per_100g, values.carb_per_100g]
    .reduce((sum, value) => sum + (value ?? 0), 0);
  // Allow 2g for label/rounding variation, but never use a physically
  // impossible model composition as nutrition for this meal.
  if (mass > 102) {
    values.protein_per_100g = null;
    values.fat_per_100g = null;
    values.carb_per_100g = null;
    warnings.push("model_macro_mass_exceeds_100g");
  }
  return { values, warnings };
}

function nutritionWarnings(values, grams, coverage) {
  const weight = numberOrNull(grams, Number.MIN_VALUE, 5000);
  if (weight == null) return [];
  const { kcal, protein, fat, carb } = values;
  const macros = [protein, fat, carb];
  const warnings = [];
  const mass = macros.reduce((sum, value) => sum + (numberOrNull(value) ?? 0), 0);
  if (mass > weight * 1.02 + 0.3) warnings.push("macro_mass_exceeds_100g");
  if (numberOrNull(kcal) != null && macros.every((value) => numberOrNull(value) != null) &&
      (!coverage || FIELDS.every((field) => coverage[field] === "complete"))) {
    const macroEnergy = 4 * protein + 9 * fat + 4 * carb;
    const allowance = Math.max(80 * weight / 100, 0.35 * Math.max(kcal, macroEnergy));
    if (Math.abs(kcal - macroEnergy) > allowance) warnings.push("energy_macro_mismatch");
  }
  return warnings;
}

// The existing nutrition table has no raw/cooked state column. Its seed meat
// rows are explicitly per raw weight. Do not silently apply those values to a
// cooked component just because a verified row matched its name or alias.
function cookedComponentCompatible(row) {
  const name = typeof row?.name === "string" ? row.name.trim() : "";
  const category = typeof row?.category === "string" ? row.category.trim() : "";
  if (!name) return false;
  if (/(?:^|[（(])生(?:猪|牛|羊|鸡|鸭|鹅|鱼|虾|蟹|肉)|面条[（(]?干|干面条|干大米/.test(name)) return false;
  if (/熟|煮|蒸|炖|烤|煎|炒|卤|煨|焖|灼|炸|烧|烩|即食|米饭|面包|馒头|香肠|火腿|肉松|肉干|鱼丸/.test(name)) return true;
  const variableAnimal = /牛肉|牛里脊|牛腩|牛排|猪肉|猪排|猪里脊|猪肝|猪肚|猪蹄|排骨|肉糜|瘦肉|肉末|鸡肉|鸡胸|鸡腿|鸡翅|鸭肉|鹅肉|羊肉|羊排|鱼|虾|蟹|贝|蛤|鲍|海肠|鱿鱼|章鱼|海参|牛蛙|田螺/;
  const dryStaple = /^(?:大米|糙米|小米|黑米|糯米|大麦|燕麦|面粉|小麦粉|干面|干粉丝|粉丝|黄豆|绿豆|红豆|黑豆|鹰嘴豆|芸豆|生豆)(?:[（(]|$)/;
  return !/肉类|水产|海鲜/.test(category) && !variableAnimal.test(name) && !dryStaple.test(name);
}

function parseItems(value) {
  try {
    const parsed = typeof value === "string" ? JSON.parse(value) : value;
    return Array.isArray(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

// This fixes only the historical bug that is provable from auto records whose
// every explicitly stored item value is null. Manual totals and genuine zeroes
// are left alone, as are old items without the field.
function correctedRecord(row) {
  const items = parseItems(row.items);
  const corrected = { ...row };
  if (row.calorie_source === "auto" && items?.length) {
    for (const field of ["protein", "fat", "carb"]) {
      const key = `${field}_g`;
      if (numberOrNull(row[key]) === 0 && items.every((item) =>
        item && typeof item === "object" && Object.hasOwn(item, field) && item[field] === null)) {
        corrected[key] = null;
      }
    }
  }
  return corrected;
}

module.exports = { FIELDS, ITEM_KEYS, SOURCES, COVERAGES, WARNINGS, numberOrNull, roundField, sumNutrition,
  sourceMap, normalizeCoverage, modelNutrition, nutritionWarnings, cookedComponentCompatible, parseItems, correctedRecord };
