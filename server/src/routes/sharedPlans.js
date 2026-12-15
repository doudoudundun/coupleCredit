const express = require("express");
const { ApiError } = require("../errors");
const { cache, Keys, TTL } = require("../cache");
const {
  buildSharedPlanScope,
  loadActiveRelationship,
  trimValue,
  parseRequiredInteger,
  parseRequiredFloat,
  invalidateForUser
} = require("../utils/queryHelpers");
const { withTransaction } = require("../utils/transactions");
const { enqueueActivityEvent, resolveCouplePartner } = require("../utils/activityEvents");
const { decimalStringToCents } = require("./bills");

function createSharedPlansRouter({ pool }) {
  const router = express.Router();

  function invalidateSharedPlans(userId, relationship) {
    invalidateForUser(cache, Keys.sharedPlans, userId, relationship);
  }

  async function loadAccessiblePlan(pool, planId, userId) {
    const relationship = await loadActiveRelationship(pool, userId);
    const scope = buildSharedPlanScope(userId, relationship);
    const [rows] = await pool.execute(
      `SELECT plan_id, relationship_id, created_by, name, initial_amount, current_balance, visibility, created_at, updated_at
       FROM shared_plans WHERE plan_id = ? AND ${scope.clause} LIMIT 1`,
      [planId, ...scope.params]
    );
    return { plan: rows[0] || null, relationship };
  }

  router.get("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const cached = cache.get(Keys.sharedPlans(userId));
      if (cached) return res.json(cached);

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;
      const scope = buildSharedPlanScope(userId, relationship);
      const [rows] = await pool.execute(
        `SELECT plan_id, relationship_id, created_by, name, initial_amount, current_balance, visibility, created_at, updated_at
         FROM shared_plans WHERE ${scope.clause}
         ORDER BY updated_at DESC, plan_id DESC`,
        scope.params
      );
      const items = rows.map(row => ({
        planId: row.plan_id,
        relationshipId: row.relationship_id,
        createdBy: row.created_by,
        name: row.name,
        initialAmount: row.initial_amount,
        currentBalance: row.current_balance,
        visibility: row.visibility,
        createdAt: row.created_at,
        updatedAt: row.updated_at
      }));
      const response = { ok: true, data: { items, relationshipId } };
      cache.set(Keys.sharedPlans(userId), response, TTL.SHARED_PLANS);
      res.json(response);
    } catch (error) {
      next(error);
    }
  });

  router.post("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const name = trimValue(req.body.name);
      const initialAmount = parseRequiredFloat(req.body.initialAmount ?? 0);
      const visibility = req.body.visibility === "self" ? "self" : "both";
      if (!name) throw new ApiError(400, "INVALID_REQUEST", "计划名称不能为空");

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;
      if (visibility === "both" && !relationshipId) {
        throw new ApiError(400, "NO_RELATIONSHIP", "共同可见计划需要先绑定情侣");
      }

      const storedRelationshipId = visibility === "both" ? relationshipId : null;
      const [result] = await pool.execute(
        "INSERT INTO shared_plans (relationship_id, created_by, name, initial_amount, current_balance, visibility) VALUES (?, ?, ?, ?, ?, ?)",
        [storedRelationshipId, userId, name, initialAmount, initialAmount, visibility]
      );
      invalidateSharedPlans(userId, relationship);
      res.status(201).json({ ok: true, data: { planId: result.insertId } });
    } catch (error) {
      next(error);
    }
  });

  router.post("/:id/adjust", async (req, res, next) => {
    try {
      const planId = parseRequiredInteger(parseInt(req.params.id, 10));
      const userId = parseRequiredInteger(req.userId);
      const amount = parseRequiredFloat(req.body.amount);
      if (amount <= 0) throw new ApiError(400, "INVALID_REQUEST", "调整金额必须大于0");
      const direction = req.body.direction === "out" ? "out" : "in";
      const { plan, relationship } = await loadAccessiblePlan(pool, planId, userId);
      if (!plan) throw new ApiError(404, "NOT_FOUND", "计划不存在或无权操作");

      if (direction === "out") {
        const [updateResult] = await pool.execute(
          "UPDATE shared_plans SET current_balance = current_balance - ? WHERE plan_id = ? AND current_balance >= ?",
          [amount, planId, amount]
        );
        if (updateResult.affectedRows === 0) {
          throw new ApiError(400, "INSUFFICIENT_BALANCE", "计划余额不足");
        }
      } else {
        await pool.execute(
          "UPDATE shared_plans SET current_balance = current_balance + ? WHERE plan_id = ?",
          [amount, planId]
        );
      }

      // 活动中心（F4）：共同小钱包收支给伴侣发动态；个人计划静默跳过，
      // 失败只 warn 不影响主流程（主写入已在上方完成）。
      if (plan.relationship_id != null) {
        try {
          await withTransaction(pool, async (conn) => {
            const recipientId = await resolveCouplePartner(conn, plan.relationship_id, userId);
            if (recipientId == null) return;
            const amountCents = decimalStringToCents(String(amount));
            await enqueueActivityEvent(conn, {
              relationshipId: plan.relationship_id,
              actorId: userId,
              recipientId,
              eventType: "plan.entry",
              resourceId: String(planId),
              amountCents: direction === "out" ? -amountCents : amountCents,
              titleSnapshot: plan.name
            });
          });
        } catch (activityError) {
          console.warn(`[sharedPlans] activity event failed (plan=${planId}): ${activityError.message}`);
        }
      }

      invalidateSharedPlans(userId, relationship);
      res.json({ ok: true, message: "计划余额已更新" });
    } catch (error) {
      next(error);
    }
  });

  router.delete("/:id", async (req, res, next) => {
    try {
      const planId = parseRequiredInteger(parseInt(req.params.id, 10));
      const userId = parseRequiredInteger(req.userId);
      const { plan, relationship } = await loadAccessiblePlan(pool, planId, userId);
      if (!plan) throw new ApiError(404, "NOT_FOUND", "计划不存在或无权删除");
      await pool.execute("DELETE FROM shared_plans WHERE plan_id = ?", [planId]);
      invalidateSharedPlans(userId, relationship);
      res.json({ ok: true, message: "计划已删除" });
    } catch (error) {
      next(error);
    }
  });

  return router;
}

module.exports = { createSharedPlansRouter };
