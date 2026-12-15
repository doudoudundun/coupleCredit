"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const { assessSourceType } = require("../scripts/evaluate-food-correction.cjs");
const { summarize, claimItems, loadCodeBinding, BENCHMARK_CODE_FILES } = require("../scripts/evaluate-food-balanced.cjs");

const sha = digit => digit.repeat(64);
const manifest = { split: "development", items: [
  { id: "a", sha256: sha("1") }, { id: "b", sha256: sha("2") }, { id: "c", sha256: sha("3") }
] };
const typeLabels = { split: "development", labels: [
  { id: "a", imageSha256: sha("1"), targets: { staple: { value: "rice", rationale: "menu" }, meat: { value: "chicken", rationale: "menu" } } },
  { id: "b", imageSha256: sha("2"), targets: { staple: { value: "noodles", rationale: "menu" }, meat: { value: "pork", rationale: "menu" } } },
  { id: "c", imageSha256: sha("3"), targets: { staple: { value: "unknown", rationale: "not claimed" }, meat: { value: "unknown", rationale: "hidden" } } }
] };
const reviews = { labels: { a: { visibleGroups: { rice: "米饭", chicken: "鸡肉" } } } };
const manifestSha256 = sha("4"), protocolSha256 = sha("5");
const codeHashes = digit => Object.fromEntries(BENCHMARK_CODE_FILES.map(name => [name, sha(digit)]));
const codeBindings = {
  legacy: { manifestPath: "synthetic/b2/manifest.json", manifestSha256: sha("8"), codeHashes: codeHashes("c") },
  balanced: { manifestPath: "synthetic/b3/manifest.json", manifestSha256: sha("9"), codeHashes: codeHashes("7") }
};

function run(id, variant) {
  let items = id === "a" ? [{ name: "鸡肉盖饭", grams: 300 }] : id === "b" ? [{ name: "猪肉面条", grams: 300 }] : [{ name: "肉", grams: 100 }];
  if (id === "a" && variant === "balanced") items = [{ name: "鸡肉盖饭", grams: 300, portion: { notes: "鸡肉重量待确认" },
    components: [{ name: "米饭", grams: 150 }, { name: "鸡肉", grams: 100 }] }];
  const img = manifest.items.find(entry => entry.id === id);
  return { id, variant, repeat: 1, requestedModel: "local:model", modelDigest: sha("a"), requestedReasoningEffort: null,
    effectiveMode: variant, benchmarkSha256: sha("b"), codeHashes: codeHashes(variant === "balanced" ? "7" : "c"), manifestSha256,
    image: { sha256: img.sha256, preparedSha256: sha(id === "a" ? "d" : id === "b" ? "e" : "f") },
    inputProfile: "server1024", inputContext: null, elapsedMs: 1000,
    result: { items, recognitionMeta: { mode: variant } }, calls: [{ status: 200 }] };
}
function options() {
  return { manifest, typeLabels, reviews, manifestSha256, protocolSha256, protocolPinned: true, codeBindings,
    runs: manifest.items.flatMap(({ id }) => ["legacy", "compact", "balanced"].map(variant => run(id, variant))) };
}

test("quantity uncertainty does not hide an explicit food identity, but real identity caveats do", () => {
  const label = { targets: { meat: { value: "chicken" } } };
  const claim = item => assessSourceType(claimItems([item]), label, "meat");
  assert.equal(claim({ name: "鸡肉份量待确认", grams: 100 }).outcome, "matches_source");
  assert.equal(claim({ name: "鸡肉", grams: 100, portion: { notes: "鸡肉重量不确定" } }).outcome, "matches_source");
  assert.equal(claim({ name: "鸡肉", grams: 100, notes: "肉种待确认，份量待确认" }).outcome, "abstain");
  assert.equal(claim({ name: "鸡肉", grams: 100, notes: "鸡肉重量不确定，但可能是猪肉" }).outcome, "abstain");
  assert.equal(claim({ name: "肉片", grams: 100 }).outcome, "abstain");
  const fish = { targets: { meat: { value: "fish" } } };
  assert.equal(assessSourceType(claimItems([{ name: "cod", grams: 100 }]), fish, "meat").outcome, "matches_source");
});

test("complete same-image runs pass only with preserved source coverage and improved reviewed details", () => {
  const report = summarize(options());
  assert.equal(report.gate.passed, true);
  assert.ok(report.pairs.filter(pair => pair.required).every(pair => pair.comparable));
  assert.notEqual(report.integrity.codeFingerprintsByVariant.legacy[0], report.integrity.codeFingerprintsByVariant.balanced[0]);
  assert.equal(report.sourceComparisons.staple.baseline.matchesSource, 2);
  assert.equal(report.sourceComparisons.staple.candidate.matchesSource, 2);
  assert.equal(report.sourceComparisons.meat.candidate.matchesSource, 2);
  assert.equal(report.sourceComparisons.meat.candidate.unknownSourceUnscored, 1);
  assert.equal(report.rows.find(row => row.id === "a" && row.variant === "balanced").sourceTypeAssessment.staple.visibilityVerified, false);
  assert.ok(report.developmentDetailComparison.candidate.hits > report.developmentDetailComparison.baseline.hits);
});

test("compact is optional, but its incomplete and failed debug runs remain visible", () => {
  const input = options();
  input.runs = input.runs.filter(row => !(row.id === "b" && row.variant === "compact"));
  const failed = input.runs.find(row => row.id === "a" && row.variant === "compact");
  failed.result = null; failed.error = { code: "DEBUG_FAILURE" };
  const report = summarize(input), compact = report.variants.find(row => row.variant === "compact");
  assert.equal(report.gate.passed, true);
  assert.equal(compact.required, false);
  assert.deepEqual(compact.failedIds, ["a"]);
  assert.deepEqual(compact.missingIds, ["b"]);
  assert.ok(report.pairs.find(pair => pair.id === "a" && pair.variant === "compact").reasons.includes("FAILED_RUN"));
});

test("different frozen baseline and candidate code is allowed, but every row must match its own binding", () => {
  const valid = summarize(options());
  assert.equal(valid.gate.passed, true);
  assert.ok(valid.rows.filter(row => row.present && row.variant !== "compact").every(row => row.codeBindingVerified));
  for (const mutation of [
    row => { row.codeHashes = codeHashes("c"); },
    row => { delete row.codeHashes[BENCHMARK_CODE_FILES[0]]; },
    row => { row.codeHashes["unexpected.js"] = sha("0"); },
    row => { row.codeHashes[BENCHMARK_CODE_FILES[1]] = sha("0"); }
  ]) {
    const input = options(), row = input.runs.find(item => item.id === "a" && item.variant === "balanced");
    mutation(row);
    const report = summarize(input), pair = report.pairs.find(item => item.id === "a" && item.variant === "balanced");
    assert.equal(report.rows.find(item => item.id === "a" && item.variant === "balanced").codeBindingVerified, false);
    assert.ok(pair.reasons.includes("SOURCE_CODE_BINDING_MISSING_OR_MISMATCH"));
    assert.equal(report.gate.passed, false);
  }
  assert.throws(() => summarize({ ...options(), codeBindings: {} }), /Invalid code binding/);
});

test("snapshot manifest binds every tracked file to its bytes and all six benchmark files", () => {
  const fs = require("node:fs"), os = require("node:os"), path = require("node:path"), crypto = require("node:crypto");
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "balanced-code-binding-"));
  const digest = bytes => crypto.createHash("sha256").update(bytes).digest("hex");
  try {
    const files = [...BENCHMARK_CODE_FILES, "other-service.js"].map(name => {
      const relative = `server/src/services/${name}`, bytes = Buffer.from(`source ${name}`), file = path.join(dir, relative);
      fs.mkdirSync(path.dirname(file), { recursive: true }); fs.writeFileSync(file, bytes);
      return { path: relative, sha256: digest(bytes) };
    });
    const manifestPath = path.join(dir, "manifest.json"), manifestBytes = Buffer.from(JSON.stringify({ files }));
    fs.writeFileSync(manifestPath, manifestBytes);
    const spec = { manifestPath, manifestSha256: digest(manifestBytes) }, binding = loadCodeBinding(dir, spec, "legacy");
    assert.equal(binding.filesVerified, 7);
    assert.equal(Object.keys(binding.codeHashes).length, 6);
    fs.writeFileSync(path.join(dir, files[6].path), "changed");
    assert.throws(() => loadCodeBinding(dir, spec, "legacy"), /Frozen code file SHA-256 mismatch/);
    assert.throws(() => loadCodeBinding(dir, { ...spec, manifestSha256: sha("0") }, "legacy"), /Code manifest SHA-256 mismatch/);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test("existing reviewed conflict and hidden-ingredient regressions block promotion within their scope", () => {
  const input = options(); input.reviews = structuredClone(reviews);
  input.reviews.labels.a.contradictoryNames = "洋葱";
  input.reviews.labels.a.mustNotClaimVisible = "胡萝卜";
  const candidate = input.runs.find(row => row.id === "a" && row.variant === "balanced");
  candidate.result.items[0].components.push({ name: "洋葱", grams: 20 }, { name: "胡萝卜", grams: 20, basis: "visible" });
  const report = summarize(input);
  assert.deepEqual(report.reviewedConflictComparison.candidate.evaluatedIds, ["a"]);
  assert.equal(report.reviewedConflictComparison.candidate.claims, 1);
  assert.equal(report.reviewedHiddenVisibleComparison.candidate.claims, 1);
  assert.ok(report.gate.reasons.includes("REVIEWED_CONFLICT_GATE_FAILED"));
});

test("failed or missing runs, changed inputs and wrong effective modes cannot be hidden", () => {
  const input = options(), failed = input.runs.find(row => row.id === "b" && row.variant === "balanced");
  failed.result = null; failed.error = { code: "VISION_TIMEOUT" };
  input.runs = input.runs.filter(row => !(row.id === "c" && row.variant === "compact"));
  input.runs.find(row => row.id === "a" && row.variant === "compact").image.preparedSha256 = sha("9");
  input.runs.find(row => row.id === "b" && row.variant === "compact").effectiveMode = "legacy";
  const report = summarize(input);
  assert.equal(report.gate.passed, false);
  assert.deepEqual(report.variants.find(v => v.variant === "balanced").failedIds, ["b"]);
  assert.deepEqual(report.variants.find(v => v.variant === "compact").missingIds, ["c"]);
  assert.ok(report.pairs.find(p => p.id === "a" && p.variant === "compact").reasons.includes("PREPARED_INPUT_MISSING_OR_DIFFERENT"));
  assert.ok(report.pairs.find(p => p.id === "b" && p.variant === "compact").reasons.includes("MODE_MISSING_OR_MISMATCH"));
  assert.equal(report.variants.find(v => v.variant === "balanced").sourceTypes.meat.abstentions, 0);
});

test("genericizing too many claims or introducing source conflicts fails the gate", () => {
  const input = options();
  for (const row of input.runs.filter(row => row.variant === "balanced" && ["a", "b"].includes(row.id))) row.result.items = [{ name: "肉", grams: 100 }];
  let report = summarize(input);
  assert.equal(report.sourceComparisons.meat.candidate.abstentions, 2);
  assert.equal(report.sourceComparisons.meat.maxAbstentions, 1);
  assert.equal(report.sourceComparisons.meat.passed, false);
  const again = options();
  again.runs.find(row => row.id === "a" && row.variant === "balanced").result.items = [{ name: "鸭肉盖饭", grams: 100 }];
  report = summarize(again);
  assert.equal(report.sourceComparisons.meat.candidate.conflictsSource, 1);
  assert.equal(report.gate.passed, false);
});

test("multiple source conflicts can become abstentions without losing source matches", () => {
  const input = options();
  input.manifest = structuredClone(manifest); input.typeLabels = structuredClone(typeLabels);
  input.manifest.items.push({ id: "d", sha256: sha("6") });
  input.typeLabels.labels.find(label => label.id === "c").targets = {
    staple: { value: "rice", rationale: "menu" }, meat: { value: "chicken", rationale: "menu" } };
  input.typeLabels.labels.push({ id: "d", imageSha256: sha("6"), targets: {
    staple: { value: "rice", rationale: "menu" }, meat: { value: "chicken", rationale: "menu" } } });
  input.runs = input.runs.filter(row => row.variant !== "compact");
  for (const variant of ["legacy", "balanced"]) {
    const b = input.runs.find(row => row.id === "b" && row.variant === variant);
    const c = input.runs.find(row => row.id === "c" && row.variant === variant);
    b.result.items = [{ name: variant === "legacy" ? "鸭肉面条" : "肉面条", grams: 300 }];
    c.result.items = [{ name: variant === "legacy" ? "鸭肉盖饭" : "肉盖饭", grams: 300 }];
    const d = run("a", variant); d.id = "d"; d.image.sha256 = sha("6"); d.result.items = [{ name: "鸡肉盖饭", grams: 300 }];
    input.runs.push(d);
  }
  const report = summarize(input), comparison = report.sourceComparisons.meat;
  assert.equal(comparison.baseline.matchesSource, 2);
  assert.equal(comparison.baseline.conflictsSource, 2);
  assert.equal(comparison.candidate.matchesSource, 2);
  assert.equal(comparison.candidate.conflictsSource, 0);
  assert.equal(comparison.candidate.abstentions, 2);
  assert.equal(comparison.maxAbstentions, 2);
  assert.equal(comparison.maxAbstentionsFromBaseline, 2);
  assert.equal(comparison.passed, true);
  assert.equal(report.gate.passed, true);
});

test("duplicate, extra-repeat, foreign, and mismatched-label records fail closed", () => {
  let input = options(); input.runs.push(input.runs[0]);
  assert.throws(() => summarize(input), /Duplicate run/);
  input = options(); input.runs.push({ ...input.runs[0], repeat: 2 });
  assert.throws(() => summarize(input), /Unexpected repeat/);
  input = options(); input.runs.push({ ...input.runs[0], id: "other" });
  assert.throws(() => summarize(input), /invalid or foreign/);
  input = options(); input.typeLabels = structuredClone(typeLabels); input.typeLabels.labels[0].imageSha256 = sha("0");
  assert.throws(() => summarize(input), /label image SHA-256 mismatch/);
  input = options(); input.typeLabels = structuredClone(typeLabels); input.typeLabels.labels.pop();
  assert.throws(() => summarize(input), /Missing source-type labels/);
});

test("holdout needs a passing development report with the same pinned protocol and runtime", () => {
  const dev = summarize(options()); dev.provenance = { protocolSha256 };
  const input = options(); input.manifest = { ...manifest, split: "holdout" }; input.typeLabels = { ...typeLabels, split: "holdout" };
  let result = summarize(input);
  assert.ok(result.gate.reasons.includes("PASSING_PINNED_DEVELOPMENT_REPORT_REQUIRED"));
  result = summarize({ ...input, developmentReport: dev });
  assert.equal(result.gate.passed, true);
  const changed = structuredClone(dev); changed.integrity.modelDigests = [sha("9")];
  result = summarize({ ...input, developmentReport: changed });
  assert.ok(result.gate.reasons.includes("DEVELOPMENT_INTEGRITY_DIFFERENT"));
  const changedVersion = structuredClone(dev); changedVersion.integrity.codeFingerprintsByVariant.balanced = [sha("0")];
  result = summarize({ ...input, developmentReport: changedVersion });
  assert.ok(result.gate.reasons.includes("DEVELOPMENT_INTEGRITY_DIFFERENT"));
});
