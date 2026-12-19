package com.livebridge.hdr.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.livebridge.core.ScanItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** 相册里的一行：core 的扫描结果加上 MediaStore 里的缩略图 URI。 */
data class GalleryItem(val item: ScanItem, val uri: Uri?) {
    val key: String get() = item.file.absolutePath
}

/** 相册的访问方式：完整授权，或 Android 14+ 用户选了「仅允许部分照片」。 */
enum class GalleryAccess { FULL, PARTIAL }

/**
 * 用 MediaStore 列出相机目录里的图片和视频（拿缩略图 URI 用），
 * 识别和配对交给 core 的 [LiveBridge.scan]。
 */
object MediaIndex {

    /** 绝对路径 -> MediaStore 行号 */
    data class Index(val images: Map<String, Long>, val videos: Map<String, Long>)

    @Suppress("DEPRECATION")
    fun query(context: Context, relativeDir: String): Index {
        val dir = if (relativeDir.endsWith("/")) relativeDir else "$relativeDir/"
        val images = queryCollection(context, MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), dir)
        val videos = queryCollection(context, MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), dir)
        return Index(images, videos)
    }

    /**
     * FULL 兜底：目录列不出来时，用 MediaStore 按路径列 DCIM/Camera 下的 jpg/jpeg 和 mp4。
     * 先按 RELATIVE_PATH LIKE，为空再退回按 DATA 绝对路径前缀匹配。
     */
    @Suppress("DEPRECATION")
    fun queryCamera(context: Context): Index {
        val prefix = File(Environment.getExternalStorageDirectory(), "DCIM/Camera").absolutePath
        val images = queryCameraCollection(
            context, MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "image/jpeg", prefix,
        )
        val videos = queryCameraCollection(
            context, MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "video/mp4", prefix,
        )
        return Index(images, videos)
    }

    /** PARTIAL：不带路径条件，列 App 当前能看到的全部 jpg/jpeg 和 mp4（用户选中的那几张）。 */
    @Suppress("DEPRECATION")
    fun queryAll(context: Context): Index {
        val images = querySelection(
            context, MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "${MediaStore.MediaColumns.MIME_TYPE} = ?", arrayOf("image/jpeg"),
        )
        val videos = querySelection(
            context, MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "${MediaStore.MediaColumns.MIME_TYPE} = ?", arrayOf("video/mp4"),
        )
        return Index(images, videos)
    }

    private fun queryCollection(context: Context, collection: Uri, dir: String): Map<String, Long> {
        // 个别机型 RELATIVE_PATH 不带结尾斜杠，所以先精确匹配，为空再退回前缀匹配
        val attempts = listOf(
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?" to arrayOf(dir),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("${dir.trimEnd('/')}%"),
        )
        for ((selection, args) in attempts) {
            val result = querySelection(context, collection, selection, args)
            if (result.isNotEmpty()) return result
        }
        return emptyMap()
    }

    @Suppress("DEPRECATION")
    private fun queryCameraCollection(context: Context, collection: Uri, mime: String, dataPrefix: String): Map<String, Long> {
        // 精确匹配目录（个别机型 RELATIVE_PATH 不带结尾斜杠，两种都试），不用 LIKE 前缀：
        // 'DCIM/Camera%' 会把 DCIM/CameraRaw 这类同级目录也算进来。
        val attempts = listOf(
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.MIME_TYPE} = ?" to
                arrayOf("DCIM/Camera/", mime),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.MIME_TYPE} = ?" to
                arrayOf("DCIM/Camera", mime),
            "${MediaStore.MediaColumns.DATA} LIKE ? AND ${MediaStore.MediaColumns.MIME_TYPE} = ?" to
                arrayOf("$dataPrefix/%", mime),
        )
        for ((selection, args) in attempts) {
            val result = querySelection(context, collection, selection, args)
            if (result.isNotEmpty()) return result
        }
        return emptyMap()
    }

    @Suppress("DEPRECATION")
    private fun querySelection(context: Context, collection: Uri, selection: String?, args: Array<String>?): Map<String, Long> {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA)
        val result = HashMap<String, Long>()
        context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val dataCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
            while (cursor.moveToNext()) {
                val path = cursor.getString(dataCol) ?: continue
                result[path] = cursor.getLong(idCol)
            }
        }
        return result
    }

    fun imageUri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
}

class ScanException(message: String) : Exception(message)

class ScanRepository(context: Context) {

    private val appContext = context.applicationContext

    /**
     * 扫描相机目录。core 的 scan 是阻塞调用且只读文件头尾，
     * 进度回调在 IO 线程触发，这里做了节流，避免高频刷新界面状态。
     */
    suspend fun scan(access: GalleryAccess = GalleryAccess.FULL, onProgress: (done: Int, total: Int) -> Unit): List<GalleryItem> =
        withContext(Dispatchers.IO) {
            val cache = ScanCache(appContext)
            val last = AtomicLong(0L)
            val throttled: (Int, Int) -> Unit = { done, total ->
                val now = SystemClock.elapsedRealtime()
                if (done >= total || now - last.get() >= PROGRESS_INTERVAL_MS) {
                    last.set(now)
                    onProgress(done, total)
                }
            }
            when (access) {
                GalleryAccess.FULL -> scanFull(cache, throttled)
                GalleryAccess.PARTIAL -> scanPartial(cache, throttled)
            }
        }

    /** 完整授权：先按目录列（最快），列不出来或没照片再退回 MediaStore 按路径列。 */
    private suspend fun scanFull(cache: ScanCache, onProgress: (Int, Int) -> Unit): List<GalleryItem> {
        val dir = File(Environment.getExternalStorageDirectory(), SOURCE_DIR)
        val dirExists = dir.isDirectory
        // list() 返回 null 就是没有读取权限（canRead 在 FUSE 上不一定准），按读不到处理
        val dirReadable = dirExists && dir.canRead() && dir.list() != null

        // 目录可读就先走目录快路径；listFiles 返回 null / 空时退回 MediaStore
        if (dirReadable) {
            val items = ScanCache.scanIncremental(dir, cache, onProgress)
            if (items.isNotEmpty()) {
                val index = MediaIndex.query(appContext, SOURCE_DIR)
                return items.map { item ->
                    GalleryItem(item, index.images[item.file.absolutePath]?.let(MediaIndex::imageUri))
                }
            }
        }

        // 目录列不出来（Android 10 分区存储）或目录里没照片：退回 MediaStore 按路径列
        val media = MediaIndex.queryCamera(appContext)
        if (media.images.isEmpty() && media.videos.isEmpty()) {
            if (!dirExists) throw ScanException("找不到目录 $SOURCE_DIR")
            // 目录在、MediaStore 也查不到：多半是没有读取权限（比如只授了视频权限），别报「没有照片」
            if (!dirReadable) throw ScanException("无法读取 $SOURCE_DIR，请到系统设置里检查相册权限")
            return emptyList() // 目录存在但确实没照片
        }
        val jpgs = media.images.keys.map(::File).sortedBy { it.name }
        val mp4s = media.videos.keys.map(::File).sortedBy { it.name }
        val items = ScanCache.scanFiles(jpgs, mp4s, cache, onProgress)
        return items.map { item ->
            GalleryItem(item, media.images[item.file.absolutePath]?.let(MediaIndex::imageUri))
        }
    }

    /** 部分授权（Android 14+）：只信 MediaStore，列出用户选中的那几张。 */
    private suspend fun scanPartial(cache: ScanCache, onProgress: (Int, Int) -> Unit): List<GalleryItem> {
        val media = MediaIndex.queryAll(appContext)
        val jpgs = media.images.keys.map(::File).sortedBy { it.name }
        val mp4s = media.videos.keys.map(::File).sortedBy { it.name }
        val items = ScanCache.scanFiles(jpgs, mp4s, cache, onProgress, prune = false)
        return items.map { item ->
            GalleryItem(item, media.images[item.file.absolutePath]?.let(MediaIndex::imageUri))
        }
    }

    companion object {
        const val SOURCE_DIR = "DCIM/Camera"
        private const val PROGRESS_INTERVAL_MS = 80L
    }
}
