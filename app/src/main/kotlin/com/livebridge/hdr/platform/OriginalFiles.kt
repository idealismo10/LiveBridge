package com.livebridge.hdr.platform

import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.ImportStore
import java.io.File

/** 一次转换用到的源文件（原片）：JPG 主文件，可能还有配对 MP4。 */
data class OriginalFile(
    val name: String,
    val path: String,
    val isVideo: Boolean,
    /** MediaStore 里的 URI；应用内导入副本为 null */
    val mediaUri: Uri?,
    /** 应用私有导入目录里的副本，可直接删除（不需要系统授权） */
    val privateCopy: Boolean,
)

/** 一个转换批次里解析出来的「原文件」索引。 */
data class ResolvedOriginals(
    /** 原片仍在、可以在这里删除的文件（对应输出文件都还在） */
    val files: List<OriginalFile>,
    /** 原片已经不在相册 / 磁盘里，或者不在 MediaStore 无法删除的数量 */
    val skippedFiles: Int,
    /** 输出文件已经不在、因此保留原片的条目数 */
    val keptEntries: Int,
)

/**
 * 记录页批次文件夹里的「原文件」索引：按转换记录找到这批用过的源文件（JPG + 配对 MP4），
 * 不移动、不修改原片；用户确认输出无误后，再从系统相册删除。
 */
object OriginalFiles {

    /** 按历史记录解析这批原片；不访问网络，只查本地文件和 MediaStore。 */
    @Suppress("DEPRECATION")
    fun resolve(context: Context, entries: List<HistoryEntry>): ResolvedOriginals {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val importPrefix = ImportStore.dir(app).absolutePath + File.separator
        val seen = HashSet<String>()
        val files = ArrayList<OriginalFile>()
        var skippedFiles = 0
        var keptEntries = 0

        fun add(path: String, isVideo: Boolean) {
            if (path.isEmpty() || !seen.add(path)) return
            val file = File(path)
            val privateCopy = path.startsWith(importPrefix)
            if (privateCopy) {
                if (file.isFile) {
                    files.add(OriginalFile(file.name, path, isVideo, null, true))
                } else {
                    skippedFiles++
                }
                return
            }
            val uri = findMediaUri(resolver, path, file.name, isVideo)
            if (uri != null) {
                files.add(OriginalFile(file.name, path, isVideo, uri, false))
            } else {
                skippedFiles++
            }
        }

        for (entry in entries) {
            // 输出文件不齐就不删原片：宁可留着，也别让用户丢掉唯一一份。
            val outputsOk = entry.outputs.isNotEmpty() && entry.outputs.all { o ->
                o.path.isNotEmpty() && runCatching { File(o.path).isFile }.getOrDefault(false)
            }
            if (!outputsOk) {
                keptEntries++
                continue
            }
            add(entry.sourcePath, false)
            entry.sourceVideoName?.takeIf { it.isNotBlank() }?.let { videoName ->
                val parent = File(entry.sourcePath).parentFile
                if (parent != null) add(File(parent, videoName).path, true)
            }
        }
        return ResolvedOriginals(files = files, skippedFiles = skippedFiles, keptEntries = keptEntries)
    }

    /** 可交给系统删除请求的 MediaStore URI。 */
    fun mediaUris(files: List<OriginalFile>): List<Uri> =
        files.mapNotNull { it.mediaUri }.distinct()

    /**
     * Android 11+ 的系统删除确认请求。用户确认后系统才允许删除这些 MediaStore 文件；
     * 必须在 Activity 前台发起。
     */
    @RequiresApi(Build.VERSION_CODES.R)
    fun createDeleteRequest(context: Context, uris: List<Uri>): PendingIntent? {
        if (uris.isEmpty()) return null
        return runCatching {
            MediaStore.createDeleteRequest(context.applicationContext.contentResolver, uris)
        }.getOrNull()
    }

    /**
     * 系统确认通过后执行删除（API 30+）。createDeleteRequest 在部分系统上会直接删掉文件，
     * 在另一些系统上只是授权；这里先调 delete，再按「条目是否还在」兜底计数。
     */
    fun deleteApproved(context: Context, files: List<OriginalFile>): Int {
        val resolver = context.applicationContext.contentResolver
        var count = 0
        for (f in files) {
            if (f.privateCopy && runCatching { File(f.path).delete() }.getOrDefault(false)) count++
        }
        for (uri in mediaUris(files)) {
            val deleted = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
            if (deleted || !mediaExists(resolver, uri)) count++
        }
        return count
    }

    /** 只删应用内导入副本（不需要系统弹窗）。 */
    fun deletePrivateCopies(files: List<OriginalFile>): Int =
        files.filter { it.privateCopy }.count { runCatching { File(it.path).delete() }.getOrDefault(false) }

    /** Android 10 没有 createDeleteRequest：先直接删，遇到系统要求授权时返回对应的授权 IntentSender。 */
    sealed interface DeleteOne {
        data object Deleted : DeleteOne
        data object Gone : DeleteOne
        data class NeedConsent(val sender: android.content.IntentSender) : DeleteOne
        data object Failed : DeleteOne
    }

    @Suppress("DEPRECATION")
    fun deleteOne(context: Context, uri: Uri): DeleteOne {
        val resolver = context.applicationContext.contentResolver
        return try {
            val n = resolver.delete(uri, null, null)
            when {
                n > 0 -> DeleteOne.Deleted
                !mediaExists(resolver, uri) -> DeleteOne.Gone
                else -> DeleteOne.Failed
            }
        } catch (e: RecoverableSecurityException) {
            DeleteOne.NeedConsent(e.userAction.actionIntent.intentSender)
        } catch (t: Throwable) {
            DeleteOne.Failed
        }
    }

    /** 用户在系统弹窗里同意后，再删一次这一个文件；返回是否已删除。 */
    fun deleteAfterConsent(context: Context, uri: Uri): Boolean {
        val resolver = context.applicationContext.contentResolver
        val deleted = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        return deleted || !mediaExists(resolver, uri)
    }

    @Suppress("DEPRECATION")
    private fun findMediaUri(resolver: ContentResolver, path: String, name: String, isVideo: Boolean): Uri? {
        val collection = if (isVideo) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        try {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DATA} = ?",
                arrayOf(path),
                null,
            )?.use { c ->
                if (c.moveToFirst()) return ContentUris.withAppendedId(collection, c.getLong(0))
            }
        } catch (_: Throwable) {
            // 查不到就继续用下面的兜底
        }
        // 个别系统 DATA 查不到，按文件名 + 相对路径再试一次
        relativePathOf(path)?.let { rel ->
            try {
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                    arrayOf(name, rel),
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) return ContentUris.withAppendedId(collection, c.getLong(0))
                }
            } catch (_: Throwable) {
                // 同上
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun relativePathOf(path: String): String? {
        val root = Environment.getExternalStorageDirectory().absolutePath + File.separator
        if (!path.startsWith(root)) return null
        val parent = File(path).parent ?: return null
        val rel = parent.removePrefix(root).trim('/')
        return if (rel.isEmpty()) "" else "$rel/"
    }

    private fun mediaExists(resolver: ContentResolver, uri: Uri): Boolean = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)
}
