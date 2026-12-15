# 食物抠图与箭头热量标注：独立验收

日期：2026-10-26。结论：**本地实现与自动验收通过**。Kimi Code 负责实现和修复，主线程及独立验收子任务复跑验证；未提交、推送、部署或写入真实业务数据库。

## 已实现

照片经 EXIF 转正和等比缩放后，由本机 Qwen3-VL 识别食物及位置，EfficientSAM-Ti ONNX 根据位置生成实际像素掩膜、透明 PNG 和轮廓。距离变换选取掩膜内部锚点；真实掩膜重叠或包含歧义会被拒绝，缺失定位不会伪造箭头。视觉组件失败、超时或队列繁忙时保留普通识别草稿。

Android 显示原图、提取前景、轮廓和「中文名 + kcal」箭头。点区域或标签可编辑，改名、份量、热量及删除同步更新，稳定 itemId 防止串项。未知热量与合法 0 分开显示，支持人工定位。草稿重建和历史详情保留视觉信息；历史仅选中查看，动作提示与行为一致。

最多同时显示四个标签，选中项优先，其余可从轮廓或列表切换。大字体按实际文字宽高布局，必要时改为单列，完整热量不再省略。透明 PNG 的完全透明区 RGB 清零；派生图采用受控 URL，现有清理规则保护记录引用。

算法、模型来源和部署依赖见 [设计文档](<PROJECT_ROOT>/docs/FOOD_VISUAL_ANNOTATION_DESIGN_20261026.md)。nosh 只提供静态功能线索，本项目使用自行实现的定位、分割与呈现链路。

## 独立验证

| 检查 | 结果 | 本地证据 |
| --- | --- | --- |
| Android 构建及完整 JVM 测试 | 237/237，无失败或跳过 | [构建日志](<PROJECT_ROOT>/output/food-visual-review-20261026/root-build-final.log) |
| 同一最终 APK 的 Android 仪器验收 | 5/5，无跳过；配置精确恢复 | [结果与 APK SHA](<PROJECT_ROOT>/output/food-visual-review-20261026/root-ui-final1/summary.json) |
| 服务端相关测试 | 36/36 | [Node 日志](<PROJECT_ROOT>/output/food-visual-review-20261026/root-node-final.log) |
| 畸形返回、各层严格坐标、队列总期限 | 7/7；三个 180ms 预算任务均约 183ms 结束 | [独立回归](<PROJECT_ROOT>/output/food-visual-review-20261026/root-server-regression-evidence.json) |
| Python 分割回归 | 7/7 | [Python 日志](<PROJECT_ROOT>/output/food-visual-review-20261026/root-python-final.log) |
| 真实布局类的宽度、密度、比例和项数组合 | 180 组通过 | [几何日志](<PROJECT_ROOT>/output/food-visual-review-20261026/layout-final-review.log) |

最终五项仪器覆盖：真实照片区域触摸及无障碍编辑、改名/份量/热量联动与删除；人工定位、未知热量和重建；历史详情的真实原图/透明图、ID/锚点/标签恢复；设备图片 URI → Android 压缩 → multipart → 本地 VLM/ONNX → 实际客户端解析与图片加载；fontScale=2、360dp、四项标签的完整热量与字形边界。相机和系统相册选择器没有在本轮实际操作。

历史详情使用由真实模型结果构造的记录 fixture；服务端 record 保存往返使用内存数据库验证。Android 真实网络用例没有注入 applyResult，也没有点击保存。营养查询使用内存替身，验证的是字段、计算和呈现，不代表营养准确率。

### 真实图片与后处理

公开样例的作者、来源与许可保存在 [sources.json](<PROJECT_ROOT>/output/food-visual-20261026/samples/sources.json)。

- 新 VLM 的真实 multipart/API 复跑通过：鸡肉米饭照片 5 项中 3 项生成可用掩膜，2 项因重叠被拒绝；返回媒体 HTTP 可读，record 保留 ID/视觉信息。3 张 PNG 合计 302544 字节，隐藏 RGB 为 0，独立像素来源、锚点、结构和重叠检查通过。[API 证据](<PROJECT_ROOT>/output/food-visual-review-20261026/api-final/api-review.json)。
- 真实 ONNX 加缓存 VLM 框的独立重放通过：早餐 5 项 ready；旧鸡肉框保留 2 项、拒绝 3 项包含歧义；两个近似框均被拒绝。所有 ready 前景像素与准备 JPEG 一致，透明 RGB 为 0，锚点在掩膜内。[完整检查](<PROJECT_ROOT>/output/food-visual-review-20261026/root-mask-review-summary-20261026T115408320651Z.json)。
- 相同早餐五项 PNG 总体积从 5847128 字节降至 917463 字节，约减少 84%。环形、凹形、多连通域的内部锚点与非法框/整图拒绝也复测通过。缓存框重放不冒称新 VLM 识别。
- 最终代码、APK、服务端与已验证版本的一致性，以及测试端口关闭情况见 [最终快照](<PROJECT_ROOT>/output/food-visual-review-20261026/final-subject.json)。本轮自建测试服务均已关闭，既有 Ollama 和模拟器保留。

### 本地截图

图片只通过本地路径索引，未嵌入报告。

- [真实 Android 网络识别后的确认页](<PROJECT_ROOT>/output/food-visual-review-20261026/root-ui-final1/root-ui-final1/live-android-analyze-food-visual.png)
- [历史详情恢复](<PROJECT_ROOT>/output/food-visual-review-20261026/root-ui-final1/root-ui-final1/history-detail-real-food-annotation.png)
- [真实模型 fixture 的交互确认页](<PROJECT_ROOT>/output/food-visual-review-20261026/root-ui-final1/root-ui-final1/real-local-food-annotation.png)

## 范围与限制

这是本机模型、模拟器和自动化验收，不是用户实机、人类 GUI、生产环境或大规模标注集准确率验收。热量与重量仍需用户确认；困难区域会降级，不保证每张照片都能独立提取全部食物。服务端部署需要项目内 Python 运行时和 ONNX 权重，模型二进制未进入版本控制；本轮无需数据库迁移。

首轮作者测试前的模拟器服务器配置没有备份，无法确认或找回原自定义值。主线程已只清除 8765 测试地址并恢复项目默认服务器，未清除应用数据或更改账号。之后每轮测试均由宿主 finally 备份、原样恢复并读回比对，最终一轮恢复通过。[首轮恢复限制](<PROJECT_ROOT>/output/food-visual-review-20261026/api-config-recovery.json)；[最终精确恢复证据](<PROJECT_ROOT>/output/food-visual-review-20261026/root-ui-final1/config-restoration.json)。

Kimi 集中修复任务 `a854a8e4-4fe1-4e59-8c55-34fb2a51bbf5` 与最后修复任务 `d66e5587-34ad-4261-9c78-d10e9b48464f` 均取得 completed 结构化回执；最终通过结论来自上述主线程复跑。早期失败、测试时序修正及任务过程保存在 [工作记录](<PROJECT_ROOT>/output/food-visual-review-20261026/acceptance-working-notes.md)。
