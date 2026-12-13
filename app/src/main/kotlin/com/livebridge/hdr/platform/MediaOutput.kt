package com.livebridge.hdr.platform

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.livebridge.hdr.data.OutputRef
import java.io.File
import java.io.FileInputStream

/**
 * 输出文件写进 MediaStore：先 IS_PENDING=1 写完再发布，目录用 RELATIVE_PATH，
 * 全程不需要 WRITE_EXTERNAL_STORAGE。
 */
class MediaOutput(context: Context) {

    private val appContext = context.applicationContext
    private val resolver get() = appContext.contentResolver

    /** 把 [file] 发布到 [relativeDir]（如 DCIM/LiveBridge）。失败会删掉半成品再抛。 */
    @Suppress("DEPRECATION")
    fun publish(file: File, relativeDir: String): OutputRef {
        val mime = mimeOf(file.name)
        val isVideo = mime.startsWith("video/")
        val collection = if (isVideo) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val dir = relativeDir.trim('/')
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore 拒绝插入 ${file.name}")
        try {
            resolver.openOutputStream(uri, "w")?.use { out ->
                FileInputStream(file).use { input -> input.copyTo(out, 1 shl 16) }
            } ?: error("无法写入 ${file.name}")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        // 同名文件会被系统改名，查一次拿到最终名字和路径
        var name = file.name
        var path = "${Environment.getExternalStorageDirectory().absolutePath}/$dir/${file.name}"
        runCatching {
            resolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    c.getString(1)?.let { path = it }
                }
            }
        }
        return OutputRef(uri = uri.toString(), name = name, path = path, sizeBytes = file.length(), mime = mime)
    }

    /** 删除自己写进去的输出；返回是否全部删除成功。 */
    fun delete(outputs: List<OutputRef>): Boolean {
        var all = true
        for (o in outputs) {
            val ok = runCatching { resolver.delete(Uri.parse(o.uri), null, null) > 0 }.getOrDefault(false)
            if (!ok) all = false
        }
        return all
    }

    /** 交给系统查看器打开输出。 */
    fun viewIntent(output: OutputRef): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(output.uri), output.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "mp4" -> "video/mp4"
            "heic", "heif" -> "image/heic"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "dng" -> "image/x-adobe-dng"
            else -> "application/octet-stream"
        }
    }
}
