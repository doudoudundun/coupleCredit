-- 043_add_inventory_photos_receipts.sql
-- 物资照片 / 小票凭证列（docs/SELF_AUDIT_20261025.md P0-4）。
--
-- 背景：小程序 inventory-edit 一直在提交 photos / receipts（各最多 4 张），
-- inventory-detail 也按数组渲染，但 inventory 表只有单列 image_url、路由全文本无这两个字段，
-- 于是「上传成功、提示已添加、重进全没了」。
--
-- 列定义与 bills.photos / bills.receipts（见 042）保持一致：JSON NULL，
-- 业务代码按「数组 JSON 字符串 / NULL」写、读取端同时容忍 JSON 列返回对象与 TEXT 返回字符串。
--
-- 幂等：INFORMATION_SCHEMA 检查 + PREPARE（同 031/042 惯例），可安全重复执行。

SET @inv_photos = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `inventory` ADD COLUMN `photos` JSON NULL COMMENT ''物资照片（/uploads/ 或 https:// 地址数组，JSON 字符串）''',
  'SELECT 1')
  FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inventory' AND COLUMN_NAME = 'photos');
PREPARE inv_stmt FROM @inv_photos;
EXECUTE inv_stmt;
DEALLOCATE PREPARE inv_stmt;

SET @inv_receipts = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `inventory` ADD COLUMN `receipts` JSON NULL COMMENT ''小票凭证（/uploads/ 或 https:// 地址数组，JSON 字符串）''',
  'SELECT 1')
  FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inventory' AND COLUMN_NAME = 'receipts');
PREPARE inv_stmt FROM @inv_receipts;
EXECUTE inv_stmt;
DEALLOCATE PREPARE inv_stmt;
