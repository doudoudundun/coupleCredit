// 账单 / 物资图片的受限访问令牌（M-4）
//
// 现状：`bills.photos`、`bills.receipts`、`inventory.photos`、`inventory.receipts` 里存的是
// `/uploads/<随机名>`，由 `express.static` 直接公开——拿到链接的人不需要登录就能看。
// 小记（diaryMedia）早就走「短时效签名 + 每次读都复核 ACL」，账单/物资没有，这是缺口。
//
// 为什么不是「直接给 /uploads 加鉴权」：App 用 Glide 加载图片不带 token，一改就把老版本
// 的图片全打死。所以这里的做法是**新增一条受保护通道，和公开通道并存**：
//   * 客户端拿到的是 `/api/media/bills/12/photos/0?st=...`（签名在 query，`<image>` 无需头）；
//   * 老客户端继续用原来的 `/uploads/...`（由 `PUBLIC_UPLOADS` 开关控制，App 发版后再关）；
//   * 通道每次读都重新查库校验归属，签名只证明「服务端曾把这个查看者授权到这一行」。
//
// 签名粒度刻意是「一行」而不是「一张」：列表一页 50 条账单 × 8 张图，按张签就是 400 次
// HMAC；按行签只要 50 次，且越权风险不变（签名只覆盖 module+id+viewer，具体第几张由
// 服务端按库里实际数组长度校验）。
"use strict";

const crypto = require("crypto");
const path = require("path");

/** 令牌有效期：列表页停留 + 图片懒加载的窗口足够，过期后重新拉列表即可。 */
const DEFAULT_TTL_MS = 2 * 60 * 60 * 1000;

/** 允许的模块与图片种类，写死成白名单（避免用参数拼表名/列名）。 */
const MODULES = Object.freeze({
  bills: { table: "bills", idColumn: "bill_id", kinds: ["photos", "receipts"] },
  inventory: { table: "inventory", idColumn: "inventory_id", kinds: ["photos", "receipts"] }
});

function hmac(secret, payload) {
  return crypto.createHmac("sha256", secret).update(payload).digest("base64url");
}

/**
 * 签发一行图片的访问令牌。
 * @returns {string} base64url(<exp>.<viewerId>.<sig>)
 */
function signMediaRef({ secret, module, id, viewerId, ttlMs = DEFAULT_TTL_MS }) {
  if (!MODULES[module]) throw new Error("MEDIA_MODULE_UNSUPPORTED");
  if (!Number.isSafeInteger(Number(id)) || Number(id) < 1) throw new Error("MEDIA_ID_REQUIRED");
  if (!Number.isSafeInteger(Number(viewerId)) || Number(viewerId) < 1) throw new Error("MEDIA_VIEWER_REQUIRED");
  const exp = Date.now() + Math.min(DEFAULT_TTL_MS, Math.max(1, Number(ttlMs) || DEFAULT_TTL_MS));
  const payload = `${module}.${Number(id)}.${exp}.${Number(viewerId)}`;
  return Buffer.from(`${exp}.${Number(viewerId)}.${hmac(secret, payload)}`).toString("base64url");
}

/**
 * 校验令牌。失败一律返回 null（不区分「过期 / 伪造 / 格式错」，避免给探测者信息）。
 */
function verifyMediaRef({ secret, module, id, token }) {
  if (!MODULES[module]) return null;
  if (typeof token !== "string" || !token || token.length > 256) return null;
  let decoded;
  try {
    decoded = Buffer.from(token, "base64url").toString("utf8");
  } catch (_err) {
    return null;
  }
  const parts = decoded.split(".");
  if (parts.length !== 3) return null;
  const [expiry, viewer, sig] = parts;
  const exp = Number(expiry);
  const viewerId = Number(viewer);
  if (!Number.isSafeInteger(exp) || !Number.isSafeInteger(viewerId) || viewerId < 1) return null;
  // 过期不再接受；也不接受「未来过远」的时间戳（防止用畸形 exp 绕过有效期）
  if (exp <= Date.now() || exp > Date.now() + DEFAULT_TTL_MS) return null;
  const expected = hmac(secret, `${module}.${Number(id)}.${exp}.${viewerId}`);
  const a = Buffer.from(sig);
  const b = Buffer.from(expected);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  return { viewerId };
}

/** 拼出客户端可直接放进 `<image src>` 的地址（相对路径，客户端自己拼 baseUrl）。 */
function buildMediaUrl({ secret, module, id, kind, index, viewerId, ttlMs }) {
  const meta = MODULES[module];
  if (!meta || meta.kinds.indexOf(kind) < 0) throw new Error("MEDIA_KIND_UNSUPPORTED");
  const st = signMediaRef({ secret, module, id, viewerId, ttlMs });
  return `/api/media/${module}/${Number(id)}/${kind}/${Number(index)}?st=${encodeURIComponent(st)}`;
}

/**
 * 把一行的 photos/receipts 变成「客户端直接可用的地址数组」。
 *
 * 规则：站内 `/uploads/` 换成受保护地址；外链（`https://…`）原样返回——
 * 服务端代理不了第三方图片，硬换只会让图片打不开。数组长度与入参一致，
 * 客户端可以按下标对齐，不必判断「哪张能用」。
 *
 * 没有 viewerId（未登录 / 内部调用）时返回空数组：宁可不给，也不给错。
 */
function signImageList({ secret, module, id, kind, list, viewerId }) {
  if (!Array.isArray(list) || !list.length) return [];
  if (!Number.isSafeInteger(Number(viewerId)) || Number(viewerId) < 1) return [];
  return list.map((url, index) => {
    if (typeof url !== "string" || !url) return "";
    if (url.charAt(0) !== "/" || url.indexOf("/uploads/") !== 0) return url;
    return buildMediaUrl({ secret, module, id, kind, index, viewerId });
  });
}

/** 把库里存的 `/uploads/x.jpg` 映射成磁盘绝对路径，并挡住目录穿越。 */
function uploadedAbsolutePath(uploadsRoot, storedUrl) {
  if (typeof storedUrl !== "string" || storedUrl.indexOf("/uploads/") !== 0) return null;
  const root = path.resolve(uploadsRoot);
  const target = path.resolve(root, "." + storedUrl.slice("/uploads".length));
  if (target !== root && target.indexOf(root + path.sep) !== 0) return null;
  return target;
}

/**
 * 列表/详情响应里附加的受保护图片地址（`photoMedia` / `receiptMedia`）。
 *
 * 为什么和原字段并存而不是替换：老客户端（App）只认 `photos`/`receipts`，
 * 而且 `/uploads` 公开通道在过渡期还开着；返回两个字段让客户端各自演进，
 * 不用靠「服务端悄悄改语义」来切换。
 *
 * 缺 secret / 缺 viewerId / 缺 id 时返回空对象——不返回半成品字段，
 * 免得客户端拿到长度为 0 的 `photoMedia` 就以为「这张账单没照片」。
 */
function signedMediaFields({ secret, module, id, photos, receipts, viewerId }) {
  if (!secret || !viewerId || !id) return {};
  if (!MODULES[module]) return {};
  return {
    photoMedia: signImageList({ secret, module, id, kind: "photos", list: photos, viewerId }),
    receiptMedia: signImageList({ secret, module, id, kind: "receipts", list: receipts, viewerId })
  };
}

module.exports = {
  DEFAULT_TTL_MS,
  MODULES,
  signMediaRef,
  verifyMediaRef,
  buildMediaUrl,
  signImageList,
  signedMediaFields,
  uploadedAbsolutePath
};
