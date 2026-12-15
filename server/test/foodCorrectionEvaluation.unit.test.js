"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const { scoreRun, summarize, extractMainClaim, assessSourceType, isUnknownName } = require("../scripts/evaluate-food-correction.cjs");

const manifest = { items: [{ id: "a", sha256: "sha-a" }, { id: "b", sha256: "sha-b" }] };
const reviews = { labels: { a: { visibleGroups: { rice: "米饭", egg: "鸡蛋" }, contradictoryNames: "鸭肉" },
  b: { visibleGroups: { bao: "包" }, mustNotClaimVisible: "猪肉" } } };
const typeLabels = { labels: [{ id: "a", imageSha256: "sha-a", targets: {
  staple: { value: "rice", rationale: "source claims rice" }, meat: { value: "chicken", rationale: "source claims chicken" } } },
{ id: "b", imageSha256: "sha-b", targets: {
  staple: { value: "unknown", rationale: "unscored" }, meat: { value: "pork", rationale: "filling is only a source claim" } } }] };
function run(id, variant, items, extra = {}) {
  return { id, variant, repeat: 1, modelDigest: "model-sha", requestedModel: "model:1", elapsedMs: 2000,
    inputProfile: "server1024", inputContext: null, image: { sha256: `sha-${id}`, preparedSha256: `prepared-${id}` },
    result: { items, recognitionMeta: { mode: variant } }, ...extra };
}

test("source conflict, visibility rubric, unknown, and hidden filling remain separate", () => {
  const row = scoreRun(run("a", "compact", [{ name: "鸭肉", grams: 100 }, { name: "米饭", grams: 100 },
    { name: "肉片", grams: 50 }, { name: "未知配菜", grams: 30 }]), reviews.labels.a, typeLabels.labels[0]);
  assert.deepEqual(row.visibleGroups.matched, ["rice"]);
  assert.deepEqual(row.visibleGroups.unmatched, ["egg"]);
  assert.deepEqual(row.sourceConflictNames, ["鸭肉"]);
  assert.deepEqual(row.genericNames, ["肉片"]);
  assert.deepEqual(row.explicitUnknownNames, ["未知配菜"]);
  assert.equal(row.sourceTypeAssessment.meat.outcome, "conflicts_source");
  assert.equal(row.sourceTypeAssessment.staple.outcome, "matches_source");
  const hidden = scoreRun(run("b", "compact", [{ name: "小笼包", grams: 100,
    components: [{ name: "猪肉馅", basis: "visible", grams: 50 }] }]), reviews.labels.b, typeLabels.labels[1]);
  assert.deepEqual(hidden.hiddenVisibleNames, ["猪肉馅"]);
  assert.equal(hidden.sourceTypeAssessment.staple.outcome, "unscored");
  assert.equal(hidden.sourceTypeAssessment.meat.outcome, "matches_source");
});

test("uncertainty, negation, soup, inferred ingredients and mixed main claims abstain", () => {
  const claim = (name, field = "meat") => extractMainClaim([{ name, grams: 100 }], field).prediction;
  assert.equal(claim("鸡蛋炒饭"), null);
  assert.equal(claim("鸭蛋"), null);
  assert.equal(claim("鱼香肉丝盖饭"), null);
  assert.equal(claim("牛肉汤"), null);
  assert.equal(claim("猪肉待确认"), null);
  assert.equal(claim("不含猪肉"), null);
  assert.equal(claim("可能是鸡肉炒饭", "staple"), null);
  assert.equal(claim("面皮", "staple"), null);
  assert.equal(extractMainClaim([{ name: "肉排饭", grams: 300,
    components: [{ name: "猪肉", grams: 100, basis: "inferred" }] }], "meat").prediction, null);
  assert.equal(extractMainClaim([{ name: "米饭", grams: 150 }, { name: "面条", grams: 150 }], "staple").prediction, null);
  assert.equal(assessSourceType([{ name: "炒饭", grams: 100 }], { targets: { staple: { value: "unknown" } } }, "staple").outcome, "unscored");
});

test("failed runs do not count as omitted visible groups or source abstentions", () => {
  const failed = run("b", "compact", null, { result: null, error: { code: "VISION_TIMEOUT" } });
  const report = summarize({ manifest, reviews, typeLabels, runs: [run("a", "compact", [{ name: "米饭", grams: 100 }]), failed] });
  const row = report.variants[0];
  assert.equal(row.failedImages, 1);
  assert.equal(row.explicitDetailCoverage.total, 2);
  assert.equal(row.explicitDetailCoverage.omittedFromDenominator, 1);
  assert.equal(row.sourceTypes.meat.abstentions, 1);
  assert.equal(row.sourceTypes.meat.unlabelledOrFailedImages, 1);
  assert.equal(report.rows.find(item => item.id === "b").visibleGroups, null);
});

test("repeat runs do not inflate independent images and missing inputs remain explicit", () => {
  const repeat = { ...run("a", "compact", [{ name: "米饭", grams: 100 }]), repeat: 2 };
  const report = summarize({ manifest, reviews, typeLabels, runs: [run("a", "compact", [{ name: "米饭", grams: 100 }]), repeat] });
  assert.equal(report.variants[0].expectedImages, 2);
  assert.equal(report.variants[0].presentImages, 1);
  assert.deepEqual(report.variants[0].missingIds, ["b"]);
  assert.equal(report.ignoredOtherRepeats.length, 1);
});

test("duplicate images and runs, mismatched image identity or profiles fail closed", () => {
  const duplicateRun = run("a", "compact", []);
  assert.throws(() => summarize({ manifest, reviews, runs: [duplicateRun, duplicateRun] }), /Duplicate run/);
  assert.throws(() => summarize({ manifest: { items: [{ id: "a", sha256: "same" }, { id: "b", sha256: "same" }] }, reviews, runs: [] }), /Duplicate image bytes/);
  assert.throws(() => summarize({ manifest, reviews, runs: [{ ...duplicateRun, image: { sha256: "wrong" } }] }), /mismatches manifest/);
  assert.throws(() => summarize({ manifest, reviews, runs: [duplicateRun, { ...run("b", "compact", []), inputProfile: "original" }] }), /Mixed input profiles/);
});

test("pairing requires same image, prepared bytes, model digest, context and selected mode", () => {
  const base = run("a", "compact", []), candidate = run("a", "correct", []);
  assert.equal(summarize({ manifest, reviews, runs: [base, candidate] }).pairings[0].comparable, true);
  const altered = { ...candidate, modelDigest: "other", image: { ...candidate.image, preparedSha256: "other" }, inputContext: "hint" };
  assert.deepEqual(summarize({ manifest, reviews, runs: [base, altered] }).pairings[0].reasons,
    ["MODEL_DIGEST_MISSING_OR_DIFFERENT", "PREPARED_INPUT_MISSING_OR_DIFFERENT", "INPUT_CONTEXT_DIFFERENT"]);
  const unknownMode = { ...candidate, result: { items: [] } };
  assert.ok(summarize({ manifest, reviews, runs: [base, unknownMode] }).pairings[0].reasons.includes("MODE_MISSING_OR_MISMATCH"));
});

test("reports source changes during a variant and does not conceal missing runtime mode", () => {
  const a = { ...run("a", "compact", []), codeHashes: { "engine.js": "one" }, result: { items: [] } };
  const b = { ...run("b", "compact", []), codeHashes: { "engine.js": "two" } };
  const summary = summarize({ manifest, reviews, runs: [a, b] }).variants[0];
  assert.equal(summary.sourceCodeChangedDuringVariant, true);
  assert.equal(summary.sourceCodeFingerprints.length, 2);
  assert.deepEqual(summary.modeUnverifiedIds, ["a"]);
});

test("pending-confirmation wording is counted as unknown", () => {
  for (const name of ["鸡肉和主食待确认", "鸡肉待核实", "肉類待確認", "肉类待核實", "鸡肉看不清", "可能是猪肉"]) {
    assert.equal(isUnknownName(name), true, name);
  }
  assert.equal(isUnknownName("鸡肉"), false);
  const row = scoreRun(run("a", "correct", [{ name: "鸡肉和主食待确认", grams: 250 }]), reviews.labels.a);
  assert.deepEqual(row.explicitUnknownNames, ["鸡肉和主食待确认"]);
});

test("generic parent identity or weight notes do not erase separately explicit visible components", () => {
  const item = { name: "鸡肉和主食待确认", grams: 250,
    portion: { notes: "身份待确认，份量沿用原估计" },
    components: [{ name: "鸡肉", grams: 100, basis: "visible" }, { name: "主食待确认", grams: 150, basis: "visible" }] };
  assert.equal(extractMainClaim([item], "meat").prediction, "chicken");
  assert.equal(extractMainClaim([item], "staple").prediction, null);
  const ownUncertain = { ...item, components: [{ name: "鸡肉待确认", grams: 100, basis: "visible" }] };
  assert.equal(extractMainClaim([ownUncertain], "meat").prediction, null);
  const ownNoteUncertain = { ...item, components: [{ name: "鸡肉", grams: 100, basis: "visible", notes: "肉种待确认" }] };
  assert.equal(extractMainClaim([ownNoteUncertain], "meat").prediction, null);
  const inferred = { ...item, components: [{ name: "鸡肉", grams: 100, basis: "inferred" }] };
  assert.equal(extractMainClaim([inferred], "meat").prediction, null);
  const parentSpecific = { ...item, portion: { notes: "肉种待确认" } };
  assert.equal(extractMainClaim([parentSpecific], "meat").prediction, null);
  const otherField = { ...item, portion: { notes: "主食待确认" } };
  assert.equal(extractMainClaim([otherField], "meat").prediction, "chicken");
  const weightOnly = { name: "鸡肉", grams: 100, portion: { notes: "份量待确认" } };
  assert.equal(extractMainClaim([weightOnly], "meat").prediction, "chicken");
});

test("correction behavior reports attempts, revisions, generalizations and overlap without implying correctness", () => {
  const caseManifest = { items: ["a", "b", "c", "d", "e"].map(id => ({ id, sha256: `sha-${id}` })) };
  const cases = [
    { id: "a", attempted: true, accepted: true, action: "VISUAL_REVISION", reason: "VISUAL_REVISION" },
    { id: "b", attempted: true, accepted: false, action: "GENERALIZED", reason: "UNCERTAIN_ABSTAINED" },
    { id: "c", attempted: true, accepted: true, action: "VISUAL_REVISION", reason: "VISUAL_REVISION_WITH_ABSTENTION" },
    { id: "d", attempted: false, accepted: false, action: "NONE", reason: "LOCATION_PRIORITY" }
  ];
  const runs = cases.map(({ id, ...correction }) => run(id, "correct", [],
    { result: { items: [], recognitionMeta: { mode: "correct", correction } } }));
  // An attempted failure must stay visible as a failure, not a successful action.
  runs.push(run("e", "correct", [], { result: null, error: { code: "VISION_TIMEOUT" } }));
  const summary = summarize({ manifest: caseManifest, reviews: { labels: {} }, runs }).variants[0];
  assert.deepEqual({ ...summary.correctionBehavior, scope: undefined }, {
    metadataImages: 4, correctionAttempts: 3, appliedVisualRevisions: 2, generalizedImages: 2,
    mixedRevisionAndAbstention: 1, denominatorImages: 4, scope: undefined
  });
  assert.match(summary.correctionBehavior.scope, /not a count of correct predictions/);
  assert.match(summary.correctionBehavior.scope, /includes mixedRevisionAndAbstention/);
  assert.equal(summary.failedImages, 1);
});
