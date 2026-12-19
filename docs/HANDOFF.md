# LiveBridge 交接文档

> 2026-12-13 · vivo X100s Pro 上开发（无电脑，proot Ubuntu 本机编译）
> 2026-12-19 更新：修掉增益图编码、HDR 预览、水印提亮、扫描性能、相册页两处逻辑（见 §5）。
> 一句话：把 vivo 老机型的实况照片和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。

## 1. 项目在哪

| 路径 | 内容 |
|---|---|
| `/root/workspace/LiveBridge/` | 工程（AGP 9.5.3 / Gradle 9.9.4 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / material3 1.5.0 / compileSdk 37.2 / minSdk 29 / targetSdk 36） |
| `core/` | 纯 Kotlin 核心库：解析、转换、校验、增益图合成（18 个 JUnit 测试全过） |
| `app/` | Android 界面（Compose + M3 Expressive）+ 平台适配器 |
| `docs/FINDINGS.md` | 实测字节级结构（vivo 尾块、标准格式参考、配对规则）——**先读这个** |
| `docs/HDR_CALIBRATION.md` | HDR 标定：`G = 1 + maxGain × 蒙版值`，阈值 `maxGain > 0` |
| `docs/UI_NOTES.md` | UI 重写需求（用户口述的痛点）——重写界面前先读 |
| `tools/g.sh` | **唯一构建入口**（文件锁串行，手机内存只够一个 Gradle） |
| `tools/wrap-buildtools.sh` | 给 x86_64 的 aapt2/zipalign 套 qemu（手机是 arm64） |
| `env.sh` | JAVA_HOME / ANDROID_HOME / Gradle 路径 |
| `tools/calib/*.py` | 标定脚本（scan / pick / fit / meta） |
| `/root/workspace/tmp/` | 分析脚本和中间产物（analyze.py、vivoparse.py、calib/、bench/ 等） |
| 测试样本 | `core/src/test/resources/samples/`（10 个真机样本 + MANIFEST.json） |

## 2. 构建与安装

```bash
cd /root/workspace/LiveBridge
tools/g.sh :core:test              # 18 个测试，约 15 秒
tools/g.sh :app:assembleDebug      # 出 APK，约 20–60 秒
cp app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/DSH-Go/LiveBridge-debug.apk
```

安装（Shizuku 已连，shell 身份读不了 /sdcard 的 FUSE 文件，要先拷到 /data/local/tmp）：
```
cp /sdcard/Download/DSH-Go/LiveBridge-debug.apk /data/local/tmp/lb.apk && pm install -r /data/local/tmp/lb.apk
am start -n com.livebridge.hdr/.MainActivity
```
`pm install` 有时长达 40 秒以上，一条命令里别在它后面接别的步骤，分成两条。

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

## 4. 转换能力

| 方向 | 目标 | 状态 |
|---|---|---|
| vivo 双文件 → Motion Photo | `Target.MOTION_PHOTO` | ✅ 测试通过 |
| vivo XDR → Ultra HDR | `Target.ULTRA_HDR` | ✅ 测试通过，真机转出成功 |
| vivo 实况+XDR → Ultra HDR 实况 | `Target.ULTRA_HDR_MOTION` | ✅ 测试通过 |
| Motion Photo → vivo 双文件 | `Target.VIVO_PAIR` | ✅ 测试通过（实验：相册识别待真机验证） |

HDR 只单向（vivo → 标准），这是用户要求。

## 5. 当前状态与已知问题

**已完成**
- core 全部功能 + 四关校验（结构 / 解码 / 回退一致 / 回归）
- app 五个页面骨架（相册 / 任务 / 记录 / 设置 / 详情），M3 Expressive 主题、动态取色、edge-to-edge
- 增量扫描缓存（`ScanCache`，按路径+大小+修改时间），启动自动扫描
- Android 端解码校验注入（`AndroidDecodeCheck`）
- Android 端增益图编码注入（`AndroidGrayJpeg`，`Bitmap.compress`；灰度用 R=G=B 的 ARGB 位图承载）
- 真实 HDR 预览：窗口按需切 `ActivityInfo.COLOR_MODE_HDR`，可变位图挂 `Gainmap`，用 ImageView 显示
- 首次全量扫描 4.5 分钟 → 约 13 秒（轻量探测 + 6 线程）

**2026-12-19 修掉的 bug**
- **App 内合成增益图失败**：core 的 `GrayJpeg.encode` 没有注入时走 JVM ImageIO，手机上没有 → 加 `AndroidGrayJpeg` 并在 `App.onCreate` 注入；ImageIO 兜底拆成独立类 `JvmGrayJpeg`，Android 上不加载。
  真机验证：`IMG_20250721_194317.jpg` → Ultra HDR 成功，四关全过；手机编出的增益图与 ImageIO 参考逐像素比对，平均差 0.001、最大差 8。
- **应用内 HDR 预览没有效果**：两个原因——窗口没设 HDR 色彩模式；`setGainmap` 要求位图可变，原来的 `copy(config, false)` 抛异常被 `runCatching` 吞掉，悄悄退回 8 位模拟。
- **水印被 HDR 提亮**：见 §3 的蒙版 = 0 规则。
- **首次扫描 4.5 分钟**：App 的增量扫描用了整文件读取的完整解析（不是文档原来说的 `Probe.quick` 的 `claimsStandard` 分支）。改用 `LiveBridge.scanItem` + 并行。
- **相册页**：「已是标准格式」的照片不再降透明度、不再挂跳过横幅；没选照片时不再显示「转换 N 张」（原来点一下会把当前筛选下 947 张全转了）。

**待办（按优先级）**
1. **UI 整体重写**（用户明确要求）：考虑用户痛点重新设计，需求见 `docs/UI_NOTES.md`（转换方向要常驻开关等）。动手前先问用户几个使用上的问题。
2. **用户还没确认 HDR 预览是否真的有效果**（`dumpsys` 已确认窗口是 `COLOR_MODE_HDR`、页面显示「真实 HDR」，但截图看不出 HDR，需要用户肉眼确认）。
3. **之前转出的文件建议重转**：它们用的是旧的增益逻辑（亮区被多提亮）。
4. 任务页 / 记录页 / 设置页没做过真机验证。
5. 高 maxGain 样本的 XDR 开/关截屏标定没做完（`tools/calib/pick.py` 已选出候选）。
6. vivo 相册显示 maxGain=4.49、4096×3512 的夜景时有肉眼可见的条纹——**这是 vivo 相册自己的 bug**，照片数据正常（已验证），转成标准格式后在别的手机上不会有。
7. 增益图是 3 通道（R=G=B）而不是参考样本那样的单通道。Android 文档明确允许彩色增益图；真机相册能正常打开，但严格的解码器没验证过。

## 6. 手机操控注意事项

- DSH App 一轮结束会自动切回前台，`android_shell` 命令之间会丢焦点；要截 App 的屏，把「打开 → 等待 → 截屏」塞进同一条命令。
- 驱动 App 界面用 `mcp__phone__run`（`open` app → `wait` → `tap` 文字 → `read`），比 `input tap` 坐标稳。
- shell 命令里用 `&` 放后台的任务会在命令结束时被清掉；计时循环要放在一条命令的前台（单条上限 60 秒）。
- `uiautomator` 和 `app_process` 在这个 shell 里不可用（缺 `BOOTCLASSPATH`，直接 abort）；`content query --where` 也会 abort。
- 系统权限弹窗 / 支付 / 密码框用 `handoff`。
- 用户已授权：直接操作手机（只读照片）、Android Shell（Shizuku）。用户可能同时在用手机，界面状态会被打断，重要操作前先说明。
