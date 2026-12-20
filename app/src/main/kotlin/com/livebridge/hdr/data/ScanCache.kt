package com.livebridge.hdr.data

import android.content.Context
import com.livebridge.core.Flavor
import com.livebridge.core.LiveBridge
import com.livebridge.core.ScanItem
import com.livebridge.core.SkipReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 扫描结果的增量缓存。
 *
 * key = 绝对路径；value = (size, mtime, 识别结果)。
 * 文件的 size 和 mtime 都没变就复用上次的识别结果，只重新识别新增 / 被修改过的文件。
 * 缓存是best-effort：读写失败不影响扫描，只是退回全量。
 */
class ScanCache(context: Context) {

    private val file = File(context.cacheDir, CACHE_FILE)
    private val mutex = Mutex()
    private var map: Map<String, Entry>? = null

    private data class Entry(val size: Long, val mtime: Long, val flavor: Flavor, val width: Int, val height: Int,
                             val liveId: String?, val maxGain: Float?, val hasMask: Boolean, val skip: SkipReason?,
                             /** 识别时有没有配上视频；旧缓存没有这一项（null），一律当没命中。 */
                             val videoPresent: Boolean?)

    /** 缓存整体加载一次（多线程扫描前先调用，避免每个线程各读一遍文件）。 */
    suspend fun warmUp() {
        load()
    }

    /**
     * 缓存已加载后的同步查询，可在任意线程调用；没加载过就当没命中。
     * [video] 是这次扫描给这张照片配上的视频（没有就传 null）：配对状态和缓存里记的不一样就重新识别。
     */
    fun lookupLoaded(f: File, video: File?): Cached? {
        val m = map ?: return null
        val e = m[f.absolutePath] ?: return null
        if (e.size != f.length() || e.mtime != f.lastModified()) return null
        if (e.videoPresent != (video != null)) return null
        return Cached(e.flavor, e.width, e.height, e.liveId, e.maxGain, e.hasMask, e.skip)
    }

    /** 把一批文件的识别结果合并进缓存并落盘。[prune] 为 true 时清掉本次列表之外的旧条目。 */
    suspend fun store(items: List<ScanItem>, probed: Set<String>, prune: Boolean = true) = mutex.withLock {
        val m = (map ?: load()).toMutableMap()
        for (item in items) {
            if (item.file.absolutePath !in probed) continue
            m[item.file.absolutePath] = Entry(
                item.sizeBytes, item.dateModified, item.flavor, item.width, item.height,
                item.livePhotoId, item.maxGain, item.hasMask, item.skip, item.video != null,
            )
        }
        if (prune) {
            // 已经不存在的文件清掉
            val alive = items.mapTo(HashSet()) { it.file.absolutePath }
            m.keys.retainAll(alive)
        }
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
                    if (o.has("v")) o.getBoolean("v") else null,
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
            if (e.videoPresent != null) o.put("v", e.videoPresent)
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
         * 扫描缓存文件名（cacheDir 下）。
         *
         * 识别逻辑变化时换文件名，保证升级后旧判定不会被缓存继续沿用。
         * v2：不再把 vivo 尾块 version=2200 当作相册编辑副本。
         */
        private const val CACHE_FILE = "scan_cache_v2.json"
        private const val LEGACY_CACHE_FILE = "scan_cache.json"

        /** 删除扫描缓存文件（「清除记录和缓存」用）。 */
        fun clear(context: Context) {
            File(context.cacheDir, CACHE_FILE).delete()
            File(context.cacheDir, LEGACY_CACHE_FILE).delete()
        }

        /**
         * 增量扫描：对 [dir] 里每个 JPG，先查缓存，命中就跳过识别；没命中的交给 [LiveBridge.scanItem]。
         * 配对视频的变化（新增 / 删除 mp4）会让对应 JPG 的缓存失效，因为视频存在与否会影响识别结果。
         */
        suspend fun scanIncremental(dir: File, cache: ScanCache, onProgress: (done: Int, total: Int) -> Unit): List<ScanItem> =
            withContext(Dispatchers.IO) {
                val jpgs = dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".jpg") }?.sortedBy { it.name } ?: emptyList()
                val mp4s = dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".mp4") }?.toList() ?: emptyList()
                scanFiles(jpgs, mp4s, cache, onProgress)
            }

        /**
         * 对给定的 JPG / MP4 列表做增量扫描并配对（同名 jpg 和 mp4 配成实况）。
         * [prune] 为 true 时（完整授权）清掉缓存里已不在本次列表中的条目；部分授权时传 false，
         * 免得每次切换授权范围都丢掉其它文件的缓存、退回全量重扫。
         *
         * 识别用多线程：手机上每个文件的 open / read 都要过存储的 FUSE，耗时以毫秒计，
         * 单线程 1309 张要一分多钟，4 个线程并行后是十几秒。
         */
        suspend fun scanFiles(
            jpgs: List<File>,
            mp4s: List<File>,
            cache: ScanCache,
            onProgress: (done: Int, total: Int) -> Unit,
            prune: Boolean = true,
        ): List<ScanItem> = withContext(Dispatchers.IO) {
                // 配对只在同一目录内进行：把相机目录和导入目录合并扫描时，同名 base 不会跨目录配错。
                val videoByBase = HashMap<String, File>()
                mp4s.forEach { videoByBase[pairKey(it)] = it }
                cache.warmUp()
                val total = jpgs.size
                val done = AtomicInteger(0)
                val probed = ConcurrentHashMap.newKeySet<String>()
                val one: (File) -> ScanItem = { jpg ->
                    val video = videoByBase[pairKey(jpg)]
                    val c = cache.lookupLoaded(jpg, video)
                    // 能不能复用只看「识别时有没有配上视频」这一项（缓存里记着）。
                    // 不能只看 flavor 带不带「实况」：没配到视频时也能从尾块认出实况，但 skip 会是「不是实况照片」，
                    // 等视频回来后如果照旧复用，照片就一直显示不能转。
                    val item = if (c != null) {
                        ScanItem(jpg, video, c.flavor, c.width, c.height, jpg.length(), jpg.lastModified(),
                            c.liveId, c.maxGain, c.hasMask, null, null, null, c.skip)
                    } else {
                        probeFresh(jpg, video).also { probed.add(jpg.absolutePath) }
                    }
                    onProgress(done.incrementAndGet(), total)
                    item
                }

                val workers = minOf(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1)
                val out = if (workers <= 1 || total < 64) {
                    jpgs.map(one)
                } else {
                    coroutineScope {
                        val chunk = (total + workers - 1) / workers
                        jpgs.chunked(chunk).map { part -> async { part.map(one) } }.awaitAll().flatten()
                    }
                }
                cache.store(out, probed, prune)
                out
            }

        private fun pairKey(file: File): String =
            (file.parentFile?.absolutePath ?: "") + "\u0000" + file.nameWithoutExtension

        /**
         * 识别一张没命中缓存的照片。
         *
         * 用 core 的轻量扫描（只读文件头尾），不用完整解析：完整解析要把整个文件读完找主图 EOI，
         * 1309 张首次全量扫描实测要 4.5 分钟。转换前 core 会再完整解析一次，识别结果以那时为准。
         */
        private fun probeFresh(jpg: File, video: File?): ScanItem = LiveBridge.scanItem(jpg, video)
    }
}
