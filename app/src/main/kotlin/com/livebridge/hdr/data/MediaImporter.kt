package com.livebridge.hdr.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.livebridge.hdr.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** 一次导入的结果：成功 / 跳过（不是 JPG/MP4）/ 失败的数量，成功落盘的文件和可读提示。 */
data class ImportResult(
    val imported: Int,
    val skipped: Int,
    val failed: Int,
    val files: List<File>,
    val message: String? = null,
)

/**
 * 系统照片选择器（`PickMultipleVisualMedia`）返回的 `content://` URI 导入器。
 *
 * 不需要存储权限、不写 MediaStore：把选中的 JPG/MP4 流式复制到 [ImportStore.dir] 应用私有目录，
 * 之后由 [ScanRepository] 像普通文件一样扫描。只支持 JPEG/JPG 图片和 MP4 视频。
 */
object MediaImporter {

    private const val BUFFER_SIZE = 64 * 1024
    private const val COLUMN_MIME_TYPE = "mime_type"
    private const val FALLBACK_NAME = "imported"

    private enum class Kind { JPG, MP4, SKIP }

    private data class Probe(val uri: Uri, val name: String, val kind: Kind)

    /**
     * 导入 [uris]。在 IO 线程执行；[onProgress] 的 total 是实际要导入的文件数（不含跳过的类型），
     * 每完成一个文件回调一次。失败的文件不会留下 `.part` 或半成品。
     */
    suspend fun import(
        context: Context,
        uris: List<Uri>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ImportResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver

        // 先一次性查完元数据：DISPLAY_NAME / MIME_TYPE，确定哪些要导入、最终叫什么名字
        val probes = uris.map { uri -> probe(resolver, uri) }
        val skipped = probes.count { it.kind == Kind.SKIP }
        val importables = probes.filter { it.kind != Kind.SKIP }

        if (importables.isEmpty()) {
            val message = when {
                uris.isEmpty() -> appContext.getString(R.string.import_error_empty)
                else -> appContext.getString(R.string.import_error_unsupported)
            }
            return@withContext ImportResult(0, skipped, 0, emptyList(), message)
        }

        // 所有文件一起分配名字，JPG+MP4 同名 base 共享后缀，保证后续能配对
        val destinations = ImportStore.allocate(appContext, importables.map { it.name })
        val total = importables.size
        onProgress(0, total)

        val files = ArrayList<File>(total)
        var failed = 0
        var done = 0
        for (index in importables.indices) {
            coroutineContext.ensureActive()
            val probe = importables[index]
            val dest = destinations[index]
            if (copyOne(resolver, probe.uri, dest)) {
                files.add(dest)
            } else {
                failed++
            }
            done++
            onProgress(done, total)
        }

        val imported = files.size
        val message = if (imported == 0) {
            appContext.getString(if (failed > 0) R.string.import_error_failed else R.string.import_error_unsupported)
        } else {
            null
        }
        ImportResult(imported, skipped, failed, files, message)
    }

    /** 把一个 URI 直接复制到指定路径（用于给单张分享补选同名的另一半文件）。 */
    suspend fun importTo(context: Context, uri: Uri, dest: File): Boolean {
        val resolver = context.applicationContext.contentResolver
        return withContext(Dispatchers.IO) { copyOne(resolver, uri, dest) }
    }

    /** 查询一个 URI 的显示名和 MIME，判断类型并补全扩展名。查询失败不抛出，尽量用 URI 兜底。 */
    private fun probe(resolver: ContentResolver, uri: Uri): Probe {
        var displayName: String? = null
        var mime: String? = null

        // 首选同时查两列；个别 provider 不认 mime_type 列时会整条查询失败
        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, COLUMN_MIME_TYPE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) displayName = cursor.getString(nameIndex)
                    val mimeIndex = cursor.getColumnIndex(COLUMN_MIME_TYPE)
                    if (mimeIndex >= 0 && !cursor.isNull(mimeIndex)) mime = cursor.getString(mimeIndex)
                }
            }
        } catch (_: Throwable) {
            // 走下面的分步兜底
        }

        if (displayName == null) {
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0 && !cursor.isNull(nameIndex)) displayName = cursor.getString(nameIndex)
                    }
                }
            } catch (_: Throwable) {
                // 名称缺失时用 URI 最后一段兜底
            }
        }
        if (mime == null) {
            mime = try {
                resolver.getType(uri)
            } catch (_: Throwable) {
                null
            }
        }
        if (displayName.isNullOrBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        }

        val kind = kindOf(mime, displayName)
        return Probe(uri, normalizeName(displayName, kind), kind)
    }

    /** MIME 优先，其次扩展名；只认 JPEG/JPG 图片和 MP4 视频，其他都是 SKIP。 */
    private fun kindOf(mime: String?, name: String?): Kind {
        when (mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)) {
            "image/jpeg", "image/jpg", "image/pjpeg" -> return Kind.JPG
            "video/mp4" -> return Kind.MP4
        }
        val lower = name?.lowercase(Locale.ROOT) ?: return Kind.SKIP
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> Kind.JPG
            lower.endsWith(".mp4") -> Kind.MP4
            else -> Kind.SKIP
        }
    }

    /** 清理显示名并在缺少扩展名时按类型补全（image/jpeg → .jpg，video/mp4 → .mp4）。 */
    private fun normalizeName(displayName: String?, kind: Kind): String {
        val raw = displayName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: FALLBACK_NAME
        val lower = raw.lowercase(Locale.ROOT)
        return when (kind) {
            Kind.JPG -> if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) raw else "$raw.jpg"
            Kind.MP4 -> if (lower.endsWith(".mp4")) raw else "$raw.mp4"
            Kind.SKIP -> raw
        }
    }

    /**
     * 流式复制一个 URI 到 [dest]：先写 `dest.part`，成功后再 rename。
     * 同一目录内 rename 失败时退回复制到最终文件再删临时文件；任何失败都删掉临时文件。
     */
    private fun copyOne(resolver: ContentResolver, uri: Uri, dest: File): Boolean {
        val part = ImportStore.partFile(dest)
        return try {
            val input = resolver.openInputStream(uri) ?: throw IOException("无法打开 $uri")
            input.use { source ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count > 0) output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            }
            if (part.renameTo(dest)) {
                true
            } else {
                // 同目录 rename 失败：复制内容到最终文件，再删临时文件
                try {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                    true
                } catch (t: Throwable) {
                    dest.delete()
                    throw t
                }
            }
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (_: Throwable) {
            part.delete()
            false
        }
    }
}
