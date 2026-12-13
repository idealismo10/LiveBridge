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

    @Suppress("DEPRECATION")
    private fun queryCollection(context: Context, collection: Uri, dir: String): Map<String, Long> {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA)
        val result = HashMap<String, Long>()
        val resolver = context.contentResolver
        // 个别机型 RELATIVE_PATH 不带结尾斜杠，所以先精确匹配，为空再退回前缀匹配
        val attempts = listOf(
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?" to arrayOf(dir),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("${dir.trimEnd('/')}%"),
        )
        for ((selection, args) in attempts) {
            resolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                while (cursor.moveToNext()) {
                    val path = cursor.getString(dataCol) ?: continue
                    result[path] = cursor.getLong(idCol)
                }
            }
            if (result.isNotEmpty()) break
        }
        return result
    }

    fun imageUri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
}

class ScanException(message: String) : Exception(message)

class ScanRepository(context: Context) {

    private val appContext = context.applicationContext

    /**
     * 扫描 [SOURCE_DIR]。core 的 scan 是阻塞调用且只读文件头尾，
     * 进度回调在 IO 线程触发，这里做了节流，避免高频刷新界面状态。
     */
    suspend fun scan(onProgress: (done: Int, total: Int) -> Unit): List<GalleryItem> =
        withContext(Dispatchers.IO) {
            val dir = File(Environment.getExternalStorageDirectory(), SOURCE_DIR)
            if (!dir.isDirectory) throw ScanException("找不到目录 $SOURCE_DIR")
            if (!dir.canRead()) {
                throw ScanException("无法直接读取 $SOURCE_DIR（Android 10 受分区存储限制），请用右上角「导入」选择照片")
            }
            val index = MediaIndex.query(appContext, SOURCE_DIR)
            // 增量扫描：只识别新增 / 变化过的文件，其余复用上次结果
            val cache = ScanCache(appContext)
            val last = AtomicLong(0L)
            val items = ScanCache.scanIncremental(dir, cache) { done, total ->
                val now = SystemClock.elapsedRealtime()
                if (done >= total || now - last.get() >= PROGRESS_INTERVAL_MS) {
                    last.set(now)
                    onProgress(done, total)
                }
            }
            items.map { item ->
                val id = index.images[item.file.absolutePath]
                GalleryItem(item, id?.let(MediaIndex::imageUri))
            }
        }

    companion object {
        const val SOURCE_DIR = "DCIM/Camera"
        private const val PROGRESS_INTERVAL_MS = 80L
    }
}
