# 实况互通（LiveBridge）2.1 发布与交接说明

更新日期：2026-12-20

> 验证设备：vivo X100s Pro（型号 V2324HA），Android 17（SDK 37）。
> 最终交接步骤见 `docs/HANDOFF.md`。
>
> **状态：未发布，`v2.1` 标签未打。** 用户复测发现长按预览仍全程黑屏、悬浮小窗下应用内分享面板仍在应用小窗后面；下一轮修复后再发布。

## 一、2.1 范围

2.1（`versionCode = 11`、`versionName = "2.1"`）包含：

1. **应用内分享**：详情页转换结果区和记录页每条记录新增「分享」；调用 Android 系统分享菜单分享转换输出。单文件用 `ACTION_SEND`，JPG + MP4 双文件用 `ACTION_SEND_MULTIPLE`；使用 MediaStore 输出 URI 和临时读权限，不需要 FileProvider 或新权限。分享面板改由界面所在的 Activity 上下文启动，避免悬浮窗口模式下打开在应用窗口后面。
2. **实况照片长按预览**：详情页预览区显示「长按预览实况」提示；按住约 0.4 秒开始播放，松手或手指移动被翻页器接管时停止。vivo 实况直接播放配对的 MP4；公版 Motion Photo / Ultra HDR Motion 用 core 的 `LiveBridge.extractVideoTo` 把内嵌视频流式提取到 `cache/live_preview/` 后播放。播放时临时把窗口退出 HDR 色彩模式，结束后恢复，修复长按播放时视频 Surface 黑屏的问题；退出详情、切换预览页或「清除记录和缓存」时释放/清理。
3. **系统分享菜单接收**：MainActivity 增加 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`（`image/*`、`video/*`）intent-filter。用户从系统相册/文件管理分享 JPG / MP4 到本 App 时，文件在用户同意隐私政策且主界面就绪后导入到应用私有 `files/imported`。单文件先按同目录同名找配套文件（`SharedMediaResolver`，拿不到相对路径时全局查唯一命中）；MediaStore 找不到时再用 `SharedMediaCompleter` 在已扫描媒体库里按实况 ID 找回同名 MP4 复制到导入目录。导入后切到相册的「分享」筛选，显示本次分享的 JPG 并自动选中可转文件，直接进入转换界面。
4. **补选实况视频**：单文件找不到配套文件时，详情页对导入的 vivo 实况 JPG 显示「补选实况视频」；用系统文件选择器选同名 MP4，通过 `MediaImporter.importTo` 复制到与 JPG 同目录同名的 `.mp4`（绕开 `ImportStore.allocate` 的冲突后缀），重新扫描并刷新详情。
5. **合规与同意**：隐私政策、用户协议和 App 内法务文本更新到 2.1，补充系统分享接收、应用内分享、实况预览和导入缓存说明；同意版本 3 → 4，升级到 2.1 后需重新同意。2.1 没有新增权限（INTERNET 仍仅用于用户主动检查更新），没有新增第三方 SDK，网络行为不变，仍可完全离线。

## 二、实现说明

- 新增/修改文件：`data/ShareInbox.kt`、`data/SharedMediaResolver.kt`、`data/SharedMediaCompleter.kt`、`ui/detail/LivePhotoPreview.kt`、`MainActivity`、`AndroidManifest.xml`、`AppNavHost`、`MainViewModel`、`MediaImporter`、`MediaOutput`、`DetailScreen`、`HistoryScreen`、`ConsentScreen`、`strings.xml`；core 新增 `LiveBridge.extractVideoTo`。
- `MainViewModel.scan` 增加完成回调队列，分享导入后的扫描完成时再切换「分享」筛选；`showShared` 只自动选中可转的分享项，缺配套视频的 vivo 实况保持未选中，方便点进详情补选。
- 版本号约定：以后每次更新至少递增 0.01 或 0.001（当前 2.1，下一步如 2.0.2/2.1.1 按实际范围确定），并同步 `versionCode`。

## 三、构建与真机验证结果（2026-12-20）

### 构建

- `tools/g.sh :core:test`：通过，25 个测试（新增 `extractVideoToFile`）。
- `tools/g.sh :app:assembleDebug` / `:app:assembleRelease`：通过；release 为正式签名 + R8 + 资源压缩。
- Manifest 权限：原有相册/通知/前台服务权限 + `INTERNET`（2.0.1 起，仅检查更新）；2.1 新增的 `image/*` / `video/*` 分享 intent-filter 不涉及新权限。versionCode 11、versionName 2.1。
- 最终 APK：`/sdcard/Download/DSH-Go/LiveBridge-2.1-release.apk`
  - SHA-256：`e8bdbfd7b0e3dd8e5b0da443d4c07ad831639310a6e6c74a24d82e063edbe186`

### 已真机验证

- 通过 Shizuku 将 2.1 release 覆盖安装到 vivo X100s Pro（Android 17）；`dumpsys package` 显示 `versionCode=11`、`versionName=2.1`。
- 升级后弹出同意版本 4 的新同意页（摘要包含分享/导入说明）；同意后进入相册。
- **真实系统相册分享**：在 vivo 相册打开一张动态照片，点分享 → 选「实况互通」，App 弹出「已导入 2 个文件」，扫描后自动切到相册的「分享」筛选，本次照片显示为「实况 · HDR · vivo」并已选中，底部出现「已选 1 张 · 可转 1 张 / 转换 1 张」。
- 用 `file://` 单文件分享意图冷启动 App，也能自动补出同名 MP4、导入 2 个文件并进入「分享」筛选（验证单文件自动配对与冷启动流程）。
- **用户复测（2026-12-20 晚）**：
  - 长按预览：整个按住期间仍是黑屏，SDR 原图页和 HDR 效果页都一样；说明“播放时切回默认色彩模式”没有解决问题，需换播放器/视图方案继续排查。
  - 应用内分享：全屏模式正常弹出系统分享面板；悬浮小窗模式下分享面板仍在应用窗口后面（改用 Activity 上下文后仍未解决）。
  - 系统分享菜单接收：用户确认没问题（导入 2 个文件并进入「分享」筛选）。

### 未验证 / 注意

- **长按预览仍黑屏**：需在下一轮换 `MediaPlayer + TextureView`（或其它能确认首帧渲染的方案）并验证，不要再仅改 HDR 色彩模式。
- **悬浮小窗模式下应用内分享面板层级未解决**：需继续排查或设计应用内兜底分享面板；全屏模式保持正常。
- **「补选实况视频」路径未真机验证**：MediaStore 与媒体库按实况 ID 都找不到配套 MP4 时才出现；可故意构造缺 MP4 的导入场景测试。
- 跨 App 分享接收只测了 vivo 相册和模拟 `file://` 单文件；其他文件管理器、微信/QQ 等分享来源未测。
- 分享到其他 App 后由对方处理，可能因目标 App 而对 JPG+MP4 双文件行为不同。
- 既有未验证项仍在：Android 10、部分照片授权边界、多文件/超大文件、完整批量回归、Baseline Profile 未在 2.1 重采。
- 应用商店上架材料未提交；2.1 截图/宣传图未拍。

## 四、已知限制

- 系统相册是否把实况作为单文件还是双文件分享取决于相册和目标 App；本 App 已兼容两种，单文件时尽力在媒体库/已扫描媒体里找配对文件，找不到仍需要用户补选同名 MP4。
- 实况预览按长按播放；公版内嵌视频首次播放需要提取到缓存，可能稍有延迟。实况视频本身是 SDR，与 HDR 静态图预览是两套显示。
- 检查更新仍依赖 Gitee 公开 API 和网络；完全离线模式下不可用。
- 2.1 仍不包含局域网互传、一镜到底和 iPhone HEIC+MOV 导入/导出。
