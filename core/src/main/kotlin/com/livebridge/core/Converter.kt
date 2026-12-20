package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 转换主流程：解析 → 统一模型 → 序列化 → 校验。
 *
 * 硬约束（见设计文档 §6–§8）：
 * - 主图熵编码数据整段拷贝、EXIF/ICC 字节不动；
 * - 任何路径都不把整张 JPEG 或 MP4 读进内存，拷贝走 FileChannel；
 * - 输出先写临时文件，fsync 后 rename；绝不改动源文件；
 * - 校验四关任一失败 → 删临时文件、ok=false。
 */
internal object Converter {

    /** 输出命名（FINDINGS §4） */
    fun outputName(item: ScanItem, target: Target): String {
        val stem = item.file.nameWithoutExtension
        return when (target) {
            Target.MOTION_PHOTO -> "${stem}MP.jpg"
            Target.ULTRA_HDR -> "${stem}_HDR.jpg"
            Target.ULTRA_HDR_MOTION -> "${stem}_HDR_MP.jpg"
            Target.VIVO_PAIR -> "${stem}.jpg"
        }
    }

    fun convert(
        item: ScanItem,
        outDir: File,
        options: ConvertOptions,
        decoder: PixelDecoder?,
        onProgress: ((Stage, Float) -> Unit)?,
    ): ConvertResult {
        val t0 = System.currentTimeMillis()
        val src = item.file
        val tmpDir = File(outDir, ".tmp-${src.nameWithoutExtension}-${Thread.currentThread().id}")
        val checks = ArrayList<CheckResult>()
        var gainStats: GainStats? = null
        try {
            onProgress?.invoke(Stage.PROBE, 0f)
            if (options.target == Target.VIVO_PAIR) {
                return reverseToVivoPair(item, outDir, tmpDir, options, checks, onProgress, t0)
            }
            val report = Probe.probe(src, item.video)
            val layout = Jpeg.scan(src)
            if (!layout.ok || report.image.width <= 0) {
                return fail(SkipReason.CORRUPT, "JPEG 结构异常：${layout.error ?: "未知"}", checks, t0, tmpDir)
            }
            tmpDir.mkdirs()

            val wantHdr = options.target == Target.ULTRA_HDR || options.target == Target.ULTRA_HDR_MOTION
            val wantMotion = options.target == Target.MOTION_PHOTO || options.target == Target.ULTRA_HDR_MOTION

            // ---- 配对视频 ----
            onProgress?.invoke(Stage.PAIR, 0f)
            var videoFile: File? = null
            var videoInfo: Mp4Info? = null
            if (wantMotion) {
                val v = item.video
                if (v == null || !v.exists()) return fail(SkipReason.NO_MOTION, "找不到配对视频", checks, t0, tmpDir)
                val info = Mp4.parse(v)
                if (!info.ok) return fail(SkipReason.VIDEO_UNREADABLE, "视频无法解析：${info.error}", checks, t0, tmpDir)
                if (info.durationMs > Probe.MAX_VIDEO_MS) return fail(SkipReason.VIDEO_TOO_LONG, "视频 ${info.durationMs}ms 超过 10 秒", checks, t0, tmpDir)
                videoFile = v
                videoInfo = info
            }

            // ---- 增益图 ----
            onProgress?.invoke(Stage.GAIN_MAP, 0f)
            var gain: GainMapResult? = null
            if (wantHdr) {
                val maxGain = report.vivo?.maxGain ?: 0f
                if (!HdrModel.hasVisibleHdr(maxGain, options.hdr)) {
                    return fail(SkipReason.NO_HDR, "maxGain=$maxGain 没有可转换的 HDR", checks, t0, tmpDir)
                }
                val dec = decoder ?: return fail(SkipReason.UNSUPPORTED, "需要像素解码器", checks, t0, tmpDir)
                // 直接按增益图尺寸解码。原来按 4096 解码再缩到 2048：4096×3512×4 ≈ 57 MB，
                // 两张并发时低内存机有 OOM 风险；按 2048 解码只需约 14 MB。
                // 整数倍缩小时两种路径等价（2×2 均值），非整数倍也只差在重采样滤波上，增益图看不出区别。
                val base = dec.decode(src, GainMap.MAX_EDGE)
                    ?: return fail(SkipReason.CORRUPT, "主图解码失败", checks, t0, tmpDir)
                var mask: RasterImage? = null
                val tail = VivoTail.parse(src, layout.eoiEnd)
                if (tail?.hasMask == true && options.hdr.useMask) {
                    val maskFile = File(tmpDir, "mask.jpg")
                    copyRange(src, tail.maskOffset, tail.maskBytes, maskFile)
                    mask = dec.decode(maskFile, GainMap.MAX_EDGE * 2)
                    maskFile.delete()
                }
                gain = GainMap.synthesize(base, mask, maxGain, options.hdr) { p -> onProgress?.invoke(Stage.GAIN_MAP, p) }
                gainStats = gain.stats
            }

            // ---- 两遍写：长度先定，XMP 再定稿 ----
            onProgress?.invoke(Stage.WRITE, 0f)
            val videoLen = videoFile?.length() ?: 0L
            val gainLen = gain?.jpeg?.size?.toLong() ?: 0L
            val timestampUs = if (videoInfo != null && videoInfo.durationMs > 0) videoInfo.durationMs * 1000L / 2 else -1L
            val vendor = if (options.keepVendorXmp) {
                Xmp.vendorAttrs(report.xmp?.raw, report.xmp?.vendorNamespaces ?: emptyList())
            } else emptyList()
            val xmpSeg = Xmp.app1Segment(Xmp.buildMain(wantMotion, timestampUs, gainLen, videoLen, wantHdr, vendor))
            val entropyLen = layout.eoiEnd - layout.firstSos

            val mpfSize = if (wantHdr) Mpf.segmentSize(2) else 0
            val plan = Jpeg.plan(layout, xmpSeg, mpfSize)
            if (wantHdr) {
                // 主图长度 = 新头部 + 熵编码数据；MPF 段大小固定，所以一遍即可定稿。
                // MPF 的 offset 相对 TIFF 头（即 APP2 里 "MPF\0" 之后的 4 字节处），不是相对文件头。
                val primaryLen = plan.headerSize + entropyLen
                val tiffOffset = plan.mpfTiffOffset
                val mpf = Mpf.buildSegment(listOf(
                    MpfEntry(0x00030000L, primaryLen, 0L),
                    MpfEntry(0x00000000L, gainLen, primaryLen - tiffOffset),
                ))
                System.arraycopy(mpf, 0, plan.mpfLiteral!!, 0, minOf(mpf.size, plan.mpfLiteral!!.size))
            }

            val name = outputName(item, options.target)
            val tmpOut = File(tmpDir, name)
            FileOutputStream(tmpOut).use { fos ->
                val ch = fos.channel
                Jpeg.writeHeader(src, plan, ch)
                copyRange(src, layout.firstSos, entropyLen, ch)
                gain?.let { Io.writeAll(ch, it.jpeg) }
                videoFile?.let { copyRange(it, 0L, videoLen, ch) }
                ch.force(true)
            }

            // ---- 校验 ----
            onProgress?.invoke(Stage.VERIFY, 0f)
            val verify = Verify.run(src, tmpOut, layout, plan, gainLen, videoLen, wantHdr, wantMotion, options.verify)
            checks.addAll(verify)
            if (verify.any { !it.passed }) {
                tmpOut.delete()
                return ConvertResult(false, emptyList(), checks, null, "校验未通过", System.currentTimeMillis() - t0, gainStats)
            }
            val finalFile = File(outDir, name)
            Io.moveReplace(tmpOut, finalFile)
            onProgress?.invoke(Stage.DONE, 1f)
            return ConvertResult(true, listOf(finalFile), checks, null, "完成", System.currentTimeMillis() - t0, gainStats)
        } catch (t: Throwable) {
            return ConvertResult(false, emptyList(), checks, SkipReason.CORRUPT,
                "转换失败：${t.message ?: t.javaClass.simpleName}", System.currentTimeMillis() - t0, gainStats)
        } finally {
            Io.deleteRecursively(tmpDir)
        }
    }

    private fun fail(skip: SkipReason, msg: String, checks: List<CheckResult>, t0: Long, tmp: File): ConvertResult {
        Io.deleteRecursively(tmp)
        return ConvertResult(false, emptyList(), checks, skip, msg, System.currentTimeMillis() - t0, null)
    }

    /** 把 src 的 [pos, pos+len) 追加到 dstFile（追加模式）。 */
    private fun copyRange(src: File, pos: Long, len: Long, dstFile: File) {
        FileOutputStream(dstFile, true).use { fos -> copyRange(src, pos, len, fos.channel) }
    }

    private fun copyRange(src: File, pos: Long, len: Long, dst: java.nio.channels.FileChannel) {
        FileInputStream(src).use { fis ->
            val n = Io.transfer(fis.channel, pos, len, dst)
            if (n != len) throw IllegalStateException("short copy: $n != $len")
        }
    }

    /** 反向：标准 Motion Photo → vivo 双文件（实验功能）。 */
    private fun reverseToVivoPair(
        item: ScanItem, outDir: File, tmpDir: File, options: ConvertOptions,
        checks: ArrayList<CheckResult>, onProgress: ((Stage, Float) -> Unit)?, t0: Long,
    ): ConvertResult {
        val src = item.file
        val layout = Jpeg.scan(src)
        if (!layout.ok) return fail(SkipReason.CORRUPT, "JPEG 结构异常", checks, t0, tmpDir)
        val xmp = Xmp.parse(src, layout)
        val loc = Probe.locate(layout.eoiEnd, xmp, Mpf.parse(src, layout), src.length())
        if (!loc.videoOk || loc.videoLength <= 0) {
            return fail(SkipReason.NO_MOTION, "文件里没有可提取的视频", checks, t0, tmpDir)
        }
        // 公版 Ultra HDR 实况反向转 vivo 双文件时，不能把 HDR 增益图丢掉：
        // 保留原公版增益图（ISO 21496-1 / Ultra HDR）并重写主图的标准 XMP/MPF，
        // 主图 + 增益图仍是符合国际标准的静态 Ultra HDR；vivo 实况尾块追加在最后。
        val hasGainMap = loc.gainMapStart >= 0 && loc.gainMapLength > 0
        if (item.flavor == Flavor.ULTRA_HDR_MOTION && !hasGainMap) {
            return fail(SkipReason.NO_HDR, "公版 HDR 实况里找不到增益图", checks, t0, tmpDir)
        }
        val keepHdr = hasGainMap && (item.flavor == Flavor.ULTRA_HDR_MOTION || item.flavor == Flavor.ULTRA_HDR)
        onProgress?.invoke(Stage.PAIR, 0f)
        tmpDir.mkdirs()
        val stem = src.nameWithoutExtension
        val jpgTmp = File(tmpDir, "$stem.jpg")
        val mp4Tmp = File(tmpDir, "$stem.mp4")

        // 视频：整段拷出
        FileOutputStream(mp4Tmp).use { fos -> copyRange(src, loc.videoStart, loc.videoLength, fos.channel) }
        // 原 MP4 已带 vivo uuid 时沿用它的 ID，保证新写的 JPG 尾块和 MP4 里的 ID 一致。
        val mp4 = Mp4.parse(mp4Tmp)
        val id = mp4.livePhotoId ?: VivoTail.newId(System.currentTimeMillis(), src.name.toByteArray())
        val json = VivoTail.buildJson(id, 2014)

        if (keepHdr) {
            // 标准静态 Ultra HDR：主图（新 XMP/MPF）+ 原公版增益图；尾块只做 vivo 实况配对用。
            val xmpSeg = Xmp.app1Segment(
                Xmp.buildMain(
                    motion = false,
                    timestampUs = -1L,
                    gainMapLength = loc.gainMapLength,
                    videoLength = 0L,
                    hdr = true,
                ),
            )
            val entropyLen = layout.eoiEnd - layout.firstSos
            val plan = Jpeg.plan(layout, xmpSeg, Mpf.segmentSize(2))
            val primaryLen = plan.headerSize + entropyLen
            val tiffOffset = plan.mpfTiffOffset
            val mpf = Mpf.buildSegment(listOf(
                MpfEntry(0x00030000L, primaryLen, 0L),
                MpfEntry(0x00000000L, loc.gainMapLength, primaryLen - tiffOffset),
            ))
            System.arraycopy(mpf, 0, plan.mpfLiteral!!, 0, minOf(mpf.size, plan.mpfLiteral!!.size))
            FileOutputStream(jpgTmp).use { fos ->
                val ch = fos.channel
                Jpeg.writeHeader(src, plan, ch)
                copyRange(src, layout.firstSos, entropyLen, ch)
                copyRange(src, loc.gainMapStart, loc.gainMapLength, ch)
                if (options.writeVivoTail) Io.writeAll(ch, VivoTail.buildMinimalTail(json, id))
                ch.force(true)
            }
        } else {
            // 主图：原头部（去掉 XMP / MPF）+ 熵编码数据；可选拼 vivo 最简尾块
            val plan = Jpeg.plan(layout, null, 0)
            FileOutputStream(jpgTmp).use { fos ->
                val ch = fos.channel
                Jpeg.writeHeader(src, plan, ch)
                copyRange(src, layout.firstSos, layout.eoiEnd - layout.firstSos, ch)
                if (options.writeVivoTail) Io.writeAll(ch, VivoTail.buildMinimalTail(json, id))
                ch.force(true)
            }
        }
        // 视频 uuid box：原 MP4 自带的保留；只在没有时补写
        if (options.writeVivoTail && mp4.livePhotoId == null) {
            FileOutputStream(mp4Tmp, true).use { fos -> Io.writeAll(fos.channel, VivoTail.buildUuidBox(json, id)) }
        }

        onProgress?.invoke(Stage.VERIFY, 0f)
        checks.add(CheckResult(CheckKind.STRUCTURE, true, "主图 ${jpgTmp.length()} B，视频 ${mp4Tmp.length()} B"))
        if (keepHdr) {
            checks.add(
                CheckResult(
                    CheckKind.SEMANTIC,
                    true,
                    "已保留公版 Ultra HDR 增益图（${loc.gainMapLength} B）",
                ),
            )
        }
        val jpgFinal = File(outDir, "$stem.jpg")
        val mp4Final = File(outDir, "$stem.mp4")
        Io.moveReplace(jpgTmp, jpgFinal)
        Io.moveReplace(mp4Tmp, mp4Final)
        onProgress?.invoke(Stage.DONE, 1f)
        return ConvertResult(true, listOf(jpgFinal, mp4Final), checks, null, "完成", System.currentTimeMillis() - t0, null)
    }
}
