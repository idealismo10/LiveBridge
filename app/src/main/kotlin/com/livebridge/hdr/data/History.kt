package com.livebridge.hdr.data

import android.content.Context
import com.livebridge.core.CheckKind
import com.livebridge.core.CheckResult
import com.livebridge.core.Flavor
import com.livebridge.core.GainStats
import com.livebridge.core.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 一个输出文件：MediaStore 里的位置。 */
data class OutputRef(
    val uri: String,
    val name: String,
    /** 绝对路径，用于回看时交给 core 解析 */
    val path: String,
    val sizeBytes: Long,
    val mime: String,
)

/** 转换历史的一条记录。 */
data class HistoryEntry(
    val id: String,
    /** 同一次转换的批次 ID，记录页按它归到同一个「文件夹」。旧记录为空时按 id 单独成组。 */
    val sessionId: String,
    val timeMs: Long,
    val sourceName: String,
    val sourcePath: String,
    val sourceVideoName: String?,
    val flavor: Flavor,
    val target: Target,
    val outputs: List<OutputRef>,
    val checks: List<CheckResult>,
    val message: String,
    val elapsedMs: Long,
    val gainStats: GainStats?,
)

/**
 * 转换历史：JSON 文件存在应用私有目录，写入走「临时文件 + 改名」。
 * 加载和写入都在 IO 线程。
 */
class HistoryStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "history.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    init {
        scope.launch { _entries.value = load() }
    }

    suspend fun append(entry: HistoryEntry) = mutex.withLock {
        val next = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        _entries.value = next
        write(next)
    }

    suspend fun remove(id: String) = remove(setOf(id))

    suspend fun remove(ids: Set<String>) = mutex.withLock {
        if (ids.isEmpty()) return@withLock
        val next = _entries.value.filterNot { it.id in ids }
        _entries.value = next
        write(next)
    }

    /** 清空全部记录（设置页「清除记录和缓存」）。只删记录，不动已经输出的文件。 */
    suspend fun clear() = mutex.withLock {
        _entries.value = emptyList()
        write(emptyList())
    }

    private fun load(): List<HistoryEntry> = runCatching {
        if (!file.isFile) return@runCatching emptyList()
        val arr = JSONArray(file.readText())
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { obj -> decodeEntry(obj)?.let(::add) }
            }
        }
    }.getOrDefault(emptyList())

    private fun write(list: List<HistoryEntry>) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(encode(list))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun encode(list: List<HistoryEntry>): String {
        val arr = JSONArray()
        for (e in list) {
            val o = JSONObject()
            o.put("id", e.id)
            o.put("session", e.sessionId.ifEmpty { e.id })
            o.put("time", e.timeMs)
            o.put("sourceName", e.sourceName)
            o.put("sourcePath", e.sourcePath)
            o.put("sourceVideoName", e.sourceVideoName ?: JSONObject.NULL)
            o.put("flavor", e.flavor.name)
            o.put("target", e.target.name)
            o.put("message", e.message)
            o.put("elapsed", e.elapsedMs)
            val outs = JSONArray()
            for (out in e.outputs) {
                outs.put(
                    JSONObject()
                        .put("uri", out.uri)
                        .put("name", out.name)
                        .put("path", out.path)
                        .put("size", out.sizeBytes)
                        .put("mime", out.mime),
                )
            }
            o.put("outputs", outs)
            val checks = JSONArray()
            for (c in e.checks) {
                checks.put(
                    JSONObject()
                        .put("kind", c.kind.name)
                        .put("passed", c.passed)
                        .put("detail", c.detail),
                )
            }
            o.put("checks", checks)
            val g = e.gainStats
            if (g != null) {
                o.put(
                    "gain",
                    JSONObject()
                        .put("max", g.maxGainLog2.toDouble())
                        .put("mean", g.meanGainLog2.toDouble())
                        .put("coverage", g.coverage.toDouble())
                        .put("usedMask", g.usedMask)
                        .put("width", g.width)
                        .put("height", g.height),
                )
            }
            arr.put(o)
        }
        return arr.toString()
    }

    private fun decodeEntry(o: JSONObject): HistoryEntry? = runCatching {
        val flavor = enumOrNull<Flavor>(o.optString("flavor")) ?: return@runCatching null
        val target = enumOrNull<Target>(o.optString("target")) ?: return@runCatching null
        val outputs = o.optJSONArray("outputs")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val x = arr.optJSONObject(i) ?: continue
                    val uri = x.optString("uri")
                    if (uri.isEmpty()) continue
                    add(
                        OutputRef(
                            uri = uri,
                            name = x.optString("name"),
                            path = x.optString("path"),
                            sizeBytes = x.optLong("size"),
                            mime = x.optString("mime"),
                        ),
                    )
                }
            }
        }.orEmpty()
        val checks = o.optJSONArray("checks")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val x = arr.optJSONObject(i) ?: continue
                    val kind = enumOrNull<CheckKind>(x.optString("kind")) ?: continue
                    add(CheckResult(kind, x.optBoolean("passed"), x.optString("detail")))
                }
            }
        }.orEmpty()
        val gain = o.optJSONObject("gain")?.let { g ->
            GainStats(
                maxGainLog2 = g.optDouble("max", 0.0).toFloat(),
                meanGainLog2 = g.optDouble("mean", 0.0).toFloat(),
                coverage = g.optDouble("coverage", 0.0).toFloat(),
                usedMask = g.optBoolean("usedMask"),
                width = g.optInt("width"),
                height = g.optInt("height"),
            )
        }
        val id = o.optString("id").ifEmpty { return@runCatching null }
        HistoryEntry(
            id = id,
            sessionId = o.optString("session").ifEmpty { id },
            timeMs = o.optLong("time"),
            sourceName = o.optString("sourceName"),
            sourcePath = o.optString("sourcePath"),
            sourceVideoName = if (o.isNull("sourceVideoName")) null else o.optString("sourceVideoName"),
            flavor = flavor,
            target = target,
            outputs = outputs,
            checks = checks,
            message = o.optString("message"),
            elapsedMs = o.optLong("elapsed"),
            gainStats = gain,
        )
    }.getOrNull()

    private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? =
        if (name.isEmpty()) null else runCatching { enumValueOf<T>(name) }.getOrNull()

    private companion object {
        const val MAX_ENTRIES = 500
    }
}
