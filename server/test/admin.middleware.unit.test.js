/**
 * 营养库审核权限单元测试。
 *
 * 背景：ingredient_nutrition 是全局共享表，AI 自动入库的条目一旦被置成 verified=1，
 * 所有人的热量计算都会跟着变。因此 /api/nutrition/pending 与 /verify/:id 必须按管理员
 * 白名单收口，而不是「任何登录用户都能调」。
 */
const assert = require("node:assert/strict");
const test = require("node:test");

const { createRequireAdmin, rejectWithoutAdmin } = require("../src/middleware/admin");
const { createNutritionRouter } = require("../src/routes/calorie");

function runMiddleware(middleware, req) {
  let error = null;
  middleware(req, {}, (nextError) => {
    error = nextError || null;
  });
  return error;
}

test("未配置 ADMIN_USER_IDS 时拒绝并给出明确错误码，而不是默认放行", () => {
  const error = runMiddleware(createRequireAdmin([]), { userId: 1 });
  assert.equal(error?.status, 503);
  assert.equal(error?.code, "ADMIN_NOT_CONFIGURED");
});

test("白名单外的用户被 403 拦住", () => {
  const requireAdmin = createRequireAdmin([7, 9]);
  assert.equal(runMiddleware(requireAdmin, { userId: 1 })?.code, "FORBIDDEN");
  assert.equal(runMiddleware(requireAdmin, { userId: 1 })?.status, 403);
  // 未登录（userId 缺失）同样拒绝
  assert.equal(runMiddleware(requireAdmin, {})?.code, "FORBIDDEN");
});

test("白名单内的用户放行", () => {
  const requireAdmin = createRequireAdmin([7, 9]);
  assert.equal(runMiddleware(requireAdmin, { userId: 7 }), null);
  assert.equal(runMiddleware(requireAdmin, { userId: 9 }), null);
});

test("createNutritionRouter 未注入校验时两个审核端点都默认拒绝", () => {
  const router = createNutritionRouter({ pool: { execute: async () => [[], []] } });
  const cases = [
    { path: "/pending", method: "get" },
    { path: "/verify/:id", method: "put" }
  ];
  for (const { path, method } of cases) {
    const layer = router.stack.find(
      (entry) => entry.route && entry.route.path === path && entry.route.methods[method]
    );
    assert.ok(layer, `${path} 未注册`);
    // [管理员校验, 业务处理]：校验必须是第一个
    assert.ok(layer.route.stack.length >= 2, `${path} 缺少管理员校验`);
    const error = runMiddleware(layer.route.stack[0].handle, { userId: 1 });
    assert.equal(error?.code, "ADMIN_NOT_CONFIGURED", path);
  }
});

test("rejectWithoutAdmin 兜底也会给出 503，不会被当成放行", () => {
  const error = runMiddleware(rejectWithoutAdmin(), { userId: 1 });
  assert.equal(error?.status, 503);
});
