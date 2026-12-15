#!/usr/bin/env node
"use strict";

const http = require("node:http");
const fs = require("node:fs");
const path = require("node:path");
const protocol = require("../src/services/foodVisualRemoteProtocol");
const { segmentImage, MAX_ACTIVE, MAX_QUEUED } = require("../src/services/foodVisualSegmentation");
const { createPipelineHandler } = require("../src/services/localVisionPipeline");

function failure(code) { return new protocol.ProtocolError(code); }
const SAFE_CODES = new Set(["VISUAL_BAD_REQUEST", "VISUAL_TOO_LARGE", "VISUAL_DEADLINE_EXCEEDED", "VISUAL_QUEUE_FULL",
  "VISUAL_ABORTED", "VISUAL_WORKER_FAILED", "VISUAL_BAD_OUTPUT", "VISUAL_NOT_CONFIGURED"]);
function safeCode(error) {
  return SAFE_CODES.has(error?.code) ? error.code : "VISUAL_WORKER_FAILED";
}
function privateDirectory(directory) {
  if (typeof directory !== "string" || !path.isAbsolute(directory)) throw failure("VISUAL_REMOTE_CONFIG");
  try { fs.mkdirSync(directory, { mode: 0o700 }); } catch (error) { if (error.code !== "EEXIST") throw failure("VISUAL_REMOTE_CONFIG"); }
  const stat = fs.lstatSync(directory);
  if (!stat.isDirectory() || stat.isSymbolicLink() || (stat.mode & 0o777) !== 0o700
      || (typeof process.getuid === "function" && stat.uid !== process.getuid())) throw failure("VISUAL_REMOTE_CONFIG");
  return directory;
}

function readBody(request, signal) {
  return new Promise((resolve, reject) => {
    let settled = false, size = 0;
    const chunks = [];
    const finish = (error, value) => {
      if (settled) return;
      settled = true;
      request.off("data", data); request.off("end", end); request.off("error", broken);
      signal.removeEventListener("abort", abort);
      if (error) { request.pause(); reject(error); } else resolve(value);
    };
    const data = chunk => {
      size += chunk.length;
      if (size > protocol.MAX_REQUEST_BYTES) finish(failure("VISUAL_TOO_LARGE")); else chunks.push(chunk);
    };
    const end = () => {
      try { finish(null, JSON.parse(Buffer.concat(chunks, size).toString("utf8"))); }
      catch { finish(failure("VISUAL_BAD_REQUEST")); }
    };
    const broken = () => finish(failure("VISUAL_ABORTED"));
    const abort = () => finish(signal.reason || failure("VISUAL_ABORTED"));
    if (signal.aborted) { abort(); return; }
    request.on("data", data); request.on("end", end); request.on("error", broken);
    signal.addEventListener("abort", abort, { once: true });
  });
}

function send(response, status, value) {
  if (response.destroyed || response.writableEnded) return;
  response.writeHead(status, { "content-type": "application/json", "cache-control": "no-store", connection: "close" });
  response.end(JSON.stringify(value));
}
function sendError(response, code) {
  const status = code === "VISUAL_BAD_REQUEST" ? 400 : code === "VISUAL_TOO_LARGE" ? 413
    : code === "VISUAL_DEADLINE_EXCEEDED" ? 504 : code === "VISUAL_QUEUE_FULL" ? 503 : code === "VISUAL_ABORTED" ? 499 : 502;
  send(response, status, { ok: false, error: { code, message: "食物视觉处理未完成" } });
}

async function readAsset(directory, name) {
  let handle;
  try {
    handle = await fs.promises.open(path.join(directory, name), fs.constants.O_RDONLY | (fs.constants.O_NOFOLLOW || 0));
    const stat = await handle.stat();
    if (!stat.isFile() || stat.size > protocol.MAX_RESPONSE_BYTES) throw failure("VISUAL_BAD_OUTPUT");
    return await handle.readFile();
  } finally { await handle?.close(); }
}

/** Importable fixture server; no model, listener or token is started merely by requiring this file. */
function createFoodVisualServer({ token, workDir, segment = segmentImage, localOptions = {}, onAudit } = {}) {
  protocol.validateToken(token);
  privateDirectory(workDir);
  const auditFile = path.join(workDir, "audit.jsonl");
  if (fs.existsSync(auditFile)) {
    const stat = fs.lstatSync(auditFile);
    if (!stat.isFile() || stat.isSymbolicLink() || (stat.mode & 0o777) !== 0o600) throw failure("VISUAL_REMOTE_CONFIG");
  }
  const controllers = new Set(), tasks = new Set();
  const pipeline = createPipelineHandler({ token, workDir, localOptions });
  let stopping = false;
  async function audit(entry) {
    // No token, food names, images, PNGs, stderr or machine/model paths enter the audit.
    const handle = await fs.promises.open(auditFile, fs.constants.O_WRONLY | fs.constants.O_APPEND | fs.constants.O_CREAT
      | (fs.constants.O_NOFOLLOW || 0), 0o600);
    try { await handle.writeFile(JSON.stringify(entry) + "\n"); } finally { await handle.close(); }
    onAudit?.(entry);
  }
  async function handle(request, response) {
    // Authenticate before attaching any body reader or allocating image/job directories.
    if (!protocol.authorized(request.headers.authorization, token)) {
      send(response, 401, { ok: false, error: { code: "VISUAL_REMOTE_AUTH", message: "需要认证" } });
      response.once("finish", () => request.destroy());
      return;
    }
    if (request.method !== "POST" || request.url !== "/segment") { send(response, 404, { ok: false }); return; }
    if (stopping || controllers.size >= MAX_ACTIVE + MAX_QUEUED) { sendError(response, "VISUAL_QUEUE_FULL"); return; }
    const received = Date.now();
    const controller = new AbortController();
    controllers.add(controller);
    const disconnect = () => { if (!response.writableEnded) controller.abort(failure("VISUAL_ABORTED")); };
    const aborted = () => controller.abort(failure("VISUAL_ABORTED"));
    request.once("aborted", aborted); response.once("close", disconnect);
    let timer = setTimeout(() => controller.abort(failure("VISUAL_DEADLINE_EXCEEDED")), protocol.MAX_TIMEOUT_MS);
    let directory, job, reply, caught, readyCount = 0;
    const check = () => {
      if (controller.signal.aborted) throw controller.signal.reason || failure("VISUAL_ABORTED");
      if (job && Date.now() >= received + job.timeoutMs) throw failure("VISUAL_DEADLINE_EXCEEDED");
    };
    try {
      if (!/^application\/json(?:;|$)/i.test(request.headers["content-type"] || "")) throw failure("VISUAL_BAD_REQUEST");
      const length = request.headers["content-length"];
      if (length && (!/^[0-9]+$/.test(length) || Number(length) > protocol.MAX_REQUEST_BYTES)) throw failure("VISUAL_TOO_LARGE");
      job = protocol.validateRequest(await readBody(request, controller.signal));
      check();
      clearTimeout(timer);
      timer = setTimeout(() => controller.abort(failure("VISUAL_DEADLINE_EXCEEDED")), Math.max(1, received + job.timeoutMs - Date.now()));
      directory = await fs.promises.mkdtemp(path.join(workDir, "request-"));
      await fs.promises.chmod(directory, 0o700);
      const imagePath = path.join(directory, "input.jpg"), outputDir = path.join(directory, "output");
      await fs.promises.mkdir(outputDir, { mode: 0o700 });
      await fs.promises.writeFile(imagePath, job.image, { flag: "wx", mode: 0o600, signal: controller.signal });
      check();
      const remaining = Math.max(1, received + job.timeoutMs - Date.now());
      const raw = await segment({ ...localOptions, imagePath, outputDir, batchId: job.batchId, items: job.items,
        timeoutMs: remaining, totalTimeoutMs: remaining, signal: controller.signal,
        // Environment configuration must never send daemon work back through RPC recursively.
        remoteUrl: null, remoteToken: null, remoteTokenFile: null, annotatedPath: null, keepLocalPaths: false });
      check();
      const payload = protocol.canonicalPayload(raw, job, true);
      const assets = [];
      let bytes = 0;
      for (const item of payload.items.filter(item => item.status === "ready")) {
        check();
        const name = "mealv_" + job.batchId + "_" + item.itemId + ".png";
        const png = await readAsset(outputDir, name);
        bytes += png.length;
        if (bytes > protocol.MAX_RESPONSE_BYTES) throw failure("VISUAL_TOO_LARGE");
        assets.push({ itemId: item.itemId, pngBase64: png.toString("base64"), sha256: protocol.hash(png) });
      }
      reply = { version: 1, imageSha256: job.imageSha256, payload, assets };
      protocol.validateReply(reply, job, check);
      if (Buffer.byteLength(JSON.stringify(reply)) > protocol.MAX_RESPONSE_BYTES) throw failure("VISUAL_TOO_LARGE");
      readyCount = assets.length;
      check();
    } catch (error) { caught = controller.signal.aborted ? controller.signal.reason || error : error; }
    finally {
      clearTimeout(timer);
      // segmentImage does not settle an active Python cancellation until the child close event.
      if (directory) {
        try { await fs.promises.rm(directory, { recursive: true, force: true }); }
        catch { caught = failure("VISUAL_WORKER_FAILED"); }
      }
      const code = caught ? safeCode(caught) : null;
      try {
        await audit({ batchId: job?.batchId || null, imageSha256: job?.imageSha256 || null,
          outcome: code === "VISUAL_ABORTED" ? "aborted" : code ? "error" : "success", errorCode: code,
          receivedAt: new Date(received).toISOString(), completedAt: new Date().toISOString(),
          elapsedMs: Date.now() - received, readyCount: code ? 0 : readyCount });
      } catch { caught = failure("VISUAL_WORKER_FAILED"); }
      controllers.delete(controller);
      request.off("aborted", aborted); response.off("close", disconnect);
    }
    if (caught) sendError(response, safeCode(caught)); else send(response, 200, reply);
    response.once("finish", () => request.destroy());
  }
  const server = http.createServer({ maxHeaderSize: 8192 }, (request, response) => {
    const task = (request.url === "/pipeline" ? pipeline.handle(request, response) : handle(request, response)).catch(() => sendError(response, "VISUAL_WORKER_FAILED"));
    tasks.add(task); task.finally(() => tasks.delete(task));
  });
  server.requestTimeout = 105000;
  server.headersTimeout = protocol.MAX_TIMEOUT_MS;
  server.keepAliveTimeout = 1000;
  server.stop = async () => {
    stopping = true;
    for (const controller of controllers) controller.abort(failure("VISUAL_ABORTED"));
    const pipelineStopping = pipeline.stop();
    const closed = new Promise(resolve => server.close(resolve));
    server.closeAllConnections?.();
    await closed;
    await Promise.allSettled([...tasks]);
    await pipelineStopping;
  };
  return server;
}

function parseArgs(argv) {
  const allowed = new Set(["--port", "--token-file", "--work-dir", "--python", "--encoder", "--decoder"]);
  const values = {};
  for (let index = 0; index < argv.length; index += 2) {
    if (!allowed.has(argv[index]) || !argv[index + 1] || values[argv[index]] != null) throw failure("VISUAL_REMOTE_CONFIG");
    values[argv[index]] = argv[index + 1];
  }
  const port = values["--port"] ?? "11435";
  if (!/^[0-9]+$/.test(port) || Number(port) > 65535 || !values["--work-dir"]) throw failure("VISUAL_REMOTE_CONFIG");
  return { port: Number(port), tokenFile: values["--token-file"], workDir: values["--work-dir"],
    localOptions: Object.fromEntries([["pythonPath", values["--python"]], ["encoderPath", values["--encoder"]], ["decoderPath", values["--decoder"]]].filter(([, value]) => value)) };
}

async function main() {
  const options = parseArgs(process.argv.slice(2));
  const token = options.tokenFile ? protocol.readTokenFile(options.tokenFile) : protocol.validateToken(process.env.FOOD_VISUAL_REMOTE_TOKEN);
  const server = createFoodVisualServer({ ...options, token });
  await new Promise((resolve, reject) => { server.once("error", reject); server.listen(options.port, "127.0.0.1", resolve); });
  process.stdout.write(JSON.stringify({ event: "listening", host: "127.0.0.1", port: server.address().port, version: 1 }) + "\n");
  let stopping = false;
  const stop = async () => { if (stopping) return; stopping = true; await server.stop(); };
  process.once("SIGINT", stop); process.once("SIGTERM", stop);
}

if (require.main === module) main().catch(() => { process.stderr.write("Food visual daemon configuration/startup failed\n"); process.exitCode = 1; });
module.exports = { createFoodVisualServer, parseArgs };
