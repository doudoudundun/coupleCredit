#!/usr/bin/env node
"use strict";

// Local, serial model benchmark. Never loads .env, calls the application API,
// writes meal records, or sends images to a remote model.
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { spawnSync } = require("node:child_process");
const sharp = require("sharp");
const root = path.resolve(__dirname, "../..");
const evidenceRoot = path.join(root, "output/food-algorithm-20261030");
const DEFAULT_MODEL = "qwen3-vl-food:8b";
const VARIANTS = new Set(["baseline", "legacy", "prompt", "crop", "detail", "compact", "correct", "balanced"]);
process.env.NODE_PATH = path.join(root, "server/node_modules");
require("node:module")._initPaths();

function args(argv) {
  const values = {};
  for (let i = 0; i < argv.length; i++) {
    if (!argv[i].startsWith("--")) throw new Error("Expected --option");
    values[argv[i].slice(2)] = argv[i + 1] && !argv[i + 1].startsWith("--") ? argv[++i] : true;
  }
  return values;
}

function requestedModel(options) {
  const model = options.model == null ? DEFAULT_MODEL : options.model;
  if (typeof model !== "string" || !/^[A-Za-z0-9][A-Za-z0-9._/-]*(?::[A-Za-z0-9][A-Za-z0-9._-]*)?$/.test(model)) {
    throw new Error("Invalid --model");
  }
  return model;
}

function requestedEffort(options) {
  const effort = options["reasoning-effort"];
  if (effort == null) return null;
  if (typeof effort !== "string" || !["none", "minimal", "low", "medium", "high", "xhigh"].includes(effort)) {
    throw new Error("Invalid --reasoning-effort");
  }
  return effort;
}

async function installedModel(model, fetchLocal) {
  // A chat request must never trigger a model download. Check only the local
  // inventory, and fail before inference if the exact requested tag is absent.
  const response = await fetchLocal("http://127.0.0.1:11434/api/tags", { redirect: "error", signal: AbortSignal.timeout(5000) });
  if (!response.ok) throw new Error(`Local model inventory returned HTTP ${response.status}`);
  const inventory = await response.json();
  const match = Array.isArray(inventory.models) ? inventory.models.find(item => item.name === model || item.model === model) : null;
  if (!match) throw new Error(`Requested model is not installed locally: ${model}`);
  return typeof match.digest === "string" ? match.digest : null;
}

async function runOne(options) {
  const jobStartedAt = new Date().toISOString(), jobStart = performance.now();
  const inputPath = path.resolve(options.image);
  const mode = String(options.variant);
  if (!VARIANTS.has(mode)) throw new Error("Invalid variant");
  const model = requestedModel(options);
  const effort = requestedEffort(options);
  const inputProfile = options["input-profile"] || "server1024";
  if (!["server1024", "android1280", "original"].includes(inputProfile)) throw new Error("Invalid --input-profile");
  // Deliberately force loopback and remove optional remote pipeline routing.
  process.env.LOCAL_VISION_MODEL_BASE_URL = "http://127.0.0.1:11434/v1";
  process.env.LOCAL_VISION_MODEL_API_KEY = "local";
  process.env.LOCAL_VISION_MODEL = model;
  process.env.FOOD_RECOGNITION_MODE = mode === "baseline" ? "prompt" : mode;
  delete process.env.LOCAL_VISION_PIPELINE_URL;
  for (const key of ["HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy", "GLOBAL_AGENT_HTTP_PROXY", "GLOBAL_AGENT_HTTPS_PROXY"]) delete process.env[key];
  process.env.NO_PROXY = "127.0.0.1,localhost";
  process.env.no_proxy = "127.0.0.1,localhost";
  const calls = [], modelEvents = [];
  let modelAttemptCount = 0;
  const nativeFetch = global.fetch;
  const modelDigest = await installedModel(model, nativeFetch);
  global.fetch = async (url, init) => {
    const target = new URL(String(url));
    if (target.protocol !== "http:" || target.hostname !== "127.0.0.1" || target.port !== "11434" || target.username || target.password) {
      throw new Error("Benchmark forbids non-local model requests");
    }
    modelAttemptCount++;
    const request = JSON.parse(init.body);
    if (request.model !== model) throw new Error("Benchmark model does not match requested tag");
    if (effort != null) request.reasoning_effort = effort;
    const start = performance.now();
    try {
      const response = await nativeFetch(url, { ...init, body: JSON.stringify(request), redirect: "error" });
      const text = await response.clone().text();
      let data;
      try { data = JSON.parse(text); } catch { data = {}; }
      calls.push({
        elapsedMs: Math.round(performance.now() - start), status: response.status,
        model: request.model, reasoningEffort: request.reasoning_effort ?? null, temperature: request.temperature, maxTokens: request.max_tokens,
        systemPrompt: request.messages.find(m => m.role === "system")?.content,
        content: data.choices?.[0]?.message?.content ?? null,
        finishReason: data.choices?.[0]?.finish_reason ?? null, usage: data.usage ?? null
      });
      return response;
    } catch (error) {
      calls.push({ elapsedMs: Math.round(performance.now() - start), status: null,
        model: request.model, error: { name: error.name || "Error", message: error.message || "request failed" } });
      throw error;
    }
  };
  const modulePath = mode === "baseline"
    ? path.join(evidenceRoot, "baseline/server/src/services/localFoodRecognizer.js")
    : path.join(options["source-dir"] ? path.resolve(options["source-dir"]) : path.join(root, "server/src/services"), "localFoodRecognizer.js");
  const recognizer = require(modulePath);
  const codePaths = mode === "baseline" ? [modulePath] : [modulePath, ...["foodRecognitionEngine.js", "foodRecognitionContract.js", "foodRecognitionValidation.js", "foodImagePreprocessing.js", "foodRecognitionCorrection.js"].map(name => path.join(path.dirname(modulePath), name))];
  const codeHashes = Object.fromEntries(codePaths.filter(file => fs.existsSync(file)).map(file => [path.basename(file), crypto.createHash("sha256").update(fs.readFileSync(file)).digest("hex")]));
  const preparationStart = performance.now();
  const original = fs.readFileSync(inputPath);
  const metadata = await sharp(original).metadata();
  const imageHash = crypto.createHash("sha256").update(original).digest("hex");
  if (options["expected-sha256"] && imageHash !== options["expected-sha256"]) throw new Error(`Image SHA-256 mismatch: ${options.id}`);
  if (options["expected-width"] && metadata.width !== Number(options["expected-width"])) throw new Error(`Image width mismatch: ${options.id}`);
  if (options["expected-height"] && metadata.height !== Number(options["expected-height"])) throw new Error(`Image height mismatch: ${options.id}`);
  // The default reproduces server preparation. android1280 is a Sharp-based
  // approximation of the phone's Bitmap compression, not a device capture.
  // original is an offline diagnostic and can exceed the pipeline's 1024 limit.
  const deviceBytes = inputProfile === "android1280"
    ? await sharp(original).resize(1280, 1280, { fit: "inside", withoutEnlargement: true }).jpeg({ quality: 85 }).toBuffer()
    : null;
  const prepared = inputProfile === "original" ? original
    : await sharp(deviceBytes || original).rotate().resize(1024, 1024, { fit: "inside", withoutEnlargement: true }).jpeg({ quality: 82 }).toBuffer();
  const preparedInfo = await sharp(prepared).metadata();
  const mime = { jpeg: "image/jpeg", png: "image/png", webp: "image/webp" }[preparedInfo.format];
  if (!mime) throw new Error(`Unsupported prepared format: ${preparedInfo.format}`);
  const preparationMs = Math.round(performance.now() - preparationStart);
  const startedAt = new Date().toISOString();
  const start = performance.now();
  let result = null, error = null;
  try {
    result = await recognizer.analyzeMealImage({
      imageBase64: prepared.toString("base64"), imageMime: mime,
      deadlineAt: Date.now() + 105000, recognitionMode: mode === "baseline" ? undefined : mode,
      note: options.note || undefined, onModelCall: event => modelEvents.push(event)
    });
  } catch (e) {
    error = { code: e.code || e.name, message: e.message, recognitionMeta: e.recognitionMeta || null };
  }
  const output = {
    schemaVersion: 2, id: options.id, variant: mode, effectiveMode: result?.recognitionMeta?.mode ?? null, inputProfile,
    manifestSha256: options["manifest-sha256"] || null,
    selection: options["manifest-count"] ? { manifestImages: Number(options["manifest-count"]), selectedImages: Number(options["selection-count"]),
      requestedIds: options["selection-ids"] ? String(options["selection-ids"]).split(",") : null } : null,
    repeat: Number(options.repeat || 1), requestedModel: model,
    requestedReasoningEffort: effort, modelDigest,
    jobStartedAt, startedAt, elapsedMs: Math.round(performance.now() - start),
    preparationMs, totalRunnerElapsedMs: Math.round(performance.now() - jobStart), inputContext: options.note || null,
    image: { path: inputPath, sha256: imageHash, width: metadata.width, height: metadata.height, bytes: original.length,
      preparedSha256: crypto.createHash("sha256").update(prepared).digest("hex"), preparedWidth: preparedInfo.width, preparedHeight: preparedInfo.height, preparedBytes: prepared.length, preparedMime: mime,
      simulatedUploadBytes: deviceBytes?.length ?? null, simulatedUploadSha256: deviceBytes ? crypto.createHash("sha256").update(deviceBytes).digest("hex") : null,
      preparation: inputProfile === "original" ? "raw input bytes, offline diagnostic only"
        : inputProfile === "android1280" ? "approximate Android compression with Sharp, fit within 1280px JPEG 85, then server fit within 1024px JPEG 82; not an actual device capture"
          : "server auto-orient, fit within 1024px without enlargement, JPEG quality 82" },
    recognizerPath: modulePath, recognizerSha256: codeHashes[path.basename(modulePath)], codeHashes,
    benchmarkSha256: crypto.createHash("sha256").update(fs.readFileSync(__filename)).digest("hex"),
    result, error, calls, modelEvents, modelAttemptCount,
    limits: ["Merchant pictures are not weighed portions", "Ingredient visibility and merchant descriptions require independent review", "Model confidence is not calibrated accuracy", "Elapsed time excludes the Android-to-server upload and production pipeline segmentation"]
  };
  fs.mkdirSync(path.dirname(options.output), { recursive: true });
  fs.writeFileSync(options.output, JSON.stringify(output, null, 2) + "\n");
  console.log(JSON.stringify({ id: output.id, variant: mode, elapsedMs: output.elapsedMs, items: result?.items?.map(i => ({ name: i.name, components: i.components?.map(c => c.name) })), error, output: options.output }));
}

async function main() {
  const options = args(process.argv.slice(2));
  if (options.image) return runOne(options);
  const manifestPath = path.resolve(options.manifest || path.join(evidenceRoot, "corpus/manifest.json"));
  const manifestBytes = fs.readFileSync(manifestPath);
  const manifest = JSON.parse(manifestBytes);
  const entries = Array.isArray(manifest) ? manifest : manifest.images || manifest.items || manifest.entries;
  if (!Array.isArray(entries)) throw new Error("Manifest must contain an image array");
  if (!entries.length || entries.some(e => !e || typeof e.id !== "string" || !e.id || !(e.localPath || e.path)) || new Set(entries.map(e => e.id)).size !== entries.length) throw new Error("Invalid, empty, or duplicate manifest entries");
  const ids = options.ids ? String(options.ids).split(",") : null;
  if (ids && (ids.some(id => !id || !entries.some(e => e.id === id)) || new Set(ids).size !== ids.length)) throw new Error("Invalid or duplicate --ids");
  const variants = String(options.variants || "baseline,prompt,crop").split(",");
  if (variants.some(variant => !VARIANTS.has(variant)) || new Set(variants).size !== variants.length) throw new Error("Invalid or duplicate --variants");
  const repeats = Number(options.repeats || 1);
  if (!Number.isSafeInteger(repeats) || repeats < 1) throw new Error("--repeats must be a positive integer");
  const outputDir = path.resolve(options.output || path.join(evidenceRoot, "runs"));
  const model = requestedModel(options);
  const effort = requestedEffort(options);
  const selected = entries.filter(e => !ids || ids.includes(e.id));
  const manifestSha256 = crypto.createHash("sha256").update(manifestBytes).digest("hex");
  console.log(JSON.stringify({ manifestPath, manifestSha256, manifestImages: entries.length, selectedImages: selected.length, requestedIds: ids, variants, repeats }));
  // Image-major order limits cache/cold-start bias; raw timings remain available.
  for (const entry of selected) {
    for (let repeat = 1; repeat <= repeats; repeat++) {
      for (const variant of variants) {
        const output = path.join(outputDir, `${entry.id}.${variant}.r${repeat}.json`);
        if (fs.existsSync(output) && !options.overwrite) { console.log(JSON.stringify({ skippedExisting: output })); continue; }
        const entryPath = entry.localPath || entry.path;
        const imagePath = path.isAbsolute(entryPath) ? entryPath : path.resolve(path.dirname(manifestPath), entryPath);
        const childArgs = [__filename, "--image", imagePath, "--id", entry.id,
          "--variant", variant, "--repeat", String(repeat), "--output", output, "--model", model,
          "--manifest-sha256", manifestSha256, "--manifest-count", String(entries.length), "--selection-count", String(selected.length)];
        if (ids) childArgs.push("--selection-ids", ids.join(","));
        if (effort != null) childArgs.push("--reasoning-effort", effort);
        if (entry.sha256) childArgs.push("--expected-sha256", entry.sha256);
        if (entry.dimensions?.width) childArgs.push("--expected-width", String(entry.dimensions.width));
        if (entry.dimensions?.height) childArgs.push("--expected-height", String(entry.dimensions.height));
        if (options["menu-context"]) childArgs.push("--note", entry.dish);
        if (options["source-dir"]) childArgs.push("--source-dir", options["source-dir"]);
        if (options["input-profile"]) childArgs.push("--input-profile", options["input-profile"]);
        const child = spawnSync(process.execPath, childArgs, { encoding: "utf8", timeout: 135000, maxBuffer: 1024 * 1024 });
        if (child.stdout) process.stdout.write(child.stdout);
        if (child.stderr) process.stderr.write(child.stderr);
        if (child.error || child.status !== 0) throw new Error(`${entry.id} ${variant}: ${child.error?.message || `exit ${child.status}`}`);
      }
    }
  }
}

main().catch(error => { console.error(error.message); process.exitCode = 1; });
