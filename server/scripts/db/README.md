# 数据库迁移台账

`scripts/db/migrate.js` 用 SQL 文件名中的三位版本号和执行指纹跟踪当前数据库。`GET /api/schema` 只读该台账，并报告缺失迁移、未执行迁移和文件漂移。

所有命令从 `server/` 目录运行。连接目标由 `DB_HOST`、`DB_PORT`、`DB_USER`、`DB_PASSWORD`、`DB_NAME` 指定；默认地址是 `127.0.0.1:3306`、默认库名是 `couple_credit_private`。运行器要求显式提供非空 `DB_PASSWORD`。开始前先看命令输出中的目标库标签，确保指向预期环境。

## 首次登记已有环境

本仓库早期迁移曾由运维手工执行。确认目标库已经完整应用当前所有迁移文件后，先预演：

```sh
node scripts/db/migrate.js status
node scripts/db/migrate.js baseline
```

检查 baseline 计划覆盖的版本及数据库目标后，再显式写入台账：

```sh
node scripts/db/migrate.js baseline --yes
node scripts/db/migrate.js status
```

`baseline` 只登记版本和指纹，不会执行迁移 SQL，也不会检查业务表结构是否真的与文件相符。只有人工确认 schema 完整一致后才可执行。没有业务表的空库不能 baseline。

## 初始化空库或应用新迁移

先预演执行计划：

```sh
node scripts/db/migrate.js apply --dry-run
```

检查目标与待执行的 SQL 文件后，显式执行：

```sh
node scripts/db/migrate.js apply --yes
node scripts/db/migrate.js status
```

新迁移使用 `NNN_lowercase_name.sql` 命名。运行器按版本顺序逐条执行语句，成功后才记录 checksum。含 `DROP`、`TRUNCATE`、`DELETE` 或删列操作的迁移默认会被拒绝；确认风险并完成备份后，才显式增加 `--allow-destructive`。

## 状态异常

- `pending`：仓库有该迁移，台账未登记。存量库应先核实 schema，再 baseline；空库可 apply。
- `drift`：已登记迁移的可执行 SQL 与当前文件不同。运行器拒绝 baseline/apply；先恢复原迁移文件，后续结构修改应新增迁移。
- `missing`：台账含当前仓库不存在的版本。运行器拒绝 baseline/apply；恢复完整迁移历史后再判断。
- 缺少 `schema_migrations` 表：`/api/schema` 返回 `trackingAvailable: false`，CLI 区分空库与已有业务表的存量库。
- 数据库查询失败或迁移目录不可读：`/api/schema` 返回 HTTP 503；此时状态未知，不代表数据库未初始化或已同步。

CLI 返回码：`0` 表示命令完成且状态一致；`1` 表示状态仍待处理或命令仅打印预演；`2` 表示安全检查拒绝继续；`3` 表示某迁移语句失败，DDL 可能已经部分生效。失败后应核对目标 schema，再决定如何修复；不要盲目重跑非幂等语句。

## 隔离验证

在安装了本机 MySQL `mysqld` 且 `server/node_modules` 已安装依赖的环境中，从 `server/` 执行：

```sh
node scripts/db/verify-isolated.cjs
```

验证器会在系统临时目录初始化一个全新的 MySQL 实例，并在其中创建随机命名的空库和 baseline 库；它不会读取 `.env` 或连接已有数据库。脚本结束时会停止自己启动的 `mysqld` 并删除自己的临时目录。若 `mysqld` 不在 `/usr/local/mysql/bin/mysqld`，可通过 `MYSQLD=/path/to/mysqld` 指定。
