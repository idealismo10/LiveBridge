# 第三方组件与许可

更新日期：2026-12-20

适用版本：LiveBridge 2.1

LiveBridge 2.1 新增 Google 官方 **AndroidX Media3 / ExoPlayer**，只用于详情页在本机播放实况预览；它不包含统计、广告或数据分析功能，不联网、不收集或上传信息。一镜到底（金标联盟 SharedViewKit）仍未接入，2.1 的代码和依赖中不包含它。2.0 / 2.0.1 的依赖记录见历史说明（当时未新增第三方 SDK）。

## 一、使用的第三方组件

以下依赖用于界面、运行、生命周期管理和本地视频播放，不包含统计、广告或数据分析功能，不收集或上传个人信息。

| 依赖 | 版本 | 许可 |
|---|---|---|
| AndroidX / Jetpack Compose（Compose BOM、Material 3、foundation、ui 等）、`material3-adaptive-navigation-suite`、`activity-compose`、`core-ktx`、`core-splashscreen`、lifecycle 系列 | 以 `app/build.gradle.kts` 为准 | Apache License 2.0（以各依赖随附 LICENSE 为准） |
| Google AndroidX Media3 / ExoPlayer（`androidx.media3:media3-exoplayer`，含其传递依赖 media3-common / decoder / extractor / datasource 等） | 1.11.1（以 `app/build.gradle.kts` 为准） | Apache License 2.0（以各依赖随附 LICENSE 为准） |
| Kotlin 标准库及随依赖引入的协程库等传递依赖 | 以 Gradle 解析结果为准 | Apache License 2.0（以各依赖随附 LICENSE 为准） |

项目 `core/` 模块除 Kotlin 标准库外不依赖第三方运行时库；`kotlin("test")` 仅用于测试，不打包进 App。

## 二、项目根目录 NOTICE

根目录 `NOTICE` 包含本项目自己的版权和项目地址，并附 AndroidX Media3 / ExoPlayer 的许可声明（Apache License 2.0）。

## 三、后续版本提示

局域网互传（LocalSend 兼容）和一镜到底（SharedViewKit）仍排在后续版本。如果后续引入 NanoHTTPD、OkHttp、BouncyCastle 或 SharedViewKit 等组件，需要同步更新本文件、根目录 `NOTICE`、`README.md`、`docs/STORE_LISTING.md` 的应用商店披露内容，并按各组件许可要求保留声明。SharedViewKit 的授权信息以其发布说明及随 AAR 提供的许可、声明文件为准（参考本机 `/root/workspace/tmp/SharedViewDemo/` 的 `NOTICE` 与 `LICENSE`）。

本文件根据当前构建配置整理，不构成法律意见；正式提交应用商店前请按实际打包的依赖核对。
