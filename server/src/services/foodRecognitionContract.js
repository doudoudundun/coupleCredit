"use strict";

const crypto = require("node:crypto");
const MAX_ITEMS = 12;
const MAX_COMPONENTS = 16;
const NUTRIENTS = ["kcalPer100g", "protein", "fat", "carb"];

// Number(null), Number("") and Number(false) are zero, but none is evidence of zero nutrition.
function nullableNumber(value, max = 5000) {
  if (typeof value !== "number" && !(typeof value === "string" && /^\d+(?:\.\d+)?$/.test(value.trim()))) return null;
  const number = Number(value);
  return Number.isFinite(number) && number >= 0 && number <= max ? number : null;
}
function confidence(value, fallback = 0.5) {
  const number = nullableNumber(value, 1);
  return number == null ? fallback : number;
}
function name(value, max = 50) {
  return typeof value === "string" ? value.replace(/[\x00-\x1f\x7f]/g, "").trim().slice(0, max) : "";
}
function nutrition(raw) {
  return Object.fromEntries(NUTRIENTS.map(key => [key, nullableNumber(raw[key], key === "kcalPer100g" ? 1000 : 100)]));
}
function normalizeBox(raw) {
  if (!Array.isArray(raw) || raw.length !== 4 || raw.some(v => typeof v !== "number" || !Number.isFinite(v) || v < 0 || v > 1000)) return null;
  const box = raw.map(v => v / 1000);
  if (box[2] - box[0] < 0.008 || box[3] - box[1] < 0.008 || (box[2] - box[0]) * (box[3] - box[1]) < 0.00015) return null;
  return box.map(v => Number(v.toFixed(5)));
}
// These ingredients cannot be established by a customary recipe alone. A visible garnish is allowed.
const HIDDEN_SEASONING = /油$|糖$|盐$|酱油|生抽|老抽|料酒|味精|鸡精|淀粉|胡椒粉|^蒜(?:末|蓉|瓣|头)?$/;
function textConfirmsIngredient(label, text) {
  const description = String(text || ""), index = description.indexOf(label);
  return index >= 0 && !/(?:不|无|没|去掉|避免)[^，,。;；]{0,10}$/.test(description.slice(Math.max(0, index - 14), index));
}
function normalizeComponents(raw, options = {}) {
  if (!Array.isArray(raw)) return [];
  const seen = new Set();
  return raw.slice(0, MAX_COMPONENTS).flatMap(component => {
    if (!component || typeof component !== "object") return [];
    const label = name(component.name);
    if (!label || seen.has(label)) return [];
    const basis = component.basis === "visible" ? "visible" : "inferred";
    if (basis === "inferred" && HIDDEN_SEASONING.test(label) && !textConfirmsIngredient(label, options.text)) return [];
    // An opaque wrapper is not evidence of its filling. Explicit user descriptions remain usable.
    if (basis === "inferred" && /包子|小笼包|煎包|蒸包|肉包|菜包|豆沙包|奶黄包|叉烧包|饺|馄饨|烧卖|烧麦|粽|馅饼|春卷/.test(options.parentName || "") && !textConfirmsIngredient(label, options.text)) return [];
    seen.add(label);
    const grams = nullableNumber(component.grams);
    return [{ name: label, grams: grams > 0 ? Math.max(0.1, Math.round(grams * 10) / 10) : null,
      confidence: confidence(component.confidence, basis === "visible" ? 0.5 : 0.3), basis, ...nutrition(component) }];
  });
}
function boxIou(a, b) {
  if (!a || !b) return 0;
  const intersection = Math.max(0, Math.min(a[2], b[2]) - Math.max(a[0], b[0])) * Math.max(0, Math.min(a[3], b[3]) - Math.max(a[1], b[1]));
  const union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - intersection;
  return union > 0 ? intersection / union : 0;
}
function deduplicateItems(items) {
  const kept = [], metadata = { duplicateItemsRemoved: 0, ambiguousOverlaps: 0 };
  for (const item of items) {
    const overlap = kept.find(previous => previous.name === item.name && boxIou(previous.box, item.box) >= 0.92);
    if (overlap) {
      const similarWeight = Math.min(overlap.grams, item.grams) / Math.max(overlap.grams, item.grams) >= 0.8;
      const sameCount = overlap.count == null || item.count == null || overlap.count === item.count;
      if (similarWeight && sameCount) { metadata.duplicateItemsRemoved++; continue; }
      metadata.ambiguousOverlaps++;
    }
    kept.push(item);
  }
  return { items: kept, metadata };
}
function normalizePortion(raw, grams, hasGrams, source) {
  const value = raw && typeof raw === "object" ? raw : {};
  const range = Array.isArray(value.rangeGrams) && value.rangeGrams.length === 2
    ? value.rangeGrams.map(v => nullableNumber(v)) : null;
  const rangeGrams = range && range.every(v => v > 0) && range[0] <= grams && range[1] >= grams ? range : null;
  return { basis: "cooked_edible_weight", confidence: confidence(value.confidence, hasGrams ? 0.5 : 0.2),
    rangeGrams, source: hasGrams ? (source === "text" ? "text_description" : "visual_estimate") : "default_estimate",
    notes: name(value.notes, 240) || (hasGrams ? null : "未能可靠估计份量，暂用100克，需用户确认") };
}
function normalizeItems(rawItems, options = {}) {
  if (!Array.isArray(rawItems)) return [];
  const items = rawItems.slice(0, MAX_ITEMS).flatMap(raw => {
    if (!raw || typeof raw !== "object") return [];
    const label = name(raw.name);
    if (!label) return [];
    const estimate = nullableNumber(raw.grams);
    const hasGrams = estimate > 0;
    const grams = hasGrams ? Math.max(1, Math.round(estimate)) : 100;
    const count = nullableNumber(raw.count, 50);
    const components = normalizeComponents(raw.components, { ...options, parentName: label });
    const mass = components.reduce((sum, part) => sum + (part.grams || 0), 0);
    const complete = raw.componentCoverage === "complete" && components.length > 0 && components.length === raw.components.length &&
      components.every(part => part.grams > 0 && part.basis === "visible") && mass >= grams - Math.min(1, grams * 0.01) && mass <= grams * 1.2;
    return [{ itemId: crypto.randomBytes(8).toString("hex"), name: label, grams,
      count: count > 0 ? count : null, unit: name(raw.unit, 10) || null,
      confidence: confidence(raw.confidence), ...nutrition(raw),
      box: options.withBoxes ? normalizeBox(raw.box) : null, components,
      componentCoverage: complete ? "complete" : "partial",
      portion: normalizePortion(raw.portion, grams, hasGrams, options.source) }];
  });
  const result = options.withBoxes && options.deduplicate !== false ? deduplicateItems(items) : { items, metadata: { duplicateItemsRemoved: 0, ambiguousOverlaps: 0 } };
  Object.defineProperty(result.items, "normalizationMeta", { value: result.metadata, enumerable: false });
  return result.items;
}

// Baseline prompts from the original local recognizer. Keep these literal:
// the legacy image mode is the safe default until a candidate beats it.
const LEGACY_SYSTEM_PROMPT = [
  "识别餐食照片或文字描述里的每种食物，只输出JSON：",
  '{"items":[{"name":"中文名","count":数量,"unit":"个/碗/份","grams":估计总克数,"confidence":0-1,"kcalPer100g":每100克热量}]}',
  "规则：kcalPer100g 必填（每样食物都给）；protein/fat/carb(每100克克数)仅加工菜/混合菜等难以估算的食物才加，天然食材不用。",
  "可数食物给count+unit；混合菜给count=1,unit=\"份\"；合并同类；无食物输出{\"items\":[]}"
].join("\n");
const LEGACY_IMAGE_SYSTEM_PROMPT = LEGACY_SYSTEM_PROMPT + "\n" + [
  "图片中的每一项还必须给 box:[x0,y0,x1,y1]，框住该项全部可见食物；同类合并时给一个总框。",
  "box 是已转正图片的归一化整数坐标，左上角为[0,0]，右下角为[1000,1000]，不是像素值。",
  "框应尽量紧贴食物本身，不要框整张照片；无法可靠定位时 box 填 null，不要猜。"
].join("\n");

const SYSTEM_PROMPT = [
  "你是谨慎的餐食观察员。仅输出单行紧凑JSON，不要缩进、Markdown、思考过程或解释。每个对象中的键只能出现一次，尤其不要重复box；portion.notes只写一个短语。",
  '{"items":[{"name":"有直接证据的保守中文名","box":[x0,y0,x1,y1]或null,"grams":熟食可食总克重或null,"count":数量或null,"unit":"个/碗/份或null","confidence":0到1,"kcalPer100g":数值或null,"protein":数值或null,"fat":数值或null,"carb":数值或null,"components":[{"name":"可辨认的可见食材","grams":熟食可食克重或null,"confidence":0到1,"basis":"visible或inferred","kcalPer100g":数值或null,"protein":数值或null,"fat":数值或null,"carb":数值或null}],"componentCoverage":"partial或complete","portion":{"confidence":0到1,"rangeGrams":[最小克重,最大克重]或null,"notes":"份量不确定性的简短原因"}}]}',
  "先识别独立菜品/主食/饮料为顶层item，最多12项。components仅列能直接指认的食材，最多16个；看不清可以少列或为空，不要为了细分凑食材、名称或克重。",
  "食材只放在所属菜的components，不要同时列为顶层item；米饭与单独盛放的菜可以各列一项。单一食物components可空。",
  "具体名称必须有直接可见特征支持，不要用熟悉的菜名反推食材。只有看见米粒才说饭，看见长条面才说面；主食被遮挡时用‘配菜碗（主食不明）’等泛称，不默认米饭。",
  "肉类无法从可见纹理可靠区分时用‘肉排/肉片/肉丁’，不要强定鸡、鸭、猪、牛或部位；细小色块无法分辨是不是肉则省略，不猜肉丁。棕色表面不能证明照烧等具体做法。",
  "visible=实际看得清；inferred只用于有可见线索但具体种类不确定的观察，或用户明确说明的食材，不代表按食谱猜测。不能因常用配方添加蒜、糖、油、盐、酱油、淀粉等隐形配料。可见液体只称‘汤汁/酱汁’，不要猜配方。",
  "闭合的包子、饺子、馄饨、粽子、馅饼等，内部不可见就不列馅料，即使inferred也不能猜肉馅或馅料克数；只有切口清楚露馅或用户明确说明才可列。整件食物可以保留整菜估算，components可空。",
  "grams一律估计当前照片里熟食可食部分的克重，排除骨头、盘碗、包装，不混入生重。components克重是父菜的部分，绝不重复累加。看不出份量时grams=null并说明原因；单张图片无尺寸参照要降低portion.confidence。",
  "componentCoverage默认partial：只要看不全、仍有未知成分或推断成分就用partial；只有可辨认食材覆盖整道菜且子项克重之和接近父菜时用complete。",
  "kcalPer100g为每100克熟食的kcal，protein/fat/carb为每100克熟食的克数，不是整份。勿将干米、干面或生肉数值套给熟食。无法可靠估计填null，未知不能填0；不必凑齐营养。",
  "输出前核对反证：是否真的看见所说的主食/肉种/馅料？是否把一项重复列出或把菜名当证据？删去无直接证据的具体断言，允许泛称和不确定，不因常见菜名提高confidence。只有文字描述时box=null。",
  '可数食物给count/unit，混合菜count=1,unit="份"；不同菜不合并。没有食物输出{"items":[]}。'
].join("\n");
const COARSE_SYSTEM_PROMPT = [
  "精细识别未完成。现在只做一次简短、保守的整菜观察，不拆食材、不推测隐藏配料。仅输出单行紧凑JSON，每个键只出现一次。",
  '{"items":[{"name":"保守菜品名","box":[x0,y0,x1,y1]或null,"grams":估计熟食可食克重或null,"confidence":0到1,"kcalPer100g":整菜每100克熟食热量或null}]}',
  "最多12个独立菜品，同一道菜不要重复列。名称不确定用肉排/配菜碗等泛称，不猜具体肉种；看不见米粒或面条就不猜主食，闭合食物不猜馅。",
  "box以当前图片为准，是0..1000归一化坐标，框住整道菜全部可见食物；无法定位填null。grams未知填null；热量未知填null，不填0代替未知。",
  '不返回components、protein、fat、carb、portion或其它字段。无食物输出{"items":[]}。'
].join("\n");
const COMPACT_IMAGE_SYSTEM_PROMPT = [
  "先看完整画面，按独立餐盘/碗逐一盘点，包括边角小碗、汤和配菜，不能只返回最大主菜。仅输出单行紧凑JSON，每个键只出现一次。",
  '{"items":[{"name":"保守中文名","box":[x0,y0,x1,y1]或null,"grams":熟食可食总克重或null,"count":数量或null,"unit":"个/碗/份或null","kcalPer100g":数值或null,"protein":数值或null,"fat":数值或null,"carb":数值或null,"components":[{"name":"可见主要食材","grams":熟食可食克重或null,"basis":"visible或inferred"}],"componentCoverage":"partial或complete"}]}',
  "最多12个独立菜品，每菜最多16种可见主要食材；食材只列在所属菜的components，不与顶层重复。可以少列或为空，不凑隐藏调料，不按食谱猜配方。闭合包饺等不猜内部馅料。",
  "饭/面或肉种看不清时用配菜碗/肉片/肉排等泛称。box是当前图0..1000归一化坐标，包含整道菜全部可见食物；不能定位填null。",
  "grams均为熟食可食重量，排除盘碗骨头。子项是父菜的一部分，克重不重复累加；只有全部可见主要成分覆盖父菜且子总重接近父重时complete，其他partial。",
  "顶层营养可给整菜的每100克熟食估计：kcalPer100g单位kcal，protein/fat/carb单位克。无法可靠估计填null，未知不是0；每个components仅给name/grams/basis，不估其营养。不要求portion或长注释。",
  '无食物输出{"items":[]}。'
].join("\n");
// Balanced keeps the measured compact first pass literal; only its optional
// observation and post-processing differ.
const BALANCED_IMAGE_SYSTEM_PROMPT = COMPACT_IMAGE_SYSTEM_PROMPT;
const IMAGE_SYSTEM_PROMPT = SYSTEM_PROMPT + "\n" + [
  "严格给JSON schema中的每项box:[x0,y0,x1,y1]：框住整道菜的全部可见食物和配料，不要只框中间肉排而漏掉周围/下层可见的主食；components不需要框。",
  "box以当前输入的已转正图片为准，归一化整数0..1000，左上[0,0]右下[1000,1000]，不是像素值。",
  "紧贴食物本体，不要整盘或整张图；无法可靠区分位置则box=null，别猜。"
].join("\n");
function detailPrompt(item) {
  return SYSTEM_PROMPT + "\n" + [
    `这张局部图仅用于细化已知菜品${JSON.stringify(item.name)}。只返回这一项，name必须原样保留，grams固定为${item.grams}克。`,
    "复核此菜内部可见的食材并给components，不识别新菜、不改父菜份量、不返回box。隐藏或无法辨认的配料不要添加。",
    `已有观察（可能不完整，仅供核对）：${JSON.stringify(item.components || [])}`
  ].join("\n");
}
module.exports = { MAX_ITEMS, MAX_COMPONENTS, NUTRIENTS, nullableNumber, confidence, normalizeItems, normalizeComponents, normalizeBox, boxIou, deduplicateItems, SYSTEM_PROMPT, IMAGE_SYSTEM_PROMPT, LEGACY_SYSTEM_PROMPT, LEGACY_IMAGE_SYSTEM_PROMPT, COARSE_SYSTEM_PROMPT, COMPACT_IMAGE_SYSTEM_PROMPT, BALANCED_IMAGE_SYSTEM_PROMPT, detailPrompt };
