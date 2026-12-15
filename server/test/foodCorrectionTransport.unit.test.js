"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const http = require("node:http");
const sharp = require("sharp");
const { normalizeItems } = require("../src/services/foodRecognitionContract");
const { validateRecognitionMeta } = require("../src/services/foodRecognitionValidation");
const protocol = require("../src/services/localVisionPipelineProtocol");
const { runLocalVisionPipeline } = require("../src/services/localVisionPipelineClient");
const ID = "0123456789abcdef", BATCH = "1123456789abcdef";
const clone = value => JSON.parse(JSON.stringify(value));
function meta() {
  return { version: 1, mode: "correct", preprocessing: { applied: false },
    passes: [{ pass: "recognize", elapsedMs: 10 }, { pass: "correct", elapsedMs: 5, maxTokens: 700 }],
    detail: { attempted: false, accepted: false, reason: "DISABLED" },
    correction: { attempted: true, accepted: true, action: "VISUAL_REVISION", reason: "STAPLE_SHAPE_REVISION",
      itemId: ID, before: "鸡肉饭", after: "鸡肉面", candidate: "noodles", elapsedMs: 5,
      crop: { left: 1, top: 1, width: 20, height: 20 } } };
}
const check = value => validateRecognitionMeta(value, () => { throw new Error("invalid"); });
test("correction metadata distinguishes an applied prediction from an abstention", () => {
  assert.doesNotThrow(() => check(meta()));
  const value = meta();
  Object.assign(value.correction, { accepted: false, action: "GENERALIZED", reason: "CONFLICT_ABSTAINED", after: "肉排" });
  assert.doesNotThrow(() => check(value));
});
test("balanced mode reuses correction transport without relaxing metadata constraints", () => {
  const value = meta(); value.mode = "balanced";
  assert.doesNotThrow(() => check(value));
  value.correction.action = "GENERALIZED";
  assert.throws(() => check(value));
});
for (const [label, mutate] of [
  ["third model call", m => m.passes.push({ pass: "locate", elapsedMs: 2 })],
  ["abstention counted as accepted", m => { m.correction.action = "GENERALIZED"; }],
  ["revision not attempted", m => { m.correction.attempted = false; }],
  ["foreign mode", m => { m.mode = "compact"; }],
  ["injected output path", m => { m.correction.path = "/tmp/untrusted"; }],
  ["invalid crop", m => { m.correction.crop.width = 0; }],
  ["oversized name", m => { m.correction.after = "a".repeat(51); }],
  ["non-finite timing", m => { m.correction.elapsedMs = Infinity; }]
]) test(`correction transport rejects ${label}`, () => {
  const value = meta(); mutate(value); assert.throws(() => check(value));
});

test("correction crosses the actual local HTTP client and stays immutable without stale nutrition", async t => {
  const bytes = await sharp({ create: { width: 32, height: 32, channels: 3, background: "white" } }).jpeg().toBuffer();
  const items = normalizeItems([{ itemId: ID, name: "鸡肉面", grams: 200, box: [0.1, 0.1, 0.9, 0.9],
    kcalPer100g: null, protein: null, fat: null, carb: null, components: [], componentCoverage: "partial" }], { withBoxes: true, source: "image" });
  items[0].itemId = ID;
  let requests = 0;
  const server = http.createServer(async (req, res) => {
    requests++;
    const chunks = []; for await (const chunk of req) chunks.push(chunk);
    const job = protocol.validateRequest(JSON.parse(Buffer.concat(chunks)));
    const header = { version: 2, batchId: job.batchId, imageSha256: job.imageSha256 };
    res.writeHead(200, { "content-type": "application/x-ndjson" });
    res.write(JSON.stringify({ ...header, type: "recognized", recognized: { source: "image", items, recognitionMeta: meta() } }) + "\n");
    res.end(JSON.stringify({ ...header, type: "complete", segmentation: { status: "unavailable", reason: "NO_USABLE_LOCATION",
      items: items.map(item => ({ itemId: item.itemId, status: "unavailable", reason: "NO_USABLE_LOCATION" })) }, assets: [] }) + "\n");
  });
  await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
  t.after(() => new Promise(resolve => { server.closeAllConnections(); server.close(resolve); }));
  const result = await runLocalVisionPipeline({ profile: "food", operation: "analyze-segment", imageBuffer: bytes,
    imageMime: "image/jpeg", batchId: BATCH, remoteToken: "fixture_token_" + "a".repeat(40), totalTimeoutMs: 2000,
    remoteUrl: `http://127.0.0.1:${server.address().port}/pipeline` });
  assert.equal(requests, 1);
  assert.deepEqual(result.recognized.recognitionMeta, meta());
  assert.equal(result.recognized.items[0].itemId, ID);
  assert.equal(result.recognized.items[0].protein, null);
  assert.equal(result.recognized.items[0].kcalPer100g, null);
  assert.ok(Object.isFrozen(result.recognized.recognitionMeta.correction));
  assert.equal(result.assets.length, 0);
  assert.equal(clone(result.recognized).items[0].name, "鸡肉面");
});
