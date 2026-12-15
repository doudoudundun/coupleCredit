const { ApiError } = require("../errors");

/**
 * 管理员白名单中间件。
 *
 * <p>只用于改「全局共享数据」的端点（当前是营养库审核：/api/nutrition/pending、
 * /api/nutrition/verify/:id）。这类数据和用户自己的账本不同——一条 AI 估算错误的热量
 * 被置成 verified=1，会影响所有人的热量计算，所以不能靠普通登录态保护。
 *
 * <p>为什么默认拒绝而不是默认放行：如果 ADMIN_USER_IDS 没配就放行，那这层保护在
 * 真正需要它的生产环境里恰好是关着的（配置遗漏不会有人发现）。默认拒绝时只要漏配，
 * 运维第一次调用就会看到明确的 503，能立刻补上。
 *
 * @param {number[]} adminUserIds 白名单用户 ID（config.adminUserIds）
 */
function createRequireAdmin(adminUserIds) {
  const allow = new Set(Array.isArray(adminUserIds) ? adminUserIds : []);
  return function requireAdmin(req, _res, next) {
    if (allow.size === 0) {
      return next(
        new ApiError(503, "ADMIN_NOT_CONFIGURED", "营养库审核未启用：服务端未配置 ADMIN_USER_IDS")
      );
    }
    const userId = Number(req.userId);
    if (!Number.isInteger(userId) || !allow.has(userId)) {
      return next(new ApiError(403, "FORBIDDEN", "需要管理员权限"));
    }
    next();
  };
}

/**
 * createNutritionRouter 未注入校验时的兜底：任何请求都拒绝。
 * 给路由一个「漏挂中间件也不会裸奔」的默认值，而不是依赖调用方记得传参。
 */
function rejectWithoutAdmin() {
  return function requireAdminUnavailable(_req, _res, next) {
    next(new ApiError(503, "ADMIN_NOT_CONFIGURED", "营养库审核未启用"));
  };
}

module.exports = { createRequireAdmin, rejectWithoutAdmin };
