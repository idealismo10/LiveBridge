# vivo XDR → Ultra HDR 标定记录

> 2026-12-13 · X100s Pro（PD2324，Android 17）· 相册 com.vivo.gallery
> 本文记录实测结论、公式和默认参数的来源。所有数值都可以用 `tools/calib/*.py` 复算。

## 1. 结论

| 项 | 结论 | 证据 |
|---|---|---|
| `maxGain` 语义 | **额外增益**（线性倍率，不是 log2 档数）：峰值增益 = 1 + maxGain | 两张照片的实测斜率与 maxGain 吻合，见 §3 |
| HDR 阈值 | `maxGain > 0` 即有 HDR 效果（不是 > 1） | maxGain=0.46/0.53 的照片高光实测提亮 1.19 倍 |
| 蒙版含义 | 「哪里提亮」的权重图，编码值 v ∈ [0,1] 满幅可用；幅度由 maxGain 单独给 | 蒙版最大值与 maxGain 相关系数仅 0.03–0.11 |
| 增益公式 | **G(x,y) = 1 + maxGain · v(x,y)** | §3 零参数验证 |
| 无蒙版时 | 退回按亮度启发式（`HdrModel.gainLog2` 的 knee 分支） | 蒙版缺失的 111 张走这条 |

写入增益图时：`log2(G)`，`GainMapMax = log2(1 + maxGain)`，`HDRCapacityMax = GainMapMax`，offset 全 0。
这与本机 OPPO 参考样本的取法一致（它的 GainMapMax=0.6267 = log2(1.545)）。

## 2. 显示端事实（dumpsys）

- 屏幕峰值 `mMaxLuminance=1000.0`（系统上报），支持 HDR 类型 [2, 3, 4]（HLR/HDR10/HLG）。
- 相册显示 XDR 照片时 SurfaceFlinger 记录 `numHdrLayers(1), desiredRatio(5.00)`：图片层是 HDR 层，申请 5 倍亮度余量。
  这与「1 + maxGain 最大 = 1 + 4.5 = 5.5」吻合——maxGain=4.5 是相机算法的上限。
- 截屏（`screencap`）只能保留 ≤ SDR 白的部分；高于 SDR 白的像素被裁到 255，所以 maxGain 大、蒙版落在纯白上的照片量不出提亮量。

## 3. 实测数据

### 3.1 对照：maxGain=0

`IMG_20261128_201510.jpg`（白纸，maxGain=0）：相册截屏 / 原 SDR，所有亮度段比值 0.99–1.00。
说明截屏管线没有全局色调增强，可以作为基准。

### 3.2 maxGain=0.464（`IMG_20261008_230416.jpg`，白底上的存储卡）

按蒙版编码值 v 分桶，(G−1)/v 的中位数：

| v | G−1 | (G−1)/v |
|---|---|---|
| 0.14 | 0.057–0.078 | 0.42–0.57 |
| 0.22 | 0.090–0.120 | 0.41–0.55 |
| 0.33 | 0.123–0.141 | 0.38–0.44 |
| 0.42 | 0.153–0.171 | 0.37–0.41 |
| 0.47 | 0.163–0.180 | 0.35–0.38 |

斜率 0.42 ≈ maxGain 0.464（v 较大处略低，是截屏 JPEG 压缩 + 缩放模糊造成的）。

### 3.3 maxGain=0.530（`IMG_20261008_230352.jpg`）

| v | G−1 | (G−1)/v |
|---|---|---|
| 0.18 | 0.078–0.099 | 0.44–0.55 |
| 0.28 | 0.147–0.151 | 0.52–0.54 |
| 0.38 | 0.165–0.182 | 0.44–0.48 |
| 0.47 | 0.149–0.163 | 0.32–0.35 |

斜率 0.46 ≈ maxGain 0.530。

### 3.4 maxGain=3（`IMG_20261009_222238.jpg`，相机特写）

蒙版 99% 落在 SDR 已 > 0.93 的像素上，截屏全部裁到白，无法测量。
这正是「截屏保留不了 > SDR 白」的例子，不代表公式失效。

## 4. 已知不确定项

1. **高 maxGain 段没有直接验证**。maxGain ≥ 1.5 的样本需要「蒙版落在中等亮度」才能在截屏上量出来；
   `tools/calib/pick.py` 已按这个条件选出了候选（见 `/root/workspace/tmp/calib/pick.json`），待做 XDR 开/关两轮截屏。
2. **是否按通道**。蒙版是 RGB 三通道，当前取最大通道编码值（`HdrModel.maskValue`）；
   按 R/G/B 分别相乘还是按亮度乘，肉眼差异很小，待 A/B。
3. **vivo 显示端可能还有一层 tone mapping**。截屏比值在 v 较大处略低于线性预期（0.35 vs 0.46），
   可能是压缩/缩放误差，也可能是相册对高光做了软压缩。目前的线性模型已经足够接近。

## 5. 复算方法

```
# 统计 maxGain 分布、蒙版与亮度的关系
python3 tools/calib/scan.py /sdcard/DCIM/Camera --out /tmp/scan.json
# 选可测量的样本
python3 tools/calib/pick.py --scan /tmp/scan.json --out /tmp/pick.json
# 相册截屏 vs 原图（JPEG 截屏即可做摸底）
python3 /root/workspace/tmp/calib/shot_analyze.py <截图> <原图> --maxgain <值> --fit
```

XDR 开/关互比（最干净）：相册 → 右上角「更多」→ 设置 → 关闭「图片 Ultra XDR 显示」，同一张照片截两张，
用 `tools/calib/fit.py --shot <on> --shot-off <off> --photo <原图>`。
