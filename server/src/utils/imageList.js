// 图片地址数组（照片 / 小票凭证）的入库与出参约定 —— 账单与物资共用。
//
// 契约（与前端 upload-grid 一致）：
//   - 最多 max 张，只接受站内上传路径（/uploads/...）或 https:// 绝对地址；
//   - undefined = 未提供（编辑时保留原值，不参与写入）；
//   - []        = 明确清空；
//   - 入库为 JSON 字符串（列可能是 TEXT 或 JSON，出参一律转成数组）。
//
// 为什么单独抽出来：账单（bills.photos/receipts）与物资（inventory.photos/receipts）
// 用的是同一套前端组件、同一套约定。曾经只有账单实现、物资路由全文没有这两个字段，
// 导致「选图 → 上传成功 → 点保存 → 提示成功 → 重进全没了」（自检 P0-4）。
const { ApiError } = require("../errors");

function trimText(value) {
  if (typeof value !== "string") return "";
  return value.trim();
}

/** 校验并归一化图片地址数组；undefined 原样返回（表示「不修改」）。 */
function normalizeImageList(value, label, max) {
  if (value === undefined) return undefined;
  if (!Array.isArray(value)) {
    throw new ApiError(400, "INVALID_REQUEST", `${label}格式不正确`);
  }
  if (value.length > max) {
    throw new ApiError(400, "INVALID_REQUEST", `${label}最多 ${max} 张`);
  }

  const list = [];
  for (const item of value) {
    const text = trimText(item);
    if (!text) continue;
    if (text === "__mock__") continue; // 前端 mock 占位符绝不入库
    if (text.length > 500) {
      throw new ApiError(400, "INVALID_REQUEST", `${label}包含过长的图片地址`);
    }
    if (!text.startsWith("/uploads/") && !/^https:\/\//i.test(text)) {
      throw new ApiError(400, "INVALID_REQUEST", `${label}包含非法图片地址`);
    }
    list.push(text);
  }
  return list;
}

/** 入库前序列化：undefined / null → NULL，数组 → JSON 字符串 */
function serializeImageList(list) {
  if (list === undefined || list === null) return null;
  return JSON.stringify(list);
}

/** 读取时反序列化：容忍 NULL、JSON 字符串、已解析数组与历史异常数据 */
function parseImageList(raw) {
  if (!raw) return [];
  if (Array.isArray(raw)) return raw;
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch (_e) {
    return [];
  }
}

module.exports = { normalizeImageList, serializeImageList, parseImageList };
