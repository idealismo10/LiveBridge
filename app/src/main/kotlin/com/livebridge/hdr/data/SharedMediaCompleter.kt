package com.livebridge.hdr.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 分享只给了一张 JPG、MediaStore 按同名也没找到 MP4 时的第二道兜底：
 * 在 App 已经扫描出来的媒体里按实况 ID 找同一张实况的原始配对视频，
 * 复制到导入 JPG 旁边（同名 .mp4），下次扫描就能按同目录同名配对。
 */
object SharedMediaCompleter {

    /** [importedJpgPaths] 是本次导入的 JPG 绝对路径；有复制到新视频返回 true。 */
    fun completeFromScan(scanned: List<GalleryItem>, importedJpgPaths: Set<String>): Boolean {
        if (importedJpgPaths.isEmpty()) return false
        var copied = false
        for (item in scanned) {
            if (item.key !in importedJpgPaths) continue
            if (item.item.video != null) continue
            if (!item.item.flavor.isVivo || !item.item.flavor.hasMotion) continue
            val liveId = item.item.livePhotoId
            val candidate = scanned.firstOrNull { other ->
                other.key != item.key &&
                    other.item.video != null &&
                    ((liveId != null && other.item.livePhotoId == liveId) ||
                        (liveId == null && other.item.name.equals(item.item.name, ignoreCase = true)))
            }
            val source = candidate?.item?.video ?: continue
            val jpg = item.item.file
            val dest = File(jpg.parentFile, jpg.nameWithoutExtension + ".mp4")
            if (dest.isFile && dest.length() > 0) continue
            if (copyTo(source, dest)) copied = true
        }
        return copied
    }

    private fun copyTo(src: File, dest: File): Boolean {
        val tmp = File(dest.absoluteFile.parentFile, dest.name + ".part")
        return try {
            tmp.delete()
            FileInputStream(src).use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output, 64 * 1024) }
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
}
