package com.livebridge.hdr.platform

import android.content.ContentValues
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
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

    /**
     * 把 [file] 发布到 [relativeDir]（如 DCIM/LiveBridge）。失败会删掉半成品再抛。
     *
     * [timestampMs] 是拍摄时间（毫秒）。传入后会把相册的拍摄/修改时间同步到该时间，
     * 并尽量把文件 mtime 也改过去，避免转换结果在系统相册里排到「今天」。
     */
    @Suppress("DEPRECATION")
    fun publish(file: File, relativeDir: String, timestampMs: Long? = null): OutputRef {
        val mime = mimeOf(file.name)
        val isVideo = mime.startsWith("video/")
        val collection = if (isVideo) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val dir = relativeDir.trim('/')
        val takenMs = timestampMs?.takeIf { it > 0 }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            if (takenMs != null) {
                put(MediaStore.MediaColumns.DATE_TAKEN, takenMs)
                put(MediaStore.MediaColumns.DATE_MODIFIED, takenMs / 1000)
            }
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
        // 发布后再写一次时间：部分系统会在 IS_PENDING 清零时把 DATE_MODIFIED 改成当前时间。
        if (takenMs != null) {
            runCatching {
                resolver.update(
                    uri,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DATE_TAKEN, takenMs)
                        put(MediaStore.MediaColumns.DATE_MODIFIED, takenMs / 1000)
                    },
                    null,
                    null,
                )
            }
            // DATE_ADDED 在部分系统上是只读列，失败不影响转换。
            runCatching {
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.DATE_ADDED, takenMs / 1000) },
                    null,
                    null,
                )
            }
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
        // 文件管理器 / 其他 App 看的是文件 mtime；分区存储下不一定允许直接改，失败就算了。
        if (takenMs != null) {
            runCatching { File(path).setLastModified(takenMs) }
        }
        return OutputRef(uri = uri.toString(), name = name, path = path, sizeBytes = file.length(), mime = mime)
    }

    /** 删除自己写进去的输出；返回是否全部删除成功。 */
    fun delete(outputs: List<OutputRef>): Boolean {
        var all = true
        for (o in outputs) {
            val uri = runCatching { Uri.parse(o.uri) }.getOrNull()
            val deleted = uri != null &&
                runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
            // 文件本来就已经不在（用户删过、清理工具清过、MediaStore 行失效）也当作删掉了，
            // 否则这条记录会永远删不掉。
            val alreadyGone = if (o.path.isNotEmpty()) !File(o.path).isFile else uri == null
            if (!deleted && !alreadyGone) all = false
        }
        return all
    }

    /** 交给系统查看器打开输出。 */
    fun viewIntent(output: OutputRef): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(output.uri), output.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 分享用的 ACTION_SEND / ACTION_SEND_MULTIPLE（不含系统选择器）。 */
    fun sendIntent(outputs: List<OutputRef>): Intent {
        require(outputs.isNotEmpty()) { "shareIntent: outputs is empty" }
        val uris = outputs.map { Uri.parse(it.uri) }
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = outputs.first().mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newUri(resolver, outputs.first().name, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                // 实况双文件是 JPG + MP4，混合类型必须用 */* 才能出现在分享面板里
                val mixed = outputs.map { it.mime }.distinct().size > 1
                type = if (mixed) "*/*" else outputs.first().mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                clipData = ClipData.newUri(resolver, outputs.first().name, uris.first()).also { clip ->
                    uris.drop(1).forEach { uri -> clip.addItem(ClipData.Item(uri)) }
                }
            }
        }
        return send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** 把转换结果交给系统分享菜单；JPG+MP4 双文件走 ACTION_SEND_MULTIPLE。 */
    fun shareIntent(outputs: List<OutputRef>): Intent {
        return Intent.createChooser(
            sendIntent(outputs),
            appContext.getString(com.livebridge.hdr.R.string.share_choose_title),
        )
    }

    /**
     * 悬浮小窗里的应用内分享面板：列出能接收这些文件的 App。
     * 系统分享面板是独立 Activity，会被始终置顶的悬浮小窗盖住；应用内面板画在自己的窗口里就不会。
     */
    fun shareTargets(outputs: List<OutputRef>): List<ShareTarget> {
        if (outputs.isEmpty()) return emptyList()
        val pm = appContext.packageManager
        val send = sendIntent(outputs)
        val resolved = runCatching {
            pm.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrDefault(emptyList())
        return resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == appContext.packageName) return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            ShareTarget(pkg, ri.activityInfo.name, label)
        }.distinctBy { it.packageName }.sortedBy { it.label }
    }

    /** 直接启动用户选中的目标 App（应用内分享面板用）。 */
    fun shareToTarget(outputs: List<OutputRef>, target: ShareTarget): Intent =
        sendIntent(outputs).apply {
            setClassName(target.packageName, target.activityName)
        }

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

/** 应用内分享面板里的一个目标 App。 */
data class ShareTarget(
    val packageName: String,
    val activityName: String,
    val label: String,
)
