package com.livebridge.hdr

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.livebridge.core.AssetReport
import com.livebridge.core.CheckResult
import com.livebridge.core.ConvertOptions
import com.livebridge.core.ConvertResult
import com.livebridge.core.Flavor
import com.livebridge.core.LiveBridge
import com.livebridge.core.ScanItem
import com.livebridge.core.Stage
import com.livebridge.core.Target
import com.livebridge.hdr.data.AppSettings
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.data.ScanRepository
import com.livebridge.hdr.platform.AndroidPixelDecoder
import com.livebridge.hdr.platform.HdrPreviewLoader
import com.livebridge.hdr.platform.MediaOutput
import com.livebridge.hdr.platform.SimulatedHdr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 相册页顶部的筛选。 */
enum class GalleryFilter(@param:StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    CONVERTIBLE(R.string.filter_convertible),
    LIVE(R.string.filter_live),
    HDR(R.string.filter_hdr),
    SKIPPED(R.string.filter_skipped),
    ;

    fun matches(item: GalleryItem): Boolean {
        val scan = item.item
        return when (this) {
            ALL -> true
            CONVERTIBLE -> scan.canConvert
            LIVE -> scan.flavor.hasMotion
            HDR -> scan.flavor.hasHdr
            SKIPPED -> scan.skip != null
        }
    }
}

/** 底部导航的四个目的地。 */
enum class Tab(@param:StringRes val labelRes: Int, @param:DrawableRes val iconRes: Int) {
    GALLERY(R.string.tab_gallery, R.drawable.ic_gallery),
    TASKS(R.string.tab_tasks, R.drawable.ic_tasks),
    HISTORY(R.string.tab_history, R.drawable.ic_history),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
}

/** 详情页单张转换的结果（给结果对话框用）。 */
data class ConversionOutcome(
    val ok: Boolean,
    val message: String,
    val checks: List<CheckResult> = emptyList(),
    val outputs: List<java.io.File> = emptyList(),
)

/** 任务页的一张卡片。 */
data class ConvertTask(
    val id: String,
    val item: ScanItem,
    val target: Target,
    val stage: Stage? = null,
    val progress: Float = 0f,
    val running: Boolean = true,
    val result: ConvertResult? = null,
    val error: String? = null,
) {
    val finished: Boolean get() = !running
    val failed: Boolean get() = error != null || result?.ok == false
}

/** 详情页状态。位图只在这个 StateFlow 里活，离开页面就释放。 */
data class DetailState(
    val item: GalleryItem? = null,
    val loading: Boolean = false,
    val report: AssetReport? = null,
    val error: String? = null,
    val sdr: Bitmap? = null,
    val simulated: SimulatedHdr? = null,
    val previewError: String? = null,
    val converting: Boolean = false,
    val result: ConvertResult? = null,
) {
    val scanItem: ScanItem? get() = item?.item
}

/**
 * 进程内唯一的界面状态持有者。IO 全部切到 [Dispatchers.IO]，
 * 对外只暴露不可变数据类 + [StateFlow]。
 */
class MainViewModel {

    private val appContext = AppGraph.appContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository = ScanRepository(appContext)
    private val mediaOutput = MediaOutput(appContext)

    val settings: StateFlow<AppSettings> = AppGraph.settings.state
    val history: StateFlow<List<HistoryEntry>> = AppGraph.history.entries

    private val _items = MutableStateFlow<List<GalleryItem>>(emptyList())
    val items: StateFlow<List<GalleryItem>> = _items.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _scanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val scanProgress: StateFlow<Pair<Int, Int>?> = _scanProgress.asStateFlow()

    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    private val _filter = MutableStateFlow(GalleryFilter.ALL)
    val filter: StateFlow<GalleryFilter> = _filter.asStateFlow()

    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    private val _tasks = MutableStateFlow<List<ConvertTask>>(emptyList())
    val tasks: StateFlow<List<ConvertTask>> = _tasks.asStateFlow()

    private val _detail = MutableStateFlow(DetailState())
    val detail: StateFlow<DetailState> = _detail.asStateFlow()

    // ---------- 相册 ----------

    init {
        // 启动即增量扫描：有缓存时只识别新增 / 变化的文件，几乎秒开
        scan()
    }

    fun scan() {
        if (_scanning.value) return
        _scanning.value = true
        _scanError.value = null
        _scanProgress.value = 0 to 0
        scope.launch {
            try {
                val result = repository.scan { done, total -> _scanProgress.value = done to total }
                _items.value = result
                // 扫描后把已经不存在的选择丢掉
                val keys = result.mapTo(HashSet()) { it.key }
                _selected.update { it.filter { key -> key in keys }.toSet() }
            } catch (t: Throwable) {
                _scanError.value = t.message ?: t.toString()
            } finally {
                _scanning.value = false
                _scanProgress.value = null
            }
        }
    }

    fun setFilter(filter: GalleryFilter) {
        _filter.value = filter
    }

    fun toggleSelection(key: String) {
        _selected.update { if (key in it) it - key else it + key }
    }

    fun selectAll(visible: List<GalleryItem>) {
        _selected.value = visible.mapTo(HashSet()) { it.key }
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    /** 可转换的筛选结果。 */
    fun convertible(items: List<GalleryItem>): List<GalleryItem> = items.filter { it.item.canConvert }

    // ---------- 转换 ----------

    /**
     * 批量转换：并发 2，输出发布到 MediaStore，再写历史。
     * 状态通过 [tasks] 暴露给任务页。
     */
    fun startConversion(items: List<ScanItem>, target: Target) {
        val convertible = items.filter { it.canConvert }
        if (convertible.isEmpty()) return
        val options = settings.value.toConvertOptions(target)
        val batch = convertible.map {
            ConvertTask(id = UUID.randomUUID().toString(), item = it, target = target)
        }
        _tasks.update { it + batch }
        scope.launch {
            val semaphore = Semaphore(2)
            batch.map { task ->
                launch { semaphore.withPermit { runTask(task, options) } }
            }.joinAll()
        }
    }

    fun retryTask(id: String) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        if (task.running) return
        markTask(id) { it.copy(running = true, stage = null, progress = 0f, error = null, result = null) }
        val options = settings.value.toConvertOptions(task.target)
        scope.launch { runTask(task.copy(running = true, stage = null, progress = 0f, error = null, result = null), options) }
    }

    private fun markTask(id: String, transform: (ConvertTask) -> ConvertTask) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private suspend fun runTask(task: ConvertTask, options: ConvertOptions) {
        markTask(task.id) { it.copy(running = true, stage = Stage.PROBE, progress = 0f, error = null) }
        val outDir = File(appContext.cacheDir, "convert/${task.id}")
        try {
            val result = withContext(Dispatchers.IO) {
                outDir.mkdirs()
                LiveBridge.convert(task.item, outDir, options, AndroidPixelDecoder()) { stage, progress ->
                    markTask(task.id) { it.copy(stage = stage, progress = progress.coerceIn(0f, 1f)) }
                }
            }
            val outputs = if (result.ok) publish(result) else emptyList()
            if (result.ok) appendHistory(task.item, task.target, result, outputs)
            markTask(task.id) {
                it.copy(
                    running = false,
                    stage = if (result.ok) Stage.DONE else Stage.VERIFY,
                    progress = 1f,
                    result = if (result.ok) result.copy(outputs = outputs.map { o -> File(o.path) }) else result,
                    error = if (result.ok) null else result.message,
                )
            }
        } catch (t: Throwable) {
            markTask(task.id) {
                it.copy(running = false, progress = 1f, error = t.message ?: t.toString())
            }
        } finally {
            withContext(Dispatchers.IO) { outDir.deleteRecursively() }
        }
    }

    private suspend fun publish(result: ConvertResult): List<OutputRef> = withContext(Dispatchers.IO) {
        val dir = settings.value.outputDir
        result.outputs.map { mediaOutput.publish(it, dir) }
    }

    private suspend fun appendHistory(
        item: ScanItem,
        target: Target,
        result: ConvertResult,
        outputs: List<OutputRef>,
    ) {
        AppGraph.history.append(
            HistoryEntry(
                id = UUID.randomUUID().toString(),
                timeMs = System.currentTimeMillis(),
                sourceName = item.name,
                sourcePath = item.file.absolutePath,
                sourceVideoName = item.video?.name,
                flavor = item.flavor,
                target = target,
                outputs = outputs,
                checks = result.checks,
                message = result.message,
                elapsedMs = result.elapsedMs,
                gainStats = result.gainStats,
            ),
        )
    }

    // ---------- 详情 ----------

    fun openDetail(item: GalleryItem) {
        val current = _detail.value
        if (current.item?.key == item.key && (current.loading || current.report != null)) return
        _detail.value = DetailState(item = item, loading = true)
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching { LiveBridge.probe(item.item.file, item.item.video) }.getOrNull()
            }
            if (report == null) {
                _detail.update { it.copy(loading = false, error = "无法解析这个文件") }
                return@launch
            }
            val sdr = withContext(Dispatchers.IO) {
                runCatching { AndroidPixelDecoder.decodeBitmap(item.item.file, DETAIL_PREVIEW_EDGE) }.getOrNull()
            }
            _detail.update { it.copy(loading = false, report = report, sdr = sdr) }
            if (report.flavor.hasHdr) {
                val simulated = HdrPreviewLoader.simulate(
                    context = appContext,
                    file = item.item.file,
                    report = report,
                    params = settings.value.toHdrParams(),
                    minMaxGain = settings.value.minMaxGain,
                )
                _detail.update {
                    it.copy(
                        simulated = simulated,
                        previewError = if (simulated == null) "没有可模拟的 HDR 信息" else null,
                    )
                }
            } else {
                _detail.update { it.copy(previewError = "这张照片没有 HDR 信息") }
            }
        }
    }

    fun closeDetail() {
        _detail.value = DetailState()
    }

    fun dismissDetailResult() {
        _detail.update { it.copy(result = null) }
    }

    /** 详情页底部操作：转换这一张，结果留在对话框里。 */
    fun convertDetail(target: Target) {
        val state = _detail.value
        val item = state.scanItem ?: return
        if (state.converting) return
        _detail.update { it.copy(converting = true, result = null) }
        val options = settings.value.toConvertOptions(target)
        scope.launch {
            val outDir = File(appContext.cacheDir, "detail/${UUID.randomUUID()}")
            val result = try {
                withContext(Dispatchers.IO) {
                    outDir.mkdirs()
                    LiveBridge.convert(item, outDir, options, AndroidPixelDecoder())
                }
            } catch (t: Throwable) {
                ConvertResult(
                    ok = false,
                    outputs = emptyList(),
                    checks = emptyList(),
                    skip = null,
                    message = t.message ?: t.toString(),
                    elapsedMs = 0L,
                    gainStats = null,
                )
            }
            if (result.ok) {
                val outputs = runCatching { publish(result) }.getOrDefault(emptyList())
                if (outputs.isNotEmpty()) appendHistory(item, target, result, outputs)
            }
            withContext(Dispatchers.IO) { outDir.deleteRecursively() }
            _detail.update { it.copy(converting = false, result = result) }
        }
    }

    // ---------- 记录 ----------

    fun openOutput(output: OutputRef) {
        runCatching { appContext.startActivity(mediaOutput.viewIntent(output)) }
    }

    fun deleteHistory(entry: HistoryEntry, onFinished: (Boolean) -> Unit) {
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                if (entry.outputs.isEmpty()) true else mediaOutput.delete(entry.outputs)
            }
            if (deleted) AppGraph.history.remove(entry.id)
            onFinished(deleted)
        }
    }

    // ---------- 设置 ----------

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        AppGraph.settings.update(transform)
    }

    companion object {
        const val DETAIL_PREVIEW_EDGE = 1600
    }
}

/** 供 UI 判定的形态文案（core 已带中文 label，这里只做 null 安全）。 */
fun Flavor.displayLabel(): String = label
