# LiveBridge · 实况互通

把 vivo 老机型（X100s Pro 实测）拍的**实况照片**和 **XDR 照片**转成国际标准格式，让别的手机、相册、桌面看图软件也能正常显示。

> 版本状态（2026-12-20）：1.1 已发布；2.0 已完成并在 vivo X100s Pro（Android 17）真机验证，标签 `v2.0`。2.0 包含系统照片选择器导入、一镜到底页面转场和应用商店上架准备；不新增网络权限，仍然不联网。2.0 的隐私政策 / 用户协议同意版本从 1 提高到 2，升级后需重新同意。真机验证结果和已知限制见 [docs/RELEASE_2.0.md](docs/RELEASE_2.0.md)。应用商店尚未提交，开发者账号、资质确认和提交由用户完成。

- **动图**：vivo 双文件（`JPG` + 同名 `MP4`）↔ Google Motion Photo **单文件**（双向）
- **HDR**：vivo 私有 XDR → **Ultra HDR**（ISO 21496-1 增益图，单向）
- **2.0 导入**：用系统照片选择器（或系统文件选择器）选 JPG / MP4，复制到应用私有导入目录，不新增读取权限
- **2.0 转场**：设备支持时用金标联盟 SharedViewKit 做一镜到底 / 无缝动画，不支持时回退普通页面跳转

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
- **系统照片选择器导入（2.0）**：通过系统照片选择器（或系统文件选择器）选择 JPG / MP4，复制到应用私有导入目录；
  不新增读取权限，不写入系统相册（MediaStore）。在 App 内浏览 DCIM/Camera 仍需要原有相册读取权限。
- **一镜到底 / 无缝动画（2.0）**：设备支持时接入金标联盟 SharedViewKit（闭源 AAR）做页面转场，
  设备不支持时回退普通页面跳转；仅用于本地页面转场，不联网、不收集数据、不参与数据传输。
- **应用商店上架准备（2.0，材料已准备）**：上架文案、隐私与权限说明、第三方许可和检查清单见
  [docs/STORE_LISTING.md](docs/STORE_LISTING.md)、[docs/THIRD_PARTY.md](docs/THIRD_PARTY.md)。
  截至 2026-12-20 尚未向任何应用商店提交。

## 权限与隐私

- **相册读取**：`READ_MEDIA_IMAGES`、`READ_MEDIA_VIDEO`、`READ_MEDIA_VISUAL_USER_SELECTED`（Android 14+），
  Android 12 及以下为 `READ_EXTERNAL_STORAGE`；仅用于列出并识别 DCIM/Camera 中的照片和配对视频，只读。
- **照片选择器导入（2.0）**：使用系统照片选择器，不新增读取权限，也不会写入系统相册。
- **通知与前台服务**：`POST_NOTIFICATIONS` 显示转换进度和结果；`FOREGROUND_SERVICE`、
  `FOREGROUND_SERVICE_DATA_SYNC` 让批量转换在后台继续。
- **2.0 不联网、不申请任何网络权限**；不申请定位、麦克风、相机权限。
- **不收集个人信息、没有账号体系、未接入统计 / 广告 / 数据分析服务**；崩溃日志只保存在本机。
- 转换结果和照片选择器导入的副本都保存在本机；导入副本位于应用私有目录，可在 设置 →「隐私与数据」→「清除导入的文件」中清除（只删除应用私有目录中的照片和视频副本，不影响相册原件和已转换输出），或卸载删除。
- 完整文本：[隐私政策](docs/PRIVACY.md)、[用户协议](docs/TERMS.md)、[第三方组件与许可](docs/THIRD_PARTY.md)。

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
| `docs/` | 实测结构、HDR 标定、交接文档、隐私政策 / 用户协议、2.0 发布与上架材料 |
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
合并进 APK 的 `assets/dexopt/`；重新采集步骤见 `docs/HANDOFF.md`。2.0 是否重新采集见
`docs/RELEASE_2.0.md`。

> 在 ARM64 设备（如手机上的 proot Ubuntu）本机编译时，官方 `aapt2` / `zipalign` 只有 x86_64 版本，
> 需要用 qemu-user 包一层：见 `tools/wrap-buildtools.sh`。

## 测试样本

`core/src/test/resources/samples/` 里的真机样本**不入库**（是开发者的私人照片，含拍摄时间地点）。
需要时把自己的照片放进去，`MANIFEST.json` 里记录了每个样本的期望值，详见该目录的 `README.md`。

## 已知限制

- HDR 只单向转（vivo → 标准）：vivo 的 `vivoawb` / `vivoAECA` 等私有段不含可逆的高光数据。
- 「Motion Photo → vivo 双文件」能写出与真机同构的私有尾块，但**vivo 相册是否认成实况需要真机验证**（实验功能）。
- 增益图是近似合成，高光细节回不来，只能做到观感接近。
- 2.0 的照片选择器导入与一镜到底已在 vivo X100s Pro（Android 17）真机验证，验证范围和未验证项见 `docs/RELEASE_2.0.md`；
  系统照片选择器 / 系统文件选择器的界面和行为随设备和系统版本而异（没有 Google Play 服务的设备可能使用系统提供的其他实现或系统文件选择器）。
- 一镜到底依赖 SharedViewKit 和设备支持；不支持时只使用普通页面跳转。SharedViewKit 是闭源 AAR，
  授权与上架合规要求需按发布方条款确认（见 `docs/THIRD_PARTY.md`）。
- 2.0 已完成并真机验证（vivo X100s Pro，Android 17），应用商店上架尚未提交；软著 / 备案等资质、各商店开发者账号需用户确认和办理。

## 应用商店上架

上架材料（应用名称、简介、详细描述、权限说明、更新日志、截图清单、上架前检查清单等）见
[`docs/STORE_LISTING.md`](docs/STORE_LISTING.md)。当前状态：

- 1.1 已发布（GitHub / Gitee，标签 `v1.1`）。
- 2.0 已完成并真机验证（vivo X100s Pro，Android 17），**尚未提交任何应用商店**。
- 开发者账号注册、实名认证、软著 / 备案等资质、最终提交和审核沟通由用户完成；
  签名密钥和密码由用户保管，不提交到仓库。
- 2.0 新增 SharedViewKit（金标联盟闭源 SDK），仅在设备支持时用于本地页面转场；许可与署名见
  [`docs/THIRD_PARTY.md`](docs/THIRD_PARTY.md)，根目录 `NOTICE` 已按该文档同步。

## 许可

本项目基于 [Apache License 2.0](LICENSE) 开源。

Copyright 2026 idealismo10

使用本项目的代码时，请按协议要求保留 `LICENSE`、`NOTICE` 中的版权与署名信息；修改过的文件请注明改动。如果你在衍生作品中写一句「基于实况互通（LiveBridge）开发」，作者会很开心。
