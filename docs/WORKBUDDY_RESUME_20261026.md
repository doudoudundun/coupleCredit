# WorkBuddy 接续记录 · 2026-10-26

## 范围与来源

本轮通过 WorkBuddy Switch 的关联会话和 WorkBuddy 原对话读取今天的四个待接续上下文。用户随后限定：只负责 `<PROJECT_ROOT>`。

| 原对话标题 | 中断点 | 本轮处理 |
|---|---|---|
| 查看食物AI识别规范文档 | 用户要求“继续往后推进，只管app端”，停在补手填热量 | 完成本目录 Android 食物确认流程 |
| 深挖液态底部导航栏实现 | 用户反馈按钮太大、描边奇怪，要求细看混色模式 | 核对现有缩小尺寸，修正描边参数与证据说明，设备绘制回归 |
| 恢复会话上下文 | M-3 迁移台账已有初稿，停在真实 MySQL 验证前 | 只接续本目录 `server/` 迁移台账 |
| 审查自我审核验收文档 | 小程序审核修正与验收项 | 属于 `coupleCredit-mp`，本轮不修改 |

本轮复用 `connection` 工作树，保留已有改动，没有提交或推送。三个边界独立的工作包交给三个 Luna 工作者并行处理，主线程统一构建与设备回归。

## 本轮成果

### 食物 AI

- 缺失热量项可以手填当前这份食物的热量，允许明确的 `0 kcal`；校验热量上限和克数，并在保存请求开始前拒绝无效草稿。
- 改份量和预览始终基于 `baseKcal/baseGrams`，反复从 100g 改为 200g、再改为 150g 不累积误差。
- 改份量后清除过时的 count/unit 换算标记；只手填热量时清空没有依据的宏量数据，并隐藏全未知的宏量汇总。
- 补充模型测试，修订食物 AI spec。服务端食物识别、模型推理、小程序端与部署没有在本轮扩展。

### 液态导航

- 本轮开始时圆核已经缩为 52dp，编辑态 42dp；没有把该既有变化重复计作新实现。
- 常态日间描边峰值使用 `0.20 / 0.70 / 0.05`，明确采用 `SRC_OVER`；文档同步当前真实尺寸、阴影和描边。
- 原厂存在平台和渲染分支，不能把 0.20 当成所有设备恒定参数。当前原 APK 缺失，现存反编译目录不足以重新绑定原包 SHA；边界已写入逆向文档。

### 迁移台账

- 迁移台账含仓库缺失版本时，不再报告 up-to-date。
- 数据库读取失败或迁移清单加载失败返回 503；不缓存缺表/错误状态，首次 baseline 后立即可见。
- CLI 拒绝空 schema 的 baseline，并在漂移或缺失历史时拒绝 baseline/apply。
- 添加 `server/scripts/db/README.md` 和可复跑的 `verify-isolated.cjs`。验证器自建独立临时 MySQL 实例，不读取 `.env`，结束时清理自己的实例和目录。

## 本轮验证与边界

| 验证 | 结果 | 范围 |
|---|---|---|
| Android debug APK 与 androidTest APK 构建 | 通过 | 最终生产代码 |
| JVM 单测 | 219/219 通过 | 仓库现有 Android 单测 |
| API 36.1 模拟器仪器回归 | 3/3 通过 | 未知热量保存拦截、取消、明确 0、非法值、基准换算；底栏三态绘制 |
| schema-migrations 单测 | 14/14 通过 | 计划、路由与失败处理 |
| 独立临时 MySQL 集成 | 通过 | 空库保护、dry-run、apply/status、漂移/缺失历史拒绝、baseline 不执行业务 SQL |
| git diff --check | 通过 | 跟踪文件差异 |

仪器回归使用合成食物草稿，不发出正向保存请求，不证明真实 AI 推理或从识别到后端落库的全流程。底栏三态由测试容器调用公开接口得到，不是独立使用者 GUI 验收，也不证明长按/拖动/持久化全流程。

旧 Espresso 3.5.1 在 API 36.1 上因 InputManager 反射失效，测试依赖已更新为 Espresso 3.7.0 / androidx.test.ext:junit 1.3.0。Gradle 原代理 127.0.0.1:7890 不可用，依赖下载使用本次命令参数覆盖，未修改代理配置。AGP connected 测试额外宿主依赖未缓存，最终使用安装后的 AndroidJUnitRunner 直接运行，不能把 `connectedDebugAndroidTest` 描述为通过。

## 本地证据与复跑

- 构建日志：`output/resume-20261026/build.txt`
- 仪器运行日志：`output/resume-20261026/instrumentation.txt`（`OK (3 tests)`）
- 截图：`output/resume-20261026/screenshots/`，包括 `food-manual-dialog.png`、`food-manual-confirm.png`、`liquid-rest.png`、`liquid-edit.png`、`liquid-expanded.png`。
- 实际 MainActivity 启动画面：`output/resume-20261026/main-after/screen.png`。
- 仪器回归源码：`app/src/androidTest/java/com/example/couplecredit/ResumeAcceptanceTest.java`。
- 最终 debug APK SHA-256：`4825a1a56ad6aa5c183364569653881fdc42cf8bc79162de9ae8e3f1c3c3f691`。

```sh
# 仓库根目录；依赖缓存齐全后可离线构建
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest --offline
# 安装上述两个 APK 后，在 emulator-5554 上直接运行测试
<ANDROID_SDK>/platform-tools/adb -s emulator-5554 shell am instrument -w -r -e class com.example.couplecredit.ResumeAcceptanceTest com.example.couplecredit.test/androidx.test.runner.AndroidJUnitRunner
# server/ 目录
node --test ./test/schema-migrations.test.js
node scripts/db/verify-isolated.cjs
```

生产库 baseline、VPS 发布、真实 AI/语音识别、物理设备与独立视觉验收仍未执行。迁移 SQL 的历史兼容性与生产 schema 一致性需要目标环境证据，不能从临时测试库推断。

## 第二轮接续

后续已补食物草稿重建/手填更正、底栏无障碍操作及单笔账单显式归类。最新实现、225 项单测和 8 项设备回归的具体范围见 `docs/APP_CONTINUATION_20261026.md`；上文为第一轮历史证据。
