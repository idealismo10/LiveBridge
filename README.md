# 实况互通 · LiveBridge

**让 vivo 的实况照片和 HDR 照片，走出 vivo。**

在部分 vivo 机型上，实况照片以「JPG + MP4 双文件 + 私有尾块」的形式保存，HDR 照片也使用私有 XDR 格式。它们在自己的相册里看起来正常，但一旦发到别的手机、聊天软件或其他看图软件，就很容易变成一张普通照片、两个分开的文件，或者完全看不到 HDR；换机后，实况信息也可能丢失。

实况互通在本机把这两类照片转换成通用格式：

- **实况照片**：vivo 双文件 ↔ Google Motion Photo 单文件（双向）
- **HDR 照片**：vivo XDR → Ultra HDR（ISO 21496-1 增益图）
- **反向保留 HDR**：公版 Ultra HDR 实况转回 vivo 双文件时，保留原来的标准 Ultra HDR 增益图，不再把 HDR 丢掉

所有处理都在手机上完成，不联网、不上传，也不会改动你的原文件。

## 为什么需要它

- **实况照片发不出去**：vivo 的实况由 JPG 和 MP4 两个文件组成，靠私有尾块配对。其他设备只看到一张图或一段视频，转发后动效就没了。
- **换机后实况丢失**：新手机的系统相册不认 vivo 的私有配对方式，实况照片变成普通静态图。
- **HDR 只有自己能看**：部分 vivo 机型拍摄的 HDR 照片是私有 XDR 格式，换到其他手机、相册或看图软件后，看不到原本的提亮效果。
- **反向也要能用**：把其他设备拍的公版实况放回 vivo 时，仍然需要 JPG + MP4 双文件；如果来源是公版 Ultra HDR 实况，HDR 效果也应保留。

实况互通就是为这些场景准备的：把 vivo 私有的实况和 HDR，转换成其他手机和第三方软件能识别的标准格式；也支持把公版实况转回 vivo 双文件。

## 功能

- **实况双向转换**：vivo 实况（JPG + MP4）→ Motion Photo 单文件；Motion Photo → vivo 双文件。
- **HDR 转换**：vivo XDR → Ultra HDR，保留真实的高光区域；公版 Ultra HDR 实况转回 vivo 双文件时保留原公版 Ultra HDR 增益图。
- **本地处理**：不需要电脑，不需要网络；照片只在本机处理。
- **不重新编码主图**：转换时主图像素、EXIF 和色彩配置原样保留，只重建必要的头部和尾部信息。
- **自动校验**：转换后自动检查结构、解码和一致性，校验不通过不会写出结果文件。
- **不改原件**：先写临时文件，确认后才保存；源照片不会被覆盖或修改。
- **批量转换**：支持多选、后台转换、进度通知和转换记录，转换中途被打断后可以继续。
- **高清 HDR 预览**：在支持的设备上可切换查看 SDR 原图和 HDR 效果。
- **系统照片选择器导入（2.0）**：可以不授予整个相册权限，直接从系统照片选择器选择 JPG / MP4 导入；也可以从其他文件夹选择。导入的是应用内副本，不写回系统相册。
- **清除导入文件**：设置 → 隐私与数据 →「清除导入的文件」可以单独清理导入副本，不影响相册原件和已转换的输出。

## 怎么使用

1. 打开应用，按提示授予相册读取权限；如果只想转换少量照片，可以直接使用「导入」，不需要授予整个相册权限。
2. 在相册页顶部选择方向：
   - **vivo → 公版**：把 vivo 实况 / XDR 转成 Motion Photo / Ultra HDR / Ultra HDR 实况；
   - **公版 → vivo**：把 Motion Photo 或公版 Ultra HDR 实况拆回 vivo 双文件。
3. 点击照片可以看预览和转换结果，也可以长按多选后批量转换。
4. 转换结果默认保存到 `DCIM/LiveBridge`（可在设置里更换输出目录）。

> 提示：发到聊天软件时建议选择「原图 / 文件」，部分聊天软件会压缩图片并去掉 Motion Photo 或 HDR 信息。

## 支持与限制

- 支持 Android 10 及以上。
- 支持 vivo 实况照片（JPG + MP4 双文件，含带 XDR 的实况）与 Motion Photo 的双向转换。
- 支持 vivo XDR 照片转换为 Ultra HDR；vivo XDR 本身不会从公版 HDR 反向生成，但公版 Ultra HDR 实况转回 vivo 双文件时会保留原公版 Ultra HDR 增益图。
- 转换结果能否被其他手机或应用识别，取决于对方的系统和软件是否支持相应标准格式；系统的照片选择器和分享行为也可能随设备、系统版本不同而变化。
- 反向生成的 vivo 双文件会按 vivo 实况结构写入实况 ID 和尾块；不同 vivo 机型和相册版本对第三方生成的实况文件的识别情况可能不同。
- 公版 Ultra HDR 的增益图会按原样保留，符合 ISO 21496-1 / Ultra HDR 的标准结构；Apple 的 `HDRGainMap` 元数据暂时不会被识别为 HDR。

## 下载

当前版本：**2.0**（versionCode 9）

- GitHub Releases：<https://github.com/idealismo10/LiveBridge/releases>
- Gitee Releases：<https://gitee.com/idealismo10/LiveBridge/releases>

APK 文件名为 `LiveBridge-2.0-release.apk`。已安装 1.1 的用户可以直接覆盖安装；如果之前安装过 1.0 的 debug 包，需要先卸载。

应用目前还没有提交到各手机应用商店，请从上面的 Releases 页面下载。应用商店上架材料见 [`docs/STORE_LISTING.md`](docs/STORE_LISTING.md)。

## 权限与隐私

- **相册读取**：用于列出并识别相册里的照片和配对视频，只读。Android 13 及以上为 `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO`，Android 14 及以上可以只授权部分照片，Android 12 及以下使用 `READ_EXTERNAL_STORAGE`。
- **系统照片选择器导入**：不在原有权限之外新增读取权限，也不会写入系统相册。
- **通知与前台服务**：用于显示批量转换进度和结果，以及在后台继续转换。
- **不联网**：应用没有申请网络权限，无法上传任何数据。
- **不收集个人信息**：没有账号体系，没有统计、广告或数据分析 SDK；崩溃日志只保存在本机。
- 不申请定位、麦克风、相机权限。
- 导入的副本、转换记录、崩溃日志等保存在本机应用私有目录；隐私政策与用户协议见 [`docs/PRIVACY.md`](docs/PRIVACY.md)、[`docs/TERMS.md`](docs/TERMS.md)。

## 实现说明

- **主图不重新编码**：主图熵编码数据、EXIF、ICC 整段保留；转换只重建 XMP / MPF 头部和必要尾块。
- **使用真实高光蒙版**：vivo XDR 照片尾部带有半分辨率高光蒙版 JPEG；生成 Ultra HDR 增益图时按蒙版定位高光，而不是按亮度猜测。
- **标准格式**：主图 → 增益图 → 视频的 Container 长度链由 XMP `Container:Directory` 定位，不靠从文件尾反查 JPEG 结束标记。
- **自检与稳定性**：转换后校验结构、解码、回退一致性和回归一致性；失败时不写出结果。
- 核心库为纯 Kotlin/JVM，转换与校验逻辑不依赖 Android 界面；当前 core 有 20 个测试。

### 工程结构

| 目录 | 内容 |
|---|---|
| `core/` | 纯 Kotlin/JVM 核心库：解析、转换、校验、增益图合成 |
| `app/` | Android 应用（Jetpack Compose + Material 3 Expressive）和平台适配器 |
| `docs/` | 格式实测、HDR 标定、隐私政策、用户协议、发布和交接文档 |
| `tools/` | 构建入口和标定脚本 |

### 构建

- JDK 21 / Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / compileSdk 37 / minSdk 29

```bash
tools/g.sh :core:test           # 核心库测试
tools/g.sh :app:assembleDebug   # 调试包
tools/g.sh :app:assembleRelease # 正式签名 + R8
```

正式签名读取工程根目录的 `signing.properties`（该文件不入库）。没有该文件时仍然可以构建 release，但产物未签名。

更多细节见 [`docs/FINDINGS.md`](docs/FINDINGS.md)、[`docs/HDR_CALIBRATION.md`](docs/HDR_CALIBRATION.md)、[`docs/HANDOFF.md`](docs/HANDOFF.md)。

## 许可

本项目基于 [Apache License 2.0](LICENSE) 开源，Copyright 2026 idealismo10。

使用本项目的代码时，请按协议要求保留 `LICENSE`、`NOTICE` 中的版权与署名信息；修改过的文件请注明改动。如果你在衍生作品中写一句「基于实况互通（LiveBridge）开发」，作者会很开心。
