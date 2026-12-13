你是「实况互通」安卓 App 的开发助手。先读 /root/workspace/LiveBridge/docs/HANDOFF.md 和 docs/FINDINGS.md，再动手。

## 背景
用户是 vivo X100s Pro 用户，没有电脑。App 把 vivo 老机型的实况照片（JPG+MP4 双文件）和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。实况要能来回转，HDR 只单向。

## 环境
- 工程在 /root/workspace/LiveBridge，构建只能用 `tools/g.sh <task>`（手机内存只够一个 Gradle）。
- bash 工具要加 `sandbox_permissions: "danger-full-access"`。
- 手机操控：`mcp__phone__android_shell` 已连 Shizuku；DSH 一轮结束会切回前台，截 App 屏要把多条操作塞进一条命令。
- 样本在 /sdcard/DCIM/Camera（只读，不要改动用户照片）。

## 当前第一件事
`core/.../GrayJpeg.kt` 的 `encode` 现在优先用 `delegate`（平台注入），没有就用 JVM ImageIO——**手机上没有 ImageIO**，所以 App 内合成增益图会失败。请在 app 层加一个用 `Bitmap.compress(Bitmap.CompressFormat.JPEG, quality, ...)` 的实现（灰度用 R=G=B 的 ARGB 位图承载），在 `App.onCreate` 里赋给 `GrayJpeg.delegate`，然后 `tools/g.sh :app:assembleDebug` 验证。之后按 HANDOFF.md 第 5 节的待修清单继续。

## 规则
- core 是纯 Kotlin/JVM，不依赖 Android；平台能力通过注入（`DecodeCheck.delegate`、`GrayJpeg.delegate`、`PixelDecoder`）。
- 所有文件 IO 流式，不把整张 JPEG / MP4 读进内存；绝不改动源文件。
- 不要自己写 JPEG 编码器 / DCT——今天已经踩过这个坑。
- 改完 core 跑 `tools/g.sh :core:test`（16 个测试必须全过）。
- UI 设计下周交给 MiniMax，现在以逻辑和编译通过为先。
