"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const fsp = fs.promises;
const http = require("node:http");
const os = require("node:os");
const path = require("node:path");
const test = require("node:test");
const express = require("express");
const sharp = require("sharp");

const { imageResizeMiddleware, ALLOWED_WIDTHS } = require("../src/middleware/imageResize");

function fetchRaw(server, reqPath, method = "GET") {
  return new Promise((resolve, reject) => {
    const { port } = server.address();
    const req = http.request({ host: "127.0.0.1", port, path: reqPath, method }, (res) => {
      const chunks = [];
      res.on("data", (chunk) => chunks.push(chunk));
      res.on("end", () => resolve({
        status: res.statusCode,
        headers: res.headers,
        body: Buffer.concat(chunks)
      }));
    });
    req.on("error", reject);
    req.end();
  });
}

async function createFixtureEnv() {
  const dir = await fsp.mkdtemp(path.join(os.tmpdir(), "cc-img-resize-"));
  const pngBuffer = await sharp({
    create: { width: 1000, height: 600, channels: 4, background: { r: 7, g: 193, b: 96, alpha: 1 } }
  }).png().toBuffer();
  await fsp.writeFile(path.join(dir, "sample.png"), pngBuffer);

  const app = express();
  app.use("/uploads", imageResizeMiddleware(dir));
  const server = await new Promise((resolve) => {
    const created = app.listen(0, "127.0.0.1", () => resolve(created));
  });
  return {
    dir,
    server,
    async close() {
      await new Promise((resolve) => server.close(resolve));
      await fsp.rm(dir, { recursive: true, force: true });
    }
  };
}

test("whitelisted width resizes to webp, caches atomically, and leaves no tmp files", async () => {
  assert.ok(ALLOWED_WIDTHS.has(400));
  assert.ok(ALLOWED_WIDTHS.has(800));
  assert.ok(ALLOWED_WIDTHS.has(1600));

  const env = await createFixtureEnv();
  try {
    const res = await fetchRaw(env.server, "/uploads/sample.png?w=400");
    assert.equal(res.status, 200);
    assert.equal(res.headers["content-type"], "image/webp");
    const meta = await sharp(res.body).metadata();
    assert.equal(meta.format, "webp");
    assert.equal(meta.width, 400);

    const cacheDir = path.join(env.dir, "cache", "w400");
    const entries = await fsp.readdir(cacheDir);
    assert.deepEqual(entries, ["sample.png.webp"]);
  } finally {
    await env.close();
  }
});

test("non-whitelisted width falls back to original file without creating cache dirs", async () => {
  const env = await createFixtureEnv();
  try {
    for (const width of ["399", "401", "777", "1999", "0", "-5", "abc"]) {
      const res = await fetchRaw(env.server, `/uploads/sample.png?w=${width}`);
      assert.equal(res.status, 200);
      assert.equal(res.headers["content-type"], "image/png");
    }
    const cacheRootExists = fs.existsSync(path.join(env.dir, "cache"));
    assert.equal(cacheRootExists, false);
  } finally {
    await env.close();
  }
});

test("concurrent requests for the same width deduplicate and all receive valid webp", async () => {
  const env = await createFixtureEnv();
  try {
    const responses = await Promise.all(
      Array.from({ length: 8 }, () => fetchRaw(env.server, "/uploads/sample.png?w=800"))
    );
    for (const res of responses) {
      assert.equal(res.status, 200);
      assert.equal(res.headers["content-type"], "image/webp");
      const meta = await sharp(res.body).metadata();
      assert.equal(meta.width, 800);
    }
    const entries = await fsp.readdir(path.join(env.dir, "cache", "w800"));
    assert.deepEqual(entries, ["sample.png.webp"]);
  } finally {
    await env.close();
  }
});
