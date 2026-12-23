package com.livebridge.hdr.convert

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.livebridge.core.ConvertResult
import com.livebridge.core.LiveBridge
import com.livebridge.core.ScanItem
import com.livebridge.core.Stage
import com.livebridge.core.Target
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.platform.AndroidPixelDecoder
import com.livebridge.hdr.platform.ExifTimestamp
import com.livebridge.hdr.platform.MediaOutput
import com.livebridge.hdr.platform.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 转换队列里的一张任务。 */
data class ConvertTask(
    val id: String,
    val item: ScanItem,
    val target: Target,
    /** 同一次转换的批次 ID，记录页按它把这次转换归到同一个「文件夹」。 */
    val sessionId: String,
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

/** 上次转换被中断时剩下的任务；没有则为 null。 */
data class InterruptedQueue(val count: Int, val savedAtMs: Long)

/**
 * 转换队列：进程内单例，自己开协程干活，不依赖界面。
 *
 * 整册批量可能要跑几十分钟，所以转换由 [ConvertService] 这个前台服务托着，
 * 退到后台也能继续；转完发一条通知。界面只读 [state]。
 *
 * 未完成的任务会随时落盘（[QueueStore]），进程被杀后下次启动由 [interrupted] 提示续传，
 * 但**不会自动开始**，要用户在界面上点「继续」。
 */
object ConvertManager {

    private const val MAX_TASKS = 400
    /** 总内存低于此值按低内存机处理，并发降为 1（5.5 GiB）。 */
    private const val LOW_RAM_TOTAL_MEM = 5_905_580_032L
    /** 可用内存低于此值先等一等再开始（400 MB）。 */
    private const val LOW_AVAIL_MEM = 400L * 1024 * 1024
    /** 内存不足时最多等多久，之后照常开始。 */
    private const val MEMORY_WAIT_MS = 20_000L
    /** 内存不足时两次重试的间隔。 */
    private const val MEMORY_RETRY_MS = 1_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    private val _interrupted = MutableStateFlow<InterruptedQueue?>(null)
    /** 上次转换被中断时剩下的任务；没有则为 null。 */
    val interrupted: StateFlow<InterruptedQueue?> = _interrupted.asStateFlow()

    private var worker: Job? = null
    private lateinit var appContext: Context
    private val mediaOutput by lazy { MediaOutput(appContext) }
    private val queueStore by lazy { QueueStore(appContext) }
    private val persistMutex = Mutex()
    /** 上次进程被中断后落盘的未完成任务（进程内缓存，resume 用）。 */
    private var interruptedTasks: List<PersistedTask> = emptyList()

    fun init(context: Context) {
        appContext = context.applicationContext
        // 异步读上次中断的队列，只放进状态流，不自动开始转换
        scope.launch {
            val tasks = queueStore.load()
            if (tasks.isNotEmpty()) {
                interruptedTasks = tasks
                _interrupted.value = InterruptedQueue(tasks.size, queueStore.savedAtMs())
            }
        }
    }

    /** 把一批任务加进队列并开始转换；正在转换时也能追加。[targetOf] 返回 null 的照片会被跳过。 */
    fun start(items: List<ScanItem>, targetOf: (ScanItem) -> Target?) {
        val sessionId = UUID.randomUUID().toString()
        val batch = items.mapNotNull { item ->
            targetOf(item)?.let { ConvertTask(UUID.randomUUID().toString(), item, it, sessionId) }
        }
        enqueueAndRun(batch)
    }

    /** 继续上次被中断的转换：重新识别后入队；文件已不存在或按当前设置已不该转的跳过。 */
    fun resumeInterrupted() {
        val pending = interruptedTasks
        if (pending.isEmpty()) {
            _interrupted.value = null
            return
        }
        scope.launch {
            val settings = AppGraph.settings.current()
            val batch = ArrayList<ConvertTask>(pending.size)
            val fallbackSession = UUID.randomUUID().toString()
            for (p in pending) {
                val source = File(p.sourcePath)
                if (!source.isFile) continue
                val video = p.videoPath?.let { File(it) }?.takeIf { it.isFile }
                val item = LiveBridge.scanItem(source, video)
                val target = settings.targetFor(item)
                if (target != p.target) continue
                val sessionId = p.sessionId.ifEmpty { fallbackSession }
                batch.add(ConvertTask(UUID.randomUUID().toString(), item, target, sessionId))
            }
            interruptedTasks = emptyList()
            _interrupted.value = null
            if (batch.isEmpty()) {
                queueStore.clear() // 全被跳过，删掉持久化文件
            } else {
                enqueueAndRun(batch)
            }
        }
    }

    /** 放弃上次被中断的转换，删掉持久化文件。 */
    fun discardInterrupted() {
        _interrupted.value = null
        interruptedTasks = emptyList()
        scope.launch { queueStore.clear() }
    }

    /** 停掉还没开始的；正在转的那一两张会转完。 */
    fun stop() {
        _state.update { s ->
            s.copy(tasks = s.tasks.map { if (it.running && it.stage == null) it.copy(running = false, cancelled = true) else it })
        }
        scope.launch { persistQueue() }
    }

    /** 丢掉已结束的记录（界面上的「上次转换」一行）。 */
    fun clearFinished() {
        _state.update { s -> if (s.running) s else QueueState() }
    }

    private fun enqueueAndRun(batch: List<ConvertTask>) {
        if (batch.isEmpty()) return
        _state.update { s ->
            if (s.running) s.copy(tasks = (s.tasks + batch).takeLast(MAX_TASKS))
            else QueueState(batch, running = true)
        }
        ConvertService.start(appContext)
        if (worker?.isActive != true) worker = scope.launch { drain() }
        scope.launch { persistQueue() }
    }

    private suspend fun drain() = coroutineScope {
        while (true) {
            val pending = _state.value.tasks.filter { it.running && it.stage == null }.take(concurrency())
            if (pending.isEmpty()) break
            pending.map { task -> launch { runTask(task) } }.joinAll()
        }
        _state.update { it.copy(running = false) }
        persistQueue()
    }

    private suspend fun runTask(task: ConvertTask) {
        update(task.id) { it.copy(stage = Stage.PROBE, progress = 0f, error = null) }
        persistQueue()
        waitForMemory()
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
            val outputs = if (result.ok) publish(result, task.item) else emptyList()
            if (result.ok) appendHistory(task.item, task.target, result, outputs, task.sessionId)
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
            persistQueue()
            withContext(Dispatchers.IO) { outDir.deleteRecursively() }
        }
    }

    private fun update(id: String, transform: (ConvertTask) -> ConvertTask) {
        _state.update { s -> s.copy(tasks = s.tasks.map { if (it.id == id) transform(it) else it }) }
    }

    private suspend fun publish(result: ConvertResult, item: ScanItem): List<OutputRef> = withContext(Dispatchers.IO) {
        val dir = AppGraph.settings.current().outputDir
        // 原片 JPG 的 EXIF 拍摄时间（也用于同次转换里没有 EXIF 的 MP4 输出）。
        val sourceTime = ExifTimestamp.read(item.file) ?: item.dateModified.takeIf { it > 0 }
        result.outputs.map { out ->
            val timestamp = if (out.name.endsWith(".jpg", ignoreCase = true) || out.name.endsWith(".jpeg", ignoreCase = true)) {
                ExifTimestamp.read(out) ?: sourceTime
            } else {
                sourceTime
            }
            mediaOutput.publish(out, dir, timestamp)
        }
    }

    private suspend fun appendHistory(
        item: ScanItem,
        target: Target,
        result: ConvertResult,
        outputs: List<OutputRef>,
        sessionId: String,
    ) {
        AppGraph.history.append(
            HistoryEntry(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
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

    /** 把当前「还没完成」的任务落盘；集合为空时删掉文件。 */
    private suspend fun persistQueue() = persistMutex.withLock {
        val snapshot = _state.value.tasks.filter { it.running }
            .map { PersistedTask(it.item.file.absolutePath, it.item.video?.absolutePath, it.target, it.sessionId) }
        queueStore.save(snapshot)
    }

    private fun activityManager(): ActivityManager? =
        appContext.getSystemService(ActivityManager::class.java)

    /** 并发数按设备内存决定：低内存机 1，否则 2。 */
    private fun concurrency(): Int {
        val am = activityManager() ?: return 1
        if (am.isLowRamDevice) return 1
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return if (mi.totalMem < LOW_RAM_TOTAL_MEM) 1 else 2
    }

    /** 每张任务开始前再看一次内存：吃紧就先清缩略图缓存、等一会儿，最多约 20 秒，还不行照常开始。 */
    private suspend fun waitForMemory() {
        val am = activityManager() ?: return
        val mi = ActivityManager.MemoryInfo()
        val deadline = SystemClock.elapsedRealtime() + MEMORY_WAIT_MS
        while (true) {
            am.getMemoryInfo(mi)
            if (!mi.lowMemory && mi.availMem >= LOW_AVAIL_MEM) return
            ThumbnailLoader.trim(1f)
            if (SystemClock.elapsedRealtime() >= deadline) return
            delay(MEMORY_RETRY_MS)
        }
    }
}
