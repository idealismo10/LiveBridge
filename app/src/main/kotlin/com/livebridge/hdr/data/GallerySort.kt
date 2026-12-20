package com.livebridge.hdr.data

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CAMERA_TIME = Regex("""(?:IMG|VID)[_-]?(\d{8})[_-]?(\d{6})""", RegexOption.IGNORE_CASE)
private val CAMERA_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

/**
 * 排序用的拍摄时间：优先取文件名里的相机时间戳（相机原片和导入后保留原名的文件都有），
 * 取不到再退回文件修改时间。
 */
fun GalleryItem.sortTimeMs(): Long {
    val match = CAMERA_TIME.find(item.file.name) ?: return item.dateModified
    return runCatching {
        LocalDateTime.parse(match.groupValues[1] + match.groupValues[2], CAMERA_TIME_FORMAT)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(item.dateModified)
}

/** 按 [sort] 返回排好序的新列表；同名/同时间用路径兜底，保证顺序稳定。 */
fun GallerySort.sorted(items: List<GalleryItem>): List<GalleryItem> {
    val name: (GalleryItem) -> String = { it.item.name.lowercase(Locale.ROOT) }
    val comparator = when (this) {
        GallerySort.TIME_DESC -> compareByDescending<GalleryItem> { it.sortTimeMs() }
            .thenBy(name).thenBy { it.key }

        GallerySort.TIME_ASC -> compareBy<GalleryItem> { it.sortTimeMs() }
            .thenBy(name).thenBy { it.key }

        GallerySort.NAME_ASC -> compareBy<GalleryItem>(name).thenBy { it.key }
        GallerySort.NAME_DESC -> compareByDescending<GalleryItem>(name).thenBy { it.key }
        GallerySort.SIZE_DESC -> compareByDescending<GalleryItem> { it.item.sizeBytes }
            .thenBy(name).thenBy { it.key }

        GallerySort.SIZE_ASC -> compareBy<GalleryItem> { it.item.sizeBytes }
            .thenBy(name).thenBy { it.key }
    }
    return items.sortedWith(comparator)
}
