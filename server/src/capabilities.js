// 服务端能力与契约版本端点（M0，docs/FEATURE_SPACE_AND_MP_PARITY_PLAN_20261024.md §7.4）
//
// 用途：客户端（新 App）在启用依赖服务端协议的写入前，用本端点核对目标环境
// 是否真的支持该契约——不能把「旧服务端忽略新字段并返回 200」当作协议支持。
//
// 边界：本端点是非敏感、无用户数据的静态能力声明，登录前即可访问；
// 它只描述当前服务端代码具备的能力，不作为数据库迁移已在目标环境部署的证据
// （迁移状态需另行核对，见 notes）。
const express = require("express");

/**
 * 契约版本：服务端写协议的整体版本号，随协议性变更递增。
 * v1（M0）：
 *  - goals/habits 创建支持可选 expectedSpaceId/expectedCycleId 原空间绑定校验
 *    （couple 路径在关系/空间锁内比较，失配 409 RELATIONSHIP_CHANGED；个人空间 cycle=null）；
 *  - goals 当前空间 GET 透传 cycleId（relationship.version = 当前 cycle，个人为 0）；
 *  - budgets / recurring-bills 写路径在事务内 fresh 锁定复核关系上下文。
 * v2（2026-10-26，纯新增，无破坏性变更）：
 *  - moneyUnits：显式声明各端点的金额单位（单条账单=元、月度聚合=分、目标=分、预算=元），
 *    月度聚合响应内同时带 data.unit，客户端不必再靠猜；
 *  - ownership：声明哪些模块按 space/cycle 隔离、哪些只按 relationship_id 归属，
 *    并标明重绑会复用同一关系行（旧数据可能重新出现）这一已知缺口。
 * v3（2026-10-26，纯新增）：
 *  - schemaTracking：迁移台账（schema_migrations）已纳入版本管理，执行状态改由
 *    GET /api/schema 提供；本端点的 notes 不再把「迁移状态无法判断」当挡箭牌。
 */
const CONTRACT_VERSION = 3;

const CAPABILITIES = Object.freeze({
  contractVersion: CONTRACT_VERSION,
  features: {
    goals: {
      spaceBinding: Object.freeze({
        expectedSpaceId: true,
        expectedCycleId: true,
        personalCycleIsNull: true,
        mismatchErrorCode: "RELATIONSHIP_CHANGED"
      }),
      currentGoalExposesCycleId: true,
      // v2：/api/spaces/current/goal 的 data 直接给出 spaceId/cycleId，
      // 客户端不必再借道其它模块的上下文接口拿原空间
      currentGoalExposesSpaceId: true
    },
    habits: {
      spaceBinding: Object.freeze({
        expectedSpaceId: true,
        expectedCycleId: true,
        personalCycleIsNull: true,
        mismatchErrorCode: "RELATIONSHIP_CHANGED"
      }),
      // v2：GET /api/habits 的 data 同样给出 spaceId/cycleId（未绑定时均为 null）
      listExposesSpaceId: true
    },
    budgets: { transactionalRelationshipRecheck: true },
    recurringBills: { transactionalRelationshipRecheck: true }
  },
  // 金额单位口径。同一份数据在不同端点用不同单位，是既成事实（改单位会破坏在用客户端），
  // 所以这里把单位写死成机器可读的声明，客户端接入前核对而不是靠读文档猜。
  moneyUnits: Object.freeze({
    // GET /api/bills、POST/PUT 单条账单：元（DECIMAL(10,2)，上限 99,999,999.99）
    bills: "yuan",
    // GET /api/bills/monthly-stats：分（整数）；响应内 data.unit 同步为 "fen"
    billsMonthlyStats: "fen",
    // 目标金额 / 目标流水：分（整数，字段名带 Fen 后缀）
    goals: "fen",
    // 预算总额与分类预算：元
    budgets: "yuan"
  }),
  // 归属体系：决定「解绑后重绑，新关系里会不会看到上一段关系的数据」。
  ownership: Object.freeze({
    // 依赖 space_id + cycle_id，重绑新建 cycle/space → 旧数据进归档，新空间干净
    spaceScoped: Object.freeze(["housework", "diary", "goals", "habits"]),
    // 只按 relationship_id 归属，缺 cycle 维度
    relationshipScoped: Object.freeze([
      "bills", "recurringBills", "inventory", "recipes", "todos", "sharedPlans", "budgets"
    ]),
    // 重绑时复用同一 relationship_id（不是新建）→ relationshipScoped 模块的旧数据会重新可见。
    // 已知缺口，修复需给这些表补 cycle 维度并迁移历史行。
    rebindReusesRelationshipId: true
  }),
  // 迁移追踪（v3）：台账表 + 只读端点，回答「这个环境执行到第几个迁移、有没有漂移」。
  // 本端点自身仍是静态声明，动态状态一律以 /api/schema 为准。
  schemaTracking: Object.freeze({
    table: "schema_migrations",
    endpoint: "/api/schema",
    checksumDriftDetection: true,
    baselineSupported: true
  }),
  notes: [
    "本响应描述当前服务端代码支持的协议能力，供客户端决定是否启用对应写入；",
    "迁移是否已在目标环境执行，请查 GET /api/schema（读 schema_migrations 台账）；本端点只是静态声明，两者不可互相替代。",
    "spaceBinding 校验仅在客户端提供 expectedSpaceId/expectedCycleId 时生效：首次懒建个人空间时客户端可能尚无 spaceId，该场景服务端没有旧空间可保护，属预期放行；",
    "moneyUnits 与 data.unit 同源：月度聚合的单位变化会同时改这两处，客户端应以 data.unit 为准、缺省按 fen 处理；",
    "ownership.relationshipScoped 模块当前不满足「重绑后新空间不出现旧关系记录」，第二阶段的该条验收尚未达成。",
    "本端点是静态声明，不能替代对目标环境的实际验证（协议生效与否以真实请求行为测试为准）。"
  ]
});

function createCapabilitiesRouter() {
  const router = express.Router();
  router.get("/capabilities", (_req, res) => {
    res.json({ ok: true, data: CAPABILITIES });
  });
  return router;
}

module.exports = {
  createCapabilitiesRouter,
  CONTRACT_VERSION,
  CAPABILITIES
};
