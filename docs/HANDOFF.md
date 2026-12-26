# LiveBridge 交接文档

> 2026-12-13 · vivo X100s Pro 上开发（无电脑，proot Ubuntu 本机编译）
> 2026-12-20 更新：界面重写完成，v0.1 可用。
> 2026-12-20 晚：1.0 代码写完（合规、导航条适配、稳定性 / 性能 / 无障碍），真机验证情况见 §5。版本计划见 `docs/NEXT_VERSION.md`。
> 2026-12-20：1.1 完成正式签名 + R8 + 联系邮箱，并按用户选择加入预测性返回、转换前兼容提示和
> Baseline Profile，真机验证通过。其余候选功能排进 2.0。
> 2026-12-20：2.0 完成系统照片选择器免权限导入、上架材料和「公版 Ultra HDR 实况转 vivo 双文件保留 HDR」修复，
> 版本号 2.0（versionCode 9），真机验证通过（用户确认 HDR 效果保留）；
> 一镜到底（SharedViewKit）以及局域网互传及续传校验经用户决定延后到下一版本。
> 2026-12-20 晚：修复新固件相机原片（尾块 `version=2200`）被误判为相册编辑副本；扫描缓存换名 v2。
> 2026-12-20 晚：2.0.1 完成相册排序、设置 → 高级 的「高级功能说明」链接、关于页重写、
> 基于 Gitee 发行版的「检查更新」和「完全离线模式」，并修复 `version=2200` 误判和
> HDR 判定阈值不生效；版本号 2.0.1（versionCode 10），同意版本 2 → 3，真机验证通过。
> 2026-12-20 晚：2.1 完成应用内「分享」、实况长按预览、系统分享菜单接收（单文件自动找
> 同名 JPG/MP4，按实况 ID 兜底）和分享导入后的「分享」转换界面；版本号 2.1（versionCode 11），
> 同意版本 3 → 4；系统相册分享导入已验证。用户第一次复测长按预览仍全黑、悬浮小窗分享面板
> 仍在小窗后面；第二轮改用 Media3 / ExoPlayer + TextureView、系统分享改新任务启动（失败自动
> 退回应用内面板），并新增「vivo 实况 + Ultra HDR 双文件」与细分公版目标；core 27 个测试通过，
> release 构建通过，`v2.1` 标签已于 2026-12-20 打在最终提交上并发布；用户复测长按预览可用（首次开播仍有轻微延迟/瞬间变形，暂时接受）、系统分享接收正常。
> 2026-12-20 晚：2.2 完成相册顶部菜单默认收起（方向 / 公版目标 / 筛选 / 排序收成一行摘要，可点击展开/收起）；
> 版本号 2.2（versionCode 12），未新增权限或改变信息处理方式，同意版本保持 4；用户真机确认「真机没问题」，
> `v2.2` 标签已打并发布。详见 `docs/RELEASE_2.2.md`。
> 2026-12-23：2.3 完成：转换输出时间对齐 EXIF 拍摄时间（MediaStore DATE_TAKEN/DATE_MODIFIED + 文件 mtime）、
> 记录页按每次转换批次分文件夹（封面预览、多选转发输出）、全应用系统触感反馈（performHapticFeedback，不新增权限）；
> 版本号 2.3（versionCode 13），同意版本保持 4；debug / release（R8）构建通过；
> 真机验证通过；另加入实况预览左下角可点击「实况」按钮与 Google Material `motion_photos_on` 图标。
> 详见 `docs/RELEASE_2.3.md`。
> 2026-12-24：2.4 完成记录页批次文件夹「原文件」索引与删除（按用户选择放在批次文件夹内；不移动原片，
> 而是按转换记录索引原片，用户主动确认后经应用内二次确认 + Android 系统删除确认删除；Android 10 逐个授权；
> 不新增权限、无新增组件，转换流程不变）；版本号 2.4（versionCode 14），同意版本 4 → 5；
> debug / release（R8）构建通过；待真机验证。详见 `docs/RELEASE_2.4.md`。
> 2026-12-24：2.4 已发布（`v2.4` 标签、Gitee / GitHub Release）；联系邮箱同步更新为 idealismo10@163.com。
> 2026-12-27：2.5 完成界面重写（相册、看图器与详情、记录、设置、同意页、法务页）和一镜到底
> （用稳定 API 自绘的转场，预测性返回手势驱动，不引入 SharedViewKit）；版本号 2.5（versionCode 15），
> 同意版本保持 5，core 未改动；`core:test` 27 个测试、`lintDebug`（0 error）、debug / release 构建通过；
> **未真机验证、未打标签、未发布**。
> 详见 `docs/UI_NOTES.md`（问题清单与改动）和 `docs/RELEASE_2.5.md`（待验证清单）。
> 一句话：把 vivo 老机型的实况照片和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。

## 1. 项目在哪

| 路径 | 内容 |
|---|---|
| `/root/workspace/LiveBridge/` | 工程（AGP 9.5.3 / Gradle 9.9.4 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / material3 1.5.0 / compileSdk 37.2 / minSdk 29 / targetSdk 36） |
| `core/` | 纯 Kotlin 核心库：解析、转换、校验、增益图合成、版本比较、内嵌视频提取（27 个 JUnit 测试全过） |
| `app/` | Android 界面（Compose + M3 Expressive）+ 平台适配器 |
| `docs/FINDINGS.md` | 实测字节级结构（vivo 尾块、标准格式参考、配对规则）——**先读这个** |
| `docs/HDR_CALIBRATION.md` | HDR 标定：`G = 1 + maxGain × 蒙版值`，阈值 `maxGain > 0` |
| `docs/UI_NOTES.md` | 界面重写的需求和完成情况：v0.1（2026-12-20）和 2.5（2026-12-27） |
| `docs/RELEASE_2.5.md` | 2.5 界面重写与一镜到底的范围、构建和**待真机验证清单** |
| `docs/NEXT_VERSION.md` | **版本计划**：1.0 / 1.1 / 2.0 / 2.0.1 / 2.1 已实现范围、延后版本的候选功能难度评估 |
| `docs/PRIVACY.md`、`docs/TERMS.md` | 隐私政策和用户协议（App 内全文在 `res/values/strings_legal.xml`，三处同步；2.0.1 起说明检查更新和完全离线模式） |
| `docs/ADVANCED.md` | **高级功能说明**：HDR 标定参数、实验开关、校验级别和排错（App 设置 → 高级 里有 GitHub / Gitee 链接） |
| `docs/RELEASE_2.0.md` | 2.0 功能范围、构建与真机验证结果、已知限制 |
| `docs/RELEASE_2.0.1.md` | 2.0.1 功能范围、构建与真机验证结果、已知限制 |
| `docs/RELEASE_2.1.md` | 2.1 功能范围、构建与真机验证结果、已知限制 |
| `docs/STORE_LISTING.md`、`docs/THIRD_PARTY.md` | 2.1 应用商店上架材料、第三方组件许可 |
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
tools/g.sh :core:test              # 27 个测试，约 15 秒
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
- **目标格式由方向和形态决定**（`ScanItem.forwardTarget(hasHdr)` / `reverseTarget()`）：实况要有配对视频才转实况；反向只有带视频的标准格式能拆回双文件。vivo XDR 只单向转成标准格式；公版 Ultra HDR 实况反向转 vivo 双文件时保留原公版 Ultra HDR 增益图，不生成 vivo XDR。

## 4. 转换能力

| 方向 | 目标 | 状态 |
|---|---|---|
| vivo 双文件 → Motion Photo | `Target.MOTION_PHOTO` | ✅ 测试通过 |
| vivo XDR → Ultra HDR | `Target.ULTRA_HDR` | ✅ 测试通过，真机转出成功 |
| vivo 实况+XDR → Ultra HDR 实况 | `Target.ULTRA_HDR_MOTION` | ✅ 测试通过 |
| Motion Photo → vivo 双文件 | `Target.VIVO_PAIR` | ✅ 测试通过，真机转出成功（相册识别待用户确认） |
| vivo 实况+XDR → vivo 实况+Ultra HDR 双文件 | `Target.VIVO_PAIR_ULTRA_HDR` | ✅ core 测试通过；真机相册识别待用户复测 |

vivo XDR 只单向（vivo → 标准），不生成 vivo XDR；公版 Ultra HDR 实况转回 vivo 双文件时保留原公版 Ultra HDR 增益图（2.0 修复）。
2.1 双文件目标：JPG 保留主图熵编码/EXIF/ICC，头部重建为标准 Ultra HDR（hdrgm XMP + MPF），用 vivo 蒙版合成增益图后追加 vivo 最简实况尾块；配对 MP4 逐字节原样保留，JPG 尾块与 MP4 使用同一个 28 字符实况 ID。

## 5. 当前状态

### 1.0（2026-12-20，上架优先）

代码已写完并编译通过，core 的 19 个测试全过（2.0 修复后为 20 个）。真机验证分两部分：我用无障碍自动点的部分（DSH 的「防拉起服务」会抢前台，自动化受限），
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

- `versionCode = 7`、`versionName = "1.1"`；release 开启 R8 混淆和资源压缩，规则在
  `app/proguard-rules.pro`（忽略 core 桌面兜底用到的 `java.awt` / `javax.imageio`）。
- 使用独立正式签名密钥（RSA 4096，PKCS12，别名 `livebridge`），
  证书 SHA-256 `8582c4aa90728fdaf9f76612fd91da41aae13ddbf95a596f6250d50c02d0367c`。
  密钥和密码备份在手机存储 `Download/DSH-Go/LiveBridge-signing/`。
- 隐私政策、用户协议、App 内文本同步为 1.1，联系邮箱填 `idealismo10@163.com`。
  没有新增权限或联网行为，`ConsentState.CURRENT_VERSION` 保持 1。
- 顺手修了 release lint 报的备份规则：只 include `sharedpref` 时，file 域本来就不会备份，
  删掉了 9 条不合法（路径不在 include 内）的 exclude。
- 预测性返回：最终实现是 `OnBackPressedCallback`（注册到 `OnBackPressedDispatcher`，
  API 29+ 通用），覆盖 started/progressed/cancelled/pressed；进度驱动详情层缩小/淡出，
  取消时弹簧回弹；拿不到 progress 或按下返回后先播 180ms 收尾过渡再关闭，不再退出应用。
  原来的 `Surface` 包装从 `AppNavHost` 移进了 `DetailScreen`。
  走过的弯路：`PredictiveBackHandler` 和直接注册平台 `OnBackAnimationCallback`
  在这种环境下都收不到回调（诊断日志只显示已注册，没有 started/progressed，按返回会退出 App）；
  `OnBackPressedCallback` 至少能收到最终返回。用户后来确认其设备更新系统后实际支持预测性返回手势，
  因此最终保留 `OnBackPressedCallback`，由系统更新后的进度事件驱动动画；用户已反馈当前版本可以了。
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
  详情页能看到兼容提示卡片。versionCode 5/6/7 只改了详情页返回回调和版本号，
  返回/预览与全套回归由用户统一验证。
- 正式签名与 1.0 的 debug 签名不同，已经装了 debug 版的手机需要先卸载再安装 1.1。
- 1.1 的 release APK 另存为 `/sdcard/Download/DSH-Go/LiveBridge-1.1-release.apk`，
  交接文档在 `/sdcard/Download/DSH-Go/LiveBridge-1.1-交接/`。
- 之前只含签名/R8 的中间 1.1（versionCode 3）和 versionCode 4/5/6 都已被 versionCode 7 取代，
  `v1.1` 标签已更新到最终提交。
- 用户当时没选的候选功能（局域网互传、一镜到底、系统照片选择器、iPhone 实况、
  传输中断续传和校验、应用商店上架）排进 2.0 考虑，难度评估见 `docs/NEXT_VERSION.md`；
  最终 2.0 只做了系统照片选择器导入和上架材料，其余延后。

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

### 2.1（2026-12-20，应用内分享 + 实况长按预览 + 系统分享导入）

- `versionCode = 11`、`versionName = "2.1"`；release 正式签名 + R8 构建通过，覆盖安装 2.0.1
  （同签名）成功；`v2.1` 标签已在 2026-12-20 打在最终提交上并发布。2.1 没有新增权限（INTERNET 仍仅检查更新）；
  第二轮新增第三方组件 AndroidX Media3 / ExoPlayer（Google 官方，仅本地播放实况，不统计、不联网）。
  签名已启用 **v2 + v3**（APK Signing Block 两者都有；minSdk 29 不需要 v1；v3.1 仅在密钥轮转时才有意义，
  v4 仅用于 adb 增量安装）；证书不变（SHA-256 `8582c4aa...d0367c`），可覆盖安装。最新 APK 21:31 已安装，
  21:31 那次安装也修掉了 TextureView 设置背景色导致的预览闪退。
- **应用内分享**：详情页转换结果区与记录页每条记录新增「分享」；`MediaOutput.shareIntent`
  用 MediaStore 输出 URI + 临时读权限，单文件 `ACTION_SEND`、JPG+MP4 双文件
  `ACTION_SEND_MULTIPLE`，不需要 FileProvider。全屏由当前 Activity 上下文启动系统分享面板；
  悬浮小窗 / 分屏时第二轮改为用「新任务」（`FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_MULTIPLE_TASK`）
  从应用上下文启动 chooser（等待 OriginOS「小窗分享」把系统面板作为小窗展开）；1 秒后如果
  本应用窗口仍保有焦点（面板没到前台），自动弹出应用内分享面板兜底（`ui/share/SharePanel.kt`，
  列出能接收文件的 App，点后直接启动目标）。启动与焦点状态写到
  `Android/data/com.livebridge.hdr/files/share_debug.log`，MainActivity 的焦点变化也记在那里。
  **第一轮复测：全屏正常、悬浮小窗 chooser 在应用小窗后面；第二轮改成新任务方式 + 应用内面板兜底，但用户未明确反馈悬浮小窗场景的最终表现（待补验）。**
- **实况长按预览**：`ui/detail/LivePhotoPreview.kt` + `DetailScreen`；vivo 实况播放配对 MP4，
  公版 Motion Photo 用 core 新方法 `LiveBridge.extractVideoTo` 流式提取到
  `cache/live_preview/` 后播放；`livePhotoLongPress` 用 pointerInput 监听约 0.4 秒长按，
  松手或翻页器接管时停止；不消费滑动事件，水平翻页仍可用；播放时窗口临时切回默认色彩模式，
  结束后恢复；退出详情/切换预览页/自绘清理时释放。第一轮用 VideoView（SurfaceView）时
  SDR/HDR 两页全程黑屏；第二轮改用 **AndroidX Media3 / ExoPlayer 1.11.1 + TextureView**
  （视频画进视图层，不依赖独立 Surface），准备/首帧/状态/错误写
  `Android/data/com.livebridge.hdr/files/live_preview.log`，4 秒内没有首帧会在界面上提示错误；
  首帧前保持 TextureView 透明、继续显示静态图，等视频尺寸已知并设好比例变换后再开播（避免黑屏
  和首次播放变形，视频尺寸 250ms 没回报时兜底直接开播）；**注意不要对 TextureView 调
  setBackgroundColor / setBackgroundDrawable（会抛 UnsupportedOperationException 闪退）**。用户已确认
  Media3 预览可用；首次开播仍有约 0.2 秒启动延迟和轻微瞬间变形，用户暂时接受，后续可预热优化。
- **系统分享菜单接收**：MainActivity 增加 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`
  （`image/*`、`video/*`）intent-filter；`ShareInbox` 暂存 URI，同意隐私政策后由 AppNavHost
  导入。`SharedMediaResolver` 按同目录同名找配套 JPG/MP4（无相对路径时全局唯一命中）；
  `SharedMediaCompleter` 再用已扫描媒体按实况 ID 找回原始 MP4 复制到导入 JPG 旁。
  导入后 `MainViewModel.showShared` 切到「分享」筛选并选中可转文件；缺少配套视频的
  vivo 实况不自动选中，方便点开详情「补选实况视频」。
- **补选实况视频**：`DetailScreen` 对导入且缺视频的 vivo 实况 JPG 显示卡片；选同名 MP4 后
  用 `MediaImporter.importTo` 直接复制到同目录同 base 的 `.mp4` 路径，重新扫描并刷新详情。
- **合规**：`PRIVACY.md`、`TERMS.md`、`strings_legal.xml` 更新到 2.1；同意版本 3 → 4
  （分享导入/应用内分享的说明）；第二轮补充 AndroidX Media3 / ExoPlayer 本地播放组件说明
  （2.1 尚未发布，同意版本保持 4）。`THIRD_PARTY.md` 与根目录 `NOTICE` 已同步 Media3。
- **分享接收诊断（第二轮）**：MainActivity / AppNavHost / MainViewModel 把系统分享的 Intent、
  URI、配套解析、导入结果、扫描匹配和 `showShared` 的形态/目标/选中数量写到
  `Android/data/com.livebridge.hdr/files/share_debug.log`；当前公版目标下都不能转时弹提示。
  用户复测发现第二轮安装后「相册 → 应用」分享失效，待看该日志定位（日志改动在最新构建中）。
  后续日志确认：21:25 那次分享实际导入成功（2 个文件、扫描匹配），只是分享的是已经转好的标准 Ultra HDR
  （`ALREADY_STANDARD`），当前目标不可再转所以未自动选中；已增加「已导入但当前公版目标不能转换」提示，
  用户随后确认分享恢复正常。
- **细分目标（第二轮）**：`AppSettings.forwardTarget`（`ForwardTarget` 枚举，持久化）；
  相册页「vivo → 公版」下新增「公版目标」下拉：自动 / 公版 Ultra HDR 实况单文件 /
  vivo 实况 + Ultra HDR 双文件 / 仅 Ultra HDR 静态图 / Motion Photo 单文件。
  core 新增 `Target.VIVO_PAIR_ULTRA_HDR`、`ScanItem.vivoLiveUltraHdrTarget`；
  `Converter.forwardToVivoPairUltraHdr` 输出 `stem_HDR_LIVE.jpg` + `stem_HDR_LIVE.mp4`
  （MP4 原样保留，JPG 标准 Ultra HDR + vivo 最简实况尾块，ID 沿用 MP4）；
  `Verify.run` 支持 JPG 末尾附加尾块；修复 `VivoTail.parse` cameralbum 块偏移
  （原来 `cameralbumId` 恒为 null）。详情页「会转成 / 不能转 / 兼容提示」同步新目标。
- **验证**：
  - core 27 个测试全过（新增 `extractVideoToFile`、`convertVivoLiveHdrToVivoPairUltraHdr`、
    `vivoPairUltraHdrRequiresHdrAndVideo`）；debug/release 构建通过（第二轮 release 包
    3.87 MB，SHA-256 `07e160b3d2028fadb9f0d6a1605babd4cfb0502c1b481312a40835eef9bfe6d5`）。
  - 覆盖安装 2.1 成功；同意版本 4 的新同意页显示并接受。
  - vivo 相册分享一张动态照片到本 App：Toast「已导入 2 个文件」，自动切到「分享」筛选，
    该照片选中、底部显示「已选 1 张 · 可转 1 张 / 转换 1 张」。
  - 冷启动 `file://` 单文件分享意图：自动补出同名 MP4，导入 2 个文件并进入「分享」筛选。
  - **用户第一次复测（2026-12-20 晚）**：长按预览整个按住期间仍全黑（SDR/HDR 都是）；应用内分享
    全屏正常、悬浮小窗模式分享面板仍在应用小窗后面；系统相册分享接收用户确认没问题。
    以上黑屏/小窗问题第一轮未解决，`v2.1` 标签未打。
- **用户第二批复测 / 发布状态**：长按预览可用（Media3 + TextureView，首次开播仍有轻微延迟/变形，用户接受）；
  相册 → 应用分享恢复正常（之前那次分享的是已转好的标准 Ultra HDR，导入成功但不自动选中）；
  `v2.1` 已发布。悬浮小窗分享的第二轮实现、新双文件目标在 vivo 相册的实况/HDR 显示尚无明确反馈，保留为待补验。
- **未验证**：「补选实况视频」缺视频场景、其他分享来源（微信/QQ/文件管理器）、Android 10 /
  部分授权边界；悬浮小窗分享最终表现；新双文件目标在 vivo 相册的识别与 HDR 显示。详见 `docs/RELEASE_2.1.md`。

### 2.0.1（2026-12-20，排序 + 检查更新 + 离线模式 + 高级说明）

- `versionCode = 10`、`versionName = "2.0.1"`；release 正式签名 + R8 构建通过，覆盖安装 2.0
  （同签名）成功；`v2.0.1` 标签打在最终提交上。2.0.1 没有新增第三方 SDK / 依赖。
  - 版本号约定：以后每次更新至少递增 0.01（或 0.001）来体现更新，并同步 `versionCode`；
    当前采用三段式版本号（如 2.0.1、2.0.2）。
- **相册排序**：`data/GallerySort.kt` + `AppSettings.sort` + 相册页 `SortRow`。6 种排序：
  时间晚到早（默认）、时间早到晚、名称 A→Z / Z→A、大小大→小 / 小→大；选择持久化。
  时间优先解析文件名中的相机时间戳，取不到用文件修改时间。
- **高级功能说明**：新增 `docs/ADVANCED.md`；设置 → 高级 的卡片里新增 GitHub / Gitee
  两个 `LinkRow` 指到该文件（App 自己不加载网页，交给系统浏览器）。
- **关于页**：`settings_about_desc` 按 README 重写；关于卡片内新增「完全离线模式」开关
  和「检查更新」入口，保留 GitHub / Gitee 仓库链接。
- **检查更新**：`data/UpdateChecker.kt` 用系统 `HttpURLConnection` + `org.json` 访问
  `https://gitee.com/api/v5/repos/idealismo10/LiveBridge/releases/latest`，读取 `tag_name`、
  `name`、`body` 和 `assets[].browser_download_url`（优先 `.apk`）；`core/VersionCompare.kt`
  按段比较版本号（支持 `v2.0.1`）。About 卡片内维护检查中 / 有新版 / 已是最新 / 失败弹窗。
  Manifest 新增 `INTERNET`；只有用户主动点击时才联网，请求不带照片或账号信息。
  「有新版」弹窗的「去下载」优先打开发行版 APK 资源，没有则打开
  `https://gitee.com/idealismo10/LiveBridge/releases/tag/<tag>`。
- **完全离线模式**：`AppSettings.offlineMode` 持久化，默认关闭；开启后关于页的检查更新
  行禁用并显示「已开启完全离线模式，不访问网络」，代码不会发起网络请求。
- **修复：`version=2200` 新固件原片误判**（上一轮已做，含在 2.0.1）：
  `Probe.EDIT_KEYS` 按相册编辑字段判断（`editSource`、`editedSourceInfo`、`close.livephoto`、
  `photo/livephoto.original/base.*`），不再看 `version`；标准格式先判 `ALREADY_STANDARD`。
  `ScanCache` 文件名改为 `scan_cache_v2.json`，升级后强制重扫（清理旧 `scan_cache.json`）。
- **修复：HDR 判定阈值不生效**：`HdrParams` 新增 `minMaxGain` 构造参数，`AppSettings.toHdrParams`
  传入设置里的阈值；`HdrModel.hasVisibleHdr` 要求 `maxGain > 0 && maxGain >= minMaxGain`；
  `AppSettings.hasHdr` 与 `HdrPreviewLoader.simulate` 同步。影响界面「可转」、详情 HDR 预览和转换。
- **合规**：`docs/PRIVACY.md`、`docs/TERMS.md`、`res/values/strings_legal.xml` 更新到 2.0.1：
  新增 INTERNET 权限与检查更新说明、Gitee 第三方服务说明、完全离线模式；`ConsentState.CURRENT_VERSION`
  2 → 3，升级后重新同意。法务文本写明 2.0 的「不联网」是历史事实，2.0.1 起只在主动检查更新时联网。
- **测试**：core 24 个测试全过（新增版本号比较、`version=2200` 原片/编辑副本区分、
  `HdrParams.minMaxGain` 阈值、真实原片 `IMG_20261220_185839.jpg/.mp4` 探测+转换回归）。
- **真机验证**（vivo X100s Pro / Android 17）：
  - 覆盖安装 2.0.1，`dumpsys package` 显示 `versionName=2.0.1`、`versionCode=10`；
    首次打开弹出新版同意页（摘要含「仅主动检查更新时访问 Gitee，可开启完全离线模式」），
    同意后进入相册；完整扫描 1309 张 / 当前方向可转 659 张。
  - 相册默认「时间：晚到早」顶部是 `IMG_20261220_185839.jpg`（实况 · HDR · vivo，不再显示编辑副本）；
    下拉 6 个排序选项可见，切到「时间：早到晚」后最旧照片在前，再切回默认。
  - 设置 → 高级 显示 GitHub / Gitee 的「高级功能说明」链接；点 Gitee 能拉起浏览器选择。
  - 设置 → 关于显示版本 2.0.1 和新介绍；点「检查更新」成功访问 Gitee，返回
    「已是最新版本 / 当前版本 2.0.1 已是最新。」（Gitee 最新发行版当时为 v2.0）。
  - 打开「完全离线模式」后检查更新行禁用并显示离线提示；关闭后恢复。
  - 更早用真实原片做过的 core 探测+完整转换回归通过：识别为 vivo 实况 + XDR、可转 Ultra HDR 实况。
- **未验证**：Gitee 尚无 v2.0.1 发行版，所以「发现新版本」弹窗和下载跳转路径尚未真机验证
  （2.0.1 上传到 Gitee Releases 后可用 2.0 验证）；名称/大小四种排序未逐项截图验证；
  断网/超时的检查更新失败弹窗未真机验证；全新安装首启同意未重装验证。
  详见 `docs/RELEASE_2.0.1.md`。

### 2.0（2026-12-20，系统照片选择器 + 上架材料）

- `versionCode = 9`、`versionName = "2.0"`；release 正式签名 + R8 构建通过，覆盖安装 1.1
  （同签名）成功；`v2.0` 标签在最终提交上。
- 2.0 没有新增第三方 SDK / 依赖；详情页仍保持 1.1 的 Compose 覆盖层（不做独立 Activity）。
  一镜到底（SharedViewKit）曾在开发过程中接入并验证，用户收尾时决定放到下一版本，
  2.0 最终包已移除 AAR、依赖、独立 `DetailActivity`/`DetailTransition` 和设置页转场状态；
  `NOTICE` 只保留项目版权，`docs/THIRD_PARTY.md` 只列既有基础依赖。
- **照片选择器导入**：
  - 相册页顶部「导入」按钮；无权限时权限说明页也有「从相册选择导入（无需授权）」。
  - 「从相册选择」用 `PickMultipleVisualMedia`（失败时退回 `OpenMultipleDocuments`），
    「从其它文件夹导入」用 `OpenMultipleDocuments`。
  - `data/MediaImporter.kt` 流式复制选中 URI 到应用私有 `files/imported`，只接受 JPG/JPEG 与 MP4，
    先写 `.part` 再改名，失败/取消会清理；`data/ImportStore.kt` 统一分配不冲突名字
    （同名 JPG/MP4 共用后缀，保持配对）。
  - `ScanRepository` 增加 `GalleryAccess.IMPORT_ONLY`；FULL/PARTIAL 合并扫描导入目录；
    `ImportStore.dir` 的文件在 `GalleryItem.uri` 为 null（缩略图走 File）。
  - `ScanCache.scanFiles` 的 JPG/MP4 配对改为「同目录 + 同名 base」，避免相机目录与导入目录同名错配；
    同一目录内行为不变。
  - 设置 → 隐私与数据 →「清除导入的文件」调用 `ImportStore.clear`，并让相册下次进入重新扫描
    （`MainViewModel.invalidateScan`）。
- **2.0 修复：公版 HDR 实况反向转 vivo 双文件保留 Ultra HDR**：
  - `Converter.reverseToVivoPair` 对 `ULTRA_HDR_MOTION` 保留原公版增益图，重建主图标准 XMP/MPF
    （`Primary` + `GainMap`），再把 vivo 最小实况尾块追加到文件最后；不生成 vivo XDR 蒙版，
    也不写 `com.vivo.xdr.maxGain`。找不到增益图时会失败并提示，不会静默丢 HDR。
  - 如果源 MP4 已带 vivo uuid，就沿用它的 28 字符 ID；否则生成新 ID，保证 JPG 尾块和 MP4 的 ID 一致。
  - 新增 core 测试 `reverseHdrMotionPhotoToVivoPairKeepsUltraHdr`（增益图逐字节保留、XMP/MPF 结构、
    视频字节、ID 一致）和 `reversePlainMotionPhotoToVivoPairStillWorks`（无 HDR 路径）；
    core 共 20 个测试。
  - 用户提供的 `Pictures/WeiXin/mmexport1792899606115.jpg/.mp4` 是「主图 + 独立增益图 + vivo 尾块」的例子
    （其增益图是 Apple `HDRGainMap` 元数据）；App 暂不把 Apple 元数据识别为 HDR，后续可加兼容。
- **合规**：
  - `docs/PRIVACY.md`、`docs/TERMS.md`、`res/values/strings_legal.xml` 更新到 2.0：
    系统照片选择器/文件选择器导入、清除导入的文件、2.0 仍不联网、无网络权限。
  - `ConsentState.CURRENT_VERSION` 1 → 2；升级安装后会重新显示同意页。
- **上架材料**：`docs/STORE_LISTING.md`、`docs/THIRD_PARTY.md`、`docs/RELEASE_2.0.md`；
  应用商店尚未提交，账号/实名/资质/截图/提交由用户完成。
- **真机验证（vivo X100s Pro，Android 17）**：
  - 覆盖安装 2.0 后弹出新同意页；关于页显示版本 2.0；完整扫描 1309 张 / 可转 671 张。
  - 详情页打开/返回、工具栏返回、系统返回键和左侧边缘返回手势均可正常关闭详情（1.1 的覆盖层方式）；
    在详情页转换一张成功，显示校验 4/4；测试记录与输出已删除。
  - 照片选择器导入单张 JPG 成功（1309 → 1310）；用系统文件选择器从 Download 测试目录全选导入
    同名 JPG+MP4 成功（1311 张 / 可转 672 张，识别为「实况 · HDR · vivo」）。
  - 在系统设置把权限改为「禁止」后：权限说明页可无权限导入，导入后显示「共 1 张 · 可转 1 张」和
    「未授权读取相册，只显示导入的照片」；恢复完整权限后相册数量正确恢复。
  - 设置 →「清除导入的文件」删除导入副本并重新扫描回 1309 张 / 671 张；测试结束后已清理。
  - versionCode 9（含 HDR 修复）覆盖安装成功；转换公版 Ultra HDR 实况
    `IMG20250626074007.jpg` 为 vivo 双文件成功，输出到 `Pictures/LiveBridge/`：
    主图 XMP 含 `hdrgm:Version="1.0"`，Container 为 Primary+GainMap，增益图有效载荷与源逐字节一致，
    JPG 和 MP4 的实况 ID 一致；用户已在 vivo 真机上确认转换结果保留了 HDR 效果（2026-12-20 用户反馈「奏效了」）。
- **未验证**：Android 10、无系统照片选择器的设备、多文件（>2）/取消/超大文件/存储不足、
  没有 Google Play 服务的设备、完整批量回归；Baseline Profile 仍是 1.1 采集，2.0 未重采。
  详见 `docs/RELEASE_2.0.md`。
- `docs/NEXT_VERSION.md` 已补记 2.0 已选功能和延后项；一镜到底（SharedViewKit）与局域网互传（LocalSend 兼容）
  及续传校验按用户决定排到下一版本（互传草稿仍在 `/root/workspace/tmp/share-draft/`，未进 git、未编译）。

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
