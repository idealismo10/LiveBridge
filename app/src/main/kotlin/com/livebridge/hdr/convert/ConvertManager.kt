package com.livebridge.hdr.convert

import android.content.Context
import com.livebridge.core.ConvertResult
import com.livebridge.core.LiveBridge
import com.livebridge.core.ScanItem
import com.livebridge.core.Stage
import com.livebridge.core.Target
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.platform.AndroidPixelDecoder
import com.livebridge.hdr.platform.MediaOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 转换队列里的一张任务。 */
data class ConvertTask(
    val id: String,
    val item: ScanItem,
    val target: Target,
    /** null = 还没开始 */
    val stage: Stage? = null,
    val progress: Float = 0f,
    val running: Boolean = true,
    val cancelled: Boolean = false,
    val result: ConvertResult? = null,
    val error: String? = null,
) {
    val finished: Boolean get() = !running
    val failed: Boolean get() = error != null || result?.ok == false
    val succeeded: Boolean get() = result?.ok == true
}

/** 队列整体状态：界面上的进度条、通知都用它。 */
data class QueueState(
    val tasks: List<ConvertTask> = emptyList(),
    val running: Boolean = false,
) {
    val total: Int get() = tasks.size
    val done: Int get() = tasks.count { it.finished }
    val ok: Int get() = tasks.count { it.succeeded }
    val failed: Int get() = tasks.count { it.finished && it.failed }
    val cancelled: Int get() = tasks.count { it.cancelled }
    val progress: Float get() = if (total == 0) 0f else done.toFloat() / total
}

/**
 * 转换队列：进程内单例，自己开协程干活，不依赖界面。
 *
 * 整册批量可能要跑几十分钟，所以转换由 [ConvertService] 这个前台服务托着，
 * 退到后台也能继续；转完发一条通知。界面只读 [state]。
 */
object ConvertManager {

    private const val CONCURRENCY = 2
    private const val MAX_TASKS = 400

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    private var worker: Job? = null
    private lateinit var appContext: Context
    private val mediaOutput by lazy { MediaOutput(appContext) }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 把一批任务加进队列并开始转换；正在转换时也能追加。[targetOf] 返回 null 的照片会被跳过。 */
    fun start(items: List<ScanItem>, targetOf: (ScanItem) -> Target?) {
        val batch = items.mapNotNull { item ->
            targetOf(item)?.let { ConvertTask(UUID.randomUUID().toString(), item, it) }
        }
        if (batch.isEmpty()) return
        _state.update { s ->
            if (s.running) s.copy(tasks = (s.tasks + batch).takeLast(MAX_TASKS))
            else QueueState(batch, running = true)
        }
        ConvertService.start(appContext)
        if (worker?.isActive != true) worker = scope.launch { drain() }
    }

    /** 停掉还没开始的；正在转的那一两张会转完。 */
    fun stop() {
        _state.update { s ->
            s.copy(tasks = s.tasks.map { if (it.running && it.stage == null) it.copy(running = false, cancelled = true) else it })
        }
    }

    /** 丢掉已结束的记录（界面上的「上次转换」一行）。 */
    fun clearFinished() {
        _state.update { s -> if (s.running) s else QueueState() }
    }

    private suspend fun drain() = coroutineScope {
        while (true) {
            val pending = _state.value.tasks.filter { it.running && it.stage == null }.take(CONCURRENCY)
            if (pending.isEmpty()) break
            pending.map { task -> launch { runTask(task) } }.joinAll()
        }
        _state.update { it.copy(running = false) }
    }

    private suspend fun runTask(task: ConvertTask) {
        update(task.id) { it.copy(stage = Stage.PROBE, progress = 0f, error = null) }
        val outDir = File(appContext.cacheDir, "convert/${task.id}")
        try {
            val options = AppGraph.settings.current().toConvertOptions(task.target)
            val result = withContext(Dispatchers.IO) {
                outDir.mkdirs()
                var lastStage: Stage? = null
                var lastProgress = -1f
                LiveBridge.convert(task.item, outDir, options, AndroidPixelDecoder()) { stage, progress ->
                    // 合成增益图时每行都会回调，节流一下再刷界面
                    if (stage != lastStage || progress - lastProgress >= 0.02f || progress >= 1f) {
                        lastStage = stage
                        lastProgress = progress
                        update(task.id) { it.copy(stage = stage, progress = progress.coerceIn(0f, 1f)) }
                    }
                }
            }
            val outputs = if (result.ok) publish(result) else emptyList()
            if (result.ok) appendHistory(task.item, task.target, result, outputs)
            update(task.id) {
                it.copy(
                    running = false,
                    stage = if (result.ok) Stage.DONE else Stage.VERIFY,
                    progress = 1f,
                    result = if (result.ok) result.copy(outputs = outputs.map { o -> File(o.path) }) else result,
                    error = if (result.ok) null else result.message,
                )
            }
        } catch (t: Throwable) {
            update(task.id) { it.copy(running = false, progress = 1f, error = t.message ?: t.toString()) }
        } finally {
            withContext(Dispatchers.IO) { outDir.deleteRecursively() }
        }
    }

    private fun update(id: String, transform: (ConvertTask) -> ConvertTask) {
        _state.update { s -> s.copy(tasks = s.tasks.map { if (it.id == id) transform(it) else it }) }
    }

    private suspend fun publish(result: ConvertResult): List<OutputRef> = withContext(Dispatchers.IO) {
        val dir = AppGraph.settings.current().outputDir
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
}
