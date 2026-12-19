# 下版本需求（v0.2）

> 2026-12-20 整理。来源：用户口述、联盟公告、对照代码的核查。
> 这一版（v0.1，2026-12-20）已经把界面重写做完，见 `HANDOFF.md`。下面全是下一版的事。

## 1. 局域网互传（LocalSend 兼容）

用户 2026-12-20 确认：做成 **LocalSend 协议兼容**。对方装开源的 LocalSend（iOS / 安卓 / Windows / macOS / Linux 都有），
本 App 作为一台 LocalSend 设备「实况互通 · 机型」，双向收发，照片直接进对方相册。浏览器网页直传作为兜底，排在后面。
用户说 iPhone 实况官方软件已有，这项不急。

**协议要点**（[LocalSend Protocol v2](https://github.com/localsend/protocol)）

- 发现：UDP 组播 `224.0.0.167:53317`。公告 JSON：`alias`、`version`（"2.0"）、`deviceModel`、`deviceType`、`fingerprint`、`port`、`protocol`、`download`、`announce`。
  收到别人的公告（`announce = true`）要回应：组播一条 `announce = false`，再 `POST /register`。
- 传输：HTTPS 端口 53317，自签证书 + **双向 TLS**；设备指纹 = 证书的 SHA-256（大写十六进制）。
- 路由（`/api/localsend/v2/`）：`POST register`、`POST prepare-upload`（返回 `sessionId` 和每个文件的 token）、`POST upload?sessionId=&fileId=&token=`（文件本体，流式）、`POST cancel`；`GET info`；兼容旧版的 `POST send` 和接收方回执 `POST receive`。
- 安全：请求体里的 `fingerprint` 必须和 TLS 握手时对端证书的指纹一致。

**参考实现**：[localsend-kotlin](https://github.com/ctqvva/lsendm)（Apache-2.0）的 `TlsIdentity`、`LocalSendServer`、`UploadClient`、`IncomingTransferManager`；官方 [LocalSend](https://github.com/localsend/localsend)（MIT）。

**依赖**（Maven Central 可达，已验证）：`org.nanohttpd:nanohttpd:2.3.1`、`com.squareup.okhttp3:okhttp:4.12.0`、`org.bouncycastle:bcprov-jdk18on:1.78.1`、`org.bouncycastle:bcpkix-jdk18on:1.78.1`。

**已有草稿**：`/root/workspace/tmp/share-draft/`（只在这台手机上，**没有进 git**）

- `share/`：`LocalSendProtocol`、`LocalSendIdentity`、`LocalSendServer`、`LocalSendDiscovery`、`LocalSendClient`、`ShareManager`、`ShareService`
- `ui-share/ShareScreen.kt`
- 没编译过、没测过。已知两处编译错误：`LocalSendIdentity.kt` 缺 `import javax.net.ssl.KeyManager`；`LocalSendServer.kt` 的 `setReadTimeout` / `setWriteTimeout` 未解析（先查 NanoHTTPD 2.3.1 的 API 名）。
- 还没做的：权限（`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_MULTICAST_STATE`、`WAKE_LOCK`）、`ShareService` 的清单声明、收到的文件目录接入相册扫描。
- 收到的文件落点（草稿里的约定）：图片 `Pictures/LiveBridge/导入`、视频 `Movies/LiveBridge/导入`、其它 `Download/LiveBridge/导入`；相册扫描要把前两个目录和 `DCIM/Camera` 一起扫，配对才能跨目录。

**对测**：官方 LocalSend APK（[Releases](https://github.com/localsend/localsend/releases)，v1.19.1 arm64 约 47 MB）。
这台手机从 GitHub 下载很慢（00:12 下了 6 MB 后取消），要留够时间。同一台手机上的两个 App 可以用组播回环互相发现。

## 2. 金标联盟（ITGSA）合规

联盟的[金标认证](https://www.itgsa.com/)分六个维度：稳定性、兼容性、性能、功耗、安全、隐私。完整指标没拿到全文，
下面是按联盟公开文件（[权限使用及申请标准](https://dev.vivo.com.cn/documentCenter/doc/928)、导航条适配公告、大屏白皮书、无障碍标准、公平运行内存机制）对照代码核出来的。
难度：低＝半天内，中＝一两天，高＝要外部条件。

### 必改（影响上架和审核）

| # | 问题 | 难度 |
|---|---|---|
| 1 | 没有隐私政策、用户协议和首启同意。App 不联网、没第三方 SDK、没账号，政策可以很短 | 中 |
| 2 | 权限申请不规范：一进相册页就申请，一次弹图片和视频两个。标准要求用到功能时再申请、弹窗写清场景、拒绝后 48 小时内不再索权 | 低–中 |
| 3 | 声明了没用到的 `READ_MEDIA_VISUAL_USER_SELECTED`；用户选「仅允许部分照片」时直接报错 | 低 |
| 4 | 没有撤回同意和清除数据的入口（设置页加「清除记录和缓存」「去系统权限设置」） | 低 |

### 六个维度里的其它差距

| # | 维度 | 问题 | 难度 |
|---|---|---|---|
| 5 | 安全 | 只有 debug 构建，没有正式签名，没开 R8 混淆；`allowBackup` 没配备份规则 | 低–中 |
| 6 | 兼容性 | minSdk 29 在 Android 10 上按路径列 `DCIM/Camera` 会失败（分区存储）。加 `requestLegacyExternalStorage` 或把 minSdk 提到 30 | 低 |
| 7 | 兼容性 | 没在折叠屏和平板上验证；详情页预览是固定高度 | 中 |
| 8 | 稳定性 | 转换时主图按 4096 长边解码（约 57 MB），两张并发，低内存机有 OOM 风险。降到 2048、按内存降并发 | 低–中 |
| 9 | 稳定性 | 没有崩溃和 ANR 统计；转换中进程被杀，队列会丢 | 中 |
| 10 | 性能 | 冷启动立刻开 6 个线程扫描 1309 个文件，和首帧抢 CPU。降到 4 线程、首帧后再扫 | 低 |
| 11 | 性能 | 没有 Baseline Profile，没有启动页（SplashScreen API） | 中 / 低 |
| 12 | 无障碍 | 选中状态不播报；方向和筛选按钮热区 40–44dp（低于 48dp）；大字体下多处文字会截断 | 低–中 |

功耗基本没问题：没有常驻后台和唤醒锁，转换是用户主动发起的前台任务。

## 3. 联盟公告（两篇都要做）

### 3.1 导航条适配（有时限）

[ITGSA 导航条适配公告](https://mp.weixin.qq.com/s/qNlYQFKY8v2sPwYJS-tFLA)（2026-08-21）：**2026-10-31 前**完成，否则荣耀、OPPO、vivo、小米会在应用市场打标并向用户提示风险。

- 安卓 ≥ 15：按谷歌的沉浸式规范（[Edge-to-Edge codelab](https://developer.android.com/codelabs/edge-to-edge)），用 `enableEdgeToEdge`。
- 安卓 < 15：三步——布局延伸到导航栏 / 状态栏（`setDecorFitsSystemWindows(false)`）、两栏背景透明、内容避让两栏。
- 现状：系统栏已透明，但根布局 `windowInsetsPadding(WindowInsets.systemBars)` 整体避让了系统栏，导航条后面露出的是主题窗口底色而不是页面内容。
  改法：去掉根布局的 insets padding，让 Scaffold 的顶栏、底栏、内容各自处理，网格内容延伸到导航条后面。

### 3.2 一镜到底 / 无缝动画

[一镜到底 / 无缝动画公告](https://mp.weixin.qq.com/s/R8W2NKLT3cY0jQ_J77nERw)（2026-10-30）：让应用内转场更流畅自然。
官网能力：https://www.itgsa.com/home/union/openness ；Demo：https://gitee.com/itgsa_sharedviewkit/SharedViewDemo 。
适合用在相册缩略图 → 详情页预览的转场。接入前先看 Demo 的用法和适配条件。

## 4. Android 新特性

- **预测性返回手势（应用内）**：清单已开 `enableOnBackInvokedCallback`，退出 App 的系统动画有；详情页是同一 Activity 里的覆盖层，用的是普通 `BackHandler`，滑动返回时没有「页面随手指滑走」的预览动画。[Android 16 起](https://developer.android.google.cn/about/versions/16/behavior-changes-16) targetSdk 36 默认走预测性返回。改法：换 `PredictiveBackHandler` 加过渡动画。难度：中。
- **系统照片选择器（Picker）**：没接入。联盟推荐用它替代相册权限，可作为「导入照片」的免权限路径。难度：中。
- 启动页 API、Baseline Profile：见第 2 节第 11 条。
- 已经支持的：动态取色、主题图标（monochrome）、通知权限和渠道、前台服务类型、16 KB 页（无原生库）、分屏和大屏导航。

## 5. 其它（从「换机助手」角度看还缺的）

- iPhone 实况（HEIC + MOV）的导入 / 导出。用户说官方软件已有，不急。
- 从其它文件夹导入（现在只扫 `DCIM/Camera` 和以后的导入目录）。
- 传输中断续传和校验。
- 兼容提示：转之前告诉用户「这个格式哪些手机能看」。
- 微信 / QQ 发送会压缩并丢掉实况与 HDR——互传正好绕开，可以做成提示。

## 建议顺序

1. 第 2 节的 1–4（隐私合规，上架必查）。
2. 第 3.1 节（有时限）。
3. 第 2 节的 6、8、10（低成本的）。
4. 第 1 节（局域网互传）。
5. 第 3.2 节、第 4 节。
