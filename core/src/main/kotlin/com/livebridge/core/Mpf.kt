package com.livebridge.core

import java.io.File

/** MPF 解析结果。tiffOffset 是文件里 TIFF 头（`MM`）的偏移，entry 的 offset 相对它。 */
internal class MpfInfo(
    val tiffOffset: Long,
    val entries: List<MpfEntry>,
    val version: String?,
    val numberOfImages: Int?,
)

/**
 * MPF（APP2，签名 `MPF\0` + TIFF 头）。
 *
 * - IFD0 三个标签：0xB000 MPFVersion、0xB001 NumberOfImages、0xB002 MP Entry；
 * - MP Entry 固定 16 字节且**始终大端**：attr u32 / size u32 / offset u32 / dep u16 ×2；
 * - offset 相对 TIFF 头起算（docs/FINDINGS §2）。
 */
internal object Mpf {

    private const val SIG = "MPF\u0000"

    /** 按 FINDINGS §2：主图 0x00030000，增益图 0x00000000。 */
    const val ATTR_PRIMARY = 0x00030000L
    const val ATTR_GAIN_MAP = 0x00000000L

    fun parse(file: File, layout: JpegLayout): MpfInfo? {
        val seg = layout.segments.firstOrNull { it.note == "MPF" } ?: return null
        val tiffAt = seg.offset + 4 + 4
        val size = (seg.end - tiffAt).toInt().coerceAtMost(256 * 1024)
        if (size < 8) return null
        val buf = Io.readAt(file, tiffAt, size)
        if (buf.size < 8) return null
        val little = buf[0] == 'I'.code.toByte() && buf[1] == 'I'.code.toByte()
        val big = buf[0] == 'M'.code.toByte() && buf[1] == 'M'.code.toByte()
        if (!little && !big) return null

        fun u16(o: Int): Int = if (little) Io.le16(buf, o) else Io.u16(buf, o)
        fun u32(o: Int): Long = if (little) Io.le32(buf, o) else Io.u32(buf, o)

        val ifd = u32(4).toInt()
        if (ifd < 8 || ifd + 2 > buf.size) return null
        val n = u16(ifd)
        var version: String? = null
        var count: Int? = null
        var entries: List<MpfEntry> = emptyList()
        for (i in 0 until n) {
            val e = ifd + 2 + i * 12
            if (e + 12 > buf.size) break
            val tag = u16(e)
            val type = u16(e + 2)
            val cnt = u32(e + 4).toInt()
            if (tag == 0xB000) {
                version = Io.hex(buf, e + 8, 4)
            } else if (tag == 0xB001) {
                count = if (type == 3) u16(e + 8) else u32(e + 8).toInt()
            } else if (tag == 0xB002) {
                val dataAt = u32(e + 8).toInt()
                val list = ArrayList<MpfEntry>()
                for (k in 0 until cnt / 16) {
                    val p = dataAt + k * 16
                    if (p + 16 > buf.size) break
                    // MP Entry 永远大端
                    list.add(MpfEntry(Io.u32(buf, p), Io.u32(buf, p + 4), Io.u32(buf, p + 8)))
                }
                entries = list
            }
        }
        return MpfInfo(tiffAt, entries, version, count)
    }

    /** MPF 段的总字节数（含 FF E2 和 2 字节长度），用于先算偏移再定稿。 */
    fun segmentSize(entryCount: Int): Int = 4 + 4 + 8 + 2 + 3 * 12 + 4 + 16 * entryCount

    /** 生成完整 APP2 段（FF E2 + 长度 + `MPF\0` + 大端 TIFF）。 */
    fun buildSegment(entries: List<MpfEntry>): ByteArray {
        val n = entries.size
        val tiffSize = 8 + 2 + 3 * 12 + 4 + 16 * n
        val payloadSize = 4 + tiffSize
        val out = ByteArray(payloadSize + 4)
        out[0] = 0xFF.toByte()
        out[1] = 0xE2.toByte()
        Io.putU16(out, 2, payloadSize + 2)
        out[4] = 'M'.code.toByte()
        out[5] = 'P'.code.toByte()
        out[6] = 'F'.code.toByte()
        out[7] = 0
        val t = 8 // TIFF 头在 out 里的偏移
        out[t] = 'M'.code.toByte()
        out[t + 1] = 'M'.code.toByte()
        Io.putU16(out, t + 2, 42)
        Io.putU32(out, t + 4, 8) // IFD0 相对 TIFF 头的偏移
        val ifd = t + 8
        Io.putU16(out, ifd, 3)
        // 0xB000 MPFVersion = "0100"
        Io.putU16(out, ifd + 2, 0xB000)
        Io.putU16(out, ifd + 4, 7)
        Io.putU32(out, ifd + 6, 4)
        out[ifd + 10] = '0'.code.toByte()
        out[ifd + 11] = '1'.code.toByte()
        out[ifd + 12] = '0'.code.toByte()
        out[ifd + 13] = '0'.code.toByte()
        // 0xB001 NumberOfImages
        Io.putU16(out, ifd + 14, 0xB001)
        Io.putU16(out, ifd + 16, 4)
        Io.putU32(out, ifd + 18, 1)
        Io.putU32(out, ifd + 22, n.toLong())
        // 0xB002 MP Entry
        Io.putU16(out, ifd + 26, 0xB002)
        Io.putU16(out, ifd + 28, 7)
        Io.putU32(out, ifd + 30, (16 * n).toLong())
        Io.putU32(out, ifd + 34, 50) // MP Entry 数据相对 TIFF 头的偏移
        Io.putU32(out, ifd + 38, 0) // 下一个 IFD
        val base = t + 50
        for (i in 0 until n) {
            val p = base + i * 16
            Io.putU32(out, p, entries[i].attribute)
            Io.putU32(out, p + 4, entries[i].size)
            Io.putU32(out, p + 8, entries[i].offset)
            Io.putU16(out, p + 12, 0)
            Io.putU16(out, p + 14, 0)
        }
        return out
    }
}
