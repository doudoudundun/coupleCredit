# iOS 自动续签工具（`ios-auto-resign`）

基于本机 Xcode（`xcodebuild -allowProvisioningUpdates`）、`xcrun devicectl` 与 macOS `LaunchAgent`，为免费个人 Apple ID 签名的 iOS App 提供 **7 天开发描述文件自动续签 + 增量构建 + 真机自动覆盖安装**。

- 默认每 **2 小时**静默检查一次；
- 描述文件剩余有效期 **超过 48 小时** 且没有待安装新包时，1 秒内直接退出，不做无意义编译；
- 剩余有效期 **≤ 48 小时** 时，自动备份并刷新描述文件、递增 Build 号增量打包、校验签名和 `embedded.mobileprovision`；
- 检测到目标 iPhone 通过 **USB 或同一 Wi-Fi（无线调试）** 在线时，使用原 `bundleId` 自动覆盖安装（保留登录态与服务器设置）；如果当时手机离线，会记为 `pendingInstall`，等下次手机在线后自动补装（不重复编译）。

## 目录文件

- `auto_resign.py`：核心续签逻辑与命令行入口（仅依赖 Python 3 标准库）。
- `config.example.json`：通用项目模板配置（可复用到其他 Xcode 项目）。
- `config.json`：本机生效配置（已加入 `.gitignore`，避免提交个人 UDID 与本机路径）。
- `test/test_resign.py`：单元测试。

## 常用命令

在 `scripts/ios-auto-resign` 目录下运行：

```bash
# 查看当前签名剩余时间、手机在线状态、已安装版本与定时任务状态
python3 auto_resign.py status

# 执行一次常规检查（仅在剩余 <= 48h 或有待安装新包时触发续签/安装）
python3 auto_resign.py check

# 立即强制刷新描述文件并重编覆盖安装
python3 auto_resign.py renew

# 不重新编译，仅把最近构建好的包补装到已连接的 iPhone
python3 auto_resign.py install-only

# 安装/更新 macOS LaunchAgent 定时任务（每 2 小时检查一次）
python3 auto_resign.py install-agent

# 卸载定时任务
python3 auto_resign.py uninstall-agent
```

## 无线自动续签说明（Xcode 27 / Device Hub）

Xcode 27.2 的 Device Hub 已取消旧版 `Connect via network` 勾选框。只要在 Device Hub 里用数据线完成过配对且 iPhone 已开启「开发者模式」，CoreDevice 就会自动支持同一 Wi-Fi 下的无线连接与推包。

如需确认无线连接是否就绪，可以拔掉数据线（保持手机和 Mac 在同一 Wi-Fi），运行：

```bash
python3 auto_resign.py status
```

看到 `在线=True` 即表示不插线也能自动安装更新。

## 状态与日志路径

- 运行状态与构建缓存：`~/Library/Application Support/couplecredit-ios-resign/`
  - `state.json`：记录当前安装版本、到期时间与 `pendingInstall`
  - `build-logs/`：每次续签的 `xcodebuild` 完整日志
  - `profile-backups/`：续签前的旧描述文件备份（若 `xcodebuild` 失败会自动回滚还原）
- LaunchAgent 配置：`~/Library/LaunchAgents/com.couplecredit.ios-auto-resign.plist`
- 标准输出/错误日志：`/tmp/com.couplecredit.ios-auto-resign.stdout.log` 与 `/tmp/com.couplecredit.ios-auto-resign.stderr.log`
