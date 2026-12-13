package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel

/**
 * MP4 解析结果。JDK 里没有 H.264 解码器，所以「首帧可解」只能做到容器级：
 * 有视频轨、sample 表能定位第一帧、且第一帧的 NAL/OBU 头合法（见 [Mp4.firstFrameLooksValid]）。
 */
internal class Mp4Info(
    val sizeBytes: Long,
    val durationMs: Long,
    val timescale: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val codec: String,
    val width: Int,
    val height: Int,
    val fullRange: Boolean?,
    val primaries: Int?,
    val transfer: Int?,
    val matrix: Int?,
    val vivoJson: String?,
    val livePhotoId: String?,
    val mdatStart: Long,
    val mdatEnd: Long,
    val firstSampleOffset: Long,
    val firstSampleSize: Long,
    val ok: Boolean,
    val error: String?,
) {
    val durationUs: Long get() = durationMs * 1000L
}

/** 只读头部 box，不读 mdat。 */
internal object Mp4 {

    private const val UUID_VIVO = "vivoMediaExtInfo"
    private const val MAX_BOX_READ = 1024 * 1024

    private class Box(val type: String, val offset: Long, val size: Long, val headerSize: Int) {
        val payloadAt: Long get() = offset + headerSize
        val end: Long get() = offset + size
    }

    private class State {
        var boxCount = 0
        var durationMs = 0L
        var timescale = 0L
        var hasVideo = false
        var hasAudio = false
        var codec = ""
        var width = 0
        var height = 0
        var fullRange: Boolean? = null
        var primaries: Int? = null
        var transfer: Int? = null
        var matrix: Int? = null
        var vivoJson: String? = null
        var liveId: String? = null
        var mdatStart = -1L
        var mdatEnd = -1L
        var firstSampleOffset = -1L
        var firstSampleSize = -1L
        var error: String? = null

        // 当前 trak 的临时状态
        var handler = ""
        var trakCodec = ""
        var trakW = 0
        var trakH = 0
        var trakColr: IntArray? = null
        var stszFirst = -1L
        var stcoFirst = -1L
    }

    fun parse(file: File, withSampleTable: Boolean = true): Mp4Info {
        val st = State()
        var size = 0L
        try {
            FileInputStream(file).use { fis ->
                val ch = fis.channel
                size = ch.size()
                walk(ch, 0L, size, 0, st, withSampleTable)
            }
        } catch (t: Throwable) {
            st.error = "mp4: " + (t.message ?: t.javaClass.simpleName)
        }
        val ok = st.error == null && st.boxCount > 0
        return Mp4Info(
            sizeBytes = size,
            durationMs = st.durationMs,
            timescale = st.timescale,
            hasVideo = st.hasVideo,
            hasAudio = st.hasAudio,
            codec = st.codec,
            width = st.width,
            height = st.height,
            fullRange = st.fullRange,
            primaries = st.primaries,
            transfer = st.transfer,
            matrix = st.matrix,
            vivoJson = st.vivoJson,
            livePhotoId = st.liveId,
            mdatStart = st.mdatStart,
            mdatEnd = st.mdatEnd,
            firstSampleOffset = st.firstSampleOffset,
            firstSampleSize = st.firstSampleSize,
            ok = ok,
            error = st.error,
        )
    }

    private fun readBox(ch: FileChannel, at: Long, end: Long): Box? {
        val h = Io.readAt(ch, at, 16)
        if (h.size < 8) return null
        var size = Io.u32(h, 0)
        val type = Io.ascii(h, 4, 4)
        var headerSize = 8
        if (size == 1L) {
            if (h.size < 16) return null
            size = Io.u64(h, 8)
            headerSize = 16
        } else if (size == 0L) {
            size = end - at
        }
        if (size < headerSize || at + size > end) return null
        return Box(type, at, size, headerSize)
    }

    private fun walk(ch: FileChannel, from: Long, to: Long, depth: Int, st: State, withSampleTable: Boolean) {
        if (depth > 12) return
        var pos = from
        while (pos + 8 <= to) {
            val b = readBox(ch, pos, to)
            if (b == null) {
                // 遇到非法 box（厂商私有尾巴，如 OPPO 在 moov 后追加的 float）：
                // 不直接放弃，扫描剩余区域找末尾的 uuid box（vivo 把它放在最后）
                if (depth == 0) {
                    val from2 = pos + 8
                    var q = from2
                    val buf = ByteArray(64 * 1024)
                    while (q + 8 <= to) {
                        val n = Io.readInto(ch, q, buf, to)
                        if (n <= 0) break
                        var i = 0
                        while (i + 8 <= n) {
                            if (buf[i + 4] == 'u'.code.toByte() && buf[i + 5] == 'u'.code.toByte() &&
                                buf[i + 6] == 'i'.code.toByte() && buf[i + 7] == 'd'.code.toByte()
                            ) {
                                val at = q + i
                                val sz = Io.u32(buf, i)
                                if (sz >= 24 && at + sz <= to) {
                                    val box = Box("uuid", at, sz, 8)
                                    st.boxCount++
                                    parseUuid(ch, box, st)
                                }
                            }
                            i++
                        }
                        q += n - 7
                    }
                }
                break
            }
            st.boxCount++
            when (b.type) {
                "moov", "mdia", "minf", "stbl" -> walk(ch, b.payloadAt, b.end, depth + 1, st, withSampleTable)
                "trak" -> {
                    finishTrak(st)
                    walk(ch, b.payloadAt, b.end, depth + 1, st, withSampleTable)
                    finishTrak(st)
                }
                "mvhd" -> parseMvhd(ch, b, st)
                "hdlr" -> {
                    val h = Io.readAt(ch, b.payloadAt + 8, 4)
                    if (h.size == 4) st.handler = Io.ascii(h, 0, 4)
                }
                "stsd" -> parseStsd(ch, b, st)
                "stsz" -> if (withSampleTable) parseStsz(ch, b, st)
                "stco" -> if (withSampleTable) parseChunkOffset(ch, b, st, false)
                "co64" -> if (withSampleTable) parseChunkOffset(ch, b, st, true)
                "mdat" -> {
                    st.mdatStart = b.payloadAt
                    st.mdatEnd = b.end
                }
                "uuid" -> parseUuid(ch, b, st)
            }
            pos = b.end
        }
    }

    private fun finishTrak(st: State) {
        if (st.handler == "vide") {
            st.hasVideo = true
            if (st.trakCodec.isNotEmpty()) st.codec = st.trakCodec
            if (st.trakW > 0) {
                st.width = st.trakW
                st.height = st.trakH
            }
            val c = st.trakColr
            if (c != null) {
                st.primaries = c[0]
                st.transfer = c[1]
                st.matrix = c[2]
                st.fullRange = c[3] == 1
            }
            if (st.stszFirst > 0 && st.stcoFirst >= 0) {
                st.firstSampleSize = st.stszFirst
                st.firstSampleOffset = st.stcoFirst
            }
        } else if (st.handler == "soun") {
            st.hasAudio = true
        }
        st.handler = ""
        st.trakCodec = ""
        st.trakW = 0
        st.trakH = 0
        st.trakColr = null
        st.stszFirst = -1L
        st.stcoFirst = -1L
    }

    private fun parseMvhd(ch: FileChannel, b: Box, st: State) {
        val p = Io.readAt(ch, b.payloadAt, 32)
        if (p.size < 20) return
        if (Io.u8(p, 0) == 0) {
            st.timescale = Io.u32(p, 12)
            val d = Io.u32(p, 16)
            st.durationMs = if (st.timescale > 0) d * 1000L / st.timescale else 0L
        } else if (p.size >= 32) {
            st.timescale = Io.u32(p, 20)
            val d = Io.u64(p, 24)
            st.durationMs = if (st.timescale > 0) d * 1000L / st.timescale else 0L
        }
    }

    private fun parseStsd(ch: FileChannel, b: Box, st: State) {
        val head = Io.readAt(ch, b.payloadAt, 16)
        if (head.size < 16) return
        if (st.handler != "vide") return
        st.trakCodec = Io.ascii(head, 12, 4)
        val entryAt = b.payloadAt + 8
        val entrySize = Io.u32(head, 8).toInt()
        val vis = Io.readAt(ch, entryAt + 8, 28)
        if (vis.size >= 28) {
            st.trakW = Io.u16(vis, 24)
            st.trakH = Io.u16(vis, 26)
        }
        val childrenTo = if (entrySize > 86 && entryAt + entrySize <= b.end) entryAt + entrySize else b.end
        var p = entryAt + 86
        while (p + 8 <= childrenTo) {
            val cb = readBox(ch, p, childrenTo) ?: break
            if (cb.type == "colr") {
                val cp = Io.readAt(ch, cb.payloadAt, 12)
                if (cp.size >= 11 && Io.ascii(cp, 0, 4) == "nclx") {
                    st.trakColr = intArrayOf(
                        Io.u16(cp, 4),
                        Io.u16(cp, 6),
                        Io.u16(cp, 8),
                        if ((Io.u8(cp, 10) and 0x80) != 0) 1 else 0,
                    )
                }
            }
            p = cb.end
        }
    }

    private fun parseStsz(ch: FileChannel, b: Box, st: State) {
        val p = Io.readAt(ch, b.payloadAt, 16)
        if (p.size < 12) return
        val fixed = Io.u32(p, 4)
        if (fixed > 0) {
            st.stszFirst = fixed
        } else if (p.size >= 16) {
            st.stszFirst = Io.u32(p, 12)
        }
    }

    private fun parseChunkOffset(ch: FileChannel, b: Box, st: State, wide: Boolean) {
        val p = Io.readAt(ch, b.payloadAt, 16)
        if (p.size < 12) return
        st.stcoFirst = if (wide) {
            if (p.size >= 16) Io.u64(p, 8) else -1L
        } else {
            Io.u32(p, 8)
        }
    }

    private fun parseUuid(ch: FileChannel, b: Box, st: State) {
        val name = Io.readAt(ch, b.payloadAt, 16)
        if (name.size < 16 || Io.ascii(name, 0, 16) != UUID_VIVO) return
        val len = (b.end - b.payloadAt - 16).toInt().coerceAtMost(MAX_BOX_READ)
        if (len <= 0) return
        val payload = Io.readAt(ch, b.payloadAt + 16, len)
        val mark = "vivo{".toByteArray(Charsets.ISO_8859_1)
        val k = Io.lastIndexOf(payload, payload.size, mark)
        if (k < 0) return
        val end = VivoTail.jsonEndIndex(payload, k + 4)
        val json = String(payload, k + 4, end - (k + 4), Charsets.UTF_8)
        st.vivoJson = json
        st.liveId = JsonLite.parseObject(json)["com.android.camera.livephoto"]
    }

    /** 容器级「首帧可解」校验：sample 表能定位第一帧，且 NAL / OBU 头合法。 */
    fun firstFrameLooksValid(file: File, info: Mp4Info): Boolean {
        if (!info.hasVideo) return false
        if (info.firstSampleOffset < 0 || info.firstSampleSize <= 0) return false
        if (info.mdatStart >= 0 &&
            (info.firstSampleOffset < info.mdatStart || info.firstSampleOffset + info.firstSampleSize > info.mdatEnd)
        ) {
            return false
        }
        val h = Io.readAt(file, info.firstSampleOffset, 16)
        if (h.size < 5) return false
        val len = Io.u32(h, 0)
        return when (info.codec) {
            "avc1", "avc3" -> {
                val nalType = Io.u8(h, 4) and 0x1F
                len in 1..info.firstSampleSize && nalType in 1..9
            }
            "hev1", "hvc1" -> len in 1..info.firstSampleSize
            "av01" -> {
                val forbidden = Io.u8(h, 0) and 0x80
                val obuType = (Io.u8(h, 0) shr 3) and 0x0F
                forbidden == 0 && obuType in 1..8
            }
            else -> true
        }
    }
}
