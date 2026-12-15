# 食物像素抠图与箭头标注设计 · 2026-10-26

状态：实现与主线程本地自动验收完成。最终 Android 仪器 5/5、JVM 237/237、Node 36/36、Python 7/7 通过；最终结果与边界见 [验收报告](<PROJECT_ROOT>/docs/FOOD_VISUAL_ANNOTATION_ACCEPTANCE_20261026.md)。主线程证据在 `output/food-visual-review-20261026/`；真实新 VLM、缓存框重放与注入 fixture 的性质分别记录，不混为同一证据。

## 目标与边界

在现有 `analyze → 确认草稿 → record` 链路上增加：每种食物的定位、真实像素 alpha 抠图/轮廓、指向食物的「中文名 + kcal」箭头标签，以及点击、编辑、删除和重建联动。抠图只解决视觉对应，不从图片推断重量；热量仍沿用营养库/用户确认值。

不上传照片到新增第三方服务。定位使用现有本机 Ollama `qwen3-vl-food:8b`，分割在本机独立 Python 进程中运行 EfficientSAM-Ti ONNX。生产部署、数据库迁移和 nosh 私有服务均不在本轮范围。

## 算法

1. **统一图像坐标**：`sharp.rotate()` 先应用 EXIF，再长边 1024 等比缩放并保存 JPEG。VLM 和分割worker读取同一文件。VLM 输出 `[x0,y0,x1,y1]`（0–1000）后立刻转换为 `[0,1]`；Android 轮廓、锚点也统一使用已转正图的 `[0,1]`，不再各自猜 EXIF 或缩放比例。几何只接受有限数值，不把 null、布尔或字符串数字强制转成坐标。
2. **定位**：图片识别 prompt 要求每个合并后的食物项给一个包围框；文字识别不要求、也不伪造框。非法、过小或交叉框不进入分割，状态为 `unavailable/rejected`，保留普通识别结果。
3. **像素分割**：每张图只执行一次 EfficientSAM-Ti encoder，每个食物框分别执行 decoder；使用模型 IoU 预测选最佳候选。输出逐像素 mask，而不是矩形或椭圆。
4. **清理与质量门槛**：mask 做 3×3 开闭运算和小孔填充；保留与提示框有关的有效连通域。拒绝空 mask、极端覆盖、逃离提示框等结果。除完全相同提示框外，还对所有真实清理后 mask 两两计算交集/较小 mask 面积；覆盖率 ≥0.75 的不同食物全部以 `AMBIGUOUS_MASK_OVERLAP` 拒绝，不把近似重复或包含区域冒充独立抠图。`cv2.findContours` 提取实际边界，距离变换峰值提供 mask 内锚点。
5. **派生图**：每个无歧义成功项保存与 1024 原图同尺寸的 RGBA PNG，mask 外 alpha=0，边缘轻度羽化；alpha=0 的 RGB 同时清零，alpha>0 保持原图 RGB。只返回受控 `/uploads/mealv_<batch>_<item>.png`；记录校验不接受外站 URL、data URI、query 或 `..`。
6. **标签布局**：原图降低亮度后叠加 alpha 抠图与彩色轮廓。图片下方最多同时显示 4 个标签，当前选中项优先。高度、基线由生产 `Paint.FontMetrics` 与 scaledDensity 计算；完整热量行通过同一 `calorieText` 与 Paint 测宽，两列放不下时自动切为单列。名称可省略，热量不省略。fontScale=2、360dp、四项卡片的真实字形边界与完整热量已复测通过。箭头指向 mask 内锚点；未知热量写「热量待补」，合法 0 仍写「0 kcal」。
7. **纠错**：点标签或食物区域按稳定 `itemId` 聚焦列表；编辑名称、份量、热量后立即重绘。用户可选择一项后点图设置/调整人工锚点；没有定位时默认不画箭头，人工定位状态明确为 `manual`，不伪装成模型 mask。确认页 listener 存在时无障碍提示编辑；历史只读场景提示选中，与实际行为一致。

## 稳定关联与恢复

- 服务端分析时为每项生成随机 `itemId`，与数组下标无关；手动新增项在 Android 生成随机 ID。
- `itemId`、`visual`（box、anchor、contours、cutoutUrl、图像尺寸、状态）进入轻量草稿快照，图片字节不进入 Bundle。
- 重命名保留视觉区域；改份量/热量只改标签；删除同步移除；换食物清空旧视觉，避免把旧食物轮廓贴给新食物；重排后点击仍按 ID 查找。
- `record` 白名单保存 itemId/visual 到现有 `meal_records.items` JSON；history/today 已返回 items，无需数据库迁移。Android `MealRecordItem` 显式保留这两个字段，记录详情复用 `FoodAnnotationView`，fit 加载真实原图及逐项 RGBA，不再 centerCrop 后叠加错位几何。旧记录/部分缺定位只显示可用原图、文字和诚实降级说明。
- 清理脚本同时识别原图和 `mealv_*.png`，解析记录 items 中的受控派生 URL。引用查询或 JSON 解析失败时整体中止；TTL、默认预演和限量规则保持不变。

## 故障与资源边界

- 普通识别成功而视觉失败时，响应仍 `degraded:false`，另给 `visual.status=partial|unavailable` 和原因；原图、列表与保存继续可用。畸形 worker payload 同样只降级视觉。
- 两次 VLM、定位补试、营养草稿处理和分割共享 105 秒绝对期限，低于 Android 120 秒 read timeout。每次 VLM 自身最多 60 秒；定位补试前预留 10 秒给分割，补试超时/跳过时保留首次识别，只有视觉降级。
- Node 只 `spawn` 独立 Python 进程，不执行 CPU 分割；并发 1、队列最多 2、超时 kill、stdout 上限。分割 `totalTimeoutMs` 从提交时计时，排队与执行共享同一 deadline；过期排队任务直接失败，运行任务 kill，错误为 `VISUAL_DEADLINE_EXCEEDED`。
- 每项最多 12 个，轮廓数量/点数和 URL 长度均有上限；decoder 复用本图 embedding，避免每项重复 encoder。

## 模型、依赖与许可

- 定位：本机已有 Ollama `qwen3-vl-food:8b`（Qwen3-VL 8B Q4_K_M），仅 loopback。
- 分割：EfficientSAM-Ti 官方 ONNX，`yunyangx/EfficientSAM` revision `1cf49585c39567bfc49e991ab8eb31f491ad4877`，Apache-2.0。权重留在 `server/.food-visual/models/`，不进入 git。
- Python：项目内 `server/.food-visual/venv`，Python 3.12；`onnxruntime 1.24.2`、`opencv-python-headless 4.11.0.86`、`numpy`、`Pillow`、`samexporter 0.5.0`（只使用其 ONNX runtime，--no-deps 安装以排除 torch 导出依赖）。
- 样例：Wikimedia Commons 三张真实餐食照片，作者、许可和原始页面见 `output/food-visual-20261026/samples/sources.json`。

## 验证计划与本轮结果

- Node：VLM box 归一化、严格几何、visual 白名单、record 恢复、清理引用保护、畸形 payload、定位/分割总预算。主线程 `root-server-regression.js` 未改，7/7；相关 Node 36/36。
- Python：真实 mask/alpha、透明区 RGB、前景与羽化保真、近似/包含歧义、质量拒绝、EXIF 一致性；7/7。缓存框真实 ONNX 重放：早餐 5 项 ready；鸡肉/米饭 2 项 ready，芦笋/西兰花/胡萝卜 3 项因真实 mask 重叠被拒绝。证据明确 `vlmInvoked:false`，不冒称新 VLM。
- Android JVM：保留布局、稳定关联测试并新增 history Gson 字段回归；fontScale=2 由主线程现有 `RootFoodVisualAcceptanceTest` 的真实 Canvas/Paint 检查覆盖。本轮按约定未运行 Gradle。
- 设备：作者测试同时保存原始 `custom_base_url` 的 key 存在性/字符串并同步恢复；`scripts/run-food-visual-acceptance.sh` 在宿主 EXIT/finally 中精确恢复测试前 `api_config.xml`，不接触身份偏好。主线程已有清除 8765 的读回证据，本轮未操作 adb；最终 Android 构建和独立 UI 验收由主线程执行。

## 进度日志

- [x] 完整阅读交接、现有识别规范、接续文档和 FoodAi/服务端/清理实现；确认脏工作树，未清理或回退。
- [x] 本机 Ollama 与 EfficientSAM-Ti 运行时已在前一轮加载；模型来源和权重 SHA 保持前序记录。
- [x] 首轮真实 VLM + ONNX 早餐/航空餐及 multipart/API 证据由主线程独立复核；本轮修复不推翻其证据性质。
- [x] 本轮完成畸形返回、严格数值、105 秒总预算、队列 deadline、真实 mask 重叠/包含拒绝、透明 RGB、字体度量和历史恢复修复。
- [x] 本轮早餐与鸡肉缓存框真实 ONNX 重放、结构/像素/体积检查及本地标注图查看完成；详见 `output/food-visual-fixes-20261026/progress.log`。
- [x] 主线程最终 Android 构建、fontScale=2 实际控件测试、保存记录 fixture 的历史详情、真实 Android 图片网络识别与五项独立仪器验收通过，0 跳过；测试配置原样恢复，自建服务已关闭。
