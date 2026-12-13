# LiveBridge 交接文档

> 2026-12-13 · vivo X100s Pro 上开发（无电脑，proot Ubuntu 本机编译）
> 一句话：把 vivo 老机型的实况照片和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。

## 1. 项目在哪

| 路径 | 内容 |
|---|---|
| `/root/workspace/LiveBridge/` | 工程（AGP 9.5.3 / Gradle 9.9.4 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / material3 1.5.0 / compileSdk 37.2 / minSdk 29 / targetSdk 36） |
| `core/` | 纯 Kotlin 核心库：解析、转换、校验、增益图合成（16 个 JUnit 测试全过） |
| `app/` | Android 界面（Compose + M3 Expressive）+ 平台适配器 |
| `docs/FINDINGS.md` | 实测字节级结构（vivo 尾块、标准格式参考、配对规则）——**先读这个** |
| `docs/HDR_CALIBRATION.md` | HDR 标定：`G = 1 + maxGain × 蒙版值`，阈值 `maxGain > 0` |
| `tools/g.sh` | **唯一构建入口**（文件锁串行，手机内存只够一个 Gradle） |
| `tools/wrap-buildtools.sh` | 给 x86_64 的 aapt2/zipalign 套 qemu（手机是 arm64） |
| `env.sh` | JAVA_HOME / ANDROID_HOME / Gradle 路径 |
| `tools/calib/*.py` | 标定脚本（scan / pick / fit / meta） |
| `/root/workspace/tmp/` | 分析脚本和中间产物（analyze.py、vivoparse.py、calib/ 等） |
| 测试样本 | `core/src/test/resources/samples/`（10 个真机样本 + MANIFEST.json） |

## 2. 构建与安装

```bash
cd /root/workspace/LiveBridge
tools/g.sh :core:test              # 16 个测试，约 15 秒
tools/g.sh :app:assembleDebug      # 出 APK，约 20–60 秒
cp app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/DSH-Go/LiveBridge-debug.apk
```

安装（Shizuku 已连，shell 身份读不了 /sdcard 的 FUSE 文件，要先拷到 /data/local/tmp）：
```
cp /sdcard/Download/DSH-Go/LiveBridge-debug.apk /data/local/tmp/lb.apk && pm install -r /data/local/tmp/lb.apk
am start -n com.livebridge.hdr/.MainActivity
```

工具链注意事项：
- AGP 9 内置 Kotlin 支持，**不要**应用 `kotlin("android")` 插件。
- AGP 首次构建会自动装 build-tools，装完跑一次 `tools/wrap-buildtools.sh`。
- material3 1.5.0 不依赖 material-icons-core，`Icons.*` 不可用，用 `app/src/main/res/drawable/` 里的矢量图标。
- material3 源码在 `/root/workspace/tmp/m3src/src/`，查 API 签名用。

## 3. 核心逻辑已验证的结论

- **vivo 实况** = JPG + 同名 MP4，靠尾部 JSON 的 `com.android.camera.livephoto`（28 字符 ID）配对。
- **vivo XDR** = SDR 主图 + 尾部半分辨率「高光蒙版」JPEG + `com.vivo.xdr.maxGain`。
- **增益公式**：`G(x,y) = 1 + maxGain · v(x,y)`，v 是蒙版编码值（0..1）。maxGain 是「额外增益」不是倍率，`> 0` 就有 HDR。
- **标准格式**：主图 → 增益图 → 视频，长度靠 XMP `Container:Directory` 定位，**绝不从文件尾反扫 EOI**。
- OPPO 的视频段在 moov 后有 14723 字节私有尾巴，不是合法 box；`Mp4.walk` 遇到非法 box 会扫剩余区域找末尾的 uuid。

## 4. 转换能力

| 方向 | 目标 | 状态 |
|---|---|---|
| vivo 双文件 → Motion Photo | `Target.MOTION_PHOTO` | ✅ 测试通过 |
| vivo XDR → Ultra HDR | `Target.ULTRA_HDR` | ✅ 测试通过 |
| vivo 实况+XDR → Ultra HDR 实况 | `Target.ULTRA_HDR_MOTION` | ✅ 测试通过 |
| Motion Photo → vivo 双文件 | `Target.VIVO_PAIR` | ✅ 测试通过（实验：相册识别待真机验证） |

HDR 只单向（vivo → 标准），这是用户要求。

## 5. 当前状态与已知问题

**已完成**
- core 全部功能 + 四关校验（结构 / 解码 / 回退一致 / 回归）
- app 五个页面骨架（相册 / 任务 / 记录 / 设置 / 详情），M3 Expressive 主题、动态取色、edge-to-edge
- 增量扫描缓存（`ScanCache`，按路径+大小+修改时间），启动自动扫描
- Android 端解码校验注入（`AndroidDecodeCheck`）
- 真实 HDR 预览：合成增益图挂成 Android 14 `Gainmap`（`HdrPreviewLoader.attachGainmap`）

**今天修掉的 bug**
- 「解码未通过」：校验用了 JVM 的 ImageIO，手机上没有 → 改成注入 BitmapFactory
- **增益图条纹**（最关键）：手写的灰度 JPEG 编码器 DCT 常数错了 → 删掉，改用 ImageIO / `Bitmap.compress`
- 实况反向转换入口：详情页对标准格式文件现在给「拆成 vivo 双文件」

**待修（按优先级）**
1. **Android 端 GrayJpeg.delegate 还没注入**：现在 core 的 `GrayJpeg.encode` 优先用注入的编码器，没有就用 JVM ImageIO——**手机上没有 ImageIO**，所以 App 内合成增益图会失败。要在 `AndroidPixelDecoder` 旁边加一个用 `Bitmap.compress(JPEG)` 的实现并在 `App.onCreate` 里 `GrayJpeg.delegate = ...`。**这是下一步第一件事。**
2. **扫描性能**：首次全量扫描约 8 张/秒（1307 张要 2.5 分钟）。原因可能是 `Probe.quick` 对标准格式文件做了整文件 EOI 扫描（`claimsStandard` 分支）。有缓存后第二次秒开，但首次要优化。
3. **「已是标准格式」的照片被降透明度**：现在它们能反向转了，不该当跳过处理（`GalleryScreen.kt:359/400`）。
4. 没选照片时就显示「转换 N 张」按钮（`GalleryScreen.kt:117-130`）。
5. vivo 相册显示 maxGain=4.49、4096×3512 的夜景时有肉眼可见的条纹——**这是 vivo 相册自己的 bug**，照片数据正常（已验证），转成标准格式后在别的手机上不会有。
6. 任务页 / 记录页 / 设置页没做过真机验证。
7. 高 maxGain 样本的 XDR 开/关截屏标定没做完（`tools/calib/pick.py` 已选出候选）。

**下周（MiniMax 额度恢复后）**：M3 Expressive 精细设计。

## 6. 手机操控注意事项

- DSH App 一轮结束会自动切回前台，`android_shell` 命令之间会丢焦点；要截 App 的屏，把「打开 → 等待 → 截屏」塞进同一条命令，或用 `PixelCopy` 在 App 内截。
- 系统权限弹窗 / 支付 / 密码框用 `handoff`。
- 用户已授权：直接操作手机（只读照片）、Android Shell（Shizuku）。
