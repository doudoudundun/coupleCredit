"use strict";

// All model work here is an explicit fixture or a sleeping Node process, never real inference.
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const http = require("node:http");
const zlib = require("node:zlib");
const vm = require("node:vm");
const { EventEmitter } = require("node:events");
const { PassThrough } = require("node:stream");
const { spawn, execFileSync } = require("node:child_process");
const protocol = require("../src/services/foodVisualRemoteProtocol");
const { createSegmenter, MAX_ACTIVE, MAX_QUEUED } = require("../src/services/foodVisualSegmentation");
const { createFoodVisualServer, parseArgs } = require("../scripts/food-visual-daemon");

const TOKEN = "unit_test_token_" + "a".repeat(40);
const ID = "0123456789abcdef", OTHER = "fedcba9876543210", BATCH = "0011223344556677";
const ROOT = path.resolve(__dirname, "../../output/food-nosh-redesign-20261029");
fs.mkdirSync(ROOT, { recursive: true });
const TEMP = fs.mkdtempSync(path.join(ROOT, "remote-visual-unit-"));
test.after(() => fs.rmSync(TEMP, { recursive: true, force: true }));
const clone = value => JSON.parse(JSON.stringify(value));
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
async function until(predicate, timeout = 2500) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) { if (predicate()) return; await delay(10); }
  assert.fail("Fixture did not reach its expected state");
}
function directory() { return fs.mkdtempSync(path.join(TEMP, "case-")); }
function chunk(type, bytes) {
  const body = Buffer.concat([Buffer.from(type), bytes]);
  const result = Buffer.alloc(bytes.length + 12);
  result.writeUInt32BE(bytes.length); body.copy(result, 4); result.writeUInt32BE(protocol.crc32(body), result.length - 4);
  return result;
}
function png(color = 120, width = 16, height = 16) {
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(width); ihdr.writeUInt32BE(height, 4); ihdr[8] = 8; ihdr[9] = 6;
  const raw = Buffer.alloc((width * 4 + 1) * height);
  for (let y = 4; y < height - 4; y++) for (let x = 4; x < width - 4; x++) {
    const index = y * (width * 4 + 1) + 1 + x * 4;
    raw[index] = color; raw[index + 1] = 90; raw[index + 2] = 30;
    raw[index + 3] = x === 4 || y === 4 ? 128 : 255; // Existing worker feathering must remain legal.
  }
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk("IHDR", ihdr), chunk("IDAT", zlib.deflateSync(raw)), chunk("IEND", Buffer.alloc(0))]);
}
function items(two = false) {
  const list = [{ itemId: ID, name: "unit fixture food", kcal: 123, box: [0.2, 0.2, 0.8, 0.8] }];
  if (two) list.push({ itemId: OTHER, name: "second fixture food", kcal: 45, box: [0.1, 0.1, 0.9, 0.9] });
  return list;
}
function request(two = false) {
  const image = png();
  return { version: 1, batchId: BATCH, imageBase64: image.toString("base64"), imageSha256: protocol.hash(image), items: items(two), timeoutMs: 2000 };
}
function visual(job, item) {
  return { version: 1, status: "ready", source: "efficientsam_ti", box: item.box, anchor: { x: 0.5, y: 0.5 },
    contours: [[{ x: 0.25, y: 0.25 }, { x: 0.75, y: 0.25 }, { x: 0.75, y: 0.75 }, { x: 0.25, y: 0.75 }]],
    cutoutUrl: "/uploads/mealv_" + job.batchId + "_" + item.itemId + ".png", imageWidth: 16, imageHeight: 16, maskAreaRatio: 0.25 };
}
function reply(job) {
  return { version: 1, imageSha256: job.imageSha256,
    payload: { ok: true, visual: { status: "ready", reason: null, model: "efficientsam_ti", encodeMs: 1, elapsedMs: 2 },
      items: job.items.map(item => ({ itemId: item.itemId, name: item.name, kcal: item.kcal, status: "ready", visual: visual(job, item), decodeMs: 1 })),
      imageWidth: 16, imageHeight: 16 },
    assets: job.items.map((item, index) => { const bytes = png(120 + index); return { itemId: item.itemId, pngBase64: bytes.toString("base64"), sha256: protocol.hash(bytes) }; }) };
}
function options(job = request()) {
  const dir = directory(), imagePath = path.join(dir, "image.png"), outputDir = path.join(dir, "uploads");
  fs.writeFileSync(imagePath, Buffer.from(job.imageBase64, "base64"));
  return { imagePath, outputDir, batchId: job.batchId, items: job.items, remoteToken: TOKEN, timeoutMs: job.timeoutMs };
}
async function listen(server) {
  await new Promise((resolve, reject) => { server.once("error", reject); server.listen(0, "127.0.0.1", resolve); });
  return "http://127.0.0.1:" + server.address().port + "/segment";
}
async function mockServer(t, handler) {
  const server = http.createServer(handler); const url = await listen(server);
  t.after(async () => { server.closeAllConnections?.(); await new Promise(resolve => server.close(resolve)); });
  return url;
}
async function body(request) { const chunks = []; for await (const chunk of request) chunks.push(chunk); return JSON.parse(Buffer.concat(chunks).toString()); }
async function fixtureDaemon(t, extra = {}) {
  const workDir = directory(); let calls = 0;
  const segment = async options => {
    calls++;
    assert.equal(options.remoteUrl, null); assert.equal(options.annotatedPath, null); assert.equal(options.keepLocalPaths, false);
    const job = { batchId: options.batchId, items: options.items, imageSha256: protocol.hash(fs.readFileSync(options.imagePath)) };
    const value = reply(job);
    for (const asset of value.assets) fs.writeFileSync(path.join(options.outputDir, "mealv_" + job.batchId + "_" + asset.itemId + ".png"), Buffer.from(asset.pngBase64, "base64"));
    return value.payload;
  };
  const server = createFoodVisualServer({ token: TOKEN, workDir, segment, ...extra });
  const url = await listen(server);
  t.after(() => server.stop());
  return { server, url, workDir, calls: () => calls };
}
function post(url, job, token = TOKEN) { return fetch(url, { method: "POST", headers: { authorization: "Bearer " + token, "content-type": "application/json" }, body: JSON.stringify(job) }); }
function pendingHeaderOnly(url, headers) {
  return new Promise((resolve, reject) => {
    const request = http.request(url, { method: "POST", headers }, response => {
      response.resume(); response.once("end", () => resolve(response.statusCode));
    });
    request.on("error", reject); request.flushHeaders();
  });
}
function fakeChild(payload, autoClose = true) {
  const child = new EventEmitter(); child.stdin = new PassThrough(); child.stdout = new PassThrough(); child.stderr = new PassThrough();
  child.killedWith = null;
  child.kill = signal => { child.killedWith = signal; };
  if (autoClose) child.stdin.once("finish", () => setImmediate(() => { child.stdout.end(JSON.stringify(payload)); child.emit("close", 0); }));
  return child;
}
function localOptions() {
  const opts = options();
  const file = path.join(path.dirname(opts.imagePath), "exists"); fs.writeFileSync(file, "fixture");
  return { ...opts, pythonPath: file, encoderPath: file, decoderPath: file, remoteUrl: null };
}

test("daemon authenticates before reading a large/incomplete body or starting work", async t => {
  const daemon = await fixtureDaemon(t);
  const status = await pendingHeaderOnly(daemon.url, { authorization: "Bearer invalid", "content-type": "application/json", "content-length": protocol.MAX_REQUEST_BYTES * 2 });
  assert.equal(status, 401); assert.equal(daemon.calls(), 0); assert.deepEqual(fs.readdirSync(daemon.workDir), []);
});

test("daemon rejects oversized declared bodies before reading them", async t => {
  const daemon = await fixtureDaemon(t);
  assert.equal(await pendingHeaderOnly(daemon.url, { authorization: "Bearer " + TOKEN, "content-type": "application/json", "content-length": protocol.MAX_REQUEST_BYTES + 1 }), 413);
  assert.equal(daemon.calls(), 0);
});

test("daemon/client exact asset round trip preserves feathered pixels and only VPS paths", async t => {
  const audit = [];
  const daemon = await fixtureDaemon(t, { onAudit: entry => audit.push(entry) });
  const opts = { ...options(), remoteUrl: daemon.url, keepLocalPaths: true, pythonPath: "/missing/no-local-model" };
  const result = await createSegmenter()(opts);
  const filename = path.join(opts.outputDir, "mealv_" + BATCH + "_" + ID + ".png");
  assert.equal(result.items[0].visual.cutoutPath, filename);
  assert.deepEqual(fs.readFileSync(filename), png());
  assert.equal(fs.statSync(filename).mode & 0o777, 0o644);
  assert.deepEqual(fs.readdirSync(opts.outputDir), [path.basename(filename)]);
  assert.equal(audit.length, 1); assert.equal(audit[0].outcome, "success"); assert.equal(audit[0].readyCount, 1);
  assert.equal(audit[0].imageSha256, protocol.hash(png()));
  assert.ok(!JSON.stringify(audit).includes(TOKEN) && !JSON.stringify(audit).includes("fixture food"));
  assert.ok(!fs.readdirSync(daemon.workDir).some(name => name.startsWith("request-")));
});

test("client without keepLocalPaths returns no local path fields", async t => {
  const daemon = await fixtureDaemon(t);
  const result = await createSegmenter()({ ...options(), remoteUrl: daemon.url });
  assert.equal(result.items[0].visual.cutoutPath, undefined);
});

for (const [name, mutate] of [
  ["source digest", job => { job.imageSha256 = "0".repeat(64); }],
  ["duplicate ID", job => { job.items.push(clone(job.items[0])); }],
  ["numeric ID", job => { job.items[0].itemId = 1234567890123456; }],
  ["invalid box", job => { job.items[0].box = [0, 0, 2, 1]; }],
  ["hidden local path", job => { job.outputDir = "/private/forbidden"; }],
  ["too many items", job => { job.items = Array.from({ length: 13 }, (_, index) => ({ ...job.items[0], itemId: index.toString(16).padStart(16, "0") })); }],
  ["timeout cap", job => { job.timeoutMs = 10001; }],
  ["oversized decoded image", job => { const bytes = Buffer.alloc(protocol.MAX_IMAGE_BYTES + 1); job.imageBase64 = bytes.toString("base64"); job.imageSha256 = protocol.hash(bytes); }]
]) test("request rejects " + name, () => {
  const job = request(); mutate(job);
  assert.throws(() => protocol.validateRequest(job), error => error.code === "VISUAL_BAD_REQUEST");
});

for (const [name, mutate] of [
  ["wrong source SHA", value => { value.imageSha256 = "0".repeat(64); }],
  ["wrong asset SHA", value => { value.assets[0].sha256 = "0".repeat(64); }],
  ["cross item asset", value => { value.assets[0].itemId = OTHER; }],
  ["duplicate asset", value => { value.assets.push(clone(value.assets[0])); }],
  ["cross item URL", value => { value.payload.items[0].visual.cutoutUrl = "/uploads/mealv_" + BATCH + "_" + OTHER + ".png"; }],
  ["another batch URL", value => { value.payload.items[0].visual.cutoutUrl = "/uploads/mealv_ffffffffffffffff_" + ID + ".png"; }],
  ["hidden local path", value => { value.payload.items[0].visual.cutoutPath = "/private/mac-secret"; }],
  ["extra response path", value => { value.payload.annotatedPath = "/private/preview.png"; }],
  ["oversized PNG dimensions", value => { const bytes = png(10, 1025, 16); value.assets[0].pngBase64 = bytes.toString("base64"); value.assets[0].sha256 = protocol.hash(bytes); }],
  ["corrupt PNG CRC", value => { const bytes = Buffer.from(value.assets[0].pngBase64, "base64"); bytes[bytes.length - 1] ^= 1; value.assets[0].pngBase64 = bytes.toString("base64"); value.assets[0].sha256 = protocol.hash(bytes); }]
]) test("client refuses " + name + " without writing assets", async t => {
  const url = await mockServer(t, async (incoming, outgoing) => { const job = await body(incoming); const value = reply(job); mutate(value); outgoing.setHeader("content-type", "application/json"); outgoing.end(JSON.stringify(value)); });
  const opts = { ...options(), remoteUrl: url };
  await assert.rejects(createSegmenter()(opts), error => error.code === "VISUAL_BAD_OUTPUT");
  assert.ok(!fs.existsSync(opts.outputDir) || fs.readdirSync(opts.outputDir).length === 0);
});

test("duplicate PNG bytes cannot masquerade as two ready item assets", () => {
  const job = request(true), value = reply(job);
  value.assets[1] = { ...value.assets[0], itemId: OTHER };
  assert.throws(() => protocol.validateReply(value, job), error => error.code === "VISUAL_BAD_OUTPUT");
});

test("JSON key order and fixture VM realms do not change valid wire geometry", () => {
  const job = request(), value = reply(job);
  value.payload.items[0].visual = vm.runInNewContext("JSON.parse(input)", { input: JSON.stringify(value.payload.items[0].visual) });
  assert.equal(protocol.validateReply(value, job).assets.length, 1);
});

test("client rejects external URLs and URL credentials without exposing the token", async () => {
  for (const url of ["https://127.0.0.1:1234/segment", "http://example.com:11435/segment", "http://localhost:11435/segment",
    "http://" + TOKEN + "@127.0.0.1:11435/segment", "http://127.0.0.1:11435/segment?token=" + TOKEN]) {
    await assert.rejects(createSegmenter()({ ...options(), remoteUrl: url }), error => {
      assert.ok(!error.message.includes(TOKEN)); return error.code === "VISUAL_REMOTE_CONFIG";
    });
  }
});

test("client follows no redirect and sends no token to redirect destination", async t => {
  let destinationCalls = 0;
  const destination = await mockServer(t, (request, response) => { destinationCalls++; response.end(); });
  const url = await mockServer(t, (request, response) => { response.writeHead(302, { location: destination }); response.end(TOKEN); });
  await assert.rejects(createSegmenter()({ ...options(), remoteUrl: url }), error => error.code === "VISUAL_REMOTE_REDIRECT" && !error.message.includes(TOKEN));
  assert.equal(destinationCalls, 0);
});

test("401 response content is never reflected into client errors", async t => {
  const url = await mockServer(t, (request, response) => { response.writeHead(401); response.end("leak " + TOKEN); });
  await assert.rejects(createSegmenter()({ ...options(), remoteUrl: url }), error => error.code === "VISUAL_REMOTE_AUTH" && !error.message.includes(TOKEN));
});

test("response body cap rejects large declared response without buffering it", async t => {
  const url = await mockServer(t, (request, response) => { response.writeHead(200, { "content-type": "application/json", "content-length": protocol.MAX_RESPONSE_BYTES + 1 }); response.end("{}"); });
  await assert.rejects(createSegmenter()({ ...options(), remoteUrl: url }), error => error.code === "VISUAL_BAD_OUTPUT");
});

test("response body cap also rejects a chunked stream exceeding the cumulative limit", async t => {
  const url = await mockServer(t, (request, response) => {
    response.on("error", () => {}); response.setHeader("content-type", "application/json");
    for (let i = 0; i < 25; i++) response.write(Buffer.alloc(1024 * 1024, 32));
    response.end();
  });
  await assert.rejects(createSegmenter()({ ...options(), remoteUrl: url, timeoutMs: 5000 }), error => error.code === "VISUAL_BAD_OUTPUT");
});

test("native loopback RPC ignores HTTP proxy wrappers and the global agent", async t => {
  const daemon = await fixtureDaemon(t);
  const original = http.request, globalAgent = http.globalAgent;
  const unwanted = new http.Agent(); unwanted.createConnection = () => { throw new Error("global proxy used"); };
  http.request = () => { throw new Error("wrapped proxy request used"); }; http.globalAgent = unwanted;
  try { assert.equal((await createSegmenter()({ ...options(), remoteUrl: daemon.url })).ok, true); }
  finally { http.request = original; http.globalAgent = globalAgent; unwanted.destroy(); }
});

test("RPC preview request is rejected and total requested budget is capped at ten seconds", async t => {
  let seen;
  const url = await mockServer(t, async (request, response) => { seen = await body(request); response.setHeader("content-type", "application/json"); response.end(JSON.stringify(reply(seen))); });
  await assert.rejects(createSegmenter()({ ...options(), remoteUrl: url, annotatedPath: "/tmp/preview" }), error => error.code === "VISUAL_REMOTE_PREVIEW_UNSUPPORTED");
  await createSegmenter()({ ...options(), remoteUrl: url, timeoutMs: 60000 });
  assert.ok(seen.timeoutMs <= 10000 && seen.timeoutMs > 0);
});

test("token files must be owned regular 0600 files; CLI binds only explicit port and work dir", () => {
  const dir = directory(), filename = path.join(dir, "token");
  fs.writeFileSync(filename, TOKEN + "\n", { mode: 0o600 });
  assert.equal(protocol.readTokenFile(filename), TOKEN);
  fs.chmodSync(filename, 0o644); assert.throws(() => protocol.readTokenFile(filename));
  fs.chmodSync(filename, 0o600); fs.symlinkSync(filename, path.join(dir, "link")); assert.throws(() => protocol.readTokenFile(path.join(dir, "link")));
  assert.equal(parseArgs(["--port", "0", "--token-file", filename, "--work-dir", dir]).port, 0);
  assert.throws(() => parseArgs(["--host", "0.0.0.0"]));
});

test("remote artifact collision never overwrites existing data and rolls back its new files", async t => {
  const daemon = await fixtureDaemon(t);
  const opts = { ...options(), remoteUrl: daemon.url }; fs.mkdirSync(opts.outputDir);
  const existing = path.join(opts.outputDir, "mealv_" + BATCH + "_" + ID + ".png"); fs.writeFileSync(existing, "keep");
  await assert.rejects(createSegmenter()(opts), error => error.code === "VISUAL_WRITE_FAILED");
  assert.equal(fs.readFileSync(existing, "utf8"), "keep"); assert.deepEqual(fs.readdirSync(opts.outputDir), [path.basename(existing)]);
});

test("unconfigured remote retains local args/results and strips RPC credentials from Python env", async () => {
  const payload = { ok: true, items: [{ itemId: ID, visual: { cutoutPath: "/fixture/local.png" } }] };
  let args, env;
  const segment = createSegmenter({ spawnWorker: (python, arguments_, spawnOptions) => { args = arguments_; env = spawnOptions.env; return fakeChild(payload); } });
  const result = await segment({ ...localOptions(), keepLocalPaths: true, annotatedPath: "/fixture/annotated.png" });
  assert.deepEqual(result, payload); assert.ok(args.includes("--keep-local-paths") && args.includes("--annotated"));
  assert.equal(env.FOOD_VISUAL_REMOTE_TOKEN, undefined); assert.equal(MAX_ACTIVE, 1); assert.equal(MAX_QUEUED, 2);
});

test("local timeout/abort waits for actual child close before settling and releasing slot", async () => {
  const children = [];
  const segment = createSegmenter({ spawnWorker: () => { const child = fakeChild(null, false); children.push(child); return child; } });
  let settled = false;
  const pending = segment({ ...localOptions(), timeoutMs: 20 }).finally(() => { settled = true; });
  const rejected = assert.rejects(pending, error => error.code === "VISUAL_DEADLINE_EXCEEDED");
  await until(() => children.length === 1 && children[0].killedWith === "SIGKILL");
  assert.equal(settled, false);
  children[0].emit("close", -9); await rejected;
});

test("queued abort/deadline never starts a child; queue capacity stays one active plus two", async () => {
  const children = [];
  const segment = createSegmenter({ spawnWorker: () => { const child = fakeChild(null, false); children.push(child); return child; } });
  const controller = new AbortController();
  const first = segment({ ...localOptions(), timeoutMs: 2000 });
  const second = segment({ ...localOptions(), timeoutMs: 2000, signal: controller.signal });
  const third = segment({ ...localOptions(), timeoutMs: 25 });
  const secondCheck = assert.rejects(second, error => error.code === "VISUAL_ABORTED");
  const thirdCheck = assert.rejects(third, error => error.code === "VISUAL_DEADLINE_EXCEEDED");
  await assert.rejects(segment({ ...localOptions(), timeoutMs: 1000 }), error => error.code === "VISUAL_QUEUE_FULL");
  controller.abort(); await secondCheck; await thirdCheck;
  assert.equal(children.length, 1);
  children[0].stdout.end(JSON.stringify({ ok: true, items: [] })); children[0].emit("close", 0); await first;
});

function sleepingWorker(dir) {
  const filename = path.join(dir, "sleep-worker.cjs"), marker = path.join(dir, "pids.json");
  fs.writeFileSync(filename, 'const fs=require("node:fs"),{spawn}=require("node:child_process");const child=spawn(process.execPath,["-e","setInterval(()=>{},1000)"],{stdio:"ignore"});fs.writeFileSync(process.argv[2],JSON.stringify({parent:process.pid,child:child.pid}));process.stdin.resume();setInterval(()=>{},1000);');
  const children = [];
  const segment = createSegmenter({ spawnWorker: (python, args, spawnOptions) => { const child = spawn(process.execPath, [filename, marker], spawnOptions); children.push(child); return child; } });
  return { marker, segment, children };
}
function notRunning(pid) {
  try { const state = execFileSync("ps", ["-p", String(pid), "-o", "stat="], { encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }).trim(); return !state || state.startsWith("Z"); }
  catch { return true; }
}

test("HTTP client abort kills active fixture model process group and cleans daemon temp dir", async t => {
  const fixture = sleepingWorker(directory());
  const daemon = await fixtureDaemon(t, { segment: fixture.segment, localOptions: localOptions() });
  const controller = new AbortController();
  const pending = createSegmenter()({ ...options(), remoteUrl: daemon.url, signal: controller.signal });
  const rejected = assert.rejects(pending, error => error.code === "VISUAL_ABORTED");
  await until(() => fs.existsSync(fixture.marker)); const pids = JSON.parse(fs.readFileSync(fixture.marker));
  controller.abort(); await rejected;
  await until(() => fs.existsSync(path.join(daemon.workDir, "audit.jsonl")));
  await until(() => notRunning(pids.parent) && notRunning(pids.child));
  assert.ok(!fs.readdirSync(daemon.workDir).some(name => name.startsWith("request-")));
  assert.equal(JSON.parse(fs.readFileSync(path.join(daemon.workDir, "audit.jsonl"), "utf8")).outcome, "aborted");
});

test("HTTP abort of a queued daemon job cleans only that job and never spawns it", async t => {
  const fixture = sleepingWorker(directory());
  const daemon = await fixtureDaemon(t, { segment: fixture.segment, localOptions: localOptions() });
  const firstController = new AbortController(), secondController = new AbortController();
  const first = createSegmenter()({ ...options(), remoteUrl: daemon.url, signal: firstController.signal });
  const firstCheck = assert.rejects(first, error => error.code === "VISUAL_ABORTED");
  await until(() => fs.existsSync(fixture.marker));
  const secondJob = request(); secondJob.batchId = "1122334455667788";
  const second = createSegmenter()({ ...options(secondJob), remoteUrl: daemon.url, signal: secondController.signal });
  const secondCheck = assert.rejects(second, error => error.code === "VISUAL_ABORTED");
  await until(() => fs.readdirSync(daemon.workDir).filter(name => name.startsWith("request-")).length === 2);
  secondController.abort(); await secondCheck;
  await until(() => fs.readdirSync(daemon.workDir).filter(name => name.startsWith("request-")).length === 1);
  assert.equal(fixture.children.length, 1);
  firstController.abort(); await firstCheck;
  await until(() => !fs.readdirSync(daemon.workDir).some(name => name.startsWith("request-")));
});

test("daemon deadline kills fixture model before reply and directory cleanup", async t => {
  const fixture = sleepingWorker(directory());
  const daemon = await fixtureDaemon(t, { segment: fixture.segment, localOptions: localOptions() });
  const job = request(); job.timeoutMs = 300;
  const response = await post(daemon.url, job);
  assert.equal(response.status, 504); assert.equal((await response.json()).error.code, "VISUAL_DEADLINE_EXCEEDED");
  assert.equal(fixture.children.length, 1); assert.ok(notRunning(fixture.children[0].pid));
  assert.ok(!fs.readdirSync(daemon.workDir).some(name => name.startsWith("request-")));
});

test("daemon sanitizes worker errors", async t => {
  const daemon = await fixtureDaemon(t, { segment: async () => { throw new Error(TOKEN + "/private/model"); } });
  const response = await post(daemon.url, request()); assert.equal(response.status, 502);
  assert.ok(!(await response.text()).includes(TOKEN));
});

test("daemon refuses a symlink asset and preserves the file outside the job", async t => {
  const outside = path.join(directory(), "outside.png"); fs.writeFileSync(outside, png());
  const daemon = await fixtureDaemon(t, { segment: async opts => {
    const job = { batchId: opts.batchId, items: opts.items, imageSha256: protocol.hash(fs.readFileSync(opts.imagePath)) };
    fs.symlinkSync(outside, path.join(opts.outputDir, "mealv_" + opts.batchId + "_" + ID + ".png"));
    return reply(job).payload;
  } });
  const response = await post(daemon.url, request()); assert.equal(response.status, 502);
  assert.deepEqual(fs.readFileSync(outside), png());
  assert.ok(!fs.readdirSync(daemon.workDir).some(name => name.startsWith("request-")));
});

test("daemon stop awaits active child close and cleans directories before resolving", async t => {
  const fixture = sleepingWorker(directory());
  const daemon = await fixtureDaemon(t, { segment: fixture.segment, localOptions: localOptions() });
  const pending = createSegmenter()({ ...options(), remoteUrl: daemon.url });
  const checked = assert.rejects(pending, error => ["VISUAL_REMOTE_FAILED", "VISUAL_ABORTED"].includes(error.code));
  await until(() => fs.existsSync(fixture.marker));
  await daemon.server.stop(); await checked;
  assert.ok(notRunning(fixture.children[0].pid));
  assert.ok(!fs.readdirSync(daemon.workDir).some(name => name.startsWith("request-")));
});
