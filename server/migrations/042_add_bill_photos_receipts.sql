-- 042_add_bill_photos_receipts.sql
-- 账单图片与小票凭证列（docs/BILL_IMAGES_FRONTEND_20260924.md）。
--
-- 背景：业务代码（src/routes/bills.js 的 INSERT/SELECT）已依赖 bills.photos /
-- bills.receipts 两列，线上与开发库均已具备；但基础 schema
-- （db/mysql/rebuild_unified_schema.sql）与既有迁移链均未收录，导致按迁移链
-- 从零构建的环境（新环境搭建、隔离测试库）在 POST /api/bills 时报
-- ER_BAD_FIELD_ERROR。本迁移补齐该缺口。
--
-- 幂等：INFORMATION_SCHEMA 检查 + PREPARE（同 031 惯例）——列已存在（如曾手工
-- ADD COLUMN 的环境）时本迁移为 no-op，可安全重复执行。列定义 JSON NULL，
-- 与业务代码的序列化约定一致（数组 JSON 字符串 / NULL，读取端容忍两种形态）。

SET @bpr_photos = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bills` ADD COLUMN `photos` JSON NULL COMMENT ''账单图片（/uploads/ 或 https:// 地址数组，JSON 字符串）''',
  'SELECT 1')
  FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bills' AND COLUMN_NAME = 'photos');
PREPARE bpr_stmt FROM @bpr_photos;
EXECUTE bpr_stmt;
DEALLOCATE PREPARE bpr_stmt;

SET @bpr_receipts = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bills` ADD COLUMN `receipts` JSON NULL COMMENT ''小票凭证（/uploads/ 或 https:// 地址数组，JSON 字符串）''',
  'SELECT 1')
  FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bills' AND COLUMN_NAME = 'receipts');
PREPARE bpr_stmt FROM @bpr_receipts;
EXECUTE bpr_stmt;
DEALLOCATE PREPARE bpr_stmt;
