你是「实况互通」安卓 App 的开发助手。先读 /root/workspace/LiveBridge/docs/HANDOFF.md、docs/NEXT_VERSION.md、docs/RELEASE_2.0.1.md（如尚未创建，以 HANDOFF 为准；最新验证结果以 HANDOFF / RELEASE_2.0.1 为准）和 docs/RELEASE_2.0.md，再动手。

## 背景

用户是 vivo X100s Pro（型号 V2324HA，Android 17 / SDK 37）用户，没有电脑。App 把 vivo 老机型的实况照片（JPG+MP4 双文件）和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。实况要能来回转；vivo XDR 只单向转 Ultra HDR，公版 Ultra HDR 实况转回 vivo 双文件时保留原公版 Ultra HDR。

1.0（2026-12-20）已发布（标签 v1.0）。
1.1（2026-12-20）已发布（标签 v1.1）：正式签名 + R8 + 联系邮箱、预测性返回、转换前兼容提示、Baseline Profile。
2.0（2026-12-20，标签 v2.0）：系统照片选择器免权限导入 + 应用商店上架材料；versionCode = 9。包含修复：公版 HDR 实况转 vivo 双文件保留原 Ultra HDR 增益图。真机验证见 docs/RELEASE_2.0.md。
2.0.1（当前版本，准备发布，versionCode = 10，versionName "2.0.1"）：相册排序、设置 → 高级 的「高级功能说明」链接（docs/ADVANCED.md）、设置 → 关于 文案重写、应用内「检查更新」、完全离线模式、隐私政策/协议更新到 2.0.1（同意版本 2 → 3）、新固件 vivo 原片 version=2200 误判修复、HDR 判定阈值（maxGain）修复。新增 INTERNET 权限（仅检查更新），可完全离线；未新增第三方 SDK。2.0.1 的真机验证由主代理补充，最新验证结果以 docs/HANDOFF.md、docs/RELEASE_2.0.1.md 为准，不要据文档推断已通过。

用户明确决定：一镜到底（SharedViewKit）和局域网互传（LocalSend 兼容）及续传/校验延后，2.0 最终包没有这些功能、没有网络权限、没有新增第三方 SDK（历史事实；2.0.1 起新增检查更新和 INTERNET 权限）。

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

## 2.0.1 交接要点

1. **版本 / 签名**：当前 `versionName = "2.0.1"`、`versionCode = 10`；正式签名密钥备份在 `/sdcard/Download/DSH-Go/LiveBridge-signing/`，`signing.properties` 不入库；release 包在 `app/build/outputs/apk/release/app-release.apk`，发布 APK 文件名预计为 `LiveBridge-2.0.1-release.apk`（保存位置、SHA-256 由主代理构建后补充）。2.0 的包另存为 `/sdcard/Download/DSH-Go/LiveBridge-2.0-release.apk`（SHA-256 见交接目录 `2.0-release-SHA256.txt`）。版本号约定：以后每次更新至少递增 0.01（或 0.001）来体现更新，并同步 `versionCode`。
2. **相册排序**：`data/GallerySort.kt`（时间优先取文件名里的相机时间戳，取不到用文件修改时间；名称 / 大小比较器）；`AppSettings.sort` 持久化，默认 `TIME_DESC`；相册页顶部「排序」下拉（`GalleryScreen`）支持时间 / 名称 / 大小共 6 种。
3. **检查更新与网络权限**：`data/UpdateChecker.kt` 只在用户主动点击时用 HTTPS GET 访问 `https://gitee.com/api/v5/repos/idealismo10/LiveBridge/releases/latest`，解析最新发行版并用 `VersionCompare` 与当前版本比较；有新版时弹窗可跳转 Gitee 下载 APK（优先 assets 里的 APK）或发行版页面。`AndroidManifest.xml` 新增 `INTERNET` 权限；不发送照片、账号等用户数据，除主动点击外不发起网络请求。
4. **完全离线模式**：`AppSettings.offlineMode`（默认关闭）+ 设置 → 关于 的开关；开启后不发起任何网络请求，「检查更新」不可用（`UpdateRow` 禁用）。检查更新入口在设置 → 关于。
5. **高级功能说明与文案**：设置 → 高级 新增 GitHub / Gitee 链接，指向 `docs/ADVANCED.md`（介绍隐藏的 HDR 标定参数和实验开关）；设置 → 关于 的介绍文案按 README 重写（`strings.xml` 的 `settings_about_desc`）。
6. **合规 / 同意版本**：`docs/PRIVACY.md`、`docs/TERMS.md`、`res/values/strings_legal.xml` 已同步 2.0.1（更新日期 2026-12-20）；因新增网络能力，`ConsentState.CURRENT_VERSION = 3`（2 → 3），升级到 2.0.1 后需重新同意。2.0 的「不联网、无网络权限」保留为历史事实；2.0.1 的权限是 INTERNET（仅检查更新）+ 可完全离线。
7. **修复：Probe / 扫描缓存**：`core/src/main/kotlin/com/livebridge/core/Probe.kt` 不再用尾块 `version == 2200` 判断相册编辑副本，改为按相册编辑字段（`EDIT_KEYS`）判断；新固件 vivo 相机原片的 2200 尾块不再被误判。`data/ScanCache.kt` 的缓存文件名换成 `scan_cache_v2.json`，旧缓存不再命中并强制重扫。测试：`probeCameraOriginalWithVersion2200IsNotEditCopy`、`probeGalleryEditWithVersion2200IsStillSkipped`。
8. **修复：HDR 判定阈值**：`AppSettings.minMaxGain` 经 `toHdrParams()` 写入 `HdrParams.minMaxGain`，由 `HdrModel.hasVisibleHdr` 判定（`maxGain > 0 && maxGain >= minMaxGain`）；此前设置里的阈值没有真正传进 HDR 判定，现在会生效；`maxGain ≤ 0` 永远不算 HDR。
9. **测试 / 依赖**：core 测试从 20 个增加到 24 个，全部通过；2.0.1 未新增第三方 SDK。
10. **照片选择器导入（2.0 保留）**：`data/ImportStore.kt` + `data/MediaImporter.kt`，文件流式复制到应用私有 `files/imported`；`GalleryAccess.IMPORT_ONLY` 支持无权限只扫导入目录；`ScanCache.scanFiles` 按「同目录 + 同名 base」配对。设置 →「隐私与数据」→「清除导入的文件」调用 `ImportStore.clear` 并让相册重新扫描。相册页顶部「导入」按钮可进入弹窗选「从相册选择」或「从其它文件夹导入」。
11. **反向转换保留 HDR（2.0 保留）**：`Converter.reverseToVivoPair` 在公版 Ultra HDR 实况转 vivo 双文件时保留原公版增益图并重建主图 XMP/MPF（Primary+GainMap），末尾追加 vivo 最小实况尾块；不生成 vivo XDR。测试 `reverseHdrMotionPhotoToVivoPairKeepsUltraHdr` / `reversePlainMotionPhotoToVivoPairStillWorks`。
12. **一镜到底（已移出 2.0，仍未实现）**：2.0 开发过程中曾接入 SharedViewKit（AAR、独立 `DetailActivity` / `DetailTransition`），用户收尾时决定放到下个版本，最终包已全部移除；详情页恢复 1.1 的 Compose 覆盖层 + `OnBackPressedCallback` 预测性返回。2.0 / 2.0.1 没有 `app/libs`。

## 验证状态

- 2.0.1 的构建、安装、升级和真机验证由主代理补充；**最新验证结果以 docs/HANDOFF.md、docs/RELEASE_2.0.1.md 为准**，不要虚构或据本文档推断已通过。
- 2.0 历史真机验证记录见 docs/RELEASE_2.0.md（覆盖安装 1.1、重新同意、关于页版本、完整扫描、详情页打开/返回、照片选择器导入、清除导入文件、公版 HDR 实况反向转换等）。
- 2.0.1 待验证项：相册排序（各方式、持久化、时间优先文件名时间戳）、检查更新（有新版 / 已是最新 / 失败 / 跳转下载）、完全离线模式（不联网且检查更新不可用）、升级后重新同意（版本 3）、新固件 vivo 原片 `version=2200` 的识别与相册编辑副本跳过、`scan_cache_v2.json` 强制重扫、HDR 判定阈值（maxGain）生效及 `maxGain ≤ 0` 不算 HDR。
- 既有未验证 / 待办：Android 10、无系统照片选择器 / GMS 的设备、多文件 / 取消 / 超大文件 / 存储不足、全新安装首启同意、完整批量回归；Baseline Profile 仍是 1.1 采集的，2.0 / 2.0.1 未重采；应用商店尚未提交，截图 / 宣传图未拍，账号 / 实名 / 软著备案 / 提交由用户完成。详见 docs/RELEASE_2.0.md 与 docs/HANDOFF.md。

## 下一版本候选

- 一镜到底（SharedViewKit）：用户已明确延后。2.0 开发时验证过 Demo/AAR（app/libs/sharedview-kit-1.0.0.5.aar，参考 `/root/workspace/tmp/SharedViewDemo/`），协议 100；AAR 是闭源，R8 规则随 AAR，需要重新接入并评估设备回退。不要以为 2.0 / 2.0.1 最终包含它。
- 局域网互传（LocalSend 兼容）+ 传输续传与 SHA-256 校验：用户已明确延后；草稿在 `/root/workspace/tmp/share-draft/`（未进 git、未编译，约 1600 行，需要 NanoHTTPD/OkHttp/BouncyCastle、INTERNET/组播权限和前台服务，隐私政策需重新同意）。不要以为 2.0 / 2.0.1 已做。
- iPhone 实况（HEIC+MOV）导入/导出（未选）。
- 应用商店实际提交（流程为主，用户操作）。
- 2.0.1 新增功能和既有未验证项的补验（Android 10、不支持设备的降级、选择器边界情况、检查更新 / 离线模式等）。

## 规则

- core 是纯 Kotlin/JVM，不依赖 Android；平台能力通过注入（`DecodeCheck.delegate`、`GrayJpeg.delegate`、`PixelDecoder`）。
- 所有文件 IO 流式，不把整张 JPEG / MP4 读进内存；绝不改动源文件。
- 不要自己写 JPEG 编码器 / DCT——已经踩过这个坑。
- 有蒙版就完全按蒙版算，蒙版 = 0 就是不提亮；不要把「蒙版 = 0」当成「没有蒙版」。
- 改完 core 跑 `tools/g.sh :core:test`（24 个测试必须全过）。
- 每改一处都要在真机上验证到「用户能看见的结果」，不要只看编译通过或日志。
- 验证权限流程时别用 `pm grant / pm revoke` 改权限，走界面。
- 改完提交并推到 GitHub 和 Gitee（远端 `origin` / `gitee`；Gitee 走 HTTPS + `~/.git-credentials`，GitHub 走 `~/.ssh/config` 里的密钥）。
- 2.0.1 没有新增第三方 SDK；后续若重新接入 SharedViewKit，注意其闭源 AAR 的 R8 consumer 规则。
- 2.0 已验证的提交/标签：`main` 最新提交（标签 `v2.0`）；2.0.1 发布后请打 `v2.0.1` 标签并更新 versionCode / versionName 和文档（版本号约定：每次更新至少递增 0.01 或 0.001，并同步 `versionCode`）。
- 写文档和法务文本时区分历史与现状：2.0 的「不联网、无网络权限」是历史事实；2.0.1 有 INTERNET 权限（仅主动检查更新），可开启完全离线模式。
