# LiveBridge 交接文档

> 2026-12-13 · vivo X100s Pro 上开发（无电脑，proot Ubuntu 本机编译）
> 2026-12-20 更新：界面重写完成，v0.1 可用。
> 2026-12-20 晚：1.0 代码写完（合规、导航条适配、稳定性 / 性能 / 无障碍），真机验证情况见 §5。版本计划见 `docs/NEXT_VERSION.md`。
> 2026-12-20：1.1 完成正式签名 + R8 + 联系邮箱，并按用户选择加入预测性返回、转换前兼容提示和
> Baseline Profile，真机验证通过。其余候选功能排进 2.0。
> 一句话：把 vivo 老机型的实况照片和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。

## 1. 项目在哪

| 路径 | 内容 |
|---|---|
| `/root/workspace/LiveBridge/` | 工程（AGP 9.5.3 / Gradle 9.9.4 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / material3 1.5.0 / compileSdk 37.2 / minSdk 29 / targetSdk 36） |
| `core/` | 纯 Kotlin 核心库：解析、转换、校验、增益图合成（19 个 JUnit 测试全过） |
| `app/` | Android 界面（Compose + M3 Expressive）+ 平台适配器 |
| `docs/FINDINGS.md` | 实测字节级结构（vivo 尾块、标准格式参考、配对规则）——**先读这个** |
| `docs/HDR_CALIBRATION.md` | HDR 标定：`G = 1 + maxGain × 蒙版值`，阈值 `maxGain > 0` |
| `docs/UI_NOTES.md` | v0.1 界面重写的需求和完成情况 |
| `docs/NEXT_VERSION.md` | **版本计划**：1.0 / 1.1 已实现的做法、2.0 候选功能的难度评估 |
| `docs/PRIVACY.md`、`docs/TERMS.md` | 隐私政策和用户协议（App 内全文在 `res/values/strings_legal.xml`，三处同步；1.1 联系邮箱已填） |
| `tools/g.sh` | **唯一构建入口**（文件锁串行，手机内存只够一个 Gradle） |
| `tools/wrap-buildtools.sh` | 给 x86_64 的 aapt2/zipalign 套 qemu（手机是 arm64） |
| `env.sh` | JAVA_HOME / ANDROID_HOME / Gradle 路径 |
| `tools/calib/*.py` | 标定脚本（scan / pick / fit / meta） |
| `/root/workspace/tmp/` | 分析脚本和中间产物（analyze.py、vivoparse.py、calib/、bench/ 等；**不进 git**） |
| 测试样本 | `core/src/test/resources/samples/`（10 个真机样本 + MANIFEST.json） |

代码在 GitHub（`idealismo10/LiveBridge`）和 Gitee 同步。

## 2. 构建与安装

```bash
cd /root/workspace/LiveBridge
tools/g.sh :core:test              # 19 个测试，约 15 秒
tools/g.sh :app:assembleDebug      # 出 APK，约 20–60 秒
tools/g.sh :app:assembleRelease    # 正式签名 + R8，输出 app/build/outputs/apk/release/app-release.apk
tools/g.sh :app:assembleCapture    # 采集 Baseline Profile 用（正式签名、不混淆、不可调试）
cp app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/DSH-Go/LiveBridge-debug.apk
```

正式签名读取工程根目录 `signing.properties`（不入库，见 `.gitignore`）；密钥备份在
`/sdcard/Download/DSH-Go/LiveBridge-signing/`。没有该配置时 release 仍可构建，但产物未签名。
R8 mapping 在 `app/build/outputs/mapping/release/mapping.txt`，不要提交；
1.1 的 mapping 已压缩归档到 `/root/workspace/keys/mapping-v1.1.txt.gz` 和手机存储
`Download/DSH-Go/LiveBridge-signing/mapping-v1.1.txt.gz`。

安装（Shizuku 已连，shell 身份读不了 /sdcard 的 FUSE 文件，要先拷到 /data/local/tmp）：
```
cp /sdcard/Download/DSH-Go/LiveBridge-debug.apk /data/local/tmp/lb.apk && pm install -r /data/local/tmp/lb.apk
am start -n com.livebridge.hdr/.MainActivity
```
`pm install` 经常超过 60 秒（工具单条命令的上限）。用后台方式跑，再查 `dumpsys package com.livebridge.hdr | grep lastUpdateTime` 确认：
```
setsid nohup sh -c 'pm install -r /data/local/tmp/lb.apk > /data/local/tmp/install.log 2>&1; touch /data/local/tmp/install.done' > /dev/null 2>&1 &
```

工具链注意事项：
- AGP 9 内置 Kotlin 支持，**不要**应用 `kotlin("android")` 插件。
- AGP 首次构建会自动装 build-tools，装完跑一次 `tools/wrap-buildtools.sh`。
- material3 1.5.0 不依赖 material-icons-core，`Icons.*` 不可用，用 `app/src/main/res/drawable/` 里的矢量图标。
- material3 源码在 `/root/workspace/tmp/m3src/src/`，查 API 签名用。
- 子代理（subagent）**没有** bash 提权资格，只能改文件，不能跑 Gradle；编译和测试由主代理做。

## 3. 核心逻辑已验证的结论

- **vivo 实况** = JPG + 同名 MP4，靠尾部 JSON 的 `com.android.camera.livephoto`（28 字符 ID）配对。
- **vivo XDR** = SDR 主图 + 尾部半分辨率「高光蒙版」JPEG + `com.vivo.xdr.maxGain`。
- **增益公式**：`G(x,y) = 1 + maxGain · v(x,y)`，v 是蒙版编码值（0..1）。maxGain 是「额外增益」不是倍率，`> 0` 就有 HDR。
- **有蒙版就完全按蒙版算，v = 0 就是不提亮**（`HdrModel.gainLog2(..., masked)`）。只有整张照片都没有蒙版时，才退回按亮度启发式。
  2026-12-19 之前这里有 bug：把「蒙版 = 0」当成「没有蒙版」，于是纯白的水印条、白墙、亮天空被满幅提亮（实测水印条增益整条 255）。修后提亮像素占比 17.5% → 5.2%。
  vivo 蒙版在水印条处本来就是 0（实测多张照片），不需要额外识别水印。
- **标准格式**：主图 → 增益图 → 视频，长度靠 XMP `Container:Directory` 定位，**绝不从文件尾反扫 EOI**。
- OPPO 的视频段在 moov 后有 14723 字节私有尾巴，不是合法 box；`Mp4.walk` 遇到非法 box 会扫剩余区域找末尾的 uuid。
- **轻量扫描**（`LiveBridge.scanItem`，App 相册用）只读文件头尾：尾部 64 KB 窗口拿 JSON 和 streaminfo，再按 streaminfo 里的字节数到「streaminfo 起点 − d」附近找蒙版标记（每条只读 2.5 KB）。
  全目录 1309 张与完整解析逐项比对：1308 张一致。已知盲区 1 张（`IMG_20260114_121403_edit_12800.jpg`，6 MB 蒙版、没有任何 streaminfo 条目对得上、没有 maxGain）。
- **目标格式由方向和形态决定**（`ScanItem.forwardTarget(hasHdr)` / `reverseTarget()`）：实况要有配对视频才转实况；反向只有带视频的标准格式能拆回双文件；HDR 只能单向。

## 4. 转换能力

| 方向 | 目标 | 状态 |
|---|---|---|
| vivo 双文件 → Motion Photo | `Target.MOTION_PHOTO` | ✅ 测试通过 |
| vivo XDR → Ultra HDR | `Target.ULTRA_HDR` | ✅ 测试通过，真机转出成功 |
| vivo 实况+XDR → Ultra HDR 实况 | `Target.ULTRA_HDR_MOTION` | ✅ 测试通过 |
| Motion Photo → vivo 双文件 | `Target.VIVO_PAIR` | ✅ 测试通过，真机转出成功（相册识别待用户确认） |

HDR 只单向（vivo → 标准），这是用户要求。

## 5. 当前状态

### 1.0（2026-12-20，上架优先）

代码已写完并编译通过，core 的 19 个测试全过。真机验证分两部分：我用无障碍自动点的部分（DSH 的「防拉起服务」会抢前台，自动化受限），
和用户 2026-12-20 手动走的一遍（中断续转、设置页、权限流程、大字体、导航条），用户反馈「完全没问题」。

- 已验证：启动 → 首启同意页；同意后进入相册并扫描出 1309 张、可转 671 张；深色模式下主界面正常；
  崩溃日志能落盘（修闪退前的那 4 次都记下来了）；设置页「诊断」能看到 4 份崩溃日志和异常退出记录；
  权限流程的拒绝（出现 48 小时冷却提示）和「仅允许部分照片」（只列出授权的照片、可重新选择）；
  真机转换一张 vivo 实况 + XDR，四关校验通过，增益图 1387×2048。
- 中断续转：转 4 张，转完 2 张后 `am force-stop` 杀进程，`files/convert_queue.json` 里留下 2 张未完成任务；重开 App 出现提示条。
- 修过的问题：同意页用 `painterResource` 画 layer-list 导致启动即崩；同意页没包 `Surface`，深色模式下黑字黑底；
  相册页标题改用 `BasicText` 后没给颜色，深色模式下看不见；切页签会重复扫描；拒绝授权后界面不刷新、冷却期内还会再索权；
  拿到视频权限后不重新扫描；扫描缓存没记「识别时有没有配上视频」，部分授权或目录列不全之后再恢复，照片会一直显示不能转。
- 没验证：平板 / 折叠屏布局、Android 10 兜底（没有真机）、
  从部分授权经「管理授权的照片」切回完整授权（用户是在系统设置里改的）。
- 注意：用 `pm grant / pm revoke` 改过权限后，系统状态会不一致（显示已授权但 App 读不到相册），
  要在系统设置里重新选一次「允许全部」才恢复。验证时别再用命令改权限，走界面。
- 1.0 仍然是 debug 包：用户决定先不签名，上架时再做签名和 R8（已在 1.1 补上）。
- 设置页「关于」里有 GitHub 和 Gitee 链接（点开交给系统浏览器，App 本身不联网）。

### 1.1（2026-12-20，正式签名 + R8 + 预测性返回 + 兼容提示 + Baseline Profile）

- `versionCode = 5`、`versionName = "1.1"`；release 开启 R8 混淆和资源压缩，规则在
  `app/proguard-rules.pro`（忽略 core 桌面兜底用到的 `java.awt` / `javax.imageio`）。
- 使用独立正式签名密钥（RSA 4096，PKCS12，别名 `livebridge`），
  证书 SHA-256 `8582c4aa90728fdaf9f76612fd91da41aae13ddbf95a596f6250d50c02d0367c`。
  密钥和密码备份在手机存储 `Download/DSH-Go/LiveBridge-signing/`。
- 隐私政策、用户协议、App 内文本同步为 1.1，联系邮箱填 QQ 英文别名 `LengCOLD10@qq.com`。
  没有新增权限或联网行为，`ConsentState.CURRENT_VERSION` 保持 1。
- 顺手修了 release lint 报的备份规则：只 include `sharedpref` 时，file 域本来就不会备份，
  删掉了 9 条不合法（路径不在 include 内）的 exclude。
- 预测性返回：详情页用 `OnBackPressedCallback` 直接挂在 `OnBackPressedDispatcher` 上
  （`handleOnBackStarted/Progressed/Cancelled/Pressed`），返回手势进度驱动详情层缩小/淡出，
  取消时弹簧回弹，完成后才关闭；原来的 `Surface` 包装从 `AppNavHost` 移进了 `DetailScreen`。
  起初用的 `PredictiveBackHandler` 在这台手机上收不到返回事件（诊断日志只有 composed，
  按返回会把整个 App 退到上一个任务）；换成直接注册的 `OnBackPressedCallback` 后能收到
  `handleOnBackPressed`（诊断日志 raw-pressed），详情页能正常关闭。
  **预测性预览仍受系统开关影响**：真机上 `settings get global enable_back_animation` 是 `0`，
  系统预测性返回动画/进度被关掉了；这种情况下系统只给最终的返回事件，不给 progress，
  任何 App 都不会显示预览。应用改不了这个系统设置，需用户在系统/开发者选项里开启
  「预测性返回动画 / 可预测式返回」（如果有）后再验证缩放淡出。用户已说明「验证统一交由我做」，
  新版最终的预览验证由用户完成。
- 兼容提示：详情页「会转成」下面新增「兼容提示」卡片，按 Motion Photo / Ultra HDR /
  Ultra HDR 实况 / vivo 双文件分别提示对方设备或聊天软件可能的表现。
- Baseline Profile：`app/src/main/baseline-prof.txt` 是从真机采集的 1060 条
  `com/livebridge/` 规则（正式签名、不可调试、不跑 R8 的 `capture` 包采集）；
  构建时 AGP 自动合并并重映射，APK 内含 `assets/dexopt/baseline.prof`。
  真机上 `dumpsys package dexopt` 显示 `arm64: [status=speed-profile] [reason=install]`。
  没有引入 macrobenchmark 模块，也没有做前后启动耗时对比。
- 真机验证：卸载 1.0 debug 版后安装 1.1 release（flags 不再带 `DEBUGGABLE`）；
  首启同意 → 相册权限 → 首轮扫描 1309 张 / 可转 671 张；
  转换 `IMG_20250721_132907.jpg`（vivo 实况 + XDR）成功，显示「校验 4/4 项通过」，
  输出 `DCIM/LiveBridge/IMG_20250721_132907_HDR_MP.jpg`（9.6 MB）；
  切到 HDR 效果预览正常；设置页显示「版本 1.1」、崩溃日志 0 份。
  versionCode 4 时冷启动 `am start -W` 为 314ms，首轮扫描仍是 1309 / 671；
  详情页能看到兼容提示卡片。versionCode 5 只改了详情页返回回调和版本号，
  返回/预览与全套回归由用户统一验证。
- 正式签名与 1.0 的 debug 签名不同，已经装了 debug 版的手机需要先卸载再安装 1.1。
- 1.1 的 release APK 另存为 `/sdcard/Download/DSH-Go/LiveBridge-1.1-release.apk`，
  交接文档在 `/sdcard/Download/DSH-Go/LiveBridge-1.1-交接/`。
- 之前只含签名/R8 的中间 1.1（versionCode 3）和 versionCode 4 都已被 versionCode 5 取代，
  `v1.1` 标签已更新到最终提交。
- 用户没选的候选功能（局域网互传、一镜到底、系统照片选择器、iPhone 实况、
  传输中断续传和校验、应用商店上架）排进 2.0，难度评估见 `docs/NEXT_VERSION.md`。

#### Baseline Profile 重新采集步骤

1. `tools/g.sh :app:assembleCapture`，安装 `app/build/outputs/apk/capture/app-capture.apk`（同签名，可覆盖安装）。
2. 停用 ProfileInstaller、重置编译状态：
   ```
   am broadcast -a androidx.profileinstaller.action.SKIP_FILE --es EXTRA_SKIP_FILE_OPERATION WRITE_SKIP_FILE -n com.livebridge.hdr/androidx.profileinstaller.ProfileInstallReceiver
   am force-stop com.livebridge.hdr
   cmd package compile -f -m verify com.livebridge.hdr
   pm art clear-app-profiles com.livebridge.hdr
   ```
3. 冷启动并走关键路径（扫描、打开详情、切换 HDR、返回），至少等 5 秒。
4. 保存并导出：
   ```
   am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE -n com.livebridge.hdr/androidx.profileinstaller.ProfileInstallReceiver
   sleep 2; am force-stop com.livebridge.hdr
   cmd package dump-profiles --dump-classes-and-methods com.livebridge.hdr
   ```
   导出文件在 `/data/misc/profman/com.livebridge.hdr-primary.prof.txt`；
   只保留 `com/livebridge/` 的行写入 `app/src/main/baseline-prof.txt`。
5. 采集完删掉 skip 文件（否则正式包不安装 Baseline Profile）：
   ```
   am broadcast -a androidx.profileinstaller.action.SKIP_FILE --es EXTRA_SKIP_FILE_OPERATION DELETE_SKIP_FILE -n com.livebridge.hdr/androidx.profileinstaller.ProfileInstallReceiver
   ```
6. 重新 `tools/g.sh :app:assembleRelease`，安装后用 `dumpsys package dexopt` 确认
   `arm64: [status=speed-profile] [reason=install]`。

### v0.1

**已完成**
- core 全部功能 + 四关校验（结构 / 解码 / 回退一致 / 回归）
- Android 端注入：解码校验（`AndroidDecodeCheck`）、增益图编码（`AndroidGrayJpeg`，`Bitmap.compress`）
- 真实 HDR 预览：窗口按需切 `ActivityInfo.COLOR_MODE_HDR`，可变位图挂 `Gainmap`，用 ImageView 显示（用户已确认有效果）
- 首次全量扫描 4.5 分钟 → 约 13 秒（轻量探测 + 6 线程）
- 界面重写（2026-12-20）：
  - 相册页顶部常驻**方向开关**「vivo → 公版 ｜ 公版 → vivo」，记住上次的选择；目标格式自动决定，不再有下拉菜单
  - 筛选「全部 / 可转 / 实况 / HDR」跟着方向变（反向时没有 HDR）
  - 长按多选，底部一条「已选 N 张 · 可转 M 张　全选 / 取消 / 转换 M 张」；没选照片时没有转换按钮
  - 转换在**前台服务**里跑（`ConvertManager` + `ConvertService`），并发 2；相册页顶部有进度条和「停止」，转完发通知
  - 详情页只留预览（SDR / HDR）、「这是什么 / 当前方向 / 会转成」、转换按钮和结果；技术参数折叠在「详细信息」
  - 三个页签：相册 / 记录 / 设置；设置页的 HDR 标定参数和实验开关收在「高级」里

**2026-12-19 修掉的 bug**
- App 内合成增益图失败（手机上没有 ImageIO）→ 注入 `Bitmap.compress` 实现；真机验证转出成功，增益图与 ImageIO 参考逐像素比对平均差 0.001。
- 应用内 HDR 预览没有效果 → 窗口没设 HDR 色彩模式；`setGainmap` 要求位图可变，原来的 `copy(config, false)` 抛异常被吞掉。
- 水印被 HDR 提亮 → 见 §3 的蒙版 = 0 规则。
- 首次扫描 4.5 分钟 → App 的增量扫描用了整文件读取的完整解析。改用 `LiveBridge.scanItem` + 并行。
- 「已是标准格式」的照片被降透明度、没选照片时显示「转换 N 张」→ 已改。

**真机验证情况**
- 我验证过：方向开关可用、重启后记住；多选底栏；反向转换 1 张成功，输出在 `Pictures/LiveBridge`（JPG + MP4）。
- 用户自己测过正向批量、详情页、记录页、设置页，反馈「差不多没有问题」。
- 没验证到：完成通知的实际展示（只确认了通知渠道和权限已授予）；整册批量；「停止」；详情页的「打开」按钮。
- 之前转出的文件建议重转：它们用的是旧的增益逻辑（亮区被多提亮）。

**待办**
1. 把上面「没验证」的那几项在真机上过一遍（需要先关掉 DSH 的「防拉起服务 / 正在看屏幕」悬浮球，或者由用户点）。
2. 1.1 的需求见 `docs/NEXT_VERSION.md`：局域网互传、一镜到底、预测性返回、照片选择器、签名上架、Baseline Profile。
3. 高 maxGain 样本的 XDR 开/关截屏标定没做完（`tools/calib/pick.py` 已选出候选）。
4. vivo 相册显示 maxGain=4.49、4096×3512 的夜景时有肉眼可见的条纹——**这是 vivo 相册自己的 bug**，照片数据正常（已验证）。
5. 增益图是 3 通道（R=G=B）而不是参考样本那样的单通道。Android 文档明确允许彩色增益图；真机相册能正常打开，但严格的解码器没验证过。

## 6. 手机操控注意事项

- DSH 的「防拉起服务」和「正在看屏幕」悬浮球会把 DSH 切回前台、吃掉 `input tap`。驱动 App 界面前先让用户关掉，或者请用户自己点。
- `mcp__phone__run` 有时报「当前应用隐藏了无障碍内容」，这时改用 `android_shell` 的 `am start` + `input tap` 坐标 + `screencap`。
- `uiautomator` 和 `app_process` 在这个 shell 里不可用（缺 `BOOTCLASSPATH`，直接 abort）；`content query --where` 也会 abort。
- shell 命令里用 `&` 放后台的任务会在命令结束时被清掉；要跨命令存活就加 `setsid nohup`。
- 系统权限弹窗 / 支付 / 密码框用 `handoff`。
- 用户已授权：直接操作手机（只读照片）、Android Shell（Shizuku）。用户可能同时在用手机，重要操作前先说明。
