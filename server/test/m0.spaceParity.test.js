// M0 服务端空间绑定与能力端点测试（docs/FEATURE_SPACE_AND_MP_PARITY_PLAN_20261024.md §7.4 / M0）
//
// 分两部分：
//  1) 纯单测：expectedSpaceId/expectedCycleId 形状校验（无数据库，随 npm test 常跑）；
//  2) 隔离 MySQL + HTTP 集成测试：显式 opt-in（V02_TEST_SOCKET=/tmp/couplecredit-v02-mysql.sock），
//     与 v02 套件共用同一套一次性 socket 数据库，不读取应用 .env、不触碰业务库。
//     启动：bash server/test/helpers/isolated-mysql.sh start
const { test } = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { parseExpectedSpaceBinding } = require("../src/utils/spaceContext");

test("parseExpectedSpaceBinding：双缺省=旧客户端不校验；形状规则与归一化", () => {
  assert.equal(parseExpectedSpaceBinding({}), null);
  assert.equal(parseExpectedSpaceBinding({ title: "x", idempotencyKey: "abcd1234" }), null);
  assert.equal(parseExpectedSpaceBinding(null), null);

  // 只提供一个字段 → 422，两个错误都指向“必须同时提供”
  assert.throws(
    () => parseExpectedSpaceBinding({ expectedSpaceId: "abc" }),
    (e) => e.status === 422 && e.code === "VALIDATION_FAILED"
      && !!e.details.fieldErrors.expectedCycleId
  );
  assert.throws(
    () => parseExpectedSpaceBinding({ expectedCycleId: null }),
    (e) => e.status === 422 && !!e.details.fieldErrors.expectedSpaceId
  );

  // 值形状不合法 → 422
  assert.throws(() => parseExpectedSpaceBinding({ expectedSpaceId: "", expectedCycleId: null }),
    (e) => !!e.details.fieldErrors.expectedSpaceId);
  assert.throws(() => parseExpectedSpaceBinding({ expectedSpaceId: "abc", expectedCycleId: "" }),
    (e) => !!e.details.fieldErrors.expectedCycleId);
  assert.throws(() => parseExpectedSpaceBinding({ expectedSpaceId: 9, expectedCycleId: null }),
    (e) => !!e.details.fieldErrors.expectedSpaceId);
  assert.throws(() => parseExpectedSpaceBinding({ expectedSpaceId: "abc", expectedCycleId: 5 }),
    (e) => !!e.details.fieldErrors.expectedCycleId);

  // 合法形状：couple（两个 id 串）与 personal（cycle 显式 null）；字符串 trim 归一化
  assert.deepEqual(parseExpectedSpaceBinding({ expectedSpaceId: "abc", expectedCycleId: "c1" }),
    { spaceId: "abc", cycleId: "c1" });
  assert.deepEqual(parseExpectedSpaceBinding({ expectedSpaceId: " abc ", expectedCycleId: null }),
    { spaceId: "abc", cycleId: null });
  assert.deepEqual(parseExpectedSpaceBinding({ expectedSpaceId: "abc", expectedCycleId: " c1 " }),
    { spaceId: "abc", cycleId: "c1" });
});

test("m0 隔离 MySQL + HTTP 空间绑定 / 能力端点回归", { skip: !process.env.V02_TEST_SOCKET }, async (t) => {
  assert.equal(process.env.V02_TEST_SOCKET, "/tmp/couplecredit-v02-mysql.sock");
  process.env.DB_PASSWORD = "unused-local-socket";
  process.env.INVITE_CODE = "synthetic-test";
  process.env.JWT_SECRET = crypto.randomBytes(32).toString("hex");
  process.env.ENCRYPTION_KEY = crypto.randomBytes(32).toString("base64");
  process.env.DIARY_MEDIA_DIR = "/tmp/couplecredit-m0-test-media";
  const mysql = require("mysql2/promise");
  const express = require("express");
  const pool = mysql.createPool({ socketPath: process.env.V02_TEST_SOCKET, user: "root", database: "v02_test", connectionLimit: 8 });
  t.after(() => pool.end());

  const tag = crypto.randomBytes(6).toString("hex");
  const ids = [];
  for (const letter of ["a", "b", "c"]) {
    const [r] = await pool.execute(
      "INSERT INTO users (username,email,password,status) VALUES (?,?,?,'active')",
      [`m0${tag}${letter}`, `${tag}${letter}@example.test`, "not-a-login-password"]
    );
    ids.push(r.insertId);
  }
  const [a, b, c] = ids;
  const [rel] = await pool.execute(
    "INSERT INTO couple_relationships (user_id_1,user_id_2,status) VALUES (?,?,'active')",
    [a, b]
  );
  const relationshipId = rel.insertId;
  const { ensureCycleForBind } = require("../src/utils/houseworkLifecycle");
  const { withTransaction } = require("../src/utils/transactions");
  const bind = () => withTransaction(pool, (conn) => ensureCycleForBind(
    conn,
    { relationship_id: relationshipId, user_id_1: a, user_id_2: b },
    new Map([[a, "M0 A"], [b, "M0 B"]])
  ));
  const ctx1 = await bind();

  const config = require("../src/config").readConfig();
  const { signToken } = require("../src/utils/jwt");
  const tokens = new Map(ids.map((id) => [id, signToken({ userId: id })]));

  const buildApp = ({ goalsPool = pool } = {}) => {
    const app = express();
    app.use(express.json());
    // 能力端点与主服务一致：挂在鉴权之前（公开、非敏感）
    app.use("/api", require("../src/capabilities").createCapabilitiesRouter());
    app.use(require("../src/middleware/auth").createRequireAuth(pool));
    app.use("/api", require("../src/routes/goals").createGoalsRouter({ pool: goalsPool }));
    app.use("/api/habits", require("../src/routes/habits").createHabitsRouter({ pool }));
    app.use("/api/budgets", require("../src/routes/budgets").createBudgetsRouter({ pool }));
    app.use("/api/recurring-bills", require("../src/routes/recurringBills").createRecurringBillsRouter({ pool }));
    app.use((error, _req, res, _next) => {
      if (!error.status) console.error("Unexpected route error:", error.code || error.message);
      require("../src/errors").sendError(res, error, _req.requestId);
    });
    return app;
  };
  const server = buildApp().listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  t.after(() => new Promise((resolve) => server.close(resolve)));
  const base = "http://127.0.0.1:" + server.address().port;

  const key = () => crypto.randomUUID();
  async function call(method, url, user, body) {
    const response = await fetch(base + url, {
      method,
      headers: {
        "Content-Type": "application/json",
        ...(user ? { Authorization: "Bearer " + tokens.get(user) } : {})
      },
      body: body === undefined ? undefined : JSON.stringify(body)
    });
    let json = null;
    try { json = await response.json(); } catch (_error) { json = null; }
    return { status: response.status, json };
  }
  async function api(method, url, user, body, status = 200) {
    const r = await call(method, url, user, body);
    assert.equal(r.status, status, `${method} ${url} -> ${r.status}: ${JSON.stringify(r.json)}`);
    return r.json && r.json.data;
  }

  await t.test("capabilities：公开非敏感，含 contractVersion 与 goals/habits.spaceBinding", async () => {
    const noAuth = await call("GET", "/api/capabilities", null);
    assert.equal(noAuth.status, 200);
    assert.equal(noAuth.json.ok, true);
    assert.ok(noAuth.json.data.contractVersion >= 1);
    assert.deepEqual(noAuth.json.data.features.goals.spaceBinding, {
      expectedSpaceId: true,
      expectedCycleId: true,
      personalCycleIsNull: true,
      mismatchErrorCode: "RELATIONSHIP_CHANGED"
    });
    assert.equal(noAuth.json.data.features.habits.spaceBinding.expectedCycleId, true);
    assert.equal(noAuth.json.data.features.budgets.transactionalRelationshipRecheck, true);
    assert.equal(noAuth.json.data.features.recurringBills.transactionalRelationshipRecheck, true);
    // 静态声明不携带任何用户/环境数据（tag 为本次运行唯一串）
    const serialized = JSON.stringify(noAuth.json);
    assert.equal(serialized.includes(tag), false);
    const withAuth = await call("GET", "/api/capabilities", a);
    assert.equal(withAuth.status, 200);
  });

  await t.test("goal 当前空间 GET：couple 透传 cycleId；无关系用户为 none/0", async () => {
    const current = await api("GET", "/api/spaces/current/goal", a);
    assert.equal(current.relationship.status, "active");
    assert.equal(current.relationship.id, relationshipId);
    // 修复点：couple 分支必须返回 cycleId（此前为 undefined，客户端拿不到权威空间版本）
    assert.equal(current.relationship.version, ctx1.cycleId);
    const solo = await api("GET", "/api/spaces/current/goal", c);
    assert.deepEqual(solo.relationship, { status: "none", id: null, version: 0 });
    assert.equal(solo.goal, null);
  });

  let coupleGoal;
  await t.test("POST goals：正确绑定成功；错误空间/周期结构化 409；形状不完整 422", async () => {
    coupleGoal = await api("POST", "/api/goals", a, {
      title: "M0 绑定目标",
      targetAmountFen: 100000,
      expectedSpaceId: ctx1.spaceId,
      expectedCycleId: ctx1.cycleId,
      idempotencyKey: key()
    });
    assert.equal(coupleGoal.spaceId, ctx1.spaceId);

    // 错误周期（旧 cycle 串）
    await api("POST", "/api/goals", b, {
      title: "旧周期", targetAmountFen: 100,
      expectedSpaceId: ctx1.spaceId, expectedCycleId: crypto.randomUUID(), idempotencyKey: key()
    }, 409);
    // 个人口径 cycle=null 与 couple 实际不符
    await api("POST", "/api/goals", b, {
      title: "null 周期", targetAmountFen: 100,
      expectedSpaceId: ctx1.spaceId, expectedCycleId: null, idempotencyKey: key()
    }, 409);
    // 错误空间
    const mismatch = await call("POST", "/api/goals", b, {
      title: "错空间", targetAmountFen: 100,
      expectedSpaceId: crypto.randomUUID(), expectedCycleId: ctx1.cycleId, idempotencyKey: key()
    });
    assert.equal(mismatch.status, 409);
    assert.equal(mismatch.json.error.code, "RELATIONSHIP_CHANGED");
    // details 携带本人当前上下文（自己可读数据），便于客户端刷新后重试
    assert.equal(mismatch.json.error.currentScope, "couple");
    assert.equal(mismatch.json.error.currentSpaceId, ctx1.spaceId);
    assert.equal(mismatch.json.error.currentCycleId, ctx1.cycleId);

    // 形状不完整：只给一个字段 → 422，不进入业务事务
    const half = await call("POST", "/api/goals", b, {
      title: "半绑定", targetAmountFen: 100, expectedSpaceId: ctx1.spaceId, idempotencyKey: key()
    });
    assert.equal(half.status, 422);
    assert.equal(half.json.error.code, "VALIDATION_FAILED");
    assert.ok(half.json.error.fieldErrors.expectedCycleId);
  });

  await t.test("POST habits：couple 绑定成功；失配 409；旧客户端缺省字段兼容", async () => {
    const habit = await api("POST", "/api/habits", a, {
      title: "M0 习惯",
      expectedSpaceId: ctx1.spaceId,
      expectedCycleId: ctx1.cycleId,
      idempotencyKey: key()
    });
    assert.equal(habit.spaceId, ctx1.spaceId);
    await api("POST", "/api/habits", b, {
      title: "旧表单", expectedSpaceId: ctx1.spaceId, expectedCycleId: crypto.randomUUID(), idempotencyKey: key()
    }, 409);
    const half = await call("POST", "/api/habits", b, { title: "半绑定", expectedCycleId: null });
    assert.equal(half.status, 422);
    // 旧客户端（两字段都缺省）不校验，按当前关系解析写入
    const legacy = await api("POST", "/api/habits", b, { title: "旧客户端习惯" });
    assert.equal(legacy.spaceId, ctx1.spaceId);
  });

  await t.test("幂等：绑定字段计入指纹；同键同 payload 回放，改 payload 409，不重复写", async () => {
    await api("POST", `/api/goals/${coupleGoal.id}/transitions`, a, { action: "archive", expectedVersion: coupleGoal.version });
    const idem = key();
    // 标题带本次运行的唯一 tag：同一隔离库可能被多次复跑，按标题计数不能跨运行串扰
    const goalTitle = `幂等目标-${tag}`;
    const payload = {
      title: goalTitle, targetAmountFen: 500,
      expectedSpaceId: ctx1.spaceId, expectedCycleId: ctx1.cycleId, idempotencyKey: idem
    };
    const first = await api("POST", "/api/goals", a, payload);
    const replay = await api("POST", "/api/goals", a, payload);
    assert.equal(replay.id, first.id);
    const [[count]] = await pool.execute("SELECT COUNT(*) n FROM couple_goals WHERE title = ?", [goalTitle]);
    assert.equal(count.n, 1);
    // 同键改 payload（含改绑定字段）→ IDEMPOTENCY_CONFLICT
    const conflict = await call("POST", "/api/goals", a, { ...payload, expectedCycleId: crypto.randomUUID() });
    assert.equal(conflict.status, 409);
    assert.equal(conflict.json.error.code, "IDEMPOTENCY_CONFLICT");

    // habits 可选幂等键同样回放
    const hk = key();
    const hp = { title: "幂等习惯", expectedSpaceId: ctx1.spaceId, expectedCycleId: ctx1.cycleId, idempotencyKey: hk };
    const h1 = await api("POST", "/api/habits", a, hp);
    const h2 = await api("POST", "/api/habits", a, hp);
    assert.equal(h2.habitId, h1.habitId);
  });

  await t.test("personal 空间：cycle=null 绑定成功；非空 cycle 失配 409；GET version=0", async () => {
    const legacy = await api("POST", "/api/goals", c, { title: "个人目标-旧客户端", targetAmountFen: 100, idempotencyKey: key() });
    const [[spaceRow]] = await pool.execute(
      "SELECT space_id FROM housework_spaces WHERE scope='personal' AND owner_user_id=?",
      [c]
    );
    assert.equal(legacy.spaceId, spaceRow.space_id);
    await api("POST", `/api/goals/${legacy.id}/transitions`, c, { action: "archive", expectedVersion: legacy.version });
    const bound = await api("POST", "/api/goals", c, {
      title: "个人目标-绑定", targetAmountFen: 100,
      expectedSpaceId: spaceRow.space_id, expectedCycleId: null, idempotencyKey: key()
    });
    assert.equal(bound.spaceId, spaceRow.space_id);
    await api("POST", "/api/goals", c, {
      title: "个人目标-错周期", targetAmountFen: 100,
      expectedSpaceId: spaceRow.space_id, expectedCycleId: ctx1.cycleId, idempotencyKey: key()
    }, 409);
    const current = await api("GET", "/api/spaces/current/goal", c);
    assert.equal(current.relationship.version, 0);
    assert.equal(current.goal.id, bound.id);
    const soloHabit = await api("POST", "/api/habits", c, {
      title: "个人习惯", expectedSpaceId: spaceRow.space_id, expectedCycleId: null, idempotencyKey: key()
    });
    assert.equal(soloHabit.spaceId, spaceRow.space_id);
  });

  let ctx2;
  let reboundGoal;
  await t.test("解绑重绑后：旧空间表单 409；新绑定成功；旧客户端仍按当前关系写入", async () => {
    await pool.execute("UPDATE couple_relationships SET status='dissolved' WHERE relationship_id=?", [relationshipId]);
    await pool.execute("UPDATE housework_relationship_cycles SET ended_at=NOW(3) WHERE cycle_id=?", [ctx1.cycleId]);
    await pool.execute("UPDATE housework_spaces SET status='closed', closed_at=NOW(3) WHERE space_id=?", [ctx1.spaceId]);
    await pool.execute("UPDATE couple_relationships SET status='active' WHERE relationship_id=?", [relationshipId]);
    ctx2 = await bind();
    assert.notEqual(ctx2.spaceId, ctx1.spaceId);
    assert.notEqual(ctx2.cycleId, ctx1.cycleId);

    await api("POST", "/api/goals", a, {
      title: "重绑旧表单", targetAmountFen: 100,
      expectedSpaceId: ctx1.spaceId, expectedCycleId: ctx1.cycleId, idempotencyKey: key()
    }, 409);
    const rebound = await api("POST", "/api/goals", a, {
      title: "重绑新表单", targetAmountFen: 100,
      expectedSpaceId: ctx2.spaceId, expectedCycleId: ctx2.cycleId, idempotencyKey: key()
    });
    assert.equal(rebound.spaceId, ctx2.spaceId);
    reboundGoal = rebound;
    // 旧客户端（无绑定字段）兼容：服务端按当前关系解析写入新空间
    const habitLegacy = await api("POST", "/api/habits", a, { title: "重绑后旧客户端" });
    assert.equal(habitLegacy.spaceId, ctx2.spaceId);
    const current = await api("GET", "/api/spaces/current/goal", a);
    assert.equal(current.relationship.version, ctx2.cycleId);
  });

  await t.test("budgets PUT：事务内 fresh 复核关系，陈旧缓存范围被 409 拒绝且不落库", async () => {
    const { cache, Keys } = require("../src/cache");
    await api("PUT", "/api/budgets", a, { total: 300 });
    const [[row]] = await pool.execute(
      "SELECT relationship_id FROM budgets WHERE user_id=? AND relationship_id IS NOT NULL AND category_id IS NULL",
      [a]
    );
    assert.equal(row.relationship_id, relationshipId);

    // 模拟竞态：进程内关系缓存已陈旧（解析到另一个 relationship），事务内复核必须拒绝
    const staleId = relationshipId + 100000;
    cache.set(Keys.relationship(a), { relationship_id: staleId, user_id_1: a, user_id_2: b });
    try {
      await api("PUT", "/api/budgets", a, { total: 999 }, 409);
      const [[staleRows]] = await pool.execute("SELECT COUNT(*) n FROM budgets WHERE relationship_id=?", [staleId]);
      assert.equal(staleRows.n, 0, "陈旧关系范围不允许落库");
    } finally {
      cache.del(Keys.relationship(a));
    }

    await api("PUT", "/api/budgets", a, { total: 350 });
    const [[row2]] = await pool.execute(
      "SELECT amount FROM budgets WHERE user_id=? AND relationship_id=? AND category_id IS NULL",
      [a, relationshipId]
    );
    assert.equal(Number(row2.amount), 350);

    // 无关系用户（个人范围）复核通过且写入私人行
    await api("PUT", "/api/budgets", c, { total: 50 });
    const [[soloRow]] = await pool.execute(
      "SELECT relationship_id, amount FROM budgets WHERE user_id=? AND relationship_id IS NULL AND category_id IS NULL",
      [c]
    );
    assert.equal(Number(soloRow.amount), 50);
  });

  await t.test("recurring-bills：模板创建事务内复核关系；陈旧缓存 409 不落库；私人模板通过", async () => {
    const template = await api("POST", "/api/recurring-bills", a, {
      title: "M0 周期", amount: 12.5, frequency: "monthly", dayOfMonth: 1, billOwner: "自己"
    }, 201);
    assert.equal(template.relationshipId, relationshipId);

    const { cache, Keys } = require("../src/cache");
    const staleId = relationshipId + 200000;
    cache.set(Keys.relationship(a), { relationship_id: staleId, user_id_1: a, user_id_2: b });
    try {
      await api("POST", "/api/recurring-bills", a, {
        title: "陈旧周期", amount: 1, frequency: "weekly", dayOfWeek: 1, billOwner: "自己"
      }, 409);
      const [[staleRows]] = await pool.execute(
        "SELECT COUNT(*) n FROM recurring_bill_templates WHERE relationship_id=?",
        [staleId]
      );
      assert.equal(staleRows.n, 0, "陈旧关系范围不允许落库");
    } finally {
      cache.del(Keys.relationship(a));
    }

    // 无关系用户：owner 恒为 1 的私人模板，复核通过
    const solo = await api("POST", "/api/recurring-bills", c, {
      title: "私人周期", amount: 2, frequency: "monthly", dayOfMonth: 15, billOwner: "自己"
    }, 201);
    assert.equal(solo.relationshipId, null);
    assert.equal(solo.owner, 1);
  });

  await t.test("recurring 模板 mutation/confirm/skip：解绑后陈旧缓存不再放行（事务内 fresh 锁定复核）", async () => {
    const { cache, Keys } = require("../src/cache");
    const { materializeRecurringTemplates } = require("../src/utils/recurringBills");
    const title = `TOCTOU 周期-${tag}`;
    // 过期 nextDueOn + 仍绑定：物化出一期 pending，供 confirm/skip 使用
    const template = await api("POST", "/api/recurring-bills", a, {
      title, amount: 5, frequency: "monthly", dayOfMonth: 1, nextDueOn: "2026-01-01", billOwner: "自己"
    }, 201);
    assert.equal(template.relationshipId, relationshipId);
    await materializeRecurringTemplates(pool, a);
    const [[instance]] = await pool.execute(
      `SELECT i.id FROM recurring_bill_instances i
         JOIN recurring_bill_templates t ON t.id = i.template_id
        WHERE t.title = ? AND i.status = 'pending' LIMIT 1`,
      [title]
    );
    assert.ok(instance, "已物化 pending 期次");

    // 直接落库解绑（不动应用缓存），再把「仍是该关系」的陈旧条目塞回进程内缓存：
    // 旧实现（事务内读缓存）会据此放行模板操作并把账单写进已解散的关系
    await pool.execute("UPDATE couple_relationships SET status='dissolved' WHERE relationship_id=?", [relationshipId]);
    cache.set(Keys.relationship(a), { relationship_id: relationshipId, user_id_1: a, user_id_2: b });
    try {
      await api("PATCH", `/api/recurring-bills/${template.id}`, a, { amount: 6 }, 404);
      await api("POST", `/api/recurring-bills/instances/${instance.id}/confirm`, a, {}, 404);
      await api("POST", `/api/recurring-bills/instances/${instance.id}/skip`, a, {}, 404);
      await api("DELETE", `/api/recurring-bills/${template.id}`, a, undefined, 404);
      // confirm 未生成账单；期次仍是 pending（可被后续正当流程处理）
      const [[billCount]] = await pool.execute("SELECT COUNT(*) n FROM bills WHERE title = ?", [title]);
      assert.equal(billCount.n, 0, "已解散关系不得经 confirm 生成账单");
      const [[instanceState]] = await pool.execute("SELECT status FROM recurring_bill_instances WHERE id = ?", [instance.id]);
      assert.equal(instanceState.status, "pending");
    } finally {
      cache.del(Keys.relationship(a));
      await pool.execute("UPDATE couple_relationships SET status='active' WHERE relationship_id=?", [relationshipId]);
    }

    // 关系恢复后（缓存已清）操作重新可用：skip 走通即证明 404 来自关系复核而非路径错误
    await api("POST", `/api/recurring-bills/instances/${instance.id}/skip`, a, {});
    const [[skipped]] = await pool.execute("SELECT status FROM recurring_bill_instances WHERE id = ?", [instance.id]);
    assert.equal(skipped.status, "skipped");
  });

  await t.test("故障注入：绑定校验通过后写入失败整体回滚，同键重试只写一次", async () => {
    // 复用 v02 套件的 faulty pool 设施：仅 goals 路由用它，鉴权等仍走真实 pool
    const faulty = {
      getConnection: async () => {
        const conn = await pool.getConnection();
        return new Proxy(conn, {
          get(target, prop) {
            if (prop === "execute") {
              return async (sql, args) => {
                if (/INSERT INTO couple_goals\b/.test(sql)) throw Error("injected fault");
                return target.execute(sql, args);
              };
            }
            return typeof target[prop] === "function" ? target[prop].bind(target) : target[prop];
          }
        });
      }
    };
    const app2 = buildApp({ goalsPool: faulty });
    const server2 = app2.listen(0, "127.0.0.1");
    await new Promise((resolve) => server2.once("listening", resolve));
    t.after(() => new Promise((resolve) => server2.close(resolve)));
    const base2 = "http://127.0.0.1:" + server2.address().port;

    // ctx2 已有 active 目标（重绑新表单），先归档腾出唯一 active 位
    await api("POST", `/api/goals/${reboundGoal.id}/transitions`, a, { action: "archive", expectedVersion: reboundGoal.version });

    const idem = key();
    const goalTitle = `故障注入目标-${tag}`;
    const payload = {
      title: goalTitle, targetAmountFen: 100,
      expectedSpaceId: ctx2.spaceId, expectedCycleId: ctx2.cycleId, idempotencyKey: idem
    };
    const fail = await fetch(base2 + "/api/goals", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer " + tokens.get(a) },
      body: JSON.stringify(payload)
    });
    assert.equal(fail.status, 500);
    const [[goalCount]] = await pool.execute("SELECT COUNT(*) n FROM couple_goals WHERE title=?", [goalTitle]);
    assert.equal(goalCount.n, 0, "业务写入随事务回滚");
    const [[idemCount]] = await pool.execute("SELECT COUNT(*) n FROM idempotency_records WHERE idem_key=?", [idem]);
    assert.equal(idemCount.n, 0, "幂等占位随事务回滚，同键可安全重试");

    // 同键同 payload 在真实 pool 上重试成功，再次重试回放，不重复写
    const retry = await api("POST", "/api/goals", a, payload);
    const replay = await api("POST", "/api/goals", a, payload);
    assert.equal(replay.id, retry.id);
    const [[goalCount2]] = await pool.execute("SELECT COUNT(*) n FROM couple_goals WHERE title=?", [goalTitle]);
    assert.equal(goalCount2.n, 1);
  });
});
