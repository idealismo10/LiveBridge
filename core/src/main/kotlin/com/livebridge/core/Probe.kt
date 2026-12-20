package com.livebridge.core

import java.io.File

/** 标准格式里各项的位置（全部由 XMP / MPF 推算，不反扫文件尾）。 */
internal class LocatedItems(
    val primaryEnd: Long,
    val gainMapStart: Long,
    val gainMapLength: Long,
    val videoStart: Long,
    val videoLength: Long,
    val videoOk: Boolean,
    val warnings: List<String>,
)

/** 扫描目录时用的轻量探测结果。 */
internal class QuickProbe(
    val flavor: Flavor,
    val width: Int,
    val height: Int,
    val liveId: String?,
    val maxGain: Float?,
    val hasMask: Boolean,
    val skip: SkipReason?,
    val videoDurationMs: Long? = null,
    val videoCodec: String? = null,
    val videoFullRange: Boolean? = null,
)

internal object Probe {

    const val MAX_VIDEO_MS = 10_000L

    /**
     * 按 XMP 的 Container:Directory Length 定位各项。
     *
     * - 主图结束位置优先用 MPF 第 0 项的 size（主图 EOI 之后可能还有别的数据，见 CORE_NOTES）；
     * - 增益图优先用 MPF 第 1 项的 offset，否则 = 主图结束 + Primary.Length + Primary.Padding；
     * - 视频必须正好到文件尾（`videoOk`），否则不认作 Motion Photo。
     */
    fun locate(primaryEndScan: Long, xmp: ParsedXmp?, mpf: MpfInfo?, fileSize: Long): LocatedItems {
        val warnings = ArrayList<String>()
        var primaryEnd = primaryEndScan
        val mpfPrimary = mpf?.entries?.firstOrNull()?.size ?: -1L
        if (mpfPrimary > 0 && mpfPrimary <= fileSize && mpfPrimary != primaryEnd) {
            warnings.add("MPF 主图长度 $mpfPrimary 与正向扫描 EOI $primaryEnd 不一致，以 MPF 为准")
            primaryEnd = mpfPrimary
        }
        val items = xmp?.container ?: emptyList()
        val primary = items.firstOrNull { it.semantic == "Primary" }
        val gain = items.firstOrNull { it.semantic == "GainMap" }
        val motion = items.firstOrNull { it.semantic == "MotionPhoto" }
        val primaryTail = (primary?.length ?: 0L) + (primary?.padding ?: 0L)

        var gainStart = -1L
        val gainLen = gain?.length ?: 0L
        if (gain != null && gainLen > 0) {
            val byMpf = mpf?.entries?.getOrNull(1)
            gainStart = if (byMpf != null && mpf != null && byMpf.size == gainLen) {
                mpf.tiffOffset + byMpf.offset
            } else {
                primaryEnd + primaryTail
            }
        }

        var videoStart = -1L
        val videoLen = motion?.length ?: 0L
        if (motion != null && videoLen > 0) {
            videoStart = if (gainStart >= 0) gainStart + gainLen else primaryEnd + primaryTail
        }
        val videoOk = videoStart >= 0 && videoLen > 0 && videoStart + videoLen == fileSize
        if (motion != null && videoLen > 0 && !videoOk) {
            warnings.add("MotionPhoto 长度链不闭合：videoStart=$videoStart len=$videoLen fileSize=$fileSize")
        }
        return LocatedItems(primaryEnd, gainStart, gainLen, videoStart, videoLen, videoOk, warnings)
    }

    private fun classify(
        xmp: ParsedXmp?,
        mpf: MpfInfo?,
        loc: LocatedItems,
        liveId: String?,
        mp4Id: String?,
        maxGain: Float?,
        hasMask: Boolean,
    ): Flavor {
        val hdrgm = xmp?.hdrgmVersion != null
        val hasGainItem = xmp?.container?.any { it.semantic == "GainMap" } == true
        val hasMotionItem = xmp?.container?.any { it.semantic == "MotionPhoto" } == true
        val isHdr = (maxGain != null && maxGain > 0f) || hasMask
        return when {
            hdrgm && hasMotionItem && loc.videoOk -> Flavor.ULTRA_HDR_MOTION
            hdrgm || (mpf != null && mpf.entries.size >= 2 && hasGainItem) -> Flavor.ULTRA_HDR
            xmp?.motionPhoto == true && hasMotionItem && loc.videoOk -> Flavor.MOTION_PHOTO
            liveId != null || mp4Id != null -> if (isHdr) Flavor.VIVO_LIVE_HDR else Flavor.VIVO_LIVE
            maxGain != null || hasMask -> Flavor.VIVO_HDR
            else -> Flavor.PLAIN
        }
    }

    /**
     * 相册编辑副本的尾块标记。
     *
     * 不能用 `version == 2200` 判断：2026 年底的相机原片（X100s Pro 新固件）也写 2200。
     * 相册编辑会留下 gallery 专用字段；相机原片里可能也有 gallery 字段（如 livephoto.edit.params、
     * livephoto.type、cloudgallery.modifyMd5Time），但这些不是编辑标志。
     */
    private val EDIT_KEYS = listOf(
        "com.vivo.gallery.editSource",
        "com.vivo.gallery.editedSourceInfo",
        "com.vivo.gallery.close.livephoto",
        "com.vivo.gallery.photo.original.image.path",
        "com.vivo.gallery.photo.original.video.path",
        "com.vivo.gallery.photo.base.image.path",
        "com.vivo.gallery.photo.base.video.path",
        "com.vivo.gallery.livephoto.original.image.path",
        "com.vivo.gallery.livephoto.original.video.path",
    )

    private fun isGalleryEdit(json: Map<String, String>): Boolean =
        EDIT_KEYS.any { !json[it].isNullOrEmpty() }

    private fun skipFor(
        flavor: Flavor,
        layoutOk: Boolean,
        editCopy: Boolean,
        video: File?,
        videoInfo: Mp4Info?,
        liveId: String?,
    ): SkipReason? {
        val vid = videoInfo?.livePhotoId
        return when {
            !layoutOk -> SkipReason.CORRUPT
            // 标准格式文件尾部是视频，VivoTail 可能读到视频里的 vivo JSON（例如正常实况视频也带
            // close.livephoto）；这类文件已经是目标格式，不应按编辑副本跳过。
            flavor.isStandard -> SkipReason.ALREADY_STANDARD
            editCopy -> SkipReason.EDIT_COPY
            video != null && liveId != null && vid != null && vid != liveId -> SkipReason.ID_MISMATCH
            video != null && videoInfo != null && !videoInfo.ok -> SkipReason.VIDEO_UNREADABLE
            video != null && videoInfo != null && videoInfo.durationMs > MAX_VIDEO_MS -> SkipReason.VIDEO_TOO_LONG
            flavor.hasMotion && video == null && !flavor.hasHdr -> SkipReason.NO_MOTION
            else -> null
        }
    }

    /** 完整解析（详情页 / 转换前）。不会抛异常。 */
    fun probe(jpg: File, video: File?): AssetReport {
        val warnings = ArrayList<String>()
        var flavor = Flavor.UNKNOWN
        var image = ImageInfo(0, 0, 0, 0, 1, null)
        var videoInfo: VideoInfo? = null
        var xmpInfo: XmpInfo? = null
        var mpfEntries: List<MpfEntry> = emptyList()
        var vivoInfo: VivoInfo? = null
        var segments: List<SegmentInfo> = emptyList()
        var primaryEnd = 0L
        var fileSize = 0L
        var skip: SkipReason? = null
        try {
            fileSize = jpg.length()
            val layout = Jpeg.scan(jpg)
            segments = layout.segments.map {
                SegmentInfo(it.marker, it.name, it.offset, (it.end - it.offset).toInt(), it.note)
            }
            val sof = layout.sof
            image = ImageInfo(
                sof?.width ?: 0,
                sof?.height ?: 0,
                sof?.bits ?: 0,
                sof?.components ?: 0,
                Jpeg.exifOrientation(jpg, layout),
                Jpeg.iccName(jpg, layout),
            )
            val xmp = Xmp.parse(jpg, layout)
            val mpf = Mpf.parse(jpg, layout)
            mpfEntries = mpf?.entries ?: emptyList()
            xmpInfo = xmp?.let {
                XmpInfo(
                    it.motionPhoto,
                    it.motionPhotoVersion,
                    it.presentationTimestampUs,
                    it.hdrgmVersion,
                    it.container,
                    it.vendorNamespaces,
                    it.raw,
                )
            }
            val loc = locate(layout.eoiEnd, xmp, mpf, fileSize)
            warnings.addAll(loc.warnings)
            primaryEnd = if (loc.primaryEnd > 0) loc.primaryEnd else fileSize
            val tail = if (layout.ok && layout.eoiEnd in 0 until fileSize) {
                VivoTail.parse(jpg, layout.eoiEnd)
            } else {
                null
            }
            val json = tail?.json?.let { JsonLite.parseObject(it) } ?: emptyMap()
            val liveId = json["com.android.camera.livephoto"]
            val maxGain = JsonLite.floatOf(json["com.vivo.xdr.maxGain"])
            val version = JsonLite.intOf(json["version"])
            val editSource = json["com.vivo.gallery.editSource"]
            val editCopy = isGalleryEdit(json)
            val mp4 = video?.let { Mp4.parse(it) }
            videoInfo = mp4?.let {
                VideoInfo(
                    it.codec, it.hasAudio, it.durationMs, it.width, it.height,
                    it.fullRange, it.primaries, it.transfer, it.matrix, it.sizeBytes,
                )
            }
            flavor = classify(xmp, mpf, loc, liveId, mp4?.livePhotoId, maxGain, tail?.hasMask == true)
            vivoInfo = tail?.let {
                VivoInfo(
                    json = it.json ?: "",
                    livePhotoId = liveId,
                    maxGain = maxGain,
                    androidHdr = JsonLite.longOf(json["com.android.camera.hdr"]),
                    version = version,
                    editSource = editSource,
                    originalImagePath = json["com.vivo.gallery.photo.original.image.path"],
                    maskBytes = if (it.hasMask) it.maskBytes else null,
                    tailBytes = it.tailBytes,
                    streaminfo = it.streaminfo,
                    cameralbumId = it.cameralbumId,
                )
            }
            skip = skipFor(flavor, layout.ok, editCopy, video, mp4, liveId)
            if (!layout.ok) warnings.add("JPEG 结构异常：" + (layout.error ?: "未知"))
        } catch (t: Throwable) {
            warnings.add("解析失败：" + (t.message ?: t.javaClass.simpleName))
            flavor = Flavor.UNKNOWN
            skip = SkipReason.CORRUPT
        }
        return AssetReport(
            jpg, video, flavor, image, videoInfo, xmpInfo, mpfEntries, vivoInfo,
            segments, primaryEnd, fileSize, skip, warnings,
        )
    }

    /**
     * 轻量探测（扫描目录用）：只读 JPEG 头部 + 文件尾，不做整文件 EOI 扫描。
     * 标准格式下用 MPF 主图长度或「视频起点前两个字节是不是 EOI」来 O(1) 定位主图结束。
     * 配对视频只走 box 头（拿实况 ID、时长），不读采样表。
     */
    fun quick(jpg: File, video: File? = null): QuickProbe {
        try {
            val fileSize = jpg.length()
            val layout = Jpeg.scan(jpg, 0L, -1L, true)
            val xmp = Xmp.parse(jpg, layout)
            val mpf = Mpf.parse(jpg, layout)
            var primaryEnd = -1L
            val mpfPrimary = mpf?.entries?.firstOrNull()?.size ?: -1L
            if (mpfPrimary in 1..fileSize) primaryEnd = mpfPrimary
            val items = xmp?.container ?: emptyList()
            val motionItem = items.firstOrNull { it.semantic == "MotionPhoto" }
            val gainItem = items.firstOrNull { it.semantic == "GainMap" }
            val claimsStandard = xmp?.hdrgmVersion != null || motionItem != null || gainItem != null
            if (primaryEnd < 0 && motionItem != null) {
                val primaryItem = items.firstOrNull { it.semantic == "Primary" }
                if ((primaryItem?.length ?: 0L) == 0L) {
                    val cand = fileSize - (gainItem?.length ?: 0L) - motionItem.length
                    if (cand >= 2) {
                        val b = Io.readAt(jpg, cand - 2, 2)
                        if (b.size == 2 && b[0] == 0xFF.toByte() && b[1] == 0xD9.toByte()) primaryEnd = cand
                    }
                }
            }
            if (primaryEnd < 0 && claimsStandard) {
                val full = Jpeg.scan(jpg)
                if (full.ok) primaryEnd = full.eoiEnd
            }
            if (primaryEnd < 0) primaryEnd = fileSize
            val loc = locate(primaryEnd, xmp, mpf, fileSize)
            val peek = VivoTail.peek(jpg, fileSize)
            val liveId = peek.json["com.android.camera.livephoto"]
            val maxGain = JsonLite.floatOf(peek.json["com.vivo.xdr.maxGain"])
            val version = JsonLite.intOf(peek.json["version"])
            val editSource = peek.json["com.vivo.gallery.editSource"]
            val editCopy = isGalleryEdit(peek.json)
            val mp4 = video?.let { Mp4.parse(it, withSampleTable = false) }
            val flavor = classify(xmp, mpf, loc, liveId, mp4?.livePhotoId, maxGain, peek.hasMask)
            val skip = skipFor(flavor, layout.ok, editCopy, video, mp4, liveId)
            val sof = layout.sof
            return QuickProbe(
                flavor, sof?.width ?: 0, sof?.height ?: 0, liveId, maxGain, peek.hasMask, skip,
                mp4?.durationMs, mp4?.codec, mp4?.fullRange,
            )
        } catch (t: Throwable) {
            return QuickProbe(Flavor.UNKNOWN, 0, 0, null, null, false, SkipReason.CORRUPT)
        }
    }
}
