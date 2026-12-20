# 第三方组件与许可

更新日期：2026-12-20

适用版本：LiveBridge 2.0

本文件说明 2.0 新增的第三方组件，以及 1.1 已有、2.0 继续使用的基础依赖。各组件版本以 `app/build.gradle.kts`、`app/libs/` 中实际使用的文件为准；如本文件与构建配置不一致，请以构建配置为准并及时更新本文件。

## 一、2.0 新增第三方组件

### SharedViewKit（金标联盟 / ITGSA）

| 项目 | 说明 |
|---|---|
| 组件名称 | SharedViewKit（SDK 标识 `gsai.sdk:sharedview-kit`） |
| 引入方式 | 本地闭源 AAR，放在 `app/libs/`。当前构建配置引用 `sharedview-kit-1.0.0.5.aar`；具体版本和文件名以 `app/libs/` 中的实际文件和 `app/build.gradle.kts` 为准。 |
| 用途 | 仅在设备支持时用于 App 内页面转场（一镜到底 / 无缝动画）；设备不支持时回退为普通页面跳转。仅在本机运行，不联网、不收集数据、不参与数据传输，不用于统计、广告或账号功能。 |
| 许可 / 授权 | 闭源 SDK。授权信息以其发布说明及随 AAR 提供的许可、声明文件为准。可参考金标联盟 SharedViewDemo 演示工程（本机路径 `/root/workspace/tmp/SharedViewDemo/`）中的 `NOTICE` 与 `LICENSE`。 |
| 许可核对提示 | 演示工程仓库（SharedViewDemo）自身采用 MIT License（Copyright (c) 2026 金标联盟 (ITGSA)），其 `NOTICE` 明确写着 `gsai.sdk:sharedview-kit` 是独立 SDK 产物、授权信息以其发布说明为准。因此不能把演示工程的 MIT 许可直接当作 SharedViewKit SDK 的许可；SDK 的实际授权以发布方条款为准。 |
| 分发义务 | 按 SDK 发布说明和许可要求保留版权、许可与署名声明；如 AAR 内或发布方提供了 LICENSE / NOTICE 原文，应原样保留并纳入应用许可展示和项目根目录 `NOTICE`。不得删改 SDK 中的许可或元数据，不得暗示金标联盟对本 App 的认可或背书。 |

## 二、既有依赖（1.1 已使用，2.0 保持）

以下依赖在 1.1 中已经使用，2.0 没有改变其用途；它们用于界面、运行和生命周期管理，不包含统计、广告或数据分析功能，不收集或上传个人信息。

| 依赖 | 版本 | 许可 |
|---|---|---|
| AndroidX / Jetpack Compose（Compose BOM、Material 3、foundation、ui 等）、`material3-adaptive-navigation-suite`、`activity-compose`、`core-ktx`、`core-splashscreen`、lifecycle 系列 | 以 `app/build.gradle.kts` 为准 | Apache License 2.0（以各依赖随附 LICENSE 为准） |
| Kotlin 标准库及随依赖引入的协程库等传递依赖 | 以 Gradle 解析结果为准 | Apache License 2.0（以各依赖随附 LICENSE 为准） |

项目 `core/` 模块除 Kotlin 标准库外不依赖第三方运行时库；`kotlin("test")` 仅用于测试，不打包进 App。

## 三、项目根目录 NOTICE 的同步要求

根目录 `NOTICE` 已补充本项目版权、项目地址和 SharedViewKit 署名。采用的文本如下（如 SDK 发布方提供了指定署名格式，以发布方原文为准）：

```text
This product includes SharedViewKit (金标联盟 / ITGSA), a closed-source SDK.
SharedViewKit is used only for local in-app page transitions on supported devices.
Its copyright notice and license terms belong to its respective rights holders;
see the license and notice files distributed with the SDK and its release notes.
```

如后续在 App 内提供开源许可 / 第三方组件展示页，其内容应与本文件、根目录 `NOTICE` 及实际打包的依赖保持一致。

## 四、维护提示

- 升级、替换或移除 SharedViewKit 时，请同步更新本文件、`README.md`、`docs/STORE_LISTING.md` 中的应用商店披露内容，以及根目录 `NOTICE`。
- 本文件根据当前构建配置和演示工程材料整理，不构成法律意见；正式提交应用商店前，请按金标联盟 SDK 的最终发布说明确认授权和署名要求。
