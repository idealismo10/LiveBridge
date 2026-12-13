package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel

/** JPEG 头部的一个段（offset 指向第一个 0xFF，end 是下一段起点）。 */
internal class JpegSegment(
    val marker: Int,
    val name: String,
    val offset: Long,
    val end: Long,
    val note: String?,
) {
    val length: Long get() = end - offset
}

internal class JpegSof(val marker: Int, val width: Int, val height: Int, val bits: Int, val components: Int)

/**
 * 一个 JPEG 的结构扫描结果。
 *
 * @param segments 第一个 SOS 之前的所有段（按文件顺序）
 * @param firstSos 第一个 SOS 的偏移；没有为 -1
 * @param eoiEnd EOI 之后的偏移（即主图结束位置）；没找到为 -1
 */
internal class JpegLayout(
    val soi: Long,
    val segments: List<JpegSegment>,
    val firstSos: Long,
    val eoiEnd: Long,
    val sof: JpegSof?,
    val sosCount: Int,
    val ok: Boolean,
    val error: String?,
)

/** 头部重建的一段：要么从源文件拷 [srcOffset, srcOffset+length)，要么写字面量。 */
internal class HeaderPiece(val srcOffset: Long, val length: Long, val literal: ByteArray?)

/** 头部重建方案。headerSize 是输出里第一个 SOS 之前的字节数（含 SOI）。 */
internal class HeaderPlan(
    val pieces: List<HeaderPiece>,
    val headerSize: Long,
    val xmpOutOffset: Long,
    val mpfOutOffset: Long,
    val mpfTiffOffset: Long,
    val mpfLiteral: ByteArray?,
)

internal object Jpeg {

    fun markerName(m: Int): String = when {
        m == 0xD8 -> "SOI"
        m == 0xD9 -> "EOI"
        m == 0xDA -> "SOS"
        m == 0xDB -> "DQT"
        m == 0xC4 -> "DHT"
        m == 0xDD -> "DRI"
        m == 0xFE -> "COM"
        m == 0x01 -> "TEM"
        m in 0xD0..0xD7 -> "RST" + (m - 0xD0)
        m in 0xC0..0xCF -> "SOF" + (m - 0xC0)
        m in 0xE0..0xEF -> "APP" + (m - 0xE0)
        else -> "0x%02X".format(m)
    }

    private fun isSof(m: Int): Boolean = m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC

    /**
     * 从 [start] 处的 SOI 开始正向扫描 JPEG 结构。
     *
     * - 只在 SOS 之前走 marker，每个段只读头部（大段不解码）；
     * - 熵编码数据里跳过 FF00 填充、RSTn 和 FF 填充字节，正向找 EOI；
     * - 支持多 SOS（渐进式）；**绝不从文件尾反扫**。
     *
     * @param stopAtSos true 时在第一个 SOS 处停下（只读头部）
     */
    fun scan(file: File, start: Long = 0L, limit: Long = -1L, stopAtSos: Boolean = false): JpegLayout {
        FileInputStream(file).use { fis ->
            val ch = fis.channel
            val fileSize = ch.size()
            val end = if (limit < 0 || limit > fileSize) fileSize else limit
            var pos = start
            val head = Io.readAt(ch, pos, 2)
            if (head.size < 2 || head[0] != 0xFF.toByte() || head[1] != 0xD8.toByte()) {
                return JpegLayout(start, emptyList(), -1L, -1L, null, 0, false, "no SOI at $start")
            }
            pos += 2
            val segs = ArrayList<JpegSegment>()
            var sof: JpegSof? = null
            var firstSos = -1L
            var sosCount = 0
            var error: String? = null
            var eoiEnd = -1L
            var done = false
            while (pos < end && !done) {
                val mh = Io.readAt(ch, pos, 16)
                if (mh.isEmpty()) {
                    error = "truncated at $pos"
                    break
                }
                if (mh[0] != 0xFF.toByte()) {
                    error = "no marker at $pos"
                    break
                }
                var mi = 1
                while (mi < mh.size && mh[mi] == 0xFF.toByte()) mi++
                if (mi >= mh.size) {
                    pos += mi
                    continue
                }
                val marker = mh[mi].toInt() and 0xFF
                if (marker == 0xD9) {
                    eoiEnd = pos + mi + 1
                    done = true
                    break
                }
                if (marker == 0x01 || marker in 0xD0..0xD7) {
                    pos += mi + 1
                    continue
                }
                if (mi + 2 >= mh.size) {
                    error = "truncated marker length at $pos"
                    break
                }
                val len = Io.u16(mh, mi + 1)
                if (len < 2) {
                    error = "bad segment length $len at $pos"
                    break
                }
                val segEnd = pos + mi + 1 + len
                if (segEnd > end) {
                    error = "segment overruns at $pos"
                    break
                }
                if (marker == 0xDA) {
                    sosCount++
                    if (firstSos < 0) {
                        firstSos = pos
                        if (stopAtSos) {
                            done = true
                            break
                        }
                    }
                    val next = scanEntropy(ch, segEnd, end)
                    if (next < 0) {
                        error = "no marker after entropy data at $segEnd"
                        break
                    }
                    pos = next
                    continue
                }
                if (firstSos < 0) {
                    val note = describe(ch, marker, pos + mi + 3, len - 2)
                    segs.add(JpegSegment(marker, markerName(marker), pos, segEnd, note))
                }
                if (isSof(marker)) {
                    val body = Io.readAt(ch, pos + mi + 3, minOf(len - 2, 16))
                    if (body.size >= 6) {
                        sof = JpegSof(marker, Io.u16(body, 3), Io.u16(body, 1), Io.u8(body, 0), Io.u8(body, 5))
                    }
                }
                pos = segEnd
            }
            if (!done && error == null) error = "unexpected end of JPEG at $pos"
            val ok = error == null && (eoiEnd > 0 || (stopAtSos && firstSos >= 0))
            return JpegLayout(start, segs, firstSos, eoiEnd, sof, sosCount, ok, error)
        }
    }

    /** 扫熵编码数据，返回下一个真正的 marker 的 0xFF 位置；到头都没有返回 -1。 */
    private fun scanEntropy(ch: FileChannel, from: Long, end: Long): Long {
        var pos = from
        val buf = ByteArray(Io.CHUNK)
        while (pos < end) {
            val n = Io.readInto(ch, pos, buf, end)
            if (n <= 0) return -1
            var i = 0
            var restart = false
            while (i < n) {
                if (buf[i] != 0xFF.toByte()) {
                    i++
                    continue
                }
                if (i + 1 >= n) {
                    if (pos + n >= end) return -1
                    // FF 落在块尾：把这个 FF 留给下一轮重新读
                    pos += i
                    restart = true
                    break
                }
                val m = buf[i + 1].toInt() and 0xFF
                if (m == 0x00 || m in 0xD0..0xD7 || m == 0xFF) {
                    i += if (m == 0xFF) 1 else 2
                } else {
                    return pos + i
                }
            }
            if (!restart) pos += n
        }
        return -1
    }

    private fun describe(ch: FileChannel, marker: Int, payloadAt: Long, payloadLen: Int): String? {
        if (payloadLen <= 0) return null
        val b = Io.readAt(ch, payloadAt, minOf(payloadLen, 64))
        return when {
            marker == 0xE1 && Io.match(b, 0, "Exif\u0000\u0000") -> "Exif"
            marker == 0xE1 && Io.match(b, 0, Xmp.SIG_STD) -> "XMP"
            marker == 0xE1 && Io.match(b, 0, Xmp.SIG_EXT) -> "XMP ext"
            marker == 0xE2 && Io.match(b, 0, "ICC_PROFILE\u0000") -> "ICC"
            marker == 0xE2 && Io.match(b, 0, "MPF\u0000") -> "MPF"
            marker == 0xE0 && Io.match(b, 0, "JFIF\u0000") -> "JFIF"
            marker in 0xE0..0xEF -> asciiText(b)
            else -> null
        }
    }

    private fun asciiText(b: ByteArray): String {
        val sb = StringBuilder()
        for (i in 0 until minOf(b.size, 40)) {
            val c = b[i].toInt() and 0xFF
            if (c < 0x20 || c > 0x7E) break
            sb.append(c.toChar())
        }
        return sb.toString()
    }

    // ---------- Exif / ICC ----------

    fun exifOrientation(file: File, layout: JpegLayout): Int {
        val seg = layout.segments.firstOrNull { it.note == "Exif" } ?: return 1
        val tiffAt = seg.offset + 4 + 6
        val buf = Io.readAt(file, tiffAt, minOf((seg.end - tiffAt).toInt(), 128 * 1024))
        if (buf.size < 8) return 1
        val little = buf[0] == 'I'.code.toByte() && buf[1] == 'I'.code.toByte()
        val big = buf[0] == 'M'.code.toByte() && buf[1] == 'M'.code.toByte()
        if (!little && !big) return 1
        val magic = if (little) Io.le16(buf, 2) else Io.u16(buf, 2)
        if (magic != 42) return 1
        val ifd = (if (little) Io.le32(buf, 4) else Io.u32(buf, 4)).toInt()
        if (ifd < 8 || ifd + 2 > buf.size) return 1
        val n = if (little) Io.le16(buf, ifd) else Io.u16(buf, ifd)
        for (i in 0 until n) {
            val e = ifd + 2 + i * 12
            if (e + 12 > buf.size) break
            val tag = if (little) Io.le16(buf, e) else Io.u16(buf, e)
            if (tag == 0x0112) {
                val v = if (little) Io.le16(buf, e + 8) else Io.u16(buf, e + 8)
                return if (v in 1..8) v else 1
            }
        }
        return 1
    }

    fun iccName(file: File, layout: JpegLayout): String? {
        val seg = layout.segments.firstOrNull { it.note == "ICC" } ?: return null
        val at = seg.offset + 4 + 14
        val buf = Io.readAt(file, at, minOf((seg.end - at).toInt(), 64 * 1024))
        if (buf.size < 132) return null
        val count = Io.u32(buf, 128).toInt()
        for (i in 0 until count) {
            val e = 132 + i * 12
            if (e + 12 > buf.size) break
            if (Io.ascii(buf, e, 4) != "desc") continue
            val off = Io.u32(buf, e + 4).toInt()
            val size = Io.u32(buf, e + 8).toInt()
            if (off < 0 || size < 12 || off + size > buf.size) continue
            val type = Io.ascii(buf, off, 4)
            var name: String? = null
            if (type == "desc") {
                val len = Io.u32(buf, off + 8).toInt()
                name = Io.ascii(buf, off + 12, minOf(len, size - 12).coerceAtLeast(0)).trimEnd('\u0000').trim()
            } else if (type == "mluc") {
                val cnt = Io.u32(buf, off + 8).toInt()
                if (cnt >= 1 && off + 28 <= buf.size) {
                    val l = Io.u32(buf, off + 20).toInt()
                    val o = Io.u32(buf, off + 24).toInt()
                    if (off + o + l <= buf.size) name = Io.utf16be(buf, off + o, l).trim()
                }
            }
            if (name != null) return name
        }
        return null
    }

    // ---------- 头部重建 ----------

    /**
     * 生成头部重建方案：原段顺序回放，插入或替换 XMP APP1 和 MPF APP2。
     *
     * @param newXmp 完整的新 XMP 段（FF E1 + 长度 + 签名 + XML），null 表示不写
     * @param mpfSegmentSize 新 MPF 段的字节数（0 表示不写）；内容由调用方在拿到
     *        [HeaderPlan.mpfTiffOffset] 之后填进 [HeaderPlan.mpfLiteral]
     * @param dropOldXmp / dropOldMpf 是否丢弃源文件里已有的 XMP / MPF 段
     */
    fun plan(
        layout: JpegLayout,
        newXmp: ByteArray?,
        mpfSegmentSize: Int,
        dropOldXmp: Boolean = true,
        dropOldMpf: Boolean = true,
    ): HeaderPlan {
        val pieces = ArrayList<HeaderPiece>()
        var out = 0L
        pieces.add(HeaderPiece(layout.soi, 2L, null))
        out += 2
        val segs = layout.segments
        val exifIdx = segs.indexOfFirst { it.note == "Exif" }
        val insertAt = if (exifIdx >= 0) exifIdx + 1 else 0
        val mpfLit = if (mpfSegmentSize > 0) ByteArray(mpfSegmentSize) else null
        var xmpOut = -1L
        var mpfOut = -1L

        fun addInserted() {
            if (newXmp != null) {
                pieces.add(HeaderPiece(0L, newXmp.size.toLong(), newXmp))
                xmpOut = out
                out += newXmp.size
            }
            if (mpfLit != null) {
                pieces.add(HeaderPiece(0L, mpfLit.size.toLong(), mpfLit))
                mpfOut = out
                out += mpfLit.size
            }
        }

        for (i in segs.indices) {
            if (i == insertAt) addInserted()
            val s = segs[i]
            if (dropOldXmp && (s.note == "XMP" || s.note == "XMP ext")) continue
            if (dropOldMpf && s.note == "MPF") continue
            val len = s.end - s.offset
            pieces.add(HeaderPiece(s.offset, len, null))
            out += len
        }
        if (insertAt >= segs.size) addInserted()
        return HeaderPlan(pieces, out, xmpOut, mpfOut, if (mpfOut >= 0) mpfOut + 8 else -1L, mpfLit)
    }

    /** 按方案把头部写到 dst 的当前位置。 */
    fun writeHeader(src: File, plan: HeaderPlan, dst: FileChannel) {
        FileInputStream(src).use { fis ->
            val ch = fis.channel
            for (p in plan.pieces) {
                if (p.literal != null) {
                    Io.writeAll(dst, p.literal)
                } else {
                    val n = Io.transfer(ch, p.srcOffset, p.length, dst)
                    if (n != p.length) throw IllegalStateException("short copy: $n != ${p.length}")
                }
            }
        }
    }
}
