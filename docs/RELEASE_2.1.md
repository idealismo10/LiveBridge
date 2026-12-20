# 实况互通（LiveBridge）2.1 发布与交接说明

更新日期：2026-12-20

> 验证设备：vivo X100s Pro（型号 V2324HA），Android 17（SDK 37）。
> 最终交接步骤见 `docs/HANDOFF.md`。
>
> **状态：未发布，`v2.1` 标签未打。** 用户第一次复测发现长按预览仍全程黑屏、悬浮小窗下应用内分享面板仍在应用小窗后面；第二轮已换用 Media3 / ExoPlayer + TextureView、系统分享改为新任务启动并在未显示时自动退回应用内面板，同时新增「vivo 实况 + Ultra HDR 双文件」目标和可细分公版目标。**第二轮改动尚待用户真机复测**。

## 一、2.1 范围

2.1（`versionCode = 11`、`versionName = "2.1"`）包含：

1. **应用内分享**：详情页转换结果区和记录页每条记录新增「分享」；调用 Android 系统分享菜单分享转换输出。单文件用 `ACTION_SEND`，JPG + MP4 双文件用 `ACTION_SEND_MULTIPLE`；使用 MediaStore 输出 URI 和临时读权限，不需要 FileProvider 或新权限。悬浮小窗 / 分屏模式下改用新任务方式启动系统分享面板；若 1 秒内本应用窗口仍保有焦点（面板没有显示到前台），自动显示应用内分享面板兜底。全屏模式保持系统分享面板。
2. **实况照片长按预览**：详情页预览区显示「长按预览实况」提示；按住约 0.4 秒开始播放，松手或手指移动被翻页器接管时停止。vivo 实况直接播放配对的 MP4；公版 Motion Photo / Ultra HDR Motion 用 core 的 `LiveBridge.extractVideoTo` 把内嵌视频流式提取到 `cache/live_preview/` 后播放。第二轮改用 **Google 官方 AndroidX Media3 / ExoPlayer**，视频渲染到 **TextureView**（不再使用 VideoView / SurfaceView）；首帧前 TextureView 保持透明、继续显示下面的 SDR / HDR 静态图（只显示加载圈），等视频尺寸已知并设置好比例变换后再开始播放，避免黑屏和首次播放瞬间拉伸；准备、首帧、播放状态、错误写入应用专属外部目录 `Android/data/com.livebridge.hdr/files/live_preview.log`，4 秒内没有首帧会提示「视频没有渲染出画面」。退出详情、切换预览页或「清除记录和缓存」时释放/清理。
3. **系统分享菜单接收**：MainActivity 增加 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`（`image/*`、`video/*`）intent-filter。用户从系统相册/文件管理分享 JPG / MP4 到本 App 时，文件在用户同意隐私政策且主界面就绪后导入到应用私有 `files/imported`。单文件先按同目录同名找配套文件（`SharedMediaResolver`，拿不到相对路径时全局查唯一命中）；MediaStore 找不到时再用 `SharedMediaCompleter` 在已扫描媒体库里按实况 ID 找回同名 MP4 复制到导入目录。导入后切到相册的「分享」筛选，显示本次分享的 JPG 并自动选中可转文件，直接进入转换界面。
4. **补选实况视频**：单文件找不到配套文件时，详情页对导入的 vivo 实况 JPG 显示「补选实况视频」；用系统文件选择器选同名 MP4，通过 `MediaImporter.importTo` 复制到与 JPG 同目录同名的 `.mp4`（绕开 `ImportStore.allocate` 的冲突后缀），重新扫描并刷新详情。
5. **细分转换目标（第二轮新增）**：保留方向开关；在「vivo → 公版」下方新增「公版目标」下拉：
   - 自动（按源类型，默认，保持原有行为）；
   - 公版 Ultra HDR 实况单文件（仅 vivo 实况 + XDR，带配对视频）；
   - **vivo 实况 + Ultra HDR 双文件（新）**：仅 vivo 实况 + XDR；输出同名 `.jpg` + `.mp4`，JPG 主图熵编码、EXIF/ICC 原样，头部重建为标准 Ultra HDR（`hdrgm` XMP + MPF Primary/GainMap，用 vivo 高光蒙版合成增益图），末尾追加 vivo 最简实况尾块（沿用配对 MP4 的 28 字符实况 ID）；MP4 原样逐字节保留；
   - 仅 Ultra HDR 静态图（vivo XDR / vivo 实况 + XDR，丢弃实况，不需要配对视频）；
   - Motion Photo 单文件（vivo 实况类，丢弃 HDR）。
   相册「可转」筛选、已选可转计数、批量转换、详情页「会转成 / 不能转原因 / 兼容提示」都按当前目标判断。
6. **合规与同意**：隐私政策、用户协议和 App 内法务文本更新到 2.1（2026-12-20），补充系统分享接收、应用内分享、实况预览、导入缓存和新增的 Media3 / ExoPlayer 本地播放组件说明；同意版本 3 → 4，升级到 2.1 后需重新同意。2.1 没有新增权限（INTERNET 仍仅用于用户主动检查更新），新增第三方组件 AndroidX Media3 / ExoPlayer（用于本地播放实况，不统计、不联网），网络行为不变，仍可完全离线。
7. **分享接收诊断（第二轮）**：系统分享进来时把 Intent、URI、配套解析、导入结果、扫描匹配和 `showShared` 的形态/目标/选中数量写入 `Android/data/com.livebridge.hdr/files/share_debug.log`；如果导入的照片在当前公版目标下都不能转，会弹出提示（已导入，但当前公版目标下不能转换）。这份日志用于排查「相册 → 应用」分享失效。

## 二、实现说明

- 新增/修改文件：`data/ShareInbox.kt`、`data/SharedMediaResolver.kt`、`data/SharedMediaCompleter.kt`、`ui/detail/LivePhotoPreview.kt`、`ui/share/SharePanel.kt`、`platform/ShareDebug.kt`、`MainActivity`、`AndroidManifest.xml`（含 `<queries>` 分享目标查询）、`AppNavHost`、`MainViewModel`、`MediaImporter`、`MediaOutput`、`DetailScreen`、`HistoryScreen`、`ConsentScreen`、`AppSettings`（ForwardTarget）、`GalleryScreen`、`strings.xml`；core 新增 `LiveBridge.extractVideoTo`、`Target.VIVO_PAIR_ULTRA_HDR`、`ScanItem.vivoLiveUltraHdrTarget`，修复 `VivoTail.parse` 的 cameralbum 偏移（原来 `cameralbumId` 恒为 null）。
- `app/build.gradle.kts` 新增依赖 `androidx.media3:media3-exoplayer:1.11.1`（Google 官方）；第三方许可已同步 `docs/THIRD_PARTY.md` 和根目录 `NOTICE`。
- 版本号约定：以后每次更新至少递增 0.01 或 0.001（当前 2.1，下一步如 2.0.2/2.1.1 按实际范围确定），并同步 `versionCode`。

## 三、构建与真机验证结果（2026-12-20）

### 构建

- `tools/g.sh :core:test`：通过，27 个测试（新增 `extractVideoToFile`、`convertVivoLiveHdrToVivoPairUltraHdr`、`vivoPairUltraHdrRequiresHdrAndVideo`）。
- `tools/g.sh :app:assembleDebug` / `:app:assembleRelease`：通过；release 为正式签名 + R8 + 资源压缩。
  签名方案：APK Signing Block 同时包含 **v2 + v3**（`apksigner verify --min-sdk-version 24 --max-sdk-version 27` 显示 v2 验证通过，
  API 29+ 显示 v3 验证通过）；v1 关闭（minSdk 29 不需要）；v3.1 只在密钥轮转时才有意义，v4 仅用于 adb 增量安装，均未启用。
  签名证书不变（SHA-256 `8582c4aa90728fdaf9f76612fd91da41aae13ddbf95a596f6250d50c02d0367c`），可覆盖安装旧版。
- Manifest 权限：原有相册/通知/前台服务权限 + `INTERNET`（2.0.1 起，仅检查更新）；2.1 新增的 `image/*` / `video/*` 分享 intent-filter 和 `<queries>` 不涉及新权限。versionCode 11、versionName 2.1。
- 第二轮 release APK：`/sdcard/Download/DSH-Go/LiveBridge-2.1-release.apk`（大小约 3.87 MB）
  - SHA-256：`07e160b3d2028fadb9f0d6a1605babd4cfb0502c1b481312a40835eef9bfe6d5`

### 第二轮之后的修复（2026-12-20 晚）

- **修复长按预览闪退**：`AspectTextureView` 上的 `setBackgroundColor(TRANSPARENT)` 在 Android 的 TextureView 上会抛
  `UnsupportedOperationException: TextureView doesn't support displaying a background drawable`（用户 21:24 真机复现，
  CrashLogger 已记录）；已去掉该调用，只保留 `isOpaque=false`。另给「等视频尺寸再开播」加了 250ms 兜底，避免个别视频不回报尺寸时卡在加载圈。
- **分享到应用**：日志确认 21:25 的分享实际已导入 2 个文件（`IMG_20260715_194522_HDR_LIVE (4).jpg/.mp4`），扫描也匹配到，
  只是它是已经转好的标准 Ultra HDR（`skip=ALREADY_STANDARD`），当前目标下不可再转，所以没有自动选中；现在会在这种
  情况下提示「已导入，但当前公版目标下不能转换」。随后用户确认分享恢复正常。

### 已真机验证（第一轮）

- 通过 Shizuku 将 2.1 release 覆盖安装到 vivo X100s Pro（Android 17）；`dumpsys package` 显示 `versionCode=11`、`versionName=2.1`。
- 升级后弹出同意版本 4 的新同意页；同意后进入相册。
- **真实系统相册分享**：在 vivo 相册打开一张动态照片，点分享 → 选「实况互通」，App 弹出「已导入 2 个文件」，扫描后自动切到相册的「分享」筛选，本次照片显示为「实况 · HDR · vivo」并已选中，底部出现「已选 1 张 · 可转 1 张 / 转换 1 张」。
- 用 `file://` 单文件分享意图冷启动 App，也能自动补出同名 MP4、导入 2 个文件并进入「分享」筛选。
- **用户第一次复测（2026-12-20 晚）**：
  - 长按预览：整个按住期间仍是黑屏，SDR 原图页和 HDR 效果页都一样。
  - 应用内分享：全屏模式正常弹出系统分享面板；悬浮小窗模式下分享面板仍在应用窗口后面。
  - 系统分享菜单接收：用户确认没问题。

### 待用户第二批复测（本轮改动）

- 安装 `/sdcard/Download/DSH-Go/LiveBridge-2.1-release.apk`（覆盖安装，同签名）。
- 长按预览：vivo 实况（SDR/HDR 页都试）与公版内嵌视频；松手、翻页、退出是否停止；黑屏时查看是否出现错误提示，并反馈 `Android/data/com.livebridge.hdr/files/live_preview.log`（或直接反馈错误文案）。
- 小窗分享：悬浮小窗内点「分享」，确认系统分享面板是否显示；如果显示的是应用内分享面板，说明系统面板 1 秒内没到前台（日志 `share_debug.log`），顺便反馈所选目标 App 是否能收到文件。
- 新目标：相册顶部「vivo → 公版」→「公版目标」选「vivo 实况 + Ultra HDR 双文件」，选一张 vivo 实况 + XDR 照片转换；检查输出同名 `.jpg` + `.mp4`（文件名带 `_HDR_LIVE`），vivo 相册是否仍识别为实况、支持 Ultra HDR 的设备/相册能否看到 HDR，MP4 是否与原件一致（可用文件大小核对）。
- 其他子目标：公版 Ultra HDR 实况单文件、仅 Ultra HDR 静态图、Motion Photo 单文件、自动的「可转」计数和详情页「会转成 / 不能转」提示。

### 未验证 / 注意

- **第二轮改动尚未真机验证**：长按预览（Media3 + TextureView）、悬浮小窗系统分享新任务启动与兜底面板、细分目标 UI 和新双文件目标。
- **「补选实况视频」路径未真机验证**：MediaStore 与媒体库按实况 ID 都找不到配套 MP4 时才出现；可故意构造缺 MP4 的导入场景测试。
- 跨 App 分享接收只测了 vivo 相册和模拟 `file://` 单文件；其他文件管理器、微信/QQ 等分享来源未测。
- 新双文件目标：无法在本机预判 vivo 相册对「标准 Ultra HDR JPG + vivo 实况尾块」的识别情况；MP4 原样保留，JPG 与 MP4 的实况 ID 保持一致；若 vivo 相册不识别或 HDR 不显示，按复测结果调整尾块位置/内容。
- 既有未验证项仍在：Android 10、部分照片授权边界、多文件/超大文件、完整批量回归、Baseline Profile 未在 2.1 重采。
- 应用商店上架材料未提交；2.1 截图/宣传图未拍。

## 四、已知限制

- 系统相册是否把实况作为单文件还是双文件分享取决于相册和目标 App；本 App 已兼容两种，单文件时尽力在媒体库/已扫描媒体里找配对文件，找不到仍需要用户补选同名 MP4。
- 实况预览按长按播放；公版内嵌视频首次播放需要提取到缓存，可能稍有延迟。实况视频本身是 SDR，与 HDR 静态图预览是两套显示。
- 悬浮小窗分享：系统分享面板的启动方式和层级由系统和 OEM 决定；本 App 已优先尝试新任务方式，并在未显示到前台时自动提供应用内分享面板兜底。
- 检查更新仍依赖 Gitee 公开 API 和网络；完全离线模式下不可用。
- 2.1 仍不包含局域网互传、一镜到底和 iPhone HEIC+MOV 导入/导出。
