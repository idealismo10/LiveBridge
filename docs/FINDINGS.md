# 实测结构记录（X100s Pro 真机样本 + 标准格式参考）

> 所有结论都来自这台手机上的真实文件，可用 `tmp/` 里的 Python 脚本复核。
> 样本目录：`/sdcard/DCIM/Camera`（1306 张 JPG、540 个 MP4）。

## 1. vivo 照片（X100s Pro，尾部 `version` 为 2014 / 2103 / 2104 / 2105 / 2107 / 2200 / 2203）

### 1.1 JPEG 头部

```
SOI
APP1  Exif（38–42 KB）
APP6  文本：niceRunStatus: 0; hdrForward: 0; shaking: 2.6E-4; highlight: true; burst: false ...
APP2  ICC_PROFILE（564 B，"mtk"，Display P3）
APP5  65406 B  私有头（几乎全 0）
APP6 / APP7 / APP8  各 65406 B，全 0x01
APP9  ×2 各 65406 B，"vivoawb"（白平衡统计）
APP10 ×2 各 65406 B，"vivoaf"（对焦数据）
APP11 65406 B，"vivoAECA"（测光统计）
DQT ×2, SOF0（8 bit，3 通道），DHT ×4, SOS, 熵编码数据, EOI
```

APP5–APP11 里**没有高光数据**（熵接近 0），HDR 只能靠蒙版 + maxGain 合成。

### 1.2 主图 EOI 之后的尾块

```
[130 字节头]                         含两个 "streamdata" 标记，内容基本固定
[可选] 4 字节(00 00 00 00 或 FF FF FF FF) + "streamdata" + 高光蒙版 JPEG
"streaminfo" + u16 a + u16 b + u8 c + u32 d      每条 19 字节
    (2, 108, 10, 4)                  固定
    (2, 107, 10, JSON 字节数)
    (3, 1, 1, 蒙版 JPEG 字节数)       只有带蒙版时才有
"streamcount" + u16 条数
"vivo" + JSON 文本 + u32 BE JSON 字节数
"cameralbum!" + u16 0 + u32 BE L + …
    实况：L=47，后面是 28 字符 ID（ASCII）+ FF FF FF FF + 11 字节固定尾
           1b 2a 39 48 57 66 75 84 93 a2 b3
    非实况：L=31，后面是 8+8 个 0x00 + FF FF FF FF + 同一个 11 字节尾
```

ID 形如 `1753075747241b9afa6a00000000`：13 位毫秒时间戳 + 16 位十六进制。

`cameralbum!` 之后的块实测只有两种变体（统计 1306 张）：

```
实况（461 张，47 字节）：00 00 00 2f | 28 字符 ID | FF FF FF FF | 1b 2a 39 48 57 66 75 84 93 a2 b3
非实况（566 张，31 字节）：00 00 00 00 | 00 00 00 1f | 8 个 00 | FF FF FF FF | 1b 2a 39 48 57 66 75 84 93 a2 b1
```

**最简尾块**（相册另存的实况 `lv_0_*.jpg` 就是这样，144 字节）：主图 EOI 之后直接是
`vivo{JSON}` + u32 BE JSON 长度 + `cameralbum!` + 上面实况那 47 字节。没有 streamdata 头、没有 streaminfo、
没有 streamcount。**反向转换写尾块时用这个最简布局**（JSON 至少含 `com.android.camera.livephoto` 和 `version`）。

### 1.3 高光蒙版（关键发现）

几乎所有带 vivo 尾块的照片都有（968 张里有 956 张带 maxGain；`maxGain` 缺失或为 0 的也常带蒙版）。

- 位置：尾块里第三个 `streamdata` 标记之后紧跟 `FF D8 FF`，用正向扫描找 EOI 定界。
- 内容：主图的**半分辨率** JPEG（自带 Exif 和 ICC），几乎全黑，只有最亮的高光区域有值。
  例：主图 3072×4536 → 蒙版 1536×2268；线性亮度均值 0.002；主图亮度 0.6 以下蒙版为 0，
  0.9 以上蒙版均值约 0.1。
- 作用：这是 vivo 显示端「AI 局部提亮」用的区域提示。**转换时要用它来定位增益**，比按亮度启发式准确得多。
- `streaminfo` 第 3 条的 `d` 就是它的字节数，可用来校验。

### 1.4 尾部 JSON 字段

| 键 | 说明 |
|---|---|
| `com.android.camera.livephoto` | 28 字符 ID，JPG 与 MP4 各一份 |
| `com.vivo.xdr.maxGain` | float，0 表示不是 HDR |
| `com.android.camera.hdr` | 不透明整数，不使用 |
| `version` | 相机 2014 / 2104 / 2200 等；**不能用来判断编辑副本**（2026-12 新固件的相机原片也写 2200） |
| `com.vivo.gallery.editSource` | 有此键 = 编辑副本，默认跳过；另外 `editedSourceInfo`、`close.livephoto`、`photo.base/original.*`、`livephoto.original.*` 也是编辑标志 |
| `com.vivo.gallery.photo.original.image.path` | 编辑副本的原图路径 |
| `com.android.camera.imageTime` | 实测 42–44（毫秒），不是封面时间戳，不使用 |
| `com.android.camera.takenmodel` / `project` | "vivo X100s Pro" / "PD2324" |

`maxGain` 实测分布：0（378 张）、0.91 左右（60 张）、0.95 左右（15）、1.08 左右（60）、
1.15 左右（10）、1.5、2.7、3、4、4.5（各有若干）。**语义（倍率还是档数）待标定**，见 §5。

### 1.5 配对的 MP4

```
ftyp, moov(mvhd timescale=10000, trak soun AAC, trak vide), free, mdat,
uuid(16 字节类型名 "vivoMediaExtInfo") 载荷：
    "vivo" + JSON + u32 BE JSON 字节数 + "cameralbum!" + u16 0 + u32 47 + 28 字符 ID
    + FF FF FF FF + 11 字节尾（与 JPG 相同）
```

时长约 3 秒（mvhd timescale=10000）。视频轨是 `avc1`，音频轨是 `mp4a`。
`colr/nclx` 实测：primaries=5、transfer=1、matrix=6、**full_range_flag=1**（全范围）。

## 2. 标准格式参考（OPPO 拍的 Ultra HDR 实况，已导入这台手机）

样本：`/sdcard/DCIM/Camera/IMG20250626074007.jpg`（11,615,880 字节；同类文件共 349 个）。

```
APP1 Exif
APP1 XMP（主图）            ← 只含 hdrgm:Version="1.0" + GCamera:* + Container:Directory
APP2 MPF（88 字节，2 项）
APP2 ICC_PROFILE
APP5..APP10（OPPO 私有段，与我们无关）
DQT, SOF0, DHT, SOS … EOI                    主图结束于 2,348,130
增益图 JPEG（84,696 字节，2048×1792，单通道）   2,348,130 … 2,432,826
MP4（9,183,054 字节）                          2,432,826 … 文件结束
```

主图 XMP（关键部分）：

```xml
<rdf:Description rdf:about=""
    xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"
    xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
    xmlns:Container="http://ns.google.com/photos/1.0/container/"
    xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
  hdrgm:Version="1.0"
  GCamera:MotionPhoto="1"
  GCamera:MotionPhotoVersion="1"
  GCamera:MotionPhotoPresentationTimestampUs="1601088">
  <Container:Directory><rdf:Seq>
    <rdf:li rdf:parseType="Resource"><Container:Item
      Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li>
    <rdf:li rdf:parseType="Resource"><Container:Item
      Item:Mime="image/jpeg" Item:Semantic="GainMap" Item:Length="84696" Item:Padding="0"/></rdf:li>
    <rdf:li rdf:parseType="Resource"><Container:Item
      Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="9183054"/></rdf:li>
  </rdf:Seq></Container:Directory>
</rdf:Description>
```

MPF（大端，TIFF 头 `MM`）：

| 项 | attr | size | offset |
|---|---|---|---|
| 0（主图） | `0x00030000` | 2348130 | 0 |
| 1（增益图） | `0x00000000` | 84696 | 2344134 |

offset 相对 TIFF 头（即 `MPF\0` 之后的 `MM`）起算：`3996 + 2344134 = 2348130` = 增益图起点。
IFD0 三个标签：`0xB000` MPFVersion（`0100`）、`0xB001` NumberOfImages=2、`0xB002` MP Entry。

增益图自身是独立 JPEG：APP1 XMP（hdrgm 参数）+ APP0 JFIF + DQT + SOF0（单通道）+ DHT + SOS。
增益图 XMP：

```xml
<rdf:Description rdf:about="" xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"
  hdrgm:Version="1.0" hdrgm:GainMapMin="0" hdrgm:GainMapMax="0.626678" hdrgm:Gamma="1"
  hdrgm:OffsetSDR="0" hdrgm:OffsetHDR="0" hdrgm:HDRCapacityMin="0"
  hdrgm:HDRCapacityMax="0.626678" hdrgm:BaseRenditionIsHDR="False"/>
```

长度链：`主图结束 + GainMap.Length + MotionPhoto.Length == 文件大小`。

## 3. 识别顺序（Probe）

1. JPEG 有 `hdrgm:Version` 且目录含 `MotionPhoto` → ULTRA_HDR_MOTION
2. 有 `hdrgm:Version`（或 MPF 两项 + `GainMap` 目录项）→ ULTRA_HDR
3. `GCamera:MotionPhoto=1` 且目录含 `MotionPhoto` 项、视频字节真实存在 → MOTION_PHOTO
4. 尾部 JSON 有 `com.android.camera.livephoto`，或同名 MP4 的 uuid JSON 里有 → VIVO_LIVE
5. 尾部 JSON 有 `com.vivo.xdr.maxGain`（或带蒙版）→ VIVO_HDR
6. 其余 → PLAIN

- 1/2/3 优先于 4/5；私有尾只作附加信息。
- `MotionPhoto=1` 不可单独信：必须验证目录项的 Length 与实际字节。
- 尾部 JSON 有相册编辑标志（`editSource` / `editedSourceInfo` / `close.livephoto` /
  `photo.original.*` / `photo.base.*` / `livephoto.original.*`）→ 编辑副本，跳过。
  `version` 不参与判断；标准格式文件要先判 `ALREADY_STANDARD`（视频里的 vivo JSON 也可能带
  `close.livephoto`）。

## 4. 转换规则

- 定位一律走 XMP 的 `Container:Directory` Length，**不从文件尾反扫 EOI**。
- 配对：优先 ID（两侧相等）；缺失时退回同目录同 stem 且视频 ≤ 10 秒；两侧都有但不等 → 拒绝。
- 封面时间戳：取视频中点（duration/2）。
- 输出：临时文件 → fsync → rename；不覆盖原件。
- 命名：实况 `stemMP.jpg`；HDR `stem_HDR.jpg`；两者 `stem_HDR_MP.jpg`；反向 `stem.jpg` + `stem.mp4`。
- 反向（Motion Photo → vivo 双文件）按 §1.2 / §1.5 的字节布局写尾块，实验功能，需真机验证相册识别。

## 5. 待标定：maxGain 的语义

`maxGain` 取值聚集在 0.91 / 0.95 / 1.08 / 1.15 / 1.5 / 2.7 / 3 / 4 / 4.5，且有大量小于 1 的值。
它不是简单的「倍率」。需要用真机相册的显示结果反推：蒙版值 → 实际提亮倍数 的关系。
标定前默认：`maxGain > 1.0` 才算 HDR；增益按 `log2(1 + (maxGain−1)·w)`，w 来自蒙版。

## 6. 测试样本

`core/src/test/resources/samples/` 里有 10 个真机样本和 `MANIFEST.json`（每个样本的尺寸、maxGain、
ID、蒙版字节数、primary_end、Container 长度链等期望值）。测试直接读 MANIFEST 断言。

| 文件 | 类型 |
|---|---|
| `vivo_live_mask.jpg/.mp4` | 带蒙版的实况对，maxGain 1.07，3072×4536 |
| `vivo_live_nomask.jpg/.mp4` | 最简尾块的实况对，1280×720（`lv_0_*`） |
| `vivo_live_nomask2.jpg/.mp4` | 相机原始实况对，无蒙版 |
| `vivo_hdr_nonlive.jpg` | 带蒙版非实况，maxGain 0.28 |
| `vivo_hdr_strong.jpg` | 带蒙版非实况，maxGain 4.5 |
| `vivo_edit_copy.jpg` | 相册编辑副本（跳过） |
| `std_hdr_motion.jpg` | 标准 Ultra HDR 实况，4096×3584 |
| `std_hdr_motion_small.jpg` | 标准 Ultra HDR 实况，176×176 |
| `std_hdr_only.jpg` | 标准 Ultra HDR（无视频），3072×4608 |
| `plain.jpg` | 普通 JPEG |

## 7. 分析脚本（`/root/workspace/tmp/`）

| 脚本 | 用途 |
|---|---|
| `analyze.py` | 尾部 JSON 统计 |
| `dumpseg.py` | JPEG 段列表 |
| `taildump.py` | `tail` 模式看 JPG 尾块，`mp4` 模式看 box 树 |
| `vivoparse.py` | 尾块结构化解析（蒙版、streaminfo、JSON、cameralbum） |
| `refdump.py` / `gmdump.py` | 标准格式参考文件的 XMP / MPF / 增益图 |
| `compare_emb.py` | 蒙版与主图的数值对比 |
