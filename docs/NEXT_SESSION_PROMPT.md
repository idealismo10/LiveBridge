你是「实况互通」安卓 App 的开发助手。先读 /root/workspace/LiveBridge/docs/HANDOFF.md、docs/NEXT_VERSION.md、docs/RELEASE_2.1.md（如尚未创建，以 HANDOFF 为准；最新验证结果以 HANDOFF / RELEASE_2.1 为准）、docs/RELEASE_2.0.1.md 和 docs/RELEASE_2.0.md，再动手。

## 背景

用户是 vivo X100s Pro（型号 V2324HA，Android 17 / SDK 37）用户，没有电脑。App 把 vivo 老机型的实况照片（JPG+MP4 双文件）和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。实况要能来回转；vivo XDR 只单向转 Ultra HDR，公版 Ultra HDR 实况转回 vivo 双文件时保留原公版 Ultra HDR。

1.0（2026-12-20）已发布（标签 v1.0）。
1.1（2026-12-20）已发布（标签 v1.1）：正式签名 + R8 + 联系邮箱、预测性返回、转换前兼容提示、Baseline Profile。
2.0（2026-12-20，标签 v2.0）：系统照片选择器免权限导入 + 应用商店上架材料；versionCode = 9。包含修复：公版 HDR 实况转 vivo 双文件保留原 Ultra HDR 增益图。真机验证见 docs/RELEASE_2.0.md。
2.0.1（已发布，versionCode = 10，versionName "2.0.1"）：相册排序、设置 → 高级 的「高级功能说明」链接（docs/ADVANCED.md）、设置 → 关于 文案重写、应用内「检查更新」、完全离线模式、隐私政策/协议更新到 2.0.1（同意版本 2 → 3）、新固件 vivo 原片 version=2200 误判修复、HDR 判定阈值（maxGain）修复。新增 INTERNET 权限（仅检查更新），可完全离线；未新增第三方 SDK。2.0.1 的真机验证记录见 docs/RELEASE_2.0.1.md。
2.1（当前版本，versionCode = 11，versionName "2.1"，**尚未打 v2.1 标签、未发布**）：应用内「分享」（详情页转换结果区 / 记录页）、实况照片长按预览、从系统分享菜单接收 JPG / MP4（单文件自动找同名配套、找不到时详情页「补选实况视频」）、分享导入后进入「分享」筛选转换界面、隐私政策/协议更新到 2.1（同意版本 3 → 4）。2.1 没有新增权限（INTERNET 仍仅检查更新）；第二轮新增 Google 官方 AndroidX Media3 / ExoPlayer 用于本地播放实况预览（不统计、不联网），网络行为不变、仍可完全离线。第一轮复测长按预览全程黑屏、悬浮小窗分享面板在窗口后面；第二轮已改用 Media3 / ExoPlayer + TextureView、系统分享新任务启动 + 应用内面板兜底，并新增细分转换目标与「vivo 实况 + Ultra HDR 双文件」目标。当前 core 27 个测试通过、debug / release 构建通过；**第二轮改动尚待用户真机复测**；系统相册分享接收已验证可用。详见 docs/HANDOFF.md 和 docs/RELEASE_2.1.md。

用户明确决定：一镜到底（SharedViewKit）和局域网互传（LocalSend 兼容）及续传/校验延后，2.0 最终包没有这些功能、没有网络权限、没有新增第三方 SDK（历史事实；2.0.1 起新增检查更新和 INTERNET 权限）。

## 最新用户复测与下一轮任务（2026-12-20 晚，主代理必须在新对话处理）

用户已在真机复测安装在手机上的 2.1 APK（SHA-256 `e8bdbfd7b0e3dd8e5b0da443d4c07ad831639310a6e6c74a24d82e063edbe186`），结果：

1. **实况长按预览：整个按住期间一直黑屏，SDR 原图页和 HDR 效果页都是。** 之前把视频播放时窗口切回默认色彩模式并提前 `start()` 的修复没有解决问题。不要把它归因于性能：视频只有 2 秒、1080p H.264（5 MB，yuvj420p 全范围），系统自带播放器能正常播放。下一步重点排查播放器/视图层：考虑把 `VideoView`（SurfaceView）换成 `MediaPlayer + TextureView`（或其它能确认首帧已渲染的实现），并在 onPrepared / onError / 首帧渲染时记录状态（可临时写到 App 私有文件或用界面提示，不要依赖 logcat）；需同时验证 vivo 配对 MP4 与公版内嵌视频提取后播放、松手/切页/退出释放、SDR/HDR 两个页签。保持现有“长按预览实况”交互和无需新依赖的约束。
2. **应用内分享：全屏模式下正常弹出系统分享面板；悬浮小窗模式下分享面板仍落在应用小窗后面。** 现有实现已由 Activity 上下文调用 `Intent.createChooser` 且不加 `FLAG_ACTIVITY_NEW_TASK`，仍无法覆盖自由小窗。需要决定方案：尝试其它启动方式/flag，或设计应用内分享面板兜底，或与用户确认作为系统小窗限制接受（不要默默跳过）。全屏行为必须保持。
3. **系统分享菜单接收用户已确认没问题**：vivo 相册分享动态照片会导入 2 个文件并进入「分享」筛选；保持现有 `ShareInbox` + `SharedMediaResolver` + `SharedMediaCompleter` + `showShared` 流程。
4. **新功能需求（用户原话）**：“应当可以把 vivo livephoto+vivoXDR 的动图转为 vivo livephoto+Ultra HDR，选项应更为细分，要进一步考虑用户需求。”
   - 需要把 vivo 实况 + XDR 的 **双文件（JPG+MP4）** 转成 **仍保留 vivo 实况配对（JPG+MP4），但 JPG 是标准 Ultra HDR（ISO 21496-1 增益图）** 的目标。技术上可参考现有 `Converter.reverseToVivoPair` / 正向 `GainMap.synthesize`：主图熵编码原样、重建标准 XMP/MPF（Primary+GainMap）、用 vivo 高光蒙版合成 Ultra HDR 增益图，然后追加 vivo 最小实况尾块（必要时沿用 MP4 的 28 字符实况 ID；MP4 原样保留），输出同名 `.jpg` + `.mp4`。需要设计新 `Target`（例如 `VIVO_PAIR_ULTRA_HDR`/命名自定）、`ScanItem` 目标判定、转换/校验/历史/详情 UI 支持，并加 core 测试与真机验证（vivo 相册是否仍识别为实况、标准 Ultra HDR 设备能否看到 HDR）。
   - “选项更细分”：当前只有 `Direction`（vivo→公版 / 公版→vivo）且 `targetFor` 自动决定目标；需要改成/增加更明确的目标选择（按源类型提供可选目标）。建议候选：vivo 实况+XDR → ① 公版 Ultra HDR 实况单文件（现状）② vivo 实况+Ultra HDR 双文件（新需求）③ 仅 Ultra HDR 静态图；vivo 实况无 XDR → Motion Photo 单文件 / 其它合理目标；vivo XDR 静态 → Ultra HDR；公版 Motion Photo / Ultra HDR 实况 → vivo 双文件（保留 Ultra HDR）等。先和用户确认目标清单/命名/默认值，再实现 UI（考虑批量混合选择时如何展示与选择）。
5. 新对话完成上述修复/功能后：跑 `core:test`、debug/release 构建、安装并**给出清晰的用户测试步骤**（用户明确说“测试由我实操，我测试的效率更高，你给我下命令就行”，不要反复替用户操作界面测试）；用户确认后再打 `v2.1` 标签（或按用户确认的版本号）并更新文档/Release。

## 环境

- 工程在 /root/workspace/LiveBridge，构建只能用 `tools/g.sh <task>`（手机内存只够一个 Gradle）。
- bash 工具要加 `sandbox_permissions: "danger-full-access"`。子代理没有提权资格，只能改文件，编译测试由你来做。
- 手机操控：`mcp__phone__android_shell` 已连 Shizuku。几个坑：
  - DSH 的「防拉起服务 / 正在看屏幕」悬浮窗会抢前台、吃掉点击，界面自动化经常被打断；
    读屏能读时用 `mcp__phone__tap`；读屏读不到时可以 `mcp__phone__android_shell` 里 `screencap` 拉图看坐标，再 `input tap`（当前屏幕 1260×2800，mcp 缩略图 585×1300，要按比例换算）。
  - 系统照片选择器、系统权限页会隐藏无障碍内容；系统照片选择器可以用截图 + `input tap` 操作。第一次打开可能有「安全访问照片与视频」提示，点右上角 X 关闭。
  - 验证权限流程别用 `pm grant / pm revoke`（系统状态会不一致），走系统设置 UI；打开本 App 权限页：
    `am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d 'package:com.livebridge.hdr'`，再点「照片与视频」。
  - `logcat` 在这个 shell 里读不到 App 的日志；需要诊断时让 App 写文件。
  - 安装：APK 先放 `/sdcard/Download/DSH-Go/`，用 `mcp__phone__android_shell` 的 `cp ... /data/local/tmp/lb.apk`，再后台 `setsid nohup sh -c 'pm install -r /data/local/tmp/lb.apk > /data/local/tmp/install.log 2>&1; echo $? > /data/local/tmp/install.done' &`；`pm install` 常超过 60 秒，别复用旧的 done 文件（先 `rm -f`）。
- 样本在 /sdcard/DCIM/Camera（只读，不要改动用户照片）。测试输出默认在 /sdcard/DCIM/LiveBridge。
- 用户可能同时在用手机；界面状态会被打断。

## 2.1 交接要点（2.0.1 保留内容一并列出）

1. **版本 / 签名**：当前 `versionName = "2.1"`、`versionCode = 11`（尚未打 `v2.1` 标签、未发布）；正式签名密钥备份在 `/sdcard/Download/DSH-Go/LiveBridge-signing/`，`signing.properties` 不入库；release 包在 `app/build/outputs/apk/release/app-release.apk`，当前第二轮 release APK 为 `/sdcard/Download/DSH-Go/LiveBridge-2.1-release.apk`（SHA-256 以 docs/RELEASE_2.1.md 为准；第一轮已安装包 SHA-256 `e8bdbfd7b0e3dd8e5b0da443d4c07ad831639310a6e6c74a24d82e063edbe186`）。2.0.1 的发布包（`LiveBridge-2.0.1-release.apk`）与 2.0 的包（`/sdcard/Download/DSH-Go/LiveBridge-2.0-release.apk`，SHA-256 见交接目录 `2.0-release-SHA256.txt`）为历史版本。版本号约定：以后每次更新至少递增 0.01（或 0.001）来体现更新，并同步 `versionCode`。
2. **相册排序**：`data/GallerySort.kt`（时间优先取文件名里的相机时间戳，取不到用文件修改时间；名称 / 大小比较器）；`AppSettings.sort` 持久化，默认 `TIME_DESC`；相册页顶部「排序」下拉（`GalleryScreen`）支持时间 / 名称 / 大小共 6 种。
3. **检查更新与网络权限**：`data/UpdateChecker.kt` 只在用户主动点击时用 HTTPS GET 访问 `https://gitee.com/api/v5/repos/idealismo10/LiveBridge/releases/latest`，解析最新发行版并用 `VersionCompare` 与当前版本比较；有新版时弹窗可跳转 Gitee 下载 APK（优先 assets 里的 APK）或发行版页面。`AndroidManifest.xml` 新增 `INTERNET` 权限；不发送照片、账号等用户数据，除主动点击外不发起网络请求。
4. **完全离线模式**：`AppSettings.offlineMode`（默认关闭）+ 设置 → 关于 的开关；开启后不发起任何网络请求，「检查更新」不可用（`UpdateRow` 禁用）。检查更新入口在设置 → 关于。
5. **高级功能说明与文案**：设置 → 高级 新增 GitHub / Gitee 链接，指向 `docs/ADVANCED.md`（介绍隐藏的 HDR 标定参数和实验开关）；设置 → 关于 的介绍文案按 README 重写（`strings.xml` 的 `settings_about_desc`）。
6. **合规 / 同意版本**：`docs/PRIVACY.md`、`docs/TERMS.md`、`res/values/strings_legal.xml` 已同步 2.1（更新日期 2026-12-20）；因新增分享导入 / 应用内分享的数据处理场景，`ConsentState.CURRENT_VERSION = 4`（3 → 4），升级到 2.1 后需重新同意（2.0.1 的 2 → 3 见历史记录）。2.0 的「不联网、无网络权限」保留为历史事实；2.0.1 起权限含 INTERNET（仅检查更新），可完全离线；2.1 未新增权限；第二轮补充了 AndroidX Media3 / ExoPlayer 本地播放组件说明（2.1 未发布，同意版本保持 4）。
7. **修复：Probe / 扫描缓存**：`core/src/main/kotlin/com/livebridge/core/Probe.kt` 不再用尾块 `version == 2200` 判断相册编辑副本，改为按相册编辑字段（`EDIT_KEYS`）判断；新固件 vivo 相机原片的 2200 尾块不再被误判。`data/ScanCache.kt` 的缓存文件名换成 `scan_cache_v2.json`，旧缓存不再命中并强制重扫。测试：`probeCameraOriginalWithVersion2200IsNotEditCopy`、`probeGalleryEditWithVersion2200IsStillSkipped`。
8. **修复：HDR 判定阈值**：`AppSettings.minMaxGain` 经 `toHdrParams()` 写入 `HdrParams.minMaxGain`，由 `HdrModel.hasVisibleHdr` 判定（`maxGain > 0 && maxGain >= minMaxGain`）；此前设置里的阈值没有真正传进 HDR 判定，现在会生效；`maxGain ≤ 0` 永远不算 HDR。
9. **测试 / 依赖**：2.0.1 core 测试从 20 个增加到 24 个；2.1 从 24 个增加到 27 个（新增 `extractVideoToFile`、`convertVivoLiveHdrToVivoPairUltraHdr`、`vivoPairUltraHdrRequiresHdrAndVideo`），当前 27 个全部通过；第二轮新增第三方组件 Google 官方 AndroidX Media3 / ExoPlayer 1.11.1（仅本地播放实况，不统计、不联网）。
10. **照片选择器导入（2.0 保留）**：`data/ImportStore.kt` + `data/MediaImporter.kt`，文件流式复制到应用私有 `files/imported`；`GalleryAccess.IMPORT_ONLY` 支持无权限只扫导入目录；`ScanCache.scanFiles` 按「同目录 + 同名 base」配对。设置 →「隐私与数据」→「清除导入的文件」调用 `ImportStore.clear` 并让相册重新扫描。相册页顶部「导入」按钮可进入弹窗选「从相册选择」或「从其它文件夹导入」。
11. **反向转换保留 HDR（2.0 保留）**：`Converter.reverseToVivoPair` 在公版 Ultra HDR 实况转 vivo 双文件时保留原公版增益图并重建主图 XMP/MPF（Primary+GainMap），末尾追加 vivo 最小实况尾块；不生成 vivo XDR。测试 `reverseHdrMotionPhotoToVivoPairKeepsUltraHdr` / `reversePlainMotionPhotoToVivoPairStillWorks`。
12. **一镜到底（已移出 2.0，仍未实现）**：2.0 开发过程中曾接入 SharedViewKit（AAR、独立 `DetailActivity` / `DetailTransition`），用户收尾时决定放到下个版本，最终包已全部移除；详情页恢复 1.1 的 Compose 覆盖层 + `OnBackPressedCallback` 预测性返回。2.0 / 2.0.1 没有 `app/libs`。
13. **应用内「分享」（2.1）**：详情页转换结果区新增「分享」按钮，记录页每条记录新增「分享」；用 Android 系统分享菜单（`Intent.createChooser`）分享输出文件；单文件用 `ACTION_SEND`，JPG + MP4 双文件用 `ACTION_SEND_MULTIPLE`；通过 MediaStore 输出 URI + 临时读权限（`FLAG_GRANT_READ_URI_PERMISSION`），不需要 FileProvider 或新权限。相关文件：`MediaOutput`、`DetailScreen`、`HistoryScreen` 等。
14. **实况照片预览（2.1）**：详情页预览区长按预览（按住播放、松手停止）；vivo 实况直接播放配对 MP4，公版 Motion Photo / Ultra HDR Motion 用 core 新增的 `LiveBridge.extractVideoTo` 把内嵌视频流式提取到应用缓存 `cache/live_preview/` 后再播放；第二轮改用 Google 官方 AndroidX Media3 / ExoPlayer 渲染到 TextureView（不再用 VideoView），退出详情或切换预览页自动停止；「清除记录和缓存」同时清理 `live_preview`。诊断日志写到 `Android/data/com.livebridge.hdr/files/live_preview.log`。新增 `ui/detail/LivePhotoPreview.kt`，新增依赖 `androidx.media3:media3-exoplayer:1.11.1`。
15. **系统分享菜单接收与补选（2.1）**：MainActivity 新增 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`（`image/*`、`video/*`）intent-filter；收到后放 `data/ShareInbox.kt`，同意隐私政策且主界面就绪后由 AppNavHost 导入。导入前用 `data/SharedMediaResolver.kt` 尝试补出同名配套文件：单张 JPG 找同目录同名 MP4、单张 MP4 找同名 JPG；拿不到相对路径时按文件名全局查，只有唯一命中才采用。找到后一起用现有 `MediaImporter` 导入到应用私有 `files/imported`，再扫描并切到相册的「分享」筛选、显示本次分享的 JPG 并自动选中可转文件；MediaStore 找不到时用 `SharedMediaCompleter` 在已扫描媒体库里按实况 ID 找回同名 MP4；只导入到视频且没找到 JPG 时提示用户同时选同名 JPG + MP4。单文件找到同名配套失败时，详情页对导入的 vivo 实况 JPG 显示「补选实况视频」：点「选择 MP4」用系统文件选择器选同名 MP4，用 `MediaImporter.importTo` 直接复制到与 JPG 同目录同 base 的 `.mp4` 路径（绕开 `ImportStore.allocate` 的冲突后缀，否则配不上），再重新扫描并刷新详情；找不到 / 没权限时才出现这个入口。
16. **2.1 新增 / 修改文件**：新增 `data/ShareInbox.kt`、`data/SharedMediaResolver.kt`、`data/SharedMediaCompleter.kt`、`ui/detail/LivePhotoPreview.kt`；修改 MainActivity / AndroidManifest / AppNavHost / MainViewModel / MediaImporter / MediaOutput / DetailScreen / HistoryScreen / ConsentScreen 等。core 新增 `extractVideoToFile` 测试。

## 验证状态

- 2.1 第一轮已覆盖安装到用户手机；第二轮 core 27 个测试通过、debug / release 构建通过；系统相册分享接收已验证可用（导入 2 个文件并进入「分享」筛选）。第一轮复测未通过项：长按预览全程黑屏（SDR/HDR 都是）；应用内分享在悬浮小窗模式下分享面板在应用小窗后面（全屏正常）。**第二轮已改用 Media3 / ExoPlayer + TextureView、系统分享新任务启动 + 应用内面板兜底，并新增细分目标与新双文件目标，待用户第二批复测**。以 `docs/HANDOFF.md`、`docs/RELEASE_2.1.md` 为准，不要把未解决项写成已通过。
- 2.0.1 的真机验证记录见 docs/RELEASE_2.0.1.md（历史）。
- 2.0 历史真机验证记录见 docs/RELEASE_2.0.md（覆盖安装 1.1、重新同意、关于页版本、完整扫描、详情页打开/返回、照片选择器导入、清除导入文件、公版 HDR 实况反向转换等）。
- 2.1 剩余待验证 / 待修：长按预览黑屏（重点，见上）、悬浮小窗模式下应用内分享面板层级；已验：覆盖安装、同意版本 4、系统相册单文件分享自动补齐同名 MP4 并进入「分享」筛选、应用内分享全屏模式。补选实况视频缺视频路径、其它分享来源、Android 10 / 部分授权边界仍待验证。
- 2.0.1 既有待验证 / 补验项：相册排序（各方式、持久化、时间优先文件名时间戳）、检查更新（有新版 / 已是最新 / 失败 / 跳转下载）、完全离线模式（不联网且检查更新不可用）、升级后重新同意（版本 3）、新固件 vivo 原片 `version=2200` 的识别与相册编辑副本跳过、`scan_cache_v2.json` 强制重扫、HDR 判定阈值（maxGain）生效及 `maxGain ≤ 0` 不算 HDR。
- 既有未验证 / 待办：Android 10、无系统照片选择器 / GMS 的设备、多文件 / 取消 / 超大文件 / 存储不足、全新安装首启同意、完整批量回归；Baseline Profile 仍是 1.1 采集的，2.0 / 2.0.1 未重采；应用商店尚未提交，截图 / 宣传图未拍，账号 / 实名 / 软著备案 / 提交由用户完成。详见 docs/RELEASE_2.0.md 与 docs/HANDOFF.md。

## 下一版本候选

- **新需求：转换目标细分 + vivo livephoto+XDR → vivo livephoto+Ultra HDR**（用户 2026-12-20 晚提出，下一轮优先）：保留 vivo 双文件实况配对，同时把 JPG 换成标准 Ultra HDR 增益图；并把当前“方向切换 + 自动目标”扩展为可按源类型选择更细目标。详见上方“最新用户复测与下一轮任务”第 4 条。
- **2.1 遗留修复（下一轮最优先）**：实况长按预览黑屏（改用/排查 TextureView+MediaPlayer 等，不要再只改 HDR 色彩模式）；悬浮小窗模式下应用内分享面板被小窗遮住（全屏正常）。
- 一镜到底（SharedViewKit）：用户已明确延后。2.0 开发时验证过 Demo/AAR（app/libs/sharedview-kit-1.0.0.5.aar，参考 `/root/workspace/tmp/SharedViewDemo/`），协议 100；AAR 是闭源，R8 规则随 AAR，需要重新接入并评估设备回退。不要以为 2.0 / 2.0.1 最终包含它。
- 局域网互传（LocalSend 兼容）+ 传输续传与 SHA-256 校验：用户已明确延后；草稿在 `/root/workspace/tmp/share-draft/`（未进 git、未编译，约 1600 行，需要 NanoHTTPD/OkHttp/BouncyCastle、INTERNET/组播权限和前台服务，隐私政策需重新同意）。不要以为 2.0 / 2.0.1 已做。
- iPhone 实况（HEIC+MOV）导入/导出（未选）。
- 应用商店实际提交（流程为主，用户操作）。
- 2.1 新增功能和既有未验证项的补验（Android 10、不支持设备的降级、选择器边界情况、分享 / 预览 / 系统分享接收 / 补选实况视频、检查更新 / 离线模式等）。

## 规则

- core 是纯 Kotlin/JVM，不依赖 Android；平台能力通过注入（`DecodeCheck.delegate`、`GrayJpeg.delegate`、`PixelDecoder`）。
- 所有文件 IO 流式，不把整张 JPEG / MP4 读进内存；绝不改动源文件。
- 不要自己写 JPEG 编码器 / DCT——已经踩过这个坑。
- 有蒙版就完全按蒙版算，蒙版 = 0 就是不提亮；不要把「蒙版 = 0」当成「没有蒙版」。
- 改完 core 跑 `tools/g.sh :core:test`（27 个测试必须全过）。
- 每改一处都要在真机上验证到「用户能看见的结果」，不要只看编译通过或日志。
- **用户最新偏好：测试由用户实操**（用户原话“测试由我实操吧，我测试的效率更高，你给我下命令就行”）。改完、构建并覆盖安装后，给用户清晰的测试步骤和预期结果，等用户反馈；不要自己反复用 mcp 点击/分享/长按刷测试。必要的构建检查、安装和读取用户主动给出的复测结果可以做。
- 验证权限流程时别用 `pm grant / pm revoke` 改权限，走界面。
- 改完提交并推到 GitHub 和 Gitee（远端 `origin` / `gitee`；Gitee 走 HTTPS + `~/.git-credentials`，GitHub 走 `~/.ssh/config` 里的密钥）。
- 2.1 第二轮新增 Google 官方 AndroidX Media3 / ExoPlayer（仅本地播放实况）；后续若重新接入 SharedViewKit，注意其闭源 AAR 的 R8 consumer 规则。
- 2.0 已验证的提交/标签：`v2.0`；2.0.1 已发布，标签 `v2.0.1`。当前 `main` 最新提交是 2.1（提交 `288f88d` 加文档更新），**v2.1 标签尚未打、尚未发布**；新对话修完用户复测问题后再打 `v2.1`。如果直接给用户安装的新构建算一次更新，按用户约定版本号要递增（如 2.1.1，并同步 `versionCode`），先和用户确认。不要把未完成的真机验证写成已通过。
- 写文档和法务文本时区分历史与现状：2.0 的「不联网、无网络权限」是历史事实；2.0.1 起有 INTERNET 权限（仅主动检查更新），可开启完全离线模式；2.1 没有新增权限，同意版本为 4。
