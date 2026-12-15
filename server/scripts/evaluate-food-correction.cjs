#!/usr/bin/env node
"use strict";

// Summarize locally stored model outputs against an existing, limited review
// rubric. This script does not call a model or fetch any image/source page.
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const root = path.resolve(__dirname, "../..");
const evidenceRoot = path.join(root, "output/food-algorithm-20261030");

function sha256(bytes) { return crypto.createHash("sha256").update(bytes).digest("hex"); }
function isUnknownName(value) { return typeof value === "string" && UNCERTAIN.test(value); }
function isGenericName(value) { return /^(?:肉|肉片|肉块|肉排|肉类|主食|配菜|蔬菜|荤菜|食物|食材)$/.test(value); }
function namesOf(items) { return items.map(item => typeof item?.name === "string" ? item.name : "").filter(Boolean); }
function percentile(values, quantile) {
  const sorted = values.filter(Number.isFinite).sort((a, b) => a - b);
  return sorted.length ? sorted[Math.min(sorted.length - 1, Math.ceil(quantile * sorted.length) - 1)] : null;
}
function median(values) {
  const sorted = values.filter(Number.isFinite).sort((a, b) => a - b);
  if (!sorted.length) return null;
  const middle = Math.floor(sorted.length / 2);
  return sorted.length % 2 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
}
function re(value) { return new RegExp(value); }

// Conservative source-menu claim extractor adapted from assess-food-types.cjs.
// Scores compare output claims with source labels; they do not prove visibility.
const STAPLES = [
  ["rice", /(?:米饭|米飯|炒饭|炒飯|盖饭|蓋飯|捞饭|撈飯|烩饭|燴飯|饭团|飯團|丼|(?:鸡肉|雞肉|鸡排|雞排|鸡腿|雞腿|鸡蛋|雞蛋|牛肉|牛排|猪肉|豬肉|猪排|豬排|鸭肉|鴨肉|鱼肉|魚肉|豆腐|排骨|肉排|咖喱|炸鸡|炸雞|海肠|海腸)[饭飯]|\brice\b|^(?:米|白米|糙米)$)/i],
  ["noodles", /(?:面条|麵條|面條|麵条|拉面|拉麵|乌冬|烏冬|荞麦面|蕎麥麵|意大利面|義大利麵|意面|刀削面|米粉|米线|米線|河粉|凉面|涼麵|炒面|炒麵|拌面|拌麵|汤面|湯麵|(?:鸡肉|雞肉|牛肉|猪肉|豬肉|鸭肉|鴨肉|番茄|担担|擔擔|肉丝|肉絲|炸酱|炸醬|手擀|鸡汤|雞湯|味噌)[面麵](?!皮|粉|包|筋|糊|酱|醬)|\b(?:ramen|udon|noodles?)\b)/i],
  ["bread", /(?:面包|麵包|吐司|三明治|汉堡|漢堡|馒头|饅頭|花卷|\b(?:bread|toast|sandwich|burger)\b)/i]
];
const MEATS = [
  ["chicken", /(?:鸡胸肉|雞胸肉|鸡腿肉|雞腿肉|鸡肉|雞肉|鸡排|雞排|鸡腿(?!菇)|雞腿(?!菇)|鸡翅|雞翅|鸡块|雞塊|鸡柳|雞柳|鸡丝|雞絲|鸡丁|雞丁|鸡扒|雞扒|烧鸡|燒雞|烤鸡|烤雞|炸鸡|炸雞|\bchicken\b(?!\s+(?:broth|stock|soup|egg)))/i],
  ["pork", /(?:猪肉|豬肉|猪排|豬排|猪里脊|豬里脊|猪颈|豬頸|猪腿|豬腿|猪五花|豬五花|豚肉|\bpork\b(?!\s+(?:broth|stock|soup)))/i],
  ["beef", /(?:牛肉|牛排|牛腩|牛里脊|牛肋|牛腱|牛筋|牛舌|牛丼|牛カルビ|\bbeef\b(?!\s+(?:broth|stock|soup)))/i],
  ["duck", /(?:鸭肉|鴨肉|鸭腿|鴨腿|鸭胸|鴨胸|鸭排|鴨排|烤鸭|烤鴨|烧鸭|燒鴨|\bduck\b(?!\s+(?:broth|stock|soup|egg)))/i],
  ["fish", /(?:鱼肉|魚肉|鱼片|魚片|鱼排|魚排|鱼柳|魚柳|鱼块|魚塊|三文鱼|三文魚|鲑鱼|鮭魚|鳕鱼|鱈魚|鲭鱼|鯖魚|鲈鱼|鱸魚|鲷鱼|鯛魚|金枪鱼|金槍魚|\b(?:fish|salmon|tuna)\b(?!\s+(?:broth|stock|soup))|^(?:清蒸|香煎|红烧|紅燒|烤|煎|炸|蒸|炖|燉)?(?:鱼|魚)$)/i]
];
const UNCERTAIN = /(?:可能|疑似|不明|不详|不詳|看不清|辨不清|无法辨|無法辨|无法判断|無法判斷|待确认|待確認|待核实|待核實|未确定|未確定|不确定|不確定|不明确|不明確|无法确定|無法確定|未知|也许|也許|或许|或許|似乎|猜测|猜測|\b(?:maybe|possibly|uncertain|unknown|unconfirmed)\b)/i;
const NEGATED = /(?:不是|不含|没有|沒有|并非|並非|无(?=[鸡雞鸭鴨牛猪豬鱼魚米面麵])|無(?=[鸡雞鸭鴨牛猪豬鱼魚米面麵]))/;
const DISH = /(?:饭|飯|面|麵(?!皮)|丼|沙拉|盖浇|蓋澆|咖喱|\bramen\b|\brice\b|\bnoodles?\b|\bcurry\b)/i;
const SIDE = /(?:配菜|小菜|配料|点缀|點綴|少许|少許|\b(?:side|garnish|topping)\b)/i;
const BROTH = /^(?:鸡肉|雞肉|牛肉|猪肉|豬肉|鱼肉|魚肉|鸭肉|鴨肉)(?:汤|湯|高汤|高湯)$/;
function positive(value) { return typeof value === "number" && Number.isFinite(value) && value > 0 ? value : null; }
function notes(node) { return [node?.notes, node?.note, node?.description, node?.uncertainty, node?.portion?.notes].filter(value => typeof value === "string").join(" | "); }
function uncertainNote(note, field, { requireSpecific = false } = {}) {
  // Parent-wide notes such as "身份待确认，份量沿用原估计" do not say
  // which component is uncertain. Only inherit an explicit field-specific
  // caveat; each component's own uncertainty is still checked separately.
  return note.split(/[，,。；;|]+/).some(clause => {
    if (!UNCERTAIN.test(clause)) return false;
    const meat = /(?:肉|鸡|雞|鸭|鴨|猪|豬|牛|鱼|魚|meat|chicken|pork|beef|duck|fish)/i.test(clause);
    const staple = /(?:主食|米|饭|飯|面|麵|面包|麵包|staple|rice|noodle|bread)/i.test(clause);
    if (requireSpecific) return field === "meat" ? meat : staple;
    // A portion or weight caveat is not itself an identity caveat. Estimated
    // component weights still affect whether a claim is considered major.
    if (!meat && !staple && /(?:份量|克重|重量|数量|數量|份数|份數|尺寸|weight|portion|quantity)/i.test(clause) &&
        !/(?:身份|种类|種類|食材|类别|類別|类型|類型|菜名|种属|種屬)/.test(clause)) return false;
    return field === "meat" ? meat || !staple : staple || !meat;
  });
}
function extractMainClaim(items, field) {
  const top = Array.isArray(items) ? items.filter(item => item && typeof item === "object") : [];
  const total = top.reduce((sum, item) => sum + (positive(item.grams) || 0), 0),
    max = Math.max(0, ...top.map(item => positive(item.grams) || 0)), weightsKnown = top.every(item => positive(item.grams) != null);
  const candidates = [];
  function consider(node, parent, path) {
    const name = typeof node.name === "string" ? node.name : typeof node.displayName === "string" ? node.displayName : "";
    const cookedName = field === "meat" ? name.replace(/鱼香|魚香/g, "") : name;
    const kinds = (field === "meat" ? MEATS : STAPLES).filter(([, pattern]) => pattern.test(cookedName)).map(([kind]) => kind);
    const tentative = UNCERTAIN.test(name) || NEGATED.test(name) || node.basis === "inferred" ||
      (field === "meat" && BROTH.test(name)) || uncertainNote(notes(node), field) ||
      (parent != null && uncertainNote(notes(parent), field, { requireSpecific: true }));
    const grams = positive(node.grams), parentGrams = positive(parent?.grams);
    const major = parent ? grams != null && parentGrams != null && grams / parentGrams >= 0.2
      : !SIDE.test(name) && (top.length === 1 || (grams != null && weightsKnown &&
        ((DISH.test(name) && max > 0 && grams >= max * 0.5) || (total > 0 && grams / total >= 0.2))));
    if (!tentative && major && kinds.length) candidates.push({ path, kinds, namedDish: !parent && DISH.test(name) });
  }
  top.forEach((item, index) => {
    consider(item, null, `items[${index}]`);
    if (Array.isArray(item.components)) item.components.filter(Boolean).forEach((component, child) => consider(component, item, `items[${index}].components[${child}]`));
  });
  const named = candidates.filter(item => item.namedDish), selected = named.length ? named : candidates;
  const predictions = [...new Set(selected.flatMap(item => item.kinds))];
  return { prediction: predictions.length === 1 ? predictions[0] : null,
    reason: predictions.length > 1 ? "conflicting_main_claims" : predictions.length === 0 ? "no_explicit_main_claim" : "explicit_main_claim",
    evidence: selected.map(item => item.path) };
}
function assessSourceType(items, label, field) {
  const reference = label?.targets?.[field]?.value;
  if (!reference) return null;
  const extracted = extractMainClaim(items, field);
  return { reference, rationale: label.targets[field].rationale || null, ...extracted,
    outcome: reference === "unknown" ? "unscored" : extracted.prediction == null ? "abstain" : extracted.prediction === reference ? "matches_source" : "conflicts_source" };
}

function scoreRun(run, label, typeLabel = null) {
  const resultItems = run.result?.items;
  const success = !run.error && Array.isArray(resultItems);
  const base = {
    id: run.id, variant: run.variant, repeat: Number(run.repeat || 1), success,
    error: run.error || (success ? null : { code: "MISSING_RESULT" }),
    effectiveMode: run.effectiveMode ?? run.result?.recognitionMeta?.mode ?? null,
    modelDigest: run.modelDigest ?? null, requestedModel: run.requestedModel ?? null, codeHashes: run.codeHashes ?? null,
    benchmarkSha256: run.benchmarkSha256 ?? null,
    inputProfile: run.inputProfile ?? "server1024", inputContext: run.inputContext ?? null,
    imageSha256: run.image?.sha256 ?? null, preparedSha256: run.image?.preparedSha256 ?? null,
    inputBytes: run.image?.bytes ?? null, preparedBytes: run.image?.preparedBytes ?? null,
    elapsedMs: Number.isFinite(run.elapsedMs) ? run.elapsedMs : null,
    preparationMs: Number.isFinite(run.preparationMs) ? run.preparationMs : null,
    totalRunnerElapsedMs: Number.isFinite(run.totalRunnerElapsedMs) ? run.totalRunnerElapsedMs : null,
    modelAttemptCount: run.modelAttemptCount ?? null,
    correction: run.result?.recognitionMeta?.correction ?? null,
    sourceEvidencePath: run.__path ?? null,
    rubricAvailable: Boolean(label), sourceConflictRuleAvailable: Boolean(label?.contradictoryNames),
    hiddenVisibleRuleAvailable: Boolean(label?.mustNotClaimVisible), sourceTypeLabelAvailable: Boolean(typeLabel)
  };
  if (!success) return { ...base, explicitUnknownNames: null, genericNames: null, emptyItems: null,
    visibleGroups: null, sourceConflictNames: null, hiddenVisibleNames: null, names: null, sourceTypeAssessment: null };
  const items = resultItems;
  const leaves = items.flatMap(item => Array.isArray(item?.components) && item.components.length ? item.components : [item]);
  // Preserve the exact existing rubric: compound dish names don't count as
  // evidence for individual component detail, except reviewed xiaolongbao.
  const candidates = leaves.filter(item => !/(盖饭|捞饭|鸡排饭|牛肉饭|鸡肉饭|拉面|汤面|炒面|套餐)/.test(item?.name || ""));
  const leafNames = namesOf(candidates), topNames = namesOf(items);
  const allNames = [...topNames, ...namesOf(leaves)];
  const groups = Object.entries(label?.visibleGroups || {});
  const matched = groups.filter(([group, pattern]) => leafNames.some(name => re(pattern).test(name)) ||
    (group === "小笼包" && topNames.some(name => re(pattern).test(name)))).map(([group]) => group);
  const sourceConflictNames = label ? [...new Set(label.contradictoryNames ? allNames.filter(name => re(label.contradictoryNames).test(name)) : [])] : null;
  const hiddenVisibleNames = label ? [...new Set(label.mustNotClaimVisible ? leaves
    .filter(item => item?.basis === "visible" && typeof item.name === "string" && re(label.mustNotClaimVisible).test(item.name)).map(item => item.name) : [])] : null;
  return { ...base, names: topNames, explicitUnknownNames: [...new Set(allNames.filter(isUnknownName))],
    genericNames: [...new Set(allNames.filter(isGenericName))], emptyItems: items.length === 0,
    visibleGroups: label ? { expected: groups.map(([group]) => group), matched,
      unmatched: groups.map(([group]) => group).filter(group => !matched.includes(group)), hit: matched.length, total: groups.length } : null,
    sourceConflictNames, hiddenVisibleNames, sourceTypeAssessment: typeLabel ? {
      staple: assessSourceType(items, typeLabel, "staple"), meat: assessSourceType(items, typeLabel, "meat") } : null };
}

function validateManifest(manifest) {
  const entries = Array.isArray(manifest) ? manifest : manifest.items || manifest.images || manifest.entries;
  if (!Array.isArray(entries)) throw new Error("Manifest must contain image entries");
  const ids = new Set(), hashes = new Map();
  for (const entry of entries) {
    if (!entry || typeof entry.id !== "string" || !entry.id || ids.has(entry.id)) throw new Error("Duplicate or invalid manifest id");
    ids.add(entry.id);
    if (entry.sha256) {
      if (hashes.has(entry.sha256)) throw new Error(`Duplicate image bytes in manifest: ${hashes.get(entry.sha256)} and ${entry.id}`);
      hashes.set(entry.sha256, entry.id);
    }
  }
  return entries;
}

function summarize({ manifest, reviews, typeLabels, runs, repeat = 1, baseline = "compact" }) {
  if (!Number.isSafeInteger(repeat) || repeat < 1) throw new Error("repeat must be a positive integer");
  const entries = validateManifest(manifest), byId = new Map(entries.map(entry => [entry.id, entry]));
  const labels = reviews?.labels || {};
  const typeMap = new Map();
  for (const label of typeLabels?.labels || []) {
    if (!label?.id || typeMap.has(label.id)) throw new Error("Duplicate or invalid source-type label id");
    const entry = byId.get(label.id);
    if (entry && label.imageSha256 && entry.sha256 && label.imageSha256 !== entry.sha256) throw new Error(`Source-type label image SHA-256 mismatch: ${label.id}`);
    typeMap.set(label.id, label);
  }
  const filtered = [], seen = new Set(), ignored = [];
  for (const run of runs) {
    if (!run?.id || !run.variant) continue;
    const runRepeat = Number(run.repeat || 1);
    if (!Number.isSafeInteger(runRepeat) || runRepeat < 1) throw new Error(`Invalid repeat: ${run.id}`);
    if (runRepeat !== repeat) { ignored.push({ id: run.id, variant: run.variant, repeat: runRepeat }); continue; }
    if (!byId.has(run.id)) throw new Error(`Run image is not in manifest: ${run.id}`);
    const key = `${run.id}\u0000${run.variant}\u0000${runRepeat}`;
    if (seen.has(key)) throw new Error(`Duplicate run for image/variant/repeat: ${run.id} ${run.variant} ${runRepeat}`);
    seen.add(key);
    const expectedHash = byId.get(run.id)?.sha256;
    if (expectedHash && run.image?.sha256 !== expectedHash) throw new Error(`Run image SHA-256 mismatches manifest: ${run.id}`);
    filtered.push(scoreRun(run, labels[run.id], typeMap.get(run.id)));
  }
  const profiles = [...new Set(filtered.map(row => row.inputProfile))];
  if (profiles.length > 1) throw new Error("Mixed input profiles; evaluate each profile separately");
  const variants = [...new Set(filtered.map(row => row.variant))].sort();
  const summaries = variants.map(variant => {
    const rows = filtered.filter(row => row.variant === variant), successful = rows.filter(row => row.success);
    const scored = successful.filter(row => row.rubricAvailable), conflictScored = scored.filter(row => row.sourceConflictRuleAvailable),
      hiddenScored = scored.filter(row => row.hiddenVisibleRuleAvailable), missingIds = entries.filter(entry => !rows.some(row => row.id === entry.id)).map(entry => entry.id);
    const badMode = successful.filter(row => row.effectiveMode && row.variant !== "baseline" && row.effectiveMode !== row.variant).map(row => row.id);
    const missingMode = successful.filter(row => !row.effectiveMode).map(row => row.id);
    const elapsed = successful.map(row => row.elapsedMs).filter(Number.isFinite);
    const totalElapsed = successful.map(row => row.totalRunnerElapsedMs).filter(Number.isFinite);
    const fingerprints = [...new Set(rows.map(row => row.codeHashes ? sha256(JSON.stringify(Object.entries(row.codeHashes).sort(([a], [b]) => a.localeCompare(b)))) : null))];
    const sourceTypes = Object.fromEntries(["staple", "meat"].map(field => {
      const judgments = successful.map(row => row.sourceTypeAssessment?.[field]).filter(Boolean);
      const count = outcome => judgments.filter(item => item.outcome === outcome).length;
      return [field, { labeledImages: judgments.length, matchesSource: count("matches_source"), conflictsSource: count("conflicts_source"),
        abstentions: count("abstain"), unknownSourceUnscored: count("unscored"),
        unlabelledOrFailedImages: entries.length - judgments.length }];
    }));
    return { variant, expectedImages: entries.length, presentImages: rows.length, missingImages: missingIds.length, missingIds,
      successfulImages: successful.length, failedImages: rows.length - successful.length,
      failedIds: rows.filter(row => !row.success).map(row => row.id), modeMismatches: badMode, modeUnverifiedIds: missingMode,
      noRubricIds: successful.filter(row => !row.rubricAvailable).map(row => row.id),
      modelDigests: [...new Set(rows.map(row => row.modelDigest))], sourceCodeFingerprints: fingerprints,
      sourceCodeChangedDuringVariant: fingerprints.filter(Boolean).length > 1,
      benchmarkSha256s: [...new Set(rows.map(row => row.benchmarkSha256))],
      explicitDetailCoverage: { labelScope: "existing source-informed manual regex rubric; not overall accuracy or independent visual ground truth",
        hits: scored.reduce((sum, row) => sum + row.visibleGroups.hit, 0), total: scored.reduce((sum, row) => sum + row.visibleGroups.total, 0),
        evaluatedImages: scored.length, omittedFromDenominator: rows.length - scored.length + missingIds.length },
      sourceConflict: { images: conflictScored.filter(row => row.sourceConflictNames.length).length, evaluatedImages: conflictScored.length,
        unreviewedIds: successful.filter(row => !row.sourceConflictRuleAvailable).map(row => row.id),
        claims: conflictScored.reduce((sum, row) => sum + row.sourceConflictNames.length, 0), scope: "previously reviewed contradiction regex flags; some source claims remain ambiguous and require human review" },
      hiddenVisibleClaims: { images: hiddenScored.filter(row => row.hiddenVisibleNames.length).length, evaluatedImages: hiddenScored.length,
        unreviewedIds: successful.filter(row => !row.hiddenVisibleRuleAvailable).map(row => row.id) },
      sourceTypes,
      correctionBehavior: {
        metadataImages: successful.filter(row => row.correction != null).length,
        correctionAttempts: successful.filter(row => row.correction?.attempted === true).length,
        appliedVisualRevisions: successful.filter(row => row.correction?.attempted === true && row.correction?.accepted === true && row.correction?.action === "VISUAL_REVISION").length,
        generalizedImages: successful.filter(row => row.correction?.attempted === true && (row.correction?.action === "GENERALIZED" ||
          (row.correction?.action === "VISUAL_REVISION" && row.correction?.reason === "VISUAL_REVISION_WITH_ABSTENTION"))).length,
        mixedRevisionAndAbstention: successful.filter(row => row.correction?.attempted === true && row.correction?.accepted === true &&
          row.correction?.action === "VISUAL_REVISION" && row.correction?.reason === "VISUAL_REVISION_WITH_ABSTENTION").length,
        denominatorImages: successful.length,
        scope: "observed pipeline behavior on successful runs; not a count of correct predictions; generalizedImages includes mixedRevisionAndAbstention" },
      explicitUnknownImages: successful.filter(row => row.explicitUnknownNames.length).length,
      genericNameImages: successful.filter(row => row.genericNames.length).length,
      emptyResultImages: successful.filter(row => row.emptyItems).length,
      latencyMs: { sampleCount: elapsed.length, median: median(elapsed), p95: percentile(elapsed, 0.95), max: elapsed.length ? Math.max(...elapsed) : null,
        localRunnerMedian: median(totalElapsed), localRunnerSampleCount: totalElapsed.length,
        scope: "local recognizer only; does not include phone upload, production pipeline, or segmentation; small-sample p95 is descriptive" } };
  });
  const baselineRows = new Map(filtered.filter(row => row.variant === baseline).map(row => [row.id, row]));
  const pairings = filtered.filter(row => row.variant !== baseline).map(row => {
    const reference = baselineRows.get(row.id), reasons = [];
    if (!reference) reasons.push("MISSING_BASELINE");
    if (reference && (!reference.success || !row.success)) reasons.push("FAILED_RUN");
    if (reference && (!reference.modelDigest || !row.modelDigest || reference.modelDigest !== row.modelDigest)) reasons.push("MODEL_DIGEST_MISSING_OR_DIFFERENT");
    if (reference && (!reference.preparedSha256 || !row.preparedSha256 || reference.preparedSha256 !== row.preparedSha256)) reasons.push("PREPARED_INPUT_MISSING_OR_DIFFERENT");
    if (reference && reference.inputContext !== row.inputContext) reasons.push("INPUT_CONTEXT_DIFFERENT");
    if (!row.effectiveMode || row.effectiveMode !== row.variant) reasons.push("MODE_MISSING_OR_MISMATCH");
    if (reference && (!reference.effectiveMode || reference.effectiveMode !== baseline)) reasons.push("BASELINE_MODE_MISSING_OR_MISMATCH");
    return { id: row.id, baseline, variant: row.variant, comparable: !reasons.length, reasons };
  });
  return { schemaVersion: 1, repeat, baseline, inputProfile: profiles[0] ?? null,
    manifestImages: entries.length, variants: summaries, pairings, rows: filtered, ignoredOtherRepeats: ignored,
    limitations: ["Current sample is development data already used for prompt selection, not a blind or held-out test",
      "Existing visible-group labels are source-informed and do not prove each species is visually distinguishable",
      "Source-conflict rubric flags are review prompts, not independently verified visual ground truth",
      "Source-type outcomes compare extracted main-dish claims against menu labels; unknown targets and model failures are excluded",
      "Component-specific uncertainty and field-specific parent caveats abstain; generic parent identity notes do not erase separately explicit components. Estimated weights determine main-versus-side eligibility and remain uncertain.",
      "Correction-behavior counts measure actions, not verified corrections; generalized and mixed counts overlap.",
      "Unmatched visible-group patterns are omissions from this rubric, not proof of missing food",
      "Generic and explicit-unknown counts are separate and cannot alone establish classification accuracy",
      "No food weights, preparation recipes, nutritional error or population accuracy are measured",
      "One selected repeat per image avoids counting repeats as independent samples"] };
}

function parseArgs(argv) {
  const out = {};
  for (let i = 0; i < argv.length; i++) {
    if (!argv[i].startsWith("--") || !argv[i + 1] || argv[i + 1].startsWith("--")) throw new Error("Options require values");
    out[argv[i].slice(2)] = argv[++i];
  }
  return out;
}
function main() {
  const options = parseArgs(process.argv.slice(2));
  if (!options.runs || !options.output) throw new Error("Required: --runs DIRECTORY --output FILE");
  const manifestFile = path.resolve(options.manifest || path.join(evidenceRoot, "corpus/manifest.json"));
  const labelsFile = path.resolve(options.labels || path.join(evidenceRoot, "review-labels.json"));
  const typeLabelsFile = path.resolve(options["type-labels"] || path.join(root, "output/food-accuracy-20261030/type-labels.json"));
  const outputFile = path.resolve(options.output), runsDir = path.resolve(options.runs);
  if (fs.existsSync(outputFile)) throw new Error(`Refusing to overwrite existing output: ${outputFile}`);
  const manifestBytes = fs.readFileSync(manifestFile), labelsBytes = fs.readFileSync(labelsFile), typeLabelsBytes = fs.readFileSync(typeLabelsFile);
  const runFiles = fs.readdirSync(runsDir).filter(name => name.endsWith(".json")).sort();
  const runs = runFiles.map(name => {
    const file = path.join(runsDir, name), run = JSON.parse(fs.readFileSync(file, "utf8"));
    return { ...run, __path: file };
  });
  if (!runs.length) throw new Error("No run JSON files found");
  const report = summarize({ manifest: JSON.parse(manifestBytes), reviews: JSON.parse(labelsBytes), typeLabels: JSON.parse(typeLabelsBytes), runs,
    repeat: Number(options.repeat || 1), baseline: options.baseline || "compact" });
  report.generatedAt = new Date().toISOString();
  report.provenance = { manifestPath: manifestFile, manifestSha256: sha256(manifestBytes), labelsPath: labelsFile,
    labelsSha256: sha256(labelsBytes), sourceTypeLabelsPath: typeLabelsFile, sourceTypeLabelsSha256: sha256(typeLabelsBytes),
    runsDir, evaluatorSha256: sha256(fs.readFileSync(__filename)) };
  fs.mkdirSync(path.dirname(outputFile), { recursive: true });
  fs.writeFileSync(outputFile, JSON.stringify(report, null, 2) + "\n", { flag: "wx" });
  console.log(JSON.stringify({ output: outputFile, variants: report.variants, comparablePairs: report.pairings.filter(pair => pair.comparable).length }, null, 2));
}
if (require.main === module) {
  try { main(); } catch (error) { console.error(error.message); process.exitCode = 1; }
}
module.exports = { scoreRun, validateManifest, summarize, median, percentile, isGenericName, isUnknownName, extractMainClaim, assessSourceType };
