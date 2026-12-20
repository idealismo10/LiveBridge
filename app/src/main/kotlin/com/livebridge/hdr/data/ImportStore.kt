package com.livebridge.hdr.data

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * 应用内导入目录（系统照片选择器导入的落盘位置）。
 *
 * 目录在 `files/imported`，属于应用私有存储，读写都不需要任何存储权限，
 * 也不会出现在系统相册或 MediaStore 里。扫描器（[ScanRepository]）只认这里的 JPG/MP4。
 */
object ImportStore {

    private const val DIR_NAME = "imported"
    private const val FALLBACK_NAME = "imported"

    /** 保护 [reserved]：已经分配、但文件还没落盘的绝对路径。 */
    private val lock = Any()
    private val reserved = HashSet<String>()
    private val MEDIA_EXTENSIONS = listOf(".jpg", ".jpeg", ".mp4")

    /** 应用私有导入目录；不存在就创建。 */
    fun dir(context: Context): File {
        val directory = File(context.applicationContext.filesDir, DIR_NAME)
        if (!directory.isDirectory) directory.mkdirs()
        return directory
    }

    /**
     * 为一次导入 / 一次接收会话的所有原文件名分配不冲突的最终文件，顺序与入参一致。
     *
     * - 只取文件名部分，去掉路径分隔符和控制字符，空名用 `imported`；
     * - 扩展名保留（`.jpeg` 仍是 `.jpeg`）；
     * - 同一个去扩展名 base 的 jpg/jpeg 与 mp4 共用同一个冲突后缀
     *   （如 `base (2).jpg` / `base (2).mp4`），保证 [ScanCache.scanFiles] 能按同名 base 配对；
     * - 不同 base 独立选择最小可用后缀（`""`、`" (2)"`、`" (3)"`…）；
     * - 避开磁盘上已存在的文件，以及本进程已分配但还没写盘的路径；线程安全。
     *
     * 只分配路径，不会创建文件。文件落盘前的临时文件用 [partFile]。
     */
    fun allocate(context: Context, originalNames: List<String>): List<File> {
        if (originalNames.isEmpty()) return emptyList()
        val directory = dir(context)
        val results = arrayOfNulls<File>(originalNames.size)
        val assigned = BooleanArray(originalNames.size)

        synchronized(lock) {
            // 磁盘上已有文件名 + 本进程已预留文件名（都转小写，供 jpg/jpeg/mp4 按 base 判断冲突）
            val takenLower = HashSet<String>()
            directory.list()?.forEach { takenLower.add(it.lowercase(Locale.ROOT)) }
            val dirPrefix = directory.absolutePath + File.separator
            for (path in reserved) {
                if (path.startsWith(dirPrefix)) takenLower.add(File(path).name.lowercase(Locale.ROOT))
            }

            val entries = originalNames.mapIndexed { index, original ->
                val clean = sanitize(original)
                val name = splitExtension(clean)
                val ext = name.second
                val extLower = ext.lowercase(Locale.ROOT)
                val isPairMedia = extLower == ".jpg" || extLower == ".jpeg" || extLower == ".mp4"
                Entry(
                    index = index,
                    base = name.first,
                    ext = ext,
                    isMedia = isPairMedia,
                    // 只有 jpg/jpeg/mp4 需要按 base 共享后缀；其他文件各自独立选后缀
                    groupKey = if (isPairMedia) "media:${name.first}" else "file:$index",
                )
            }

            val groups = LinkedHashMap<String, MutableList<Entry>>()
            for (entry in entries) {
                groups.getOrPut(entry.groupKey) { ArrayList() }.add(entry)
            }

            for (group in groups.values) {
                val isMediaGroup = group.first().isMedia
                var remaining: List<Entry> = group
                var suffixIndex = 0
                while (remaining.isNotEmpty()) {
                    val suffix = if (suffixIndex == 0) "" else " (${suffixIndex + 1})"
                    if (isMediaGroup) {
                        // 同一 base 下只要任意 jpg/jpeg/mp4 已存在或被预留，就整个组换下一个后缀，
                        // 避免新文件跟旧的另一半（例如旧的 base.jpg）被扫描器误配成一对
                        val baseLower = group.first().base.lowercase(Locale.ROOT)
                        val blocked = MEDIA_EXTENSIONS.any { ext ->
                            "$baseLower$suffix$ext" in takenLower
                        }
                        if (blocked) {
                            suffixIndex++
                            continue
                        }
                        // 同一个后缀下，文件名相同的条目（重复选到同名文件）先分一个，剩下的下一轮再要后缀
                        val usedNames = HashSet<String>()
                        for (entry in remaining) {
                            val target = File(directory, entry.base + suffix + entry.ext)
                            val lowerName = target.name.lowercase(Locale.ROOT)
                            if (!usedNames.add(lowerName)) continue
                            results[entry.index] = target
                            assigned[entry.index] = true
                            reserved.add(target.absolutePath)
                            takenLower.add(lowerName)
                        }
                        remaining = remaining.filter { !assigned[it.index] }
                    } else {
                        val entry = remaining.first()
                        val target = File(directory, entry.base + suffix + entry.ext)
                        if (target.exists() || target.absolutePath in reserved) {
                            suffixIndex++
                            continue
                        }
                        results[entry.index] = target
                        assigned[entry.index] = true
                        reserved.add(target.absolutePath)
                        remaining = remaining.filter { !assigned[it.index] }
                    }
                }
            }
        }
        return results.map { it ?: error("allocate: 文件名分配失败") }
    }

    /** [dest] 所在目录下的临时文件：`dest.name + ".part"`。 */
    fun partFile(dest: File): File = File(dest.absoluteFile.parentFile, dest.name + ".part")

    /** 删除导入目录内的所有文件（含 `.part`），目录本身保留。 */
    fun clear(context: Context) {
        val directory = dir(context)
        synchronized(lock) {
            directory.listFiles()?.forEach { file ->
                runCatching {
                    if (file.isDirectory) file.deleteRecursively() else file.delete()
                }
            }
            val prefix = directory.absolutePath + File.separator
            val iterator = reserved.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().startsWith(prefix)) iterator.remove()
            }
        }
    }

    private data class Entry(
        val index: Int,
        val base: String,
        val ext: String,
        val isMedia: Boolean,
        val groupKey: String,
    )

    /** 只取文件名部分，去掉路径分隔符和控制字符；空名用 imported。 */
    private fun sanitize(original: String): String {
        val fileName = original.substringAfterLast('/').substringAfterLast('\\')
        val out = StringBuilder(fileName.length)
        for (ch in fileName) {
            if (ch == '/' || ch == '\\') continue
            val code = ch.code
            if (code < 0x20 || code in 0x7F..0x9F) continue
            out.append(ch)
        }
        val cleaned = out.toString()
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") FALLBACK_NAME else cleaned
    }

    /** 拆成 base 和扩展名（含点）；没有扩展名时 ext 为空串。 */
    private fun splitExtension(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.length - 1) {
            name.substring(0, dot) to name.substring(dot)
        } else {
            name to ""
        }
    }
}
