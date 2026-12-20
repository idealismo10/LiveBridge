# 实况互通（LiveBridge）2.0 发布与交接说明

更新日期：2026-12-20

> 验证设备：vivo X100s Pro（型号 V2324HA），Android 17（SDK 37）。
> 最终交接步骤见 `docs/HANDOFF.md`。

## 一、2.0 范围

用户最终确定的 2.0 包含：

1. **系统照片选择器免权限导入**：用系统照片选择器选择 JPG / MP4，复制到应用私有导入目录，不新增读取权限，不写 MediaStore；另提供「从其它文件夹导入」（系统文件选择器）。
2. **应用商店上架准备**：上架文案、隐私与合规说明、第三方许可和检查清单；开发者账号、资质和提交由用户完成。
3. **合规文本与同意**：隐私政策、用户协议更新到 2.0；同意版本由 1 提高到 2，升级后需重新同意。
4. **2.0 修复**：公版 Ultra HDR 实况转回 vivo 双文件时保留原来的公版 Ultra HDR 增益图，不再丢掉 HDR。

2.0 **不联网、不申请网络权限，没有新增第三方 SDK / 依赖**。既有功能保持不变：本地转换实况照片 / XDR / Ultra HDR、详情页覆盖层、预测性返回、输出到相册、通知、前台服务、崩溃日志、转换记录等。

延后到下一版本（用户决定，2.0 最终包不包含）：

- **局域网互传（LocalSend 兼容）及传输续传 / 校验**：草稿仍在 `/root/workspace/tmp/share-draft/`（未进 git、未编译）。
- **一镜到底 / 无缝动画（SharedViewKit）**：2.0 开发过程中曾接入、构建并真机验证，用户收尾时要求放下个版本；最终包已移除 AAR、依赖、独立详情页 Activity、设置页状态、法务说明和 `NOTICE` 署名，详情页恢复 1.1 的 Compose 覆盖层。
- iPhone 实况（HEIC+MOV）导入 / 导出：未选入 2.0。

## 二、实现说明

### 1. 系统照片选择器导入

- 相册页顶部新增「导入」按钮；无相册权限时权限说明页也有「从相册选择导入（无需授权）」入口。
- 导入方式二选一：「从相册选择」用 `ActivityResultContracts.PickMultipleVisualMedia`（失败时退回 `OpenMultipleDocuments`）；「从其它文件夹导入」用 `OpenMultipleDocuments`。
- `data/MediaImporter.kt` 把选中的 `content://` URI 流式（64 KB 缓冲）复制到应用私有目录 `files/imported`；只接受 JPEG/JPG 与 MP4，其它类型跳过；先写 `.part`，成功后改名；失败/取消删除 `.part`。
- `data/ImportStore.kt` 一次为一组文件分配不冲突的名字，同名 base 的 JPG/JPEG 与 MP4 共用同一后缀，保证后续按同名配对；不会覆盖已有文件。
- `ScanRepository` 增加 `GalleryAccess.IMPORT_ONLY`：没有相册权限时也能只扫描导入目录；FULL / PARTIAL 会把导入目录与 MediaStore / 相机目录合并扫描。
- `ScanCache.scanFiles` 的 JPG/MP4 配对改为「同目录 + 同名 base」，避免相机目录与导入目录同名照片跨目录错配；同一目录内行为不变。
- 新增 设置 →「隐私与数据」→「清除导入的文件」，调用 `ImportStore.clear` 并让下次进入相册重新扫描。
- 未授权时相册页显示「未授权读取相册，只显示导入的照片」和授权入口。

### 2. 公版 HDR 实况 → vivo 双文件保留 HDR（2.0 修复）

- 目标：`Flavor.ULTRA_HDR_MOTION`（带视频的公版 Ultra HDR 实况）反向转成 `Target.VIVO_PAIR` 时，不再把增益图丢掉。
- 输出 JPG 的结构（符合国际标准的分层 + vivo 追加尾块）：
  1. 主图：原主图熵编码字节不变，重建标准 XMP/MPF；
  2. 增益图：**逐字节复制原公版 Ultra HDR 增益图 JPEG**（保留其 `hdrgm` XMP 参数，例如 GainMapMin/Max/Gamma）；
  3. 主图 XMP 的 `Container:Directory` 为 `Primary` + `GainMap`，MPF 两项的 size/offset 按新主图长度重算；
  4. 文件尾部追加 vivo 最小实况尾块（`vivo{JSON}` + `cameralbum!`，带 28 字符 livephoto ID），用于 vivo 实况配对。
- MP4：原视频字节不变；如果原视频自带 vivo uuid 就沿用其 ID，否则追加新的 uuid box，并保证 JPG 尾块与 MP4 的实况 ID 一致。
- 不改写 `vivo` XDR 格式：不生成 vivo 高光蒙版，也不写 `com.vivo.xdr.maxGain`；HDR 效果由保留的 ISO 21496-1 Ultra HDR 增益图提供。
- 用户提供的微信导出实况样本（`mmexport1792899606115.jpg/.mp4`）结构验证了这一思路可行：其 JPG 也是「主图 + 独立增益图 + vivo 最小实况尾块」，其中增益图使用 Apple `HDRGainMap` 元数据；我们输出的是原公版的 ISO Ultra HDR 增益图（`hdrgm` XMP），更符合国际标准。App 目前不把 Apple `HDRGainMap` 识别为 HDR，这是后续可加的兼容项。
- 若公版 HDR 实况里找不到增益图，反向转换会失败并提示「公版 HDR 实况里找不到增益图」，不会静默丢掉 HDR。
- 纯 Motion Photo（无 HDR）反向流程不变。

### 3. 应用商店上架准备

- `docs/STORE_LISTING.md`：名称、简介、详细描述、权限说明、更新日志、分类标签、截图清单、上架前检查清单。
- `docs/THIRD_PARTY.md`：只列既有 AndroidX / Compose / Material / Kotlin 依赖；2.0 未新增第三方 SDK。
- 根目录 `NOTICE` 只保留项目版权和地址。
- 隐私政策、用户协议、App 内法务文本同步更新到 2.0；`ConsentState.CURRENT_VERSION` 从 1 改为 2。
- 截至本文档更新时，**尚未向任何应用商店提交**；开发者账号注册 / 实名、软著 / 备案等资质、真机截图和最终提交由用户完成。

### 4. 既有功能

本地转换实况照片 / XDR / Ultra HDR、四关校验、输出到相册、进度通知、前台服务、崩溃日志、转换记录、预测性返回、转换前兼容提示保持原有行为。

## 三、构建与真机验证结果（2026-12-20）

### 构建

- `tools/g.sh :core:test`：通过（20 个测试，含新增的 HDR 保留与纯 Motion Photo 反向测试）。
- 修复后 `tools/g.sh :app:assembleRelease`：通过；release 正式签名 + R8 + 资源压缩。
- `app/build.gradle.kts`：`versionCode = 9`、`versionName = "2.0"`；`app/libs` 已删除，依赖只有原有项目。
- `aapt2 dump permissions`：只有原有相册 / 通知 / 前台服务权限及 AndroidX 自动生成的动态接收器权限；**没有 INTERNET 或网络权限**。
- 最终 APK：`/sdcard/Download/DSH-Go/LiveBridge-2.0-release.apk`，
  SHA-256 `42db2ce7ddcdfa30c2390ddd3d9cfa6c3b5d38c5c5a821d77c1f331b86dbf712`。

### 已真机验证

- 最终包（versionCode 9）覆盖安装到 vivo X100s Pro（同正式签名）成功；设置 → 关于显示「版本 2.0」，不再有转场状态行。
- 最终包打开相册完整扫描：可见相册目录与导入目录（当时共 1313 张 / 可转 93 张，方向为「公版 → vivo」，取决于设备里已有文件）；详情页打开与返回正常（1.1 覆盖层 + 预测性返回）。
- 移除一镜到底后的 2.0 包（versionCode 8，导入代码与 versionCode 9 相同）通过「导入 → 从相册选择」导入单张 JPG：相册数量 1309 → 1310；设置 →「清除导入的文件」后恢复 1309 张。versionCode 9 只改了 core 的反向转换和文案，导入代码未改。
- 修复后的反向转换真机验证：从相册选择公版 Ultra HDR 实况 `IMG20250626074007.jpg`，转换为 vivo 双文件成功，输出：
  - `/sdcard/Pictures/LiveBridge/IMG20250626074007.jpg`（2.43 MB）与 `.mp4`（9.18 MB，取决于当前输出目录设置）；
  - 输出 JPG 的主图 XMP 含 `hdrgm:Version="1.0"`，Container 为 `Primary` + `GainMap`（GainMap 长度 84696，无 MotionPhoto 项），MPF 偏移与主图长度一致；
  - 保留的增益图与源 `IMG20250626074007.jpg` 的增益图有效载荷逐字节一致（84680 字节）；
  - JPG 尾部有 vivo 最小实况尾块，ID `1797759366010da9de1a00000000`；MP4 的 `vivoMediaExtInfo` 中 ID 相同；
  - 主图熵编码与 MP4 视频字节保持原样（由 core 测试和结构检查验证）。
- 用户提供的 `mmexport1792899606115.jpg/.mp4`（微信导出实况）已拆解确认：它是「主图 + Apple HDRGainMap 增益图 + vivo 实况尾块」的同构例子，说明保留公版增益图的思路可行；该文件使用 Apple 元数据，不是 ISO Ultra HDR。
- 同版本导入代码（在移除一镜到底前的测试构建上）还验证了：系统文件选择器导入同名 JPG+MP4（识别为实况·HDR·vivo）、权限改「禁止」后仍可导入并只显示导入文件、详情页转换一张 4/4 校验。
- 升级到 2.0 时弹出新版同意页（同意版本 2，4 条摘要完整显示）；设置页可打开 2.0 隐私政策全文。

### 未验证 / 注意

- 用户已在 vivo 真机上查看转换结果，确认**保留了 HDR 效果**（2026-12-20 用户反馈「奏效了」）；同时核对了文件结构（标准 Ultra HDR 容器、原增益图字节、vivo 尾块和 ID 一致）。
- **Android 10（API 29）未验证**：照片选择器回退、MediaStore 路径兜底、导入目录扫描都未测。
- 照片选择器只测了单张 JPG 和同名 JPG+MP4 两个文件；取消选择、多文件（>2）、重复文件名、超大文件、存储空间不足、不支持类型跳过、没有 Google Play 服务的设备均未实测。
- 全新安装（非覆盖升级）的首启同意流程没有单独重装验证；升级安装经验证。
- 既有功能只抽测了详情页转换和详情页返回；未重新跑整册批量、通知、转换中断续转、部分照片授权、撤回同意、深色模式 / 大字体等完整回归。
- Baseline Profile 仍是 1.1 采集的规则，2.0 未重新采集；不要声称 2.0 做了新的启动优化。
- Apple `HDRGainMap` 元数据（微信/iPhone 导出的实况）目前不会被 App 识别为 HDR；2.0 只处理标准自包含的 ISO Ultra HDR 增益图。
- 应用商店尚未提交，2.0 截图 / 宣传图尚未拍摄；账户、资质、隐私合规表单和提交由用户完成。

## 四、已知限制

- 照片选择器 / 系统文件选择器的界面和行为随系统或系统组件版本而异。
- 导入的 JPG+MP4 需要一起选择才能配对；只选其中一张时，导入结果不含配套的另一半。
- 2.0 不联网、不申请网络权限；局域网互传及其续传校验延后到下一个版本。
- 一镜到底延后到下一个版本，2.0 详情页是原来的覆盖层动效（预测性返回）。
- vivo XDR 不反向生成；公版 Ultra HDR 实况转回 vivo 双文件时保留原公版 Ultra HDR 增益图（在主图之后、vivo 尾块之前）。
- 原有已知限制仍在：「Motion Photo → vivo 双文件」写出的尾块是否能被 vivo 相册识别仍需真机确认；增益图是近似合成（正向转换时）。
