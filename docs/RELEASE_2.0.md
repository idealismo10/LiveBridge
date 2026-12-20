# 实况互通（LiveBridge）2.0 发布与交接说明

更新日期：2026-12-20

> 本文档记录 2.0 的功能范围、构建与真机验证结果、已知限制。最终交接步骤见 `docs/HANDOFF.md`。
> 验证设备：vivo X100s Pro（型号 V2324HA），Android 17（SDK 37）。

## 一、2.0 范围

用户已确定 2.0 包含：

1. **系统照片选择器免权限导入**：用系统照片选择器选择 JPG / MP4，复制到应用私有导入目录，不新增读取权限，不写 MediaStore；另提供「从其它文件夹导入」（系统文件选择器）。
2. **一镜到底 / 无缝动画**：接入金标联盟 SharedViewKit（闭源 AAR），设备不支持时回退普通页面跳转；详情页拆为独立 Activity。
3. **应用商店上架准备**：上架文案、隐私与合规说明、第三方许可和检查清单；开发者账号、资质和提交由用户完成。
4. **合规文本与同意**：隐私政策、用户协议更新到 2.0；同意版本由 1 提高到 2，升级后需重新同意。

2.0 **不联网、不申请网络权限**。既有功能保持不变：本地转换实况照片 / XDR / Ultra HDR、输出到相册、通知、前台服务、崩溃日志、转换记录等。

用户明确把**局域网互传（LocalSend 兼容）及续传校验**排到 2.0 之后的版本，本次未实现、未接入相关依赖或权限。草稿仍在 `/root/workspace/tmp/share-draft/`（未进 git）。

## 二、实现说明

### 1. 系统照片选择器导入

- 相册页顶部新增「导入」按钮；无相册权限时权限说明页也有「从相册选择导入（无需授权）」入口。
- 导入方式二选一：`ActivityResultContracts.PickMultipleVisualMedia`（系统照片选择器，失败时用系统文件选择器兜底）或 `ActivityResultContracts.OpenMultipleDocuments`（从其它文件夹导入）。
- `MediaImporter` 把选中的 `content://` URI 流式（64 KB 缓冲）复制到应用私有目录 `files/imported`；只接受 JPEG/JPG 与 MP4，其它类型跳过；先写 `.part`，成功后改名；失败/取消删除 `.part`。
- `ImportStore.allocate` 一次为一组文件分配不冲突的名字，同名 base 的 JPG/JPEG 与 MP4 共用同一后缀，保证后续按同名配对。不会覆盖已有文件。
- `ScanRepository` 增加 `GalleryAccess.IMPORT_ONLY`：没有相册权限时也能只扫描导入目录；FULL / PARTIAL 会把导入目录与 MediaStore/相机目录合并扫描。配对只在同一目录内按 base 进行（`ScanCache.scanFiles` 改为按目录 + base 配对），避免相机目录与导入目录同名照片跨目录错配。
- 新增 设置 →「隐私与数据」→「清除导入的文件」，调用 `ImportStore.clear` 并让下次进入相册重新扫描。
- 图片/视频导入不需要新增读取权限；未授权时相册页显示「未授权读取相册，只显示导入的照片」和授权入口。

### 2. 一镜到底 / 无缝动画

- 新增 `app/libs/sharedview-kit-1.0.0.5.aar`（SharedViewKit 1.0.0.5，闭源 AAR，其 consumer R8 规则随 AAR 生效）。
- 详情页从 `AppNavHost` 内的 Compose 覆盖层拆成独立 `DetailActivity`；`DetailTransition` 负责：
  - 启动前从 `ViewAnimationManager.isViewAnimationSupported()` 判断设备能力（当前设备返回协议 100）；
  - 用 Bitmap 源重载，传入相册格子的缩略图（居中裁切为正方形）、按 `getViewAnimationExtras()` 的 bounds 坐标系换算出的屏幕/窗口坐标、圆角半径（12dp）和页面底色；
  - 返回时在 `finish()` 前用 `overrideViewAnimationTransition` 刷新落点 bounds；源格子不在（回收/旋转）时退回 `VIEW_ANIM_FADE_OUT`，并设置 `VIEW_ANIM_EXPLODE_OUT` 兜底（仅在 extras 声明支持时写入）；
  - KIT 返回 null、设备不支持或任何异常时走普通 `startActivity`，不影响详情页功能。
- 设置 → 关于新增「页面转场：一镜到底（协议 N） / 普通转场」用于确认设备能力。
- 详情页原有的预测性返回（`OnBackPressedCallback` + 180ms 收尾过渡）保留；`DetailActivity` 的 `finish()` 负责调用返回动画刷新。

### 3. 应用商店上架准备

- 新增 `docs/STORE_LISTING.md`（名称、简介、详细描述、权限说明、更新日志、分类标签、截图清单、上架前检查清单）、`docs/THIRD_PARTY.md`（SharedViewKit 与既有依赖许可）、`docs/RELEASE_2.0.md`（本文件）。
- 根目录 `NOTICE` 已补充 SharedViewKit 署名。
- 隐私政策、用户协议、App 内法务文本同步更新到 2.0；`ConsentState.CURRENT_VERSION` 从 1 改为 2。
- 截至本文档更新时，**尚未向任何应用商店提交**；开发者账号注册 / 实名、软著 / 备案等资质、真机截图和最终提交由用户完成。

### 4. 既有功能

本地转换实况照片 / XDR / Ultra HDR、四关校验、输出到相册、进度通知、前台服务、崩溃日志、转换记录、预测性返回、转换前兼容提示保持原有行为。

## 三、构建与真机验证结果（2026-12-20）

### 构建

- `tools/g.sh :core:test`：通过（19 个测试，core 本次未改逻辑，任务为 UP-TO-DATE）。
- `tools/g.sh :app:assembleDebug`、`:app:assembleRelease`：通过；release 开启 R8 + 资源压缩，正式签名。
- `app/build.gradle.kts`：`versionCode = 8`、`versionName = "2.0"`；2.0 新增第三方组件只有 SharedViewKit。
- `aapt2 dump permissions`：仅 READ_MEDIA_IMAGES / READ_MEDIA_VIDEO / READ_MEDIA_VISUAL_USER_SELECTED / READ_EXTERNAL_STORAGE(≤32) / POST_NOTIFICATIONS / FOREGROUND_SERVICE / FOREGROUND_SERVICE_DATA_SYNC 及 AndroidX 自动生成的动态接收器权限；**没有 INTERNET 或网络权限**。
- release APK 已放到 `/sdcard/Download/DSH-Go/LiveBridge-2.0-release.apk`。

### 已真机验证

- 在已装 1.1（versionCode 7，同一正式签名）的手机上覆盖安装 2.0（versionCode 8）成功。
- 升级后因同意版本提到 2，启动强制显示新的同意页（4 条摘要完整显示）；同意后进入相册。
- 设置 → 关于：显示「版本 2.0」「页面转场：一镜到底（协议 100）」。
- 相册完整扫描：1309 张 / 可转 671 张。
- 一镜到底：录屏确认进入详情页与返回时都有从格子展开 / 收回的圆角卡片转场（SharedViewKit 生效），没有崩溃或白屏；工具栏返回、系统返回键和左侧边缘返回手势都能关闭详情并回到相册。
- 详情页转换：从详情页转换一张照片成功，显示「校验 4/4 项通过」；测试产生的记录和输出文件随后在记录页删除。
- 照片选择器（「从相册选择」）：选择单张 JPG 导入成功，相册数量 1309 → 1310，新文件出现在列表。
- 「从其它文件夹导入」：把相机目录的同名实况 JPG+MP4 复制到 Download 测试目录，经系统文件选择器全选导入；数量变为 1311，可转 672，导入的 `IMG_20250721_132907.jpg` 被识别为「实况 · HDR · vivo」，确认配对成功。
- 免权限流程：在系统设置里把照片与视频权限改为「禁止」后打开 App，显示权限说明页和「从相册选择导入（无需授权）」；导入一张照片后显示「共 1 张 · 可转 1 张」以及「未授权读取相册，只显示导入的照片」提示条；随后在系统设置里恢复「允许完全访问」，相册恢复显示 1310 张（含刚才的 1 张导入文件）。
- 设置 →「清除导入的文件」：确认后导入副本被删除，回到相册重新扫描恢复 1309 张 / 可转 671 张。
- 设置页能打开 2.0 隐私政策全文。
- 测试结束后已清理导入副本与测试输出，App 恢复完整相册权限；设备上仍安装 2.0 release 包。

### 未验证 / 注意

- **Android 10（API 29）未验证**：系统照片选择器的回退实现、MediaStore 路径兜底、导入目录扫描在 Android 10 上的实际表现都未测；没有 Android 10 真机。
- **SharedViewKit 不支持 / 加载失败时的降级**只做了代码路径审查，当前设备支持（协议 100），没有在不支持的设备上实测。
- SharedViewKit 在其它品牌、其它系统版本、横竖屏切换、深色模式、大字体、快速连点、返回中断、分屏/折叠屏上的表现未验证；2.0 新加的无权限提示条和导入弹窗也没有单独在大字体/深色模式下逐项检查。
- 照片选择器只测了单张 JPG 和同名 JPG+MP4 两个文件；取消选择、多文件（>2）、重复文件名、超大文件、存储空间不足、不支持类型跳过、没有 Google Play 服务的设备均未实测。
- 3.0 之前的既有功能回归只抽测了详情页转换；未重新跑整册批量、通知、转换中断续转、部分照片授权、撤回同意等完整回归。
- Baseline Profile 仍是 1.1 采集的规则，2.0 未重新采集；不要声称 2.0 做了新的启动优化。
- SharedViewKit 授权与商店审核要求以发布方条款为准；根目录 `NOTICE` 和 `docs/THIRD_PARTY.md` 已按其示例补齐。
- 应用商店尚未提交，2.0 截图/宣传图尚未拍摄；账户、资质、隐私合规表单和提交由用户完成。

## 四、已知限制

- 照片选择器 / 系统文件选择器的界面和行为随系统或系统组件版本而异。
- 导入的 JPG+MP4 需要一起选择才能配对；只选其中一张时只能得到没有视频（或只有视频被跳过）的结果。
- SharedViewKit 是闭源 AAR，仅在支持的设备上生效；不支持时就是普通页面跳转。源格子被回收或旋转后返回动画退回淡出。
- 2.0 不联网、不申请网络权限；局域网互传及其续传校验延后到下一个版本。
- 原有已知限制仍在：HDR 只能 vivo → 标准格式单向转换；「Motion Photo → vivo 双文件」写出的尾块是否能被 vivo 相册识别仍需真机确认；增益图是近似合成。
