#!/usr/bin/env node
/**
 * 微信绑定 —— 行为级验证（/api/auth/wechat-bind）
 *
 * 为什么需要它：这个接口曾经**直接读 req.body.openid 落库**。
 *   openid 一旦变成"客户端可提交的身份依据"，攻击面是这样的：
 *     拿任意一个未被占用的 openid + 一个自己知道密码的账号 → 把那个微信号绑进来，
 *     而 /wechat-login 之后就是按 openid 认人的。
 *   这类问题读代码很容易"看漏"（它长得像普通入参），只能靠实测断言。
 *
 * 做法：起真实 HTTP 服务、挂**真实路由**、连**真实数据库**，
 *       用假 fetch 拦截 code -> openid 换取（微信侧无法在本地复现），
 *       其余逻辑（密码校验、openid 唯一性、签发会话）全部走真实路径。
 *
 * 用法：node scripts/verify-wechat-bind.js
 * 退出码 0 = 全部通过。测试期间创建的用户会在结束时删除。
 */

const fs = require("fs");
const path = require("path");

// 先定占位凭据，再载入 .env（载入器对已存在的键会跳过，因此占位值优先）
process.env.WECHAT_APPID = "wx_verify_placeholder";
process.env.WECHAT_SECRET = "verify_placeholder_secret";

(function loadDotEnv() {
  const file = path.resolve(__dirname, "..", ".env");
  if (!fs.existsSync(file)) return;
  for (const line of fs.readFileSync(file, "utf8").split("\n")) {
    const m = /^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/.exec(line);
    if (!m || process.env[m[1]] !== undefined) continue;
    let value = m[2];
    if (
      (value.startsWith('"') && value.endsWith('"')) ||
      (value.startsWith("'") && value.endsWith("'"))
    ) {
      value = value.slice(1, -1);
    }
    process.env[m[1]] = value;
  }
})();

const express = require("express");
const bcrypt = require("bcrypt");
const { createPool } = require("../src/db");
const { readConfig } = require("../src/config");
const { sendError } = require("../src/errors");
const { createAuthRouter } = require("../src/routes/auth");

const config = readConfig();
const pool = createPool(config);

const STAMP = Date.now().toString(36);
const USER_A = `verify_bind_a_${STAMP}`;
const USER_B = `verify_bind_b_${STAMP}`;
const USER_C = `verify_bind_c_${STAMP}`;
const PASSWORD = "VerifyBind!2026";

// 会被 code 换出来的 openid
const OPENID_FRESH = `verify_bind_fresh_${STAMP}`; // 未被占用
const OPENID_FRESH2 = `verify_bind_fresh2_${STAMP}`; // 未被占用（冒名测试用）
const OPENID_TAKEN = `verify_bind_taken_${STAMP}`; // 已绑在 USER_B 上
const OPENID_SPARE = `verify_bind_spare_${STAMP}`; // 未被占用（用户名不存在分支用）
const OPENID_CLIENT_FAKE = `verify_bind_faked_${STAMP}`; // 客户端想冒充的值，不该出现在库里

const CODE_FRESH = `verify-bind-code-fresh-${STAMP}`;
const CODE_FRESH2 = `verify-bind-code-fresh2-${STAMP}`;
const CODE_TAKEN = `verify-bind-code-taken-${STAMP}`;
const CODE_SPARE = `verify-bind-code-spare-${STAMP}`;
const CODE_INVALID = `verify-bind-code-invalid-${STAMP}`;
const CODE_TO_OPENID = {
  [CODE_FRESH]: OPENID_FRESH,
  [CODE_FRESH2]: OPENID_FRESH2,
  [CODE_TAKEN]: OPENID_TAKEN,
  [CODE_SPARE]: OPENID_SPARE
};

const passthrough = (_req, _res, next) => next();

let passed = 0;
let failed = 0;
const lines = [];
function ok(label, cond, detail) {
  cond ? (passed += 1) : (failed += 1);
  lines.push(`${cond ? "✅" : "❌"} ${label}${detail ? `  → ${detail}` : ""}`);
}

function installFakeWechatFetch() {
  const realFetch = global.fetch;
  global.fetch = async (url, options) => {
    const target = String(url);
    if (target.includes("/sns/jscode2session")) {
      const jsCode = new URL(target).searchParams.get("js_code") || "";
      const openid = CODE_TO_OPENID[jsCode];
      if (!openid) return { json: async () => ({ errcode: 40029, errmsg: "invalid code" }) };
      return { json: async () => ({ openid, session_key: "verify-fake-session-key" }) };
    }
    return realFetch(url, options);
  };
}

async function post(base, route, body) {
  const r = await fetch(`${base}${route}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
  let json = null;
  try {
    json = await r.json();
  } catch (_e) {
    /* 非 JSON 响应 */
  }
  return { status: r.status, json };
}

async function bindOpenidOf(username) {
  const [rows] = await pool.execute("SELECT wechat_openid FROM users WHERE username = ? LIMIT 1", [username]);
  return rows.length ? rows[0].wechat_openid : undefined;
}

async function createUser(username) {
  const hash = await bcrypt.hash(PASSWORD, config.bcryptRounds);
  await pool.execute(
    "INSERT INTO users (username, email, password, status, invite_code) VALUES (?, ?, ?, 'active', NULL)",
    [username, `${username}@verify.invalid`, hash]
  );
}

async function main() {
  installFakeWechatFetch();
  const ROUTE = "/api/auth/wechat-bind";

  await createUser(USER_A);
  await createUser(USER_B);
  await createUser(USER_C);
  // USER_B 的微信已绑定：用来验证「该微信已被别人绑定」
  await pool.execute("UPDATE users SET wechat_openid = ? WHERE username = ?", [OPENID_TAKEN, USER_B]);

  const app = express();
  app.use(express.json());
  app.use(
    "/api/auth",
    createAuthRouter({
      pool,
      config,
      authLimiter: passthrough,
      strictLimiter: passthrough,
      contentSecurity: null
    })
  );
  app.use((err, _req, res, _next) => sendError(res, err));

  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

  try {
    ok("config 已加载（bcryptRounds / wechatAppId 可用）", Boolean(config.wechatAppId));

    // 1) ⭐ 核心：老写法「只传 openid」必须被拒，且绝不能落库
    {
      const r = await post(base, ROUTE, { openid: OPENID_CLIENT_FAKE, username: USER_A, password: PASSWORD });
      const stored = await bindOpenidOf(USER_A);
      ok(
        "只传 openid（老写法）→ 400，且 users.wechat_openid 未被写入",
        r.status === 400 && stored === null,
        `status=${r.status} 落库值=${stored}`
      );
    }

    // 2) 缺 code（只给用户名密码）→ 400
    {
      const r = await post(base, ROUTE, { username: USER_A, password: PASSWORD });
      ok("缺 code → 400", r.status === 400, `status=${r.status}`);
    }

    // 3) 无效 code → 401，且不绑定
    {
      const r = await post(base, ROUTE, { code: CODE_INVALID, username: USER_A, password: PASSWORD });
      const errCode = r.json && r.json.error && r.json.error.code;
      const stored = await bindOpenidOf(USER_A);
      ok(
        "无效 code → 401 且未绑定",
        r.status === 401 && stored === null && ["WECHAT_CODE_INVALID", "WECHAT_AUTH_FAILED"].includes(errCode),
        `status=${r.status} code=${errCode} 落库值=${stored}`
      );
    }

    // 4) 合法 code + 错误密码 → 401，且不绑定
    {
      const r = await post(base, ROUTE, { code: CODE_FRESH, username: USER_A, password: "wrong-password" });
      const errCode = r.json && r.json.error && r.json.error.code;
      const stored = await bindOpenidOf(USER_A);
      ok(
        "合法 code + 错误密码 → 401 INVALID_CREDENTIALS 且未绑定",
        r.status === 401 && errCode === "INVALID_CREDENTIALS" && stored === null,
        `status=${r.status} code=${errCode} 落库值=${stored}`
      );
    }

    // 5) 合法 code + 正确密码 → 200，落库值必须是**服务端换出来的** openid
    {
      const r = await post(base, ROUTE, { code: CODE_FRESH, username: USER_A, password: PASSWORD });
      const data = r.json && r.json.data;
      const stored = await bindOpenidOf(USER_A);
      ok(
        "合法 code + 正确密码 → 200 且返回登录态",
        r.status === 200 && data && data.bound === true &&
          typeof data.accessToken === "string" && typeof data.refreshToken === "string",
        `status=${r.status} username=${data && data.username}`
      );
      ok(
        "绑定落库的是 code 换出来的 openid",
        stored === OPENID_FRESH,
        `期望 ${OPENID_FRESH} 实际 ${stored}`
      );
    }

    // 6) ⭐ 冒名：body 里塞别人的 openid，必须被无视
    {
      const r = await post(base, ROUTE, {
        code: CODE_FRESH2,
        username: USER_C,
        password: PASSWORD,
        openid: OPENID_TAKEN // 想抢 B 的绑定位
      });
      const storedC = await bindOpenidOf(USER_C);
      const storedB = await bindOpenidOf(USER_B);
      ok(
        "body 传 openid 被忽略：C 绑到自己的 openid，B 的绑定不受影响",
        r.status === 200 && storedC === OPENID_FRESH2 && storedB === OPENID_TAKEN,
        `status=${r.status} C=${storedC} B=${storedB}`
      );
    }

    // 7) code 换出的 openid 已绑在别人身上 → 409 OPENID_BOUND
    {
      const r = await post(base, ROUTE, { code: CODE_TAKEN, username: USER_A, password: PASSWORD });
      const errCode = r.json && r.json.error && r.json.error.code;
      const storedA = await bindOpenidOf(USER_A);
      ok(
        "该微信已绑定其他账号 → 409 OPENID_BOUND 且不覆盖原绑定",
        r.status === 409 && errCode === "OPENID_BOUND" && storedA === OPENID_FRESH,
        `status=${r.status} code=${errCode} A=${storedA}`
      );
    }

    // 8) 绑定完成后，同一微信走一键登录必须能登进这个账号（闭环）
    {
      const r = await post(base, "/api/auth/wechat-login", { code: CODE_FRESH });
      const data = r.json && r.json.data;
      const [rows] = await pool.execute("SELECT id FROM users WHERE username = ?", [USER_A]);
      ok(
        "绑定后 /wechat-login 直接登进该账号（openid → userId 一致）",
        r.status === 200 && data && data.bound === true && rows.length === 1 && data.userId === rows[0].id,
        `status=${r.status} userId=${data && data.userId}`
      );
    }

    // 9) 用户名不存在 / 密码错都不该泄露"账号是否存在"以外的信息（统一 401）
    {
      const r = await post(base, ROUTE, { code: CODE_SPARE, username: "no_such_user_verify", password: PASSWORD });
      const errCode = r.json && r.json.error && r.json.error.code;
      ok("用户名不存在 → 401 INVALID_CREDENTIALS（不暴露账号是否存在）",
        r.status === 401 && errCode === "INVALID_CREDENTIALS", `status=${r.status} code=${errCode}`);
    }
  } finally {
    try {
      await pool.execute("DELETE FROM users WHERE username IN (?, ?, ?)", [USER_A, USER_B, USER_C]);
      const [rows] = await pool.execute(
        "SELECT COUNT(*) AS n FROM users WHERE username IN (?, ?, ?)",
        [USER_A, USER_B, USER_C]
      );
      lines.push(`${rows[0].n === 0 ? "🧹" : "⚠️ "} 测试数据清理：剩余 ${rows[0].n} 行`);
    } catch (e) {
      lines.push(`⚠️  测试数据清理失败：${e.message}`);
    }
    server.close();
    await pool.end().catch(() => {});
  }

  console.log("微信绑定 —— 行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e);
  process.exit(1);
});
