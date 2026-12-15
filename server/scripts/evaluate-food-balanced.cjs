#!/usr/bin/env node
"use strict";

// Offline evaluation of already-recorded runs. No model, image, or network access.
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { scoreRun, validateManifest, assessSourceType, median, percentile } = require("./evaluate-food-correction.cjs");

const DEFAULT_REQUIRED_VARIANTS = ["legacy", "balanced"];
const ALL_VARIANTS = ["legacy", "compact", "balanced"];
const FIELDS = ["staple", "meat"];
const VALUES = { staple: new Set(["rice", "noodles", "unknown"]), meat: new Set(["chicken", "pork", "beef", "duck", "fish", "unknown"]) };
const HEX = /^[a-f0-9]{64}$/;
const BENCHMARK_CODE_FILES = ["localFoodRecognizer.js", "foodRecognitionEngine.js", "foodRecognitionContract.js",
  "foodRecognitionValidation.js", "foodImagePreprocessing.js", "foodRecognitionCorrection.js"];
const quantityUncertainty = /(?:份量|克重|重量|数量|數量|份数|份數|尺寸|weight|portion|quantity|size)(?:\s|的|估计|估計|估算|数值|數值|是|为|為|约|約|尚|仍|还|還|:|：){0,16}(?:待确认|待確認|待核实|待核實|不确定|不確定|无法确定|無法確定|无法判断|無法判斷|不明|未知|可能|uncertain|unknown|unconfirmed)/gi;
const identityQualifier = /(?:身份|种类|種類|种属|種屬|物种|物種|食材|类别|類別|类型|類型|菜名|是否|哪种|哪種)/i;

function hash(bytes) { return crypto.createHash("sha256").update(bytes).digest("hex"); }
function fingerprint(hashes) {
  if (!hashes || typeof hashes !== "object" || Array.isArray(hashes) || !Object.keys(hashes).length ||
      Object.entries(hashes).some(([name, value]) => !name || typeof value !== "string" || !HEX.test(value))) return null;
  return hash(JSON.stringify(Object.entries(hashes).sort(([a], [b]) => a.localeCompare(b))));
}
function validateCodeBinding(binding, variant) {
  if (!binding || typeof binding.manifestPath !== "string" || !binding.manifestPath || !HEX.test(binding.manifestSha256 || "") ||
      !binding.codeHashes || typeof binding.codeHashes !== "object" || Array.isArray(binding.codeHashes) ||
      Object.keys(binding.codeHashes).length !== BENCHMARK_CODE_FILES.length ||
      BENCHMARK_CODE_FILES.some(name => !HEX.test(binding.codeHashes[name] || ""))) throw new Error(`Invalid code binding: ${variant}`);
  const codeFingerprint = fingerprint(binding.codeHashes);
  if (binding.codeFingerprint && binding.codeFingerprint !== codeFingerprint) throw new Error(`Code binding fingerprint mismatch: ${variant}`);
  return { ...binding, codeFingerprint };
}
function loadCodeBinding(root, spec, variant) {
  if (!spec || typeof spec.manifestPath !== "string" || !HEX.test(spec.manifestSha256 || "")) throw new Error(`Missing code manifest binding: ${variant}`);
  const manifestPath = path.resolve(root, spec.manifestPath), bytes = fs.readFileSync(manifestPath);
  if (hash(bytes) !== spec.manifestSha256) throw new Error(`Code manifest SHA-256 mismatch: ${variant}`);
  const manifest = JSON.parse(bytes), base = fs.realpathSync(path.dirname(manifestPath));
  if (!Array.isArray(manifest.files) || !manifest.files.length) throw new Error(`Empty code manifest: ${variant}`);
  const byPath = new Map();
  for (const entry of manifest.files) {
    if (typeof entry?.path !== "string" || path.isAbsolute(entry.path) || !HEX.test(entry.sha256 || "")) throw new Error(`Invalid code manifest entry: ${variant}`);
    const file = path.resolve(base, entry.path);
    if (!file.startsWith(base + path.sep) || byPath.has(entry.path)) throw new Error(`Unsafe or duplicate code manifest entry: ${variant}`);
    const actual = fs.realpathSync(file);
    if (!actual.startsWith(base + path.sep) || !fs.statSync(actual).isFile() || hash(fs.readFileSync(actual)) !== entry.sha256) throw new Error(`Frozen code file SHA-256 mismatch: ${variant} ${entry.path}`);
    byPath.set(entry.path, entry.sha256);
  }
  const codeHashes = Object.fromEntries(BENCHMARK_CODE_FILES.map(name => [name, byPath.get(`server/src/services/${name}`)]));
  return validateCodeBinding({ manifestPath, manifestSha256: spec.manifestSha256, filesVerified: manifest.files.length, codeHashes }, variant);
}
function codeHashesMatch(actual, expected) {
  return actual && typeof actual === "object" && !Array.isArray(actual) && Object.keys(actual).length === BENCHMARK_CODE_FILES.length &&
    BENCHMARK_CODE_FILES.every(name => actual[name] === expected[name]);
}

// A caveat about quantity does not make a named food's identity uncertain.
// Leave mixed or identity-specific caveats untouched; remove only the explicit
// quantity/uncertainty phrase, so any separate identity caveat still applies.
function withoutQuantityOnlyCaveats(value) {
  if (typeof value !== "string") return value;
  return value.split(/([，,。；;|]+)/).map(clause => identityQualifier.test(clause) ? clause : clause.replace(quantityUncertainty, "")).join("");
}
function claimItems(items) {
  function visit(node) {
    if (!node || typeof node !== "object") return node;
    if (Array.isArray(node)) return node.map(visit);
    const copy = {};
    for (const [key, value] of Object.entries(node)) {
      copy[key] = ["name", "displayName", "notes", "note", "description", "uncertainty"].includes(key) && typeof value === "string"
        ? withoutQuantityOnlyCaveats(value) : visit(value);
    }
    // English cod is an explicit fish species; do not translate generic meat.
    for (const key of ["name", "displayName"]) if (typeof copy[key] === "string") copy[key] = copy[key].replace(/\bcod\b/gi, "fish");
    return copy;
  }
  return visit(items);
}

function labelMap(entries, labels) {
  const byId = new Map(entries.map(entry => [entry.id, entry])), map = new Map();
  if (!Array.isArray(labels?.labels)) throw new Error("Source-type labels must contain a labels array");
  for (const label of labels.labels) {
    if (!label?.id || map.has(label.id) || !byId.has(label.id)) throw new Error("Duplicate, invalid, or foreign source-type label id");
    if (!HEX.test(label.imageSha256 || "") || label.imageSha256 !== byId.get(label.id).sha256) throw new Error(`Source-type label image SHA-256 mismatch: ${label.id}`);
    for (const field of FIELDS) if (!VALUES[field].has(label.targets?.[field]?.value) || !label.targets[field].rationale) throw new Error(`Invalid source-type label: ${label.id} ${field}`);
    map.set(label.id, label);
  }
  const missing = entries.filter(entry => !map.has(entry.id)).map(entry => entry.id);
  if (missing.length) throw new Error(`Missing source-type labels: ${missing.join(",")}`);
  return map;
}

function summarize({ manifest, reviews, typeLabels, runs, manifestSha256, protocolSha256, protocolPinned, developmentReport = null,
  requiredVariants = DEFAULT_REQUIRED_VARIANTS, codeBindings = {} }) {
  if (!Array.isArray(requiredVariants) || new Set(requiredVariants).size !== requiredVariants.length ||
      !requiredVariants.includes("legacy") || !requiredVariants.includes("balanced") || requiredVariants.some(value => !ALL_VARIANTS.includes(value))) throw new Error("Invalid required variants");
  const bindings = Object.fromEntries(requiredVariants.map(variant => [variant, validateCodeBinding(codeBindings[variant], variant)]));
  const variants = [...requiredVariants, ...ALL_VARIANTS.filter(variant => !requiredVariants.includes(variant) && runs.some(run => run.variant === variant))];
  const entries = validateManifest(manifest), split = manifest.split;
  if (!["development", "holdout"].includes(split) || typeLabels?.split !== split) throw new Error("Manifest and source-type label split mismatch");
  if (!entries.length || entries.some(entry => !HEX.test(entry.sha256 || ""))) throw new Error("Manifest requires nonempty entries with SHA-256 values");
  const labels = labelMap(entries, typeLabels), ids = new Set(entries.map(e => e.id)), byKey = new Map();
  for (const run of runs) {
    if (!run?.id || !ids.has(run.id) || !ALL_VARIANTS.includes(run.variant)) throw new Error("Run has an invalid or foreign image/variant");
    if (Number(run.repeat ?? 1) !== 1) throw new Error(`Unexpected repeat; no runs are ignored: ${run.id}`);
    const key = `${run.id}\0${run.variant}`;
    if (byKey.has(key)) throw new Error(`Duplicate run: ${run.id} ${run.variant}`);
    if (run.image?.sha256 !== labels.get(run.id).imageSha256) throw new Error(`Run image SHA-256 mismatch: ${run.id}`);
    byKey.set(key, run);
  }
  const rows = [];
  for (const entry of entries) for (const variant of variants) {
    const run = byKey.get(`${entry.id}\0${variant}`), label = labels.get(entry.id);
    if (!run) { rows.push({ id: entry.id, variant, present: false, success: false, error: { code: "MISSING_RUN" } }); continue; }
    const review = reviews?.labels?.[entry.id] || null, row = scoreRun(run, review);
    const sourceTypeAssessment = row.success ? Object.fromEntries(FIELDS.map(field => [field,
      { ...assessSourceType(claimItems(run.result.items), label, field), visibilityVerified: false,
        scope: "Menu-text consistency only; this does not establish that the ingredient was visually identifiable" }])) : null;
    rows.push({ ...row, present: true, sourceTypeLabelAvailable: true, sourceTypeAssessment, manifestSha256: run.manifestSha256 ?? null,
      sourceOnlyInExistingReview: Array.isArray(review?.sourceOnly) ? review.sourceOnly : null,
      requestedReasoningEffort: run.requestedReasoningEffort ?? null, selection: run.selection ?? null,
      sourceRunSha256: run.__sha256 ?? null, codeFingerprint: fingerprint(run.codeHashes),
      codeBindingVerified: bindings[variant] ? codeHashesMatch(run.codeHashes, bindings[variant].codeHashes) : null,
      modelCallFailures: (Array.isArray(run.calls) ? run.calls : []).filter(call => call.status == null || call.status >= 400).length });
  }
  const rowMap = new Map(rows.map(row => [`${row.id}\0${row.variant}`, row]));
  const summaries = variants.map(variant => {
    const vr = rows.filter(row => row.variant === variant), successful = vr.filter(row => row.success), fields = {};
    for (const field of FIELDS) {
      const known = entries.filter(entry => labels.get(entry.id).targets[field].value !== "unknown").length;
      const idsFor = outcome => successful.filter(row => row.sourceTypeAssessment[field].outcome === outcome).map(row => row.id);
      fields[field] = { knownLabels: known, matchesSource: idsFor("matches_source").length, conflictsSource: idsFor("conflicts_source").length,
        abstentions: idsFor("abstain").length, unknownSourceUnscored: idsFor("unscored").length,
        matchesIds: idsFor("matches_source"), conflictsIds: idsFor("conflicts_source"), abstentionIds: idsFor("abstain"),
        unknownSourceIds: idsFor("unscored") };
    }
    const rubricRows = successful.filter(row => row.rubricAvailable), conflictRows = successful.filter(row => row.sourceConflictRuleAvailable),
      hiddenRows = successful.filter(row => row.hiddenVisibleRuleAvailable), elapsed = successful.map(row => row.elapsedMs).filter(Number.isFinite);
    return { variant, required: requiredVariants.includes(variant), expectedImages: entries.length, presentImages: vr.filter(row => row.present).length,
      missingIds: vr.filter(row => !row.present).map(row => row.id), failedIds: vr.filter(row => row.present && !row.success).map(row => row.id),
      successfulImages: successful.length, sourceTypes: fields,
      detailCoverage: { hits: rubricRows.reduce((sum, row) => sum + row.visibleGroups.hit, 0),
        total: rubricRows.reduce((sum, row) => sum + row.visibleGroups.total, 0), evaluatedIds: rubricRows.map(row => row.id),
        scope: "existing source-informed manual rubric; not independent visual ground truth" },
      reviewedSourceConflict: { evaluatedIds: conflictRows.map(row => row.id), images: conflictRows.filter(row => row.sourceConflictNames.length).length,
        claims: conflictRows.reduce((sum, row) => sum + row.sourceConflictNames.length, 0),
        scope: "only images with an existing reviewed contradiction regex; not all source errors" },
      reviewedHiddenVisible: { evaluatedIds: hiddenRows.map(row => row.id), images: hiddenRows.filter(row => row.hiddenVisibleNames.length).length,
        claims: hiddenRows.reduce((sum, row) => sum + row.hiddenVisibleNames.length, 0),
        scope: "only images with an existing reviewed hidden-ingredient rule" },
      modelCallFailures: vr.reduce((sum, row) => sum + (row.modelCallFailures || 0), 0),
      latencyMs: { sampleCount: elapsed.length, p50: median(elapsed), p95: percentile(elapsed, 0.95),
        softTargetMet: elapsed.length === entries.length && median(elapsed) <= 15000 && percentile(elapsed, 0.95) <= 30000,
        scope: "local recognizer time; excludes phone upload" } };
  });
  const pairs = [];
  for (const entry of entries) for (const variant of variants.filter(value => value !== "legacy")) {
    const base = rowMap.get(`${entry.id}\0legacy`), candidate = rowMap.get(`${entry.id}\0${variant}`), reasons = [];
    if (!base.present || !candidate.present) reasons.push("MISSING_RUN");
    if ((base.present && !base.success) || (candidate.present && !candidate.success)) reasons.push("FAILED_RUN");
    if (base.present && candidate.present) {
      if (!base.modelDigest || base.modelDigest !== candidate.modelDigest || !base.requestedModel || base.requestedModel !== candidate.requestedModel || base.requestedReasoningEffort !== candidate.requestedReasoningEffort) reasons.push("MODEL_MISSING_OR_DIFFERENT");
      if (!HEX.test(base.preparedSha256 || "") || base.preparedSha256 !== candidate.preparedSha256) reasons.push("PREPARED_INPUT_MISSING_OR_DIFFERENT");
      if (base.inputProfile !== candidate.inputProfile || base.inputContext !== candidate.inputContext) reasons.push("INPUT_PROFILE_OR_CONTEXT_DIFFERENT");
      if (base.codeBindingVerified !== true || candidate.codeBindingVerified !== true) reasons.push("SOURCE_CODE_BINDING_MISSING_OR_MISMATCH");
      if (!HEX.test(base.benchmarkSha256 || "") || base.benchmarkSha256 !== candidate.benchmarkSha256) reasons.push("BENCHMARK_MISSING_OR_DIFFERENT");
      if (!manifestSha256 || base.manifestSha256 !== manifestSha256 || candidate.manifestSha256 !== manifestSha256) reasons.push("MANIFEST_MISSING_OR_DIFFERENT");
      if (base.effectiveMode !== "legacy" || candidate.effectiveMode !== variant) reasons.push("MODE_MISSING_OR_MISMATCH");
    }
    pairs.push({ id: entry.id, baseline: "legacy", variant, required: requiredVariants.includes(variant), comparable: !reasons.length, reasons });
  }
  const present = rows.filter(row => row.present && requiredVariants.includes(row.variant)), unique = key => [...new Set(present.map(row => row[key]))];
  const integrity = { codeFingerprintsByVariant: Object.fromEntries(requiredVariants.map(variant => [variant,
    [...new Set(present.filter(row => row.variant === variant).map(row => row.codeFingerprint))]])),
    codeManifestSha256ByVariant: Object.fromEntries(requiredVariants.map(variant => [variant, bindings[variant].manifestSha256])),
    benchmarkSha256s: unique("benchmarkSha256"),
    modelDigests: unique("modelDigest"), requestedModels: unique("requestedModel"), inputProfiles: unique("inputProfile"),
    requestedReasoningEfforts: unique("requestedReasoningEffort"), inputContexts: unique("inputContext") };
  const codeStable = requiredVariants.every(variant => integrity.codeFingerprintsByVariant[variant].length === 1 &&
    integrity.codeFingerprintsByVariant[variant][0] === bindings[variant].codeFingerprint &&
    present.filter(row => row.variant === variant).every(row => row.codeBindingVerified === true));
  const stable = codeStable && Object.entries(integrity).filter(([key]) => !["codeFingerprintsByVariant", "codeManifestSha256ByVariant"].includes(key))
    .every(([key, values]) => values.length === 1 && (["requestedReasoningEfforts", "inputContexts"].includes(key) || (values[0] != null && values[0] !== "")));
  const base = summaries.find(row => row.variant === "legacy"), candidate = summaries.find(row => row.variant === "balanced");
  const sourceComparisons = Object.fromEntries(FIELDS.map(field => {
    const b = base.sourceTypes[field], c = candidate.sourceTypes[field], limit = Math.max(1, Math.floor(c.knownLabels / 2));
    const complete = [b, c].every(value => value.matchesSource + value.conflictsSource + value.abstentions === value.knownLabels);
    return [field, { knownLabels: c.knownLabels, baseline: b, candidate: c, complete,
      maxAbstentions: limit, maxAbstentionsFromBaseline: b.abstentions + b.conflictsSource,
      passed: complete && c.knownLabels > 0 && c.matchesSource >= b.matchesSource && c.conflictsSource <= b.conflictsSource &&
        c.abstentions <= b.abstentions + b.conflictsSource && c.abstentions <= limit }];
  }));
  const detail = { baseline: base.detailCoverage, candidate: candidate.detailCoverage,
    passed: base.detailCoverage.total > 0 && candidate.detailCoverage.total === base.detailCoverage.total && candidate.detailCoverage.hits > base.detailCoverage.hits };
  function compareReviewed(baseCheck, candidateCheck) {
    const applicable = baseCheck.evaluatedIds.length > 0;
    return { applicable, baseline: baseCheck, candidate: candidateCheck,
      passed: !applicable || (JSON.stringify(baseCheck.evaluatedIds) === JSON.stringify(candidateCheck.evaluatedIds) &&
        candidateCheck.images <= baseCheck.images && candidateCheck.claims <= baseCheck.claims) };
  }
  const reviewedConflict = compareReviewed(base.reviewedSourceConflict, candidate.reviewedSourceConflict),
    reviewedHidden = compareReviewed(base.reviewedHiddenVisible, candidate.reviewedHiddenVisible);
  const reasons = [];
  if (!protocolPinned) reasons.push("PROTOCOL_NOT_PINNED");
  if (rows.some(row => requiredVariants.includes(row.variant) && (!row.present || !row.success))) reasons.push("MISSING_OR_FAILED_RUNS");
  if (pairs.some(pair => pair.required && !pair.comparable)) reasons.push("UNCOMPARABLE_PAIRS");
  if (!stable) reasons.push("UNSTABLE_MODEL_CODE_BENCHMARK_OR_PROFILE");
  if (FIELDS.some(field => !sourceComparisons[field].passed)) reasons.push("SOURCE_TYPE_GATE_FAILED");
  if (split === "development" && !detail.passed) reasons.push("DEVELOPMENT_DETAIL_GATE_FAILED");
  if (split === "development" && (!reviewedConflict.passed || !reviewedHidden.passed)) reasons.push("REVIEWED_CONFLICT_GATE_FAILED");
  if (split === "holdout") {
    if (!developmentReport || developmentReport.split !== "development" || !developmentReport.gate?.passed ||
        developmentReport.provenance?.protocolSha256 !== protocolSha256) reasons.push("PASSING_PINNED_DEVELOPMENT_REPORT_REQUIRED");
    else if (JSON.stringify(developmentReport.integrity) !== JSON.stringify(integrity)) reasons.push("DEVELOPMENT_INTEGRITY_DIFFERENT");
  }
  return { schemaVersion: 1, split, requiredVariants, expectedImages: entries.length, variants: summaries, sourceComparisons,
    developmentDetailComparison: split === "development" ? detail : null,
    reviewedConflictComparison: split === "development" ? reviewedConflict : null,
    reviewedHiddenVisibleComparison: split === "development" ? reviewedHidden : null, pairs, rows, integrity,
    gate: { passed: reasons.length === 0, reasons },
    limitations: ["Source consistency compares predictions with official menu text and is not independently verified visual accuracy",
      "Unknown source labels are unscored; failures and missing runs are separate and prevent promotion",
      "Existing development detail and contradiction rules only cover their listed review IDs and are source-informed, not independent ground truth",
      "Estimated component weights determine the existing major-claim heuristic; their uncertainty is not an identity caveat",
      "Each required variant is compared with its own frozen six-file code binding; different baseline and candidate versions are intentional",
      "Per-run fingerprints cover the six benchmark-recorded files; other snapshot files are verified when the evaluator runs, not independently at inference time",
      "p50/p95 are soft local-runner targets and do not establish production latency",
      "Optional compact debug runs are reported but are not part of the legacy-versus-balanced promotion gate",
      "The one-final-holdout rule is procedural; this report cannot prove no other holdout runs exist"] };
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
  const o = parseArgs(process.argv.slice(2));
  if (!o.runs || !o.manifest || !o["type-labels"] || !o.protocol || !o["protocol-sha256"] || !o.output) throw new Error("Required: --runs DIR --manifest FILE --type-labels FILE --protocol FILE --protocol-sha256 HASH --output FILE");
  const root = path.resolve(__dirname, "../.."), protocolPath = path.resolve(o.protocol), protocolBytes = fs.readFileSync(protocolPath), protocol = JSON.parse(protocolBytes);
  const protocolSha256 = hash(protocolBytes), protocolPinned = HEX.test(o["protocol-sha256"]) && protocolSha256 === o["protocol-sha256"];
  if (!protocolPinned) throw new Error("Protocol SHA-256 mismatch or invalid");
  if (protocol.baseline !== "legacy" || protocol.candidate !== "balanced" || protocol.repeat !== 1 ||
      JSON.stringify(protocol.requiredVariants) !== JSON.stringify(DEFAULT_REQUIRED_VARIANTS) ||
      typeof protocol.gate?.reviewedSourceConflict !== "string" || typeof protocol.gate?.reviewedHiddenVisible !== "string" ||
      protocol.gate?.abstentionIncreaseRule !== "at_most_legacy_conflicts" || protocol.gate?.codeBindingRule !== "per_variant_frozen_manifest_v1") throw new Error("Unsupported protocol; use the fixed per-variant binding protocol");
  const codeBindings = Object.fromEntries(protocol.requiredVariants.map(variant => [variant, loadCodeBinding(root, protocol.codeBindings?.[variant], variant)]));
  const manifestPath = path.resolve(o.manifest), typesPath = path.resolve(o["type-labels"]), outputPath = path.resolve(o.output), runsDir = path.resolve(o.runs);
  if (fs.existsSync(outputPath)) throw new Error(`Refusing to overwrite existing output: ${outputPath}`);
  const manifestBytes = fs.readFileSync(manifestPath), typesBytes = fs.readFileSync(typesPath), manifest = JSON.parse(manifestBytes), typeLabels = JSON.parse(typesBytes);
  const manifestSha256 = hash(manifestBytes), typeLabelsSha256 = hash(typesBytes), split = manifest.split;
  if (manifestSha256 !== protocol.artifactHashes?.[`evaluation-${split}-manifest.json`] || typeLabelsSha256 !== protocol.artifactHashes?.[`evaluation-${split}-source-types.json`]) throw new Error("Manifest or source-label SHA-256 differs from pinned protocol");
  const reviewPath = path.resolve(root, protocol.reviewLabelsPath), reviewBytes = fs.readFileSync(reviewPath);
  if (hash(reviewBytes) !== protocol.reviewLabelsSha256) throw new Error("Review-label SHA-256 differs from pinned protocol");
  const auditPath = path.resolve(root, protocol.splitAuditPath);
  if (hash(fs.readFileSync(auditPath)) !== protocol.splitAuditSha256) throw new Error("Split-audit SHA-256 differs from pinned protocol");
  let developmentReport = null, developmentReportPath = null, developmentReportSha256 = null;
  if (o["development-report"]) {
    developmentReportPath = path.resolve(o["development-report"]); const bytes = fs.readFileSync(developmentReportPath);
    developmentReport = JSON.parse(bytes); developmentReportSha256 = hash(bytes);
    if (developmentReport.provenance?.manifestSha256 !== protocol.artifactHashes?.["evaluation-development-manifest.json"] ||
        developmentReport.provenance?.typeLabelsSha256 !== protocol.artifactHashes?.["evaluation-development-source-types.json"] ||
        developmentReport.provenance?.reviewLabelsSha256 !== protocol.reviewLabelsSha256 ||
        developmentReport.provenance?.protocolSha256 !== protocolSha256 ||
        developmentReport.provenance?.evaluatorSha256 !== hash(fs.readFileSync(__filename))) throw new Error("Development report provenance mismatch");
  }
  if (split === "holdout" && (!developmentReport || developmentReport.split !== "development" || developmentReport.gate?.passed !== true)) {
    throw new Error("A passing development report is required before reading holdout runs");
  }
  const files = fs.readdirSync(runsDir).filter(name => name.endsWith(".json")).sort();
  const runs = files.map(name => { const file = path.join(runsDir, name), bytes = fs.readFileSync(file); return { ...JSON.parse(bytes), __path: file, __sha256: hash(bytes) }; });
  const report = summarize({ manifest, reviews: JSON.parse(reviewBytes), typeLabels, runs, manifestSha256, protocolSha256, protocolPinned, developmentReport,
    requiredVariants: protocol.requiredVariants, codeBindings });
  report.generatedAt = new Date().toISOString();
  report.provenance = { protocolPath, protocolSha256, manifestPath, manifestSha256, typeLabelsPath: typesPath, typeLabelsSha256,
    reviewLabelsPath: reviewPath, reviewLabelsSha256: hash(reviewBytes), splitAuditPath: auditPath, splitAuditSha256: protocol.splitAuditSha256,
    runsDir, developmentReportPath, developmentReportSha256, codeBindings, evaluatorSha256: hash(fs.readFileSync(__filename)) };
  fs.mkdirSync(path.dirname(outputPath), { recursive: true });
  fs.writeFileSync(outputPath, JSON.stringify(report, null, 2) + "\n", { flag: "wx" });
  console.log(JSON.stringify({ output: outputPath, split, expectedImages: report.expectedImages, gate: report.gate,
    variants: report.variants.map(({ variant, required, presentImages, failedIds, missingIds, sourceTypes, detailCoverage, reviewedSourceConflict, reviewedHiddenVisible, latencyMs }) =>
      ({ variant, required, presentImages, failedIds, missingIds, sourceTypes, detailCoverage, reviewedSourceConflict, reviewedHiddenVisible, latencyMs })) }));
  if (!report.gate.passed) process.exitCode = 2;
}
if (require.main === module) {
  try { main(); } catch (error) { console.error(error.message); process.exitCode = 1; }
}
module.exports = { summarize, withoutQuantityOnlyCaveats, claimItems, fingerprint, labelMap, loadCodeBinding, codeHashesMatch, BENCHMARK_CODE_FILES };
