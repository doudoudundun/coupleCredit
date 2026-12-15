-- 迁移执行记录表（M-3）
--
-- 背景：本仓库 001~044 全部靠手工在目标库执行，没有任何记录。于是出现两个盲区：
--   * 无法从代码或接口判断某个环境执行到了第几个迁移（只能一列一列去比对）；
--   * 文件被事后改动过（例如补了一行索引）也没有痕迹，老环境和新环境会悄悄分叉。
--
-- 本表由 scripts/db/migrate.js 维护，服务端只读（GET /api/schema）。
--   * version   —— 文件编号，主键，一个文件一行；
--   * checksum  —— 可执行 SQL 的 sha256（注释/换行/行尾空白不计），用于发现「执行后又改 SQL」；
--   * method    —— applied=运行器真的执行过；baseline=存量环境登记（没执行，只登记）；
--   * applied_by—— 执行者摘要（host/user），便于事后追责到人。
--
-- 幂等：建表 IF NOT EXISTS，重复执行结果相同。
-- 回滚说明：默认禁止 DROP；确需清理时 DROP schema_migrations（只丢记录，不动业务数据）。

CREATE TABLE IF NOT EXISTS schema_migrations (
    version      VARCHAR(16)  NOT NULL COMMENT '迁移文件编号（当前为 3 位数字，如 045）',
    name         VARCHAR(120) NOT NULL COMMENT '编号后的描述，取自文件名',
    checksum     CHAR(64)     NOT NULL COMMENT '文件内容 sha256（换行归一化后），用于漂移检测',
    method       ENUM('applied', 'baseline') NOT NULL DEFAULT 'applied'
                 COMMENT 'applied=运行器执行；baseline=存量环境登记为已执行',
    execution_ms INT UNSIGNED NULL DEFAULT NULL COMMENT '执行耗时（baseline 为 NULL）',
    applied_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    applied_by   VARCHAR(96)  NULL DEFAULT NULL COMMENT '执行者摘要 host/user',
    PRIMARY KEY (version),
    KEY idx_schema_migrations_applied_at (applied_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = '数据库迁移执行记录：服务端只读，写入只走 scripts/db/migrate.js';
