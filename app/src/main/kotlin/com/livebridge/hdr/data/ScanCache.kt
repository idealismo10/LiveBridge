package com.livebridge.hdr.data

import android.content.Context
import com.livebridge.core.Flavor
import com.livebridge.core.LiveBridge
import com.livebridge.core.ScanItem
import com.livebridge.core.SkipReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 扫描结果的增量缓存。
 *
 * key = 绝对路径；value = (size, mtime, 识别结果)。
 * 文件的 size 和 mtime 都没变就复用上次的识别结果，只重新识别新增 / 被修改过的文件。
 * 缓存是best-effort：读写失败不影响扫描，只是退回全量。
 */
class ScanCache(context: Context) {

    private val file = File(context.cacheDir, "scan_cache.json")
    private val mutex = Mutex()
    private var map: Map<String, Entry>? = null

    private data class Entry(val size: Long, val mtime: Long, val flavor: Flavor, val width: Int, val height: Int,
                             val liveId: String?, val maxGain: Float?, val hasMask: Boolean, val skip: SkipReason?)

    /** 按文件当前的 size/mtime 查缓存；没有或已变化返回 null。 */
    suspend fun lookup(f: File): Cached? {
        val m = map ?: load()
        val e = m[f.absolutePath] ?: return null
        if (e.size != f.length() || e.mtime != f.lastModified()) return null
        return Cached(e.flavor, e.width, e.height, e.liveId, e.maxGain, e.hasMask, e.skip)
    }

    /** 把一批文件的识别结果合并进缓存并落盘。 */
    suspend fun store(items: List<ScanItem>, probed: Set<String>) = mutex.withLock {
        val m = (map ?: load()).toMutableMap()
        for (item in items) {
            if (item.file.absolutePath !in probed) continue
            m[item.file.absolutePath] = Entry(
                item.sizeBytes, item.dateModified, item.flavor, item.width, item.height,
                item.livePhotoId, item.maxGain, item.hasMask, item.skip,
            )
        }
        // 已经不存在的文件清掉
        val alive = items.mapTo(HashSet()) { it.file.absolutePath }
        m.keys.retainAll(alive)
        map = m
        runCatching { write(m) }
    }

    private suspend fun load(): Map<String, Entry> = withContext(Dispatchers.IO) {
        map?.let { return@withContext it }
        val loaded = runCatching {
            if (!file.exists()) return@runCatching emptyMap()
            val arr = JSONArray(file.readText())
            val out = HashMap<String, Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val path = o.getString("p")
                out[path] = Entry(
                    o.getLong("s"), o.getLong("m"),
                    Flavor.valueOf(o.getString("f")),
                    o.getInt("w"), o.getInt("h"),
                    o.optString("id").ifEmpty { null },
                    if (o.has("g")) o.getDouble("g").toFloat() else null,
                    o.getBoolean("k"),
                    o.optString("r").ifEmpty { null }?.let { runCatching { SkipReason.valueOf(it) }.getOrNull() },
                )
            }
            out
        }.getOrDefault(emptyMap())
        map = loaded
        loaded
    }

    private fun write(m: Map<String, Entry>) {
        val arr = JSONArray()
        for ((p, e) in m) {
            val o = JSONObject()
            o.put("p", p).put("s", e.size).put("m", e.mtime).put("f", e.flavor.name)
            o.put("w", e.width).put("h", e.height)
            o.put("id", e.liveId ?: "")
            if (e.maxGain != null) o.put("g", e.maxGain.toDouble())
            o.put("k", e.hasMask)
            o.put("r", e.skip?.name ?: "")
            arr.put(o)
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    data class Cached(
        val flavor: Flavor, val width: Int, val height: Int,
        val liveId: String?, val maxGain: Float?, val hasMask: Boolean, val skip: SkipReason?,
    )

    companion object {
        /**
         * 增量扫描：对 [dir] 里每个 JPG，先查缓存，命中就跳过识别；没命中的交给 [LiveBridge.probe]。
         * 配对视频的变化（新增 / 删除 mp4）会让对应 JPG 的缓存失效，因为视频存在与否会影响 flavor。
         */
        suspend fun scanIncremental(dir: File, cache: ScanCache, onProgress: (done: Int, total: Int) -> Unit): List<ScanItem> =
            withContext(Dispatchers.IO) {
                val jpgs = dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".jpg") }?.sortedBy { it.name } ?: emptyList()
                val mp4s = HashMap<String, File>()
                dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".mp4") }?.forEach { mp4s[it.nameWithoutExtension] = it }

                val out = ArrayList<ScanItem>(jpgs.size)
                val probed = HashSet<String>()
                var done = 0
                for (jpg in jpgs) {
                    val video = mp4s[jpg.nameWithoutExtension]
                    val c = cache.lookup(jpg)
                    val item = if (c != null) {
                        // 命中缓存，但要确认视频配对状态没变：缓存里的 flavor 带「实况」而视频现在没了 → 重新识别
                        val cachedHasVideo = c.flavor.hasMotion
                        if (cachedHasVideo != (video != null)) {
                            probeFresh(jpg, video).also { probed.add(jpg.absolutePath) }
                        } else {
                            ScanItem(jpg, video, c.flavor, c.width, c.height, jpg.length(), jpg.lastModified(),
                                c.liveId, c.maxGain, c.hasMask, null, null, null, c.skip)
                        }
                    } else {
                        probeFresh(jpg, video).also { probed.add(jpg.absolutePath) }
                    }
                    out.add(item)
                    done++
                    onProgress(done, jpgs.size)
                }
                cache.store(out, probed)
                out
            }

        private fun probeFresh(jpg: File, video: File?): ScanItem {
            val r = LiveBridge.probe(jpg, video)
            return ScanItem(
                jpg, video, r.flavor, r.image.width, r.image.height, jpg.length(), jpg.lastModified(),
                r.vivo?.livePhotoId, r.vivo?.maxGain, r.vivo?.maskBytes != null,
                r.videoInfo?.durationMs, r.videoInfo?.codec, r.videoInfo?.fullRange, r.skip,
            )
        }
    }
}
