const fs = require("fs");
const path = require("path");
const crypto = require("crypto");

function loadDotEnv() {
  const envPath = path.resolve(__dirname, "../.env");
  if (!fs.existsSync(envPath)) {
    return;
  }
  const lines = fs.readFileSync(envPath, "utf8").split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith("#")) {
      continue;
    }
    const index = trimmed.indexOf("=");
    if (index <= 0) {
      continue;
    }
    const key = trimmed.slice(0, index).trim();
    const value = trimmed.slice(index + 1).trim();
    if (process.env[key] === undefined) {
      process.env[key] = value;
    }
  }
}

// 仅直接启动（node src/index.js）时读取本地 .env；被其他入口 require 复用装配时
// （如 server/test/helpers 下的隔离服务），由调用方在 require 之前显式提供环境，
// 避免间接读取 .env。
if (require.main === module) {
  loadDotEnv();
}

const express = require("express");
const cors = require("cors");
const compression = require("compression");
const helmet = require("helmet");
const cron = require("node-cron");
const { readConfig } = require("./config");
const { materializeAllDueRecurringTemplates } = require("./utils/recurringBills");
const { createPool } = require("./db");
const { createAuthRouter } = require("./routes/auth");
const { createBillsRouter } = require("./routes/bills");
const { createInventoryRouter } = require("./routes/inventory");
const { createUploadRouter } = require("./routes/upload");
const { createRecipeRouter } = require("./routes/recipes");
const { createRecipeCategoryRouter } = require("./routes/recipeCategories");
const { createCoupleRouter } = require("./routes/couple");
const { createChatRouter } = require("./routes/chat");
const { createSharedPlansRouter } = require("./routes/sharedPlans");
const { createTodoRouter } = require("./routes/todos");
const { createBeadRouter } = require("./routes/beads");
const { createRestaurantRouter } = require("./routes/restaurants");
const { createCalorieRouter, createNutritionRouter } = require("./routes/calorie");
const { createImageGenRouter } = require("./routes/imageGen");
const { createAssetsRouter } = require("./routes/assets");
const { createPushRouter } = require("./routes/push");
const { createNotificationRouter } = require("./routes/notifications");
const { createAiChatRouter } = require("./routes/aiChat");
const { createPeriodRouter } = require("./routes/period");
const { createMeRouter } = require("./routes/me");
const { createPasswordAccountsRouter } = require("./routes/passwordAccounts");
const { createSecurityRouter } = require("./routes/security");
const { createWechatCallbackRouter } = require("./routes/wechatCallback");
const { createHouseworkRouter } = require("./routes/housework");
const { createCategoryCollectionsRouter } = require("./routes/categoryCollections");
const { createGoalsRouter } = require("./routes/goals");
const { createInvitationsRouter } = require("./routes/invitations");
const { createRelationshipsRouter } = require("./routes/relationships");
const { createDiaryRouter } = require("./routes/diary");
const { createDiaryMediaRouter } = require("./routes/diaryMedia");
const { createRecurringBillsRouter } = require("./routes/recurringBills");
const { createBudgetsRouter } = require("./routes/budgets");
const { createActivityRouter } = require("./routes/activity");
const { createHabitsRouter } = require("./routes/habits");
const { createCapabilitiesRouter, CONTRACT_VERSION } = require("./capabilities");
const { createSchemaRouter } = require("./routes/schema");
const schemaMigrations = require("./schema-migrations");
const { createWechatAccessTokenProvider } = require("./utils/wechatAccessToken");
const { createContentSecurityService } = require("./services/contentSecurity");
const { initializeApp: initFcm } = require("./services/fcmService");
const { sendError } = require("./errors");
const { createRequireAuth, loadActiveUserSession } = require("./middleware/auth");
const { verifyAccessToken } = require("./utils/jwt");
const { createMediaRouter } = require("./routes/media");
const { createRequireAdmin } = require("./middleware/admin");
const {
  standardLimiter: defaultStandardLimiter,
  authLimiter: defaultAuthLimiter,
  strictLimiter: defaultStrictLimiter,
  aiLimiter: defaultAiLimiter
} = require("./middleware/rateLimit");

/**
 * 组装生产 API app：src/index.js 的全部路由与中间件都在这里挂载（单一装配来源，
 * 生产入口与测试隔离服务共用，避免测试服务漏挂路由）。
 *
 * 返回 { app, pool, config }。不包含：端口监听、FCM 初始化与进程信号处理——
 * 这些属于启动入口（本文件直接运行时执行）。
 *
 * limiters 可整体覆盖默认限流中间件（键：standardLimiter/authLimiter/
 * strictLimiter/aiLimiter）。生产入口不传，使用真实限流；测试隔离服务传直通
 * 件，避免同回环 IP 的整套用例被限流误伤。路由挂载顺序与行为完全一致。
 */
function createApiApp({ limiters } = {}) {
  const {
    standardLimiter = defaultStandardLimiter,
    authLimiter = defaultAuthLimiter,
    strictLimiter = defaultStrictLimiter,
    aiLimiter = defaultAiLimiter
  } = limiters || {};

  const config = readConfig();
  const pool = createPool(config);
  const app = express();
  const authMiddleware = createRequireAuth(pool);
  app.locals.authPool = pool;

  // 内容安全（小程序 UGC 合规）：文本走 msg_sec_check（同步），图片走 media_check_async（异步回调）。
  // access_token 用 stable_token 获取并缓存，避免与 Android 端互相顶掉。
  // 未配置微信凭据时（如测试隔离服务）自动走本地兜底校验，不外呼。
  const wechatAccessTokenProvider = createWechatAccessTokenProvider({
    appId: config.wechatAppId,
    appSecret: config.wechatSecret
  });
  const contentSecurity = createContentSecurityService({
    pool,
    config,
    accessTokenProvider: wechatAccessTokenProvider
  });
  app.locals.contentSecurity = contentSecurity;

  app.set("trust proxy", "loopback");

  // 为每个请求生成并透传 requestId，便于线上 500 与慢请求串联排查
  app.use((req, res, next) => {
    const incoming = typeof req.headers["x-request-id"] === "string" ? req.headers["x-request-id"].trim() : "";
    req.requestId = /^[A-Za-z0-9._-]{1,64}$/.test(incoming) ? incoming : crypto.randomUUID();
    res.setHeader("X-Request-Id", req.requestId);
    next();
  });

  // 安全响应头（HSTS/X-Frame-Options/X-Content-Type-Options 等）
  // crossOriginResourcePolicy 设为 cross-origin，允许 App 端跨域加载 /uploads 图片
  app.use(helmet({ crossOriginResourcePolicy: { policy: "cross-origin" } }));
  app.use(cors({ origin: config.allowedOrigins, credentials: true }));
  app.use(compression({ level: 6, threshold: 512 }));
  // 全局 JSON 上限收紧到 512kb；仅食物识别（支持 imageBase64）按路由放宽到 10mb
  const defaultJsonParser = express.json({ limit: "512kb" });
  const calorieAnalyzeJsonParser = express.json({ limit: "10mb" });
  app.use((req, res, next) => {
    if (req.path === "/api/calorie/analyze") {
      return calorieAnalyzeJsonParser(req, res, next);
    }
    return defaultJsonParser(req, res, next);
  });
  app.use(standardLimiter);
  // 健康检查不需要鉴权，放在全局鉴权之前
  app.get("/api/health", (_req, res) => {
    res.json({ ok: true, uptime: process.uptime(), rss: Math.round(process.memoryUsage().rss / 1024 / 1024) + "MB" });
  });
  // 能力与契约版本（M0）：非敏感、无用户数据的静态声明，客户端登录前即可核对
  app.use("/api", createCapabilitiesRouter());
  // 迁移台账状态（M-3）：只读，回答「这个环境执行到第几个迁移、有没有漂移」。
  // 文件清单启动时读一次；读不到不影响业务服务启动，但 /api/schema 必须明确失败，不能把空清单当成最新。
  let migrationFiles = [];
  let migrationFilesError = false;
  try {
    const dir = path.resolve(__dirname, "../migrations");
    // 带指纹：/api/schema 要能报出「文件在登记后被改过」（drift），没有指纹就报不出来
    migrationFiles = schemaMigrations
      .withChecksums(dir, schemaMigrations.readMigrationFiles(dir))
      .map(({ version, name, checksum }) => ({ version, name, checksum }));
  } catch (err) {
    migrationFilesError = true;
    console.warn("[schema] 读取 migrations 目录失败，/api/schema 暂时不可用：", err.message);
  }
  app.use("/api", createSchemaRouter({ pool, files: migrationFiles, migrationFilesError, contractVersion: CONTRACT_VERSION }));
  // auth 路由挂在全局鉴权之前：login/register/refresh/wechat 等公开端点不需要 token；
  // auth 内部的敏感端点（profile/avatar/nickname/password/account）自行挂 requireAuth
  app.use("/api/auth", createAuthRouter({ pool, config, authLimiter, strictLimiter, contentSecurity, requireAuth: authMiddleware }));
  // 微信「消息推送」回调（图片内容安全的异步结果只从这里回来）。
  // 必须挂在全局鉴权之前：微信不会带 Authorization，验签由 msg_signature 自己完成。
  app.use("/api/wechat", createWechatCallbackRouter({ config, contentSecurity, pool }));
  // v0.2 共同目标/共同小记：邀请 preview 与小记媒体内容端点允许未登录访问
  // （媒体内容用 st 签名或 Bearer 双通道自鉴权），两个路由对敏感端点自行挂 authMiddleware，
  // 因此必须挂在全局鉴权之前。
  app.use("/api/invitations", createInvitationsRouter({ pool, requireAuth: authMiddleware }));
  app.use("/api/diary-media", createDiaryMediaRouter({ pool, config, requireAuth: authMiddleware }));
  // 账单 / 物资图片的受保护通道（M-4）：签名在 query，`<image>` 不用带头；
  // 也接受 Bearer（能给图片加头的客户端）。每次读都查库复核归属，签名不代替授权。
  app.use("/api/media", createMediaRouter({
    pool,
    config,
    uploadsRoot: path.resolve(__dirname, "../uploads"),
    resolveViewer: async (req) => {
      const header = String(req.headers.authorization || "");
      if (!header.startsWith("Bearer ")) return null;
      try {
        const session = await loadActiveUserSession(pool, verifyAccessToken(header.slice(7)));
        return session ? Number(session.id) : null;
      } catch (_err) {
        return null;
      }
    }
  }));
  // /uploads 静态资源（图片）公共通道：App 用 Glide 加载图片不带 token，
  // 文件名随机不可猜只是「不可猜」，不是鉴权。开关 PUBLIC_UPLOADS=false 可关闭，
  // 但必须等 App 改用 /api/media 之后——提前关会把老版本图片全打死。
  // 支持 ?w= 实时缩放转 webp（remove-bg 生成的 nobg PNG 单张 4MB+）。
  const { imageResizeMiddleware } = require("./middleware/imageResize");
  if (config.publicUploads) {
    app.use("/uploads", imageResizeMiddleware(path.resolve(__dirname, "../uploads")));
  } else {
    console.warn("[media] PUBLIC_UPLOADS=false：/uploads 公共通道已关闭，客户端必须改用 /api/media/...?st=");
  }
  app.use(express.static(path.resolve(__dirname, "../public")));
  // 业务接口只接受 JWT 身份；query/body.userId 仅可作为普通业务字段，不能用于鉴权。
  app.use(authMiddleware);

  // Request timing
  app.use((req, res, next) => {
    const start = Date.now();
    res.on("finish", () => {
      const ms = Date.now() - start;
      if (ms > 500) {
        console.warn(`SLOW ${req.method} ${req.path} ${ms}ms ${res.statusCode}`);
      } else {
        console.log(`${req.method} ${req.path} ${ms}ms ${res.statusCode}`);
      }
    });
    next();
  });

  app.use("/api/security", createSecurityRouter({ contentSecurity, pool }));
  app.use("/api/bills", createBillsRouter({ pool, config }));
  // 周期自动记账（F1）与预算（F2）：挂在全局鉴权之后
  app.use("/api/recurring-bills", createRecurringBillsRouter({ pool }));
  app.use("/api/budgets", createBudgetsRouter({ pool }));
  // 活动中心动态流（F4/M2）
  app.use("/api/activity", createActivityRouter({ pool }));
  // 情侣打卡 / 习惯共建（要求登录，挂在全局鉴权之后）
  app.use("/api/habits", createHabitsRouter({ pool }));
  // Expensive image generation is throttled at its concrete route.  This keeps
  // ordinary /api endpoints out of the AI quota while preserving the existing
  // /api/image-gen URL handled by createImageGenRouter().
  app.use("/api/inventory/generate-image", aiLimiter);
  app.use("/api/inventory", createInventoryRouter({ pool, config }));
  app.use("/api/upload", createUploadRouter());
  app.use("/api/recipes", createRecipeRouter({ pool }));
  app.use("/api/recipe-categories", createRecipeCategoryRouter({ pool }));
  app.use("/api/couple", createCoupleRouter({ pool }));
  app.use("/api/chat", createChatRouter({ pool }));
  app.use("/api/shared-plans", createSharedPlansRouter({ pool }));
  app.use("/api/todos", createTodoRouter({ pool }));
  app.use("/api/beads", createBeadRouter({ pool, aiLimiter }));
  app.use("/api/restaurants", createRestaurantRouter({ pool }));
  // 食物识别是真实的视觉推理（VPS→SSH 隧道→Mac Ollama，单次 5-25s），
  // 必须和 /api/image-gen、/api/ai-chat/analyze 一样走 AI 配额，否则一个客户端
  // 连点就能把单机模型打满，其他用户全部超时。
  app.use("/api/calorie/analyze", aiLimiter);
  app.use("/api/calorie", createCalorieRouter({ pool }));
  // 营养库审核（pending / verify）改的是全局共享数据，按 ADMIN_USER_IDS 白名单收口
  app.use("/api/nutrition", createNutritionRouter({ pool, requireAdmin: createRequireAdmin(config.adminUserIds) }));
  app.use("/api/image-gen", aiLimiter);
  app.use("/api", createImageGenRouter());
  // Asset cutouts share the same expensive local model queue as food analysis.
  app.use("/api/assets/remove-bg", aiLimiter);
  app.use("/api/assets", createAssetsRouter({ pool, config }));
  app.use("/api/push", createPushRouter({ pool }));
  app.use("/api/notifications", createNotificationRouter({ pool }));
  app.use("/api/ai-chat/analyze", aiLimiter);
  app.use("/api/ai-chat", createAiChatRouter({ pool }));
  app.use("/api/period", createPeriodRouter({ pool }));
  app.use("/api/me", createMeRouter({ pool }));
  app.use("/api/password-accounts", createPasswordAccountsRouter({ pool, config }));
  app.use("/api/housework", createHouseworkRouter({ pool, config }));
  app.use("/api", createCategoryCollectionsRouter({ pool }));
  // v0.2 共同目标 / 解除关系 / 共同小记（全部要求登录，挂在全局鉴权之后）
  app.use("/api", createGoalsRouter({ pool }));
  app.use("/api", createRelationshipsRouter({ pool }));
  app.use("/api", createDiaryRouter({ pool, config }));
  app.use((error, req, res, _next) => {
    // 4xx 是契约内的可预期结果（超长文字、超大图片、非图片字节…），
    // 用 error 级日志会让每次用户传错图都像服务端崩了一次，排查时反而淹没真故障。
    const status = Number.isInteger(error && error.status) ? error.status : 500;
    const detail = {
      requestId: req.requestId,
      method: req.method,
      path: req.originalUrl || req.path,
      code: (error && error.code) || "INTERNAL_ERROR",
      status
    };
    if (status >= 500) {
      console.error("Unhandled error:", detail, error && (error.stack || error.message || error));
    } else {
      console.warn("Rejected request:", detail);
    }
    sendError(res, error, req.requestId);
  });

  return { app, pool, config };
}

function startServer() {
  const { app, pool, config } = createApiApp();
  const server = app.listen(config.port, config.host, () => {
    console.log(`Server listening on http://${config.host}:${config.port}`);

    initFcm();
  });

  // 每日 00:05（Asia/Shanghai）后台物化到期周期账单模板，减少读路径写事务负载
  const recurringCronJob = cron.schedule(
    "5 0 * * *",
    () => {
      materializeAllDueRecurringTemplates(pool)
        .then(({ usersChecked, created }) => {
          if (usersChecked > 0 || created > 0) {
            console.log(`[recurring-cron] checked=${usersChecked} created=${created}`);
          }
        })
        .catch((err) => {
          console.error("[recurring-cron] failed:", err && err.message ? err.message : err);
        });
    },
    { timezone: "Asia/Shanghai" }
  );

  let shuttingDown = false;
  function gracefulShutdown(signal) {
    if (shuttingDown) {
      return;
    }
    shuttingDown = true;
    console.log(`Shutting down gracefully (${signal})...`);
    try {
      recurringCronJob.stop();
    } catch (_err) {
      // ignore
    }

    const forceTimer = setTimeout(() => {
      console.error("Force shutdown after timeout.");
      process.exit(1);
    }, 10000);
    if (typeof forceTimer.unref === "function") {
      forceTimer.unref();
    }

    server.close((closeErr) => {
      if (closeErr) {
        console.error("HTTP server close error:", closeErr);
      } else {
        console.log("HTTP server closed.");
      }
      pool.end()
        .then(() => {
          console.log("DB pool closed.");
          clearTimeout(forceTimer);
          process.exit(closeErr ? 1 : 0);
        })
        .catch((poolErr) => {
          console.error("DB pool close error:", poolErr);
          clearTimeout(forceTimer);
          process.exit(1);
        });
    });
    if (typeof server.closeIdleConnections === "function") {
      server.closeIdleConnections();
    }
  }

  process.on("unhandledRejection", (reason) => {
    console.error("Unhandled promise rejection:", reason);
  });
  process.on("uncaughtException", (err) => {
    console.error("Uncaught exception:", err);
    gracefulShutdown("uncaughtException");
  });

  process.on("SIGTERM", () => gracefulShutdown("SIGTERM"));
  process.on("SIGINT", () => gracefulShutdown("SIGINT"));
  return server;
}

if (require.main === module) {
  startServer();
}

module.exports = { createApiApp };
