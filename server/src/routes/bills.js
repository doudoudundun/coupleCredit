const express = require("express");
const { ApiError } = require("../errors");
const { cache, Keys, TTL } = require("../cache");
const {
  invalidateOverviewForUser,
  buildCoupleOrPrivateScope,
  buildSharedPlanScope,
  loadActiveRelationship,
  trimValue,
  parseOptionalInteger,
  parseRequiredInteger,
  parseRequiredAmount
} = require("../utils/queryHelpers");
const { withTransaction } = require("../utils/transactions");
const { withIdempotency, requireIdempotencyKey } = require("../utils/idempotency");
const { parseIncomeType } = require("../utils/dataValidation");
const { isUuid, resolveWritableCategory } = require("../utils/categoryScope");
const { materializeRecurringTemplates } = require("../utils/recurringBills");
const { enqueueActivityEvent } = require("../utils/activityEvents");
const { loadActiveRelationshipFresh } = require("../utils/spaceContext");

// 账单图片（照片 / 小票凭证）：最多 4 张，只接受站内上传路径或 https 绝对地址。
// 约定与物资共用 src/utils/imageList.js（undefined=保留、[]=清空）。
const MAX_BILL_IMAGES = 4;
const { normalizeImageList, serializeImageList, parseImageList } = require("../utils/imageList");

function normalizeBillImages(value, label) {
  return normalizeImageList(value, label, MAX_BILL_IMAGES);
}

/** 入库前序列化：undefined / null → NULL，数组 → JSON 字符串 */
const serializeBillImages = serializeImageList;

/** 读取时反序列化：容忍 NULL、JSON 字符串、以及历史异常数据 */
const parseBillImages = parseImageList;
const { signedMediaFields } = require("../utils/mediaRef");

/**
 * 月报聚合（RETENTION_MONTHLY_SPEC_20261003 §6.2）：DECIMAL 聚合结果 mysql2 以字符串
 * 返回（如 "328.00"），这里按十进制字符串精确转整数分，全程不经浮点乘 100。
 */
function decimalStringToCents(value) {
  if (value === null || value === undefined) return 0;
  const text = typeof value === "number" ? value.toFixed(2) : String(value).trim();
  const negative = text.startsWith("-");
  const [intPart = "0", fracPart = ""] = (negative ? text.slice(1) : text).split(".");
  const frac2 = `${fracPart}00`.slice(0, 2);
  const cents = Number(intPart || "0") * 100 + Number(frac2 || "0");
  return negative ? -cents : cents;
}

async function resolveBillOwnership(pool, reqBody, userId) {
  const relationship = await loadActiveRelationship(pool, userId);
  return resolveBillOwnershipInScope(reqBody, userId, relationship);
}

function resolveBillOwnershipInScope(reqBody, userId, relationship) {
  const relationshipId = relationship ? relationship.relationship_id : null;

  if (reqBody.billOwner === undefined) {
    const owner = parseRequiredInteger(reqBody.owner);
    const isHelp = parseRequiredInteger(reqBody.isHelp ?? 0);
    if (![1, 2, 3].includes(owner) || ![0, 1].includes(isHelp)) {
      throw new ApiError(400, "INVALID_REQUEST", "账单归属参数无效");
    }
    return {
      relationship,
      relationshipId,
      owner,
      isHelp
    };
  }

  const billOwner = trimValue(reqBody.billOwner);
  if (!billOwner) {
    throw new ApiError(400, "INVALID_REQUEST", "请求参数不完整或格式不正确");
  }

  if (billOwner === "自己") {
    if (!relationship) {
      return {
        relationship,
        relationshipId: null,
        owner: 1,
        isHelp: 0
      };
    }

    return {
      relationship,
      relationshipId: relationship.relationship_id,
      owner: relationship.user_id_1 === userId ? 1 : 2,
      isHelp: 0
    };
  }

  if (billOwner === "对方") {
    if (!relationship) {
      return {
        relationship,
        relationshipId: null,
        owner: 2,
        isHelp: 1
      };
    }

    return {
      relationship,
      relationshipId: relationship.relationship_id,
      owner: relationship.user_id_1 === userId ? 2 : 1,
      isHelp: 1
    };
  }

  if (billOwner === "共同") {
    if (!relationship) {
      return {
        relationship,
        relationshipId: null,
        owner: 3,
        isHelp: 0
      };
    }

    return {
      relationship,
      relationshipId: relationship.relationship_id,
      owner: 3,
      isHelp: 0
    };
  }

  throw new ApiError(400, "INVALID_REQUEST", `不支持的billOwner类型或缺少情侣关系: ${billOwner}`);
}

/** 账单相关缓存失效（列表/月报/总览），供周期记账 confirm 等复用。 */
function invalidateBillCaches(userId, relationship) {
  const ids = new Set([userId]);
  if (relationship) {
    ids.add(relationship.user_id_1);
    ids.add(relationship.user_id_2);
  }
  for (const id of ids) {
    cache.delPrefix(`bills:${id}:`);
  }
  invalidateOverviewForUser(cache, userId, relationship);
}

/** RFC4180 字段转义：含逗号/引号/换行时包引号并把引号翻倍。 */
function csvEscape(value) {
  const text = value === null || value === undefined ? "" : String(value);
  if (/[",\r\n]/.test(text)) {
    return `"${text.replace(/"/g, '""')}"`;
  }
  return text;
}

function createBillsRouter({ pool, config }) {
  const router = express.Router();

  async function loadBillForMutation(billId, userId, { db = pool, forUpdate = false } = {}) {
    const relationship = forUpdate
      ? await loadActiveRelationshipFresh(db, userId, true)
      : await loadActiveRelationship(db, userId);
    const [rows] = await db.execute(
      `SELECT bill_id, relationship_id, shared_plan_id, owner, user_id, income_type, amount
       FROM bills WHERE bill_id = ? LIMIT 1${forUpdate ? " FOR UPDATE" : ""}`,
      [billId]
    );
    if (rows.length === 0) {
      throw new ApiError(404, "NOT_FOUND", "账单不存在或无权操作");
    }

    const bill = rows[0];
    if (bill.relationship_id == null) {
      if (bill.user_id !== userId) {
        throw new ApiError(404, "NOT_FOUND", "账单不存在或无权操作");
      }
      return {
        bill,
        relationship,
        mutationClause: "bill_id = ? AND relationship_id IS NULL AND user_id = ?",
        mutationParams: [billId, userId]
      };
    }

    if (!relationship || bill.relationship_id !== relationship.relationship_id) {
      throw new ApiError(404, "NOT_FOUND", "账单不存在或无权操作");
    }

    const userRole = relationship.user_id_1 === userId ? 1 : 2;
    const isCreator = bill.user_id === userId;
    const isSubject = Number(bill.owner) === 3 || Number(bill.owner) === userRole;
    if (!isCreator && !isSubject) {
      throw new ApiError(404, "NOT_FOUND", "账单不存在或无权操作");
    }

    return {
      bill,
      relationship,
      mutationClause: "bill_id = ? AND relationship_id = ?",
      mutationParams: [billId, relationship.relationship_id]
    };
  }

  async function lockPlanForBill(conn, bill, userId, relationship) {
    const planScope = buildSharedPlanScope(userId, bill.relationship_id == null ? null : relationship);
    const [plans] = await conn.execute(
      `SELECT plan_id, current_balance FROM shared_plans
       WHERE plan_id = ? AND ${planScope.clause} LIMIT 1 FOR UPDATE`,
      [bill.shared_plan_id, ...planScope.params]
    );
    if (plans.length === 0) {
      throw new ApiError(404, "NOT_FOUND", "共同计划不存在或无权使用");
    }
    return plans[0];
  }

  async function adjustPlanBalance(conn, bill, userId, relationship, delta) {
    if (!bill.shared_plan_id || delta === 0) return;

    await lockPlanForBill(conn, bill, userId, relationship);
    const planScope = buildSharedPlanScope(userId, bill.relationship_id == null ? null : relationship);

    if (delta > 0) {
      const [result] = await conn.execute(
        `UPDATE shared_plans SET current_balance = current_balance + ?
         WHERE plan_id = ? AND ${planScope.clause}`,
        [delta, bill.shared_plan_id, ...planScope.params]
      );
      if (result.affectedRows === 0) {
        throw new ApiError(404, "NOT_FOUND", "共同计划不存在或无权使用");
      }
      return;
    }

    const amount = -delta;
    const [result] = await conn.execute(
      `UPDATE shared_plans SET current_balance = current_balance - ?
       WHERE plan_id = ? AND ${planScope.clause} AND current_balance >= ?`,
      [amount, bill.shared_plan_id, ...planScope.params, amount]
    );
    if (result.affectedRows === 0) {
      throw new ApiError(400, "INSUFFICIENT_BALANCE", "小钱包余额不足");
    }
  }

  function partnerIdOf(relationship, userId) {
    if (!relationship) return null;
    return Number(relationship.user_id_1) === Number(userId)
      ? Number(relationship.user_id_2)
      : Number(relationship.user_id_1);
  }

  // 活动中心（F4）：关系账单的创建/删除给伴侣发动态。私人账单（relationship_id
  // NULL）不进伴侣收件箱；任何失败只 warn，绝不影响主流程/所在事务。
  async function tryEnqueueBillActivity(conn, { relationshipId, relationship, userId, eventType, billId, title, amount }) {
    if (relationshipId == null || !relationship) return;
    try {
      await enqueueActivityEvent(conn, {
        relationshipId,
        actorId: userId,
        recipientId: partnerIdOf(relationship, userId),
        eventType,
        resourceId: String(billId),
        amountCents: decimalStringToCents(String(amount)),
        titleSnapshot: title
      });
    } catch (error) {
      console.warn(`[bills] activity event failed (${eventType} bill=${billId}): ${error.message}`);
    }
  }

  // 列表读路径（spec 9）：返回 categoryId + 保存时快照 + 分类当前信息；
  // 历史 NULL 行 category 为 null，归档分类仍随快照可读（status: "archived"）。
  const BILL_CATEGORY_SELECT = `b.category_id as categoryId, b.category_name_snapshot as categoryNameSnapshot, b.category_icon_snapshot as categoryIconSnapshot,
                 ic.name as categoryName, ic.icon_type as categoryIconType, ic.icon_value as categoryIconValue, ic.color as categoryColor, ic.status as categoryStatus`;
  const BILL_CATEGORY_JOIN = "LEFT JOIN item_categories ic ON ic.id = b.category_id";

  // 归属视角换算（出参口径）：self / partner / common。
  //
  // 🔴 owner 1/2 是**关系位**，不是「登录者视角」（2026-10-25 修复，自检 P0-2）：
  //   写入路径把「自己」记为 user_id_1 所在的位（1）、「对方」记为 user_id_2 所在的位（2）。
  //   关系里的第二个人（user_id_2）如果不换算，自己记的账会显示成「对方」——
  //   连带的月份筛选、scope=self 统计、编辑回填全部错位。所以出参必须补 viewerOwner，
  //   与 /export、/monthly-stats 的 selfOwner 换算保持同一口径。
  //   私人账单（relationship_id 为 NULL）没有关系位可换：1 就是本人，与 /export 一致。
  function viewerOwnerOf(owner, billRelationshipId, relationship, userId) {
    const value = Number(owner);
    if (value === 3) return "common";
    const selfOwner =
      billRelationshipId != null && relationship
        ? Number(relationship.user_id_1) === Number(userId) ? 1 : 2
        : 1; // 私人账单 / 关系已结束：owner=1 即自己（历史口径）
    return value === selfOwner ? "self" : "partner";
  }

  function mapBillRow(row, viewerContext) {
    const {
      categoryName, categoryIconType, categoryIconValue, categoryColor, categoryStatus,
      ...rest
    } = row;
    return {
      ...rest,
      // 前端只认这个：原始 owner 保留兼容（老客户端 / 报表工具），但语义是关系位，不可直读。
      viewerOwner: viewerOwnerOf(
        row.owner,
        row.relationshipId,
        viewerContext ? viewerContext.relationship : null,
        viewerContext ? viewerContext.userId : null
      ),
      categoryId: row.categoryId || null,
      categoryNameSnapshot: row.categoryNameSnapshot || null,
      categoryIconSnapshot: row.categoryIconSnapshot || null,
      category: row.categoryId
        ? {
            categoryId: row.categoryId,
            name: categoryName || row.categoryNameSnapshot || null,
            icon: categoryIconType ? { type: categoryIconType, value: categoryIconValue } : null,
            color: categoryColor || null,
            status: categoryStatus || null
          }
        : null,
      photos: parseBillImages(row.photos),
      receipts: parseBillImages(row.receipts),
      // 受保护通道（M-4）：站内 /uploads 图另给一份带签名的 /api/media 地址，
      // 外链原样保留。老客户端继续读 photos/receipts（公开通道过渡期仍在）。
      ...signedMediaFields({
        secret: config && config.jwtSecret,
        module: "bills",
        id: row.billId,
        photos: parseBillImages(row.photos),
        receipts: parseBillImages(row.receipts),
        viewerId: viewerContext && viewerContext.userId
      })
    };
  }

  router.post("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const sharedPlanId = parseOptionalInteger(req.body.sharedPlanId);
      // Normalize client intent before reading mutable relationship/category context.
      const ownerIntent = req.body.billOwner === undefined
        ? { owner: parseRequiredInteger(req.body.owner), isHelp: parseRequiredInteger(req.body.isHelp ?? 0) }
        : { billOwner: trimValue(req.body.billOwner) };
      resolveBillOwnershipInScope(ownerIntent, userId, null); // validate even on replay
      let relationship = null;
      const title = trimValue(req.body.title);
      const amount = parseRequiredAmount(req.body.amount);
      const date = trimValue(req.body.date);
      const time = trimValue(req.body.time);
      const incomeType = parseIncomeType(req.body.incomeType);
      const photos = normalizeBillImages(req.body.photos, "照片");
      const receipts = normalizeBillImages(req.body.receipts, "小票凭证");

      // categoryId（spec 第 9 节）：显式提供时优先于 legacy 字符串 type，
      // 服务端按分类解析显示名称并写快照；未提供时走旧字符串路径，行为不变。
      if (req.body.categoryId != null && !isUuid(req.body.categoryId)) {
        throw new ApiError(400, "INVALID_REQUEST", "categoryId 必须是 UUID 字符串");
      }
      const categoryId = req.body.categoryId == null ? null : req.body.categoryId.toLowerCase();
      const legacyType = trimValue(req.body.type);

      // 备注（title）是**选填**：前端 placeholder 写的就是「点击输入备注，如：午餐」，
      // 而最常见的一步操作是「只填金额 + 选分类」。老实现把 title 列为必填，
      // 于是这两种最常见路径直接被 400 打回（自检 P1-3）。
      // 空备注统一存空串（title 列 NOT NULL，不能存 NULL）：列表用分类名兜底展示，
      // 详情/编辑读回来是空串，等价于「没有备注」。
      if ((!categoryId && !legacyType) || !date || !time) {
        throw new ApiError(400, "INVALID_REQUEST", "请求参数不完整或格式不正确");
      }

      // 一条统一的写事务：插入账单 + 计划余额调整 + 共同动态必须同生共死。
      // 带幂等键时它还会与「幂等回执」同一个事务提交（见 withIdempotency），
      // 这样绝不会出现「账单已写入、回执没存上」→ 客户端超时重试再记一笔（自检 P0-3）。
      const createInTx = async (conn) => {
        let insertId;
        relationship = await loadActiveRelationshipFresh(conn, userId, true);
        const { relationshipId, owner, isHelp } = resolveBillOwnershipInScope(ownerIntent, userId, relationship);
        const categorySnapshot = categoryId == null ? null : await resolveWritableCategory(conn, {
          userId, relationshipId, domain: "bills",
          direction: incomeType === 1 ? "income" : "expense", categoryId
        });
        const type = categorySnapshot ? categorySnapshot.name : legacyType;

        if (sharedPlanId) {
          const planScope = buildSharedPlanScope(userId, relationship, "sp");
          const [plans] = await conn.execute(
            `SELECT sp.plan_id, sp.current_balance FROM shared_plans sp
             WHERE sp.plan_id = ? AND ${planScope.clause} LIMIT 1 FOR UPDATE`,
            [sharedPlanId, ...planScope.params]
          );
          if (plans.length === 0) throw new ApiError(404, "NOT_FOUND", "共同计划不存在或无权使用");
          if (incomeType === 0 && parseFloat(plans[0].current_balance) < amount) {
            throw new ApiError(400, "INSUFFICIENT_BALANCE", "小钱包余额不足");
          }
        }

        const [result] = await conn.execute(
          "INSERT INTO bills (relationship_id, shared_plan_id, owner, user_id, title, type, amount, date, time, income_type, is_help, photos, receipts, category_id, category_name_snapshot, category_icon_snapshot) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          [relationshipId, sharedPlanId, owner, userId, title, type, amount, date, time, incomeType, isHelp, serializeBillImages(photos), serializeBillImages(receipts), categoryId, categorySnapshot ? categorySnapshot.name : null, categorySnapshot ? categorySnapshot.icon_value : null]
        );
        insertId = result.insertId;

        if (sharedPlanId) {
          if (incomeType === 0) {
            const [updateResult] = await conn.execute(
              "UPDATE shared_plans SET current_balance = current_balance - ? WHERE plan_id = ? AND current_balance >= ?",
              [amount, sharedPlanId, amount]
            );
            if (updateResult.affectedRows === 0) {
              throw new ApiError(400, "INSUFFICIENT_BALANCE", "小钱包余额不足");
            }
          } else {
            await conn.execute("UPDATE shared_plans SET current_balance = current_balance + ? WHERE plan_id = ?", [amount, sharedPlanId]);
          }
        }

        // 关系账单给伴侣发动态；tryEnqueueBillActivity 自身吞掉失败，不拖垮记账主流程
        if (relationshipId) {
          await tryEnqueueBillActivity(conn, {
            relationshipId, relationship, userId, eventType: "bill.created",
            billId: insertId, title, amount
          });
        }

        return {
          billId: insertId,
          relationshipId,
          sharedPlanId,
          owner,
          // 与列表同口径：owner 是关系位，viewerOwner 才是「这笔账算谁的」的登录者视角
          viewerOwner: viewerOwnerOf(owner, relationshipId, relationship, userId),
          userId,
          title,
          type,
          amount,
          date,
          time,
          incomeType,
          isHelp,
          photos: photos || [],
          receipts: receipts || [],
          categoryId,
          categoryNameSnapshot: categorySnapshot ? categorySnapshot.name : null,
          categoryIconSnapshot: categorySnapshot ? categorySnapshot.icon_value : null
        };
      };

      // 幂等键（G06）：前端表单会话首次提交时生成，超时/失败重试复用同键。
      // 没有键时仍走普通事务 —— 安卓与老版本客户端不带该字段，不能因此 422。
      const idempotencyKey = req.body.idempotencyKey === undefined || req.body.idempotencyKey === null
        ? null
        : requireIdempotencyKey(req.body.idempotencyKey);

      let data;
      if (idempotencyKey) {
        const outcome = await withIdempotency(pool, {
          userId,
          scope: "bill.create",
          key: idempotencyKey,
          // 只哈希**客户端提交的已归一化字段**：关系/归属位是服务端上下文，
          // 放进哈希会让「解绑后重试同键」变成 409 冲突，而不是回放第一次的结果。
          payload: {
            version: 2, title, type: categoryId == null ? legacyType : null, amount, date, time, incomeType, sharedPlanId,
            photos: photos || [], receipts: receipts || [], categoryId,
            ownership: ownerIntent
          },
          // Old receipts hashed resolved owner/isHelp and category names. Rebuild that
          // exact hash from the committed receipt, retaining all client intent fields.
          legacyPayloadForReplay: receipt => {
            if (!receipt || (receipt.categoryId == null ? null : String(receipt.categoryId).toLowerCase()) !== categoryId) return null;
            return {
              title, type: categoryId == null ? legacyType : receipt.type,
              amount, date, time, incomeType, sharedPlanId,
              photos: photos || [], receipts: receipts || [], categoryId: receipt.categoryId ?? null,
              billOwner: trimValue(req.body.billOwner),
              owner: ownerIntent.billOwner === undefined ? ownerIntent.owner : receipt.owner,
              isHelp: ownerIntent.billOwner === undefined ? ownerIntent.isHelp : receipt.isHelp
            };
          }
        }, createInTx);
        data = outcome.result;
      } else {
        data = await withTransaction(pool, createInTx);
      }

      if (sharedPlanId) {
        if (relationship) {
          cache.del(Keys.sharedPlans(relationship.user_id_1));
          cache.del(Keys.sharedPlans(relationship.user_id_2));
        } else {
          cache.del(Keys.sharedPlans(userId));
        }
      }
      invalidateBillCaches(userId, relationship);
      // 重放时返回与首次完全一致的响应体（201 + 同一 billId），客户端无需区分两条路径
      res.status(201).json({ ok: true, message: "账单创建成功", data });
    } catch (error) {
      next(error);
    }
  });

  // 查询账单列表
  router.get("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const year = parseInt(req.query.year);
      const month = parseInt(req.query.month);

      if (!year || !month) {
        throw new ApiError(400, "INVALID_REQUEST", "缺少年月参数");
      }

      // 周期记账懒物化（F1）：同一自然日同一 scope 已物化/无到期模板时走内存节流与只读探测，
      // 避免高频列表读取反复开启写事务加锁；失败不阻塞列表本身。
      const relationship = await loadActiveRelationship(pool, userId);
      try {
        await materializeRecurringTemplates(pool, userId, { relationship, lazy: true });
      } catch (error) {
        console.warn(`[bills] recurring materialize failed for user ${userId}: ${error.message}`);
      }

      const cached = cache.get(Keys.bills(userId, year, month));
      if (cached) return res.json(cached);

      const monthStr = String(month).padStart(2, '0');
      const dateStart = `${year}-${monthStr}-01`;
      const dateEnd = month === 12 ? `${Number(year) + 1}-01-01` : `${year}-${String(Number(month) + 1).padStart(2, '0')}-01`;

      const relationshipId = relationship ? relationship.relationship_id : null;

      let query;
      let params;

      if (relationshipId) {
        query = `SELECT b.bill_id as billId, b.user_id as userId, b.shared_plan_id as sharedPlanId, sp.name as sharedPlanName, b.title, b.type, b.amount, DATE_FORMAT(b.date, '%Y-%m-%d') as date, b.time, b.income_type as incomeType, b.owner, b.is_help as isHelp, b.relationship_id as relationshipId, b.photos, b.receipts, ${BILL_CATEGORY_SELECT}
                 FROM bills b
                 LEFT JOIN shared_plans sp ON sp.plan_id = b.shared_plan_id
                 ${BILL_CATEGORY_JOIN}
                 WHERE (b.relationship_id = ? OR (b.user_id = ? AND b.relationship_id IS NULL))
                 AND b.date >= ? AND b.date < ?
                 ORDER BY b.date DESC, b.bill_id DESC`;
        params = [relationshipId, userId, dateStart, dateEnd];
      } else {
        query = `SELECT b.bill_id as billId, b.user_id as userId, b.shared_plan_id as sharedPlanId, sp.name as sharedPlanName, b.title, b.type, b.amount, DATE_FORMAT(b.date, '%Y-%m-%d') as date, b.time, b.income_type as incomeType, b.owner, b.is_help as isHelp, b.relationship_id as relationshipId, b.photos, b.receipts, ${BILL_CATEGORY_SELECT}
                 FROM bills b
                 LEFT JOIN shared_plans sp ON sp.plan_id = b.shared_plan_id
                 ${BILL_CATEGORY_JOIN}
                 WHERE b.user_id = ? AND b.relationship_id IS NULL
                 AND b.date >= ? AND b.date < ?
                 ORDER BY b.date DESC, b.bill_id DESC`;
        params = [userId, dateStart, dateEnd];
      }

      const [rows] = await pool.execute(query, params);

      // photos / receipts 以 JSON 字符串存库，出参统一转成数组（前端按数组消费）；
      // viewerOwner 按登录者在关系里的位次换算（见 viewerOwnerOf），前端归属展示/筛选只认它
      const bills = rows.map((row) => mapBillRow(row, { relationship, userId }));

      const responseData = {
        ok: true,
        message: "查询成功",
        data: {
          bills,
          relationshipId,
          year,
          month
        }
      };
      cache.set(Keys.bills(userId, year, month), responseData, TTL.BILLS);
      res.json(responseData);
    } catch (error) {
      next(error);
    }
  });

  // 跨月账单搜索：按标题/备注、分类、小钱包名称、金额或日期模糊匹配，权限口径与月列表一致
  router.get("/search", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const rawQuery = typeof req.query.q === "string" ? req.query.q.trim() : "";
      if (!rawQuery) {
        throw new ApiError(400, "INVALID_REQUEST", "请输入搜索关键词");
      }
      if (rawQuery.length > 64) {
        throw new ApiError(400, "INVALID_REQUEST", "搜索关键词过长（最多 64 字）");
      }
      const parsedLimit = Number.parseInt(String(req.query.limit ?? "60"), 10);
      const limit = Number.isFinite(parsedLimit)
        ? Math.max(1, Math.min(100, parsedLimit))
        : 60;

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;

      // SQL-standard LIKE 转义（使用 ! 作为转义符，避免受 NO_BACKSLASH_ESCAPES 影响）
      const escaped = rawQuery.replace(/[!%_]/g, (ch) => `!${ch}`);
      const likePattern = `%${escaped}%`;

      const scopeWhere = relationshipId
        ? "(b.relationship_id = ? OR (b.user_id = ? AND b.relationship_id IS NULL))"
        : "b.user_id = ? AND b.relationship_id IS NULL";
      const scopeParams = relationshipId ? [relationshipId, userId] : [userId];

      const query = `SELECT b.bill_id as billId, b.user_id as userId, b.shared_plan_id as sharedPlanId, sp.name as sharedPlanName, b.title, b.type, b.amount, DATE_FORMAT(b.date, '%Y-%m-%d') as date, b.time, b.income_type as incomeType, b.owner, b.is_help as isHelp, b.relationship_id as relationshipId, b.photos, b.receipts, ${BILL_CATEGORY_SELECT}
               FROM bills b
               LEFT JOIN shared_plans sp ON sp.plan_id = b.shared_plan_id
               ${BILL_CATEGORY_JOIN}
               WHERE ${scopeWhere}
               AND (
                 b.title LIKE ? ESCAPE '!'
                 OR b.type LIKE ? ESCAPE '!'
                 OR b.category_name_snapshot LIKE ? ESCAPE '!'
                 OR ic.name LIKE ? ESCAPE '!'
                 OR sp.name LIKE ? ESCAPE '!'
                 OR CAST(b.amount AS CHAR) LIKE ? ESCAPE '!'
                 OR DATE_FORMAT(b.date, '%Y-%m-%d') LIKE ? ESCAPE '!'
               )
               ORDER BY b.date DESC, b.bill_id DESC
               LIMIT ${limit}`;
      const params = [
        ...scopeParams,
        likePattern,
        likePattern,
        likePattern,
        likePattern,
        likePattern,
        likePattern,
        likePattern
      ];

      const [rows] = await pool.execute(query, params);
      const bills = rows.map((row) => mapBillRow(row, { relationship, userId }));

      res.json({
        ok: true,
        message: "搜索成功",
        data: {
          bills,
          query: rawQuery,
          total: bills.length,
          relationshipId
        }
      });
    } catch (error) {
      next(error);
    }
  });

  // 月报历史基线（RETENTION_MONTHLY_SPEC_20261003 §6.2）：一次拿回近 months 个月的只读聚合，
  // 纯 SELECT、无写入。months 数组按 ym 升序（旧 → 新，前端折线图按时间序消费）；
  // 窗口内无账单的月份也以零值占位，保证特点引擎拿到连续月基线（连续下降/上升类判定依赖）。
  // 金额一律整数分；byOwner.count 含收入，byOwner.amount 仅支出，与共用聚合器一致。
  router.get("/monthly-stats", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const parsedMonths = parseInt(req.query.months, 10);
      // 钳制到 1–24；缺省或非法值回落默认 6
      const months = Number.isNaN(parsedMonths) ? 6 : Math.min(24, Math.max(1, parsedMonths));
      // 默认共享视图保持旧调用口径；个人视图只纳入归属本人（不按创建者筛选）。
      const reportScope = req.query.scope === undefined ? "shared" : String(req.query.scope);
      if (reportScope !== "shared" && reportScope !== "self") {
        throw new ApiError(400, "INVALID_REQUEST", "月报范围无效");
      }
      const now = new Date();
      const ymOf = (date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}`;
      const currentYm = ymOf(now);
      const endYm = req.query.endYm === undefined ? currentYm : String(req.query.endYm);
      if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(endYm) || endYm < "1000-01" || endYm > currentYm) {
        throw new ApiError(400, "INVALID_REQUEST", "月报月份格式不正确或超出支持范围");
      }
      const [endYear, endMonth] = endYm.split("-").map(Number);
      const cached = cache.get(Keys.billsMonthly(userId, months, endYm, reportScope));
      if (cached) return res.json(cached);
      const monthKeys = [];
      for (let i = months - 1; i >= 0; i -= 1) {
        monthKeys.push(ymOf(new Date(endYear, endMonth - 1 - i, 1)));
      }
      // 可选 endYm 锚定目标月；旧调用仍以当前月为上界。窗口包含目标月与前 months-1 月。
      const dateStart = `${monthKeys[0]}-01`;
      const dateEnd = `${ymOf(new Date(endYear, endMonth, 1))}-01`;

      const relationship = await loadActiveRelationship(pool, userId);
      const visibleScope = buildCoupleOrPrivateScope(userId, relationship, "b");

      // owner 1/2 是关系位（写入路径：user_id_1 记「自己」→ 1，user_id_2 记「自己」→ 2，3=共同）。
      // 换成登录者视角的 self/partner 需按登录者是 user_id_1 还是 user_id_2 换算；无关系时 owner=1 即自己。
      const selfOwner = relationship
        ? (Number(relationship.user_id_1) === Number(userId) ? 1 : 2)
        : 1;

      let where;
      let whereParams;
      if (reportScope === "self" && relationship) {
        // 关系内按归属位选本人记录（可能由伴侣代记）；关系外只保留当前账号自己的 owner=1 私人账单。
        // 不含 owner=3 共同账单、伴侣 owner 位及任何已解绑关系的旧记录。
        where = `((b.relationship_id = ? AND b.owner = ?) OR (b.user_id = ? AND b.relationship_id IS NULL AND b.owner = 1)) AND b.date >= ? AND b.date < ?`;
        whereParams = [relationship.relationship_id, selfOwner, userId, dateStart, dateEnd];
      } else if (reportScope === "self") {
        // loadActiveRelationship 为空时不扩展到历史 dissolved 关系；身份边界与原列表查询一致。
        where = `(b.user_id = ? AND b.relationship_id IS NULL AND b.owner = 1) AND b.date >= ? AND b.date < ?`;
        whereParams = [userId, dateStart, dateEnd];
      } else {
        where = `${visibleScope.clause} AND b.date >= ? AND b.date < ?`;
        whereParams = [...visibleScope.params, dateStart, dateEnd];
      }

      const statsByYm = new Map(monthKeys.map((ym) => [ym, {
        ym,
        expense: 0,
        income: 0,
        count: 0,
        recordDays: 0,
        weekendExpenseCents: 0,
        byCategory: {},
        byOwner: {
          self: { count: 0, amount: 0 },
          partner: { count: 0, amount: 0 },
          common: { count: 0, amount: 0 }
        },
        topBill: null,
        sameDayDays: 0
      }]));

      // 月度总额 / 笔数 / 记账天数 / 周末支出：单条 SQL 按月分组
      const [totalRows] = await pool.execute(
        `SELECT DATE_FORMAT(b.date, '%Y-%m') AS ym,
                SUM(CASE WHEN b.income_type = 0 THEN b.amount ELSE 0 END) AS expense,
                SUM(CASE WHEN b.income_type = 1 THEN b.amount ELSE 0 END) AS income,
                COUNT(*) AS cnt,
                COUNT(DISTINCT b.date) AS recordDays,
                SUM(CASE WHEN b.income_type = 0 AND WEEKDAY(b.date) >= 5 THEN b.amount ELSE 0 END) AS weekendExpense
         FROM bills b
         WHERE ${where}
         GROUP BY ym`,
        whereParams
      );
      for (const row of totalRows) {
        const stats = statsByYm.get(row.ym);
        if (!stats) continue;
        stats.expense = decimalStringToCents(row.expense);
        stats.income = decimalStringToCents(row.income);
        stats.count = Number(row.cnt);
        stats.recordDays = Number(row.recordDays);
        stats.weekendExpenseCents = decimalStringToCents(row.weekendExpense);
      }

      // 分类维度（仅支出，与小程序报表口径一致）：普通分组多行返回、Node 侧组装为对象；
      // 绝不用 GROUP_CONCAT（默认 1024 字节会静默截断，项目踩过坑）。
      // 分类名口径与 GET /api/bills 相同：当前分类名 > 保存时快照 > legacy type。
      const [categoryRows] = await pool.execute(
        `SELECT DATE_FORMAT(b.date, '%Y-%m') AS ym,
                COALESCE(ic.name, b.category_name_snapshot, b.type) AS name,
                SUM(b.amount) AS amount
         FROM bills b
         LEFT JOIN item_categories ic ON ic.id = b.category_id
         WHERE ${where} AND b.income_type = 0
         GROUP BY DATE_FORMAT(b.date, '%Y-%m'), COALESCE(ic.name, b.category_name_snapshot, b.type)`,
        whereParams
      );
      for (const row of categoryRows) {
        const stats = statsByYm.get(row.ym);
        if (!stats || !row.name) continue;
        stats.byCategory[row.name] = decimalStringToCents(row.amount);
      }

      // 归属维度：按 owner 分组多行返回，Node 侧换算成登录者视角的 self/partner/common
      const [ownerRows] = await pool.execute(
        `SELECT DATE_FORMAT(b.date, '%Y-%m') AS ym, b.owner AS owner, b.relationship_id AS relationshipId,
                COUNT(*) AS cnt, SUM(CASE WHEN b.income_type = 0 THEN b.amount ELSE 0 END) AS amount
         FROM bills b
         WHERE ${where}
         GROUP BY ym, b.owner, b.relationship_id`,
        whereParams
      );
      for (const row of ownerRows) {
        const stats = statsByYm.get(row.ym);
        if (!stats) continue;
        const ownerValue = Number(row.owner);
        // 私有账单不使用关系位；绑定前记的 owner=1 仍然属于登录者本人。
        const rowSelfOwner = row.relationshipId == null ? 1 : selfOwner;
        const bucket = ownerValue === 3 ? "common" : (ownerValue === rowSelfOwner ? "self" : "partner");
        stats.byOwner[bucket].count += Number(row.cnt);
        stats.byOwner[bucket].amount += decimalStringToCents(row.amount);
      }

      // 当月「两个不同 user_id 在同一天都有账单」的天数
      const [sameDayRows] = await pool.execute(
        `SELECT DATE_FORMAT(d.date, '%Y-%m') AS ym, COUNT(*) AS sameDayDays
         FROM (
           SELECT b.date FROM bills b WHERE ${where} GROUP BY b.date HAVING COUNT(DISTINCT b.user_id) > 1
         ) d
         GROUP BY ym`,
        whereParams
      );
      for (const row of sameDayRows) {
        const stats = statsByYm.get(row.ym);
        if (stats) stats.sameDayDays = Number(row.sameDayDays);
      }

      // 当月最大单笔支出：整段按金额倒序取回，Node 侧每个 ym 取首行即该月最大
      // （避免窗口函数与关联子查询，保持与生产老版本 MySQL 的兼容）
      const [topRows] = await pool.execute(
        `SELECT DATE_FORMAT(b.date, '%Y-%m') AS ym, b.bill_id AS billId,
                DATE_FORMAT(b.date, '%Y-%m-%d') AS date, b.amount, b.title
         FROM bills b
         WHERE ${where} AND b.income_type = 0
         ORDER BY b.amount DESC, b.date ASC, b.bill_id ASC`,
        whereParams
      );
      for (const row of topRows) {
        const stats = statsByYm.get(row.ym);
        if (!stats || stats.topBill) continue;
        stats.topBill = {
          billId: Number(row.billId),
          date: row.date,
          amount: decimalStringToCents(row.amount),
          title: row.title
        };
      }

      const monthsOut = monthKeys.map((ym) => {
        const stats = statsByYm.get(ym);
        const weekendRatio = stats.expense > 0
          ? Math.floor((stats.weekendExpenseCents / stats.expense) * 10000) / 10000
          : 0;
        return {
          ym: stats.ym,
          expense: stats.expense,
          income: stats.income,
          count: stats.count,
          recordDays: stats.recordDays,
          byCategory: stats.byCategory,
          byOwner: stats.byOwner,
          topBill: stats.topBill,
          sameDayDays: stats.sameDayDays,
          weekendRatio
        };
      });

      // 单位声明（对齐契约 v2）：本端点所有金额都是「分」的整数，而单条账单是「元」。
      // 同一份数据两套单位是既成事实，改单位会破坏在用客户端，所以在响应里写死 unit，
      // 客户端按 data.unit 判断而不是靠读文档猜（见 src/capabilities.js moneyUnits）。
      const responseData = { ok: true, message: "查询成功", data: { scope: reportScope, unit: "fen", months: monthsOut } };
      cache.set(Keys.billsMonthly(userId, months, endYm, reportScope), responseData, TTL.BILLS_MONTHLY);
      res.json(responseData);
    } catch (error) {
      next(error);
    }
  });

  // 账单导出 CSV（F3）。查询口径与 GET / 完全一致（active 关系账单 ∪ 本人私人账单，
  // 含分类快照与归属信息）；UTF-8 BOM + RFC4180 转义，Excel 可直接打开。
  // 必须注册在 /:id 路由之前。
  router.get("/export", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const year = parseInt(req.query.year);
      const month = parseInt(req.query.month);
      if (!year || !month) {
        throw new ApiError(400, "INVALID_REQUEST", "缺少年月参数");
      }

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;
      const monthStr = String(month).padStart(2, "0");
      const dateStart = `${year}-${monthStr}-01`;
      const dateEnd = month === 12 ? `${Number(year) + 1}-01-01` : `${year}-${String(Number(month) + 1).padStart(2, "0")}-01`;

      const where = relationshipId
        ? "(b.relationship_id = ? OR (b.user_id = ? AND b.relationship_id IS NULL))"
        : "b.user_id = ? AND b.relationship_id IS NULL";
      const params = relationshipId
        ? [relationshipId, userId, dateStart, dateEnd]
        : [userId, dateStart, dateEnd];
      const [rows] = await pool.execute(
        `SELECT DATE_FORMAT(b.date, '%Y-%m-%d') as date, b.time, b.income_type as incomeType,
                b.title, b.amount, b.owner, b.relationship_id as billRelationshipId,
                b.is_help as isHelp, sp.name as sharedPlanName,
                COALESCE(ic.name, b.category_name_snapshot, b.type) as categoryName
         FROM bills b
         LEFT JOIN shared_plans sp ON sp.plan_id = b.shared_plan_id
         ${BILL_CATEGORY_JOIN}
         WHERE ${where} AND b.date >= ? AND b.date < ?
         ORDER BY b.date DESC, b.bill_id DESC`,
        params
      );

      // 归属按请求者在关系中的位次换算（无关系时 owner=1 即自己），与月报口径一致
      const selfOwner = relationship
        ? (Number(relationship.user_id_1) === Number(userId) ? 1 : 2)
        : 1;
      const ownerLabel = (owner, billRelationshipId) => {
        const value = Number(owner);
        if (value === 3) return "共同";
        const billSelfOwner = billRelationshipId == null ? 1 : selfOwner;
        return value === billSelfOwner ? "自己" : "对方";
      };
      const remarkOf = (row) => {
        const remarks = [];
        if (Number(row.isHelp) === 1) remarks.push("代记");
        if (row.sharedPlanName) remarks.push(`小钱包·${row.sharedPlanName}`);
        return remarks.join("，");
      };

      const lines = [["日期", "时间", "类型", "标题", "金额(元)", "归属", "分类", "备注"].map(csvEscape).join(",")];
      for (const row of rows) {
        lines.push([
          row.date,
          row.time,
          Number(row.incomeType) === 1 ? "收入" : "支出",
          row.title,
          Number(row.amount).toFixed(2),
          ownerLabel(row.owner, row.billRelationshipId),
          row.categoryName || "",
          remarkOf(row)
        ].map(csvEscape).join(","));
      }
      const csv = `\uFEFF${lines.join("\r\n")}\r\n`;
      const fileMonth = `${year}-${monthStr}`;
      res.setHeader("Content-Type", "text/csv; charset=utf-8");
      res.setHeader(
        "Content-Disposition",
        `attachment; filename="bills-${fileMonth}.csv"; filename*=UTF-8''bills-${fileMonth}.csv`
      );
      res.send(csv);
    } catch (error) {
      next(error);
    }
  });

  router.delete("/:id", async (req, res, next) => {
    try {
      const billId = parseRequiredInteger(parseInt(req.params.id, 10));
      const userId = parseRequiredInteger(req.userId);
      let relationship = null;
      let sharedPlanId = null;

      await withTransaction(pool, async (conn) => {
        const loaded = await loadBillForMutation(billId, userId, { db: conn, forUpdate: true });
        const { bill, mutationClause, mutationParams } = loaded;
        relationship = loaded.relationship;
        sharedPlanId = bill.shared_plan_id;

        if (bill.shared_plan_id) {
          const amount = Number(bill.amount);
          const delta = Number(bill.income_type) === 0 ? amount : -amount;
          await adjustPlanBalance(conn, bill, userId, relationship, delta);
        }

        const [result] = await conn.execute(`DELETE FROM bills WHERE ${mutationClause}`, mutationParams);
        if (result.affectedRows === 0) {
          throw new ApiError(404, "NOT_FOUND", "账单不存在或无权删除");
        }

        await tryEnqueueBillActivity(conn, {
          relationshipId: bill.relationship_id, relationship, userId, eventType: "bill.deleted",
          billId, title: bill.title, amount: bill.amount
        });
      });

      if (sharedPlanId) {
        if (relationship) {
          cache.del(Keys.sharedPlans(relationship.user_id_1));
          cache.del(Keys.sharedPlans(relationship.user_id_2));
        } else {
          cache.del(Keys.sharedPlans(userId));
        }
      }
      invalidateBillCaches(userId, relationship);
      res.json({ ok: true, message: "删除成功", data: { billId, deleted: true } });
    } catch (error) {
      next(error);
    }
  });

  router.put("/:id", async (req, res, next) => {
    try {
      const billId = parseRequiredInteger(parseInt(req.params.id, 10));
      const userId = parseRequiredInteger(req.userId);
      const title = trimValue(req.body.title);
      const type = trimValue(req.body.type);
      const amountProvided = Object.prototype.hasOwnProperty.call(req.body, "amount");
      const amount = amountProvided ? parseRequiredAmount(req.body.amount) : null;
      const dateProvided = Object.prototype.hasOwnProperty.call(req.body, "date");
      const timeProvided = Object.prototype.hasOwnProperty.call(req.body, "time");
      const date = dateProvided ? trimValue(req.body.date) : null;
      const time = timeProvided ? trimValue(req.body.time) : null;
      const incomeTypeProvided = Object.prototype.hasOwnProperty.call(req.body, "incomeType");
      const incomeType = incomeTypeProvided ? parseIncomeType(req.body.incomeType) : null;
      const photos = normalizeBillImages(req.body.photos, "照片");
      const receipts = normalizeBillImages(req.body.receipts, "小票凭证");
      const categoryIdProvided = Object.prototype.hasOwnProperty.call(req.body, "categoryId");
      const categoryIdValue = categoryIdProvided ? req.body.categoryId : undefined;
      // 归属（谁付的）与计划关联：创建接口支持，编辑接口当初漏了 → 改完保存不生效（自检 P1-2）。
      const billOwnerProvided = Object.prototype.hasOwnProperty.call(req.body, "billOwner");
      const sharedPlanIdProvided = Object.prototype.hasOwnProperty.call(req.body, "sharedPlanId");

      if ((dateProvided && !date) || (timeProvided && !time)) {
        throw new ApiError(400, "INVALID_REQUEST", "请求参数不完整或格式不正确");
      }

      const sets = [];
      const params = [];
      if (Object.prototype.hasOwnProperty.call(req.body, "title")) { sets.push("title = ?"); params.push(title); }
      // categoryId 与 legacy type 同时提交时按 spec 9 以 categoryId 为准，
      // type 由服务端按分类名称解析，在事务内补写。
      if (Object.prototype.hasOwnProperty.call(req.body, "type") && !(categoryIdValue !== undefined && categoryIdValue !== null)) { sets.push("type = ?"); params.push(type); }
      if (amountProvided) { sets.push("amount = ?"); params.push(amount); }
      if (dateProvided) { sets.push("date = ?"); params.push(date); }
      if (timeProvided) { sets.push("time = ?"); params.push(time); }
      if (incomeTypeProvided) { sets.push("income_type = ?"); params.push(incomeType); }
      if (photos !== undefined) { sets.push("photos = ?"); params.push(serializeBillImages(photos)); }
      if (receipts !== undefined) { sets.push("receipts = ?"); params.push(serializeBillImages(receipts)); }

      // 计划关联：undefined=保持原状，null=明确解除，其他=切到该计划（同事务回滚旧计划影响）
      const requestedPlanId = sharedPlanIdProvided ? parseOptionalInteger(req.body.sharedPlanId) : undefined;

      // categoryId is applied inside the bill lock so an explicit category-only PUT is valid.
      // An otherwise empty object remains an invalid request.
      if (sets.length === 0 && !categoryIdProvided && !billOwnerProvided && !sharedPlanIdProvided) {
        throw new ApiError(400, "INVALID_REQUEST", "没有需要更新的字段");
      }

      let relationship = null;
      // 是否动过小钱包（新旧计划任一存在就要失效计划缓存，否则余额会显示旧值）
      let planTouched = false;
      await withTransaction(pool, async (conn) => {
        const loaded = await loadBillForMutation(billId, userId, { db: conn, forUpdate: true });
        const { bill, mutationClause, mutationParams } = loaded;
        relationship = loaded.relationship;
        // NULL historical bills have personal owner positions even after binding.
        if (billOwnerProvided) {
          const resolved = resolveBillOwnershipInScope(
            { billOwner: req.body.billOwner }, userId, bill.relationship_id == null ? null : relationship
          );
          sets.push("owner = ?", "is_help = ?");
          params.push(resolved.owner, resolved.isHelp);
        }

        const oldAmount = Number(bill.amount);
        const oldIncomeType = Number(bill.income_type);
        const nextAmount = amountProvided ? amount : oldAmount;
        const nextIncomeType = incomeTypeProvided ? incomeType : oldIncomeType;

        // categoryId：按账单所属范围与最终收支方向校验；null 表示显式清除分类关联。
        if (categoryIdProvided) {
          if (categoryIdValue === null) {
            sets.push("category_id = ?", "category_name_snapshot = ?", "category_icon_snapshot = ?");
            params.push(null, null, null);
          } else {
            const category = await resolveWritableCategory(conn, {
              userId,
              relationshipId: bill.relationship_id,
              domain: "bills",
              direction: nextIncomeType === 1 ? "income" : "expense",
              categoryId: categoryIdValue
            });
            sets.push("category_id = ?", "category_name_snapshot = ?", "category_icon_snapshot = ?", "type = ?");
            params.push(category.id, category.name, category.icon_value, category.name);
          }
        }

        // ===== 计划关联 =====
        // 三种情况：
        //   ① 不传 / 传同一个计划 → 只按金额/收支差异调整余额（老行为）
        //   ② 传 null → 解除关联：把旧计划吃掉的额度还回去，账单本身不动
        //   ③ 传另一个计划 → 先撤销旧计划影响，再挂到新计划（余额校验在新计划上）
        const currentPlanId = bill.shared_plan_id == null ? null : Number(bill.shared_plan_id);
        const targetPlanId = requestedPlanId === undefined ? currentPlanId : requestedPlanId;
        planTouched = Boolean(currentPlanId || targetPlanId);
        const oldEffect = oldIncomeType === 0 ? -oldAmount : oldAmount;
        const nextEffect = nextIncomeType === 0 ? -nextAmount : nextAmount;

        if (targetPlanId !== currentPlanId) {
          if (currentPlanId) {
            // 撤销旧计划的历史影响（退回额度）
            await adjustPlanBalance(conn, bill, userId, relationship, -oldEffect);
          }
          if (targetPlanId) {
            // 挂到新计划：adjustPlanBalance 内部会校验计划范围与余额
            await adjustPlanBalance(
              conn,
              { relationship_id: bill.relationship_id, shared_plan_id: targetPlanId },
              userId,
              relationship,
              nextEffect
            );
          }
          sets.push("shared_plan_id = ?");
          params.push(targetPlanId);
        } else if (currentPlanId) {
          await adjustPlanBalance(conn, bill, userId, relationship, nextEffect - oldEffect);
        }

        if (sets.length > 0) {
          params.push(...mutationParams);
          await conn.execute(`UPDATE bills SET ${sets.join(", ")} WHERE ${mutationClause}`, params);
        }
      });

      // 计划缓存：解除/切换时新旧计划都要失效，否则余额可能显示旧值
      if (planTouched) {
        if (relationship) {
          cache.del(Keys.sharedPlans(relationship.user_id_1));
          cache.del(Keys.sharedPlans(relationship.user_id_2));
        } else {
          cache.del(Keys.sharedPlans(userId));
        }
      }
      invalidateBillCaches(userId, relationship);
      res.json({ ok: true, message: "更新成功", data: { billId, updated: true } });
    } catch (error) {
      next(error);
    }
  });

  return router;
}

module.exports = { createBillsRouter, resolveBillOwnership, invalidateBillCaches, decimalStringToCents };
