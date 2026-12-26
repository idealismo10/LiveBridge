# 版本计划

> 2026-12-20 整理。最初是「下版本需求（v0.2）」；用户定为 **1.0 = 上架优先**：
> 合规 + 导航条适配 + 稳定性 / 性能 / 无障碍，互传和 Android 新特性放到 1.1。
> 1.0 的代码在 2026-12-20 写完，真机验证情况见 `HANDOFF.md`。
> 2026-12-20 更新：1.1 的范围定为「正式签名 + R8 + 联系邮箱」加上用户选中的
> 「预测性返回手势 + 转换前兼容提示 + Baseline Profile」；没选中的功能排进 2.0。
> 2026-12-20 晚：2.0.1 已实现：相册排序、检查更新与完全离线模式、高级功能说明链接、
> HDR 判定阈值修复和新固件扫描修复；详见下面 2.0.1 小节。
> 2026-12-20 晚：2.1 代码已实现、覆盖安装并发布（当前版本 2.1，versionCode 11，标签 v2.1）；
> 系统相册分享已验证。第一轮复测长按预览黑屏、悬浮小窗分享面板被遮挡；第二轮改用
> Media3 / ExoPlayer + TextureView、系统分享新任务启动 + 应用内面板兜底，并实现
> vivo livephoto+XDR → vivo livephoto+Ultra HDR 新目标与公版目标细分已发布；用户确认长按预览可用，仍有轻微首次延迟/变形。
> 2026-12-24：2.4 代码已实现（待真机验证）：记录页批次文件夹内的「原文件」索引与删除（不移动原片，按转换记录索引；
> 应用内二次确认 + Android 系统删除确认；Android 10 逐个授权；不新增权限）。版本号 2.4（versionCode 14），
> 同意版本 4 → 5；详见 `docs/RELEASE_2.4.md`。用户反馈里同一条的第 2 点（文件时间对齐 EXIF）已在 2.3 完成。
> 2026-12-24：2.4 已发布（`v2.4` 标签、Gitee / GitHub Release），联系邮箱更新为 idealismo10@163.com；详见 `docs/RELEASE_2.4.md`。
> 2026-12-27：2.5 代码已实现（**未真机验证、未发布**）：界面重写 + 一镜到底（自绘转场，不引入 SharedViewKit）；
> 版本号 2.5（versionCode 15），同意版本保持 5；详见 `docs/UI_NOTES.md`、`docs/RELEASE_2.5.md`。

## 1.0 已实现（2026-12-20）

### 合规必改（影响上架和审核）

| # | 项 | 做法 |
|---|---|---|
| 1 | 隐私政策、用户协议、首启同意 | `docs/PRIVACY.md`、`docs/TERMS.md`；App 内全文在 `res/values/strings_legal.xml`；首启同意页 `ui/consent/ConsentScreen.kt`，未同意不创建 ViewModel、不扫描 |
| 2 | 权限申请规范化 | 说明页 → 说明弹窗 → **一次只申请一个**权限；拒绝后 48 小时内不再索权（`data/PermissionPrefs.kt`），只能去系统设置 |
| 3 | 部分照片授权 | `ui/gallery/GalleryPermission.kt` 区分 FULL / PARTIAL / NONE；PARTIAL 只信 MediaStore，列出用户选中的照片 |
| 4 | 撤回同意和清除数据 | 设置页「隐私与数据」：政策全文、清除记录和缓存、去系统权限设置、撤回同意 |

### 六个维度里的其它差距

| # | 维度 | 做法 |
|---|---|---|
| 5 | 安全 | 备份规则已加（只备份设置和同意状态）。**签名和 R8 没做**：用户决定 1.0 先继续出 debug 包，上架时再弄（已在 1.1 补上） |
| 6 | 兼容性 | minSdk 保持 29；Android 10 上目录列不出来时改用 MediaStore 按路径列（`ScanRepository.scanFull`）。没有 Android 10 真机，未验证 |
| 7 | 兼容性 | 详情页预览高度自适应、宽屏限宽 720dp 居中。没有折叠屏 / 平板真机，未验证 |
| 8 | 稳定性 | 主图解码长边 4096 → 2048（单张约 57 MB → 14 MB）；并发按内存决定（低内存机 1，否则 2），内存吃紧时先清缩略图缓存再等；解码后的位图拷完像素即回收 |
| 9 | 稳定性 | 本地崩溃日志 + 异常退出记录（`platform/CrashLogger.kt`，不引第三方 SDK）；转换队列持久化（`convert/QueueStore.kt`），进程被杀后下次启动提示「继续 / 放弃」，不会自动开始 |
| 10 | 性能 | 扫描线程 6 → 4；ViewModel 不再在 init 里扫描，改成首帧之后由界面触发 |
| 11 | 性能 | 启动页（SplashScreen API）已接。**Baseline Profile 没做** |
| 12 | 无障碍 | 选中状态播报；可点控件热区 ≥ 48dp；大字体不截断（相册顶栏标题自动缩放、状态文字单独一行） |

功耗：没有常驻后台和唤醒锁，转换是用户主动发起的前台任务。

### 联盟公告

- **3.1 导航条适配**：已做。根布局不再整体避让系统栏（原先导航条后面露出窗口底色），
  状态栏 / 导航条的避让交给各页自己的 Scaffold、顶栏和底栏。
- **3.2 一镜到底**：没做，1.1 没选，排进 2.0（见下）。

## 1.1 已实现（2026-12-20）

1. **正式签名**：release 使用独立密钥，配置在工程根目录 `signing.properties`（已忽略、不入库）。
   密钥备份在手机存储 `Download/DSH-Go/LiveBridge-signing/`，含 `livebridge-release.p12` 和密码说明。
   注意：签名与 1.0 debug 包不同，手机/用户需要先卸载 debug 版才能安装 1.1。
2. **R8**：release 开启 `isMinifyEnabled` 和 `isShrinkResources`，
   规则在 `app/proguard-rules.pro`（忽略 core 桌面兜底用到的 `java.awt` / `javax.imageio`）。
   R8 mapping 在 `app/build/outputs/mapping/release/mapping.txt`，不要提交。
3. **版本与联系邮箱**：`versionCode = 7`、`versionName = "1.1"`；
   隐私政策、用户协议、App 内法务文本同步为 1.1，联系邮箱填 `idealismo10@163.com`。
   只是版本号和邮箱变化，没有新增权限或联网行为，`ConsentState.CURRENT_VERSION` 保持 1。
4. **构建**：`tools/g.sh :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`。
5. **预测性返回手势**：最终用 `OnBackPressedCallback`（注册到 `OnBackPressedDispatcher`，
   API 29+ 通用），进度驱动详情层缩小 / 淡出，取消时弹簧回弹；拿不到 progress 或按下返回时
   先播 180ms 收尾过渡再关闭，不再退出应用；原来的 `Surface` 包装已移进详情页。
   试过 `PredictiveBackHandler` 和直接注册平台 `OnBackAnimationCallback`，此前环境下都收不到
   回调（注册后按返回会退出 App）。用户后来确认设备更新系统后实际支持预测性返回手势，
   最终由 `OnBackPressedCallback` 接收系统进度；用户已反馈当前版本可以了。
6. **转换前兼容提示**：详情页在「会转成」下面显示「兼容提示」卡片，按目标格式提示
   Motion Photo / Ultra HDR / Ultra HDR 实况 / vivo 双文件在对方设备或聊天软件里可能的表现。
7. **Baseline Profile**：新增 `capture` 构建类型（正式签名、不可调试、不跑 R8）用于真机采集；
   用 `pm dump-profiles --dump-classes-and-methods` 导出，筛出 `com/livebridge/` 共 1060 条规则，
   放入 `app/src/main/baseline-prof.txt`。AGP 构建 release 时自动合并并打包到
   `assets/dexopt/baseline.prof`。没有引入 macrobenchmark 模块，未做前后启动耗时对比。

## 2.0 已实现（2026-12-20）

用户最终选定的 2.0 范围：

- **系统照片选择器导入**：系统照片选择器 / 系统文件选择器选择 JPG、MP4，流式复制到应用私有
  `files/imported`；不新增权限、不写 MediaStore；支持无相册权限时只显示导入文件，以及
  设置里的「清除导入的文件」。实现与验证见 `docs/HANDOFF.md`、`docs/RELEASE_2.0.md`。
- **应用商店上架准备**：`docs/STORE_LISTING.md`、`docs/THIRD_PARTY.md`；2.0 未新增第三方 SDK；
  账号、资质和实际提交仍需用户操作。
- **合规**：隐私政策、协议和 App 内文本更新到 2.0，同意版本 1 → 2；2.0 仍不联网、无网络权限。
- **修复**：公版 Ultra HDR 实况 → vivo 双文件时保留原公版 Ultra HDR 增益图（主图 + 增益图 +
  标准 XMP/MPF，末尾追加 vivo 最小实况尾块），不再丢 HDR；同时保证 JPG/MP4 实况 ID 一致。

用户决定把**一镜到底（SharedViewKit）**和**局域网互传（LocalSend 兼容）及传输续传 / 校验**
移到 2.0 之后的版本。一镜到底在 2.0 开发过程中曾接入并验证，收尾时按用户要求全部移除
（AAR、依赖、独立详情页 Activity、设置页状态和法务说明），2.0 最终包不含该功能；
互传草稿仍在 `/root/workspace/tmp/share-draft/`（未进 git、未编译）。iPhone 实况导入导出也未选入 2.0。

## 2.0.1 已实现（2026-12-20）

2.0.1 已发布（`versionCode = 10`、`versionName = "2.0.1"`）。2.0 的「不联网、无网络权限」是历史记录；2.0.1 起新增「检查更新」与 INTERNET 权限（仅主动点击时联网），并提供「完全离线模式」禁止所有网络请求。

- **相册排序**：相册页顶部「排序」下拉支持 时间：晚到早（默认）/ 时间：早到晚 / 名称：A→Z / 名称：Z→A / 大小：大→小 / 大小：小→大；排序方式持久化（`AppSettings.sort`）。时间优先取文件名里的相机时间戳，取不到时用文件修改时间（`GallerySort.kt`）。
- **高级功能说明**：设置 → 高级 新增 GitHub / Gitee 链接，指向 `docs/ADVANCED.md`，介绍默认隐藏的 HDR 标定参数和实验开关。
- **关于页文案**：设置 → 关于 的介绍文案按 README 重写（让 vivo 的实况和 HDR 照片走出 vivo；支持双向实况、XDR → Ultra HDR、公版 HDR 实况转回 vivo 保留 HDR；本地处理、不修改原图等）。
- **检查更新**：设置 → 关于，用户主动点击时通过 HTTPS GET 访问 Gitee 公开 API（`https://gitee.com/api/v5/repos/idealismo10/LiveBridge/releases/latest`），获取最新发行版信息并与当前版本比较；有新版时可跳转 Gitee 下载 APK / 发行版页面（`UpdateChecker.kt`）。新增 Android INTERNET 权限；仅在此主动操作时联网，不发送照片、账号等用户数据。
- **完全离线模式**：设置 → 关于 的开关，默认关闭；开启后不发起任何网络请求，检查更新不可用（`AppSettings.offlineMode`）。
- **合规**：隐私政策、用户协议和 App 内法务文本更新到 2.0.1；因新增网络能力，同意版本由 2 升到 3，升级后需重新同意（`ConsentStore.CURRENT_VERSION = 3`）。
- **修复**：新固件 vivo 相机原片尾块 `version=2200` 被误判为「相册编辑副本」，改为按相册编辑字段判断（`Probe.kt`）；扫描缓存换名 `scan_cache_v2.json` 强制重扫（`ScanCache.kt`）。
- **修复**：设置里的「HDR 判定阈值（maxGain）」此前没有真正传进 HDR 判定，现在会生效；`maxGain ≤ 0` 永远不算 HDR（`HdrParams.minMaxGain`）。
- **测试与依赖**：core 测试从 20 个增加到 24 个，全部通过；2.0.1 未新增第三方 SDK。
- **版本号约定**：以后每次更新至少递增 0.01（或 0.001）来体现更新，并同步 `versionCode`。

## 2.1 开发内容（已发布，2026-12-20）

当前版本 **2.1**（`versionCode = 11`、`versionName = "2.1"`），已发布（`v2.1` 标签，2026-12-20）。第二轮 core 27 个测试通过、debug / release 构建通过。vivo 相册分享单文件到本 App 已实测会导入 2 个文件并进入「分享」筛选。长按预览改用 Media3 / ExoPlayer + TextureView 后用户确认可用（首次开播仍有约 0.2 秒延迟和轻微变形，暂时接受）；系统分享接收正常；应用内分享全屏正常，悬浮小窗场景的第二轮实现待补验；新增细分转换目标与 vivo 实况 + Ultra HDR 双文件目标，新目标在 vivo 相册的识别/HDR 显示待补验。

- **应用内「分享」**：详情页转换结果区和记录页每条记录新增「分享」，用 Android 系统分享菜单（`Intent.createChooser`）分享输出文件；单文件用 `ACTION_SEND`，JPG + MP4 双文件用 `ACTION_SEND_MULTIPLE`；通过 MediaStore 输出 URI + 临时读权限，不需要 FileProvider 或新权限。
- **实况照片预览**：详情页预览区长按预览（按住播放、松手停止）；vivo 实况直接播放配对 MP4，公版 Motion Photo / Ultra HDR Motion 用 core 新增的 `LiveBridge.extractVideoTo` 把内嵌视频流式提取到应用缓存 `cache/live_preview/` 后再播放；第二轮改用 Google 官方 AndroidX Media3 / ExoPlayer 渲染到 TextureView，退出详情或切换预览页自动停止；「清除记录和缓存」同时清理 `live_preview`。状态写到应用专属外部目录日志，4 秒无首帧会提示错误。
- **细分转换目标**：保留方向开关；vivo → 公版下新增「公版目标」：自动 / 公版 Ultra HDR 实况单文件 / vivo 实况 + Ultra HDR 双文件 / 仅 Ultra HDR 静态图 / Motion Photo 单文件。新增 `Target.VIVO_PAIR_ULTRA_HDR`：输出 `stem_HDR_LIVE.jpg` + `stem_HDR_LIVE.mp4`，JPG 为标准 Ultra HDR（保留主图熵编码，vivo 蒙版合成增益图，追加 vivo 最简实况尾块，ID 沿用 MP4），MP4 原样保留。
- **系统分享菜单接收**：MainActivity 新增 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`（`image/*`、`video/*`）intent-filter；收到后放 `ShareInbox`，同意隐私政策且主界面就绪后由 AppNavHost 导入。导入前用 `SharedMediaResolver` 尝试补出同名配套文件：单张 JPG 找同目录同名 MP4、单张 MP4 找同名 JPG；拿不到相对路径时按文件名全局查，只有唯一命中才采用。找到后一起用现有 `MediaImporter` 导入到应用私有 `files/imported`，再扫描并切到相册的「分享」筛选、显示本次分享的 JPG 并自动选中可转文件；MediaStore 找不到时用 `SharedMediaCompleter` 在已扫描媒体库里按实况 ID 找回同名 MP4；只导入到视频且没找到 JPG 时提示用户同时选同名 JPG + MP4。
- **补选实况视频**：单文件找到同名配套失败时，详情页对导入的 vivo 实况 JPG 显示「补选实况视频」；点「选择 MP4」用系统文件选择器选同名 MP4，用 `MediaImporter.importTo` 直接复制到与 JPG 同目录同 base 的 `.mp4` 路径（绕开 `ImportStore.allocate` 的冲突后缀，否则配不上），再重新扫描并刷新详情。找不到 / 没权限时才出现这个入口。
- **合规 / 同意版本**：同意版本从 3 升到 4（新增分享导入 / 应用内分享的数据处理场景；升级到 2.1 需重新同意）；2.1 没有新增权限（2.0.1 已有 `INTERNET`，仅检查更新）；第二轮新增 Google 官方 AndroidX Media3 / ExoPlayer 用于本地播放实况预览（不统计、不联网），并已更新隐私政策 / 协议 / 法务文本 / THIRD_PARTY / NOTICE（同意版本为 4）；网络行为不变，仍可完全离线。
- **测试与新增文件**：core 测试从 24 个增加到 27 个（新增 `extractVideoToFile`、`convertVivoLiveHdrToVivoPairUltraHdr`、`vivoPairUltraHdrRequiresHdrAndVideo`）；新增 `data/ShareInbox.kt`、`data/SharedMediaResolver.kt`、`data/SharedMediaCompleter.kt`、`ui/detail/LivePhotoPreview.kt`、`ui/share/SharePanel.kt`、`platform/ShareDebug.kt`；修改了 MainActivity / AndroidManifest / AppNavHost / MainViewModel / MediaImporter / MediaOutput / DetailScreen / HistoryScreen / ConsentScreen / AppSettings / GalleryScreen / strings 等；`VivoTail.parse` cameralbum 偏移修复。
- **下一轮待办 / 待验证**：
  - 用户第二批复测：长按预览（Media3 + TextureView）、悬浮小窗系统分享（新任务启动 + 应用内面板兜底）、新双文件目标在 vivo 相册的实况识别与 Ultra HDR 显示、其他公版子目标与计数。
  - 用户确认后再打 `v2.1` 标签并发布。

## 2.2 开发内容（2026-12-20，已发布）

当前版本 **2.2**（`versionCode = 12`、`versionName = "2.2"`，`v2.2` 标签已打并发布，用户真机确认「真机没问题」）。用户需求：相册页上方菜单影响操作，需要收起。

- **相册顶部菜单可收起**：方向 / 公版目标 / 筛选 / 排序改为可折叠区域，默认收起成一行当前选择摘要（如「vivo → 公版 · 全部 · 时间：晚到早」），点击展开完整控件、再点收起；展开状态用 `rememberSaveable` 保留在本页组合内，切页签或重启回到默认收起。新增 `GalleryOptions`（`GalleryScreen.kt`）与 `gallery_options_collapsed` / `gallery_options_expanded` 无障碍状态文案，折叠行热区 ≥ 48dp。
- **其余不变**：2.2 没有新增权限、第三方组件或信息处理场景，同意版本保持 4；隐私政策 / 用户协议只同步当前版本号。

## 2.5 开发内容（2026-12-27，未真机验证、未发布）

当前版本 **2.5**（`versionCode = 15`、`versionName = "2.5"`），代码已实现，debug / release 构建通过，core 27 个测试通过，
`lintDebug` 0 error；
**没有在真机上验证**，没有打标签、没有发布。待验证清单见 `docs/RELEASE_2.5.md`。

- **界面重写**：相册页（标题和选项随网格滚动、状态条固定、按日分组、带计数的筛选芯片、显式多选、导入面板、转完可跳记录）、看图器与详情页（预览区固定、信息面板可滚、操作栏固定；转换卡片；不能转时说明原因）、记录页（批次列表、批次详情、输出预览改用同一个看图器）、设置页（分区卡片、输出目录直接列出、诊断默认收起）、同意页（按钮固定底部）、法务页（正文可选中复制）。问题清单和逐页改动见 `docs/UI_NOTES.md`。
- **一镜到底**：相册 / 记录里的缩略图和看图器预览区之间连续变形，系统返回手势的进度驱动同一段动画；找不到起点格子时退化成整页淡入淡出。用稳定 API 自绘，没有用实验性的 `SharedTransitionLayout`，也没有引入 SharedViewKit AAR。
- **合规**：不新增权限、第三方 SDK 或联网行为，同意版本保持 5；隐私政策 / 用户协议 / App 内法务文本同步版本号并补一段 2.5 说明（`docs/PRIVACY.md`、`docs/TERMS.md`、`res/values/strings_legal.xml`）。
- **没动的**：core、权限申请流程、扫描、转换、导入、分享面板的逻辑。

## 2.0 延后 / 后续版本候选（选型与难度评估）

下表是 1.1 时对候选功能的难度评估：第 3 项已在 2.0 完成，第 6 项材料已准备，
第 1、2、5 项延后，第 4 项未选；保留以便后续排期参考。

截至 2.0.1，第 1、2、4、5 项仍未实现，第 6 项尚未提交上架。

难度是粗略评估（不含等待审核/第三方的时间）：

| # | 功能 | 难度 | 主要工作与风险 |
|---|---|---|---|
| 1 | **局域网互传（LocalSend 兼容）** | 中高（约 2–4 个开发日） | 草稿 `/root/workspace/tmp/share-draft/` 已有发现、TLS 自签证书、HTTP 服务/客户端、互传服务和界面，共约 1600 行但未编译；要接入 NanoHTTPD + BouncyCastle 依赖、INTERNET / Wi-Fi 组播权限、前台服务、入口和文案；需另一台设备装官方 LocalSend 对测；隐私政策要加局域网传输并提 `CURRENT_VERSION`，用户需重新同意。 |
| 2 | **一镜到底 / 无缝动画** | 高（约 2–4 个开发日） | **已在 2.5 实现**：没有用 SharedViewKit（闭源 AAR、只支持 View 的 Activity 间转场），改用稳定 API 自绘（位置测量 + 手写插值 + 预测性返回进度驱动）。原评估保留：SharedViewKit 仓库是 HTTP 内测 Nexus，有动态版本、设备能力回退、接口变更和审核/维护风险。Demo 在 `/root/workspace/tmp/SharedViewDemo/`。 |
| 3 | **系统照片选择器** | 中（约 1–2 天） | 接入 `PickVisualMedia` 做免权限导入和「从其它文件夹导入」；要处理 JPG+MP4 配对、URI 流式复制、导入后扫描、与现有 MediaStore 权限路径共存，并测 Android 10 兜底。 |
| 4 | **iPhone 实况（HEIC + MOV）导入 / 导出** | 高（约 3–5 天，导出有可行性风险） | 要识别 HEIC+MOV 配对、读/写 Apple 实况元数据；Android 可解码 HEIC，但编码 HEIC 不可靠，导出回 iPhone 可识别的实况可能需要额外编码/重封装，兼容性风险大。 |
| 5 | **传输中断续传和校验** | 中高（共享模块完成后约 1–2 天） | 依赖第 1 项；LocalSend 协议本身对续传支持有限，要设计分块/重试和 SHA-256 校验，与官方客户端兼容并测断网/切 Wi-Fi。 |
| 6 | **应用商店上架** | 中（流程为主，1–3 天 + 审核等待） | 签名和联系邮箱已就绪；还需要开发者账号、隐私合规材料、截图/简介、各商店审核，可能涉及备案/软著等资质。 |
