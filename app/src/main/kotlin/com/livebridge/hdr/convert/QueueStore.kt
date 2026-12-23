package com.livebridge.hdr.convert

import android.content.Context
import com.livebridge.core.Target
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 一条「还没转换完」的持久化任务。 */
data class PersistedTask(
    val sourcePath: String,
    val videoPath: String?,
    val target: Target,
    /** 同一次转换的批次 ID；旧版队列文件没有这个字段，恢复时按新的同一批次处理。 */
    val sessionId: String = "",
)

/**
 * 转换队列的落盘：进程被杀后下次能恢复「还没完成的任务」。
 * 存 filesDir/convert_queue.json，写走「临时文件 + 改名」，集合为空时删文件。
 * 方法都是同步的小文件 IO，由调用方（ConvertManager）保证在 IO 线程调用；这里用锁串行化，避免并发写坏临时文件。
 */
class QueueStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()

    fun load(): List<PersistedTask> = synchronized(lock) { loadLocked() }

    fun save(tasks: List<PersistedTask>) = synchronized(lock) { saveLocked(tasks) }

    fun clear() = synchronized(lock) { file.delete() }

    /** 上次写盘时间（文件不存在则为 0），用于界面上显示「何时中断」。 */
    fun savedAtMs(): Long = synchronized(lock) { if (file.isFile) file.lastModified() else 0L }

    private fun loadLocked(): List<PersistedTask> = runCatching {
        if (!file.isFile) return@runCatching emptyList()
        val arr = JSONArray(file.readText())
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { obj -> decode(obj)?.let(::add) }
            }
        }
    }.getOrDefault(emptyList())

    private fun saveLocked(tasks: List<PersistedTask>) {
        if (tasks.isEmpty()) {
            file.delete()
            return
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(encode(tasks))
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun encode(tasks: List<PersistedTask>): String {
        val arr = JSONArray()
        for (t in tasks) {
            arr.put(
                JSONObject()
                    .put("source", t.sourcePath)
                    .put("video", t.videoPath ?: JSONObject.NULL)
                    .put("target", t.target.name)
                    .put("session", t.sessionId),
            )
        }
        return arr.toString()
    }

    private fun decode(o: JSONObject): PersistedTask? = runCatching {
        val target = enumOrNull<Target>(o.optString("target")) ?: return@runCatching null
        val source = o.optString("source")
        if (source.isEmpty()) return@runCatching null
        PersistedTask(
            sourcePath = source,
            videoPath = if (o.isNull("video")) null else o.optString("video"),
            target = target,
            sessionId = o.optString("session"),
        )
    }.getOrNull()

    private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? =
        if (name.isEmpty()) null else runCatching { enumValueOf<T>(name) }.getOrNull()

    private companion object {
        const val FILE_NAME = "convert_queue.json"
    }
}
