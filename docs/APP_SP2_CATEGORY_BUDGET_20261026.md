# App 第二阶段首个财务工作包：分类集合 + 预算（2026-10-26）

配套计划：`coupleCredit-mp/docs/BIDIRECTIONAL_PRODUCT_ALIGNMENT_PLAN_20261026.md`
（第二阶段 App 条目：「接分类集合及模板，再补预算、周期模板与待确认、新存钱目标及邀请、月报」）

本文件记录本阶段 App 侧已交付的部分、数据口径、实测操作记录、回归清单与未完成项。

---

## 0. 构建标识与验证环境

| 项 | 值 |
| --- | --- |
| 分支 / 提交 | `connection` / `220b3e5` |
| versionCode / versionName | `1` / `1.0` |
| minSdk / targetSdk / compileSdk | `26` / `36` / `36` |
| 构建命令 | `./gradlew :app:assembleDebug --offline` |
| 产物 | `app/build/outputs/apk/debug/app-debug.apk`（14,851,125 字节） |
| 单元测试 | `./gradlew :app:testDebugUnitTest --offline` → **204 tests / 0 failures / 0 errors** |
| 设备 | `emulator-5554`，API 36，1080×2400 |
| 服务端 | 本机 `node src/index.js`，`http://127.0.0.1:8082`（App 内 `custom_base_url=http://10.0.2.2:8082`） |
| 验证账号 | `budgetverify024039`（userId `1813638`，独立隔离账号，不影响真实数据） |

---

## 1. 本阶段交付的能力

| 能力 | 状态 | 入口 | 主要代码 |
| --- | --- | --- | --- |
| 分类集合读取（个人 / 共享 × 支出 / 收入） | 已交付 | `CategoryApiClient.listCollections` | `api/CategoryApiClient.java`、`api/FinanceModels.java` |
| 分类列表（启用中 / 已归档） | 已交付 | `listCategories` | 同上 |
| 新增分类 | 已交付 | 分类管理页底部「新增分类」 | `activity/CategoryManageActivity.java` |
| 改名（不影响历史账单） | 已交付 | 行尾 `⋯` → 改名 | 同上（稳定 ID，服务端维护 `category_name_snapshot`） |
| 归档 / 恢复 | 已交付 | 行尾 `⋯` → 归档 / 恢复 | 同上（归档行隐藏「改名」） |
| 排序（↑ / ↓） | 已交付 | 行尾 ↑ ↓ | 同上（一次 PUT 提交整份 ID 顺序） |
| 月度总预算读写 | 已交付 | 预算页 | `api/BudgetApiClient.java`、`activity/BudgetActivity.java` |
| 分类预算读写 | 已交付 | 预算页 | 同上 |
| 本月已用 / 超支进度 | 已交付 | 预算页（总预算 + 每个分类） | `api/BudgetMath.java` + 像素宽度填充条 |
| 归档分类在预算页只读展示 | 已交付 | 预算页（名称后缀「（已归档）」、输入框禁用） | `BudgetActivity` |
| 新账单写入稳定分类 ID | 已交付 | 记账页保存 | `api/BillCategoryCatalog.java` + `AuthApiClient.createBill` |
| 功能注册表 / 路由 / 清单 | 已交付 | `bills.budget`、`bills.categories` | `navigation/FeatureRegistry.java`、`FeatureRouter.java`、`AndroidManifest.xml` |

### 第一阶段（接口基建）App 义务的现状

| 计划条目 | 状态 | 证据 |
| --- | --- | --- |
| 请求体 `null` 语义（BASE-01） | 已具备 | `ApiCallChannelHttpTest.missingBodyAndJsonLiteralNullAreNotSent`、`emptyObjectArrayAndNullFieldBodiesAreSentVerbatim`、`oldSuppressedShapesNowReachTheServer` |
| 结构化错误 | 已具备 | `ApiError`（`httpStatus`/`code`/`message`/`requestId`/`currentVersion`/`fieldErrors`）；`ApiErrorTest` 7 例；`structuredErrorSurvivesRealTransport` |
| 切账号 / 切空间后的回调隔离 | 已具备 | `ApiCallChannel` 世代号守卫 + `Outcome.DROPPED`；`SpaceApiClientDiaryContextTest` 9 例 |
| 令牌续期 | 已具备 | `proactiveRefreshWithNearExpiryJwtRenewsBeforeSend`、`unauthorizedRefreshesOnceAndRetriesSamePayload`、`retryStillUnauthorizedDoesNotRefreshAgain` |
| 旧接口适配 | 已具备 | `ApiError.legacyMessage()` / `legacyRawCallback` 默认方法；`legacyMessageKeepsHistoricalTexts` |

---

## 2. 数据口径（两端必须一致）

1. **预算按月常设**：`/api/budgets` 只按 `year+month` 取「本月已用」，预算额度本身不随月份复制。
2. **总预算已用** = 本月全部支出账单金额之和，**包含** `category_id IS NULL` 的历史字符串分类账单。
3. **分类预算已用** = 本月**带稳定分类 ID** 的支出账单之和。
4. **新账单**：保存时按「当前分类名」映射到稳定分类 ID（`BillCategoryCatalog`，60s 缓存、按 userId 隔离、失败静默）。命中则写入 `category_id`；未命中（目录未加载 / 自定义历史分类名）保持 `null`，即退化为旧的字符串分类行为，**记账本身绝不会因为映射失败而失败**。
5. **改名**只改 `item_categories.name`，`bills.category_name_snapshot` 不动；历史账单继续按旧名展示、按同一个 ID 归入分类预算。
6. **归档**保留 ID 与历史账单，归档分类不再出现在记账与预算表单；若已归档分类存有预算，预算页仍按只读行展示（名称带「（已归档）」，输入框禁用）。

本次实测对这一口径做了可逆探针验证（见 §3 步骤 12）：插入一笔 8.00 元、`category_id = NULL` 的探针账单后，**总预算已用 ¥120.00 → ¥128.00**，而**分类「Meal」已用仍为 ¥120.00**；探针已删除。

---

## 3. 操作记录（本轮真机实测流水）

全部步骤在 `emulator-5554` + 本地服务上完成，DB 用 `couple_credit_private` 直接核对。

| # | 操作 | 结果核对 |
| --- | --- | --- |
| 1 | 熔核 → 功能面板 → 「统计报表」组的**预算** | 面板可见「预算」卡片，根页面到这页 **2 次点击** |
| 2 | 预算页首次加载 | 总预算 `2000.00`、已用 `¥120.00 / ¥2,000.00 · 6%`、分类「餐品」`300.00 / 已用 ¥120.00 · 40%`；DB `budgets` 行 `{category_id:null, 2000.00}` 与 `{category_id:6b85f7bb-…, 300.00}` |
| 3 | 「管理分类」进入分类管理 | 修复前的**假只读**已修：不再出现「当前集合只读」横幅，`btn_add enabled=true` |
| 4 | 新增分类 `Snack` | DB 新增行 `sort_order=20, status=active`；列表刷新 |
| 5 | 对「餐品」改名 → `Meal` | DB：`name=Meal, name_key=meal, version=2`；同时 `bills.bill_id=1669` 的 `category_id` 仍为原 ID、`category_name_snapshot` 仍为「餐品」 |
| 6 | 归档 `Meal` | 确认弹窗文案「归档后不再出现在记账与预算表单，历史账单仍可读」；DB `status=archived, version=3`；「启用中」列表移除该行 |
| 7 | 切「已归档」筛选 | 行内提示「已归档 · 历史账单仍可读」，`⋯` 菜单**只有「恢复」**（改名被隐藏） |
| 8 | 恢复 `Meal` | DB `status=active, version=4, sort_order=21`（**恢复后排序落到末尾**，见 §5） |
| 9 | 「饮品」行按 ↓ | DB 变为 `水果=0, 饮品=1, 购物=2 …`，列表即时同步 |
| 10 | 回预算页 | 分类顺序跟随变化；`Meal` 仍为 `300.00 / 已用 ¥120.00 · 40%`（改名 + 重新排序都没丢预算与已用） |
| 11 | 再次归档存有预算的 `Meal` → 回预算页 | 该行显示 `Meal（已归档）`、金额 `300.00`、`已用 ¥120.00 / ¥300.00 · 40%`，**输入框 `enabled=false`**（只读）；随后恢复 |
| 12 | 口径探针：插入 `amount=8.00, category_id=NULL` 的账单 | 总预算已用 `¥120.00 → ¥128.00`；分类 `Meal` 仍 `¥120.00`；删除探针后恢复 `¥120.00` |
| 13 | 反复进出「预算 ↔ 分类管理」+ 键盘弹收 | 修复后底部工具条与列表高度均回到 `y=2190` 全高，不再出现「列表只剩两行」的压缩态 |

截图（`/tmp`，均为模拟器原图）：

- `m2-categories.png`：分类管理页（筛选条 + 行操作 + 新增按钮可用）
- `m2-cat-added.png`：新增分类后列表
- `m2-budget.png`：预算页首屏（总预算 + 分类预算）
- `m2-budget-scrolled.png`：分类预算区 + 「关于分类预算的统计范围」说明块
- `m2-budget-archived-row.png`：归档分类的只读行
- `m2-budget-legacy-scope.png`：口径探针生效时的总预算 / 分类预算差异

### 本轮修掉的三个缺陷

1. **分类管理页永远显示只读**：`canWrite` 只在 `listCategories` 回调里赋值，而 `syncChips()` 只在 `resolveCurrent()` 调用，页面停在初始 `canWrite=false`。→ 在拿到分类响应的成功/失败分支各补一次 `syncChips()`。
2. **从分类管理返回预算页后列表被压成两行**：`SystemBarUtils.apply` 把 `max(systemBars.bottom, ime.bottom)` 加到 root padding，返回瞬间键盘正在收起，若只派发一次「键盘还在」的 insets，底边距会一直卡在键盘高度。→ 新增 `SystemBarUtils.refreshInsets(View)`，在 `BudgetActivity`/`CategoryManageActivity` 的 `onResume` 补发一次 insets 分发。
3. **`values/ids.xml` 遗留 / 进度条权重不可用**：`FrameLayout` 子 View 无 `layout_weight`，改为按像素宽度设置填充条。

---

## 4. 回归清单（可复跑）

前置：本地服务 `node src/index.js`；App 内置 `custom_base_url=http://10.0.2.2:8082`；已登录测试账号。

1. 冷启动 → 熔核 → 功能面板，确认「统计报表」组内有**预算**卡片。
2. 进入预算页，确认总预算与分类预算的已用文案、进度条填充比例与数值一致。
3. 空/非法输入（`abc`、`0`、`100000000`）→ 保存时给出范围提示，不写入。
4. 修改总预算为 `2500` → 保存 → 页面按服务端 `GET` 结果重绘（不是本地回显）。
5. 月份切到上月再切回，确认预算额度未被复制、只是统计窗口变化；有未保存修改时切换会先确认。
6. 管理分类 → 新增分类 → 列表刷新、预算页出现该分类（留空 = 不设置）。
7. 改名 → 预算数额与已用保持不变；历史账单报表仍显示旧名。
8. 归档 → 记账页分类格子与预算表单不再出现该类；已归档筛选可见且只能「恢复」。
9. 归档一个**存有预算**的分类 → 预算页该行为只读（名称带「（已归档）」、输入框禁用）。
10. 排序 ↑/↓ → 预算页与记账页顺序同步。
11. 记账页记一笔命中目录的支出 → 报表可见；该分类的「已用」增加。
12. 记一笔未命中目录的分类名 → 总预算已用增加、任何分类预算都不增加，报表仍按名称展示。
13. 预算 ↔ 分类管理往返若干次并弹收键盘 → 页面高度正常，无残留底边距。
14. `./gradlew :app:testDebugUnitTest --offline` 全绿。

### 用户体验验收对照

| 验收项 | 本包表现 |
| --- | --- |
| 找得到 | 根页面 → 熔核 → 预算，2 次点击；分类管理从预算页 1 次点击进入，也在功能面板可搜到 |
| 分得清 | 「月度总预算」与「分类预算」分区独立；归档行带后缀、无「改名」项 |
| 少填写 | 预算额度按月常设，无需逐月重填；分类留空即不设 |
| 看得懂 | 每行统一「已用 ¥x / ¥y · z%」文案 + 进度条；超支换成红色填充 |
| 不打扰 | 所有失败只在页面内 toast/空态提示，不弹阻塞对话框；映射不到分类 ID 时静默走旧行为，不影响记账 |

---

## 5. 已知限制

1. **恢复分类会排到末尾**：服务端在 `unarchive` 时分配新的 `sort_order`（实测 `0 → 21`）。若产品要求「恢复回原位」，需服务端保留原序号或前端提供「恢复后插入位置」。
2. **统计入口未整合**：普通报表与月报仍分属不同入口，预算页的「已用」目前只来自 `/api/budgets`，没有和报表页做同页对照。
3. **旧字符串分类账单**：现在可以在单笔账单编辑里明确选择一个当前可写的稳定分类；历史记录仍保持原状，未选择时不会自动按名称归类。实现与验收见本文件 §7。
4. **未做**：周期账单与待确认、存钱目标与邀请、月报、分类模板预填、动态/小记/家务/习惯/回忆册。
5. **分类 ID 映射是「按名匹配」**：目录未就绪或存在同名自定义分类时可能映射失败并退化为 `null`。目前靠「失败静默 + 记账优先」保证不阻塞，后续应改为记账页直接用稳定 ID 记账。
6. **`SystemBarUtils` 的 insets 兜底是通用的**：其它使用该工具的独立页面如果有同样「带底部固定条 + 输入框」的结构，也应调一次 `refreshInsets`。

## 6. 下一步

- 把预算「已用」接到报表/统计同一口径并做入口整合（计划第二阶段的「预算与统计采用相同数据口径」收口）。
- 周期账单 + 待确认幂等（计划给出的验收：重复确认不重复记账）。
- 存钱目标与邀请。
- 月报与分类模板预填。

## 7. 单笔账单显式归入稳定分类（2026-10-26 接续）

- 入口：账单列表 → 点开单笔 →「修改」→ 分类 Spinner。默认项是「保持当前分类」或「保持历史分类（不计入分类预算）」，用户须明确选中一个可写集合里的分类后才会归类。
- 选择列表按账单的收支方向和私人 / 共享范围读取；网络失败、只读集合和已归档分类不会成为新选择。请求期间账号或服务器切换时拒绝提交该次分类变更，重新打开账单后再选。
- 只归类时发局部 PUT：只包含 `categoryId`。金额、归属、备注、照片/小票和小钱包关联不在请求里；服务端仍在事务内锁账单并核对调用者、当前关系、分类方向、集合范围及 active 状态。
- 编辑金额等字段时若同时选了稳定分类，会在同一编辑请求中携带该 `categoryId`；其它选填字段仍由服务端只更新实际提交的字段。未选分类时不会写 `categoryId`，历史字符串账单保持旧的预算口径。
- 待在线验收步骤：在一笔 `categoryId = null` 的历史账单详情里选择有效分类并确认，刷新账单后显示新分类；类别统计只归入该 ID。保存请求不包含归属、图片、小钱包字段。选择默认保留项不会触发任何批量回填；无效/归档/跨范围 ID 由服务端拒绝。
- 服务端单测：`node --test server/test/bills.category-assignment.unit.test.js`；Android 回归包含显式选项与 category-only 请求体。设备/在线服务端结果以主线程的统一验证记录为准。
