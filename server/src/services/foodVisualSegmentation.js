"use strict";

const path = require("node:path");
const fs = require("node:fs");
const http = require("node:http");
const net = require("node:net");
const crypto = require("node:crypto");
const { spawn } = require("node:child_process");
const protocol = require("./foodVisualRemoteProtocol");

const SERVER_ROOT = path.resolve(__dirname, "../..");
const RUNTIME_ROOT = path.join(SERVER_ROOT, ".food-visual");
const WORKER = path.join(SERVER_ROOT, "scripts", "food_visual_worker.py");
const MAX_ACTIVE = 1;
const MAX_QUEUED = 2;
const MAX_STDOUT = 4 * 1024 * 1024;
const MAX_STDERR = 16 * 1024;
const DEFAULT_TIMEOUT_MS = 10000;

class FoodVisualError extends Error {
  constructor(code, message) { super(message); this.code = code; }
}
const error = code => new FoodVisualError(code, code === "VISUAL_DEADLINE_EXCEEDED"
  ? "食物抠图超过含排队的总期限" : code === "VISUAL_ABORTED" ? "食物抠图已取消" : "食物视觉处理未完成");

function defaults() {
  return {
    pythonPath: process.env.FOOD_VISUAL_PYTHON || path.join(RUNTIME_ROOT, "venv", "bin", "python"),
    encoderPath: process.env.FOOD_VISUAL_ENCODER || path.join(RUNTIME_ROOT, "models", "efficientsam_ti_encoder.onnx"),
    decoderPath: process.env.FOOD_VISUAL_DECODER || path.join(RUNTIME_ROOT, "models", "efficientsam_ti_decoder.onnx"),
    fontPath: process.env.FOOD_VISUAL_FONT || path.join(RUNTIME_ROOT, "fonts", "NotoSansCJKsc-Regular.otf"),
    remoteUrl: process.env.FOOD_VISUAL_REMOTE_URL || null,
    remoteToken: process.env.FOOD_VISUAL_REMOTE_TOKEN || null,
    remoteTokenFile: process.env.FOOD_VISUAL_REMOTE_TOKEN_FILE || null
  };
}

function killWorker(child) {
  // Python is the model process, not a shell wrapper. Its group also owns descendants.
  if (child.pid && process.platform !== "win32") {
    try { process.kill(-child.pid, "SIGKILL"); return; } catch (failure) { if (failure.code !== "ESRCH") throw failure; }
  }
  child.kill("SIGKILL");
}

function executeLocal(job, spawnWorker) {
  return new Promise((resolve, reject) => {
    if (job.terminalError) { reject(job.terminalError); return; }
    const options = job.options;
    const worker = options.workerProfile === "asset" ? path.join(SERVER_ROOT, "scripts", "asset_visual_worker.py") : WORKER;
    const args = [worker, "--encoder", options.encoderPath, "--decoder", options.decoderPath,
      "--image", options.imagePath, "--output-dir", options.outputDir];
    if (options.annotatedPath) args.push("--annotated", options.annotatedPath, "--font", options.fontPath);
    if (options.keepLocalPaths) args.push("--keep-local-paths");
    const env = { ...process.env, PYTHONUNBUFFERED: "1", OMP_NUM_THREADS: "2", OPENBLAS_NUM_THREADS: "2",
      MKL_NUM_THREADS: "2", SAMEXPORTER_ONNX_PROVIDERS: "cpu" };
    delete env.FOOD_VISUAL_REMOTE_TOKEN;
    delete env.FOOD_VISUAL_REMOTE_TOKEN_FILE;
    delete env.FOOD_VISUAL_REMOTE_URL;
    delete env.LOCAL_VISION_PIPELINE_URL;
    delete env.LOCAL_VISION_PIPELINE_TOKEN;
    delete env.LOCAL_VISION_PIPELINE_TOKEN_FILE;
    delete env.LOCAL_VISION_MODEL_API_KEY;
    let child;
    try { child = spawnWorker(options.pythonPath, args, { shell: false, detached: process.platform !== "win32", stdio: ["pipe", "pipe", "pipe"], env }); }
    catch { reject(error("VISUAL_WORKER_FAILED")); return; }
    let stdout = "", stderr = "", byteCount = 0, spawnFailure = false;
    job.cancel = () => { try { killWorker(child); } catch { /* close/error remains the completion boundary */ } };
    if (job.terminalError) job.cancel();
    child.stdout.setEncoding("utf8"); child.stderr.setEncoding("utf8");
    child.stdout.on("data", chunk => {
      byteCount += Buffer.byteLength(chunk);
      if (byteCount > MAX_STDOUT) { job.terminalError ||= error("VISUAL_WORKER_FAILED"); job.cancel(); }
      else stdout += chunk;
    });
    child.stderr.on("data", chunk => { stderr = (stderr + chunk).slice(-MAX_STDERR); });
    child.on("error", () => { spawnFailure = true; });
    // Abort/timeout settles only after close, so daemon cleanup cannot race a live writer.
    child.on("close", code => {
      if (job.terminalError) return reject(job.terminalError);
      if (spawnFailure || code !== 0) return reject(new FoodVisualError("VISUAL_WORKER_FAILED",
        "食物抠图进程失败 (" + code + "): " + stderr.slice(-300)));
      try {
        const payload = JSON.parse(stdout);
        if (!payload || payload.ok !== true || !Array.isArray(payload.items)) throw new Error();
        resolve(payload);
      } catch { reject(error("VISUAL_BAD_OUTPUT")); }
    });
    child.stdin.on("error", () => {});
    child.stdin.end(JSON.stringify({ batchId: options.batchId, items: options.items }));
  });
}

function requestReply(url, token, body, signal) {
  return new Promise((resolve, reject) => {
    // Explicit native ClientRequest and IP socket bypass application-wide proxy wrappers.
    const agent = new http.Agent({ keepAlive: false });
    agent.createConnection = () => net.createConnection({ host: url.hostname.replace(/^\[|\]$/g, ""), port: Number(url.port || 80) });
    let request, response, done = false;
    const finish = (failure, value) => {
      if (done) return;
      done = true;
      signal.removeEventListener("abort", abort);
      if (failure) { request?.destroy(); response?.destroy(); }
      agent.destroy();
      if (failure) reject(failure); else resolve(value);
    };
    const abort = () => finish(error("VISUAL_ABORTED"));
    if (signal.aborted) { finish(error("VISUAL_ABORTED")); return; }
    signal.addEventListener("abort", abort, { once: true });
    request = new http.ClientRequest({ protocol: "http:", hostname: url.hostname, port: url.port || 80, path: "/segment", method: "POST", agent,
      headers: { authorization: "Bearer " + token, "content-type": "application/json", "content-length": Buffer.byteLength(body), connection: "close" } }, incoming => {
      response = incoming;
      if (incoming.statusCode !== 200) {
        const code = incoming.statusCode >= 300 && incoming.statusCode < 400 ? "VISUAL_REMOTE_REDIRECT"
          : incoming.statusCode === 401 || incoming.statusCode === 403 ? "VISUAL_REMOTE_AUTH" : "VISUAL_REMOTE_FAILED";
        finish(error(code)); return;
      }
      if (!/^application\/json(?:;|$)/i.test(incoming.headers["content-type"] || "")
          || Number(incoming.headers["content-length"] || 0) > protocol.MAX_RESPONSE_BYTES) { finish(error("VISUAL_BAD_OUTPUT")); return; }
      const chunks = []; let size = 0;
      incoming.on("data", chunk => {
        size += chunk.length;
        if (size > protocol.MAX_RESPONSE_BYTES) finish(error("VISUAL_BAD_OUTPUT")); else chunks.push(chunk);
      });
      incoming.on("error", () => finish(error("VISUAL_REMOTE_FAILED")));
      incoming.on("aborted", () => finish(error("VISUAL_REMOTE_FAILED")));
      incoming.on("end", () => {
        if (done) return;
        try { finish(null, JSON.parse(Buffer.concat(chunks, size).toString("utf8"))); }
        catch { finish(error("VISUAL_BAD_OUTPUT")); }
      });
    });
    request.on("error", () => finish(error("VISUAL_REMOTE_FAILED")));
    request.end(body);
  });
}

async function persistAssets(result, job, signal) {
  const created = [], temporary = [];
  const directory = path.resolve(job.options.outputDir);
  const check = () => {
    if (job.terminalError || signal.aborted) throw job.terminalError || error("VISUAL_ABORTED");
    if (Date.now() >= job.deadlineAt) throw error("VISUAL_DEADLINE_EXCEEDED");
  };
  try {
    check();
    await fs.promises.mkdir(directory, { recursive: true });
    for (const asset of result.assets) {
      check();
      const name = "mealv_" + job.options.batchId + "_" + asset.itemId + ".png";
      const filename = path.join(directory, name);
      const temp = path.join(directory, "." + name + "." + crypto.randomBytes(12).toString("hex") + ".part");
      temporary.push(temp);
      await fs.promises.writeFile(temp, asset.bytes, { flag: "wx", mode: 0o600, signal });
      await fs.promises.chmod(temp, 0o644); // Existing /uploads readers use public derived-image permissions.
      check();
      // Atomic and exclusive: no overwrite of another file or pre-existing symlink.
      await fs.promises.link(temp, filename);
      created.push(filename);
      await fs.promises.unlink(temp);
      if (job.options.keepLocalPaths) result.payload.items.find(item => item.itemId === asset.itemId).visual.cutoutPath = filename;
    }
    check();
    return result.payload;
  } catch (failure) {
    await Promise.allSettled(created.map(filename => fs.promises.unlink(filename)));
    throw failure.code?.startsWith("VISUAL_") ? failure : error("VISUAL_WRITE_FAILED");
  } finally { await Promise.allSettled(temporary.map(filename => fs.promises.unlink(filename))); }
}

async function executeRemote(job) {
  const controller = new AbortController();
  job.cancel = () => controller.abort();
  if (job.terminalError) controller.abort();
  const check = () => {
    if (job.terminalError || controller.signal.aborted) throw job.terminalError || error("VISUAL_ABORTED");
    if (Date.now() >= job.deadlineAt) throw error("VISUAL_DEADLINE_EXCEEDED");
  };
  try {
    check();
    const image = await fs.promises.readFile(job.options.imagePath, { signal: controller.signal });
    check();
    if (!image.length || image.length > protocol.MAX_IMAGE_BYTES) throw error("VISUAL_BAD_REQUEST");
    const request = { version: 1, batchId: job.options.batchId, imageBase64: image.toString("base64"), imageSha256: protocol.hash(image),
      items: job.options.items, timeoutMs: Math.max(1, Math.floor(job.deadlineAt - Date.now())) };
    const body = JSON.stringify(request);
    if (Buffer.byteLength(body) > protocol.MAX_REQUEST_BYTES) throw error("VISUAL_BAD_REQUEST");
    const reply = await requestReply(job.options.endpoint, job.options.token, body, controller.signal);
    check();
    const result = protocol.validateReply(reply, request, check);
    check();
    return await persistAssets(result, job, controller.signal);
  } catch (failure) {
    throw job.terminalError || (failure.code?.startsWith("VISUAL_") ? failure : error("VISUAL_REMOTE_FAILED"));
  }
}

/** Factory isolates queues in fixture tests; production exports one shared bounded queue. */
function createSegmenter({ spawnWorker = spawn } = {}) {
  let active = 0;
  const queue = [];
  const finish = (job, failure, value) => {
    if (job.settled) return;
    job.settled = true;
    clearTimeout(job.timer);
    job.options.signal?.removeEventListener("abort", job.abort);
    if (job.started) active--;
    if (failure) job.reject(failure); else job.resolve(value);
    schedule();
  };
  const cancel = (job, failure) => {
    if (job.settled) return;
    job.terminalError ||= failure;
    if (job.started) job.cancel?.();
    else { const index = queue.indexOf(job); if (index >= 0) queue.splice(index, 1); finish(job, job.terminalError); }
  };
  const schedule = () => {
    while (active < MAX_ACTIVE && queue.length) {
      const job = queue.shift();
      if (job.settled) continue;
      if (Date.now() >= job.deadlineAt) { finish(job, error("VISUAL_DEADLINE_EXCEEDED")); continue; }
      active++; job.started = true;
      Promise.resolve().then(() => job.options.remoteUrl ? executeRemote(job) : executeLocal(job, spawnWorker))
        .then(value => finish(job, job.terminalError, value), failure => finish(job, job.terminalError || failure));
    }
  };
  return function segmentImage(overrides) {
    const options = { ...defaults(), ...overrides };
    return new Promise((resolve, reject) => {
      try {
        if (options.signal?.aborted) throw error("VISUAL_ABORTED");
        if (options.remoteUrl) {
          options.endpoint = protocol.remoteUrl(options.remoteUrl);
          options.token = options.remoteTokenFile ? protocol.readTokenFile(options.remoteTokenFile) : protocol.validateToken(options.remoteToken);
          if (options.annotatedPath) throw error("VISUAL_REMOTE_PREVIEW_UNSUPPORTED");
          if (typeof options.imagePath !== "string" || !fs.existsSync(options.imagePath) || !options.outputDir
              || !path.isAbsolute(options.outputDir)) throw error("VISUAL_NOT_CONFIGURED");
          options.items = protocol.validateItems(options.items);
        } else {
          for (const key of ["pythonPath", "encoderPath", "decoderPath", "imagePath"]) {
            if (!options[key] || !fs.existsSync(options[key])) throw new FoodVisualError("VISUAL_NOT_CONFIGURED", "食物视觉运行文件不可用: " + key);
          }
          if (!options.outputDir) throw error("VISUAL_NOT_CONFIGURED");
        }
        if (typeof options.batchId !== "string" || !/^[a-f0-9]{16}$/.test(options.batchId)
            || !Array.isArray(options.items) || options.items.length > 12) throw error("VISUAL_BAD_REQUEST");
        const requested = options.totalTimeoutMs != null ? options.totalTimeoutMs : options.timeoutMs;
        if (requested != null && (typeof requested !== "number" || !Number.isFinite(requested) || requested <= 0)) throw error("VISUAL_BAD_REQUEST");
        const budget = options.remoteUrl ? Math.min(requested ?? DEFAULT_TIMEOUT_MS, protocol.MAX_TIMEOUT_MS) : requested ?? DEFAULT_TIMEOUT_MS;
        if (queue.length >= MAX_QUEUED) throw error("VISUAL_QUEUE_FULL");
        const job = { options, resolve, reject, settled: false, started: false, deadlineAt: Date.now() + budget };
        job.abort = () => cancel(job, error("VISUAL_ABORTED"));
        options.signal?.addEventListener("abort", job.abort, { once: true });
        job.timer = setTimeout(() => cancel(job, error("VISUAL_DEADLINE_EXCEEDED")), Math.max(1, Math.ceil(budget)));
        queue.push(job); schedule();
      } catch (failure) { reject(failure); }
    });
  };
}

module.exports = { segmentImage: createSegmenter(), createSegmenter, FoodVisualError, DEFAULT_TIMEOUT_MS, MAX_ACTIVE, MAX_QUEUED, MAX_STDOUT };
