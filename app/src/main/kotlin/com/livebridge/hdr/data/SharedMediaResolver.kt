package com.livebridge.hdr.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.util.Locale

/**
 * 系统分享有时只发一张 JPG 或一段 MP4；vivo 实况在磁盘上是一对同名 JPG + MP4。
 * 收到单文件时，尝试在媒体库里按同名补出另一个文件，一起交给 MediaImporter 导入。
 *
 * 优先在同一个 RELATIVE_PATH 下找；拿不到相对路径时，再按文件名全局找，只有唯一命中才采用。
 * 没有媒体读取权限或找不到时返回原列表，后面由详情页的“补选视频/图片”兜底。
 */
object SharedMediaResolver {

    fun resolve(context: Context, uris: List<Uri>): List<Uri> {
        if (uris.size != 1) return uris
        val uri = uris.single()
        val resolver = context.contentResolver
        val name = displayName(resolver, uri) ?: return uris
        val relativePath = queryRelativePath(resolver, uri)
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> {
                val base = name.substringBeforeLast('.')
                val companion = findMedia(context, video = true, base = base, relativePath = relativePath)
                if (companion != null) listOf(uri, companion) else uris
            }

            lower.endsWith(".mp4") -> {
                val base = name.substringBeforeLast('.')
                val companion = findMedia(context, video = false, base = base, relativePath = relativePath)
                if (companion != null) listOf(uri, companion) else uris
            }

            else -> uris
        }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun queryRelativePath(resolver: ContentResolver, uri: Uri): String? {
        runCatching {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    if (idx >= 0 && !c.isNull(idx)) return c.getString(idx)
                }
            }
        }
        return null
    }

    private fun findMedia(
        context: Context,
        video: Boolean,
        base: String,
        relativePath: String?,
    ): Uri? {
        val resolver = context.contentResolver
        val collection = if (video) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val names = if (video) {
            listOf("$base.mp4")
        } else {
            listOf("$base.jpg", "$base.jpeg")
        }
        // 同目录优先；拿不到相对路径时按文件名全局查，只有唯一命中才使用
        if (relativePath != null) {
            queryUnique(resolver, collection, relativePath, names)?.let { return it }
        }
        return queryUnique(resolver, collection, null, names)
    }

    private fun queryUnique(
        resolver: ContentResolver,
        collection: Uri,
        relativePath: String?,
        names: List<String>,
    ): Uri? {
        val nameClause = names.joinToString(" OR ") {
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? COLLATE NOCASE"
        }
        val selection = if (relativePath != null) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ($nameClause)"
        } else {
            nameClause
        }
        val args = if (relativePath != null) {
            (listOf(relativePath) + names).toTypedArray()
        } else {
            names.toTypedArray()
        }
        return runCatching {
            val ids = ArrayList<Long>(1)
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                args,
                null,
            )?.use { c ->
                val idx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (c.moveToNext()) ids.add(c.getLong(idx))
            }
            if (ids.size == 1) ContentUris.withAppendedId(collection, ids[0]) else null
        }.getOrNull()
    }
}
