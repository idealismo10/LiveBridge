package com.livebridge.core

import java.io.File

/**
 * 统一内部模型（对应设计文档 §2）。
 * 约定：core 模块是纯 Kotlin/JVM，不依赖 Android；像素解码通过 [PixelDecoder] 由 app 层提供。
 */

/** 文件被识别成的形态。 */
enum class Flavor(val label: String) {
    VIVO_LIVE("vivo 实况（双文件）"),
    VIVO_HDR("vivo XDR 照片"),
    VIVO_LIVE_HDR("vivo 实况 + XDR"),
    MOTION_PHOTO("Motion Photo"),
    ULTRA_HDR("Ultra HDR"),
    ULTRA_HDR_MOTION("Ultra HDR 实况"),
    APPLE_LIVE("Apple 实况"),
    PLAIN("普通照片"),
    UNKNOWN("无法识别");

    val isVivo: Boolean get() = this == VIVO_LIVE || this == VIVO_HDR || this == VIVO_LIVE_HDR
    val isStandard: Boolean get() = this == MOTION_PHOTO || this == ULTRA_HDR || this == ULTRA_HDR_MOTION
    val hasMotion: Boolean
        get() = this == VIVO_LIVE || this == VIVO_LIVE_HDR || this == MOTION_PHOTO ||
            this == ULTRA_HDR_MOTION || this == APPLE_LIVE
    val hasHdr: Boolean
        get() = this == VIVO_HDR || this == VIVO_LIVE_HDR || this == ULTRA_HDR || this == ULTRA_HDR_MOTION
}

/** 不参与转换的原因；null 表示可以转换。 */
enum class SkipReason(val text: String) {
    EDIT_COPY("相册编辑副本，请用原件"),
    ALREADY_STANDARD("已是标准格式"),
    NO_MOTION("不是实况照片"),
    NO_HDR("没有 HDR 信息"),
    ID_MISMATCH("照片与视频的实况 ID 不一致"),
    VIDEO_TOO_LONG("视频超过 10 秒"),
    VIDEO_UNREADABLE("视频无法解析"),
    ORPHAN_VIDEO("没有配对照片"),
    CORRUPT("文件损坏"),
    UNSUPPORTED("暂不支持的格式"),
}

/** 扫描结果里的一行：一张照片及其配对视频。 */
data class ScanItem(
    val file: File,
    val video: File?,
    val flavor: Flavor,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val dateModified: Long,
    val livePhotoId: String?,
    val maxGain: Float?,
    val hasMask: Boolean,
    val videoDurationMs: Long?,
    val videoCodec: String?,
    val videoFullRange: Boolean?,
    val skip: SkipReason?,
) {
    val name: String get() = file.name
    val canConvert: Boolean get() = skip == null && flavor.isVivo

    /**
     * 往公版转时的目标；转不了返回 null。
     *
     * [hasHdr] = 这张照片的 HDR 增益够不够写增益图（由调用方按 maxGain 和阈值判断）。
     * 实况要有配对视频才转实况；没有配对视频时只转 HDR。
     */
    fun forwardTarget(hasHdr: Boolean): Target? = when {
        !flavor.isVivo -> null
        flavor.hasMotion && video != null && hasHdr -> Target.ULTRA_HDR_MOTION
        flavor.hasMotion && video != null -> Target.MOTION_PHOTO
        hasHdr -> Target.ULTRA_HDR
        else -> null
    }

    /**
     * 新目标：vivo 实况 + XDR 双文件 → 仍保留 vivo 实况配对（JPG + MP4），
     * 但 JPG 换成标准 Ultra HDR（主图 + 增益图 + vivo 最简实况尾块），MP4 原样保留。
     */
    fun vivoLiveUltraHdrTarget(hasHdr: Boolean): Target? =
        if (flavor == Flavor.VIVO_LIVE_HDR && video != null && hasHdr) Target.VIVO_PAIR_ULTRA_HDR else null

    /** 往 vivo 转时的目标：只有带视频的标准格式能拆回双文件；HDR 只能单向，转不回来。 */
    fun reverseTarget(): Target? = when (flavor) {
        Flavor.MOTION_PHOTO, Flavor.ULTRA_HDR_MOTION -> Target.VIVO_PAIR
        else -> null
    }
}

// ---------- 详情 ----------

data class ImageInfo(
    val width: Int,
    val height: Int,
    val bitDepth: Int,
    val components: Int,
    val exifOrientation: Int,
    val iccName: String?,
)

data class VideoInfo(
    val codec: String,
    val hasAudio: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fullRange: Boolean?,
    val primaries: Int?,
    val transfer: Int?,
    val matrix: Int?,
    val sizeBytes: Long,
)

/** JPEG 头部的一个段。 */
data class SegmentInfo(val marker: Int, val name: String, val offset: Long, val length: Int, val note: String?)

/** Container:Directory 里的一项。 */
data class ContainerItem(val semantic: String, val mime: String, val length: Long, val padding: Long)

data class XmpInfo(
    val motionPhoto: Boolean,
    val motionPhotoVersion: Int?,
    val presentationTimestampUs: Long?,
    val hdrgmVersion: String?,
    val container: List<ContainerItem>,
    val vendorNamespaces: List<String>,
    val raw: String?,
)

data class MpfEntry(val attribute: Long, val size: Long, val offset: Long)

/** vivo 私有尾块里我们关心的字段。 */
data class VivoInfo(
    val json: String,
    val livePhotoId: String?,
    val maxGain: Float?,
    val androidHdr: Long?,
    val version: Int?,
    val editSource: String?,
    val originalImagePath: String?,
    /** 尾部高光蒙版 JPEG 的字节数；没有则为 null */
    val maskBytes: Long?,
    val tailBytes: Long,
    /** `streaminfo` 条目（a, b, c, d）；最简尾块为空 */
    val streaminfo: List<StreamInfoEntry> = emptyList(),
    /** `cameralbum!` 块里的 28 字符 ID（实况才有） */
    val cameralbumId: String? = null,
)

/** 详情页用的完整解析结果。 */
data class AssetReport(
    val file: File,
    val video: File?,
    val flavor: Flavor,
    val image: ImageInfo,
    val videoInfo: VideoInfo?,
    val xmp: XmpInfo?,
    val mpf: List<MpfEntry>,
    val vivo: VivoInfo?,
    val segments: List<SegmentInfo>,
    /** 主图 EOI 结束位置（文件偏移）；标准格式下其后依次是增益图、视频 */
    val primaryEnd: Long,
    val fileSize: Long,
    val skip: SkipReason?,
    val warnings: List<String>,
)

// ---------- 转换 ----------

enum class Target(val label: String) {
    MOTION_PHOTO("Motion Photo"),
    ULTRA_HDR("Ultra HDR"),
    ULTRA_HDR_MOTION("Ultra HDR 实况"),
    /** 反向：Motion Photo → vivo 双文件 */
    VIVO_PAIR("vivo 双文件"),
    /** vivo 实况 + XDR → 仍保留 vivo 实况双文件，JPG 为标准 Ultra HDR */
    VIVO_PAIR_ULTRA_HDR("vivo 实况 + Ultra HDR（双文件）"),
}

enum class VerifyLevel { FULL, FAST }

data class ConvertOptions(
    val target: Target,
    val hdr: HdrParams = HdrParams(),
    /** maxGain 低于此值的照片不算 HDR */
    val minMaxGain: Float = 1.0f,
    val verify: VerifyLevel = VerifyLevel.FULL,
    /** 反向转换时是否写 vivo 私有尾块（实验） */
    val writeVivoTail: Boolean = true,
    /** 是否保留厂商私有 XMP 命名空间 */
    val keepVendorXmp: Boolean = false,
    /** 合成增益图时主图解码的长边上限（像素）；增益图尺寸 = 解码后的主图尺寸 */
    val gainMapLongEdge: Int = 1024,
)

enum class Stage(val label: String) {
    PROBE("识别"), PAIR("配对"), GAIN_MAP("合成增益图"), WRITE("写入"), VERIFY("校验"), DONE("完成")
}

enum class CheckKind(val label: String) {
    STRUCTURE("结构"), DECODE("解码"), SEMANTIC("回退"), REGRESSION("回归")
}

data class CheckResult(val kind: CheckKind, val passed: Boolean, val detail: String)

data class ConvertResult(
    val ok: Boolean,
    val outputs: List<File>,
    val checks: List<CheckResult>,
    val skip: SkipReason?,
    val message: String,
    val elapsedMs: Long,
    val gainStats: GainStats?,
)

// ---------- 增益图 ----------

/** 解码后的位图：pixels 为 ARGB_8888，保留文件里的编码值（不做色彩转换）。 */
class RasterImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(pixels.size == width * height) { "pixels.size=${pixels.size} != $width*$height" }
    }
}

/**
 * 像素来源：app 层用 ImageDecoder / BitmapFactory 实现。
 * 按文件的存储方向解码（不套用 EXIF 旋转），长边不超过 maxLongEdge。
 */
fun interface PixelDecoder {
    fun decode(file: File, maxLongEdge: Int): RasterImage?
}

/** 写进增益图 XMP 的 hdrgm 参数（对数增益以 log2 计）。 */
data class GainMapSpec(
    val gainMapMin: Float,
    val gainMapMax: Float,
    val gamma: Float,
    val offsetSdr: Float,
    val offsetHdr: Float,
    val hdrCapacityMin: Float,
    val hdrCapacityMax: Float,
    val baseRenditionIsHdr: Boolean = false,
)

data class GainStats(
    val maxGainLog2: Float,
    val meanGainLog2: Float,
    /** 增益非零的像素占比 */
    val coverage: Float,
    val usedMask: Boolean,
    val width: Int,
    val height: Int,
    /** maxGain ≤ 1：没有可提亮的东西，返回全零增益图并打这个标记 */
    val empty: Boolean = false,
)

data class GainMapResult(val jpeg: ByteArray, val spec: GainMapSpec, val stats: GainStats)
