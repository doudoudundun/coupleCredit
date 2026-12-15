const crypto = require("crypto");
const fs = require("fs");
const path = require("path");
const express = require("express");
const multer = require("multer");
const sharp = require("sharp");
const { ApiError } = require("../errors");
const { cache, Keys, TTL } = require("../cache");
const { rejectWithoutAdmin } = require("../middleware/admin");
const {
  analyzeMealImage,
  analyzeMealText,
  VisionError,
  resolveItemGrams,
  IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS
} = require("../services/foodVisionService");
const { applyFoodVisual } = require("../services/foodVisualDraft");
const { applyPipelineFoodVisual } = require("../services/localFoodPipelineDraft");
const { normalizeItemId, normalizeVisual } = require("../services/foodVisualContract");
const { FIELDS, ITEM_KEYS, SOURCES, COVERAGES, WARNINGS, numberOrNull, sumNutrition, sourceMap,
  normalizeCoverage, modelNutrition, nutritionWarnings, cookedComponentCompatible, parseItems, correctedRecord } = require("../services/foodNutrition");
const {
  buildSubjectOrCurrentRelationshipScope,
  loadActiveRelationship,
  normalizeNullableText,
  parseRequiredFloat,
  parseRequiredInteger,
  invalidateForUser
} = require("../utils/queryHelpers");

function normalizeGoal(value) {
  return value == null ? null : parseRequiredFloat(Number(value));
}

const MEAL_TYPES = ["cook", "eat_out", "manual"];
const CALORIE_SOURCE_MANUAL = "manual";
const CALORIE_SOURCE_AUTO = "auto";

// 识别入参的文字上限：正常一句话 < 50 字，这里留足余量。
// 不设上限时 10MB 的 JSON body 可以整段塞给视觉模型（token 成本 + 提示注入面）。
const MAX_ANALYZE_TEXT_LENGTH = 200;
const MAX_ANALYZE_NOTE_LENGTH = 100;

// 单项宏量上限：客户端算错或恶意提交时避免写出 1e9 这种脏值（kcal 已单独钳制）
function clampMacroGrams(value) {
  if (value == null || (typeof value === "string" && !value.trim()) || typeof value === "boolean") return null;
  const num = Number(value);
  if (!Number.isFinite(num)) return null;
  return Number(Math.max(0, Math.min(1000, num)).toFixed(1));
}

function normalizeMealType(value) {
  return MEAL_TYPES.includes(value) ? value : null;
}

function normalizeCalorieSource(value) {
  return value === CALORIE_SOURCE_AUTO ? CALORIE_SOURCE_AUTO : CALORIE_SOURCE_MANUAL;
}

function formatDateString(date) {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function resolveDateString(input) {
  if (typeof input === "string" && /^\d{4}-\d{2}-\d{2}$/.test(input)) {
    return input;
  }
  return formatDateString(new Date());
}

function createDateRange(dateString) {
  const start = `${dateString} 00:00:00`;
  const endDate = new Date(`${dateString}T00:00:00`);
  endDate.setDate(endDate.getDate() + 1);
  const end = `${formatDateString(endDate)} 00:00:00`;
  return { start, end };
}

async function getVisibleUsers(pool, userId) {
  const relationship = await loadActiveRelationship(pool, userId);
  const ids = new Set([userId]);
  if (relationship) {
    ids.add(relationship.user_id_1);
    ids.add(relationship.user_id_2);
  }
  return { relationship, ids: [...ids] };
}

async function getUserDisplayMap(pool, userIds) {
  if (!userIds.length) return {};
  const placeholders = userIds.map(() => "?").join(",");
  const [rows] = await pool.execute(
    `SELECT id, username, nickname FROM users WHERE id IN (${placeholders})`,
    userIds
  );
  const map = {};
  for (const row of rows) {
    map[row.id] = row.nickname || row.username || `用户${row.id}`;
  }
  return map;
}

function mapMealRecord(row, userNameMap) {
  row = correctedRecord(row);
  const items = parseItems(row.items);
  return {
    id: row.record_id,
    userId: row.user_id,
    relationshipId: row.relationship_id,
    userName: userNameMap[row.user_id] || `用户${row.user_id}`,
    mealType: row.meal_type,
    recipeId: row.recipe_id,
    restaurantId: row.restaurant_id,
    title: row.title,
    calories: Number(row.calories),
    calorieSource: row.calorie_source,
    proteinG: row.protein_g != null ? Number(row.protein_g) : null,
    fatG: row.fat_g != null ? Number(row.fat_g) : null,
    carbG: row.carb_g != null ? Number(row.carb_g) : null,
    nutritionCoverage: recordCoverage(row, items),
    imageUrl: row.image_url || null,
    items,
    note: row.note,
    eatenAt: row.eaten_at,
    createdAt: row.created_at
  };
}

function recordCoverage(row, items = parseItems(row.items)) {
  const values = { kcal: numberOrNull(row.calories), protein: numberOrNull(row.protein_g),
    fat: numberOrNull(row.fat_g), carb: numberOrNull(row.carb_g) };
  const hasExplicitCoverage = items?.some((item) => item && typeof item.nutritionCoverage === "object" && item.nutritionCoverage != null);
  const detailCoverage = items?.length && (row.calorie_source === "auto" || hasExplicitCoverage)
    ? sumNutrition(items).nutritionCoverage : null;
  const coverage = {};
  for (const field of FIELDS) {
    const value = values[ITEM_KEYS[field]];
    coverage[field] = value == null ? "unknown" : detailCoverage?.[field] === "partial" ? "partial" : "complete";
  }
  return coverage;
}

function summarizeRecords(records) {
  return sumNutrition(records.map((raw) => {
    const row = correctedRecord(raw);
    return { kcal: numberOrNull(row.calories), protein: numberOrNull(row.protein_g),
      fat: numberOrNull(row.fat_g), carb: numberOrNull(row.carb_g), nutritionCoverage: recordCoverage(row) };
  }));
}

function sumMacros(records) {
  const corrected = records.map(correctedRecord);
  const count = corrected.filter((row) => [row.protein_g, row.fat_g, row.carb_g].some((value) => numberOrNull(value) != null)).length;
  if (!count) return null;
  const totals = summarizeRecords(corrected);
  return { protein: totals.protein, fat: totals.fat, carb: totals.carb, recordCount: count,
    nutritionCoverage: totals.nutritionCoverage };
}

function buildUserSummaries(userIds, userNameMap, goalRows, records) {
  const recordsByUser = {};
  for (const id of userIds) {
    recordsByUser[id] = [];
  }
  for (const record of records) {
    (recordsByUser[record.user_id] || (recordsByUser[record.user_id] = [])).push(record);
  }
  const goalMap = {};
  for (const row of goalRows) {
    goalMap[row.user_id] = Number(row.daily_goal);
  }
  return userIds.map((id) => {
    const userRecords = recordsByUser[id] || [];
    const totals = summarizeRecords(userRecords);
    const totalCalories = totals.calories ?? 0;
    if (!userRecords.length) totals.nutritionCoverage.calories = "complete";
    const dailyGoal = goalMap[id] || 2000;
    return {
      userId: id,
      userName: userNameMap[id] || `用户${id}`,
      totalCalories,
      dailyGoal,
      progress: dailyGoal > 0 ? Number(((totalCalories / dailyGoal) * 100).toFixed(1)) : 0,
      macroTotals: sumMacros(userRecords),
      nutritionCoverage: totals.nutritionCoverage
    };
  });
}

async function buildCaloriePayload(pool, userId, dateString) {
  const { relationship, ids } = await getVisibleUsers(pool, userId);
  const cacheKey = Keys.calorieHistory(userId, dateString);
  const cached = cache.get(cacheKey);
  if (cached) return cached;

  const { start, end } = createDateRange(dateString);
  const placeholders = ids.map(() => "?").join(",");
  const recordScope = buildSubjectOrCurrentRelationshipScope(userId, relationship);

  const [recordRows, goalRows, userNameMap] = await Promise.all([
    pool.execute(
      `SELECT record_id, user_id, relationship_id, meal_type, recipe_id, restaurant_id, title, calories, calorie_source,
              protein_g, fat_g, carb_g, image_url, items, note, eaten_at, created_at
       FROM meal_records
       WHERE ${recordScope.clause} AND eaten_at >= ? AND eaten_at < ?
       ORDER BY eaten_at DESC, record_id DESC`,
      [...recordScope.params, start, end]
    ),
    pool.execute(
      `SELECT user_id, daily_goal FROM user_calorie_goals WHERE user_id IN (${placeholders})`,
      ids
    ),
    getUserDisplayMap(pool, ids)
  ]);

  const records = recordRows[0].map(correctedRecord);
  const goals = goalRows[0];
  const sourceTotals = {};
  const sourceCalorieCoverage = {};
  for (const [key, mealType] of [["cook", "cook"], ["eatOut", "eat_out"], ["manual", "manual"]]) {
    const sourceRecords = records.filter((row) => row.meal_type === mealType);
    const sourceSummary = summarizeRecords(sourceRecords);
    sourceTotals[key] = sourceSummary.calories ?? 0;
    sourceCalorieCoverage[key] = sourceRecords.length ? sourceSummary.nutritionCoverage.calories : "complete";
  }
  const totals = summarizeRecords(records);
  const totalCalories = totals.calories ?? 0;
  if (!records.length) totals.nutritionCoverage.calories = "complete";

  const userSummaries = buildUserSummaries(ids, userNameMap, goals, records);
  const selfGoal = (goals.find((row) => row.user_id === userId) || {}).daily_goal;
  const dailyGoal = selfGoal != null ? Number(selfGoal) : 2000;
  const payload = {
    ok: true,
    data: {
      date: dateString,
      totalCalories,
      dailyGoal,
      progress: dailyGoal > 0 ? Number(((totalCalories / dailyGoal) * 100).toFixed(1)) : 0,
      sourceTotals,
      sourceCalorieCoverage,
      // 两人合计的三大营养素；没有宏量数据（纯手动记录）时为 null，客户端据此隐藏该行
      macroTotals: sumMacros(records),
      nutritionCoverage: totals.nutritionCoverage,
      userSummaries,
      relationshipId: relationship ? relationship.relationship_id : null,
      records: records.map((row) => mapMealRecord(row, userNameMap))
    }
  };
  cache.set(cacheKey, payload, TTL.CALORIE);
  if (dateString === formatDateString(new Date())) {
    cache.set(Keys.calorieToday(userId), payload, TTL.CALORIE);
  }
  return payload;
}

// ---------------------------------------------------------------------------
// AI 食物识别（nosh 式拍照/文字记录）
// ---------------------------------------------------------------------------

// 上传进来的原图只放内存，缩放后即发给模型，不保留原图；
// 需要留存的只是缩放后的 1024px jpeg（历史记录里展示那张）。
// 目录与 routes/upload.js 保持一致（同为 server/uploads，由 /uploads 静态中间件托管）。
const UPLOADS_DIR = path.resolve(__dirname, "../../uploads");

const analyzeUpload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: 5 * 1024 * 1024 }
});

// multer 抛的 MulterError 没有 status 字段，直接 next(error) 会被全局处理器当成
// 未知错误回 500「服务器内部错误」，而契约要求 413 FILE_TOO_LARGE。
function analyzeUploadMiddleware(req, res, next) {
  analyzeUpload.single("image")(req, res, (error) => {
    if (!error) return next();
    if (error instanceof multer.MulterError) {
      if (error.code === "LIMIT_FILE_SIZE") {
        return next(new ApiError(413, "FILE_TOO_LARGE", "图片超过 5MB 上限"));
      }
      return next(new ApiError(400, "INVALID_REQUEST", "图片上传失败，请重试"));
    }
    next(error);
  });
}

// 识别前统一缩放：长边 1024 / JPEG 82。视觉 token 随像素数线性增长，
// 1024 对食物识别够用（nosh 端上更激进），能明显缩短图像编码时间。
// 压缩体积之外也限制解码像素，避免高压缩图片占用过多内存。
const MAX_VISION_IMAGE_PIXELS = 32 * 1024 * 1024;
async function prepareImageForVision(buffer) {
  if (!buffer || !buffer.length) {
    throw new ApiError(400, "INVALID_IMAGE", "图片内容为空");
  }
  try {
    return await sharp(buffer, { limitInputPixels: MAX_VISION_IMAGE_PIXELS })
      .rotate()
      .resize(1024, 1024, { fit: "inside", withoutEnlargement: true })
      .jpeg({ quality: 82 })
      .toBuffer();
  } catch (error) {
    if (/input image exceeds pixel limit/i.test(String(error.message || ""))) {
      throw new ApiError(422, "IMAGE_PIXEL_LIMIT", "图片尺寸过大，请选择较小的图片");
    }
    throw new ApiError(415, "INVALID_IMAGE", "图片格式不支持或已损坏");
  }
}

/**
 * 把缩放后的 jpeg 落盘，返回可访问的 /uploads 相对路径。
 *
 * <p>落盘失败不影响识别：照片只是记录的附属信息，识别结果本身仍然有用。
 * 这里只 warn 并返回 null，让客户端拿到的草稿没有图，而不是整次识别 500。
 *
 * <p>文件名随机不可猜（与 routes/upload.js 同策略），因为 /uploads 是公开静态目录。
 */
async function persistMealImage(jpeg) {
  try {
    if (!jpeg || !jpeg.length) return null;
    await fs.promises.mkdir(UPLOADS_DIR, { recursive: true });
    const name = `meal_${Date.now().toString(36)}${crypto.randomBytes(12).toString("hex")}.jpg`;
    await fs.promises.writeFile(path.join(UPLOADS_DIR, name), jpeg);
    return `/uploads/${name}`;
  } catch (error) {
    console.warn("persist meal image failed:", error.message);
    return null;
  }
}

// 记录只允许引用本站 /uploads 下的图片：报表、详情页会直接拿这个值去渲染，
// 放开成任意 URL 就成了「把第三方资源（或 data: 载荷）塞进历史记录」的口子。
const UPLOAD_URL_PATTERN = /^\/uploads\/[A-Za-z0-9_-]{1,80}\.(?:jpg|jpeg|png|webp|gif)$/i;

function normalizeImageUrl(value) {
  const raw = normalizeNullableText(value);
  if (!raw) return null;
  return UPLOAD_URL_PATTERN.test(raw) ? raw : null;
}

async function findFoodByName(pool, name, { allowFuzzy = true, cookedComponent = false, canonicalOnly = false } = {}) {
  const [exact] = await pool.execute(
    `SELECT id, name, category, calories_per_100g, protein_per_100g, fat_per_100g, carb_per_100g,
            fiber_per_100g, sugar_per_100g, sodium_mg_per_100g, grams_per_unit, calories_per_unit, unit, source, verified
     FROM ingredient_nutrition
     WHERE ${canonicalOnly ? "name = ?" : "name = ? OR FIND_IN_SET(?, aliases)"}
     ORDER BY verified DESC,
       ((calories_per_100g IS NOT NULL) + (protein_per_100g IS NOT NULL) +
        (fat_per_100g IS NOT NULL) + (carb_per_100g IS NOT NULL)) DESC,
       (name = ?) DESC, id ASC
     LIMIT 8`,
    canonicalOnly ? [name, name] : [name, name, name]
  );
  // A revised identity must not be re-specialized through an alias or an old
  // model-generated row. Verification concerns the database entry, not whether
  // the image contains that food.
  if (canonicalOnly) {
    const canonical = exact.filter(row => row.name === name && Number(row.verified) === 1);
    return cookedComponent ? canonical.find(cookedComponentCompatible) || null : canonical[0] || null;
  }
  if (exact.length) return cookedComponent ? exact.find(cookedComponentCompatible) || exact[0] : exact[0];
  // For individual cooked components a fuzzy substring can silently select a
  // raw ingredient or a different dish. Use the model estimate instead.
  if (!allowFuzzy) return null;
  const [fuzzy] = await pool.execute(
    `SELECT id, name, calories_per_100g, protein_per_100g, fat_per_100g, carb_per_100g,
            fiber_per_100g, sugar_per_100g, sodium_mg_per_100g, grams_per_unit, calories_per_unit, unit, source, verified
     FROM ingredient_nutrition
     WHERE name LIKE CONCAT('%', ?, '%') OR aliases LIKE CONCAT('%', ?, '%')
     ORDER BY verified DESC,
       ((calories_per_100g IS NOT NULL) + (protein_per_100g IS NOT NULL) +
        (fat_per_100g IS NOT NULL) + (carb_per_100g IS NOT NULL)) DESC, LENGTH(name) ASC, id ASC
     LIMIT 1`,
    [name, name]
  );
  return fuzzy[0] || null;
}

// 老数据的兼容口径：迁移 044 之前（或手动 POST /api/nutrition/ 新增）的条目只有
// calories_per_unit，unit 为 100g/100ml 时这个值本身就是「每 100 克热量」，
// 可以安全当作 per-100g 使用。不做这层推导，这类食物在 AI 识别里会算出 kcal=null，
// 客户端只能显示「未识别热量」——而它们恰恰在营养库里占比不小。
function isPer100Unit(unit) {
  return /^100\s*(g|ml|克|毫升)$/i.test(String(unit || "").trim());
}

// Legacy recipes multiply quantity by calories_per_unit. Only synchronize it
// when the existing unit has an explicit conversion basis.
function reviewedCaloriesPerUnit(per100, unit, gramsPerUnit) {
  if (per100 == null) return null;
  if (isPer100Unit(unit)) return per100;
  if (/^(g|克|ml|毫升)$/i.test(String(unit || "").trim())) {
    return Number((per100 / 100).toFixed(2));
  }
  const grams = numberOrNull(gramsPerUnit, Number.MIN_VALUE, 5000);
  return grams == null ? null : Number((per100 * grams / 100).toFixed(2));
}

function resolvePer100Calories(row) {
  const per100 = numberOrNull(row.calories_per_100g, 0, 1000);
  if (per100 != null) return per100;
  if (isPer100Unit(row.unit)) return numberOrNull(row.calories_per_unit, 0, 1000);
  return null;
}

function scaleNutrition(row, grams) {
  // Each nutrient is independent: missing calories must not erase known macros.
  const safeGrams = numberOrNull(grams, 0, 5000);
  if (safeGrams == null) return { kcal: null, protein: null, fat: null, carb: null };
  const ratio = safeGrams / 100;
  const per100 = resolvePer100Calories(row);
  const perUnit = numberOrNull(row.calories_per_unit, 0, 20000);
  const unitGrams = numberOrNull(row.grams_per_unit, Number.MIN_VALUE, 5000);
  const macro = (name) => {
    const value = numberOrNull(row[`${name}_per_100g`], 0, 100);
    return value == null ? null : Number((value * ratio).toFixed(1));
  };
  const energy = per100 != null ? Math.round(per100 * ratio)
    : perUnit != null && unitGrams != null ? Math.round(perUnit * safeGrams / unitGrams) : null;
  const scaledMacro = (name) => numberOrNull(macro(name), 0, 1000);
  return { kcal: numberOrNull(energy, 0, 20000), protein: scaledMacro("protein"),
    fat: scaledMacro("fat"), carb: scaledMacro("carb") };
}

function selectNutrition(row, item, grams, { cookedComponent = false } = {}) {
  const modelInput = modelNutrition(item);
  const model = scaleNutrition(modelInput.values, grams);
  const stateUnverified = Boolean(row && cookedComponent && !cookedComponentCompatible(row));
  const usableRow = stateUnverified ? null : row;
  const database = usableRow ? scaleNutrition(usableRow, grams) : { kcal: null, protein: null, fat: null, carb: null };
  const verified = usableRow && (usableRow.verified === true || Number(usableRow.verified) === 1);
  const knownCount = (values) => Object.values(values).filter((value) => value != null).length;
  // A previous unreviewed AI estimate is not evidence for this meal. Even a
  // more complete old row (including bogus zeroes) cannot supersede known
  // current model values or fill their unknown fields.
  const useModel = !usableRow || (!verified && knownCount(model) > 0);
  const values = {};
  const nutritionSources = {};
  for (const field of FIELDS) {
    const key = ITEM_KEYS[field];
    if (useModel) {
      values[key] = model[key];
      nutritionSources[field] = model[key] == null ? null : "model_estimate";
    } else if (database[key] != null) {
      values[key] = database[key];
      nutritionSources[field] = verified ? "verified_database" : "unverified_database";
    } else if (verified && model[key] != null) {
      values[key] = model[key];
      nutritionSources[field] = "model_estimate";
    } else {
      values[key] = null;
      nutritionSources[field] = null;
    }
  }
  // Individually plausible model values can still conflict with trusted values
  // from another source. Retain the trusted fields and discard model macros.
  const safeGrams = numberOrNull(grams, Number.MIN_VALUE, 5000);
  if (safeGrams != null && [values.protein, values.fat, values.carb].reduce((sum, value) => sum + (value ?? 0), 0) > safeGrams * 1.02 + 0.3) {
    let discarded = false;
    for (const field of ["protein", "fat", "carb"]) {
      if (nutritionSources[field] === "model_estimate") {
        values[field] = null;
        nutritionSources[field] = null;
        discarded = true;
      }
    }
    if (discarded) modelInput.warnings.push("model_macro_mass_exceeds_100g");
  }
  const usedDatabase = Object.values(nutritionSources).some((source) => source?.endsWith("_database"));
  const usedSources = [...new Set(Object.values(nutritionSources).filter(Boolean))];
  const coverage = normalizeCoverage(null, values);
  return { ...values, nutritionSources, nutritionSource: usedSources.length === 1 ? usedSources[0] : usedSources.length ? "mixed" : null,
    foodId: usedDatabase ? usableRow.id : null, matched: usedDatabase,
    estimated: !verified || usedSources.includes("model_estimate"), nutritionCoverage: coverage,
    nutritionWarnings: [...new Set([...modelInput.warnings, ...(stateUnverified ? ["cooked_state_unverified"] : []),
      ...nutritionWarnings(values, grams, coverage)])] };
}

function componentCoverage(requested, components, grams) {
  if (!components.length) return null;
  const weights = components.map((component) => numberOrNull(component.grams, Number.MIN_VALUE, 5000));
  const known = weights.filter((weight) => weight != null);
  const total = known.reduce((sum, weight) => sum + weight, 0);
  // Permit one gram for independent rounding. A missing component or visible
  // weight gap is always partial, even if a model claims otherwise.
  return requested === "complete" && known.length === components.length &&
    components.every((component) => component.basis === "visible") &&
    total >= grams - Math.min(1, grams * 0.01) && total <= grams * 1.2
    ? "complete" : "partial";
}

function applyComponentNutrition(parent, components, requestedCoverage) {
  const coverage = componentCoverage(requestedCoverage, components, parent.grams);
  const totalGrams = components.reduce((sum, component) => sum + (component.grams || 0), 0);
  const weightInvalid = totalGrams > parent.grams * 1.2;
  const sum = weightInvalid ? null : sumNutrition(components);
  const result = { ...parent, components, componentCoverage: coverage };
  if (weightInvalid) result.componentWarning = "invalid_weight";
  if (coverage === "complete") {
    for (const field of FIELDS) {
      const key = ITEM_KEYS[field];
      const fromComponents = result.nutritionSources[field] === "components" ||
        (!result.nutritionSources[field] && result.nutritionSource === "components");
      // Complete ingredient coverage does not imply complete nutrition data.
      // When a field is missing from a component, keep an available whole-dish
      // estimate for that field instead of either losing it or adding both.
      if (sum.nutritionCoverage[field] === "complete" || result[key] == null || fromComponents) {
        result[key] = sum[field];
        result.nutritionCoverage[field] = sum.nutritionCoverage[field];
        result.nutritionSources[field] = sum[field] == null ? null : "components";
      }
    }
    const sources = [...new Set(Object.values(result.nutritionSources).filter(Boolean))];
    result.nutritionSource = sources.length === 1 ? sources[0] : sources.length ? "mixed" : null;
    if (!sources.some((source) => source.endsWith("_database"))) {
      result.foodId = null;
      result.matched = false;
    }
    result.estimated = true;
  } else {
    // Prefer a whole-dish estimate when coverage is partial. Where it lacks a
    // nutrient, the known components are only a partial subtotal.
    for (const field of FIELDS) {
      const key = ITEM_KEYS[field];
      const fromComponents = result.nutritionSources[field] === "components" ||
        (!result.nutritionSources[field] && result.nutritionSource === "components");
      if (fromComponents) {
        // A previously complete composition can become partial after editing.
        // Recalculate it rather than treating its old subtotal as a whole dish.
        result[key] = sum?.[field] ?? null;
        result.nutritionCoverage[field] = sum?.[field] == null ? "unknown" : "partial";
        result.nutritionSources[field] = sum?.[field] == null ? null : "components";
      } else if (result[key] == null && sum?.[field] != null) {
        result[key] = sum[field];
        result.nutritionCoverage[field] = "partial";
        result.nutritionSources[field] = "components";
      }
    }
    const sources = [...new Set(Object.values(result.nutritionSources).filter(Boolean))];
    result.nutritionSource = sources.length === 1 ? sources[0] : sources.length ? "mixed" : null;
  }
  result.nutritionWarnings = [...new Set([...(result.nutritionWarnings || []).filter((warning) => warning !== "component_weight_exceeds_parent"),
    ...(weightInvalid ? ["component_weight_exceeds_parent"] : []),
    ...components.flatMap((component) => component.nutritionWarnings || []).filter((warning) => warning !== "component_weight_exceeds_parent"),
    ...nutritionWarnings(result, result.grams, result.nutritionCoverage)])];
  return result;
}

const PHOTO_UNVERIFIABLE_SEASONING = /^(?:白糖|砂糖|糖|盐|食盐|酱油|生抽|老抽|料酒|味精|鸡精|淀粉|鱼露|醋|香油|食用油|花生油|植物油|橄榄油|芝麻油|辣椒油)$/;
function noteConfirmsSeasoning(note, ingredient) {
  return String(note || "").split(/[，,。;；\n]/).some(value => {
    const clause = value.trim();
    if (!clause.includes(ingredient) || /不|无|没|去掉|避免|过敏|可能|疑似|好像|也许|是否|以为|猜|[?？]/.test(clause)) return false;
    return clause === ingredient || /加入|加了|用了|含|有|配料|调料|食材/.test(clause) ||
      (clause.startsWith(ingredient) && /^\s*\d/.test(clause.slice(ingredient.length)));
  });
}

async function buildAnalyzeDraft(pool, visionResult, { note = null } = {}) {
  const items = [];
  // Generic visible shapes do not establish a species. Keep them generic even
  // when a nutrition row lists that shape as an alias of a specific meat dish.
  const genericMeatName = value => /^(?:(?:香煎|照烧|红烧|清蒸|油炸|酥炸|煎|炸|烤|炒|炖|卤|熟|酱汁)\s*)*(?:肉排|肉片|肉丝|肉丁|肉块|肉类|肉)(?:$|和|配|饭|面|盖饭|炒饭|汤)/.test(value || "");
  for (const item of visionResult.items) {
    const correction = visionResult.recognitionMeta?.correction;
    const revised = Boolean(correction && item.itemId && correction.itemId === item.itemId) &&
      ["GENERALIZED", "VISUAL_REVISION", "USER_CONFIRMED"].includes(correction.action);
    const generalized = genericMeatName(item.name) || (revised &&
      (correction.action === "GENERALIZED" || correction.reason === "VISUAL_REVISION_WITH_ABSTENTION"));
    const hasComponents = Array.isArray(item.components) && item.components.length > 0;
    const row = generalized ? null : await findFoodByName(pool, item.name, {
      allowFuzzy: !hasComponents && !revised, canonicalOnly: revised, cookedComponent: revised });
    const resolved = row && !hasComponents && !revised ? resolveItemGrams(item, row.grams_per_unit) : { grams: item.grams, unitBased: false };
    const grams = numberOrNull(resolved.grams, Number.MIN_VALUE, 5000) ?? numberOrNull(item.grams, Number.MIN_VALUE, 5000);
    const unitBased = resolved.unitBased && grams === resolved.grams;
    let portion = null;
    try { portion = recordPortion(item.portion, item.grams); } catch { /* Invalid model metadata is not persisted. */ }
    if (unitBased) {
      portion = { basis: "cooked_edible_weight", confidence: null, rangeGrams: null, source: "unit_reference",
        notes: ["按识别份数及库内单位克重估计", portion?.notes].filter(Boolean).join("；").slice(0, 240) };
    }
    const parent = { itemId: item.itemId, box: item.box || null, name: item.name, displayName: row?.name || item.name,
      grams, count: item.count, unit: item.unit, unitBased, confidence: item.confidence,
      portion, ...selectNutrition(row, item, grams) };
    if (!parent.matched) parent.displayName = item.name;
    const components = [];
    const originalComponents = Array.isArray(item.components) ? item.components : [];
    // A photograph cannot establish salt, sugar or the identity of a liquid
    // seasoning. A model's "visible" flag does not establish that evidence.
    const componentInputs = visionResult.source === "image" ? originalComponents.filter(component => {
      const componentName = typeof component?.name === "string" ? component.name.trim() : "";
      return !PHOTO_UNVERIFIABLE_SEASONING.test(componentName) || noteConfirmsSeasoning(note, componentName);
    }) : originalComponents;
    let invalidComponent = originalComponents.length > 16 || componentInputs.length !== originalComponents.length;
    for (const component of componentInputs.slice(0, 16)) {
      if (!component || typeof component !== "object" || Array.isArray(component) ||
          typeof component.name !== "string" || !component.name.trim() || component.name.trim().length > 50) {
        invalidComponent = true;
        continue;
      }
      const componentGrams = numberOrNull(component.grams, Number.MIN_VALUE, 5000);
      if (component.grams != null && componentGrams == null) invalidComponent = true;
      const componentName = component.name.trim();
      const componentRow = genericMeatName(componentName) ? null : await findFoodByName(pool, componentName, {
        allowFuzzy: false, cookedComponent: true, canonicalOnly: revised });
      const selected = selectNutrition(componentRow, component, componentGrams, { cookedComponent: true });
      components.push({ name: componentName, displayName: selected.matched ? componentRow.name : componentName,
        grams: componentGrams, confidence: numberOrNull(component.confidence, 0, 1),
        basis: component.basis === "visible" ? "visible" : "inferred",
        ...selected });
    }
    if (components.length && numberOrNull(grams, Number.MIN_VALUE, 5000) != null) {
      items.push(applyComponentNutrition(parent, components, invalidComponent ? "partial" : item.componentCoverage));
    } else {
      if (componentInputs.length) parent.componentWarning = "invalid_weight";
      items.push(parent);
    }
  }
  // Model estimates describe this meal only and must not seed a shared row.
  return { items, totals: sumNutrition(items) };
}

// 模型不可用时的文字降级：直接在营养库里搜，返回候选让用户自己挑。
async function fallbackTextSearch(pool, text) {
  const keyword = String(text).trim().slice(0, 30);
  if (!keyword) return { items: [], totals: sumNutrition([]) };
  const [rows] = await pool.execute(
    `SELECT id, name, calories_per_100g, protein_per_100g, fat_per_100g, carb_per_100g, grams_per_unit, calories_per_unit, unit, source, verified
     FROM ingredient_nutrition
     WHERE name LIKE CONCAT('%', ?, '%') OR aliases LIKE CONCAT('%', ?, '%')
     ORDER BY LENGTH(name) ASC
     LIMIT 8`,
    [keyword, keyword]
  );
  const items = rows.map((row) => {
    const grams = Number(row.grams_per_unit) || 100;
    return {
      itemId: crypto.randomBytes(8).toString("hex"),
      name: row.name,
      displayName: row.name,
      grams,
      confidence: 0.4,
      ...selectNutrition(row, {}, grams)
    };
  });
  return items.length
    ? { items: [items[0]], candidates: items, totals: sumNutrition([items[0]]) }
    : { items: [], totals: sumNutrition([]) };
}

function invalidNutrition(message) {
  throw new ApiError(400, "INVALID_REQUEST", message);
}

function recordNumber(value, min, max, label) {
  if (value == null || (typeof value === "string" && !value.trim())) return null;
  const number = numberOrNull(value, min, max);
  if (number == null) invalidNutrition(`${label} 参数无效`);
  return number;
}

function recordPortion(value, grams = null) {
  if (value == null) return null;
  if (typeof value !== "object" || Array.isArray(value)) invalidNutrition("portion 参数无效");
  if (value.basis != null && value.basis !== "cooked_edible_weight") invalidNutrition("portion.basis 参数无效");
  const allowedSources = ["visual_estimate", "text_description", "default_estimate", "user_adjusted", "unit_reference"];
  if (value.source != null && !allowedSources.includes(value.source)) invalidNutrition("portion.source 参数无效");
  let rangeGrams = null;
  if (value.rangeGrams != null) {
    if (!Array.isArray(value.rangeGrams) || value.rangeGrams.length !== 2) invalidNutrition("portion.rangeGrams 参数无效");
    rangeGrams = value.rangeGrams.map((number) => recordNumber(number, Number.MIN_VALUE, 100000, "portion.rangeGrams"));
    if (rangeGrams.some((number) => number == null) || rangeGrams[0] > rangeGrams[1]) invalidNutrition("portion.rangeGrams 参数无效");
    if (grams > 0 && (grams < rangeGrams[0] || grams > rangeGrams[1])) invalidNutrition("portion.rangeGrams 不包含当前克重");
  }
  if (value.notes != null && (typeof value.notes !== "string" || value.notes.length > 240)) invalidNutrition("portion.notes 参数无效");
  return { basis: "cooked_edible_weight", confidence: recordNumber(value.confidence, 0, 1, "portion.confidence"),
    rangeGrams, source: value.source || null, notes: value.notes?.trim() || null };
}

function recordCoverageAndSources(input, values) {
  if (input.nutritionCoverage != null) {
    if (typeof input.nutritionCoverage !== "object" || Array.isArray(input.nutritionCoverage)) invalidNutrition("nutritionCoverage 参数无效");
    for (const field of FIELDS) {
      if (input.nutritionCoverage[field] != null && !COVERAGES.has(input.nutritionCoverage[field])) invalidNutrition("nutritionCoverage 参数无效");
    }
  }
  if (input.nutritionSources != null) {
    if (typeof input.nutritionSources !== "object" || Array.isArray(input.nutritionSources)) invalidNutrition("nutritionSources 参数无效");
    for (const field of FIELDS) {
      if (input.nutritionSources[field] != null && !SOURCES.has(input.nutritionSources[field])) invalidNutrition("nutritionSources 参数无效");
    }
  }
  if (input.nutritionSource != null && !SOURCES.has(input.nutritionSource)) invalidNutrition("nutritionSource 参数无效");
  if (input.nutritionWarnings != null && (!Array.isArray(input.nutritionWarnings) || input.nutritionWarnings.length > 8 ||
      input.nutritionWarnings.some((warning) => !WARNINGS.has(warning)))) invalidNutrition("nutritionWarnings 参数无效");
  const sources = sourceMap(input.nutritionSources);
  for (const field of FIELDS) if (values[ITEM_KEYS[field]] == null) sources[field] = null;
  return { nutritionCoverage: normalizeCoverage(input.nutritionCoverage, values),
    nutritionSources: sources, nutritionSource: input.nutritionSource || null,
    nutritionWarnings: [...new Set(input.nutritionWarnings || [])] };
}

function recordValues(input, label) {
  const kcal = recordNumber(input.kcal, 0, 20000, `${label}.kcal`);
  const macro = (key) => {
    const value = recordNumber(input[key], 0, 1000, `${label}.${key}`);
    return value == null ? null : Number(value.toFixed(1));
  };
  return { kcal: kcal == null ? null : Math.round(kcal), protein: macro("protein"), fat: macro("fat"), carb: macro("carb") };
}

function validateRecordMass(values, grams, label) {
  if (!grams) return;
  const mass = [values.protein, values.fat, values.carb].reduce((sum, value) => sum + (value ?? 0), 0);
  if (mass > grams * 1.02 + 0.3) invalidNutrition(`${label} 宏量总重超过食物重量`);
  if (values.kcal != null && values.kcal > grams * 10 + 1) invalidNutrition(`${label} 热量超过合理范围`);
}

function recordComponent(input) {
  if (!input || typeof input !== "object" || Array.isArray(input)) invalidNutrition("components 参数无效");
  if (typeof input.name !== "string" || !input.name.trim() || input.name.trim().length > 50) invalidNutrition("component.name 参数无效");
  const grams = recordNumber(input.grams, Number.MIN_VALUE, 5000, "component.grams");
  if (input.basis != null && !["visible", "inferred"].includes(input.basis)) invalidNutrition("component.basis 参数无效");
  const values = recordValues(input, "component");
  validateRecordMass(values, grams, "component");
  const result = { name: input.name.trim(), displayName: typeof input.displayName === "string" ? input.displayName.trim().slice(0, 50) : input.name.trim(),
    grams, confidence: recordNumber(input.confidence, 0, 1, "component.confidence"),
    basis: input.basis === "visible" ? "visible" : "inferred",
    foodId: input.foodId != null ? parseRequiredInteger(Number(input.foodId)) : null,
    matched: input.matched === true, estimated: input.estimated !== false,
    ...values, ...recordCoverageAndSources(input, values) };
  result.nutritionWarnings = [...new Set([...result.nutritionWarnings, ...nutritionWarnings(result, grams, result.nutritionCoverage)])];
  return result;
}

function recordItem(input) {
  const it = input && typeof input === "object" && !Array.isArray(input) ? input : {};
  const suppliedId = normalizeItemId(it.itemId);
  const itemId = suppliedId || crypto.randomBytes(8).toString("hex");
  const grams = recordNumber(it.grams, 0, 5000, "item.grams");
  const values = recordValues(it, "item");
  validateRecordMass(values, grams, "item");
  const name = normalizeNullableText(it.name) || "未命名食物";
  if (name.length > 50) invalidNutrition("item.name 参数无效");
  const parent = { itemId, name, grams: grams == null ? 0 : Math.round(grams),
    count: recordNumber(it.count, 0, 50, "item.count"), unit: normalizeNullableText(it.unit)?.slice(0, 10) || null,
    ...values, foodId: it.foodId != null ? parseRequiredInteger(Number(it.foodId)) : null,
    visual: suppliedId ? normalizeVisual(itemId, it.visual) : null,
    estimated: it.estimated === true, confidence: recordNumber(it.confidence, 0, 1, "item.confidence"),
    portion: recordPortion(it.portion, grams == null ? 0 : Math.round(grams)), ...recordCoverageAndSources(it, values) };
  parent.nutritionWarnings = [...new Set([...parent.nutritionWarnings, ...nutritionWarnings(parent, parent.grams, parent.nutritionCoverage)])];
  if (it.components == null) return parent;
  if (!Array.isArray(it.components) || it.components.length > 16) invalidNutrition("components 参数无效");
  if (it.componentCoverage != null && !["complete", "partial"].includes(it.componentCoverage)) invalidNutrition("componentCoverage 参数无效");
  if (!it.components.length) return { ...parent, components: [], componentCoverage: null };
  if (!parent.grams) invalidNutrition("包含配料的食物需要有效克重");
  const components = it.components.map(recordComponent);
  const result = applyComponentNutrition(parent, components, it.componentCoverage);
  recordNumber(result.kcal, 0, 20000, "item.kcal");
  for (const field of ["protein", "fat", "carb"]) recordNumber(result[field], 0, 1000, `item.${field}`);
  validateRecordMass(result, result.grams, "item");
  return result;
}

function createCalorieRouter({ pool, analyzeText = analyzeMealText }) {
  const router = express.Router();

  async function invalidateCalorieCache(userId) {
    const relationship = await loadActiveRelationship(pool, userId);
    invalidateForUser(cache, Keys.calorieToday, userId, relationship);
    const ids = new Set([userId]);
    if (relationship) {
      ids.add(relationship.user_id_1);
      ids.add(relationship.user_id_2);
    }
    for (const id of ids) {
      cache.delPrefix(`calorie:history:${id}:`);
    }
  }

  // AI 识别一顿饭。三种输入：
  //   multipart: image=<图片文件>&note=<可选补充说明>
  //   JSON: { imageBase64, note }  或  { text: "两个鸡蛋一碗米饭" }
  // 返回确认页草稿（items + totals），客户端允许用户改份数后 POST /record 保存。
  router.post("/analyze", analyzeUploadMiddleware, async (req, res, next) => {
    const requestController = new AbortController();
    const abortAnalysis = () => { if (!res.writableEnded) requestController.abort(); };
    req.once?.("aborted", abortAnalysis);
    res.once?.("close", abortAnalysis);
    try {
      const userId = parseRequiredInteger(req.userId);
      if (!userId) throw new ApiError(400, "MISSING_USER_ID", "缺少用户ID");
      const noteRaw = normalizeNullableText(req.body && req.body.note);
      const note = noteRaw ? noteRaw.slice(0, MAX_ANALYZE_NOTE_LENGTH) : null;
      const text = normalizeNullableText(req.body && req.body.text);
      if (text && text.length > MAX_ANALYZE_TEXT_LENGTH) {
        throw new ApiError(400, "INVALID_REQUEST", `文字描述过长（上限 ${MAX_ANALYZE_TEXT_LENGTH} 字）`);
      }

      // 三种入参先归一成「一份图片字节」或「一段文字」，
      // 避免后面每个分支各写一遍缩放 + 落盘 + 调模型。
      let imageBuffer = null;
      if (req.file) {
        imageBuffer = req.file.buffer;
      } else {
        const base64 = normalizeNullableText(req.body && req.body.imageBase64);
        if (base64) {
          const raw = Buffer.from(base64, "base64");
          if (!raw.length) throw new ApiError(400, "INVALID_IMAGE", "imageBase64 解析失败");
          if (raw.length > 5 * 1024 * 1024) throw new ApiError(413, "FILE_TOO_LARGE", "图片超过 5MB 上限");
          imageBuffer = raw;
        }
      }

      let visionResult = null;
      let imageUrl = null;
      let visualDeadlineAt = null;
      if (imageBuffer) {
        visualDeadlineAt = Date.now() + IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS;
        const jpeg = await prepareImageForVision(imageBuffer);
        visionResult = await analyzeMealImage({
          imageBase64: jpeg.toString("base64"),
          imageMime: "image/jpeg",
          note,
          deadlineAt: visualDeadlineAt,
          signal: requestController.signal
        });
        // 推理成功之后才落盘：失败分支不产生孤儿文件（客户端会重试，先落盘会一次失败留一张图）。
        if (requestController.signal.aborted) return;
        // 落盘失败只让 imageUrl 为 null，不影响这次识别结果。
        imageUrl = await persistMealImage(jpeg);
      } else if (text) {
        try {
          visionResult = await analyzeText(text);
        } catch (err) {
          if (err instanceof VisionError && (err.code === "VISION_NOT_CONFIGURED" || err.code === "VISION_CALL_FAILED" || err.code === "VISION_TIMEOUT")) {
            // 模型不可用：纯营养库降级，仍可用
            const fallback = await fallbackTextSearch(pool, text);
            return res.json({
              ok: true,
              data: { source: "text-fallback", degraded: true, reason: err.code, ...fallback }
            });
          }
          throw err;
        }
      } else {
        throw new ApiError(400, "INVALID_REQUEST", "需要 image 文件、imageBase64 或 text 参数");
      }

      if (requestController.signal.aborted) return;
      const draft = await buildAnalyzeDraft(pool, visionResult, { note });
      let visual = null;
      if (imageBuffer) {
        visual = await (visionResult.pipeline ? applyPipelineFoodVisual : applyFoodVisual)({
          draft,
          pipeline: visionResult.pipeline,
          imageUrl,
          uploadsDir: UPLOADS_DIR,
          deadlineAt: visualDeadlineAt
        });
        if (visionResult.locationRetryFailed) {
          visual.locationRetryFailed = true;
          visual.locationRetryReason = visionResult.locationRetryReason || "VISION_CALL_FAILED";
        }
      } else {
        for (const item of draft.items) delete item.box;
      }
      res.json({
        ok: true,
        data: { source: visionResult.source, degraded: false, imageUrl,
          ...(visionResult.recognitionMeta != null ? { recognitionMeta: visionResult.recognitionMeta } : {}),
          ...(visual ? { visual } : {}), ...draft }
      });
    } catch (error) {
      if (error instanceof VisionError) {
        return res.status(error.code === "VISION_NOT_CONFIGURED" ? 503 : 502).json({
          ok: false,
          error: { code: error.code, message: error.message }
        });
      }
      next(error);
    } finally {
      req.off?.("aborted", abortAnalysis);
      res.off?.("close", abortAnalysis);
    }
  });

  router.get("/today", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const cached = cache.get(Keys.calorieToday(userId));
      if (cached) return res.json(cached);
      const payload = await buildCaloriePayload(pool, userId, formatDateString(new Date()));
      res.json(payload);
    } catch (error) {
      next(error);
    }
  });

  router.get("/history", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const date = resolveDateString(req.query.date);
      const payload = await buildCaloriePayload(pool, userId, date);
      res.json(payload);
    } catch (error) {
      next(error);
    }
  });

  router.post("/record", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const mealType = normalizeMealType(req.body.mealType);
      if (!mealType) throw new ApiError(400, "INVALID_REQUEST", "mealType 参数无效");

      // AI 识别路径：带 items 明细时服务端重算热量与宏量，不信任客户端汇总值
      let items = null;
      if (Array.isArray(req.body.items)) {
        if (req.body.items.length > 12) invalidNutrition("items 数量超过上限");
        items = req.body.items.map(recordItem);
      }

      let calories;
      let proteinG = null;
      let fatG = null;
      let carbG = null;
      let totals = null;
      if (items && items.length) {
        totals = sumNutrition(items);
        // meal_records.calories is NOT NULL. Do not encode unknown as a false zero.
        if (totals.calories == null) invalidNutrition("热量未知，请先补充热量");
        calories = totals.calories;
        proteinG = totals.protein;
        fatG = totals.fat;
        carbG = totals.carb;
      } else {
        calories = parseRequiredFloat(Number(req.body.calories));
      }

      const title = normalizeNullableText(req.body.title) || (items && items.length ? items.map((it) => it.name).slice(0, 3).join("、") : mealType === "eat_out" ? "外食" : "手动记录");
      const calorieSource = normalizeCalorieSource(req.body.calorieSource);
      const recipeId = req.body.recipeId != null ? parseRequiredInteger(Number(req.body.recipeId)) : null;
      const restaurantId = req.body.restaurantId != null ? parseRequiredInteger(Number(req.body.restaurantId)) : null;
      const note = normalizeNullableText(req.body.note);
      const imageUrl = normalizeImageUrl(req.body.imageUrl);
      const eatenAt = normalizeNullableText(req.body.eatenAt) || null;
      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;

      const [result] = await pool.execute(
        `INSERT INTO meal_records (user_id, relationship_id, meal_type, recipe_id, restaurant_id, title, calories, calorie_source,
                                   protein_g, fat_g, carb_g, image_url, items, note, eaten_at, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, COALESCE(?, '[]'), ?, COALESCE(?, NOW()), NOW())`,
        [userId, relationshipId, mealType, recipeId, restaurantId, title, calories, calorieSource,
          proteinG, fatG, carbG, imageUrl, items ? JSON.stringify(items) : null, note, eatenAt]
      );

      await invalidateCalorieCache(userId);
      res.status(201).json({ ok: true, data: { recordId: result.insertId, calories,
        ...(totals ? { nutritionCoverage: totals.nutritionCoverage } : {}) } });
    } catch (error) {
      next(error);
    }
  });

  router.delete("/record/:id", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const recordId = parseRequiredInteger(Number(req.params.id));
      const [rows] = await pool.execute(
        `SELECT record_id, user_id FROM meal_records WHERE record_id = ? LIMIT 1`,
        [recordId]
      );
      if (!rows.length) throw new ApiError(404, "NOT_FOUND", "记录不存在");
      if (rows[0].user_id !== userId) throw new ApiError(403, "FORBIDDEN", "只能删除自己的记录");

      await pool.execute(`DELETE FROM meal_records WHERE record_id = ?`, [recordId]);
      await invalidateCalorieCache(userId);
      res.json({ ok: true, message: "删除成功" });
    } catch (error) {
      next(error);
    }
  });

  router.get("/goal", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const [rows] = await pool.execute(
        `SELECT user_id, daily_goal, updated_at FROM user_calorie_goals WHERE user_id = ? LIMIT 1`,
        [userId]
      );
      const row = rows[0];
      res.json({
        ok: true,
        data: {
          userId,
          dailyGoal: row ? Number(row.daily_goal) : 2000,
          updatedAt: row ? row.updated_at : null
        }
      });
    } catch (error) {
      next(error);
    }
  });

  router.put("/goal", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const dailyGoal = normalizeGoal(req.body.dailyGoal);
      if (dailyGoal == null) throw new ApiError(400, "INVALID_REQUEST", "dailyGoal 参数无效");

      await pool.execute(
        `INSERT INTO user_calorie_goals (user_id, daily_goal, updated_at)
         VALUES (?, ?, NOW())
         ON DUPLICATE KEY UPDATE daily_goal = VALUES(daily_goal), updated_at = NOW()`,
        [userId, dailyGoal]
      );
      await invalidateCalorieCache(userId);
      res.json({ ok: true, message: "目标更新成功" });
    } catch (error) {
      next(error);
    }
  });

  return router;
}

function createNutritionRouter({ pool, requireAdmin }) {
  const router = express.Router();

  // 审核类端点改的是全局营养库（所有人共用一套热量口径），必须按管理员白名单收口。
  // 未注入校验时走 rejectWithoutAdmin：漏传参数也不会变成「任何登录用户都能审核」。
  const adminOnly = typeof requireAdmin === "function" ? requireAdmin : rejectWithoutAdmin();

  function invalidateNutritionCache() {
    cache.delPrefix("nutrition:search:");
  }

  // 营养库维护：AI 识别自动入库、待人工审核（verified=0）的食物列表
  router.get("/pending", adminOnly, async (req, res, next) => {
    try {
      const [rows] = await pool.execute(
        `SELECT id, name, calories_per_100g, protein_per_100g, fat_per_100g, carb_per_100g, created_at
         FROM ingredient_nutrition
         WHERE verified = 0
         ORDER BY created_at DESC
         LIMIT 100`
      );
      res.json({
        ok: true,
        data: {
          items: rows.map((row) => ({
            id: row.id,
            name: row.name,
            caloriesPer100g: row.calories_per_100g != null ? Number(row.calories_per_100g) : null,
            proteinPer100g: row.protein_per_100g != null ? Number(row.protein_per_100g) : null,
            fatPer100g: row.fat_per_100g != null ? Number(row.fat_per_100g) : null,
            carbPer100g: row.carb_per_100g != null ? Number(row.carb_per_100g) : null,
            createdAt: row.created_at
          }))
        }
      });
    } catch (error) {
      next(error);
    }
  });

  // 营养库维护：审核通过 / 修正某条 AI 入库食物
  router.put("/verify/:id", adminOnly, async (req, res, next) => {
    try {
      const id = parseRequiredInteger(Number(req.params.id));
      const name = normalizeNullableText(req.body.name);
      const caloriesPer100g = req.body.caloriesPer100g != null ? numberOrNull(req.body.caloriesPer100g, 0, 1000) : null;
      if (req.body.caloriesPer100g != null && caloriesPer100g == null) {
        throw new ApiError(400, "INVALID_REQUEST", "每百克热量格式不正确");
      }
      const protein = req.body.proteinPer100g != null ? Number(req.body.proteinPer100g) : null;
      const fat = req.body.fatPer100g != null ? Number(req.body.fatPer100g) : null;
      const carb = req.body.carbPer100g != null ? Number(req.body.carbPer100g) : null;
      const [rows] = await pool.execute(
        "SELECT unit, grams_per_unit FROM ingredient_nutrition WHERE id = ? LIMIT 1", [id]
      );
      if (!rows.length) throw new ApiError(404, "NOT_FOUND", "食物不存在");
      const { unit, grams_per_unit: gramsPerUnit } = rows[0];
      const caloriesPerUnit = reviewedCaloriesPerUnit(caloriesPer100g, unit, gramsPerUnit);
      if (caloriesPer100g != null && caloriesPerUnit == null) {
        throw new ApiError(422, "UNIT_CONVERSION_REQUIRED", "该单位缺少重量，无法换算每单位热量");
      }
      const [result] = await pool.execute(
        `UPDATE ingredient_nutrition SET
           name = COALESCE(?, name),
           calories_per_100g = COALESCE(?, calories_per_100g),
           calories_per_unit = COALESCE(?, calories_per_unit),
           protein_per_100g = COALESCE(?, protein_per_100g),
           fat_per_100g = COALESCE(?, fat_per_100g),
           carb_per_100g = COALESCE(?, carb_per_100g),
           source = 'manual',
           verified = 1,
           updated_at = NOW()
         WHERE id = ? AND unit = ? AND grams_per_unit <=> ?`,
        [name, caloriesPer100g, caloriesPerUnit, protein, fat, carb, id, unit, gramsPerUnit]
      );
      if (!result.affectedRows) throw new ApiError(409, "NUTRITION_CHANGED", "食物单位已变化，请刷新后重试");
      invalidateNutritionCache();
      res.json({ ok: true, message: "已审核入库" });
    } catch (error) {
      next(error);
    }
  });

  router.get("/search", async (req, res, next) => {
    try {
      const query = normalizeNullableText(req.query.q) || "";
      const cacheKey = Keys.nutritionSearch(query.toLowerCase());
      const cached = cache.get(cacheKey);
      if (cached) return res.json(cached);

      const like = `%${query}%`;
      const [rows] = await pool.execute(
        `SELECT id, name, calories_per_unit, unit, category,
                calories_per_100g, protein_per_100g, fat_per_100g, carb_per_100g,
                fiber_per_100g, sugar_per_100g, sodium_mg_per_100g, grams_per_unit, source, verified,
                created_at, updated_at
         FROM ingredient_nutrition
         WHERE name LIKE ?
         ORDER BY name ASC
         LIMIT 30`,
        [like]
      );
      const payload = {
        ok: true,
        data: {
          items: rows.map((row) => ({
            id: row.id,
            name: row.name,
            caloriesPerUnit: row.calories_per_unit != null ? Number(row.calories_per_unit) : null,
            unit: row.unit,
            category: row.category,
            // 与 analyze 的换算口径保持一致：老条目没有 per-100g 列时，
            // unit=100g 的 calories_per_unit 就是每 100 克热量。
            // 不推导的话客户端「换食物」选中这类条目会算出 kcal=null。
            caloriesPer100g: resolvePer100Calories(row),
            proteinPer100g: row.protein_per_100g != null ? Number(row.protein_per_100g) : null,
            fatPer100g: row.fat_per_100g != null ? Number(row.fat_per_100g) : null,
            carbPer100g: row.carb_per_100g != null ? Number(row.carb_per_100g) : null,
            fiberPer100g: row.fiber_per_100g != null ? Number(row.fiber_per_100g) : null,
            sugarPer100g: row.sugar_per_100g != null ? Number(row.sugar_per_100g) : null,
            sodiumMgPer100g: row.sodium_mg_per_100g != null ? Number(row.sodium_mg_per_100g) : null,
            gramsPerUnit: row.grams_per_unit != null ? Number(row.grams_per_unit) : null,
            source: row.source,
            verified: !!row.verified,
            createdAt: row.created_at,
            updatedAt: row.updated_at
          }))
        }
      };
      cache.set(cacheKey, payload, TTL.NUTRITION);
      res.json(payload);
    } catch (error) {
      next(error);
    }
  });

  router.get("/", async (req, res, next) => {
    try {
      const name = normalizeNullableText(req.query.name);
      if (!name) throw new ApiError(400, "INVALID_REQUEST", "name 参数无效");
      const [rows] = await pool.execute(
        `SELECT id, name, calories_per_unit, unit, category, created_at, updated_at
         FROM ingredient_nutrition WHERE name = ? LIMIT 1`,
        [name]
      );
      const row = rows[0] || null;
      res.json({
        ok: true,
        data: row
          ? {
              item: {
                id: row.id,
                name: row.name,
                caloriesPerUnit: row.calories_per_unit != null ? Number(row.calories_per_unit) : null,
                unit: row.unit,
                category: row.category,
                createdAt: row.created_at,
                updatedAt: row.updated_at
              }
            }
          : { item: null }
      });
    } catch (error) {
      next(error);
    }
  });

  router.post("/", async (req, res, next) => {
    try {
      const name = normalizeNullableText(req.body.name);
      const unit = normalizeNullableText(req.body.unit);
      const category = normalizeNullableText(req.body.category);
      const caloriesPerUnit = numberOrNull(req.body.caloriesPerUnit);
      if (caloriesPerUnit == null) throw new ApiError(400, "INVALID_REQUEST", "caloriesPerUnit 参数无效");
      if (!name || !unit) throw new ApiError(400, "INVALID_REQUEST", "name 和 unit 必填");

      try {
        // The table is shared across users. Legacy recipe clients may propose a
        // new ingredient, but cannot overwrite an existing global reference or
        // accidentally mark their own estimate as reviewed.
        await pool.execute(
          `INSERT INTO ingredient_nutrition (name, calories_per_unit, unit, category, source, verified, created_at, updated_at)
           VALUES (?, ?, ?, ?, 'manual', 0, NOW(), NOW())`,
          [name, caloriesPerUnit, unit, category]
        );
      } catch (error) {
        if (error.code === "ER_DUP_ENTRY") {
          throw new ApiError(409, "NUTRITION_ALREADY_EXISTS", "该食材已存在，不能直接覆盖公共营养数据");
        }
        throw error;
      }
      invalidateNutritionCache();
      res.json({ ok: true, message: "营养信息已保存" });
    } catch (error) {
      next(error);
    }
  });

  return router;
}

module.exports = {
  createCalorieRouter,
  createNutritionRouter,
  buildCaloriePayload,
  buildAnalyzeDraft,
  // 纯函数导出：供 server/test 直接断言换算口径，不需要连数据库
  scaleNutrition,
  isPer100Unit,
  clampMacroGrams,
  normalizeImageUrl,
  prepareImageForVision,
  sumMacros,
  mapMealRecord,
  // 落盘路径/命名需要被测试覆盖：目录写错会让客户端拿到 404 的 imageUrl，且线上很难发现
  persistMealImage
};
