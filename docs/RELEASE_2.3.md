# 实况互通（LiveBridge）2.3 发布与交接说明

> **状态：已发布，`v2.3` 标签已打（2026-12-23）。** 真机验证通过；Gitee Release 与 GitHub Release 已发布。

## 一、2.3 范围

2.3（`versionCode = 13`、`versionName = "2.3"`）包含三部分：

1. **转换输出时间对齐 EXIF 拍摄时间**
   - 新增 `platform/ExifTimestamp.kt`：读取 JPG 的 `DateTimeOriginal` / `DateTimeDigitized` / `DateTime`（带 `OffsetTime*` 时按其时区），失败返回 null；无效占位日期（1970 前）忽略。
   - `MediaOutput.publish(file, relativeDir, timestampMs)`：插入和发布后写入 `DATE_TAKEN`（毫秒）与 `DATE_MODIFIED`（秒），尝试更新 `DATE_ADDED`，并通过查询到的路径尝试 `File.setLastModified`；全部时间写入失败不影响转换结果。
   - `ConvertManager.publish(result, item)`：JPG 输出从输出文件自身 EXIF 取时间（失败退回源 JPG / 源修改时间）；MP4 输出用源 JPG 的 EXIF 时间 / 源修改时间。

2. **记录页按转换批次分文件夹 + 多选转发**
   - `HistoryEntry` 新增 `sessionId`；`HistoryStore` 持久化 `session` 字段，旧数据无该字段时回退为 `entry.id`。
   - `ConvertManager.start()` 为每次转换生成一个 `sessionId` 并传给该批所有 `ConvertTask`；`PersistedTask` 持久化 `sessionId`，中断后续传仍归同一批次（旧队列文件没有 session 时共用恢复时生成的新批次）。
   - 重写 `ui/history/HistoryScreen.kt`：
     - 首页：`LazyVerticalGrid` 双列文件夹卡片，`SessionPreview` 最多 4 张输出缩略图拼成 2×2（优先图片输出，视频显示视频图标），显示条目数、输出数、时间、校验状态。
     - 文件夹页：条目网格，封面为首个图片输出；支持长按/「选择」进入多选，底栏「全选 / 取消 / 转发」，转发收集所选条目的全部输出（去重后走现有 `MainViewModel.shareOutputs` → `ACTION_SEND_MULTIPLE`）。保留点击查看输出文件和删除单条记录（含二次确认）。
     - 旧记录、旧队列兼容；`HistoryStore.remove(ids)` 支持批量删除。

3. **实况预览按钮与图标**
   - 预览区左下角新增可点击「实况」胶囊按钮（点击播放/停止，长按预览保留）；`LivePhotoState` 新增 `toggleClickPlay()`，`LivePhotoLayer` 按钮在播放中保持显示。
   - `res/drawable/ic_motion.xml` 替换为 Google Material Symbols `motion_photos_on` 图标路径。

4. **系统触感反馈**
   - 新增 `ui/Haptics.kt`：`rememberHaptics()` 基于 `LocalView.current.performHapticFeedback`，提供 `click()` / `confirm()` / `longPress()` / `reject()`；`CONFIRM` / `REJECT` 在 API 30 以下退回 `CONTEXT_CLICK`。
   - 接入：`GalleryScreen`（含所有弹窗、筛选/方向/目标/排序、导入扫描、权限、队列条、多选底栏、相册格点击/长按、转换完成反馈）、`DetailScreen`（返回、转换、打开/分享、预览切换、长按实况、详细信息展开）、`HistoryScreen`（文件夹/条目/多选/转发/删除）、`SettingsScreen`（所有设置行、开关、分段、弹窗、诊断、更新、链接）、`ConsentScreen`、`LegalDocumentScreen`、`AppNavHost` 底部导航、`SharePanel`。
   - 不申请 `VIBRATE` 权限；遵循系统触感开关。

## 二、改动文件

- 新增：`app/src/main/kotlin/com/livebridge/hdr/platform/ExifTimestamp.kt`、`app/src/main/kotlin/com/livebridge/hdr/ui/Haptics.kt`、`docs/RELEASE_NOTES_2.3.md`、`docs/RELEASE_2.3.md`
- 修改：`app/src/main/kotlin/com/livebridge/hdr/platform/MediaOutput.kt`、`convert/ConvertManager.kt`、`convert/QueueStore.kt`、`data/History.kt`、`ui/history/HistoryScreen.kt`、`ui/gallery/GalleryScreen.kt`、`ui/detail/DetailScreen.kt`、`ui/settings/SettingsScreen.kt`、`ui/consent/ConsentScreen.kt`、`ui/legal/LegalDocumentScreen.kt`、`ui/nav/AppNavHost.kt`、`ui/share/SharePanel.kt`、`res/values/strings.xml`、`res/values/strings_legal.xml`、`app/build.gradle.kts`、`README.md`、`docs/PRIVACY.md`、`docs/TERMS.md`、`docs/HANDOFF.md`

## 三、验证

- `tools/g.sh :core:test`：27 个测试通过（core 未改动）。
- `tools/g.sh :app:compileDebugKotlin`：通过。
- `tools/g.sh :app:assembleDebug`：通过（`app/build/outputs/apk/debug/app-debug.apk`）。
- `tools/g.sh :app:assembleRelease`：通过（R8 + lintVital，`app/build/outputs/apk/release/app-release.apk`，另复制为 `LiveBridge-2.3-release.apk`）。
- SHA-256：`8f4abe7db4762cb3da6eee025e2beb9928e32ed867d5ed74bc9321d69e3c7666`（3,912,986 字节）。
- 真机验证（2.3 release 已安装）：转换输出 mtime 与 EXIF 拍摄时间秒级一致；记录页按批次分文件夹与旧记录兼容、封面仅图片预览、文件夹内进入应用内预览页（SDR/HDR 切换、长按实况）、多选转发（2 项 4 文件）、设置与全流程点击无崩溃。
- 真机验证（2.3 最终包）：实况预览页左下角「实况」按钮点击播放成功（`IMG20250706180955 (1).jpg` 配对 MP4 与 `IMG_20260930_162015_HDR_MP.jpg` 单文件内嵌视频两条路径均 `onIsPlayingChanged=true`），再点停止/返回自动停止；实况图标已切换为 Material `motion_photos_on`。
- 修复：反向转出的 vivo 双文件带标准 Ultra HDR 增益图时会被 core 优先识别为静态 ULTRA_HDR，记录页预览改为按「存在配对 MP4」补回实况形态（`VIVO_LIVE` / `VIVO_LIVE_HDR`），长按实况预览恢复。

## 四、发布步骤（2026-12-23 已完成）

1. 真机验证：输出时间、记录文件夹与多选转发、应用内预览与实况按钮、触感反馈、旧记录兼容。
2. 提交并打 `v2.3` 标签，推送到 Gitee / GitHub。
3. Gitee Releases `v2.3` 上传 `LiveBridge-2.3-release.apk` 与 `.sha256`。
4. GitHub Actions `Publish GitHub release 2.3` 在推送 `main` 时从 Gitee Releases 拉取并校验后创建 GitHub Release `v2.3`。
