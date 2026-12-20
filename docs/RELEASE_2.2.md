# 实况互通（LiveBridge）2.2 发布与交接说明

更新日期：2026-12-20

> 验证设备：vivo X100s Pro（型号 V2324HA），Android 17（SDK 37）。
> **状态：已发布，`v2.2` 标签已打（2026-12-20）。** 用户真机反馈「真机没问题」。

## 一、2.2 范围

2.2（`versionCode = 12`、`versionName = "2.2"`）只做了一处界面调整：

- **相册顶部菜单默认收起**：`GalleryScreen.kt` 新增 `GalleryOptions`，把原来的方向开关（`DirectionSwitch`）、公版目标（`TargetRow`）、筛选（`FilterRow`）、排序（`SortRow`）包进可折叠区域。默认收起成一行当前选择摘要，点击展开完整控件、再点收起；摘要过长时单行省略。展开状态用 `rememberSaveable` 保留在本页组合内，切页签或重启回到默认收起。新增无障碍状态文案 `gallery_options_collapsed` / `gallery_options_expanded`，折叠行热区 ≥ 48dp。
- **没有变化的部分**：转换逻辑、扫描、分享、预览、检查更新、离线模式、权限与网络行为都不变；没有新增权限或第三方组件；同意版本保持 4（隐私政策 / 用户协议只同步当前版本号到 2.2）。

## 二、构建与验证结果（2026-12-20）

- `tools/g.sh :core:test`：通过，27 个测试。
- `tools/g.sh :app:assembleDebug` / `:app:assembleRelease`：通过；release 为正式签名 + R8 + 资源压缩；与 2.1 使用同一签名证书。
- release APK：`/sdcard/Download/DSH-Go/LiveBridge-2.2-release.apk`（3,876,698 字节）
  - SHA-256：`7516ae2e23e914093d7f34457374a87e5651f25191ceab59a7487b109b85ddaa`
- 真机：用户手动安装并反馈「真机没问题」（相册顶部菜单默认收起，不影响操作）。
- 未在 2.2 重新验证的既有项：Android 10、部分授权边界、多文件/超大文件、完整批量回归、Baseline Profile（仍为 1.1 采集）等，详见 `docs/RELEASE_2.1.md` 与 `docs/RELEASE_2.0.md`。

## 三、发布步骤

1. `v2.2` 标签创建并推送到 Gitee / GitHub（提交：「2.2：相册顶部菜单默认收起，可展开」的文档提交）。
2. Gitee Releases：`v2.2`，标题 `LiveBridge 2.2 · 实况互通`，上传 `LiveBridge-2.2-release.apk` 与 `.sha256`。
3. GitHub Actions `Publish GitHub release 2.2` 在推送 `main` 时从 Gitee Releases 下载 APK、校验 SHA-256，并创建 GitHub Release `v2.2`。
