#!/bin/bash
# 一次性隔离 MySQL（供 server/test 下 V02_TEST_SOCKET 系列 / M0 测试使用）。
#
#   bash server/test/helpers/isolated-mysql.sh start   # /tmp 新建 datadir + socket，初始化空库并应用 schema
#   bash server/test/helpers/isolated-mysql.sh stop    # 只停止本脚本启动的 mysqld，并清理 /tmp datadir
#
# 边界：
#  - 只使用 /tmp 下的独立 datadir 与 socket，并在 127.0.0.1 高端口（默认 33306）
#    开 TCP 供 dev 风格测试套件直连（仅本机回环，不对外暴露）；
#  - 不读取应用 .env，不连接、不修改任何现有业务库；无需 sudo；
#  - stop 只杀 state 文件里记录的、由本脚本启动的 mysqld 进程。
set -euo pipefail

MYSQLD=${MYSQLD:-/usr/local/mysql/bin/mysqld}
MYSQL=${MYSQL:-/usr/local/mysql/bin/mysql}
SOCKET=/tmp/couplecredit-v02-mysql.sock
# 高端口 TCP 仅供 server/test 下 dev 风格套件（habits/recurringBills/budgets 等）直连；
# 只绑 127.0.0.1，不对外暴露
TCP_PORT=${ISOLATED_TCP_PORT:-33306}
TCP_USER=${ISOLATED_TCP_USER:-couple_app}
TCP_PASSWORD=${ISOLATED_TCP_PASSWORD:-couple_app_isolated_2026}
STATE_DIR=/tmp/couplecredit-isolated-mysql
STATE_FILE="$STATE_DIR/state.env"
DB_NAME=${ISOLATED_DB_NAME:-v02_test}
DEV_DB_NAME=${ISOLATED_DEV_DB_NAME:-couple_credit_private}
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SERVER_DIR=$(cd "$SCRIPT_DIR/../.." && pwd)
BASE_SCHEMA="$SERVER_DIR/../db/mysql/rebuild_unified_schema.sql"
MIGRATIONS_DIR="$SERVER_DIR/migrations"

command_start() {
  if [[ -f "$STATE_FILE" ]]; then
    echo "已有隔离实例在运行（${STATE_FILE}），先执行 stop" >&2
    exit 1
  fi
  local datadir
  datadir=$(mktemp -d /tmp/couplecredit-isolated-mysql-data.XXXXXX)
  mkdir -p "$STATE_DIR"
  local log="$STATE_DIR/mysqld.log"

  echo "== 初始化空 datadir: $datadir"
  "$MYSQLD" --no-defaults --initialize-insecure \
    --datadir="$datadir" --log-error="$STATE_DIR/initialize.log" >/dev/null

  echo "== 启动 mysqld（socket=${SOCKET}，TCP 127.0.0.1:${TCP_PORT}）"
  "$MYSQLD" --no-defaults \
    --datadir="$datadir" \
    --socket="$SOCKET" \
    --port="$TCP_PORT" \
    --bind-address=127.0.0.1 \
    --log-error="$log" &
  local pid=$!
  # 进程意外退出时不让 set -e + wait 卡住：注册清理
  echo "PID=$pid" >"$STATE_FILE"
  echo "DATADIR=$datadir" >>"$STATE_FILE"
  echo "SOCKET=$SOCKET" >>"$STATE_FILE"
  echo "TCP_PORT=$TCP_PORT" >>"$STATE_FILE"
  echo "TCP_USER=$TCP_USER" >>"$STATE_FILE"
  echo "TCP_PASSWORD=$TCP_PASSWORD" >>"$STATE_FILE"

  echo -n "== 等待 socket 就绪"
  local ready=0
  for _ in $(seq 1 120); do
    if "$MYSQL" --no-defaults --socket="$SOCKET" -uroot -e 'SELECT 1' >/dev/null 2>&1; then
      ready=1
      break
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "mysqld 启动失败，日志：$log" >&2
      rm -f "$STATE_FILE"
      exit 1
    fi
    echo -n "."
    sleep 1
  done
  echo
  if [[ "$ready" != "1" ]]; then
    echo "mysqld 120s 内未就绪，日志：$log" >&2
    command_stop || true
    exit 1
  fi

  local migrations=("$MIGRATIONS_DIR"/*.sql)
  local count=${#migrations[@]}
  local schema_name
  for schema_name in "$DB_NAME" "$DEV_DB_NAME"; do
    echo "== 创建空库 ${schema_name} 并应用基础 schema + ${count} 个迁移"
    "$MYSQL" --no-defaults --socket="$SOCKET" -uroot \
      -e "CREATE DATABASE \`$schema_name\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
    sed -e '/^CREATE DATABASE/d' -e '/^USE /d' "$BASE_SCHEMA" \
      | "$MYSQL" --no-defaults --socket="$SOCKET" -uroot "$schema_name"
    for file in "${migrations[@]}"; do
      "$MYSQL" --no-defaults --socket="$SOCKET" -uroot "$schema_name" <"$file"
    done
  done

  echo "== 创建测试用 TCP 账号 ${TCP_USER}（仅 127.0.0.1，仅两个隔离库）"
  "$MYSQL" --no-defaults --socket="$SOCKET" -uroot -e \
    "CREATE USER IF NOT EXISTS \`$TCP_USER\`@'127.0.0.1' IDENTIFIED BY '$TCP_PASSWORD';
     CREATE USER IF NOT EXISTS \`$TCP_USER\`@'localhost' IDENTIFIED BY '$TCP_PASSWORD';
     GRANT ALL PRIVILEGES ON \`$DB_NAME\`.* TO \`$TCP_USER\`@'127.0.0.1';
     GRANT ALL PRIVILEGES ON \`$DB_NAME\`.* TO \`$TCP_USER\`@'localhost';
     GRANT ALL PRIVILEGES ON \`$DEV_DB_NAME\`.* TO \`$TCP_USER\`@'127.0.0.1';
     GRANT ALL PRIVILEGES ON \`$DEV_DB_NAME\`.* TO \`$TCP_USER\`@'localhost';
     FLUSH PRIVILEGES;"

  echo "== 完成：两个隔离库各应用 $count 个迁移。测试用法："
  echo "   V02_TEST_SOCKET=${SOCKET} node --test server/test/m0.spaceParity.test.js"
  echo "   （在 server 目录下：V02_TEST_SOCKET=${SOCKET} node --test test/m0.spaceParity.test.js test/v02.*.test.js）"
  echo "   dev 风格套件（habits/recurringBills/budgets/bills.create）：先 node test/helpers/dev-like-server.js & 再设"
  echo "   AUTH_API_BASE_URL=http://127.0.0.1:18099 DB_HOST=127.0.0.1 DB_PORT=${TCP_PORT} DB_USER=${TCP_USER} DB_PASSWORD=... DB_NAME=${DB_NAME}"
  echo "   标准 npm test：先 DB_NAME=${DEV_DB_NAME} node test/helpers/dev-like-server.js &"
  echo "   再设 AUTH_API_BASE_URL=http://127.0.0.1:18099 INVITE_CODE=TEST-ISOLATED-INVITE AUTH_API_INVITE_CODE=TEST-ISOLATED-INVITE DB_HOST=127.0.0.1 DB_PORT=${TCP_PORT} DB_USER=${TCP_USER} DB_PASSWORD=... DB_NAME=${DEV_DB_NAME}（JWT_SECRET 与启动服务相同）"
  echo "   结束后：bash $0 stop"
}

command_stop() {
  if [[ ! -f "$STATE_FILE" ]]; then
    echo "没有运行中的隔离实例"
    return 0
  fi
  # shellcheck disable=SC1090
  source "$STATE_FILE"
  echo "== 停止 mysqld PID=$PID"
  if kill -0 "$PID" 2>/dev/null; then
    kill "$PID"
    local waited=0
    while kill -0 "$PID" 2>/dev/null && [[ $waited -lt 30 ]]; do
      sleep 1
      waited=$((waited + 1))
    done
    kill -9 "$PID" 2>/dev/null || true
  fi
  echo "== 清理 datadir $DATADIR"
  rm -rf "$DATADIR"
  rm -f "$STATE_FILE" "$SOCKET"
  echo "== 已停止并清理"
}

case "${1:-}" in
  start) command_start ;;
  stop) command_stop ;;
  *) echo "用法: $0 start|stop" >&2; exit 2 ;;
esac
