# 版本计划

> 2026-12-20 整理。最初是「下版本需求（v0.2）」；用户定为 **1.0 = 上架优先**：
> 合规 + 导航条适配 + 稳定性 / 性能 / 无障碍，互传和 Android 新特性放到 1.1。
> 1.0 的代码在 2026-12-20 写完，真机验证情况见 `HANDOFF.md`。

## 1.0 已实现（2026-12-20）

### 合规必改（影响上架和审核）

| # | 项 | 做法 |
|---|---|---|
| 1 | 隐私政策、用户协议、首启同意 | `docs/PRIVACY.md`、`docs/TERMS.md`；App 内全文在 `res/values/strings_legal.xml`；首启同意页 `ui/consent/ConsentScreen.kt`，未同意不创建 ViewModel、不扫描 |
| 2 | 权限申请规范化 | 说明页 → 说明弹窗 → **一次只申请一个**权限；拒绝后 48 小时内不再索权（`data/PermissionPrefs.kt`），只能去系统设置 |
| 3 | 部分照片授权 | `ui/gallery/GalleryPermission.kt` 区分 FULL / PARTIAL / NONE；PARTIAL 只信 MediaStore，列出用户选中的照片 |
| 4 | 撤回同意和清除数据 | 设置页「隐私与数据」：政策全文、清除记录和缓存、去系统权限设置、撤回同意 |

### 六个维度里的其它差距

| # | 维度 | 做法 |
|---|---|---|
| 5 | 安全 | 备份规则已加（只备份设置和同意状态）。**签名和 R8 没做**：用户决定 1.0 先继续出 debug 包，上架时再弄 |
| 6 | 兼容性 | minSdk 保持 29；Android 10 上目录列不出来时改用 MediaStore 按路径列（`ScanRepository.scanFull`）。没有 Android 10 真机，未验证 |
| 7 | 兼容性 | 详情页预览高度自适应、宽屏限宽 720dp 居中。没有折叠屏 / 平板真机，未验证 |
| 8 | 稳定性 | 主图解码长边 4096 → 2048（单张约 57 MB → 14 MB）；并发按内存决定（低内存机 1，否则 2），内存吃紧时先清缩略图缓存再等；解码后的位图拷完像素即回收 |
| 9 | 稳定性 | 本地崩溃日志 + 异常退出记录（`platform/CrashLogger.kt`，不引第三方 SDK）；转换队列持久化（`convert/QueueStore.kt`），进程被杀后下次启动提示「继续 / 放弃」，不会自动开始 |
| 10 | 性能 | 扫描线程 6 → 4；ViewModel 不再在 init 里扫描，改成首帧之后由界面触发 |
| 11 | 性能 | 启动页（SplashScreen API）已接。**Baseline Profile 没做** |
| 12 | 无障碍 | 选中状态播报；可点控件热区 ≥ 48dp；大字体不截断（相册顶栏标题自动缩放、状态文字单独一行） |

功耗：没有常驻后台和唤醒锁，转换是用户主动发起的前台任务。

### 联盟公告

- **3.1 导航条适配**：已做。根布局不再整体避让系统栏（原先导航条后面露出窗口底色），
  状态栏 / 导航条的避让交给各页自己的 Scaffold、顶栏和底栏。
- **3.2 一镜到底**：没做，放到 1.1（见下）。

## 1.1 待办

1. **局域网互传（LocalSend 兼容）**。草稿在 `/root/workspace/tmp/share-draft/`，**没有进 git**，也没编译过。
   协议要点和依赖见本文件旧版（git 历史里 `docs/NEXT_VERSION.md` 的 v0.2 版本）。
   做完后隐私政策要加「局域网传输」并把 `ConsentState.CURRENT_VERSION` 加一。
2. **一镜到底 / 无缝动画**。联盟的 SharedViewKit 是闭源 AAR，基于 View 的 Activity 间转场（不是 Compose），
   要接入得把详情页拆成独立 Activity；仓库还是 HTTP 内测地址。Demo 已克隆到 `/root/workspace/tmp/SharedViewDemo/`。
3. **预测性返回手势（应用内）**：详情页换成 `PredictiveBackHandler` 加过渡动画。
4. **系统照片选择器**：做「导入照片」的免权限路径，也解决「从其它文件夹导入」。
5. **正式签名 + R8 混淆 + 上架**。隐私政策里的联系邮箱还是占位符 `【请填写联系邮箱】`。
6. **Baseline Profile**：可以试 `am profile start/stop` 在真机上抓一份，再放进 `app/src/main/baseline-prof.txt`。
7. iPhone 实况（HEIC + MOV）导入 / 导出；传输中断续传和校验；转换前的兼容提示。
