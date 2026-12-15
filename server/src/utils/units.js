/**
 * 计量单位归一化与换算（自检 P1-12）
 *
 * 物资的 `unit` 与菜谱配料的 `unit` 都是自由文本，过去烹饪扣库存只按**食材名**
 * 匹配、完全不看单位：食谱写「牛奶 200 毫升」而库存按「盒」记，就会被当成
 * 200 盒直接扣光；食谱写「2 个」而库存按「千克」记，就扣 2 千克。
 *
 * 这里只做**可确定**的换算，绝不瞎猜：
 *   · 重量族（mg/克/g/千克/kg/公斤/斤/两）互通；
 *   · 体积族（ml/毫升/L/升）互通；
 *   · 其余（个/只/盒/袋/片…）必须归一化后完全一致才允许扣减，
 *     算不出来时返回 null，由调用方跳过扣减并给出提示。
 */

// 统一折算到克 / 毫升
const WEIGHT_TO_G = {
  mg: 0.001, 毫克: 0.001,
  g: 1, 克: 1,
  kg: 1000, 千克: 1000, 公斤: 1000,
  斤: 500,
  两: 50
};
const VOLUME_TO_ML = {
  ml: 1, 毫升: 1,
  l: 1000, 升: 1000
};

/**
 * 单位归一化：全角转半角、去掉所有空白、统一小写。
 * 目的是让 "ML" / "ml" / "ｍｌ" / " ml " 视为同一个单位
 * （MySQL 侧 utf8mb4_unicode_ci 本来就不区分大小写，JS 侧要对齐这个口径）。
 */
function normalizeUnit(unit) {
  return String(unit === undefined || unit === null ? "" : unit)
    .replace(/[\uFF01-\uFF5E]/g, (ch) => String.fromCharCode(ch.charCodeAt(0) - 0xfee0))
    .replace(/\s+/g, "")
    .toLowerCase();
}

/** 数量四舍五入到两位小数 —— 与 decimal(10,2) 的存储精度一致 */
function roundQuantity(value) {
  const number = Number(value);
  if (!Number.isFinite(number)) return 0;
  return Math.round(number * 100) / 100;
}

/**
 * 把 fromUnit 计量的数量换算成 toUnit。
 * @returns {{quantity:number, factor:number}|null} 无法换算返回 null
 */
function convertQuantity(quantity, fromUnit, toUnit) {
  const amount = Number(quantity);
  if (!Number.isFinite(amount)) return null;

  const from = normalizeUnit(fromUnit);
  const to = normalizeUnit(toUnit);
  if (!from || !to) return null;
  if (from === to) return { quantity: roundQuantity(amount), factor: 1 };

  let factor = null;
  if (WEIGHT_TO_G[from] !== undefined && WEIGHT_TO_G[to] !== undefined) {
    factor = WEIGHT_TO_G[from] / WEIGHT_TO_G[to];
  } else if (VOLUME_TO_ML[from] !== undefined && VOLUME_TO_ML[to] !== undefined) {
    factor = VOLUME_TO_ML[from] / VOLUME_TO_ML[to];
  }
  if (factor === null || !Number.isFinite(factor) || factor <= 0) return null;

  const converted = roundQuantity(amount * factor);
  // 换算后落到存储精度以下是 0（例如 1mg → 0.000001kg）：
  // 与其静默扣 0，不如当作不可换算让调用方提示，避免「看起来扣了其实没扣」。
  if (amount > 0 && converted <= 0) return null;
  return { quantity: converted, factor };
}

/** 同一族且换算系数为 1（即同单位、仅写法不同） */
function isSameUnit(a, b) {
  const from = normalizeUnit(a);
  const to = normalizeUnit(b);
  return !!from && from === to;
}

module.exports = {
  normalizeUnit,
  roundQuantity,
  convertQuantity,
  isSameUnit,
  WEIGHT_TO_G,
  VOLUME_TO_ML
};
