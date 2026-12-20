# LiveBridge · 实况互通

把 vivo 老机型（X100s Pro 实测）拍的**实况照片**和 **XDR 照片**转成国际标准格式，让别的手机、相册、桌面看图软件也能正常显示。

- **动图**：vivo 双文件（`JPG` + 同名 `MP4`）↔ Google Motion Photo **单文件**（双向）
- **HDR**：vivo 私有 XDR → **Ultra HDR**（ISO 21496-1 增益图，单向）

> 为什么要它：vivo 老机型的实况是「JPG + MP4 两个文件 + 私有尾块」，别的手机不认；
> HDR 是「SDR 主图 + 私有高光蒙版」，相册里看着有 HDR，传出去就没了。

## 特性

- **不重新编码**：主图像素数据、EXIF、ICC 全部整段拷贝，只重建头部（XMP / MPF）和尾部。
- **用真实的高光蒙版**：vivo 照片尾部有一张半分辨率的蒙版 JPEG，标出了显示端会提亮的区域，
  用它生成增益图，比按亮度瞎猜准得多。
- **四关校验**：转换后跑结构 / 解码 / 回退一致 / 回归（两次转换字节级稳定），任一失败不落盘。
- **不改原件**：先写临时文件，fsync 后 rename，绝不覆盖源文件。
- **增量扫描**：按路径 + 大小 + 修改时间缓存识别结果，只重新识别变化的文件。
- **Android 14+ 真实 HDR 预览**：把合成的增益图挂成系统 `Gainmap`，在 HDR 屏上真实提亮。

## 技术要点

### vivo 私有格式（实测）

```
JPG 尾部（EOI 之后）：
  [130 字节头] [可选：高光蒙版 JPEG] streaminfo×N "streamcount" vivo{JSON} "cameralbum!" <28 字符 ID>
MP4 尾部：uuid("vivoMediaExtInfo") + JSON + cameralbum
配对：两侧 JSON 里的 com.android.camera.livephoto 必须相等
```

### HDR 增益模型（标定结论）

```
maxGain 是「额外增益」，不是倍率；>0 就有 HDR 效果
G(x,y) = 1 + maxGain × v(x,y)        v = 高光蒙版的编码值（0..1）
增益图：GainMapMax = log2(1 + maxGain)，offset 全 0
```

详见 [`docs/HDR_CALIBRATION.md`](docs/HDR_CALIBRATION.md)、字节级结构见 [`docs/FINDINGS.md`](docs/FINDINGS.md)。

### 标准格式

主图 → 增益图 → 视频，顺序固定、视频必须最后；长度靠 XMP 的 `Container:Directory` 定位，
**绝不从文件尾反扫 EOI**（视频字节里会出现 `FF D9`）。MPF 里主图 attr `0x00030000`、增益图 attr `0`，
offset 相对 TIFF 头。

## 工程结构

| 目录 | 内容 |
|---|---|
| `core/` | 纯 Kotlin/JVM 核心库：解析、序列化、转换、校验、增益图合成（不依赖 Android） |
| `app/` | Android 界面（Jetpack Compose + Material 3 Expressive）+ 平台适配器 |
| `docs/` | 实测结构、HDR 标定、交接文档 |
| `tools/` | 构建入口、x86_64 工具包装脚本、标定脚本 |

平台能力通过注入提供，core 保持纯 JVM：`PixelDecoder`（像素解码）、`DecodeCheck.delegate`（解码校验）、
`GrayJpeg.delegate`（灰度 JPEG 编码）。

## 构建

- JDK 21 / Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / compileSdk 37 / minSdk 29
- SDK 放在 `$ANDROID_HOME`，本机路径写 `local.properties`（不入库）

```bash
tools/g.sh :core:test           # 核心库测试
tools/g.sh :app:assembleDebug   # 出 APK
tools/g.sh :app:assembleRelease # 正式签名 + R8，出 app-release.apk
tools/g.sh :app:assembleCapture # 采集 Baseline Profile 用（正式签名、不混淆、不可调试）
```

正式签名读取工程根目录的 `signing.properties`（已被 `.gitignore` 忽略，含 `storeFile` /
`storePassword` / `keyAlias` / `keyPassword`）。没有这个文件时 release 仍可构建，但产物未签名；
密钥和密码请自行保管，不要提交到仓库。

`app/src/main/baseline-prof.txt` 是 1.1 在真机上采集的 Baseline Profile 规则，构建时由 AGP
合并进 APK 的 `assets/dexopt/`；重新采集步骤见 `docs/HANDOFF.md`。

> 在 ARM64 设备（如手机上的 proot Ubuntu）本机编译时，官方 `aapt2` / `zipalign` 只有 x86_64 版本，
> 需要用 qemu-user 包一层：见 `tools/wrap-buildtools.sh`。

## 测试样本

`core/src/test/resources/samples/` 里的真机样本**不入库**（是开发者的私人照片，含拍摄时间地点）。
需要时把自己的照片放进去，`MANIFEST.json` 里记录了每个样本的期望值，详见该目录的 `README.md`。

## 已知限制

- HDR 只单向转（vivo → 标准）：vivo 的 `vivoawb` / `vivoAECA` 等私有段不含可逆的高光数据。
- 「Motion Photo → vivo 双文件」能写出与真机同构的私有尾块，但**vivo 相册是否认成实况需要真机验证**（实验功能）。
- 增益图是近似合成，高光细节回不来，只能做到观感接近。
- 界面仍在完善（当前是功能骨架）。

## 许可

本项目基于 [Apache License 2.0](LICENSE) 开源。

Copyright 2026 idealismo10

使用本项目的代码时，请按协议要求保留 `LICENSE`、`NOTICE` 中的版权与署名信息；修改过的文件请注明改动。如果你在衍生作品中写一句「基于实况互通（LiveBridge）开发」，作者会很开心。
