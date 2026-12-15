"use strict";

const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const test = require("node:test");

// 在加载 jwt / auth 前提供纯测试用临时密钥，避免依赖本地 .env
process.env.DB_PASSWORD = process.env.DB_PASSWORD || "unit-test-only";
process.env.INVITE_CODE = process.env.INVITE_CODE || "UNIT-TEST-INVITE";
process.env.JWT_SECRET = process.env.JWT_SECRET || crypto.randomBytes(32).toString("hex");
process.env.ENCRYPTION_KEY = process.env.ENCRYPTION_KEY || crypto.randomBytes(32).toString("base64");

const { signRefreshToken, verifyRefreshToken } = require("../src/utils/jwt");
const { createAuthRouter, createRefreshRotationTracker } = require("../src/routes/auth");

function getPostHandler(router, routePath) {
  const layer = router.stack.find((item) => item.route && item.route.path === routePath && item.route.methods.post);
  assert.ok(layer, `route POST ${routePath} should exist`);
  return layer.route.stack[layer.route.stack.length - 1].handle;
}

async function invokePost(handler, { body = {}, userId = null } = {}) {
  let statusCode = 200;
  let jsonPayload = null;
  let nextError = null;
  const req = { body, userId };
  const res = {
    status(code) { statusCode = code; return this; },
    json(payload) { jsonPayload = payload; return this; }
  };
  await handler(req, res, (err) => { nextError = err; });
  return { statusCode, jsonPayload, nextError };
}

test("signRefreshToken embeds unique jti on each call", () => {
  const t1 = signRefreshToken({ userId: 12, sessionVersion: 0 });
  const t2 = signRefreshToken({ userId: 12, sessionVersion: 0 });
  const d1 = verifyRefreshToken(t1);
  const d2 = verifyRefreshToken(t2);
  assert.ok(typeof d1.jti === "string" && d1.jti.length >= 16);
  assert.ok(typeof d2.jti === "string" && d2.jti.length >= 16);
  assert.notEqual(d1.jti, d2.jti);
});

test("refresh rotation rejects replayed token and revokes sessions after grace window", async () => {
  let currentNow = 1_700_000_000_000;
  let tokenVersion = 2;
  let versionBumps = 0;

  const mockPool = {
    async execute(sql, params) {
      if (sql.includes("SELECT id, status, auth_token_version FROM users")) {
        return [[{ id: params[0], status: "active", auth_token_version: tokenVersion }]];
      }
      if (sql.includes("UPDATE users SET auth_token_version = auth_token_version + 1")) {
        tokenVersion += 1;
        versionBumps += 1;
        return [{ affectedRows: 1 }];
      }
      throw new Error(`Unexpected SQL: ${sql}`);
    }
  };

  const pass = (_req, _res, next) => next();
  const tracker = createRefreshRotationTracker({ graceMs: 30_000, now: () => currentNow });
  const router = createAuthRouter({
    pool: mockPool,
    config: {},
    authLimiter: pass,
    strictLimiter: pass,
    requireAuth: pass,
    refreshRotationTracker: tracker
  });

  const refreshHandler = getPostHandler(router, "/refresh");
  const logoutHandler = getPostHandler(router, "/logout");

  const initialRefresh = signRefreshToken({ userId: 7, sessionVersion: tokenVersion });

  // 首次刷新成功，签发带新 jti 的 refresh token
  const first = await invokePost(refreshHandler, { body: { refreshToken: initialRefresh } });
  assert.equal(first.nextError, null);
  assert.equal(first.jsonPayload.ok, true);
  assert.ok(first.jsonPayload.data.accessToken);
  assert.notEqual(first.jsonPayload.data.refreshToken, initialRefresh);
  assert.equal(versionBumps, 0);

  // 宽限期内（5 秒后）重放旧 token：拒绝 401，但不递增 auth_token_version
  currentNow += 5_000;
  const replayGrace = await invokePost(refreshHandler, { body: { refreshToken: initialRefresh } });
  assert.ok(replayGrace.nextError);
  assert.equal(replayGrace.nextError.status, 401);
  assert.equal(versionBumps, 0);

  // 宽限期外（45 秒后）重放旧 token：视为疑似盗用，拒绝 401 并递增 auth_token_version 全端吊销
  currentNow += 40_000;
  const replayCompromised = await invokePost(refreshHandler, { body: { refreshToken: initialRefresh } });
  assert.ok(replayCompromised.nextError);
  assert.equal(replayCompromised.nextError.status, 401);
  assert.equal(versionBumps, 1);

  // 之前换出来的新 refresh token 也因 sessionVersion 失效被拒绝
  const rotatedAfterRevoke = await invokePost(refreshHandler, {
    body: { refreshToken: first.jsonPayload.data.refreshToken }
  });
  assert.ok(rotatedAfterRevoke.nextError);
  assert.equal(rotatedAfterRevoke.nextError.status, 401);

  // 主动登出递增 auth_token_version
  const logoutRes = await invokePost(logoutHandler, { userId: 7 });
  assert.equal(logoutRes.nextError, null);
  assert.equal(logoutRes.jsonPayload.ok, true);
  assert.equal(versionBumps, 2);
});
