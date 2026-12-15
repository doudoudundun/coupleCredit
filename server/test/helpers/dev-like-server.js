// 完整路由隔离服务：复用 src/index.js 的生产装配（createApiApp，全部业务 router
// 与生产挂载顺序完全一致），跑在隔离库上，供 server/test 下 dev 风格套件与标准
// npm test 使用。
//
// 与生产入口（node src/index.js）的差别仅有三处，均不改变生产代码：
//  1. 显式合成环境变量（见下），本进程绝不读取 server/.env；
//  2. 限流中间件传直通件——整套测试请求来自同回环 IP，真实限流会误伤；
//     生产入口不传 limiters，仍用真实限流；
//  3. 不执行 FCM 初始化（createApiApp 本身就不含监听/FCM/信号处理）。
// 微信/AI 凭据保持未配置：内容安全走本地兜底，不外呼。
//
// 用法（server 目录下）：
//   node test/helpers/dev-like-server.js            # 默认监听 127.0.0.1:18099
//   # 另一终端（隔离库由 test/helpers/isolated-mysql.sh 提供）：
//   AUTH_API_BASE_URL=http://127.0.0.1:18099 AUTH_API_INVITE_CODE=TEST-ISOLATED-INVITE \
//   DB_HOST=127.0.0.1 DB_PORT=33306 DB_USER=couple_app DB_PASSWORD=couple_app_isolated_2026 \
//   DB_NAME=v02_test JWT_SECRET=<与启动服务时相同> npm test
const crypto = require("crypto");

// —— 显式合成环境：必须在 require src/index.js 之前设置完毕 ——
process.env.DB_HOST = process.env.DB_HOST || "127.0.0.1";
process.env.DB_PORT = process.env.DB_PORT || "33306";
process.env.DB_USER = process.env.DB_USER || "couple_app";
process.env.DB_PASSWORD = process.env.DB_PASSWORD || "couple_app_isolated_2026";
process.env.DB_NAME = process.env.DB_NAME || "v02_test";
process.env.INVITE_CODE = process.env.INVITE_CODE || "TEST-ISOLATED-INVITE";
process.env.JWT_SECRET = process.env.JWT_SECRET || crypto.randomBytes(32).toString("hex");
process.env.ENCRYPTION_KEY = process.env.ENCRYPTION_KEY || crypto.randomBytes(32).toString("base64");
process.env.HOST = "127.0.0.1";
process.env.PORT = process.env.PORT || "18099";

const { createApiApp } = require("../../src/index");

const passThrough = (_req, _res, next) => next();
const { app, pool, config } = createApiApp({
  limiters: {
    standardLimiter: passThrough,
    authLimiter: passThrough,
    strictLimiter: passThrough,
    aiLimiter: passThrough
  }
});

const server = app.listen(Number(config.port), config.host, () => {
  console.log(`full isolated server (all production routers) listening on http://${config.host}:${config.port}`);
});

async function shutdown() {
  server.close(() => {
    pool.end().then(() => process.exit(0));
  });
  setTimeout(() => process.exit(1), 5000);
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);
