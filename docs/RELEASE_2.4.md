# 实况互通（LiveBridge）2.4 发布与交接说明

> **状态：待真机验证，尚未打标签 / 发布。** 版本号 `versionCode = 14`、`versionName = "2.4"`；
> debug / release 构建通过；按用户选择，入口放在记录页批次文件夹内。

## 一、2.4 范围

**记录页批次文件夹里的「原文件」索引与删除**（按用户反馈“转换完把原文件归档到备份文件夹，方便确认无误后删除”实现；采用“索引”而不是移动原文件，避免分区存储写权限和移动失败风险）：

- 新增 `platform/OriginalFiles.kt`：
  - `resolve(context, entries)`：按历史记录里的 `sourcePath` + 同目录 `sourceVideoName` 解析这批用到的原片（JPG 与配对 MP4）；通过 MediaStore `DATA` 查询（兜底按 `DISPLAY_NAME` + `RELATIVE_PATH`）拿 URI；应用内 `files/imported` 的副本标为 `privateCopy`。输出文件不齐（缺失）的条目会跳过并计入 `keptEntries`；原片已不存在或不在 MediaStore 的计入 `skippedFiles`。
  - `createDeleteRequest(context, uris)`：Android 11+ 的 `MediaStore.createDeleteRequest`（API 30+，`@RequiresApi(R)`）。
  - `deleteApproved(context, files)`：系统确认后删除 MediaStore URI（调用 `ContentResolver.delete` 并检查条目是否已不在）以及应用内导入副本。
  - `deleteOne` / `deleteAfterConsent`：Android 10（API 29）没有 `createDeleteRequest`，逐个调用 `ContentResolver.delete`，遇到 `RecoverableSecurityException` 时返回其授权 `IntentSender`，用户同意后重试。
- 修改 `ui/history/HistoryScreen.kt`：
  - 批次文件夹页（`HistorySessionScreen`）的网格顶部新增全宽 `OriginalsCard`：显示「原文件」、可删除文件数、文件名、提示、已跳过/输出缺失提示；有可删除原片时显示「删除原文件」。
  - 确认弹窗列出将删除的文件（导入副本单独标注）并提示输出文件不受影响；确认后：
    - Android 11+：`MediaStore.createDeleteRequest` → `ActivityResultContracts.StartIntentSenderForResult` 系统确认 → `deleteApproved`。
    - Android 10：`LaunchedEffect` 驱动的逐个确认队列（`api29Queue` / `api29Phase` / `api29VerifyUri`），用户每同意一个就删除并继续下一个；取消则停止并提示。
    - 只有应用内导入副本时直接删除，不弹系统框。
  - 删除完成后刷新卡片（重新 `resolve`）并 `viewModel.invalidateScan()`，下次进入相册重新扫描。
  - 修改标题：`res/values/strings.xml` 新增 `history_originals_*` 文案。
- 不新增权限、不新增第三方组件；转换流程和输出不变。

## 二、合规 / 同意版本

- 隐私政策、用户协议和 App 内 `strings_legal.xml` 更新到 2.4（2026-12-24）：补充记录页批次文件夹可主动删除原文件、需应用内确认与 Android 系统确认；原文件删除不影响已转换输出。
- `ConsentState.CURRENT_VERSION` 4 → 5（新增删除原文件这一本地数据处理操作）；升级到 2.4 会重新显示同意页；同意页摘要新增一行说明。
- `INTERNET` 权限用途不变（仅主动检查更新，可开启完全离线模式）；未新增权限。

## 三、改动文件

- 新增：`app/src/main/kotlin/com/livebridge/hdr/platform/OriginalFiles.kt`、`docs/RELEASE_NOTES_2.4.md`、`docs/RELEASE_2.4.md`
- 修改：`app/src/main/kotlin/com/livebridge/hdr/ui/history/HistoryScreen.kt`、`app/src/main/kotlin/com/livebridge/hdr/data/ConsentStore.kt`、`app/src/main/res/values/strings.xml`、`app/src/main/res/values/strings_legal.xml`、`app/build.gradle.kts`、`README.md`、`docs/PRIVACY.md`、`docs/TERMS.md`、`docs/STORE_LISTING.md`、`docs/HANDOFF.md`、`docs/NEXT_VERSION.md`

## 四、验证

- `tools/g.sh :core:test`：27 个测试通过（core 未改动）。
- `tools/g.sh :app:assembleDebug`：通过（`app/build/outputs/apk/debug/app-debug.apk`）。
- `tools/g.sh :app:assembleRelease`：通过（R8 + lintVital，`app/build/outputs/apk/release/app-release.apk`，另复制为 `LiveBridge-2.4-release.apk`）。
- release APK：3,938,538 字节；SHA-256 `6aae0b8c05f81616df8b42a5c61bcdd7e650bf5e0c56ee6ca2bd5705cf5764e8`。
- 待用户真机验证（测试步骤）：
  1. 覆盖安装 2.4（会先出现新版同意页，同意后进入）。
  2. 转换一张 vivo 实况（输出 JPG + MP4）或单文件，打开「记录」页进入该批次文件夹，确认顶部「原文件」卡片显示 JPG + MP4 文件名。
  3. 点「删除原文件」→ 应用内确认 → Android 系统确认弹窗；同意后确认原片已从系统相册消失，输出仍能在应用内预览 / 分享。
  4. 返回相册页确认重新扫描后原片不再出现；记录文件夹的「原文件」卡片提示没有可删除的原文件。
  5. 边界：输出被删除的条目 / 导入副本 / Android 10（如可用）。

## 五、发布步骤（待真机验证通过后执行）

1. 用户真机验证。
2. 提交并打 `v2.4` 标签，推送到 Gitee / GitHub。
3. Gitee Releases `v2.4` 上传 `LiveBridge-2.4-release.apk` 与 `.sha256`。
4. GitHub Actions 发布流程（参考 2.3 的 `publish-release-2.3.yml` 新建 2.4 工作流）。
5. 更新 README / RELEASE 文档状态为已发布。
