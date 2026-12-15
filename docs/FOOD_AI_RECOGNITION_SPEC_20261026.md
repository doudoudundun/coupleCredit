# 食物拍照识别 · 接口与交互规范（Spec）

> 版本：1.1 · 2026-10-26
> 状态：服务端已上线生产（api.couplecredit.top）；Android 端已实现（拍照 / 相册 / 语音 / 文字 → 确认页 → 落库），小程序端待开发
> 相关：`server/src/routes/calorie.js`、`server/src/services/foodVisionService.js`、`server/src/services/mealImageCleanup.js`、迁移 044

---

## 1. 概述

拍照/文字 → 本地 VLM 识别食物 → 用户确认 → 记录热量与宏量营养。识别值是**草稿**，
营养数值以营养库计算为权威（模型只估名称/份数/克数，与 nosh 逆向得出的设计共识一致）。

**两段式核心**：`analyze`（识别出草稿，无状态、不落库）→ 用户确认 → `record`（落库，
服务端重算总计）。中间放弃不产生脏数据。

---

## 2. 系统架构

```
App / 小程序
  → https://api.couplecredit.top（腾讯云 <VPS_PUBLIC_IP>，DNS 直连无 CDN）
      nginx :443 → pm2 couplecredit-api（127.0.0.1:8080，/opt/couplecredit）
        │ POST /api/calorie/analyze
        ↓ SSH 反向隧道（Mac 发起，launchd com.local.vlm-tunnel，KeepAlive 自愈）
  → Mac Ollama.app（127.0.0.1:11434，OpenAI 兼容 /v1）
      模型 qwen3-vl-food:8b（Qwen3-VL 8B Q4_K_M + mmproj，存本机 ~/.ollama/models；/Volumes/LQY/Models/ollama 为备份副本，冷加载本机 ~3s vs USB 盘 ~10s）
```

关键环境（Mac，经 `com.local.ollama-env.plist` 开机注入，改后须重启 Ollama.app）：
`OLLAMA_CONTEXT_LENGTH=4096`（默认 32768 会让视觉编码慢 4 倍）、`OLLAMA_FLASH_ATTENTION=1`、
`OLLAMA_KV_CACHE_TYPE=q8_0`、（模型目录用 Ollama.app 默认 ~/.ollama/models，无需环境变量。）
模型**按需冷启动**（默认 keep_alive 5 分钟后自动卸载，不常驻内存）：空闲后的首次识别
需从 USB SSD 加载约 10s；5 分钟内的后续请求免加载。

VPS `.env`：`AI_VISION_BASE_URL=http://127.0.0.1:11434/v1`、`AI_VISION_MODEL=qwen3-vl-food:8b`、`AI_VISION_API_KEY=ollama`。

---

## 3. API 契约

所有接口需 `Authorization: Bearer <accessToken>`（现有 JWT）。错误统一 `{ok:false, error:{code, message}}`。

### 3.1 POST /api/calorie/analyze — 识别（草稿）

入参三选一：

| 形态 | Content-Type | 字段 | 适用 |
|---|---|---|---|
| multipart | multipart/form-data | `image`（文件，≤5MB，jpg/png/webp/gif）+ 可选 `note`（文字补充，>100 字截断） | App 拍照 |
| base64 | application/json | `imageBase64` + 可选 `note` | 小程序无文件对象时 |
| 文字 | application/json | `text`（≤200 字，超限直接 400） | 纯文字/语音转写后 |

响应 `data`：

```jsonc
{
  "source": "image" | "text" | "text-fallback",   // text-fallback = 模型不可用的降级
  "degraded": false,                               // true 时结果来自营养库直查，UI 应显示"离线估算"角标
  "reason": "VISION_CALL_FAILED",                  // 仅 degraded 时
  "imageUrl": "/uploads/meal_xxx.jpg",             // 可空：落盘后的 1024px 缩略图（原图不保留）
  "candidates": [ /* 仅降级时：多个库内候选，供用户挑选 */ ],
  "items": [
    {
      "name": "鸡蛋",            // 模型原始名（≤50 字）
      "displayName": "鸡蛋",     // 营养库规范名（未命中时同 name）
      "count": 2,                // 数量（可空）
      "unit": "个",              // 单位（可空，"个/碗/份/..."）
      "grams": 100,              // 解析后克数（见 §5.2 单位克重优先规则）
      "unitBased": true,         // true=克数由 count×库内单位克重算出（高可信）；false=模型目测
      "confidence": 0.98,        // 模型置信度 0-1
      "foodId": 1,               // 营养库 id（库外 AI 兜底入库的为待审核 id，可空）
      "matched": true,           // 是否命中营养库
      "estimated": false,        // true=来自待审核 AI 条目
      "kcal": 144,               // 本项热量（整数；库外且模型未给兜底时为 null）
      "protein": 13.3, "fat": 5.0, "carb": 2.5   // 克，可为 null
    }
  ],
  "totals": { "calories": 376, "protein": 18.5, "fat": 9.4, "carb": 54.6 }
}
```

错误码：`VISION_NOT_CONFIGURED`（503，未配模型）、`VISION_CALL_FAILED`（502，模型调用失败）、
`VISION_TIMEOUT`（502，60s 超时）、`FILE_TOO_LARGE`（413，>5MB）、`INVALID_IMAGE`（400，非图片/损坏/空字节）、
`INVALID_REQUEST`（400，三种入参都缺、文字超 200 字、mealType 无效）。
文字输入时模型不可用**不报错**，自动降级返回 `degraded:true`。

> 全局限流：`/api/calorie/analyze` 与 `/api/image-gen` 共用 AI 配额（15 次/分钟）。
> 超限返回 429 `RATE_LIMITED`，客户端应提示「稍后再试」而不是重试退避。

> 照片留存：识别前把图片缩放到长边 1024 / JPEG 82，**缩放后的这一份**写入 `server/uploads/`
> 并作为 `imageUrl` 返回（`/uploads/<随机名>.jpg`，公开可读、文件名不可猜，与原 `/api/upload/image`
> 同策略）；上传的原图只留在内存，不落盘。落盘失败只 warn 并返回 `imageUrl: null`，
> **不影响识别结果**。
>
> 已知副作用：用户在确认页放弃草稿时，那张图已经成为孤儿文件。清理方式是定期删除
> `uploads/` 下未被 `meal_records.image_url` 引用的 `meal_*.jpg`（不发 URL 就没有访问入口）。

### 3.2 POST /api/calorie/record — 保存（落库）

```jsonc
{
  "mealType": "cook" | "eat_out" | "manual",
  "calorieSource": "auto" | "manual",
  "items": [ /* 确认页最终 items，字段同上，≤12 项 */ ],
  "title": "可省略，默认取前三项食物名拼接",
  "imageUrl": "可空",
  "eatenAt": "可空 'YYYY-MM-DD HH:mm:ss'，默认 NOW()"
}
```

服务端行为：按 items **重算**总热量与宏量（不信任客户端 totals）；单项数值钳制
（grams ≤5000、kcal ≤20000、count ≤50）。返回 `{recordId, calories}`，并使当日缓存失效。
不带 items 时兼容旧的手动模式（须传 `calories`）。

`imageUrl` 只接受本站 `/uploads/<名字>.jpg|jpeg|png|webp|gif` 形式的相对路径，其他值
（外站 URL、`data:` 载荷、带 `..` 的路径、带 query 的）一律**静默丢弃**存 NULL ——
历史列表会直接拿它去渲染，不能变成「往记录里塞任意资源」的口子。

### 3.3 现有接口的新增字段

`GET /api/calorie/today` / `history` 的 records 新增：`proteinG/fatG/carbG`（可空）、
`imageUrl`、`items`（JSON 明细，结构同 3.2 入参）。旧字段不变，老客户端无感。

同一响应另有当日**三大营养素汇总**（`macroTotals`，两人合计）：

```jsonc
"macroTotals": { "protein": 62.4, "fat": 48.0, "carb": 180.5, "recordCount": 3 }  // 可空
```

没有任何带宏量的记录时（纯手动记录）该字段为 `null`，客户端应**隐藏整行**而不是显示
`0g` —— 0 会被理解成「今天没吃蛋白质」，而实际只是没有数据。`userSummaries[]` 每项也带
同样结构的 `macroTotals`。

### 3.4 营养库维护

> **权限**：`pending` 与 `verify/:id` 改的是全局共享表（一条 AI 估算错误的热量被置成
> verified=1，会影响所有人的热量计算），因此按 `ADMIN_USER_IDS`（逗号分隔的用户 ID）
> 白名单收口：非白名单返回 403 `FORBIDDEN`；未配置该环境变量时两个端点返回
> 503 `ADMIN_NOT_CONFIGURED`（默认拒绝，不默认放行）。

| 接口 | 用途 |
|---|---|
| `GET /api/nutrition/search?q=` | 搜索（返回 per-100g 宏量、单位克重、source、verified） |
| `GET /api/nutrition/pending` | AI 自动入库、待人工审核列表（verified=0，最新 100 条） |
| `PUT /api/nutrition/verify/:id` | 审核通过/修正 `{name?, caloriesPer100g?, proteinPer100g?, fatPer100g?, carbPer100g?}` |
| `POST /api/nutrition/` | 手动新增/覆盖（现有） |

---

## 4. 客户端交互规范（Android / 小程序）

### 4.1 流程

```
拍照 / 相册选图 / 语音（系统 ASR 转文字后走 text） / 直接文字
 → 【客户端预压缩】长边 1280、JPEG q85、~300-500KB（必须做，省上传 1-3s）
 → POST analyze（multipart）
 → loading："识别中…"（单态；无流式）
 → 确认页：items 列表 [名称 | 份数/克数 | kcal]
     · 改克数：本地按比例重算 kcal/宏量（线性：new = old × 新克数 ÷ 旧克数），不调服务器
     · 换食物：调 /api/nutrition/search 挑候选
     · 删项 / 改名称
 → 保存 → POST record → 今日进度刷新
```

> 语音入口（Android）：用 `RecognizerIntent.ACTION_RECOGNIZE_SPEECH` 调用系统识别器，
> 不申请 `RECORD_AUDIO`（录音授权由系统识别界面负责），识别结果显示后再走 text 通道，
> 服务端无需新接口。清单需声明 `<queries>` 里的 `android.speech.action.RECOGNIZE_SPEECH`，
> 否则 Android 11+ 查不到识别器会被误判成「设备不支持」；确实没有识别服务时回落文字输入。
> 识别结果超过 200 字会被本地拦截（服务端 text 上限）。

### 4.2 UI 状态与降级

| 场景 | 表现 |
|---|---|
| `degraded:true` | 照常展示候选列表，顶部"离线估算"角标 |
| 502/超时 | 重试按钮；可切手动输入 |
| `unitBased:true` 项 | 显示"按 N 个×标准克重"文案（高可信） |
| `kcal:null` 项 | 显示"未识别热量"，引导用户手动填 |

Android 点击该项可同时修改名称、克数和这份食物的热量。热量允许填写 `0`（如水），范围为
`0–20000 kcal`；克数按服务端单项上限限制为 `1–5000g`。确认记录前逐项检查克数与热量，仍未补齐的
`kcal:null` 不会提交。手填热量不推造蛋白质、脂肪或碳水；之后改克数仍以手填的份量与热量为基准等比换算。
用户改动克数后会清除旧的 `count/unit`，列表也不再把克数标为营养库标准单位换算。

Android 确认页在 Activity 重建时保留项目、基准营养值、手填标记、日期、餐别、备注、候选和缩略图 URL；恢复前必须匹配用户 ID 与当前 API 地址，身份变化就丢弃本地草稿。图片字节不进 Bundle。分析中的图片不会自动重传，用户需重新选择；文字识别只在用户点“重试”后重新请求。若记录 POST 已发出但尚未收到响应，重建后锁住重试并提示核对历史，避免把状态未知的请求自动重复提交。

手填过的热量可以再次更正。重新打开时字段预填当前热量；若用户保留该值，只改克数仍以原手填克数与热量为基准缩放；只有明确改动热量才建立新的缩放基准。

### 4.3 性能预期（公网实测，2026-10-26）

| 场景 | 耗时 |
|---|---|
| 简单餐（1-3 样，压缩后图） | 5-8s |
| 复杂餐（8 样） | 20-25s |
| 文字降级 | <1s |

吞吐随 iGPU 持续负载有波动（21-50 tok/s）。**客户端压缩是最大的体验杠杆**：直传
3-5MB 原图会额外加 1-3s 上传时间。

---

## 5. 识别管线内部约定（服务端）

### 5.1 图像预处理

multer memoryStorage 收图（原图不落盘）→ sharp EXIF 转正 + `resize(1024, inside)` +
JPEG q82 → base64 进 OpenAI `image_url` 消息。system prompt 要求模型输出
`{items:[{name,count,unit,grams,confidence,kcalPer100g,protein?,fat?,carb?}]}`，
**kcalPer100g 必填**（库外兜底唯一来源），蛋白/脂肪/碳水仅难估食物给。

### 5.2 克数解析（单位克重优先）

命中营养库且带 count 且库有 `grams_per_unit` → `grams = count × grams_per_unit`
（`unitBased:true`，一个鸡蛋恒 50g）；否则用模型目测 grams。库匹配顺序：精确名/别名
FIND_IN_SET → LIKE 模糊（短名优先）。

### 5.3 库外食物自动入库

未命中且模型给了 kcalPer100g → 插入 `ingredient_nutrition`（`source='ai'`,
`verified=0`），进入 §3.4 审核流。**审核是运营动作**：定期清 pending，错误条目改后
verified 置 1 转正。

入库时 `unit` 固定写 `100g`（与种子数据「unit=100g ⇒ calories_per_unit 即每 100 克热量」
的口径一致）；写成 `g` 会让按单位读 `calories_per_unit` 的老链路（`recipes.js` 的单位一致性
校验）把每 100 克热量当成每 1 克，热量放大 100 倍。历史 `source='ai' AND unit='g'` 的存量行
建议清理一次：`UPDATE ingredient_nutrition SET unit='100g' WHERE source='ai' AND unit='g';`

换算口径（`scaleNutrition`）：优先 `*_per_100g` 列；该列为空但 `unit` 是 `100g/100ml` 时，
回退把 `calories_per_unit` 当每 100 克（迁移 044 之前的老条目、手动新增条目都走这条）；
再退化为「单位热量 × 份数」（无宏量）。`/api/nutrition/search` 返回的 `caloriesPer100g`
使用同一口径，保证客户端「换食物」算出的热量与识别结果一致。

### 5.4 文字降级

模型不可用（未配置/调用失败/超时）时，text 输入直接 LIKE 搜库，取最短名候选 +
`candidates` 最多 8 条。图片输入不降级（无图可搜），返回 502。

---

## 6. 数据模型（迁移 044，本机版按 id 回填 / VPS 版按名回填）

`ingredient_nutrition` 新列：`calories_per_100g` `protein_per_100g` `fat_per_100g`
`carb_per_100g` `fiber_per_100g` `sugar_per_100g` `sodium_mg_per_100g`（均 per 100g/100ml）、
`grams_per_unit`、`aliases`（逗号分隔）、`source`（seed/ai/manual）、`verified`。
种子 83 条已回填宏量（中国食物成分表/USDA 常用值）。

`meal_records` 新列：`items` JSON、`protein_g/fat_g/carb_g`、`image_url`。

---

## 7. 运维

- **隧道**：Mac `launchctl print gui/$(id -u)/com.local.vlm-tunnel`（应 running）；
  VPS 侧探活 `curl 127.0.0.1:11434/api/version`
- **模型服务**：Ollama.app 菜单栏常驻（登录自启）；`launchctl getenv OLLAMA_MODELS` 应为 LQY 路径
- **发布**：改代码后同步 `/opt/couplecredit` 并 `pm2 restart couplecredit-api`，涉及文件：
  `src/routes/calorie.js`、`src/services/foodVisionService.js`、`src/services/mealImageCleanup.js`、
  `src/middleware/admin.js`、`src/config.js`、`src/index.js`、`scripts/cleanup-orphan-meal-images.js`；
  迁移先备份（backups/ 目录惯例）。上线时记得配 `ADMIN_USER_IDS`，否则营养库审核端点返回 503
- **孤儿图清理**：`node scripts/cleanup-orphan-meal-images.js`（默认预演，加 `--apply` 才删）。
  cron 示例：`30 4 * * * cd /opt/couplecredit && node scripts/cleanup-orphan-meal-images.js --apply`
  判定规则见 `src/services/mealImageCleanup.js`：只删 `meal_*.jpg`、超过 24h（`--hours`）
  且未被 `meal_records.image_url` 引用的文件；**引用查询失败则整体中止**，一个都不删。
- **Mac 不可休眠**（隧道与模型都在本机）；休眠/断网期间：图片识别 502、文字记录仍可用

## 8. 已知限制与路线

- 无流式（nosh 有 SSE 分阶段反馈）；可后续把 ollama 流式透传为 SSE，客户端契约不变
- 复杂餐 20s+：候选方案 MLX 版模型（预期 1.5-2×）或 4B 模型（精度换速度），未决
- 语音输入：Android 已接系统 ASR（`RecognizerIntent` → text 通道，见 §4.1）；
  小程序端未做，需接微信同声传译插件或录音上传后服务端 ASR
- 营养库仅 83 条种子，覆盖靠 AI 入库 + 审核滚动扩充；可考虑批量导入 USDA FDC 中文常见食物
