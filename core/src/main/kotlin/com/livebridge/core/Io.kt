package com.livebridge.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * 文件 IO 小工具。
 *
 * 约束（docs/FINDINGS §4 与任务书 §11）：
 * - 任何路径都不把整张 JPEG / 整个 MP4 读进内存；探测只读头部和尾部；
 * - 拷贝一律走 [FileChannel.transferTo]，不经过用户态大缓冲；
 * - 写完 fsync 再 rename。
 */
internal object Io {

    const val CHUNK = 64 * 1024
    private const val TRANSFER_STEP = 16L * 1024 * 1024

    // ---------- 读 ----------

    fun readAt(file: File, pos: Long, len: Int): ByteArray {
        if (len <= 0 || pos < 0) return ByteArray(0)
        FileInputStream(file).use { fis ->
            return readAt(fis.channel, pos, len)
        }
    }

    /** 读 [pos, pos+len)；文件不够长时返回实际读到的字节（不抛异常）。 */
    fun readAt(ch: FileChannel, pos: Long, len: Int): ByteArray {
        if (len <= 0 || pos < 0) return ByteArray(0)
        val out = ByteArray(len)
        var got = 0
        while (got < len) {
            val bb = ByteBuffer.wrap(out)
            bb.position(got)
            bb.limit(len)
            val n = ch.read(bb, pos + got)
            if (n <= 0) break
            got += n
        }
        return if (got == len) out else out.copyOf(got)
    }

    fun readExact(file: File, pos: Long, len: Int): ByteArray? {
        val b = readAt(file, pos, len)
        return if (b.size == len) b else null
    }

    /** 往 [buf] 里读最多 buf.size 字节，且不超过 [end]；返回实际读到的字节数。 */
    fun readInto(ch: FileChannel, pos: Long, buf: ByteArray, end: Long): Int {
        val want = minOf(buf.size.toLong(), end - pos).toInt()
        if (want <= 0) return 0
        var got = 0
        while (got < want) {
            val bb = ByteBuffer.wrap(buf)
            bb.position(got)
            bb.limit(want)
            val n = ch.read(bb, pos + got)
            if (n <= 0) break
            got += n
        }
        return got
    }

    // ---------- 字节序 ----------

    fun u8(b: ByteArray, o: Int): Int = if (o < 0 || o >= b.size) 0 else b[o].toInt() and 0xFF

    fun u16(b: ByteArray, o: Int): Int = (u8(b, o) shl 8) or u8(b, o + 1)

    fun u32(b: ByteArray, o: Int): Long =
        (u8(b, o).toLong() shl 24) or (u8(b, o + 1).toLong() shl 16) or
            (u8(b, o + 2).toLong() shl 8) or u8(b, o + 3).toLong()

    fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

    fun le16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)

    fun le32(b: ByteArray, o: Int): Long =
        u8(b, o).toLong() or (u8(b, o + 1).toLong() shl 8) or
            (u8(b, o + 2).toLong() shl 16) or (u8(b, o + 3).toLong() shl 24)

    fun putU16(b: ByteArray, o: Int, v: Int) {
        b[o] = ((v ushr 8) and 0xFF).toByte()
        b[o + 1] = (v and 0xFF).toByte()
    }

    fun putU32(b: ByteArray, o: Int, v: Long) {
        b[o] = ((v ushr 24) and 0xFF).toByte()
        b[o + 1] = ((v ushr 16) and 0xFF).toByte()
        b[o + 2] = ((v ushr 8) and 0xFF).toByte()
        b[o + 3] = (v and 0xFF).toByte()
    }

    fun ascii(b: ByteArray, o: Int, len: Int): String {
        val n = minOf(len, b.size - o).coerceAtLeast(0)
        val sb = StringBuilder(n)
        for (i in 0 until n) sb.append((b[o + i].toInt() and 0xFF).toChar())
        return sb.toString()
    }

    fun utf16be(b: ByteArray, o: Int, len: Int): String {
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < len && o + i + 1 < b.size) {
            val c = ((b[o + i].toInt() and 0xFF) shl 8) or (b[o + i + 1].toInt() and 0xFF)
            sb.append(c.toChar())
            i += 2
        }
        return sb.toString()
    }

    fun match(b: ByteArray, o: Int, s: String): Boolean {
        if (o < 0 || o + s.length > b.size) return false
        for (i in s.indices) if ((b[o + i].toInt() and 0xFF) != s[i].code) return false
        return true
    }

    fun matchBytes(b: ByteArray, o: Int, p: ByteArray): Boolean {
        if (o < 0 || o + p.size > b.size) return false
        for (i in p.indices) if (b[o + i] != p[i]) return false
        return true
    }

    /** 在 b[0, n) 里找 p 第一次出现的位置；没有返回 -1。 */
    fun indexOf(b: ByteArray, n: Int, p: ByteArray): Int {
        val limit = minOf(n, b.size) - p.size
        var i = 0
        while (i <= limit) {
            var j = 0
            while (j < p.size && b[i + j] == p[j]) j++
            if (j == p.size) return i
            i++
        }
        return -1
    }

    /** 在 b[0, n) 里找 p 最后一次出现的位置；没有返回 -1。 */
    fun lastIndexOf(b: ByteArray, n: Int, p: ByteArray): Int {
        var i = minOf(n, b.size) - p.size
        while (i >= 0) {
            var j = 0
            while (j < p.size && b[i + j] == p[j]) j++
            if (j == p.size) return i
            i--
        }
        return -1
    }

    fun hex(b: ByteArray, o: Int, len: Int): String {
        val sb = StringBuilder()
        for (i in 0 until len) {
            val v = u8(b, o + i)
            sb.append(Character.forDigit((v ushr 4) and 0xF, 16))
            sb.append(Character.forDigit(v and 0xF, 16))
        }
        return sb.toString().uppercase()
    }

    fun hexToBytes(s: String): ByteArray {
        val n = s.length / 2
        val out = ByteArray(n)
        for (i in 0 until n) {
            val hi = Character.digit(s[i * 2], 16)
            val lo = Character.digit(s[i * 2 + 1], 16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    // ---------- 文件内查找（分块，不整段进内存） ----------

    /** 在 [from, to) 里找 pattern 最后一次出现的偏移；没有返回 -1。 */
    fun findLast(file: File, from: Long, to: Long, pattern: ByteArray): Long {
        if (pattern.isEmpty() || to - from < pattern.size) return -1
        FileInputStream(file).use { fis ->
            val ch = fis.channel
            val overlap = pattern.size - 1
            val buf = ByteArray(CHUNK)
            var end = to
            while (end - from >= pattern.size) {
                val start = maxOf(from, end - (CHUNK - overlap))
                val n = readInto(ch, start, buf, end)
                if (n <= 0) return -1
                val idx = lastIndexOf(buf, n, pattern)
                if (idx >= 0) return start + idx
                end = start + overlap
            }
            return -1
        }
    }

    /** 在 [from, to) 里找 pattern 第一次出现的偏移；没有返回 -1。 */
    fun findFirst(file: File, from: Long, to: Long, pattern: ByteArray): Long {
        if (pattern.isEmpty() || to - from < pattern.size) return -1
        FileInputStream(file).use { fis ->
            val ch = fis.channel
            val overlap = pattern.size - 1
            val buf = ByteArray(CHUNK)
            var pos = from
            while (to - pos >= pattern.size) {
                val end = minOf(to, pos + CHUNK)
                val n = readInto(ch, pos, buf, end)
                if (n <= 0) return -1
                val idx = indexOf(buf, n, pattern)
                if (idx >= 0) return pos + idx
                pos += n - overlap
            }
            return -1
        }
    }

    // ---------- 写 / 拷贝 ----------

    fun writeAll(dst: FileChannel, data: ByteArray) {
        var off = 0
        while (off < data.size) {
            val bb = ByteBuffer.wrap(data)
            bb.position(off)
            val n = dst.write(bb)
            if (n <= 0) throw IllegalStateException("write failed")
            off += n
        }
    }

    /** 把 src[pos, pos+len) 拷到 dst 的当前位置；返回实际拷贝的字节数。 */
    fun transfer(src: FileChannel, pos: Long, len: Long, dst: FileChannel): Long {
        var left = len
        var p = pos
        var done = 0L
        val buf = ByteArray(CHUNK)
        while (left > 0) {
            val step = minOf(left, TRANSFER_STEP)
            val n = try {
                src.transferTo(p, step, dst)
            } catch (t: Throwable) {
                -1L
            }
            if (n > 0) {
                p += n
                left -= n
                done += n
            } else {
                // transferTo 不可用（个别 ROM / 文件系统）时退回分块拷贝
                val want = minOf(left, buf.size.toLong()).toInt()
                val bb = ByteBuffer.wrap(buf)
                bb.limit(want)
                val r = src.read(bb, p)
                if (r <= 0) break
                bb.flip()
                var w = 0
                while (w < r) {
                    val wb = ByteBuffer.wrap(buf)
                    wb.position(w)
                    wb.limit(r)
                    val k = dst.write(wb)
                    if (k <= 0) throw IllegalStateException("write failed")
                    w += k
                }
                p += r
                left -= r
                done += r
            }
        }
        return done
    }

    /** 写一个临时文件并 fsync。 */
    fun writeFile(file: File, body: (FileChannel) -> Unit) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        FileOutputStream(file).use { fos ->
            body(fos.channel)
            fos.channel.force(true)
            fos.fd.sync()
        }
    }

    /** rename（POSIX 下原子且会替换目标）。 */
    fun moveReplace(tmp: File, dst: File): Boolean {
        if (tmp.renameTo(dst)) return true
        if (dst.exists() && dst.delete()) return tmp.renameTo(dst)
        return false
    }

    fun deleteRecursively(f: File?) {
        if (f == null || !f.exists()) return
        if (f.isDirectory) {
            val kids = f.listFiles()
            if (kids != null) for (k in kids) deleteRecursively(k)
        }
        f.delete()
    }

    // ---------- 比较 ----------

    fun compareRange(f1: File, off1: Long, f2: File, off2: Long, len: Long): Boolean {
        if (len <= 0) return true
        FileInputStream(f1).use { a ->
            FileInputStream(f2).use { b ->
                val ca = a.channel
                val cb = b.channel
                val ba = ByteArray(CHUNK)
                val bb = ByteArray(CHUNK)
                var left = len
                var p1 = off1
                var p2 = off2
                while (left > 0) {
                    val want = minOf(left, CHUNK.toLong()).toInt()
                    val n1 = readInto(ca, p1, ba, p1 + want)
                    val n2 = readInto(cb, p2, bb, p2 + want)
                    if (n1 != want || n2 != want) return false
                    for (i in 0 until want) if (ba[i] != bb[i]) return false
                    left -= want
                    p1 += want
                    p2 += want
                }
                return true
            }
        }
    }

    fun sameContent(f1: File, f2: File): Boolean {
        if (f1.length() != f2.length()) return false
        return compareRange(f1, 0L, f2, 0L, f1.length())
    }
}
