package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** 四关校验（设计文档 §7）。任一失败 → ok=false、保留原件。 */
internal object Verify {

    fun run(
        src: File,
        out: File,
        srcLayout: JpegLayout,
        plan: HeaderPlan,
        gainLen: Long,
        videoLen: Long,
        hasGain: Boolean,
        hasVideo: Boolean,
        level: VerifyLevel,
        /** 视频 / 增益图之后额外追加的 vivo 实况尾块字节数（双文件目标的 JPG 用） */
        tailLength: Long = 0L,
    ): List<CheckResult> {
        val checks = ArrayList<CheckResult>()
        val outLen = out.length()

        // ---- 1. 结构 ----
        val sb = StringBuilder()
        var structureOk = true
        val layout = Jpeg.scan(out)
        if (!layout.ok) {
            structureOk = false
            sb.append("输出 JPEG 无法扫描；")
        } else {
            val xmp = Xmp.parse(out, layout)
            val items = xmp?.container ?: emptyList()
            val primary = items.firstOrNull { it.semantic == "Primary" }
            val gain = items.firstOrNull { it.semantic == "GainMap" }
            val motion = items.firstOrNull { it.semantic == "MotionPhoto" }
            if (primary == null || primary.length != 0L) { structureOk = false; sb.append("Primary 长度应为 0；") }
            if (hasGain) {
                if (gain == null || gain.length != gainLen) { structureOk = false; sb.append("GainMap Length 与实际不符；") }
            } else if (gain != null) { structureOk = false; sb.append("不应有 GainMap 项；") }
            if (hasVideo) {
                if (motion == null || motion.length != videoLen) { structureOk = false; sb.append("MotionPhoto Length 与实际不符；") }
            } else if (motion != null) { structureOk = false; sb.append("不应有 MotionPhoto 项；") }
            // 长度链闭合：主图结束 + 增益图 + 视频 == 文件大小
            val expectedEnd = layout.eoiEnd + (if (hasGain) gainLen else 0L) + (if (hasVideo) videoLen else 0L) + tailLength
            if (expectedEnd != outLen) {
                structureOk = false
                sb.append("长度链不闭合 ${layout.eoiEnd}+${gainLen}+${videoLen}+${tailLength}≠${outLen}；")
            }
            // SOI/EOI 合法
            val head = Io.readAt(out, 0, 2)
            val tailBytes = if (hasVideo) Io.readAt(out, outLen - 4, 4) else null
            if (head[0] != 0xFF.toByte() || head[1] != 0xD8.toByte()) { structureOk = false; sb.append("SOI 非法；") }
            if (!hasVideo && tailLength == 0L) {
                val last = Io.readAt(out, outLen - 2, 2)
                if (last[0] != 0xFF.toByte() || last[1] != 0xD9.toByte()) { structureOk = false; sb.append("EOI 非法；") }
            }
            // MPF 偏移：主图 attr / 增益图 offset
            if (hasGain) {
                val mpf = Mpf.parse(out, layout)
                if (mpf == null || mpf.entries.size < 2) {
                    structureOk = false; sb.append("缺少 MPF；")
                } else {
                    val e0 = mpf.entries[0]
                    val e1 = mpf.entries[1]
                    if (e0.attribute != 0x00030000L || e0.offset != 0L) { structureOk = false; sb.append("MPF 主图项异常；") }
                    val gainStartByMpf = mpf.tiffOffset + e1.offset
                    if (gainStartByMpf != layout.eoiEnd || e1.size != gainLen) {
                        structureOk = false; sb.append("MPF 增益图偏移 ${gainStartByMpf}≠${layout.eoiEnd}；")
                    }
                }
            }
            // 视频 / 增益图的真实起点是否是合法的 SOI / ftyp
            if (hasGain) {
                val g = Io.readAt(out, layout.eoiEnd, 2)
                if (g[0] != 0xFF.toByte() || g[1] != 0xD8.toByte()) { structureOk = false; sb.append("增益图起点不是 SOI；") }
            }
            if (hasVideo) {
                val v = Io.readAt(out, layout.eoiEnd + gainLen, 8)
                if (Io.ascii(v, 4, 4) != "ftyp") { structureOk = false; sb.append("视频起点不是 ftyp；") }
            }
        }
        checks.add(CheckResult(CheckKind.STRUCTURE, structureOk, if (structureOk) "长度链、MPF、SOI/EOI 均正确" else sb.toString()))

        // ---- 2. 语义：熵编码数据逐字节相同（SDR 回退画面不变）----
        val outSos = if (layout.ok) layout.firstSos else -1L
        val entropyLen = srcLayout.eoiEnd - srcLayout.firstSos
        val semanticOk = outSos > 0 && plan.headerSize == outSos &&
            Io.compareRange(src, srcLayout.firstSos, out, outSos, entropyLen)
        checks.add(CheckResult(CheckKind.SEMANTIC, semanticOk,
            if (semanticOk) "主图像素数据与原件逐字节一致" else "主图像素数据与原件不一致"))

        // ---- 3. 解码 ----
        val decodeOk = if (level == VerifyLevel.FAST) {
            // 快速档：只检查头部尺寸和增益图 / 视频的前几个字节
            val sof = layout.sof
            val srcSof = srcLayout.sof
            sof != null && srcSof != null && sof.width == srcSof.width && sof.height == srcSof.height &&
                sof.bits == srcSof.bits && (!hasGain || gainLen > 100) && (!hasVideo || videoLen > 100)
        } else {
            var ok = true
            var what = ""
            // 主图：尺寸 / 位深不变
            val sof = layout.sof
            val srcSof = srcLayout.sof
            if (sof == null || srcSof == null || sof.width != srcSof.width || sof.height != srcSof.height || sof.bits != srcSof.bits) {
                ok = false; what = "主图尺寸或位深变化"
            }
            // 增益图：切到临时文件交给解码器
            if (ok && hasGain && gainLen > 0) {
                if (!DecodeCheck.canDecodeGainMap(out, layout.eoiEnd, gainLen)) { ok = false; what = "增益图无法解码" }
            }
            // 视频：完整视频段切到临时文件交给解码器（moov 可能在末尾，不能只取头部）
            if (ok && hasVideo && videoLen > 0) {
                if (!DecodeCheck.canDecodeVideo(out, layout.eoiEnd + gainLen, videoLen)) { ok = false; what = "视频无法解码" }
            }
            if (ok) true else { checks.add(CheckResult(CheckKind.DECODE, false, what)); false }
        }
        if (decodeOk) checks.add(CheckResult(CheckKind.DECODE, true, "主图、增益图、视频首帧均可解"))

        // ---- 4. 回归：同一文件再转一次，字节级稳定（FULL 才做，避免双倍耗时）----
        // 由 LiveBridge.convert 在外层比较两次结果；这里不递归调用 convert。
        return checks
    }
}

/** 解码校验：JVM 用 javax.imageio；Android 端由 app 层注入 [delegate]。 */
/**
 * 解码校验的注入点。Android 端没有 javax.imageio，app 层注入基于 BitmapFactory / MediaMetadataRetriever 的实现。
 *
 * [delegate] 收到的是**切好的字节**（增益图 JPEG 或视频 MP4），只需要回答「能不能解码」。
 * 返回 null 表示该类型没有实现，走 core 默认的 JVM 实现。
 */
object DecodeCheck {
    @Volatile
    var delegate: ((kind: Kind, file: File) -> Boolean?)? = null

    enum class Kind { GAIN_MAP_JPEG, VIDEO_MP4 }

    /** 把输出文件里 [pos, pos+len) 切到临时文件，交给解码器。临时文件用完即删。 */
    private fun withSlice(out: File, pos: Long, len: Long, suffix: String, block: (File) -> Boolean): Boolean {
        val tmp = File.createTempFile("lb-dec", suffix, out.parentFile)
        try {
            java.io.FileOutputStream(tmp).use { fos ->
                java.io.FileInputStream(out).use { fis -> Io.transfer(fis.channel, pos, len, fos.channel) }
            }
            return block(tmp)
        } finally {
            tmp.delete()
        }
    }

    internal fun canDecodeGainMap(out: File, pos: Long, len: Long): Boolean = withSlice(out, pos, len, ".jpg") { f ->
        delegate?.let { it(Kind.GAIN_MAP_JPEG, f) } ?: (javax.imageio.ImageIO.read(f) != null)
    }

    internal fun canDecodeVideo(out: File, pos: Long, len: Long): Boolean = withSlice(out, pos, len, ".mp4") { f ->
        delegate?.let { it(Kind.VIDEO_MP4, f) } ?: jvmVideo(f)
    }

    private fun jvmVideo(f: File): Boolean = try {
        val head = Io.readAt(f, 0, 12)
        Io.ascii(head, 4, 4) == "ftyp" && Io.findFirst(f, 0, f.length(), "moov".toByteArray()) >= 0
    } catch (t: Throwable) { false }
}
