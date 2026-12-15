/**
 * 清理 analyze 落盘但没被任何记录引用的 meal 图片。
 *
 * 背景：识别流程为了「历史记录里有那张照片」，会在推理成功后把缩放图写进 uploads/
 * 并把 imageUrl 返回给客户端；用户在确认页放弃草稿时，这个 URL 就没人引用，
 * 文件成了孤儿（没有 URL 流出，也就没有访问入口，只是占磁盘）。
 *
 * 这里只放纯判定逻辑（不碰 fs / db），便于单测；真正的删除见
 * scripts/cleanup-orphan-meal-images.js。
 */

/** analyze 落盘的命名：meal_<base36 时间戳><24 位随机 hex>.jpg，别的一概不归这里管 */
const MEAL_IMAGE_NAME = /^meal_[0-9a-z]+\.jpg$/i;
/** EfficientSAM 派生图：batch + itemId 都是服务端随机 16 位 hex。 */
const MEAL_DERIVED_NAME = /^mealv_[a-f0-9]{16}_[a-f0-9]{16}\.png$/;

const DEFAULT_TTL_MS = 24 * 60 * 60 * 1000;
const DEFAULT_LIMIT = 200;

/**
 * 挑出可删除的孤儿文件。
 *
 * @param {Array<{name: string, mtimeMs: number, size?: number}>} entries uploads 目录下的文件
 * @param {Set<string>} referencedNames 已被 meal_records.image_url 引用的文件名（不含 /uploads/ 前缀）
 * @param {{now?: number, ttlMs?: number, limit?: number}} [options]
 * @returns {{deletable: string[], bytes: number, keptReferenced: number,
 *            keptFresh: number, skippedNotMeal: number, deferred: number}}
 */
function selectOrphans(entries, referencedNames, options = {}) {
  const now = Number.isFinite(options.now) ? options.now : Date.now();
  const ttlMs = Number.isFinite(options.ttlMs) ? options.ttlMs : DEFAULT_TTL_MS;
  const limit = Number.isFinite(options.limit) && options.limit >= 0 ? options.limit : DEFAULT_LIMIT;
  const referenced = referencedNames instanceof Set ? referencedNames : new Set(referencedNames || []);

  const result = {
    deletable: [],
    bytes: 0,
    keptReferenced: 0,
    keptFresh: 0,
    skippedNotMeal: 0,
    deferred: 0
  };

  for (const entry of entries || []) {
    if (!entry || typeof entry.name !== "string") continue;
    if (!MEAL_IMAGE_NAME.test(entry.name) && !MEAL_DERIVED_NAME.test(entry.name)) {
      // 头像、账单图、库存图都在同一个目录，删错一个就是用户的数据
      result.skippedNotMeal += 1;
      continue;
    }
    if (referenced.has(entry.name)) {
      result.keptReferenced += 1;
      continue;
    }
    // TTL 内一律保留：recognize 先落盘、record 后写入，两次请求之间文件必然是「未引用」状态。
    // 没有这层保护，清理任务恰好跑在中间就会删掉用户正要保存的那张图。
    if (now - Number(entry.mtimeMs || 0) < ttlMs) {
      result.keptFresh += 1;
      continue;
    }
    if (result.deletable.length >= limit) {
      result.deferred += 1;
      continue;
    }
    result.deletable.push(entry.name);
    result.bytes += Number(entry.size || 0);
  }

  return result;
}

module.exports = {
  selectOrphans,
  MEAL_IMAGE_NAME,
  MEAL_DERIVED_NAME,
  DEFAULT_TTL_MS,
  DEFAULT_LIMIT
};
