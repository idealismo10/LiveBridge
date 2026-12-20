package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

/** `streaminfo` 的一条：u16 a + u16 b + u8 c + u32 d（连标记共 19 字节）。 */
data class StreamInfoEntry(val a: Int, val b: Int, val c: Int, val d: Long)

/**
 * vivo 私有尾块（主图 EOI 之后）的解析结果。
 *
 * 布局见 docs/FINDINGS §1.2：streamdata 头 / 可选蒙版 JPEG / streaminfo ×N / streamcount /
 * `vivo{JSON}` + u32 长度 / `cameralbum!` + 47 或 31 字节块。最简尾块只有 JSON + cameralbum。
 * **所有位置都是扫标记得到的，没有硬编码偏移。**
 */
internal class VivoTailInfo(
    val tailStart: Long,
    val tailBytes: Long,
    val json: String?,
    val jsonOffset: Long,
    val jsonEnd: Long,
    val jsonLengthField: Long,
    val cameralbumAt: Long,
    val cameralbumBlock: ByteArray?,
    val cameralbumId: String?,
    val streaminfo: List<StreamInfoEntry>,
    val streamcount: Int?,
    val maskOffset: Long,
    val maskBytes: Long,
    val minimal: Boolean,
) {
    val hasMask: Boolean get() = maskOffset >= 0
}

/** 扫描目录时用的轻量探测结果（只读文件尾，不做 EOI 全扫）。 */
internal class VivoPeek(val json: Map<String, String>, val hasMask: Boolean)

internal object VivoTail {

    private const val JSON_WINDOW = 256 * 1024
    /** 轻量探测用的尾部窗口：JSON、streaminfo 都在文件最后几百字节里，64 KB 足够。 */
    private const val PEEK_WINDOW = 64 * 1024

    private val MARK_VIVO = "vivo{".toByteArray(Charsets.ISO_8859_1)
    private val MARK_CAMERALBUM = "cameralbum!".toByteArray(Charsets.ISO_8859_1)
    private val MARK_STREAMCOUNT = "streamcount".toByteArray(Charsets.ISO_8859_1)
    private val MARK_STREAMINFO = "streaminfo".toByteArray(Charsets.ISO_8859_1)
    private val MARK_STREAMDATA = "streamdata".toByteArray(Charsets.ISO_8859_1)
    private val MARK_MASK = MARK_STREAMDATA + byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    /** cameralbum 块里实况那 11 字节固定尾。 */
    private const val CAMERALBUM_TAIL_HEX = "1b2a39485766758493a2b3"

    const val ID_LENGTH = 28
    const val LIVE_BLOCK_SIZE = 47
    const val CAMERALBUM_MARK = "cameralbum!"
    const val UUID_NAME = "vivoMediaExtInfo"

    /** 括号配对找 JSON 结束位置（不含）；截断时返回 buf.size。 */
    fun jsonEndIndex(buf: ByteArray, start: Int): Int {
        var depth = 0
        var inStr = false
        var esc = false
        var i = start
        while (i < buf.size) {
            val c = buf[i].toInt() and 0xFF
            if (inStr) {
                if (esc) esc = false
                else if (c == 0x5C) esc = true
                else if (c == 0x22) inStr = false
            } else {
                if (c == 0x22) inStr = true
                else if (c == 0x7B) depth++
                else if (c == 0x7D) {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
            i++
        }
        return buf.size
    }

    fun parse(file: File, primaryEnd: Long): VivoTailInfo? {
        val size = file.length()
        if (primaryEnd < 0 || primaryEnd >= size) return null
        val tailBytes = size - primaryEnd
        val winStart = maxOf(primaryEnd, size - JSON_WINDOW)
        val win = Io.readAt(file, winStart, (size - winStart).toInt())
        val k = Io.lastIndexOf(win, win.size, MARK_VIVO)
        if (k < 0) return null
        val jsonStart = winStart + k + 4
        val endIdx = jsonEndIndex(win, k + 4)
        val json = String(win, k + 4, endIdx - (k + 4), Charsets.UTF_8)
        val jsonEnd = winStart + endIdx
        val lenField = if (jsonEnd + 4 <= size) Io.u32(Io.readAt(file, jsonEnd, 4), 0) else -1L

        val caAt = Io.findFirst(file, jsonEnd + 4, size, MARK_CAMERALBUM)
        var block: ByteArray? = null
        var camId: String? = null
        if (caAt >= 0) {
            // cameralbum! 之后紧跟 47 字节实况块（u32 47 + 28 字符 ID + FF FF FF FF + 11 字节尾）。
            val blockAt = caAt + CAMERALBUM_MARK.length
            val blockLen = (size - blockAt).toInt()
            if (blockLen in 1..4096) {
                block = Io.readAt(file, blockAt, blockLen)
                camId = idFromCameralbum(block)
            }
        }

        val scAt = Io.findLast(file, primaryEnd, maxOf(primaryEnd, jsonStart - 4), MARK_STREAMCOUNT)
        val infos = ArrayList<StreamInfoEntry>()
        var streamcount: Int? = null
        if (scAt >= 0) {
            val head = Io.readAt(file, scAt + 11, 2)
            if (head.size == 2) streamcount = Io.u16(head, 0)
            var p = scAt
            while (p - 19 >= primaryEnd) {
                val m = Io.readAt(file, p - 19, 10)
                if (m.size < 10 || !Io.matchBytes(m, 0, MARK_STREAMINFO)) break
                p -= 19
            }
            var q = p
            while (q + 19 <= scAt) {
                val e = Io.readAt(file, q, 19)
                if (e.size < 19 || !Io.matchBytes(e, 0, MARK_STREAMINFO)) break
                infos.add(StreamInfoEntry(Io.u16(e, 10), Io.u16(e, 12), Io.u8(e, 14), Io.u32(e, 15)))
                q += 19
            }
        }

        val searchEnd = if (scAt >= 0) scAt else maxOf(primaryEnd, jsonStart - 4)
        var maskOffset = -1L
        var maskBytes = 0L
        val maskAt = Io.findLast(file, primaryEnd, searchEnd, MARK_MASK)
        if (maskAt >= 0) {
            val soi = maskAt + MARK_STREAMDATA.size
            val layout = Jpeg.scan(file, soi, size)
            if (layout.ok && layout.eoiEnd > soi) {
                maskOffset = soi
                maskBytes = layout.eoiEnd - soi
            }
        }
        val minimal = Io.findFirst(file, primaryEnd, maxOf(primaryEnd, jsonStart - 4), MARK_STREAMDATA) < 0

        return VivoTailInfo(
            tailStart = primaryEnd,
            tailBytes = tailBytes,
            json = json,
            jsonOffset = jsonStart,
            jsonEnd = jsonEnd,
            jsonLengthField = lenField,
            cameralbumAt = caAt,
            cameralbumBlock = block,
            cameralbumId = camId,
            streaminfo = infos,
            streamcount = streamcount,
            maskOffset = maskOffset,
            maskBytes = maskBytes,
            minimal = minimal,
        )
    }

    /**
     * 只读文件尾：拿尾部 JSON 的键值，判断有没有高光蒙版。
     *
     * 有蒙版 ⟺ 尾部有 `vivo{` JSON，并且主图 EOI 之后有 `streamdata` + SOI 的蒙版标记。
     * 标记在蒙版 JPEG 之前，离文件尾隔着整张蒙版（实测 50 KB – 6 MB），所以不整段读：
     *  - 蒙版很小：标记就在 64 KB 窗口里，直接看到；
     *  - 否则拿 streaminfo 每一条的 d（字节数）当线索，到「streaminfo 起点 − d」附近找标记（每条只读 2.5 KB）。
     *    蒙版那一条实测有 (3,1,1,d)、(3,1,0,d)、(2,15,1,d) 几种写法，d 与蒙版实际长度差几百字节，
     *    所以不认死某一种写法，而是「哪条线索能把标记对上就用哪条」。
     *
     * 没有 `vivo{` 的文件不算有蒙版：完整解析同样认不出它的尾块（实测 240 张只有蒙版、没有 JSON，
     * 完整解析把它们当普通照片；这里必须一致，否则相册会把它们标成「可转」但转换必然失败）。
     *
     * 已知盲区（1309 张实测 1 张）：尾块里蒙版前还有别的数据、且没有任何 streaminfo 条目对得上时认不出蒙版。
     * 这类照片没有 maxGain，本来就转不了 HDR。
     */
    fun peek(file: File, size: Long): VivoPeek {
        // 手机上每次 open 都要过一遍存储的 FUSE，耗时以毫秒计，所以整个探测只开一次文件
        FileInputStream(file).use { fis ->
            val ch = fis.channel
            val winStart = maxOf(0L, size - PEEK_WINDOW)
            val win = Io.readAt(ch, winStart, (size - winStart).toInt())
            val k = Io.lastIndexOf(win, win.size, MARK_VIVO)
            if (k < 0) return VivoPeek(emptyMap(), false)
            val end = jsonEndIndex(win, k + 4)
            val json = JsonLite.parseObject(String(win, k + 4, end - (k + 4), Charsets.UTF_8))
            if (Io.indexOf(win, k, MARK_MASK) >= 0) return VivoPeek(json, true)

            // streaminfo 连续若干条（每条 19 字节），紧挨在 streamcount 之前
            val sc = Io.lastIndexOf(win, k, MARK_STREAMCOUNT)
            if (sc >= 0) {
                var p = sc
                while (p - 19 >= 0 && Io.matchBytes(win, p - 19, MARK_STREAMINFO)) p -= 19
                val count = (sc - p) / 19
                // 蒙版结束于 streaminfo 之前：往回是 streamcount(13) + "vivo"(4) 才到 JSON 起点
                val maskEnd = winStart + k - 13 - 19L * count
                for (q in p until sc step 19) {
                    if (q + 19 > win.size || !Io.matchBytes(win, q, MARK_STREAMINFO)) break
                    val d = Io.u32(win, q + 15)
                    if (d <= 0 || d > maskEnd) continue
                    val center = maskEnd - d - MARK_MASK.size
                    val from = maxOf(0L, center - 2048)
                    val buf = Io.readAt(ch, from, (center + 512 - from).toInt())
                    if (Io.indexOf(buf, buf.size, MARK_MASK) >= 0) return VivoPeek(json, true)
                }
            }
            return VivoPeek(json, false)
        }
    }

    /** cameralbum 块里紧跟长度字段的 28 字符 ID（ASCII 数字 + 十六进制）。 */
    fun idFromCameralbum(block: ByteArray): String? {
        if (block.size < 4 + ID_LENGTH) return null
        val s = Io.ascii(block, 4, ID_LENGTH)
        for (c in s) {
            val ok = (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')
            if (!ok) return null
        }
        return s
    }

    // ---------- 反向转换：写尾块（最简布局，FINDINGS §1.2） ----------

    fun buildJson(id: String, version: Int): String =
        "{\"com.android.camera.livephoto\":\"" + id + "\",\"version\":" + version + "}"

    /** 实况那 47 字节：u32 47 + 28 字符 ID + FF FF FF FF + 11 字节固定尾。 */
    fun buildCameralbumLive(id: String): ByteArray {
        require(id.length == ID_LENGTH) { "livephoto id must be $ID_LENGTH chars" }
        val out = ByteArray(LIVE_BLOCK_SIZE)
        Io.putU32(out, 0, LIVE_BLOCK_SIZE.toLong())
        System.arraycopy(id.toByteArray(Charsets.US_ASCII), 0, out, 4, ID_LENGTH)
        for (i in 32 until 36) out[i] = 0xFF.toByte()
        val tail = Io.hexToBytes(CAMERALBUM_TAIL_HEX)
        System.arraycopy(tail, 0, out, 36, tail.size)
        return out
    }

    /** `vivo{JSON}` + u32 BE JSON 长度 + `cameralbum!` + 47 字节块。 */
    fun buildMinimalTail(json: String, id: String): ByteArray {
        val jb = json.toByteArray(Charsets.UTF_8)
        val block = buildCameralbumLive(id)
        val out = ByteArray(4 + jb.size + 4 + CAMERALBUM_MARK.length + block.size)
        System.arraycopy("vivo".toByteArray(Charsets.US_ASCII), 0, out, 0, 4)
        System.arraycopy(jb, 0, out, 4, jb.size)
        Io.putU32(out, 4 + jb.size, jb.size.toLong())
        System.arraycopy(CAMERALBUM_MARK.toByteArray(Charsets.US_ASCII), 0, out, 8 + jb.size, CAMERALBUM_MARK.length)
        System.arraycopy(block, 0, out, 8 + jb.size + CAMERALBUM_MARK.length, block.size)
        return out
    }

    /** MP4 侧的 `uuid` box：8 字节头 + 16 字节 `vivoMediaExtInfo` + `vivo{JSON}` + u32 + cameralbum 块。 */
    fun buildUuidBox(json: String, id: String): ByteArray {
        val jb = json.toByteArray(Charsets.UTF_8)
        val block = buildCameralbumLive(id)
        val payloadSize = 4 + jb.size + 4 + CAMERALBUM_MARK.length + block.size
        val out = ByteArray(8 + 16 + payloadSize)
        Io.putU32(out, 0, out.size.toLong())
        System.arraycopy("uuid".toByteArray(Charsets.US_ASCII), 0, out, 4, 4)
        System.arraycopy(UUID_NAME.toByteArray(Charsets.US_ASCII), 0, out, 8, 16)
        val p = 24
        System.arraycopy("vivo".toByteArray(Charsets.US_ASCII), 0, out, p, 4)
        System.arraycopy(jb, 0, out, p + 4, jb.size)
        Io.putU32(out, p + 4 + jb.size, jb.size.toLong())
        System.arraycopy(CAMERALBUM_MARK.toByteArray(Charsets.US_ASCII), 0, out, p + 8 + jb.size, CAMERALBUM_MARK.length)
        System.arraycopy(block, 0, out, p + 8 + jb.size + CAMERALBUM_MARK.length, block.size)
        return out
    }

    /**
     * 生成 28 字符 ID：13 位毫秒 + 7 位十六进制 + 8 个 0（与真机样本同形）。
     * 十六进制部分由输入内容哈希得到，保证「同一文件转两次字节级稳定」。
     */
    fun newId(timestampMs: Long, seed: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(seed)
        val h = md.digest()
        val v = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or
            ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
        return String.format(Locale.US, "%013d", timestampMs) +
            String.format(Locale.US, "%07x", v and 0x0FFFFFFF) + "00000000"
    }
}
