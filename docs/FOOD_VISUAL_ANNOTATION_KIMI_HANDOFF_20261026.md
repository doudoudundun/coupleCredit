# Kimi Code：食物抠图与箭头热量标注任务

最终状态：Kimi 已完成实现及修复，主线程本地自动验收通过。最终证据和限制见 [验收报告](<PROJECT_ROOT>/docs/FOOD_VISUAL_ANNOTATION_ACCEPTANCE_20261026.md)。以下保留完整前情、原始要求与过程中的审查记录，其中待修复描述属于当时快照。

## 用户明确要求

用户要实际功能：把照片里的食物抠出来，在图上对每种食物标注，用箭头指向对应食物并显示名称及热量。用户理解抠图不解决重量估算；本次重点是视觉效果与交互。用户要求设计算法并实现，随后指定交给 Kimi Code 处理，由主线程验收；必须带上前情提要。

## 工作范围与保护

- 工作目录仅 `<PROJECT_ROOT>`。可以只读参考 `/Volumes/LQY/code/nosh/ANALYSIS.md`，不要修改 nosh、小程序、其他仓库或系统全局配置。
- 当前分支 `connection`，相对 origin ahead 2，存在大量已完成但未提交/未跟踪成果，不能清理、回退、覆盖。你不是独自在代码库工作；先核对状态，再增量实现。不要 commit/push/部署/VPS/操作生产库。
- 本轮由你主导实现。若确需分工可使用你的内部资源，但不要另派 Codex 代替你作为主实现者；任何分工都应报告。
- 图片、音频、模型权重、掩膜、测试截图均留本地，用路径索引，不把媒体 Base64 写进报告/聊天。不要把食物照片上传到 Kimi 或其他新增第三方视觉服务。现有本机 Ollama 可用于实际视觉识别。新增推理服务仅监听 loopback，不扩大公网访问。
- 可在项目内创建隔离环境，按需使用官方仓库或可信包源的依赖/模型；记录来源、版本、权重路径与大小。不要把模型二进制提交进仓库，不改系统 Python 环境。

## 前情：nosh 逆向

参考 `/Volumes/LQY/code/nosh/ANALYSIS.md` §5.5，195–218 行：

- 报告分析 nosh 1.3.0，性质是静态逆向，未运行 App。
- 客户端上传整图；识别响应含 `imageUrl`（原图）、`imageCropUrl`、尺寸和 `isCropImage`，客户端展示服务端生成的裁图。
- APK 中虽然包含 `passerseg/mainobjectseg` 的生成客户端，但引用追踪未发现 nosh 业务调用，属于随 SDK 打包能力。不要声称可以直接搬用其私有服务或其模型。
- 静态报告不能证明服务器具体模型、透明 alpha 或逐食物实例分割质量。本项目需要自己实现和验证真实像素分割。

## 前情：本项目已有基础

先读 `docs/FOOD_AI_RECOGNITION_SPEC_20261026.md`、`docs/APP_CONTINUATION_20261026.md` 和相关源码，不要照抄旧状态文字作为当前证据。

- Android Java/XML；`FoodAiActivity` 三段流程：入口 → 识别中 → 确认页。`FoodVisionModels` 管理项目、缩放基准、手填标志与重建快照；`FoodAiItemAdapter` 展示列表。
- `FoodVisionApiClient` 使用现有 JWT、会话上下文隔离、multipart 上传。不要另造绕开鉴权/会话隔离的网络通道。
- 服务端 `server/src/routes/calorie.js` 的 analyze/record 两阶段，`server/src/services/foodVisionService.js` 调 OpenAI 兼容视觉接口。目前只返回食物名称、份数、克数/营养估计，尚无位置与掩膜。
- analyze 在成功后留存长边 1024 的 JPEG，返回相对 `imageUrl`；`meal_records` 有 `image_url` 和 items JSON。保存时热量由 items 重算，不信客户端 totals。
- 当前确认页只有 56dp 缩略图，需改成能容纳抠图/轮廓/箭头标签的清晰图片区，兼顾列表和小屏可滚动布局。
- 现有 `removeBgWorker.js` 是资产模块按颜色/k-means/flood-fill 抠背景，不能把它冒充复杂餐盘的语义分割。可借鉴线程池隔离，不破坏资产功能。
- 最新已完成：手填缺失热量（明确 0 合法）、反复份量缩放不累积误差、手填值可更正；Activity 重建保留轻量草稿及基准，不保存图片字节；用户/服务器改变后拒绝恢复；保存结果未知时禁止自动重发；未知宏量不展示为 0g。
- 同目录还有底栏无障碍、财务分类和迁移台账等并行成果，尽量不要动不相关模块。

## 已知本机环境（请复核）

- `http://127.0.0.1:11434/api/tags` 当前可达，有 `qwen3-vl-food:8b`（Qwen3-VL 8B Q4_K_M）。不要打印 .env/密钥。
- 系统 `python3` 是 3.15.1，没有 torch/cv2/Pillow/numpy/sam2/onnxruntime；不要假定已有 Python 推理栈。需自行选择兼容的隔离运行时与算法。
- Android 模拟器最近为 `emulator-5554`，SDK `<ANDROID_SDK>`；复用现有实例，不能清 App 数据。
- Gradle 代理指向已不可用的 127.0.0.1:7890；缓存完整可 --offline，确需下载用命令参数 `-Dhttp.proxyHost= -Dhttps.proxyHost=`，不要改全局代理。
- 上轮最终构建通过，JVM 225/225，作者执行仪器回归 8/8。日志 `output/continue-20261026/`。这不是本次新功能的验收证据，也不是独立 GUI/实机验收。

## 必须实现的功能和算法

1. **定位与像素分割**：为每个识别食物取得可信位置提示，再生成实际像素 mask/透明抠图或轮廓。设计并解释定位来源、归一化坐标、EXIF/缩放一致性、掩膜清理与质量拒绝条件。可用本地模型或经过验证的分割算法；不能用矩形裁剪/硬编码椭圆代替真实抠图。不要只做模型接口占位。
2. **食物与图的稳定关联**：每项有稳定标识，与位置/轮廓/抠图对应。列表删项、换食物、重命名、重排、改份量和重建后不能串到另一种食物。没有定位的项不得伪造箭头；允许用户点选/调整位置作为纠错。
3. **真实视觉呈现**：确认页展示原图与食物提取效果/轮廓，箭头精确指向对应区域，标签含中文名和 kcal；未知热量显示待补，不写成 0。标签避让，不出界，限制多食物时拥挤；不能只在照片下列文本。
4. **交互联动**：点击区域或标签聚焦对应列表/编辑入口，修改名称/份量/热量后标注即时更新，删项同步移除。兼容无障碍和小屏；不破坏已有食物保存和语音/文字入口。
5. **保存与恢复**：需要的几何/派生图信息在草稿重建及记录读取时可恢复，尽量复用现有 items JSON；若需要数据库迁移，只新增文件和说明，不跑生产。派生媒体只接受受控本地路径/URL，不能引入任意路径或 SSRF。清理任务应识别本次派生文件并保护被记录引用的文件，避免资源无界增长。
6. **故障处理**：单项分割失败、位置不可信、模型不可用/超时仍可用原图和列表记录；不能把普通识别失败与可选视觉效果失败混为一谈。应显示真实降级状态。CPU/内存/并发有边界，不能阻塞 Node 主线程。

## 交付与验证要求

- 先完成一份简洁算法设计，再实现端到端可运行代码；持续写本地进度日志，便于主线程跟进。可用 `docs/FOOD_VISUAL_ANNOTATION_DESIGN_20261026.md` 和 `output/food-visual-20261026/`。
- 用真实餐食照片验证（含多食物/相近背景/餐具），可以使用仓库已有合适本地样本；如使用公开样例记录合法来源。敏感照片不得上传新增第三方服务。不要仅靠几何合成图片证明分割质量。
- 保留原图、每项透明输出/轮廓、带箭头标签的最终截图、算法耗时和失败样例路径；区分真实视觉模型结果与注入 fixture。
- 添加有价值的契约/坐标/标签布局/关联稳定性测试，并运行合理的 Node 和 Android 检查。用模拟器验收中文标签、编辑联动、删除、旋转恢复和降级。不要把静态测试当成视觉验收。
- 尽可能运行本地完整链路（不要生产库）：真实图片 → 定位/分割 → Android 实际效果。若外部依赖阻塞，先尝试合理替代方案，报告具体证据，不得只交 TODO。
- 结束时按原生 Relay 包装器的要求返回一个 JSON 对象：`{"status":"completed或failed","summary":"简短结果","details":{...}}`，details 中包含算法选择、实现文件、复跑命令、依赖/模型来源、真实样例与截图路径、测试结果、限制和未完成项。本机 Kimi 包装器会解析该 JSON 并调用绑定的 `submit_result`；CLI 内找不到该工具时不要为此卡住，也不要用无结果的普通退出代替规定 JSON。
- 主线程会独立审查和复跑验收。你的报告应据实陈述，不提前标记为用户最终验收通过。

## 主线程中途审查记录（实现尚未完成，待最终复核）

- 分派 job ID：`003da4b4-7e1b-4c5a-ba91-fdf3d172bb1e`，实际 Kimi 模型 `kimi-code/k3.1-pro`。
- 已通过独立合成几何检查：环形/凹形/多连通域的锚点落在 mask 内，非法框与整图 mask 被拒绝。记录 `output/food-visual-review-20261026/geometry-review.json`，只证明几何逻辑，不证明真实照片质量。
- 当前 `foodVisualDraft.applyFoodVisual` 在分割返回 `{items:[]}`、`{visual:null,items:[]}` 或 `items:[null]` 时抛 TypeError。复现记录 `output/food-visual-review-20261026/fallback-review.json`。视觉效果是可选增强，这些情况应保留识别草稿并真实降级，需要修复并增加回归。
- 请核对分割队列的整体期限：当前 45s 超时只覆盖子进程执行，队列 2 个任务未计等待期限；叠加 VLM 最坏耗时可能超出现有 Android 120s read timeout。需有包含排队时间的整体预算或快速回退，不应使普通识别卡在可选分割上。
- 独立真实输出检查脚本已备在 `output/food-visual-review-20261026/review_visual_outputs.py`：检查 alpha、前景像素来源、坐标与锚点；语义质量仍需结合真实图像判断。
- 首组真实 `chicken-rice/result.json` 的芦笋/西兰花/胡萝卜三个不同 itemId 实际输出完全相同的 PNG、轮廓和锚点（SHA `1ff8fd621049211d97b184ffa2f0c39ea8caace6c784d45fb144874db023a6e4`）；最终图中多个箭头指向同一蔬菜块。需要针对重复/高度重叠掩膜处理歧义：提高独立定位/负点分割，或明确混合食物共享区域/分组并汇总标签，或拒绝不可信的独立标注。不能把相同区域当成几种不同食物都已准确独立分割。
- 首组派生 PNG 每项约 1.4MB，而同图 JPEG 约 195KB。`save_cutout` 目前把整幅照片 RGB 原样写入，包括 alpha=0 的背景，因此透明区仍携带整张背景，既浪费传输也保留不必要的隐藏像素。请将完全透明区 RGB 清零，保留有效前景与羽化边缘颜色；同尺寸坐标无需改变。验证完全透明区没有原图内容，并记录修正前后体积。
- `FoodAnnotationView.drawLabel` 当前名称/热量采用 scaledDensity，但标签固定 48dp、基线固定 19/38dp；请用 fontScale=2 的配置验证是否文字重叠/越界，按字体度量调整标签高度和基线，不要通过忽略系统字体大小来回避。
- 定位是当前核心质量缺口：作者的早餐和航空餐样例所有 box 都是 null；主线程独立重放早餐也得到 5 项全部无 box，原始助手 JSON 完全没输出该字段（不是解析器缩放问题）。证据 `output/food-visual-review-20261026/breakfast-grounding-review.json`。当前 IMAGE prompt 沿用不含 box 的旧 JSON 示例，仅追加文字要求，模型仍按旧模式回答。请用明确包含必需定位字段的图片专用 schema/结构化输出，或独立的定位补充步骤，真实复测两组，不能只靠人工定位把自动能力标成完成。
- 重复区域拒绝不能只比较提示框完全相等：主线程基于真实鸡肉米饭照片，将同一蔬菜框的 x0 只偏移 0.0015，两个不同食物仍都 ready，生成 mask IoU=0.9995256。证据 `output/food-visual-review-20261026/perturbed-prompts/review.json`（明确是受控框提示+真实 ONNX，不冒称 VLM端到端）。需要按实际 mask 重叠处理歧义，而非仅 `tuple(box)` 去重。
- 11:08 UTC 主线程对当前新增定位补试的独立实跑：`breakfast-with-retry/result.json` 的 5 项均生成 mask，耗时 VLM 33.6s / 分割 2.37s；结构和像素来源检查通过，图像语义已检查。补试解决了这张样例的缺框问题，但也让最坏预算变为两次 VLM 各 60s 加分割/队列时间，必须一并限制总期限，不能超过 Android 120s 请求预算。
- 独立服务端审查复现：`normalizeVisual` 接受 `anchor:{x:null,y:false}` 并变为 (0,0)，建议 normalized 几何只接受有限 number，拒绝 null/boolean/空字符串，避免缺失定位变成假箭头。
- 主线程独立仪器测试由单独文件 `RootFoodVisualAcceptanceTest.java` 负责；请保留它，不需覆盖。测试 fixture 明确与真实 VLM/ONNX 端到端证据区分。
- 记录恢复尚未落到客户端：`AuthApiModels.MealRecordItem` 没有 itemId/visual，Gson 会丢掉服务端保存的几何；`CalorieActivity.showRecordDetail` 也只渲染 centerCrop 原图。请补齐历史记录模型字段并在记录详情复用标注控件（原图坐标需 fit，不可 centerCrop 后叠错），让用户保存后仍能看到对应名称/kcal箭头。未知/旧记录保持原图和文字可读。需要实际界面/仪器验收，不能只以服务端 JSON 尚存说明客户端恢复完成。
- 独立真实 multipart/API 测试已通过（内存营养/记录 DB，真实 Sharp/VLM/ONNX，所有媒体 HTTP200，record 保留视觉）：`output/food-visual-review-20261026/api-review.json`。但其真实 chicken-rice 输出出现“芦笋”大 mask 几乎完整包含西兰花与胡萝卜各自 mask，较小 mask 覆盖率分别 99.78% / 99.97%，IoU 仅 0.086 / 0.070。证据 `api-overlap-review.json` 与 `api-response.json`。因此实际 mask 歧义门槛还要检查交集/较小mask面积（包含关系），仅相等或高IoU仍会漏。可以把大混合区明确分组，或拒绝歧义项；不能同时当成独立准确的提取结果。
- 作者仪器测试 `FoodVisualAcceptanceTest` 的配置恢复需核对：@Before 只保存 resolved base URL，@After 只 putString，没保留原始 key 是否存在；且首轮 process crashed 时 @After 可能没执行，下一轮会把8765当作原值。请保证模拟器最终配置回到测试前值，保留/恢复原始 api_config 自定义 URL（存在性与字符串），不要覆盖真实身份/其他偏好。后续运行先备份此非敏感单项并由宿主 finally 恢复，不能只依赖会随进程崩溃跳过的 JUnit @After；说明原始值恢复证据。主线程独立 Root 测试无需改 API 配置。
- 独立确定性服务端回归已备好：`node output/food-visual-review-20261026/root-server-regression.js`。旧实现 0/7 通过；包括3种畸形返回、3种非数值几何，以及3并发任务180ms总预算实际550ms的队列反例。证据含源文件SHA，脚本模拟worker会自行清理；修复后请复跑，不改弱主线程断言，若新API引入不同预算参数先说明语义再适配调用。
- 首轮已由主线程取消（非验收通过），修复 job 为 `a854a8e4-4fe1-4e59-8c55-34fb2a51bbf5`。修复轮禁止 Gradle/adb，主线程负责最终设备验收，避免并发。独立 root 仪器首跑证实 fontScale2 的实际字形超出卡片上边界；另外两项由独立测试作者核对帧/弹窗时序，不作为业务结论。
- 配置恢复由宿主完成：首轮后读到 `api_config.custom_base_url=http://10.0.2.2:8765`。因首轮没有持久化测试前原始值，无法证明或找回原自定义值；主线程已只移除这一个测试 key、恢复项目默认服务器，未动其他偏好或账号，读回比对通过。证据 `output/food-visual-review-20261026/api-config-recovery.json`、`api-config-verified.xml`。后续测试必须在测试前由宿主备份原始单项/存在性并在finally恢复；修复轮只改测试保障逻辑，不再操作设备。
- 大字体验收还需多项窄标签场景，不能只让单项全宽卡通过：fontScale2、360dp宽、4项时，热量数字与kcal单位应保持完整（含manual 20000 kcal/合法0/未知热量）。名称可以省略，但不能把热量裁成“人工 · 20…”。可自适应单列或换行，按真实字体度量布局；主线程RecordingCanvas测试会读实际绘制文字与实际label bounds，不硬编码列数/高度。
- 11:58 UTC 对已写入新前端的静态复查：动态高度/基线已加入，但 FoodAnnotationLayout 仍固定两列，FoodAnnotationView 仍对“人工 · 20000 kcal”做 ellipsize，窄卡大字体的水平热量截断尚未解决。建议用真实 Paint 测量当前可见项完整热量行所需最小宽度，在两列无法放下时切为单列（保留既有layout重载供旧调用），或实现同样完整可读的换行；不要通过缩小/忽略系统字号来回避。Root四项大字体测试保留人工来源无障碍要求，但不绑定固定前缀位置。
- 主线程 Root UI attempt1 已实际跑完：5项中3项通过（真实fixture点击/编辑/删除、manual/重建、真实Android URI→压缩→multipart→VLM/ONNX→JSON解析→Glide呈现）；历史测试因Espresso选中无焦点Activity根失败，测试已限isDialog待复跑；fontScale2多项的完整热量文本断言真实失败。`output/food-visual-review-20261026/root-ui-attempt1/` 有APK SHA、日志、截图、宿主finally配置恢复比对。新业务编译已通过。
- 历史只读标注还有一处轻量无障碍语义：CalorieActivity 没有设置FoodAnnotationView listener，点击当前只会选中/高亮，但虚拟节点仍固定宣称“[双击编辑]”。应根据listener是否存在使用“编辑”或“选中”的真实动作描述，保留只读选中行为；不应新增修改历史业务记录的写入端点。
