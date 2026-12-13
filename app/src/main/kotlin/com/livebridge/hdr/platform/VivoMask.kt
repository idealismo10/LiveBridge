package com.livebridge.hdr.platform

import com.livebridge.core.AssetReport
import java.io.File
import java.io.RandomAccessFile

/**
 * 从 vivo 照片的私有尾块里取出高光蒙版 JPEG，仅供详情页的「模拟 HDR」预览使用。
 *
 * 位置依据实测结构（docs/FINDINGS.md §1.2 / §1.3）：主图 EOI 之后的尾块里有三个
 * "streamdata" 标记，蒙版紧跟第三个；长度取 core 给出的 [AssetReport.vivo] 的 maskBytes。
 * 取出后校验首尾的 JPEG 标记，对不上就放弃（预览退回按亮度启发式），不猜。
 */
object VivoMask {

    private val MARKER = "streamdata".toByteArray(Charsets.US_ASCII)
    private const val MAX_TAIL_BYTES = 8L * 1024 * 1024

    fun extract(file: File, report: AssetReport, outDir: File): File? {
        val size = report.vivo?.maskBytes ?: return null
        if (size < 4 || report.primaryEnd <= 0L || report.primaryEnd >= report.fileSize) return null
        return runCatching {
            val tailLen = minOf(report.fileSize - report.primaryEnd, MAX_TAIL_BYTES).toInt()
            val buf = ByteArray(tailLen)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(report.primaryEnd)
                raf.readFully(buf)
            }
            var idx = -1
            var count = 0
            while (count < 3) {
                idx = indexOf(buf, MARKER, idx + 1)
                if (idx < 0) return null
                count++
            }
            // 标记之后几字节内找 JPEG 的 SOI
            var start = -1
            val from = idx + MARKER.size
            for (p in from until minOf(from + 16, buf.size - 2)) {
                if (buf[p] == 0xFF.toByte() && buf[p + 1] == 0xD8.toByte() && buf[p + 2] == 0xFF.toByte()) {
                    start = p
                    break
                }
            }
            if (start < 0) return null
            val end = start + size.toInt()
            if (end > buf.size) return null
            if (buf[end - 2] != 0xFF.toByte() || buf[end - 1] != 0xD9.toByte()) return null
            if (!outDir.isDirectory) outDir.mkdirs()
            val out = File(outDir, "mask_${file.nameWithoutExtension}_${size}.jpg")
            out.writeBytes(buf.copyOfRange(start, end.toInt()))
            out
        }.getOrNull()
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (from < 0 || from > haystack.size - needle.size) return -1
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
