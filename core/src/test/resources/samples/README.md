# 测试样本

这个目录里的 `*.jpg` / `*.mp4` **不入库**——它们是开发者的私人照片，EXIF 里带拍摄时间和地点。

跑 `tools/g.sh :core:test` 需要这些文件。自己准备样本的方法：

## 需要的样本（6 类）

| 文件名 | 内容 | 从哪来 |
|---|---|---|
| `vivo_live_mask.jpg` + `.mp4` | 带高光蒙版的 vivo 实况对 | 手机 `DCIM/Camera` 里一对 JPG+MP4 |
| `vivo_live_nomask.jpg` + `.mp4` | 不带蒙版的实况对 | 同上，挑一张 maxGain=0 的 |
| `vivo_live_nomask2.jpg` + `.mp4` | 相机原始实况对 | 同上 |
| `vivo_hdr_nonlive.jpg` | 带蒙版、非实况的 vivo HDR | 相机目录里没有配对 MP4 的 JPG |
| `vivo_hdr_strong.jpg` | 强 HDR（maxGain 约 4.5） | 夜景或逆光 |
| `vivo_edit_copy.jpg` | 相册编辑副本（应被判为跳过） | 相册里编辑后另存的图 |
| `std_hdr_motion.jpg` | 标准 Ultra HDR 实况 | 别的手机（如 OPPO）拍的 Ultra HDR 实况 |
| `std_hdr_motion_small.jpg` | 小尺寸标准 Ultra HDR 实况 | 同上，挑小的 |
| `std_hdr_only.jpg` | 标准 Ultra HDR（无视频） | 同上 |
| `plain.jpg` | 普通 JPEG | 任意 |

## MANIFEST.json

每个样本的期望值（尺寸、`primary_end`、`maxGain`、实况 ID、蒙版字节数、`Container` 长度链）写在
`MANIFEST.json`。测试直接读它断言，所以替换样本后要同步更新这份清单，否则测试会失败。

生成清单的参考实现：解析 JPEG 段得到尺寸和 `primary_end`，读尾部 JSON 得到 `maxGain` / 实况 ID / 蒙版长度。
