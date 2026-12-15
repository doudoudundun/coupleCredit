# App 接续第二轮 · 2026-10-26

范围：`<PROJECT_ROOT>`；沿用 `connection` 工作树，保留已有修改。本轮没有提交、推送或部署。

## 已实现

### 食物识别草稿

- 确认页在 Activity 重建后恢复项目、原始缩放基准、手填标志、候选、照片 URL、餐别、备注和日期。状态只含轻量文本，原图字节与 Base64 不进入 Bundle。
- 草稿绑定用户 ID 与 API 地址。身份不匹配时拒绝恢复；同时防止 Android 自动视图恢复重新填入旧备注。
- 识别中断不会自动重新请求；文字由用户重试，图片需重新选择。已发出保存、结果未知时锁住重试并提示核对历史。
- 手填热量可以再次更正。只改克数时沿用原基准，明确改热量时才重设基准。

### 液态底栏无障碍

- 提供四个槽位与中央按钮的虚拟节点、标签、选中状态、触控范围和操作。
- 点击槽位、空槽和中央按钮复用现有业务回调；长按中央按钮进入编辑，编辑态可通过无障碍动作向左/右移动、移出常用栏。
- 保留既有 52dp / 42dp 核尺寸与 SRC_OVER 材质。设备回归中发现并修正了触控范围的 dp 换算错误。

### 单笔账单显式归类

- 现有分类账单列表 → 单笔详情 → 修改，显示分类选择器。默认保留历史字符串分类，只有用户明确选择才关联稳定分类 ID。
- 按账单收支方向及个人/共享范围选择可写集合，完整加载分页；未加载完、只读、失败或循环游标时禁用选择，归档项不可新选。
- 仅归类请求只有 `{categoryId}`，不回写金额、日期时间、归属、图片/小票及小钱包关联；服务端保留原事务权限和分类范围校验。
- 取消编辑保留账单字段和原分类名称，不把“保持历史分类”的选项说明显示成分类名称。

## 验证

| 层级 | 本轮结果 | 证据范围 |
|---|---|---|
| Android debug / androidTest 构建 | 通过 | 最终代码 |
| Android JVM 单测 | 225/225 通过 | 包含草稿缩放快照、分类选项和类别专用请求体 |
| API 36.1 模拟器仪器回归 | 8/8 通过 | 前轮 3 项 + 本轮 5 项 |
| 账单服务端路由单测 | 6/6 通过 | 使用模拟事务连接，覆盖局部更新字段、权限/归档拒绝与原完整编辑 |
| git diff --check | 通过 | 跟踪文件差异 |

本轮新增设备用例：

1. 草稿重建两次，核对备注/日期/餐别和缩放基准；再次更正手填值后按新基准缩放。
2. 身份不匹配时，按 Android 实际视图恢复顺序重放，旧备注和项目仍被清除；不切换真实账号。
3. 合成“保存结果未知”状态重建后，重试入口隐藏，提示核对历史；没有发出实际保存请求。
4. 通过系统 AccessibilityNodeProvider 检查五个节点的标签、bounds、选中状态，并执行导航、空槽、进入/退出编辑、移动和移除动作。
5. 在现有账单页面打开合成账单，进入编辑查看分类选择器，取消后核对原分类名、金额、时间和备注保持。

这些是作者执行的自动化设备回归。没有完成独立使用者验收、TalkBack 实际朗读或触摸手势全流程；账单用例没有执行在线分类提交，也未验证目标数据库的分类预算随提交变化。服务端 6 项属于路由单测，不是实际 MySQL 集成验证。真实 AI 推理、生产环境和物理设备仍需单独验证。

## 本地证据与复跑

- 构建日志：`output/continue-20261026/build.txt`
- 最终仪器日志：`output/continue-20261026/instrumentation.txt`（`OK (8 tests)`）
- 本轮截图：`output/continue-20261026/screenshots/food-restored.png`、`liquid-accessibility.png`、`bill-category-edit.png`。
- 仪器源码：`app/src/androidTest/java/com/example/couplecredit/ContinuationAcceptanceTest.java`。
- 最终 debug APK SHA-256：`c05163b471fad7d423f010fc5d56f8d5fb52e9c48bab2acb9c996485f2093456`。

```sh
# 仓库根目录
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest --offline
# 安装 debug 与 androidTest 两个 APK 后
<ANDROID_SDK>/platform-tools/adb -s emulator-5554 shell am instrument -w -r -e class com.example.couplecredit.ResumeAcceptanceTest,com.example.couplecredit.ContinuationAcceptanceTest com.example.couplecredit.test/androidx.test.runner.AndroidJUnitRunner
node --test server/test/bills.category-assignment.unit.test.js
```

财务下一阶段仍有预算/统计口径与入口整合、周期账单与待确认幂等、存钱目标与邀请、月报等工作；不把本轮单笔归类记为整个财务阶段完成。
