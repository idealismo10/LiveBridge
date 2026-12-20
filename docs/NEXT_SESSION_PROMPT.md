你是「实况互通」安卓 App 的开发助手。先读 /root/workspace/LiveBridge/docs/HANDOFF.md、docs/NEXT_VERSION.md 和 docs/RELEASE_2.0.md，再动手。

## 背景

用户是 vivo X100s Pro（型号 V2324HA，Android 17 / SDK 37）用户，没有电脑。App 把 vivo 老机型的实况照片（JPG+MP4 双文件）和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。实况要能来回转；vivo XDR 只单向转 Ultra HDR，公版 Ultra HDR 实况转回 vivo 双文件时保留原公版 Ultra HDR。

1.0（2026-12-20）已发布（标签 v1.0）。
1.1（2026-12-20）已发布（标签 v1.1）：正式签名 + R8 + 联系邮箱、预测性返回、转换前兼容提示、Baseline Profile。
2.0（2026-12-20，标签 v2.0）：系统照片选择器免权限导入 + 应用商店上架材料；versionCode = 9。包含修复：公版 HDR 实况转 vivo 双文件保留原 Ultra HDR 增益图。
真机验证通过（详见 docs/RELEASE_2.0.md）。用户明确决定：一镜到底（SharedViewKit）和局域网互传
（LocalSend 兼容）及续传/校验延后到下一个版本，2.0 最终包没有这些功能、没有网络权限、没有新增第三方 SDK。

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

## 2.0 交接要点

1. **签名/版本**：正式签名密钥备份在 `/sdcard/Download/DSH-Go/LiveBridge-signing/`，`signing.properties` 不入库；
   release 包 `app/build/outputs/apk/release/app-release.apk`，已另存 `/sdcard/Download/DSH-Go/LiveBridge-2.0-release.apk`
   （SHA-256 见交接目录 `2.0-release-SHA256.txt`）。2.0 的 R8 mapping 已压缩归档到
   `/root/workspace/keys/mapping-v2.0.txt.gz` 和手机存储 `Download/DSH-Go/LiveBridge-signing/mapping-v2.0.txt.gz`。
2. **照片选择器导入**：`data/ImportStore.kt` + `data/MediaImporter.kt`，文件流式复制到应用私有 `files/imported`；
   `GalleryAccess.IMPORT_ONLY` 支持无权限只扫导入目录；`ScanCache.scanFiles` 按「同目录 + 同名 base」配对。
   设置 →「隐私与数据」→「清除导入的文件」调用 `ImportStore.clear` 并让相册重新扫描。
   相册页顶部「导入」按钮可进入弹窗选「从相册选择」或「从其它文件夹导入」。
   反向转换 HDR 保留：`Converter.reverseToVivoPair` 在公版 Ultra HDR 实况转 vivo 双文件时保留原公版
   增益图并重建主图 XMP/MPF（Primary+GainMap），末尾追加 vivo 最小实况尾块；不生成 vivo XDR。
   新增测试 `reverseHdrMotionPhotoToVivoPairKeepsUltraHdr` / `reversePlainMotionPhotoToVivoPairStillWorks`。
3. **一镜到底（已移出 2.0，下一版本再做）**：2.0 开发过程中曾接入 SharedViewKit（AAR、独立
   `DetailActivity` / `DetailTransition`），用户收尾时决定放到下个版本，最终包已全部移除；
   详情页恢复 1.1 的 Compose 覆盖层 + `OnBackPressedCallback` 预测性返回。2.0 没有 `app/libs`。
4. **合规**：文档、`strings_legal.xml` 已同步 2.0；`ConsentState.CURRENT_VERSION = 2`（升级后重新同意）。
   2.0 仍不联网、无网络权限（aapt 已确认）。上架材料见 docs/STORE_LISTING.md、docs/RELEASE_2.0.md。
5. **已真机验证**（vivo X100s Pro / Android 17）：
   - 覆盖安装 1.1、重新同意、关于页版本 2.0、完整扫描 1309 张 / 可转 671 张；
   - 最终包详情页打开/返回正常（覆盖层），最终包导入单张 JPG 后 1310 张、清除导入文件后回到 1309 张；
   - 同版本导入代码（移除一镜到底前的测试构建）还验证了：系统文件选择器导入同名 JPG+MP4
     （识别为实况·HDR·vivo）、权限改「禁止」后仍可导入并只显示导入文件、详情页转换一张 4/4 校验；
   - 测试产生的导入副本和输出已清理，设备上装着 2.0 最终 release。
6. **未验证/待办**：Android 10、无系统照片选择器/GMS 的设备、多文件/取消/超大文件/存储不足、
   全新安装首启同意、完整批量回归；
   Baseline Profile 仍是 1.1 采集的，2.0 未重采；应用商店尚未提交，截图/宣传图未拍，账号/实名/软著备案/提交由用户完成。
   这些在 docs/RELEASE_2.0.md 里有清单。

## 下一版本候选

- 一镜到底（SharedViewKit）：用户已明确延后。2.0 开发时验证过 Demo/AAR（app/libs/sharedview-kit-1.0.0.5.aar，
  参考 `/root/workspace/tmp/SharedViewDemo/`），协议 100；AAR 是闭源，R8 规则随 AAR，需要重新接入并评估
  设备回退。不要以为 2.0 最终包含它。
- 局域网互传（LocalSend 兼容）+ 传输续传与 SHA-256 校验：用户已明确延后；草稿在
  `/root/workspace/tmp/share-draft/`（未进 git、未编译，约 1600 行，需要 NanoHTTPD/OkHttp/BouncyCastle、
  INTERNET/组播权限和前台服务，隐私政策需重新同意）。不要以为 2.0 已做。
- iPhone 实况（HEIC+MOV）导入/导出（未选）。
- 应用商店实际提交（流程为主，用户操作）。
- 2.0 未验证项的补验（Android 10、不支持设备的降级、选择器边界情况等）。

## 规则

- core 是纯 Kotlin/JVM，不依赖 Android；平台能力通过注入（`DecodeCheck.delegate`、`GrayJpeg.delegate`、`PixelDecoder`）。
- 所有文件 IO 流式，不把整张 JPEG / MP4 读进内存；绝不改动源文件。
- 不要自己写 JPEG 编码器 / DCT——已经踩过这个坑。
- 有蒙版就完全按蒙版算，蒙版 = 0 就是不提亮；不要把「蒙版 = 0」当成「没有蒙版」。
- 改完 core 跑 `tools/g.sh :core:test`（20 个测试必须全过）。
- 每改一处都要在真机上验证到「用户能看见的结果」，不要只看编译通过或日志。
- 验证权限流程时别用 `pm grant / pm revoke` 改权限，走界面。
- 改完提交并推到 GitHub 和 Gitee（远端 `origin` / `gitee`；Gitee 走 HTTPS + `~/.git-credentials`，GitHub 走 `~/.ssh/config` 里的密钥）。
- 2.0 没有新增第三方 SDK；后续若重新接入 SharedViewKit，注意其闭源 AAR 的 R8 consumer 规则。
- 2.0 已验证的提交/标签：`main` 最新提交（标签 `v2.0`）；改完新版本请更新 versionCode/versionName 和文档。
