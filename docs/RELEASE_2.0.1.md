# 实况互通（LiveBridge）2.0.1 发布与交接说明

更新日期：2026-12-20

> 验证设备：vivo X100s Pro（型号 V2324HA），Android 17（SDK 37）。
> 最终交接步骤见 `docs/HANDOFF.md`。

## 一、2.0.1 范围

2.0.1（`versionCode = 10`、`versionName = "2.0.1"`）包含：

1. **相册排序**：相册页新增「排序」下拉，支持时间：晚到早（默认）、时间：早到晚、名称：A→Z、名称：Z→A、大小：大→小、大小：小→大；选择会保存。时间优先从文件名里的相机时间戳解析，取不到时用文件修改时间。
2. **高级功能说明入口**：设置 → 高级 提供 GitHub / Gitee 链接，指向 `docs/ADVANCED.md`，说明默认隐藏的 HDR 标定参数和实验开关。
3. **关于页重写**：介绍文案按 README 重写，包含双向实况、XDR → Ultra HDR、公版 HDR 实况反向保留 HDR、本地处理不改原图等。
4. **检查更新**：设置 → 关于新增「检查更新」。用户主动点击时，通过 HTTPS GET 访问 Gitee 公开 API `https://gitee.com/api/v5/repos/idealismo10/LiveBridge/releases/latest`，获取最新发行版信息并与当前版本比较；有新版时可跳转 Gitee 下载 APK 或打开发行版页面。仅此操作时联网，不发送照片/账号等用户数据。为此新增 Android `INTERNET` 权限。
5. **完全离线模式**：设置 → 关于新增开关，默认关闭。开启后不发起任何网络请求，检查更新不可用。
6. **修复：新固件原片误判为相册编辑副本**：vivo 新固件相机原片尾块 `version=2200` 不再被当作编辑副本；改为按 `com.vivo.gallery.editSource`、`editedSourceInfo`、`close.livephoto`、`photo/livephoto.original.*` 等相册编辑字段判断。标准格式先判 `ALREADY_STANDARD`。扫描缓存换名 `scan_cache_v2.json`，升级后强制重新识别。
7. **修复：HDR 判定阈值参数不生效**：设置里的「HDR 判定阈值（maxGain）」现在传入 `HdrParams.minMaxGain`，同时作用于界面「可转」判定、详情页 HDR 预览和实际转换；`maxGain ≤ 0` 永远不算 HDR。
8. **合规**：隐私政策、用户协议和 App 内法务文本更新到 2.0.1，补充 INTERNET 权限、检查更新、Gitee 第三方服务和完全离线模式说明；因新增网络能力，同意版本由 2 升到 3，升级后需要重新同意。

2.0.1 未新增第三方 SDK / 依赖（检查更新使用系统自带的 `HttpURLConnection` 和 `org.json`）。

## 二、实现说明

- **排序**：`data/GallerySort.kt`（`GallerySort.sorted`、文件名时间解析）、`data/AppSettings.kt`（`sort` 持久化）、`ui/gallery/GalleryScreen.kt`（`SortRow` 下拉）。
- **高级说明链接**：`docs/ADVANCED.md`（172 行左右，含 9 个高级项、校验级别和排错/恢复默认说明）；设置页高级卡片内嵌 GitHub / Gitee 两个 `LinkRow`。
- **检查更新**：`data/UpdateChecker.kt`（Gitee API、发行版解析、优先取 `.apk` 资源，否则退回发行版页面）；`core/VersionCompare.kt`（按段比较版本号，支持 `v2.0.1`、`v2.0` 等标签）；关于卡片内维护检查中 / 有新版 / 已是最新 / 失败状态。
- **完全离线模式**：`AppSettings.offlineMode` 持久化；关于卡片内开关；开启时检查更新行禁用并显示说明。
- **版本号约定**：以后每次更新至少递增 0.01（或 0.001）来体现更新，并同步 `versionCode`。
- **2.0.1 检查更新 API 返回字段**：发行版 `tag_name`、`name`、`body`、`assets[].browser_download_url`；发行版页面由 `https://gitee.com/idealismo10/LiveBridge/releases/tag/<tag>` 拼出。
- **升级/兼容**：覆盖安装沿用正式签名和原有数据；扫描缓存换名后首次进入会重新扫描；同意版本变化后显示新版同意页。

## 三、构建与真机验证结果（2026-12-20）

### 构建

- `tools/g.sh :core:test`：通过，24 个测试（新增版本比较、`version=2200` 原片/相册编辑副本区分、`HdrParams.minMaxGain` 阈值测试等）。
- `tools/g.sh :app:assembleDebug`：通过。
- `tools/g.sh :app:assembleRelease`：通过，正式签名 + R8 + 资源压缩。
- 合并后的 Manifest 权限：`READ_MEDIA_IMAGES`、`READ_MEDIA_VIDEO`、`READ_MEDIA_VISUAL_USER_SELECTED`、`READ_EXTERNAL_STORAGE`（maxSdk 32）、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`INTERNET`；versionCode 10、versionName 2.0.1。
- 最终 APK：`/sdcard/Download/DSH-Go/LiveBridge-2.0.1-release.apk`
  - SHA-256：`e79bc8062d27874ad25cb2cd5467a6caea9e8dbcb1bd6115be9234c0daa3453b`

### 已真机验证

- 用 Shizuku 将 2.0.1 release 覆盖安装到 vivo X100s Pro（Android 17）成功；`dumpsys package com.livebridge.hdr` 显示 `versionCode=10`、`versionName=2.0.1`、lastUpdateTime 19:31:31。
- 首次打开弹出新版同意页，摘要已包含「仅主动检查更新时访问 Gitee，可开启完全离线模式」，同意版本升到 3；点「同意并继续」进入相册。
- 升级后首次扫描得到 1309 张（方向 vivo → 公版，可转 659 张）；扫描缓存换名后重新识别，之前误判的 `IMG_20261220_185839.jpg` 显示为「实况 · HDR · vivo」。
- 相册默认按「时间：晚到早」显示，顶部是 `IMG_20261220_185839.jpg`；排序下拉展示全部 6 个选项，切到「时间：早到晚」后最旧的照片在前，再切回默认；排序选择通过设置保存。
- 设置 → 高级可见「高级功能说明（GitHub）」「高级功能说明（Gitee）」链接；点击 Gitee 链接能拉起浏览器选择（测试时取消，未打开页面）。
- 设置 → 关于显示版本 2.0.1 和新版介绍；点击「检查更新」成功访问 Gitee，返回「已是最新版本 / 当前版本 2.0.1 已是最新。」（Gitee 当前最新发行版仍是 v2.0，符合按段比较 2.0.1 > 2.0 的结果）。
- 打开「完全离线模式」后，检查更新立即变为不可用并显示「已开启完全离线模式，不访问网络」；再关闭后恢复可用。
- 之前用用户真实原片（`IMG_20261220_185839.jpg/.mp4`）做过的 core 探测+完整转换回归通过：识别为 vivo 实况 + XDR、skip 为空、可转 Ultra HDR 实况，转换后回读为标准 Ultra HDR 实况。该修复在 2.0.1 中保留。

### 未验证 / 注意

- **「发现新版本」弹窗和下载按钮路径未真机验证**：Gitee 当前最新发行版仍是 v2.0，而本机是 2.0.1；需要把 2.0.1 上传到 Gitee Releases（打 `v2.0.1` 标签）后，用 2.0 或更早版本验证一次。已真机验证检查更新请求、解析和「已是最新」判断，以及离线模式禁用。
- 「名称」「大小」四种排序只确认菜单可见，未逐项截图/验证顺序；时间两种顺序已验证。
- 检查更新网络失败路径（断网/超时）未真机验证；代码会进入失败弹窗。
- 升级安装后同意页已验证；全新安装首启同意未单独重装验证（流程相同）。
- 用户原片在 2.0.1 详情页的界面转换未再手工点一次（core 回归已验证同一原片可转；相册识别为可转）。测试产生的临时操作已复原（排序恢复默认、离线模式恢复关闭）。
- 既有未验证项仍在：Android 10、无系统照片选择器设备、多文件/取消/超大文件/存储不足、完整批量回归、Baseline Profile 未在 2.0.1 重采。
- 应用商店上架材料和实际提交仍未完成；截图/宣传图尚未拍摄。

## 四、已知限制

- 检查更新依赖 Gitee 公开 API 的可用性和返回格式；网络不可用时会提示失败，不影响本地转换。
- 完全离线模式只影响本 App 代码中的网络请求；开启后检查更新不可用。
- 版本号按段比较（如 2.0 == 2.0.0 < 2.0.1 < 2.0.2 < 2.1），发布时请保持递增并同步 `versionCode`。
- 现有转换限制不变：vivo XDR 不反向生成；Motion Photo → vivo 双文件写出的尾块在部分 vivo 相册/机型上可能不被识别为实况；增益图正向为近似合成。
- 2.0.1 仍不包含局域网互传、一镜到底和 iPhone HEIC+MOV 导入/导出。
