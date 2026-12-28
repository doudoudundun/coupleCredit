const express = require("express");
const { ApiError } = require("../errors");
const { cache } = require("../cache");
const {
  buildSubjectOrCurrentRelationshipScope,
  invalidateOverviewForUser,
  loadActiveRelationship,
  normalizeNullableText,
  parseRequiredInteger,
} = require("../utils/queryHelpers");

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

function formatDateObj(d) {
  if (typeof d === "string") return d.slice(0, 10);
  if (d instanceof Date) {
    const year = d.getFullYear();
    const month = String(d.getMonth() + 1).padStart(2, "0");
    const day = String(d.getDate()).padStart(2, "0");
    return `${year}-${month}-${day}`;
  }
  return String(d).slice(0, 10);
}

function resolveDateString(input, required = false) {
  if (typeof input === "string" && DATE_RE.test(input)) {
    if (!required) return input;
    const date = new Date(input + "T00:00:00Z");
    if (Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === input) return input;
  }
  if (required) throw new ApiError(400, "INVALID_REQUEST", "日期格式不正确");
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

async function getUserDisplayMap(pool, userIds) {
  if (!userIds.length) return {};
  const placeholders = userIds.map(() => "?").join(",");
  const [rows] = await pool.execute(
    `SELECT id, username, nickname FROM users WHERE id IN (${placeholders})`,
    userIds
  );
  const map = {};
  for (const row of rows) {
    map[row.id] = row.nickname || row.username || `用户${row.id}`;
  }
  return map;
}

function computePrediction(records) {
  const completed = records.filter((r) => r.end_date !== null);
  if (completed.length < 2) {
    return { averageCycleDays: null, predictedNextStart: null };
  }

  const sorted = [...completed].sort(
    (a, b) => new Date(a.start_date) - new Date(b.start_date)
  );
  const cycles = [];
  for (let i = 1; i < sorted.length; i++) {
    const diff =
      (new Date(sorted[i].start_date) - new Date(sorted[i - 1].start_date)) /
      (1000 * 60 * 60 * 24);
    cycles.push(Math.round(diff));
  }

  const avg = Math.round(cycles.reduce((s, v) => s + v, 0) / cycles.length);

  // sorted is already in ascending order, last element is newest
  const lastStart = new Date(sorted[sorted.length - 1].start_date);
  lastStart.setDate(lastStart.getDate() + avg);
  const predictedStr = `${lastStart.getFullYear()}-${String(lastStart.getMonth() + 1).padStart(2, "0")}-${String(lastStart.getDate()).padStart(2, "0")}`;

  return { averageCycleDays: avg, predictedNextStart: predictedStr };
}

function createPeriodRouter({ pool }) {
  const router = express.Router();

  router.get("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const relationship = await loadActiveRelationship(pool, userId);
      const userIds = [userId];
      if (relationship) {
        if (relationship.user_id_1 !== userId) userIds.push(relationship.user_id_1);
        if (relationship.user_id_2 !== userId) userIds.push(relationship.user_id_2);
      }

      const scope = buildSubjectOrCurrentRelationshipScope(userId, relationship);
      const [rows] = await pool.execute(
        `SELECT id, user_id, start_date, end_date, note, created_at
         FROM period_records
         WHERE ${scope.clause}
         ORDER BY start_date DESC`,
        scope.params
      );

      const userNameMap = await getUserDisplayMap(pool, userIds);

      const myRecords = rows.filter((r) => r.user_id === userId);
      const prediction = computePrediction(myRecords);

      let partnerPrediction = null;
      const partnerRecords = rows.filter((r) => r.user_id !== userId);
      if (partnerRecords.length > 0) {
        partnerPrediction = computePrediction(partnerRecords);
      }

      res.json({
        ok: true,
        data: {
          records: rows.map((r) => ({
            id: r.id,
            userId: r.user_id,
            userName: userNameMap[r.user_id] || `用户${r.user_id}`,
            startDate: formatDateObj(r.start_date),
            endDate: r.end_date ? formatDateObj(r.end_date) : null,
            note: r.note,
            createdAt: r.created_at,
          })),
          averageCycleDays: prediction.averageCycleDays,
          predictedNextStart: prediction.predictedNextStart,
          partnerAverageCycleDays: partnerPrediction ? partnerPrediction.averageCycleDays : null,
          partnerPredictedNextStart: partnerPrediction ? partnerPrediction.predictedNextStart : null,
          relationshipId: relationship ? relationship.relationship_id : null,
        },
      });
    } catch (error) {
      next(error);
    }
  });

  router.post("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const startDate = resolveDateString(req.body.startDate);
      let endDate = null;
      if (Object.prototype.hasOwnProperty.call(req.body, "endDate")
          && req.body.endDate !== null && req.body.endDate !== "") {
        endDate = resolveDateString(req.body.endDate, true);
        if (endDate < startDate) {
          throw new ApiError(400, "INVALID_REQUEST", "结束日期不能早于开始日期");
        }
      }
      const note = normalizeNullableText(req.body.note);

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;

      await pool.execute(
        `UPDATE period_records SET end_date = ?, updated_at = NOW() WHERE user_id = ? AND end_date IS NULL AND start_date <= ?`,
        [startDate, userId, startDate]
      );

      const [result] = await pool.execute(
        `INSERT INTO period_records (user_id, relationship_id, start_date, end_date, note, created_at)
         VALUES (?, ?, ?, ?, ?, NOW())`,
        [userId, relationshipId, startDate, endDate, note]
      );

      invalidateOverviewForUser(cache, userId, relationship);

      res.status(201).json({ ok: true, data: { id: result.insertId } });
    } catch (error) {
      next(error);
    }
  });

  router.put("/:id", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const recordId = parseRequiredInteger(Number(req.params.id));
      const { body } = req;

      const [rows] = await pool.execute(
        `SELECT id, user_id FROM period_records WHERE id = ? LIMIT 1`,
        [recordId]
      );
      if (!rows.length) throw new ApiError(404, "NOT_FOUND", "记录不存在");
      if (rows[0].user_id !== userId) throw new ApiError(403, "FORBIDDEN", "只能修改自己的记录");

      const sets = [];
      const params = [];
      if (Object.prototype.hasOwnProperty.call(body, "startDate")) {
        sets.push("start_date = ?");
        params.push(resolveDateString(body.startDate, true));
      }
      if (Object.prototype.hasOwnProperty.call(body, "endDate")) {
        sets.push("end_date = ?");
        params.push(body.endDate === null || body.endDate === "" ? null : resolveDateString(body.endDate, true));
      }
      if (Object.prototype.hasOwnProperty.call(body, "note")) {
        sets.push("note = ?");
        params.push(normalizeNullableText(body.note));
      }

      if (sets.length > 0) {
        sets.push("updated_at = NOW()");
        params.push(recordId);
        await pool.execute(
          `UPDATE period_records SET ${sets.join(", ")} WHERE id = ?`,
          params
        );
      }

      const relationship = await loadActiveRelationship(pool, userId);
      invalidateOverviewForUser(cache, userId, relationship);

      res.json({ ok: true, message: "更新成功" });
    } catch (error) {
      next(error);
    }
  });

  router.delete("/:id", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const recordId = parseRequiredInteger(Number(req.params.id));

      const [rows] = await pool.execute(
        `SELECT id, user_id FROM period_records WHERE id = ? LIMIT 1`,
        [recordId]
      );
      if (!rows.length) throw new ApiError(404, "NOT_FOUND", "记录不存在");
      if (rows[0].user_id !== userId) throw new ApiError(403, "FORBIDDEN", "只能删除自己的记录");

      await pool.execute(`DELETE FROM period_records WHERE id = ?`, [recordId]);
      const relationship = await loadActiveRelationship(pool, userId);
      invalidateOverviewForUser(cache, userId, relationship);
      res.json({ ok: true, message: "删除成功" });
    } catch (error) {
      next(error);
    }
  });

  return router;
}

module.exports = { createPeriodRouter };
