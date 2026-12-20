package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 核心入口。实现见同包下的各个文件：
 * 解析 → 统一模型 → 序列化，所有转换都不在字节层直接改写。
 */
object LiveBridge {

    /** 解析一张照片（及其配对视频）的完整信息。不会抛异常；无法解析时 flavor = [Flavor.UNKNOWN]。 */
    fun probe(jpg: File, video: File? = null): AssetReport = Probe.probe(jpg, video)

    /**
     * 轻量识别一张照片（及其配对视频），给扫描用。
     * 只读文件头尾，不做整文件 EOI 扫描；识别结果与 [probe] 一致，转换前会再完整解析一次。
     */
    fun scanItem(jpg: File, video: File? = null): ScanItem {
        val q = Probe.quick(jpg, video)
        return ScanItem(
            file = jpg, video = video, flavor = q.flavor,
            width = q.width, height = q.height, sizeBytes = jpg.length(),
            dateModified = jpg.lastModified(), livePhotoId = q.liveId, maxGain = q.maxGain,
            hasMask = q.hasMask, videoDurationMs = q.videoDurationMs, videoCodec = q.videoCodec,
            videoFullRange = q.videoFullRange, skip = q.skip,
        )
    }

    /**
     * 扫描目录：配对 JPG + MP4，识别每张照片的形态。
     * 只读文件头尾，不解码像素。孤立 MP4 不会出现在结果里。
     */
    fun scan(dir: File, onProgress: ((done: Int, total: Int) -> Unit)? = null): List<ScanItem> {
        val jpgs = dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".jpg") }?.sortedBy { it.name } ?: return emptyList()
        val mp4s = HashMap<String, File>()
        dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".mp4") }?.forEach { f ->
            mp4s[f.nameWithoutExtension] = f
        }
        val out = ArrayList<ScanItem>(jpgs.size)
        jpgs.forEachIndexed { i, jpg ->
            val video = mp4s[jpg.nameWithoutExtension]
            out.add(scanItem(jpg, video))
            onProgress?.invoke(i + 1, jpgs.size)
        }
        return out
    }

    /** 输出文件名（不含目录）。 */
    fun outputName(item: ScanItem, target: Target): String = Converter.outputName(item, target)

    /**
     * 转换。输出先写到 [outDir] 里的临时文件，fsync 后改名；绝不改动源文件。
     * 需要增益图时必须提供 [decoder]。FULL 校验会再转一次做回归比较。
     */
    fun convert(
        item: ScanItem,
        outDir: File,
        options: ConvertOptions,
        decoder: PixelDecoder? = null,
        onProgress: ((Stage, Float) -> Unit)? = null,
    ): ConvertResult {
        val first = Converter.convert(item, outDir, options, decoder, onProgress)
        if (!first.ok || options.verify != VerifyLevel.FULL || options.target == Target.VIVO_PAIR) return first
        // 回归：再转一次到临时目录，比较字节
        val regressDir = File(outDir, ".regress").apply { mkdirs() }
        try {
            val second = Converter.convert(item, regressDir, options.copy(verify = VerifyLevel.FAST), decoder, null)
            val same = second.ok && second.outputs.size == first.outputs.size &&
                first.outputs.zip(second.outputs).all { (a, b) -> Io.sameContent(a, b) }
            val checks = first.checks + CheckResult(CheckKind.REGRESSION, same, if (same) "两次转换字节一致" else "两次转换结果不一致")
            return if (same) first.copy(checks = checks)
            else {
                first.outputs.forEach { it.delete() }
                first.copy(ok = false, outputs = emptyList(), checks = checks, message = "回归校验未通过")
            }
        } finally {
            Io.deleteRecursively(regressDir)
        }
    }

    /**
     * 由主图（缩略）和高光蒙版合成增益图。base 与 mask 需已缩放到同一尺寸。
     * 返回的 jpeg 是单通道（灰度）基线 JPEG，自带 hdrgm XMP。
     */
    fun synthesizeGainMap(
        base: RasterImage,
        mask: RasterImage?,
        maxGain: Float,
        params: HdrParams,
        onProgress: ((Float) -> Unit)? = null,
    ): GainMapResult = GainMap.synthesize(base, mask, maxGain, params, onProgress)

    /** 从标准格式文件里取出增益图 JPEG 字节；没有则返回 null。 */
    fun extractGainMap(file: File): ByteArray? {
        val layout = Jpeg.scan(file)
        if (!layout.ok) return null
        val xmp = Xmp.parse(file, layout) ?: return null
        val loc = Probe.locate(layout.eoiEnd, xmp, Mpf.parse(file, layout), file.length())
        if (loc.gainMapStart < 0 || loc.gainMapLength <= 0) return null
        return Io.readAt(file, loc.gainMapStart, loc.gainMapLength.toInt())
    }

    /** 从标准格式文件里取出视频字节；没有则返回 null。 */
    fun extractVideo(file: File): ByteArray? {
        val layout = Jpeg.scan(file)
        if (!layout.ok) return null
        val xmp = Xmp.parse(file, layout) ?: return null
        val loc = Probe.locate(layout.eoiEnd, xmp, Mpf.parse(file, layout), file.length())
        if (!loc.videoOk) return null
        return Io.readAt(file, loc.videoStart, loc.videoLength.toInt())
    }

    /** 把标准格式里的内嵌视频流式写到文件，供播放器预览；没有视频或失败返回 false。 */
    fun extractVideoTo(file: File, dest: File): Boolean {
        val layout = Jpeg.scan(file)
        if (!layout.ok) return false
        val xmp = Xmp.parse(file, layout) ?: return false
        val loc = Probe.locate(layout.eoiEnd, xmp, Mpf.parse(file, layout), file.length())
        if (!loc.videoOk || loc.videoLength <= 0) return false
        val parent = dest.absoluteFile.parentFile ?: return false
        val tmp = File(parent, dest.name + ".part")
        return try {
            parent.mkdirs()
            FileOutputStream(tmp).use { fos ->
                FileInputStream(file).use { fis ->
                    val copied = Io.transfer(fis.channel, loc.videoStart, loc.videoLength, fos.channel)
                    if (copied != loc.videoLength) error("short copy")
                }
                fos.channel.force(true)
            }
            if (tmp.renameTo(dest)) {
                true
            } else {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
                true
            }
        } catch (_: Throwable) {
            tmp.delete()
            false
        }
    }

    /** 把增益图作用到主图上并压回可显示的 SDR（预览用）。 */
    fun renderHdrPreview(
        base: RasterImage,
        gainMap: RasterImage,
        spec: GainMapSpec,
        boostLog2: Float,
    ): RasterImage = GainMap.render(base, gainMap, spec, boostLog2)
}
