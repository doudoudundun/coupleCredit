# Android 共同小记与回忆册 · 实施计划

状态：待实施；当前只完成现状盘点、Spec 与本计划
产品与技术契约：`docs/DIARY_AND_ALBUM_ANDROID_SPEC_20261027.md`
工作方式：沿用当前 `connection` 工作树，保留已有修改；本计划本身不授权提交、推送、部署或连接真实业务库。

## 0. 目标与交付顺序

目标不是把现有空壳 Activity 填几个按钮，而是交付两条可真实使用、可复核的链路：

1. **小记链路**：双方真实数据可读 → 私有图片可看 → 发布/编辑可靠 → 评论互动完整 → 删除恢复及关系生命周期安全。
2. **回忆册链路**：当前月份数据完整收集 → 册页可读 → 快照一致 → 分段长图与预览一致 → 保存/分享状态真实。

实施顺序固定为：

`契约与测试环境 → 类型化 API/入口 → 只读时间线/详情 → 编辑器/上传 → 互动/背景/归档 → 回忆册 → 导出 → 全量验收`

先做只读链路的原因：可以尽早用小程序已有数据验证模型、权限和私有媒体，避免在模型未对齐时先开放写入。

## 1. 范围与不变量

### 1.1 本期包含

- 小记主页、月份/作者筛选、时间线分页。
- 新建/编辑、草稿、九图上传、预览发布、乐观锁。
- 详情、评论/回复、评论配图、贴纸、已读和应用内未读。
- 删除、回收站恢复、历史归档。
- 共享背景及个人阅读偏好。
- 回忆册月份浏览、私有图片预览、完整月份收集。
- 原生分段长图、保存及系统分享。
- 所需类型化 API、能力声明、单元测试、设备测试和隔离双账号验收。

### 1.2 明确不做

- 不替换聊天，不迁移聊天历史。
- 不并行开发共同目标、习惯、家务或动态中心。
- 不新增回忆册业务表、服务端海报端点、PDF 或公开分享链接。
- 不把历史归档混入当前空间回忆册。
- 不引入新的网络、图片或海报依赖；使用项目已有 Java/XML、Gson、Glide、Android Canvas。

### 1.3 全程不得破坏

- 默认底栏“记账｜物资｜＋｜待办｜我的”及现有功能路由。
- 现有账单、物资、聊天、计划和报表数据与入口。
- 服务端现有小记接口兼容性；小程序和 Android 必须能读写同一份数据。
- 关系/空间隔离：新 space/cycle 不出现旧空间小记，历史归档不泄露对方投影。

## 2. 代码基线与拟新增边界

### 2.1 复用而不是重写的基础设施

- `ApiCallChannel` / `ApiHttpTransport`：鉴权、单次续期、结构化错误、JSON 与 multipart。
- `ApiRequestContext` / `ApiScope`：账号、服务器和空间代次守卫。
- `FeatureRegistry` / `FeatureRouter`：稳定功能身份和显式路由。
- `SystemBarUtils`：状态栏、导航栏及键盘 insets。
- Glide：图片展示目标与降采样；私密二进制读取需先经过授权Fetcher，不直接公开加载。
- 现有 FileProvider：仅新增专用导出 cache-path，不扩大其他目录授权。

### 2.2 Android 拟新增/改造文件

| 边界 | 文件 | 责任 |
|---|---|---|
| 类型模型 | `api/DiaryModels.java` | Post、Summary、Comment、MediaRef、Reaction、Context、Theme、Page 等 |
| 业务 API | `api/DiaryApiClient.java` | 小记、评论、互动、归档、背景、未读的类型化调用 |
| 媒体 API | `api/DiaryMediaApiClient.java` | uploads/raw/complete，上传会话恢复 |
| 私有媒体 | `diary/DiaryMediaFetcher.java` | 二进制 Bearer 下载、单次续期、会话/空间复核、私有临时文件 |
| 空间上下文 | `diary/DiaryContextStore.java` | 当前 space/cycle 快照与 `ApiScope`，不伪造未绑定空间 |
| 草稿 | `diary/DiaryDraftStore.java` | 账号/服务器/空间隔离，文本与轻量媒体状态，未知结果恢复 |
| 小记主页 | `activity/DiaryHomeActivity.java` | 封面、筛选、时间线、刷新和入口 |
| 编辑器 | 改造 `DiaryEditActivity.java` | 新建/编辑、草稿、上传队列、预览发布 |
| 详情 | 改造 `DiaryDetailActivity.java` | 详情、评论、回复、贴纸、删除和已读 |
| 背景 | 改造 `DiaryThemeActivity.java` | 共享背景、预览、个人偏好 |
| 归档 | `activity/DiaryArchiveActivity.java` | 回收站和历史归档两个分区 |
| 回忆册 | `activity/DiaryAlbumActivity.java` | 月份、册页、图片预览和导出入口 |
| 列表 | `adapter/DiaryTimelineAdapter.java`、`DiaryCommentAdapter.java`、`DiaryMediaAdapter.java`、`DiaryAlbumAdapter.java` | RecyclerView 展示，避免整月/整评论树一次性建 View |
| 月份收集 | `diary/AlbumCollector.java` | 完整分页、快照重建、去重、防御上限 |
| 快照 | `diary/AlbumSnapshot.java` | 不可变导出输入及身份校验 |
| 布局 | `diary/AlbumLayout.java` | 日期/条目/图片块测量与分段计划 |
| 绘制 | `diary/AlbumPosterRenderer.java` | Canvas 分段 PNG，预览与输出共用布局 |
| 导出 | `diary/AlbumExportController.java` | 取消、图片准备、文件、MediaStore、分享和清理 |
| 路由 | `FeatureRegistry.java`、`FeatureRouter.java`、`AndroidManifest.xml` | 两个根入口及模块内 Activity |
| 资源 | `activity_diary_home.xml`、`activity_diary_album.xml`、`activity_diary_archive.xml`、item 布局等 | 页面与状态资源 |
| 分享 | `res/xml/file_paths.xml` | 只增加 `cache-path` 的 `diary_exports/` |

`SpaceHomeActivity` 保留为共同空间旧入口，不在本阶段同时塞入目标、小记、回忆册全部实现。新的 `DiaryHomeActivity` 是小记唯一主页面。

### 2.3 服务端拟改动

业务路由原则上不变，只做机器可读能力和必要测试：

- `server/src/capabilities.js`：以纯新增方式声明 diary 的 timeline snapshot、relationshipVersion=cycleId、v04 interactions、private media pipeline；契约声明版本按新增 v4 处理。
- 对应能力/契约测试：验证声明值，不把静态声明当成迁移已完成证据。
- 复用 `/api/schema` 核对目标环境 035–037 的实际迁移台账。

只有实测发现当前服务端与 Spec 不一致时才单独提出业务修复；不得悄悄改变小程序正在使用的字段或权限语义。

## 3. 前置测试环境

所有真实联调使用隔离环境：

- 隔离 MySQL/schema，执行基础 schema 与 002–042+ 当前迁移，确认至少 035、036、037。
- 隔离 Node 服务与独立 `DIARY_MEDIA_DIR`，不读取生产凭据，不连接真实 FCM。
- 合成账号 A、B 为伴侣，C 为 outsider；测试数据只使用明确 synthetic 标记。
- 测试媒体含 EXIF/GPS、横竖图、大图、损坏图和 WebP，不用真实私人照片。
- 需要故障注入时只在隔离服务启用：响应丢失、401、409、上传中断、complete 超时、快照变化和权限变化。

每个工作包保留：构建日志、测试日志、关键截图、实际导出 PNG、设备/服务版本和未验证项，统一放 `output/diary-album/` 对应阶段目录。

## 4. 工作包 D0：冻结契约和可运行基线

状态：未开始

### 实施

1. 运行现有 Android 构建与单测，记录当前工作树基线，不把历史日志当作本轮通过。
2. 在隔离 MySQL 上运行现有小记服务端套件：
   - `v02.pagination.test.js`
   - `v02.media-notifications.test.js`
   - `v02.regression.test.js` 中小记相关部分
   - `v04.diary-interactions.test.js`
3. 用真实 HTTP 确认：时间线最大 20、快照 409、diary-context 空值、媒体 Bearer、relationshipVersion=cycleId。
4. 增加 diary 能力声明和 `/api/schema` 迁移核对；声明不包含用户数据。
5. 建立 A/B/C 和 45 条同时间小记的基础 fixture，验证可重复创建和清理。

### 新增测试

- 能力声明与迁移状态测试。
- 基线 fixture 自检：45 条按 20+20+5 分页；C 无读取权限。

### 退出条件

- 隔离服务可启动，现有小记相关测试全绿。
- 当前代码与 Spec 的差异有书面记录；无未解释的契约猜测。
- 真实业务库、生产服务和真实账号均未使用。

对应验收：D02、D03、D15 的前置条件。

## 5. 工作包 D1：类型化 API、空间作用域与功能入口

状态：未开始；依赖 D0

### 实施

1. 新建 `DiaryModels`，严格区分缺字段、JSON null、空数组和错误类型；未知 mood/sticker 采用保守展示。
2. 新建 `DiaryApiClient`，所有回调使用类型模型和 `ApiError`，不继续扩散 `JsonObject` Activity 业务代码。
3. 新建 `DiaryContextStore`：
   - 进入模块读取并保存当前 spaceId/cycleId。
   - 生成 `ApiRequestContext` 和空间 `ApiScope`。
   - 空间变化使旧请求、旧图片和旧写入意图失效。
4. 新建 `DiaryMediaApiClient`，覆盖 uploads/raw/complete；raw 使用 `ApiCallChannel.Multipart`，字段固定 `file`。
5. 在注册表新增“共同生活”分组并加入 `diary.home`、`diary.album`，路由只映射显式 Activity；默认底栏不变。
6. 新增小记主页和回忆册的登录回跳，归档/详情/编辑只通过模块内安全参数打开。

### 新增测试

- `DiaryModelsTest`：摘要、详情、评论、媒体、归档、theme、null 和未知枚举。
- `DiaryApiClientTest`：请求路径、cursor 编码、expectedVersion、幂等键、mediaIds 缺省/空数组、结构化错误。
- `DiaryContextStoreTest`：未绑定、换号、换服务器、换 cycle、旧回调丢弃。
- 路由单测：两个新 featureId、登录回跳、非法 ID、旧路由不回归。

### 退出条件

- 所有 API 有可独立测试的类型边界。
- 功能面板两个入口可见，未登录不泄露内容，默认底栏保持原样。
- 任何空间写入都能捕获原 space/cycle，不依赖“发送时再读当前关系”。

对应验收：D01、D02、D07、D16 的基础部分。

## 6. 工作包 D2：只读时间线、详情与私有图片

状态：未开始；依赖 D1；形成第一条可演示链路

### 实施

1. 实现小记主页封面、月份、全部/只看我的、骨架/空态/错误/未绑定。
2. 使用 `DiaryTimelineAdapter` 展示卡片：四行折叠、1/2/3–9 图、评论摘要、贴纸和已读。
3. 实现 20/页游标追加、ID 去重、重复游标检测、页尾重试和 `refresh-required`。
4. 实现只读详情：完整正文、双时间、已编辑、媒体预览和不可访问遮蔽。
5. 实现 `DiaryMediaFetcher`：
   - 使用独立二进制 HTTP 读取，不把图片字节转 String。
   - 捕获同一用户/服务器/space/cycle，带当前 Bearer。
   - 401 单次续期后重放同一资源；回调前再次核对身份。
   - 仅写 App 私有临时目录，Glide 磁盘缓存关闭，页面退出取消任务。
6. 实现只读返回恢复：月份、筛选、已加载页和滚动位置；详情返回仅复核访问过的条目。

### 新增测试

- 时间线 reducer：首屏、追加、去重、重复游标、快照失效、静默刷新失败。
- 私有媒体 JVM/设备测试：成员可读、C/换号不可读、401 单次续期、旧响应丢弃。
- Android `DiaryReadAcceptanceTest`：未登录/未绑定/空月/错误、45 条分页、详情和图片预览。

### 退出条件

- 小程序预置的小记在 Android 可读，私有图片正常；C 无法通过同一 URL 读取。
- 未绑定和失败不会显示成空态。
- 45 条同时间数据按 20+20+5 展示，无重复遗漏。
- 此阶段不写业务数据，即可进行第一次真实视觉验收。

对应验收：D01、D02、D03、D15、D16 的只读部分。

## 7. 工作包 D3：编辑器、草稿与可靠上传发布

状态：未开始；依赖 D2

### 实施

1. 重写 `DiaryEditActivity` 为新建/编辑共用表单，完成日期、心情、短注、正文计数、图片排序和发布预览。
2. 实现私有暂存：选图后复制到 App 私有目录；校验真实字节数、MIME、格式和可解码性。
3. 实现串行上传队列和状态 UI；单张在途，失败可重试/移除，ready 才可发布。
4. 实现 `DiaryDraftStore`：
   - 身份与空间命名空间。
   - 文本、媒体 ID、私有暂存路径、expectedVersion、idempotencyKey 和保存时间。
   - 新建/编辑分开；未绑定 solo 草稿需明确迁移。
5. 发布前持久化同一写入意图；结果未知用同键同 payload 重试，成功后才清除。
6. 编辑回显权威 version；mediaIds 按完整目标数组提交；冲突保留草稿并提供权威版本比对。
7. 完成退出三选、旋转/进程恢复和“保存结果未知”状态，不把原图字节放 Bundle。

### 新增测试

- 草稿隔离、损坏恢复、进程重建、未知结果、同键重放、改 payload 冲突。
- 上传状态机：queued/uploading/processing/ready/failed、401、重复 raw、complete 重试、失败图片确认。
- 编辑器设备测试：纯文字、纯图片、9 图、非法值、排序、冲突、取消和恢复。

### 退出条件

- A 发布后 B 立即可读；Android 发布在小程序同样可见。
- 响应丢失重试只产生一条小记；九图顺序一致，失败图片不静默消失。
- A/B、space/cycle 草稿不串；编辑冲突不会覆盖服务端新版本。
- 九张图片不会同时以原图字节驻留内存。

对应验收：D04–D08、D15、D16。

## 8. 工作包 D4：评论、贴纸、未读、背景和归档

状态：未开始；依赖 D3

### 实施

1. 详情接入两级评论、20/页、3 条回复预览、回复目标、删除占位和权威计数。
2. 评论输入保留、固定幂等键、TARGET_REMOVED 改新评论；本人编辑带 expectedVersion。
3. 复用 D3 上传器实现 `purpose=comment` 一张配图，发送仍需 1–500 字正文。
4. 实现六种贴纸的乐观 UI 与失败回滚；自己帖子不开放回应。
5. 实现 diary-updates：详情成功展示后才 seen，失败不清角标。
6. 完成删除与恢复；归档页实现回收站/历史归档两个独立分页分区，归档详情强制只读。
7. 完成三种背景模板、自定义 16:9 图、20–70 柔化、版本冲突，以及三项本机阅读偏好。
8. 完成解绑/重绑时的页面清理、媒体取消和草稿停止提交。

### 新增测试

- 45 条回复分页、删除占位、计数、回复目标删除。
- 评论配图权限、删除撤权、版本冲突和幂等。
- 贴纸生命周期、已读只写一次、seen 时机。
- A/B 解绑、A/C、A/B 重绑及归档投影。
- 背景保存冲突和偏好隔离。

### 退出条件

- 小程序与 Android 的评论、回复、贴纸、已读和评论计数一致。
- 删除立即对双方隐藏，恢复符合 30 天及原空间规则。
- 历史归档只含本人内容和本人图片，C 看不到旧空间任何内容。
- 共享背景双方一致，个人偏好互不影响。

对应验收：D09–D16。

## 9. 工作包 D5：回忆册完整收集与册页

状态：未开始；依赖 D4 的只读模型和私有媒体，可在 D4 互动收尾时并行准备纯逻辑

### 实施

1. 实现 `AlbumCollector`，请求固定 `month + authorScope=all + limit=20`。
2. 每次收集绑定账号/space/cycle/月份；游标必须推进、ID 去重、完整到 `hasMore=false`。
3. `SNAPSHOT_CHANGED` 丢弃整轮并从头重建，最多三次；达到 2000 防御上限仍有更多时进入不完整状态。
4. 按 `occurredOn/createdAt/diaryId` 升序分组，生成日期节和 200 字摘要；不复制评论或财务字段。
5. 使用 `DiaryAlbumAdapter` 按日/按片增量展示，支持图片私有预览和进入原详情。
6. 完成空月、未登录、未绑定、失败、快照反复变化和不完整状态；导出按钮只在完整快照可用时启用。

### 新增测试

- `AlbumCollectorTest`：45 条、重复游标、跨页变化、三次重建、2000 上限、身份变化。
- `AlbumModelsTest`：排序、同日分组、Unicode 200 字摘要、无评论/金额字段。
- Android 册页测试：大月份、单日多条、长文、多图、空月/错误、私有预览。

### 退出条件

- 同一月份 Android 与小程序来源数据一致，无重复、无静默少页。
- 不完整月份有明确状态，不能点击正常导出。
- 大月份采用增量 View 和降采样图片，无一次性整月 View 树。

对应验收：A01–A05、A11。

## 10. 工作包 D6：冻结快照、分段长图、保存与分享

状态：未开始；依赖 D5

### 实施

1. 创建不可变 `AlbumSnapshot`，包含导出身份、月份、条目 version 和媒体清单。
2. 实现受限图片准备：最多两张并发、按目标尺寸降采样、失败计数、取消时停止新请求并清理。
3. 实现 `AlbumLayout`：1080×最高 4096/段，先测量再分段；不在文字行或图片中间截断。
4. 实现 `AlbumPosterRenderer`：预览和实际 PNG 共用同一布局；每段带月份、i/N 和必要“续”。
5. 最多同时持有两张整段 ARGB_8888 位图；写完立即释放，不创建整月一张巨型 Bitmap。
6. 实现 `AlbumExportController`：生成 → 分段预览 → 保存/分享；缺失图片需明确确认。
7. FileProvider 只增加 `diary_exports/` cache-path；实现单段/多段分享、MediaStore 保存、权限结果和部分失败提示；API 26–28 在 Manifest 以 `maxSdkVersion=28` 声明写存储权限，Android 10 及以上不申请该旧权限。
8. 账号/space/cycle 变化、取消或关闭预览时停止任务；分享临时文件延迟到安全时机清理。

### 新增测试

- `AlbumLayoutTest`：单段、多段、超长卡片、跨段续标识、最后一段、空块。
- 图片准备测试：失败统计、重试、取消、过期/无权限、身份变化。
- Android 渲染测试：实际 PNG 尺寸、像素边界、无文字/图片裁切、预览与输出一致。
- 导出设备测试：单/多 URI、权限拒绝、取消、部分保存失败、FileProvider 路径和临时清理。
- 内存压力测试：长文、多图和大月份，记录峰值内存与耗时，不只测布局函数。

### 退出条件

- 实际生成并人工核对单段和多段 PNG，段序正确，无裁字、无半张图片。
- 所有快照内照片均有结果；缺图数量和用户确认链完整。
- 取消、拒绝和部分失败均不假报成功；导出途中换身份不会外发旧内容。
- 内存实测有记录，无整月巨型 Bitmap。

对应验收：A06–A10。

## 11. 工作包 D7：跨端、设备与发布前验收

状态：未开始；依赖 D0–D6

### 实施

1. 双账号真实流程：A/B 分别发布、编辑、评论、贴纸、查看已读、删除恢复和修改背景。
2. 生命周期：A/B 解绑，A/C 绑定，再 A/B 重绑；检查时间线、媒体、未读、草稿、归档和回忆册。
3. 跨端：小程序发布 → Android 查看/互动/成册；Android 发布 → 小程序查看/互动/成册。
4. 故障：弱网、响应丢失、401、409、上传中断、私有图过期、导出中权限变化。
5. 设备：至少 API 26、32、36；竖屏、横屏、窄屏、字体 200%、TalkBack 实际流程。
6. 回归：功能面板、默认底栏、聊天、记账、物资和原小记无关入口。
7. 复核日志、临时文件、私有缓存和 FileProvider 授权，确保没有正文、token、签名 URL 泄漏。
8. 更新 Spec/计划的实际结果、证据路径和仍未验证项。

### 标准命令

```sh
# 仓库根目录；依赖齐备后使用项目现有离线构建方式
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest --offline

# 安装 debug/androidTest 后，按实际类名运行新增设备验收
<ANDROID_SDK>/platform-tools/adb -s <device> shell am instrument -w -r \
  -e class com.example.couplecredit.DiaryAcceptanceTest,com.example.couplecredit.DiaryAlbumAcceptanceTest \
  com.example.couplecredit.test/androidx.test.runner.AndroidJUnitRunner

# server/：标准测试使用项目既有隔离数据库环境，不直接连业务库
npm test
```

### 退出条件

- Spec 中 D01–D16、A01–A11 均有对应测试证据；任何未验证项明确列出，不能写成已完成。
- Android 标准构建、JVM 单测和新增设备测试通过；服务端标准测试及小记门控套件通过。
- 实际跨端、双账号、媒体和导出场景通过；没有未解决的高优先级隐私/数据问题。
- 最终 APK、截图、导出 PNG、日志和结果摘要齐全。
- 是否提交、推送、部署由用户另行决定。

## 12. 验收映射总表

| 工作包 | 主要验收 ID | 必须交付的证据 |
|---|---|---|
| D0 | D02/D03/D15 前置 | 隔离环境、现有服务端测试、fixture |
| D1 | D01、D02、D07、D16 基础 | API/模型/作用域单测、路由检查 |
| D2 | D01–D03、D15、只读 D16 | 真实时间线、详情、私有媒体和分页设备结果 |
| D3 | D04–D08、D15–D16 | 发布、上传、草稿、幂等和冲突测试 |
| D4 | D09–D16 | 双账号互动、归档、背景、生命周期结果 |
| D5 | A01–A05、A11 | 完整收集单测、大月份册页和跨端结果 |
| D6 | A06–A10 | 实际 PNG、像素/内存结果、保存分享和取消结果 |
| D7 | 全部 | 最终测试矩阵、截图、日志、APK、未验证项 |

## 13. 主要风险及处理

| 风险 | 预防与验收 |
|---|---|
| 把未绑定空数组当成空月 | 所有小记首页先读 diary-context；D02 四种状态设备验收 |
| 分页或月份收集静默漏数据 | 固定 20/页、游标推进校验、快照整轮重建、2000 上限显式不完整 |
| 结果未知后重复发帖/评论 | 持久化同幂等键，同 payload 重放；隔离服务丢响应实测 |
| 上传内存峰值 | 单张在途；真实 20 MB 边界测试；不把九张原图字节同时常驻 |
| 签名 URL 被当永久/公共地址 | Bearer 私有Fetcher、磁盘缓存关闭、日志和草稿禁存签名 URL、C/换号/解绑测试 |
| 归档误开放删除或看到对方内容 | 页面强制只读 + 服务端权限；A/B/C 生命周期验收 |
| 长图 OOM 或裁切 | 1080×4096 分段、最多两张整段位图、实际 PNG 像素和内存验收 |
| 导出中身份变化导致泄密 | 快照身份核对、任务取消、临时文件清理、导出中解绑/换号故障注入 |
| 旧服务缺少小记能力/迁移 | capabilities + schema 双重核对；写入明确降级，不把 404 当空数据 |
| 只做源码测试没有真实体验 | 每个工作包都要求真实 HTTP/设备证据，最终以跨端和实际导出文件结项 |

## 14. 完成定义

单个工作包只有同时满足以下条件才可标记完成：

1. 代码、类型模型和状态处理覆盖对应 Spec，不是只有 Activity/XML 入口。
2. 对应新增测试通过，相关旧测试无回归。
3. 涉及权限、写入、媒体或关系的部分已通过隔离真实 HTTP/设备验证。
4. 截图、日志和必要的输出文件已保存。
5. 未验证项和限制已写回文档，没有用“构建成功”代替业务验收。

整个阶段完成还必须满足：共同小记完整闭环可用，回忆册来自同一数据，导出可复核，双账号/关系生命周期安全，且所有高优先级问题关闭。
