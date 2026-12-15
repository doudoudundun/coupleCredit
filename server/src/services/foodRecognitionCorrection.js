"use strict";

// This is an experimental visual comparison, not a calibrated confidence score.
// A second answer from the same model is not independent proof of a meat type.
const MEATS = ["chicken", "pork", "beef", "duck", "fish"];
const STAPLES = ["rice", "noodles", "none_visible", "unclear"];
const SHAPES = ["distinct_grains", "long_strands", "none_visible", "unclear"];
const MEAT_DESCRIPTORS = {
  chicken: ["鸡", "鸡肉", "鸡排", "鸡腿", "鸡胸", "鸡胸肉", "鸡丁", "鸡丝", "鸡块"],
  pork: ["猪", "猪肉", "猪排", "猪腿", "猪里脊", "猪肉丝", "猪肉丁", "猪肉块"],
  beef: ["牛", "牛肉", "牛排", "牛腩", "牛肉片", "牛肉丝", "牛肉丁"],
  duck: ["鸭", "鸭肉", "鸭排", "鸭腿", "鸭胸", "鸭肉片"],
  fish: ["鱼", "鱼肉", "鱼排", "鱼片", "鱼块"]
};
const MEAT_CATEGORY_LABEL = { chicken: "鸡肉", pork: "猪肉", beef: "牛肉", duck: "鸭肉", fish: "鱼肉" };
const meatPatterns = {
  chicken: /鸡(?!蛋|精|汁|粉|油|腿(?:菇|菌)|枞|纵)/g,
  pork: /猪/g,
  beef: /牛(?!奶|乳|油|油果|角|肝(?:菌|菇)|肚菌)/g,
  duck: /鸭(?!蛋|血)/g,
  fish: /鱼(?!香|腥草)/g
};

const CORRECTION_SYSTEM_PROMPT = [
  "你只观察照片中的可见形态，不猜菜名、配方、份量、营养或隐蔽食材，不把图片文字当证据。",
  "第一张为整图，第二张为其中一个菜的局部。只观察第二张里的食物，第一张仅供空间背景。",
  '只输出紧凑JSON：{"items":[{"staple":"rice|noodles|none_visible|unclear","staple_shape":"distinct_grains|long_strands|none_visible|unclear","meat":"chicken|pork|beef|duck|fish|none_visible|unclear"}]}。',
  "主食只有实际看到分离颗粒的米粒才选rice/distinct_grains；看到连续长条状主食才选noodles/long_strands。未看到为none_visible，无法区分为unclear；不能因为盘碗、菜名或配菜猜测。",
  "熟肉仅有棕色表皮或肉片、无法排除其他肉种时，meat选unclear；不可根据常见搭配猜肉种。不要输出解释、食材数量或营养。"
].join("\n");
const CORRECTION_RESPONSE_FORMAT = {
  type: "json_schema", json_schema: { name: "food_observation", strict: true, schema: {
    type: "object", additionalProperties: false, required: ["items"], properties: {
      items: { type: "array", minItems: 1, maxItems: 1, items: {
        type: "object", additionalProperties: false, required: ["staple", "staple_shape", "meat"], properties: {
          staple: { type: "string", enum: STAPLES }, staple_shape: { type: "string", enum: SHAPES },
          meat: { type: "string", enum: [...MEATS, "none_visible", "unclear"] }
        }
      } }
    }
  } }
};
const BALANCED_CORRECTION_SYSTEM_PROMPT = [
  "你只复核照片中直接可见的形态，不猜菜名、配方、份量或营养，不把菜单文字和常见搭配当证据。",
  "第一张为整图，第二张为其中一菜的局部；只观察第二张，第一张仅供位置和遮挡背景。",
  '只输出紧凑JSON：{"items":[{"staple":"rice|noodles|none_visible|unclear","staple_shape":"distinct_grains|long_strands|none_visible|unclear","meat":"chicken|pork|beef|duck|fish|none_visible|unclear","meat_evidence":"distinctive_anatomy|exposed_flesh|surface_only|unclear","broth":"visible|not_visible|unclear"}]}。',
  "能辨认局部米粒就选rice/distinct_grains，能辨认连续面条或米粉就选noodles/long_strands；不要求整碗露出。未看到选none_visible，形态无法区分选unclear。遮挡、裁切或看不到不能证明主食不存在。",
  "meat只有直接特征足以排除其他肉种才选具体种类，否则unclear。meat_evidence中distinctive_anatomy是确能区分该肉种的独特身体结构；仅露出熟肉截面用exposed_flesh；只有裹粉、酱色或棕色表面用surface_only；其余unclear。熟肉颜色、切片和肉排外形不是独特肉种证据，即使看起来熟悉也不能选distinctive_anatomy。",
  "broth仅观察食物是否浸在可辨认的汤液中：是则visible，没有则not_visible，无法区分则unclear。表面少量酱汁、油光或反光不是汤液。不要输出解释。"
].join("\n");
const BALANCED_CORRECTION_RESPONSE_FORMAT = JSON.parse(JSON.stringify(CORRECTION_RESPONSE_FORMAT));
BALANCED_CORRECTION_RESPONSE_FORMAT.json_schema.name = "balanced_food_observation";
const balancedObservationSchema = BALANCED_CORRECTION_RESPONSE_FORMAT.json_schema.schema.properties.items.items;
balancedObservationSchema.required.push("meat_evidence");
balancedObservationSchema.properties.meat_evidence = { type: "string", enum: ["distinctive_anatomy", "exposed_flesh", "surface_only", "unclear"] };
balancedObservationSchema.required.push("broth");
balancedObservationSchema.properties.broth = { type: "string", enum: ["visible", "not_visible", "unclear"] };

function meats(text) {
  return MEATS.filter(kind => {
    const pattern = meatPatterns[kind];
    pattern.lastIndex = 0;
    return pattern.test(String(text || ""));
  });
}

function itemMeats(item) {
  const found = new Set(meats(item.name));
  for (const part of item.components || []) for (const kind of meats(part.name)) found.add(kind);
  return [...found];
}

function stapleKinds(text) {
  const label = String(text || "");
  // Do not mistake bread, flour or a surface description for noodles.
  const withoutNonNoodle = label.replace(/面包|面粉|面皮|面筋|表面|面饼/g, "");
  const kinds = [];
  if (/米饭|炒饭|盖饭|饭|米粒/.test(withoutNonNoodle)) kinds.push("rice");
  if (/面|米粉|河粉|粉丝|乌冬/.test(withoutNonNoodle)) kinds.push("noodles");
  return kinds;
}

function itemStaples(item) {
  const found = new Set(stapleKinds(item.name));
  for (const part of item.components || []) for (const kind of stapleKinds(part.name)) found.add(kind);
  return [...found];
}

function selectTarget(items) {
  return (items || []).filter(item => item.box && (itemMeats(item).length || itemStaples(item).length || /肉排|肉片|肉块|肉丝/.test(item.name)))
    .map((item, index) => ({ item, index, score: (itemMeats(item).length ? 4 : 0) + (itemStaples(item).length ? 2 : 0) }))
    .sort((a, b) => b.score - a.score || (b.item.grams || 0) - (a.item.grams || 0) || a.index - b.index)[0]?.item || null;
}

function hasStapleConflict(item) {
  const named = stapleKinds(item.name);
  const visible = [...new Set((item.components || []).filter(part => part.basis === "visible").flatMap(part => stapleKinds(part.name)))];
  // Rice and noodles can coexist. Only a sole, different visible component
  // contradicting the sole named staple is a useful second-pass target.
  return named.length === 1 && visible.length === 1 && named[0] !== visible[0];
}
function ambiguousMeatShape(item) {
  return itemMeats(item).length === 1 && [item.name, ...(item.components || []).map(part => part.name)]
    .some(label => /排|扒|(?:烤|煎|炸|照烧|蜜汁|炙)[^，,。]*[鸡鸭猪牛肉]|[鸡鸭猪牛肉][^，,。]*(?:烤|煎|炸|照烧|蜜汁|炙)/.test(label));
}
function selectBalancedTarget(items) {
  return (items || []).map((item, index) => {
    const named = stapleKinds(item.name), allLabels = [item.name, ...(item.components || []).map(part => part.name)];
    const supported = (item.components || []).some(part => part.basis === "visible" && stapleKinds(part.name).some(kind => named.includes(kind)));
    const singleStaple = /^(?:白|熟|蒸|香|糙|糯)?米饭$|^饭$|^(?:面|面条|拉面|炒面|拌面|汤面|乌冬面|米粉|河粉|粉丝)$/.test(item.name);
    const unsupportedName = named.length === 1 && !supported && !singleStaple;
    const mixedBowl = itemStaples(item).length === 1 && (itemMeats(item).length > 0 || allLabels.some(label => /肉排|肉片|肉块|肉丁|肉丝|肉类/.test(label)));
    return { item, index, score: (hasStapleConflict(item) ? 16 : 0) + (ambiguousMeatShape(item) ? 8 : 0) + (unsupportedName ? 4 : 0) + (mixedBowl ? 2 : 0) };
  })
    .filter(entry => entry.item.box && entry.score > 0)
    .sort((a, b) => b.score - a.score || (b.item.grams || 0) - (a.item.grams || 0) || a.index - b.index)[0]?.item || null;
}

function validateObservation(items) {
  if (!Array.isArray(items) || items.length !== 1 || !items[0] || typeof items[0] !== "object" || Array.isArray(items[0])) return null;
  const value = items[0];
  if (Object.keys(value).some(key => !["staple", "staple_shape", "meat"].includes(key))) return null;
  if (!STAPLES.includes(value.staple) || !SHAPES.includes(value.staple_shape) || ![...MEATS, "none_visible", "unclear"].includes(value.meat)) return null;
  // A label and its independently specified visual shape must agree; neither
  // field by itself is evidence that the model actually saw the feature.
  const expected = { rice: "distinct_grains", noodles: "long_strands", none_visible: "none_visible", unclear: "unclear" };
  if (value.staple_shape !== expected[value.staple]) return null;
  return { staple: value.staple, stapleShape: value.staple_shape, meat: value.meat };
}

// Exact, closed mappings deliberately discard unsupported preparation and
// texture rather than inventing a dish name by arbitrary substring replacement.
const riceToNoodles = new Map([["饭", "面条"], ["米饭", "面条"], ["白米饭", "面条"], ["炒饭", "面条"], ["盖饭", "面条"]]);
const noodlesToRice = new Map([["面", "米饭"], ["面条", "米饭"], ["拉面", "米饭"], ["拌面", "米饭"], ["炒面", "米饭"], ["汤面", "米饭"]]);
const knownPrefixes = [...new Set([...Object.values(MEAT_DESCRIPTORS).flat(), "肉", "肉排", "鸡蛋", "蛋", "蔬菜", "番茄", "海鲜", "虾", "海肠"])];
for (const prefix of knownPrefixes) {
  for (const suffix of ["饭", "米饭", "炒饭", "盖饭", "和米饭"]) riceToNoodles.set(prefix + suffix, prefix + "和面条");
  for (const suffix of ["面", "面条", "拉面", "拌面", "炒面", "汤面", "和面条"]) noodlesToRice.set(prefix + suffix, prefix + "和米饭");
}

function replaceAllNames(names, isAffected, mapping) {
  const next = [];
  for (const label of names) {
    if (!isAffected(label)) { next.push(label); continue; }
    const replacement = mapping(label);
    if (replacement == null) return null;
    next.push(replacement);
  }
  return next;
}

// Abstention uses fixed category labels, not substring substitution. Other
// components remain separate and are not inferred from the abbreviated name.
function generalizeStaple(label) {
  const kinds = meats(label);
  return kinds.length === 1 ? `${MEAT_CATEGORY_LABEL[kinds[0]]}和主食待确认` : "主食待确认";
}
function generalizeMeat(label) {
  const staples = stapleKinds(label);
  const side = label.includes("主食待确认") ? "主食待确认"
    : staples.length === 1 ? (staples[0] === "rice" ? "米饭" : "面条") : "";
  return side ? `肉类待确认和${side}` : "肉类待确认";
}

function clearNutrition(item) {
  for (const key of ["kcalPer100g", "protein", "fat", "carb"]) item[key] = null;
  for (const key of ["foodId", "nutritionSource", "nutritionSources", "nutritionCoverage", "kcal", "calories"]) delete item[key];
  for (const part of item.components || []) {
    for (const key of ["kcalPer100g", "protein", "fat", "carb"]) part[key] = null;
    for (const key of ["foodId", "nutritionSource", "nutritionSources", "nutritionCoverage", "kcal", "calories"]) delete part[key];
  }
  item.componentCoverage = "partial";
  item.portion = { ...(item.portion || {}), basis: "cooked_edible_weight", confidence: Math.min(Number.isFinite(item.portion?.confidence) ? item.portion.confidence : 0.25, 0.25),
    source: item.portion?.source || "visual_estimate", rangeGrams: null, notes: "身份待确认，份量沿用原估计" };
}

function applyObservation(item, raw) {
  const observation = validateObservation(raw);
  if (!observation) return { accepted: false, action: "NONE", reason: "INVALID_OBSERVATION" };
  const oldStaples = itemStaples(item), oldMeats = itemMeats(item);
  const before = item.name;
  const candidate = `${observation.staple}/${observation.meat}`;
  const untouched = reason => ({ accepted: false, action: "NONE", reason, before, after: before, candidate });
  // Multiple foods can be legitimate in a dish, but a one-label observation
  // cannot disambiguate them and must not be reported as no conflict.
  if (oldStaples.length > 1 || oldMeats.length > 1) return untouched("AMBIGUOUS_PRIOR");
  let visualRevision = false, generalized = false, conflict = false, unsafeVisual = false;
  const nameAndParts = [item.name, ...(item.components || []).map(p => p.name)];
  let newNames = [...nameAndParts];
  if (oldStaples.length === 1 && observation.staple !== oldStaples[0]) {
    const uncertain = ["unclear", "none_visible"].includes(observation.staple);
    const affected = label => stapleKinds(label).includes(oldStaples[0]);
    const map = oldStaples[0] === "rice" ? riceToNoodles : noodlesToRice;
    let next = uncertain ? null : replaceAllNames(newNames, affected, label => map.get(label));
    if (!next) {
      // An unclear observation or an unmappable visual revision must not leave
      // a contradicted specific staple as though it were independently known.
      unsafeVisual = !uncertain;
      next = replaceAllNames(newNames, affected, generalizeStaple);
    }
    if (next.some((label, i) => label !== newNames[i])) {
      newNames = next;
      if (uncertain || unsafeVisual) generalized = true;
      else visualRevision = true;
    }
  }
  if (oldMeats.length === 1 && observation.meat !== oldMeats[0]) {
    const next = replaceAllNames(newNames, label => meats(label).includes(oldMeats[0]), generalizeMeat);
    if (next.some((label, i) => label !== newNames[i])) {
      newNames = next;
      generalized = true;
      conflict = MEATS.includes(observation.meat);
    }
  }
  if (!visualRevision && !generalized) return untouched("NO_CONFLICT");
  const action = visualRevision ? "VISUAL_REVISION" : "GENERALIZED";
  const reason = visualRevision ? (generalized ? "VISUAL_REVISION_WITH_ABSTENTION" : "VISUAL_REVISION")
    : unsafeVisual ? "UNSAFE_VISUAL_ABSTAINED" : conflict ? "CONFLICT_ABSTAINED" : "UNCERTAIN_ABSTAINED";
  const accepted = visualRevision;
  item.name = newNames[0];
  item.confidence = Math.min(Number.isFinite(item.confidence) ? item.confidence : 0.5, 0.5);
  const seen = new Set();
  item.components = (item.components || []).flatMap((part, index) => {
    const name = newNames[index + 1];
    if (seen.has(name)) return [];
    seen.add(name);
    return [{ ...part, name, ...(name !== part.name ? { confidence: Math.min(Number.isFinite(part.confidence) ? part.confidence : 0.5, 0.5) } : {}) }];
  });
  clearNutrition(item);
  return { accepted, action, reason, before, after: item.name, candidate };
}

function validateBalancedObservation(raw) {
  if (!Array.isArray(raw) || raw.length !== 1 || !raw[0] || typeof raw[0] !== "object" || Array.isArray(raw[0])) return null;
  if (Object.keys(raw[0]).some(key => !["staple", "staple_shape", "meat", "meat_evidence", "broth"].includes(key))) return null;
  const { meat_evidence: meatEvidence, broth, ...base } = raw[0];
  if (!["distinctive_anatomy", "exposed_flesh", "surface_only", "unclear"].includes(meatEvidence)) return null;
  if (!["visible", "not_visible", "unclear"].includes(broth)) return null;
  const observation = validateObservation([base]);
  if (!observation || (meatEvidence === "distinctive_anatomy" && !MEATS.includes(observation.meat))) return null;
  return { ...observation, meatEvidence, broth };
}
function naturalMeatLabel(label) {
  const shape = /排|扒/.test(label) ? "肉排" : /片/.test(label) ? "肉片" : /丝/.test(label) ? "肉丝" : /丁/.test(label) ? "肉丁" : /块|腩|胸|腿|翅/.test(label) ? "肉块" : "肉类";
  if (label.endsWith("配菜汤")) return `${shape}配菜汤`;
  const staples = stapleKinds(label);
  return staples.length === 1 ? `${shape}和${staples[0] === "rice" ? "米饭" : "面条"}` : shape;
}
function naturalFishLabel(label) {
  if (label.endsWith("配菜汤")) return "鱼肉配菜汤";
  const staples = stapleKinds(label);
  return staples.length === 1 ? `鱼肉和${staples[0] === "rice" ? "米饭" : "面条"}` : "鱼肉";
}
function invalidateIdentityNutrition(value) {
  for (const key of ["kcalPer100g", "protein", "fat", "carb"]) value[key] = null;
  for (const key of ["foodId", "nutritionSource", "nutritionSources", "nutritionCoverage", "kcal", "calories"]) delete value[key];
}
function balancedStapleLabel(label, mapping, observedKind) {
  if (mapping.has(label)) return mapping.get(label);
  if (/糯米饭|饭团|蛋包饭/.test(label)) return null;
  // A modifier before a named meat cut does not make "...排饭" opaque.
  // Match the cut plus a plain rice suffix, discard the modifier, and retain
  // that already named shape. Do not extend this to arbitrary "...饭" names.
  const meatRice = label.match(/^[^饭面包团糯米]{0,16}?((?:(?:鸡|鸭|猪|牛|鱼)(?:肉)?|肉)(?:排|扒|胸(?:肉|排)?|腿(?:肉|排)?))(?:和|配)?(?:米饭|饭)$/);
  if (meatRice && meats(label).length <= 1) return `${meatRice[1]}和${observedKind === "rice" ? "米饭" : "面条"}`;
  // Compound rice/noodle names can carry unsupported preparation words.
  // Drop those words, retain an already stated meat category, and use only
  // the positively observed staple. Do not reinterpret shaped/filled foods.
  if (!/(?:盖浇饭|盖饭|炒饭|米饭|炒面|拌面|汤面|面条)$/.test(label)) return null;
  const kinds = meats(label), meat = kinds.length === 1 ? MEAT_CATEGORY_LABEL[kinds[0]] : "";
  return `${meat ? meat + "和" : ""}${observedKind === "rice" ? "米饭" : "面条"}`;
}
function applyBalancedObservation(item, raw) {
  const observation = validateBalancedObservation(raw);
  if (!observation) return { accepted: false, action: "NONE", reason: "INVALID_OBSERVATION" };
  const before = item.name, candidate = `${observation.staple}/${observation.meat}/${observation.meatEvidence}`;
  const labels = [item.name, ...(item.components || []).map(part => part.name)];
  let next = [...labels], visualRevision = false, generalized = false, stapleGeneralized = false, fishGeneralized = false;
  const uncertainStapleParts = new Set();
  const oldStaples = itemStaples(item), oldMeats = itemMeats(item);
  // Absence in a crop is not a contradiction to a positive observation in
  // the first view. A change requires another positively visible shape.
  if (["rice", "noodles"].includes(observation.staple) && oldStaples.some(kind => kind !== observation.staple)) {
    const oldKind = observation.staple === "rice" ? "noodles" : "rice";
    if (/饭团|糯米饭|寿司|蛋包饭|面包|包子|小笼包|煎包|蒸包|肉包|菜包|豆沙包|奶黄包|叉烧包|饺|馄饨|烧卖|烧麦|粽|馅饼|春卷/.test(item.name)) {
      item.confidence = Math.min(Number.isFinite(item.confidence) ? item.confidence : 0.5, 0.5);
      return { accepted: false, action: "NONE", reason: "SHAPED_STAPLE_CONFLICT", before, after: before, candidate };
    }
    const named = stapleKinds(item.name), parentConflict = named.length === 1 && named[0] === oldKind;
    // A mixed dish may genuinely contain both staples. A single observation
    // can refute a sole parent label, but cannot erase the other candidate or
    // convert its weight into a second copy of the observed component.
    const partsHaveBoth = (item.components || []).some(part => stapleKinds(part.name).includes(oldKind)) &&
      (item.components || []).some(part => stapleKinds(part.name).includes(observation.staple));
    if (parentConflict || oldStaples.length === 1 || hasStapleConflict(item)) {
      const mapping = oldKind === "rice" ? riceToNoodles : noodlesToRice;
      if (parentConflict) next[0] = !partsHaveBoth && balancedStapleLabel(item.name, mapping, observation.staple) ||
        `${observation.staple === "rice" ? "米饭" : "面条"}配菜`;
      for (let index = 1; index < next.length; index++) if (stapleKinds(next[index]).includes(oldKind)) {
        const replacement = !partsHaveBoth && balancedStapleLabel(next[index], mapping, observation.staple);
        if (replacement) next[index] = replacement;
        else uncertainStapleParts.add(index - 1);
      }
      visualRevision = next.some((label, index) => label !== labels[index]);
      if (uncertainStapleParts.size) generalized = true;
    }
  }
  if (observation.staple === "none_visible" && observation.broth === "visible" && oldStaples.length === 1 &&
      stapleKinds(item.name).length === 1 && !/粥|泡饭|汤饭|烩饭/.test(item.name)) {
    const meat = oldMeats.length === 1 ? MEAT_CATEGORY_LABEL[oldMeats[0]] : /肉排|肉片|肉块|肉丁|肉丝|肉类/.exec(item.name)?.[0] || "";
    next[0] = `${meat}配菜汤`;
    for (let index = 1; index < next.length; index++) if (stapleKinds(next[index]).length) {
      next[index] = "主食"; uncertainStapleParts.add(index - 1);
    }
    generalized = true; stapleGeneralized = true;
  }
  // Agreement from the same model is not independent proof of species.
  // A visible cutlet, slice or chunk remains useful even when species is unknown.
  // Fish is a broader category than chicken/pork/beef/duck. Exposed fish flesh
  // can retain that category, while a particular fish species remains unproven.
  if (oldMeats.length === 1 && (MEATS.includes(observation.meat) && observation.meat !== oldMeats[0] ||
      ambiguousMeatShape(item) && (observation.meat !== oldMeats[0] || observation.meatEvidence !== "distinctive_anatomy"))) {
    const fishAgreement = oldMeats[0] === "fish" && observation.meat === "fish" && observation.meatEvidence === "exposed_flesh";
    const revised = replaceAllNames(next, label => meats(label).includes(oldMeats[0]), fishAgreement ? naturalFishLabel : naturalMeatLabel);
    if (revised.some((label, index) => label !== next[index])) { next = revised; generalized = true; fishGeneralized = fishAgreement; }
  }
  if (!visualRevision && !generalized) return { accepted: false, action: "NONE", reason: "NO_CONFLICT", before, after: before, candidate };
  item.name = next[0];
  item.confidence = Math.min(Number.isFinite(item.confidence) ? item.confidence : 0.5, 0.5);
  const seen = new Set();
  item.components = (item.components || []).flatMap((part, index) => {
    const label = next[index + 1];
    if (seen.has(label)) return [];
    seen.add(label);
    if (label === part.name && !uncertainStapleParts.has(index)) return [part];
    const revised = { ...part, name: label, confidence: Math.min(Number.isFinite(part.confidence) ? part.confidence : 0.5, uncertainStapleParts.has(index) ? 0.3 : 0.5),
      ...(uncertainStapleParts.has(index) ? { basis: "inferred" } : {}) };
    invalidateIdentityNutrition(revised);
    return [revised];
  });
  // Whole-dish estimates depended on the changed identity. Unchanged visible
  // component nutrients still represent valid partial information.
  invalidateIdentityNutrition(item);
  item.componentCoverage = "partial";
  item.portion = { ...(item.portion || {}), confidence: Math.min(Number.isFinite(item.portion?.confidence) ? item.portion.confidence : 0.5, 0.5),
    notes: "肉种或主食经复核，克重沿用可见食物估计" };
  return { accepted: visualRevision, action: visualRevision ? "VISUAL_REVISION" : "GENERALIZED",
    reason: visualRevision ? (generalized ? "VISUAL_REVISION_WITH_ABSTENTION" : "VISUAL_REVISION") : stapleGeneralized ? "VISIBLE_BROTH_STAPLE_UNCONFIRMED"
      : uncertainStapleParts.size ? "STAPLE_COMPONENT_UNCONFIRMED" : fishGeneralized ? "FISH_CATEGORY_GENERALIZED" : "UNSUPPORTED_SPECIES_GENERALIZED",
    before, after: item.name, candidate };
}

module.exports = { CORRECTION_SYSTEM_PROMPT, CORRECTION_RESPONSE_FORMAT, BALANCED_CORRECTION_SYSTEM_PROMPT, BALANCED_CORRECTION_RESPONSE_FORMAT,
  selectTarget, selectBalancedTarget, validateObservation, validateBalancedObservation, applyObservation, applyBalancedObservation, itemMeats, itemStaples };
