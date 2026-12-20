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
 * 相册的访问方式：完整授权、Android 14+ 用户选了「仅允许部分照片」，
 * 或者没有任何相册权限、只扫描应用内导入目录（照片选择器导入）。
 */
enum class GalleryAccess { FULL, PARTIAL, IMPORT_ONLY }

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
                GalleryAccess.IMPORT_ONLY -> scanImportOnly(cache, throttled)
            }
        }

    /**
     * 完整授权：相机目录 + 应用内导入目录一起扫。
     * 相机目录先按目录列（最快），列不出来或没照片再退回 MediaStore 按路径列；
     * 相机目录失败/没照片时，只要导入目录有文件就照常返回导入目录的结果。
     */
    private suspend fun scanFull(cache: ScanCache, onProgress: (Int, Int) -> Unit): List<GalleryItem> {
        val dir = File(Environment.getExternalStorageDirectory(), SOURCE_DIR)
        val dirExists = dir.isDirectory
        // list() 返回 null 就是没有读取权限（canRead 在 FUSE 上不一定准），按读不到处理
        val dirReadable = dirExists && dir.canRead() && dir.list() != null

        val (importJpgs, allImportMp4s) = importMediaFiles()
        val hasImport = importJpgs.isNotEmpty() || allImportMp4s.isNotEmpty()
        val importPaths = HashSet<String>()
        importJpgs.forEach { importPaths.add(it.absolutePath) }
        allImportMp4s.forEach { importPaths.add(it.absolutePath) }
        val importMp4s = pairedMp4s(importJpgs, allImportMp4s)

        var dcimJpgs: List<File> = emptyList()
        var dcimMp4s: List<File> = emptyList()
        var imageIndex: Map<String, Long> = emptyMap()
        var viaDir = false

        // 目录可读且里面有照片就先走目录快路径；否则退回 MediaStore 按路径列
        if (dirReadable) {
            val (jpgs, mp4s) = listDirMedia(dir, includeJpeg = false)
            if (jpgs.isNotEmpty()) {
                dcimJpgs = jpgs
                dcimMp4s = mp4s
                viaDir = true
            }
        }

        if (viaDir) {
            // 只用来给缩略图拿 MediaStore 行号，查不到不影响扫描结果
            imageIndex = runCatching { MediaIndex.query(appContext, SOURCE_DIR).images }.getOrElse { emptyMap() }
        } else {
            // 目录列不出来（Android 10 分区存储）或目录里没照片：退回 MediaStore 按路径列
            val media = runCatching { MediaIndex.queryCamera(appContext) }.getOrNull()
            if (media != null && (media.images.isNotEmpty() || media.videos.isNotEmpty())) {
                dcimJpgs = media.images.keys.map(::File)
                dcimMp4s = media.videos.keys.map(::File)
                imageIndex = media.images
            } else if (!hasImport) {
                if (!dirExists) throw ScanException("找不到目录 $SOURCE_DIR")
                // 目录在、MediaStore 也查不到：多半是没有读取权限（比如只授了视频权限），别报「没有照片」
                if (!dirReadable) throw ScanException("无法读取 $SOURCE_DIR，请到系统设置里检查相册权限")
                return emptyList() // 目录存在但确实没照片
            }
        }

        dcimMp4s = pairedMp4s(dcimJpgs, dcimMp4s)

        // 一次性合并后只调用一次 scanFiles(prune = true)，避免第二次调用把第一次的缓存 prune 掉
        val jpgs = dedupeByPath(dcimJpgs + importJpgs).sortedBy { it.name }
        val mp4s = dedupeByPath(dcimMp4s + importMp4s).sortedBy { it.name }
        val items = ScanCache.scanFiles(jpgs, mp4s, cache, onProgress, prune = true)
        return items.sortedBy { it.file.name }.map { item ->
            val path = item.file.absolutePath
            val uri = if (path in importPaths) null else imageIndex[path]?.let(MediaIndex::imageUri)
            GalleryItem(item, uri)
        }
    }

    /** 部分授权（Android 14+）：只信 MediaStore 授权范围，再加上不需要权限的应用内导入目录。 */
    private suspend fun scanPartial(cache: ScanCache, onProgress: (Int, Int) -> Unit): List<GalleryItem> {
        val media = MediaIndex.queryAll(appContext)
        val mediaJpgs = media.images.keys.map(::File)
        val mediaMp4s = pairedMp4s(mediaJpgs, media.videos.keys.map(::File))
        val (importJpgs, allImportMp4s) = importMediaFiles()
        val importMp4s = pairedMp4s(importJpgs, allImportMp4s)
        val importPaths = HashSet<String>()
        importJpgs.forEach { importPaths.add(it.absolutePath) }
        allImportMp4s.forEach { importPaths.add(it.absolutePath) }

        val jpgs = dedupeByPath(mediaJpgs + importJpgs).sortedBy { it.name }
        val mp4s = dedupeByPath(mediaMp4s + importMp4s).sortedBy { it.name }
        val items = ScanCache.scanFiles(jpgs, mp4s, cache, onProgress, prune = false)
        return items.sortedBy { it.file.name }.map { item ->
            val path = item.file.absolutePath
            val uri = if (path in importPaths) null else media.images[path]?.let(MediaIndex::imageUri)
            GalleryItem(item, uri)
        }
    }

    /** 没有任何相册权限：只扫应用内导入目录，不碰 MediaStore，也没有权限错误。 */
    private suspend fun scanImportOnly(cache: ScanCache, onProgress: (Int, Int) -> Unit): List<GalleryItem> {
        val (jpgs, allMp4s) = importMediaFiles()
        // 只有 MP4（孤儿视频）时 scanFiles 本来也不会产出条目，直接返回空
        if (jpgs.isEmpty()) return emptyList()
        val mp4s = pairedMp4s(jpgs, allMp4s)
        val items = ScanCache.scanFiles(jpgs, mp4s, cache, onProgress, prune = false)
        return items.sortedBy { it.file.name }.map { GalleryItem(it, null) }
    }

    /** 应用内导入目录（[ImportStore.dir]）下的 JPG/JPEG 和 MP4；`.part` 临时文件不会被匹配。 */
    private fun importMediaFiles(): Pair<List<File>, List<File>> =
        listDirMedia(ImportStore.dir(appContext), includeJpeg = true)

    /** 列出目录下的 JPG（按需含 JPEG）和 MP4，按文件名排序。 */
    private fun listDirMedia(dir: File, includeJpeg: Boolean): Pair<List<File>, List<File>> {
        val files = dir.listFiles { f -> f.isFile } ?: return emptyList<File>() to emptyList()
        val jpgs = ArrayList<File>()
        val mp4s = ArrayList<File>()
        for (file in files) {
            val name = file.name.lowercase()
            when {
                name.endsWith(".jpg") || (includeJpeg && name.endsWith(".jpeg")) -> jpgs.add(file)
                name.endsWith(".mp4") -> mp4s.add(file)
            }
        }
        jpgs.sortBy { it.name }
        mp4s.sortBy { it.name }
        return jpgs to mp4s
    }

    /** 合并相机目录和导入目录时按绝对路径去重，保留先出现的那个。 */
    private fun dedupeByPath(files: List<File>): List<File> {
        val seen = HashSet<String>()
        return files.filter { seen.add(it.absolutePath) }
    }

    /** 只保留能和同一来源的某张 JPG 按 base 配对的 MP4，避免合并相机目录和导入目录后跨目录误配。 */
    private fun pairedMp4s(jpgs: List<File>, mp4s: List<File>): List<File> {
        if (jpgs.isEmpty() || mp4s.isEmpty()) return emptyList()
        val bases = HashSet<String>()
        jpgs.forEach { bases.add(it.nameWithoutExtension) }
        return mp4s.filter { it.nameWithoutExtension in bases }
    }

    companion object {
        const val SOURCE_DIR = "DCIM/Camera"
        private const val PROGRESS_INTERVAL_MS = 80L
    }
}
