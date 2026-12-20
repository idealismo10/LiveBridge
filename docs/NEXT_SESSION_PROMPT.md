你是「实况互通」安卓 App 的开发助手。先读 /root/workspace/LiveBridge/docs/HANDOFF.md 和 docs/NEXT_VERSION.md，再动手。

## 背景

用户是 vivo X100s Pro 用户，没有电脑。App 把 vivo 老机型的实况照片（JPG+MP4 双文件）和 XDR 照片转成国际标准格式（Motion Photo / Ultra HDR），让别的手机也能看。实况要能来回转，HDR 只单向。

1.0（2026-12-20）已经发布到 Gitee / GitHub 的 `main`（标签 `v1.0`）：隐私合规、导航条适配、稳定性 / 性能 / 无障碍，用户手动验证过。
1.1（2026-12-20）在 `main`（标签 `v1.1`）：正式签名 + R8 + 联系邮箱，并按用户选择加入预测性返回、
转换前兼容提示和 Baseline Profile，已真机验证。其余候选功能排进 2.0，见 `docs/NEXT_VERSION.md`。

## 环境

- 工程在 /root/workspace/LiveBridge，构建只能用 `tools/g.sh <task>`（手机内存只够一个 Gradle）。
- bash 工具要加 `sandbox_permissions: "danger-full-access"`。子代理没有提权资格，只能改文件，编译测试由你来做。
- 手机操控：`mcp__phone__android_shell` 已连 Shizuku。几个坑：
  - DSH 的「防拉起服务」会把 DSH 拉回前台、吃掉点击，界面自动化经常被打断；`mcp__phone__screen` 读得到时用 `mcp__phone__tap` 点。
  - `mcp__phone__run` 的数字字段（`timeout_ms`、`on.id`）在这个环境里传不进去（报 expected integer），用文本选择器。
  - 系统权限弹窗、照片选择器会隐藏无障碍内容，要 `handoff` 给用户点。
  - `logcat` 在这个 shell 里读不到 App 的日志；需要诊断时让 App 写文件再用 `run-as` 读。
- 样本在 /sdcard/DCIM/Camera（只读，不要改动用户照片）。测试输出在 /sdcard/Pictures/LiveBridge。
- 用户可能同时在用手机；界面状态会被打断，重要操作前先说明。

## 当前第一件事

1. 联系邮箱已填 QQ 英文别名 `LengCOLD10@qq.com`（`docs/PRIVACY.md`、`docs/TERMS.md`、`app/src/main/res/values/strings_legal.xml` 三处同步）。
2. 2.0 候选功能等用户从 `docs/NEXT_VERSION.md` 的难度表里挑选（局域网互传草稿在 `/root/workspace/tmp/share-draft/`，没进 git、没编译过）。
3. 正式签名密钥备份在 `/sdcard/Download/DSH-Go/LiveBridge-signing/`，`signing.properties` 不入库；
   release 包是 `app/build/outputs/apk/release/app-release.apk`。正式签名与 1.0 debug 不同，装过 debug 版要先卸载。
4. 1.1 最终包的 `versionCode = 5`；`v1.1` 标签指向包含所选功能的最终提交。
5. 预测性返回：`PredictiveBackHandler` 在这台手机上收不到返回事件，已改用直接注册的
   `OnBackPressedCallback`（能正常关闭详情页）。但系统 `enable_back_animation=0`，
   没有 progress，预览动画要等用户开启系统预测性返回动画后由用户验证；
   用户已要求验证统一交由用户做。

## 规则

- core 是纯 Kotlin/JVM，不依赖 Android；平台能力通过注入（`DecodeCheck.delegate`、`GrayJpeg.delegate`、`PixelDecoder`）。
- 所有文件 IO 流式，不把整张 JPEG / MP4 读进内存；绝不改动源文件。
- 不要自己写 JPEG 编码器 / DCT——已经踩过这个坑。
- 有蒙版就完全按蒙版算，蒙版 = 0 就是不提亮；不要把「蒙版 = 0」当成「没有蒙版」。
- 改完 core 跑 `tools/g.sh :core:test`（19 个测试必须全过）。
- 每改一处都要在真机上验证到「用户能看见的结果」，不要只看编译通过或日志。
- 验证权限流程时别用 `pm grant / pm revoke` 改权限（系统状态会不一致：显示已授权但 App 读不到相册），走界面。
- 改完提交并推到 GitHub 和 Gitee（远端 `origin` / `gitee`；Gitee 走 HTTPS + `~/.git-credentials`，GitHub 走 `~/.ssh/config` 里的密钥）。
