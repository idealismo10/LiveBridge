package com.livebridge.hdr

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import com.livebridge.core.AssetReport
import com.livebridge.core.Flavor
import com.livebridge.core.ScanItem
import com.livebridge.core.Target
import com.livebridge.hdr.convert.ConvertManager
import com.livebridge.hdr.data.AppSettings
import com.livebridge.hdr.data.Direction
import com.livebridge.hdr.data.ForwardTarget
import com.livebridge.hdr.data.GalleryAccess
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.data.ScanCache
import com.livebridge.hdr.data.ScanRepository
import com.livebridge.hdr.platform.AndroidPixelDecoder
import com.livebridge.hdr.platform.HdrPreviewLoader
import com.livebridge.hdr.platform.MediaOutput
import com.livebridge.hdr.platform.ShareDebug
import com.livebridge.hdr.platform.ShareTarget
import com.livebridge.hdr.platform.SimulatedHdr
import com.livebridge.hdr.platform.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 相册页顶部的筛选。「可转」跟着转换方向走。 */
enum class GalleryFilter(@param:StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    CONVERTIBLE(R.string.filter_convertible),
    LIVE(R.string.filter_live),
    HDR(R.string.filter_hdr),
    SHARED(R.string.filter_shared),
    ;

    fun matches(item: GalleryItem, settings: AppSettings, sharedKeys: Set<String> = emptySet()): Boolean = when (this) {
        ALL -> true
        CONVERTIBLE -> settings.targetFor(item.item) != null
        LIVE -> item.item.flavor.hasMotion
        HDR -> item.item.flavor.hasHdr
        SHARED -> item.key in sharedKeys
    }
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
) {
    val scanItem: ScanItem? get() = item?.item
}

/** 悬浮小窗里应用内分享面板的状态。 */
data class SharePanelState(
    val outputs: List<OutputRef>,
    val targets: List<ShareTarget> = emptyList(),
    val loading: Boolean = false,
)

/**
 * 进程内唯一的界面状态持有者。IO 全部切到 [Dispatchers.IO]，
 * 对外只暴露不可变数据类 + [StateFlow]。转换不在这里跑，交给 [ConvertManager]。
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

    /** 多选模式：长按一张照片、点「选择」或分享导入后进入；取消选择或转换后退出。 */
    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _detail = MutableStateFlow(DetailState())
    val detail: StateFlow<DetailState> = _detail.asStateFlow()

    /** 本次从系统分享菜单导入的 JPG；相册里「分享」筛选显示它们。 */
    private val _sharedKeys = MutableStateFlow<Set<String>>(emptySet())
    val sharedKeys: StateFlow<Set<String>> = _sharedKeys.asStateFlow()

    /** 应用内分享面板（悬浮小窗模式）；null 表示不显示。 */
    private val _sharePanel = MutableStateFlow<SharePanelState?>(null)
    val sharePanel: StateFlow<SharePanelState?> = _sharePanel.asStateFlow()

    /** 上一次 openOutputDetail 请求的输出集合；用来判断「同一个输出不用重新加载」。 */
    private var outputRequestKey: String? = null
    private var detailJob: Job? = null
    /** 每次新的详情请求加一；旧请求回来时发现代号变了就丢弃结果。 */
    private var detailGeneration = 0

    private val scanDoneCallbacks = ArrayList<(List<GalleryItem>) -> Unit>()
    private var lastScanAccess: GalleryAccess? = null
    private var scanJob: Job? = null
    /** 扫描进行中又来了新请求（比如用户改了授权范围）：记下来，扫完按新方式再扫一次。 */
    private var rescanAccess: GalleryAccess? = null
    /** 已经按哪种授权方式自动扫过；切页签重新进入相册页时不会重复扫。 */
    private var autoScannedAccess: GalleryAccess? = null

    // ---------- 相册 ----------

    /** 首帧之后由相册页调用：第一次或授权方式变了才自动扫一次。 */
    fun scanOnFirstFrame(access: GalleryAccess) {
        if (autoScannedAccess == access) return
        autoScannedAccess = access
        scan(access)
    }

    /** 外部数据变化后（例如清除了导入文件）让下次进入相册页重新扫描。 */
    fun invalidateScan() {
        autoScannedAccess = null
        clearSelection()
    }

    fun scan(access: GalleryAccess = GalleryAccess.FULL, onDone: ((List<GalleryItem>) -> Unit)? = null) {
        lastScanAccess = access
        if (onDone != null) scanDoneCallbacks.add(onDone)
        if (_scanning.value) {
            rescanAccess = access
            return
        }
        _scanning.value = true
        _scanError.value = null
        _scanProgress.value = 0 to 0
        scanJob = scope.launch {
            var scanned: List<GalleryItem>? = null
            try {
                val result = repository.scan(access) { done, total -> _scanProgress.value = done to total }
                scanned = result
                _items.value = result
                // 扫描后把已经不存在的选择丢掉
                val keys = result.mapTo(HashSet()) { it.key }
                _selected.update { it.filter { key -> key in keys }.toSet() }
            } catch (t: Throwable) {
                _scanError.value = t.message ?: t.toString()
            } finally {
                _scanning.value = false
                _scanProgress.value = null
                val next = rescanAccess
                if (next != null) {
                    rescanAccess = null
                    scan(next)
                } else if (scanDoneCallbacks.isNotEmpty()) {
                    val callbacks = scanDoneCallbacks.toList()
                    scanDoneCallbacks.clear()
                    val snapshot = scanned ?: emptyList()
                    callbacks.forEach { it(snapshot) }
                }
            }
        }
    }

    /** 重新扫描最近一次使用的授权范围（补选配对视频后用）。 */
    fun rescan() {
        scan(lastScanAccess ?: GalleryAccess.IMPORT_ONLY)
    }

    /** 分享导入后切到「分享」筛选，并自动选中可转的那些（缺视频的实况不选，方便点开补选）。 */
    fun showShared(keys: Set<String>) {
        _sharedKeys.value = keys
        _filter.value = GalleryFilter.SHARED
        val current = settings.value
        val sharedItems = _items.value.filter { it.key in keys }
        _selected.value = sharedItems.filter { item ->
            current.targetFor(item.item) != null &&
                !(item.item.flavor.isVivo && item.item.flavor.hasMotion && item.item.video == null)
        }.mapTo(HashSet()) { it.key }
        _selectionMode.value = _selected.value.isNotEmpty()
        ShareDebug.write(
            appContext,
            "showShared direction=${current.direction} forwardTarget=${current.forwardTarget} " +
                "items=${sharedItems.map { "${it.item.name}:${it.item.flavor}:skip=${it.item.skip}:" +
                    "video=${it.item.video != null}:target=${current.targetFor(it.item)}" }} " +
                "selected=${_selected.value.size}",
        )
        if (_selected.value.isEmpty() && sharedItems.isNotEmpty()) {
            Toast.makeText(appContext, R.string.share_not_convertible_hint, Toast.LENGTH_LONG).show()
        }
    }

    fun setFilter(filter: GalleryFilter) {
        _filter.value = filter
    }

    /** 切换转换方向：常驻开关，选中状态清掉（免得按旧方向选的照片被误转）。 */
    fun setDirection(direction: Direction) {
        if (settings.value.direction == direction) return
        updateSettings { it.copy(direction = direction) }
        clearSelection()
        if (_filter.value == GalleryFilter.HDR && direction == Direction.STANDARD_TO_VIVO) {
            _filter.value = GalleryFilter.ALL
        }
    }

    /** 切换 vivo → 公版 的细分目标；选中状态清掉，免得按旧目标选的照片被转错。 */
    fun setForwardTarget(target: ForwardTarget) {
        if (settings.value.forwardTarget == target) return
        updateSettings { it.copy(forwardTarget = target) }
        clearSelection()
    }

    fun enterSelectionMode() {
        _selectionMode.value = true
    }

    fun toggleSelection(key: String) {
        _selectionMode.value = true
        _selected.update { if (key in it) it - key else it + key }
    }

    /** 全选当前筛选下能转的照片：选中的就是点「转换」会转的那些。 */
    fun selectAllConvertible(visible: List<GalleryItem>) {
        val current = settings.value
        _selectionMode.value = true
        _selected.value = visible
            .filter { current.targetFor(it.item) != null }
            .mapTo(HashSet()) { it.key }
    }

    /** 取消选择并退出多选模式。 */
    fun clearSelection() {
        _selected.value = emptySet()
        _selectionMode.value = false
    }

    // ---------- 合规 ----------

    /** 合规：清除转换记录、扫描缓存、缩略图缓存和转换临时文件；不动用户的照片和已经输出的文件。 */
    fun clearRecordsAndCache(onDone: () -> Unit = {}) {
        scope.launch {
            // 正在扫描就等它取消，别让扫描在删除缓存后把旧数据写回去
            rescanAccess = null
            scanJob?.cancelAndJoin()
            withContext(Dispatchers.IO) {
                AppGraph.history.clear()
                ScanCache.clear(appContext)
                // 未完成的转换任务也是记录的一部分（文件里有源照片路径）
                ConvertManager.discardInterrupted()
                // 正在转换时删掉临时目录会破坏正在转的那张，所以只在空闲时清
                if (!ConvertManager.state.value.running) {
                    File(appContext.cacheDir, "convert").deleteRecursively()
                }
                File(appContext.cacheDir, "live_preview").deleteRecursively()
                ThumbnailLoader.clear()
            }
            clearSelection()
            _scanError.value = null
            onDone()
        }
    }

    // ---------- 转换 ----------

    /** 按当前方向转换这些照片；每张照片的目标格式由方向和它的形态决定。 */
    fun convert(items: List<ScanItem>) {
        val current = settings.value
        ConvertManager.start(items) { current.targetFor(it) }
    }

    // ---------- 详情 ----------

    fun openDetail(item: GalleryItem) {
        val current = _detail.value
        val existing = current.item
        // 同一张照片、同一段配对视频已经在加载或已经加载好就不重来；
        // 补选配对视频后 video 路径变了，要重新识别，实况预览才会出现。
        val sameItem = existing != null &&
            existing.key == item.key &&
            existing.item.video?.absolutePath == item.item.video?.absolutePath
        if (sameItem && (current.loading || current.report != null)) return
        loadDetail(item, beginDetailRequest())
    }

    /** 记录页点击转换条目：把输出文件（JPG，必要时带配对 MP4）当成预览对象加载。 */
    fun openOutputDetail(outputs: List<OutputRef>) {
        // 同一个输出已经在加载或已经加载好就不再重来（旋转后重建、重复进入都会走到这里）。
        val key = outputs.joinToString("|") { it.uri }
        val current = _detail.value
        if (key == outputRequestKey && (current.loading || current.report != null)) return
        outputRequestKey = key
        val generation = beginDetailRequest()
        detailJob = scope.launch {
            _detail.value = DetailState(loading = true)
            val item = withContext(Dispatchers.IO) {
                val jpg = outputs.firstOrNull { it.mime.startsWith("image/") }
                    ?: outputs.firstOrNull { it.name.endsWith(".jpg", true) || it.name.endsWith(".jpeg", true) }
                    ?: return@withContext null
                val jpgFile = File(jpg.path)
                if (!jpgFile.isFile) return@withContext null
                val videos = outputs.filter { it.mime.startsWith("video/") || it.name.endsWith(".mp4", true) }
                val videoFile = (videos.firstOrNull { it.name.substringBeforeLast('.') == jpg.name.substringBeforeLast('.') }
                    ?: videos.firstOrNull())?.let { File(it.path) }?.takeIf { it.isFile }
                var scan = runCatching {
                    com.livebridge.core.LiveBridge.scanItem(jpgFile, videoFile)
                }.getOrNull() ?: return@withContext null
                // 反向转出的 vivo 双文件如果同时带标准 Ultra HDR 增益图，core 会优先识别成
                // 静态 ULTRA_HDR（因为 XMP 里没有 MotionPhoto，只有尾块和配对 MP4）。
                // 记录页预览时以「有配对 MP4」为准补回实况形态，长按预览才能播放。
                if (videoFile != null && !scan.flavor.hasMotion) {
                    scan = scan.copy(
                        flavor = if (scan.flavor.hasHdr) Flavor.VIVO_LIVE_HDR else Flavor.VIVO_LIVE,
                        video = videoFile,
                        skip = null,
                    )
                }
                GalleryItem(scan, null)
            }
            if (generation != detailGeneration) return@launch
            if (item == null) {
                _detail.update { it.copy(loading = false, error = "无法解析这个文件") }
            } else {
                _detail.value = DetailState(item = item, loading = true)
                fillDetail(item, generation)
            }
        }
    }

    private fun loadDetail(item: GalleryItem, generation: Int) {
        val previous = _detail.value
        // 同一张照片只是补了配对视频：留着已经解好的图和报告，只把 loading 置回去，
        // 免得预览闪一下「加载中」、停在 HDR 页的用户被弹回 SDR 页。
        _detail.value = if (previous.item?.key == item.key) {
            previous.copy(item = item, loading = true, error = null)
        } else {
            DetailState(item = item, loading = true)
        }
        detailJob = scope.launch { fillDetail(item, generation) }
    }

    /**
     * 解析 + 解码 + 模拟 HDR。每一步回来都先核对请求代号：
     * 期间如果看图器已经关了、或者换成了另一张照片，旧结果直接丢弃，
     * 免得把上一张的图和报告套到新条目上，也免得位图在关页后继续留在内存里。
     */
    private suspend fun fillDetail(item: GalleryItem, generation: Int) {
        val report = withContext(Dispatchers.IO) {
            runCatching { com.livebridge.core.LiveBridge.probe(item.item.file, item.item.video) }.getOrNull()
        }
        if (generation != detailGeneration) return
        if (report == null) {
            _detail.update { it.copy(loading = false, error = "无法解析这个文件") }
            return
        }
        val sdr = withContext(Dispatchers.IO) {
            runCatching { AndroidPixelDecoder.decodeBitmap(item.item.file, DETAIL_PREVIEW_EDGE) }.getOrNull()
        }
        if (generation != detailGeneration) return
        _detail.update {
            it.copy(
                loading = false,
                report = report,
                // 重新解码失败时沿用上一张同文件的图；两张都没有才报「解码失败」，
                // 不然预览区会一直停在「正在解析」。
                sdr = sdr ?: it.sdr,
                simulated = if (report.flavor.hasHdr) it.simulated else null,
                previewError = null,
                error = if (sdr == null && it.sdr == null) {
                    appContext.getString(R.string.detail_decode_failed)
                } else {
                    null
                },
            )
        }
        if (report.flavor.hasHdr) {
            val simulated = HdrPreviewLoader.simulate(
                context = appContext,
                file = item.item.file,
                report = report,
                params = settings.value.toHdrParams(),
                minMaxGain = settings.value.minMaxGain,
            )
            if (generation != detailGeneration) return
            _detail.update {
                it.copy(
                    simulated = simulated,
                    previewError = if (simulated == null) "没有可模拟的 HDR 信息" else null,
                )
            }
        } else {
            _detail.update { it.copy(simulated = null, previewError = "这张照片没有 HDR 信息") }
        }
    }

    fun closeDetail() {
        detailGeneration++
        detailJob?.cancel()
        detailJob = null
        outputRequestKey = null
        _detail.value = DetailState()
    }

    // ---------- 记录 ----------

    fun openOutput(output: OutputRef) {
        runCatching { appContext.startActivity(mediaOutput.viewIntent(output)) }
    }

    fun shareOutputs(outputs: List<OutputRef>, host: Context) {
        if (outputs.isEmpty()) return
        val activity = host.findActivityOrNull()
        val chooser = mediaOutput.shareIntent(outputs)
        ShareDebug.write(
            appContext,
            "shareOutputs host=${host.javaClass.name} activity=${activity?.javaClass?.name} " +
                "sdk=${Build.VERSION.SDK_INT} multiWindow=${activity?.isInMultiWindowMode} " +
                "focusBefore=${activity?.hasWindowFocus()} outputs=${outputs.map { it.name }}",
        )
        if (activity != null && activity.isInMultiWindowMode) {
            // 悬浮小窗 / 分屏：换成「新任务」方式启动系统分享面板。
            // OriginOS 的「小窗分享」会把新任务形式的系统分享以小窗展开；如果它没有显示到
            // 前台（本窗口一直保有焦点），1 秒后自动退回应用内分享面板，避免点了没反应。
            if (!launchChooserAsNewTask(activity, chooser)) {
                openSharePanel(outputs)
                return
            }
            activity.window?.decorView?.postDelayed({
                if (activity.isFinishing || activity.isDestroyed) return@postDelayed
                val focused = activity.hasWindowFocus()
                ShareDebug.write(
                    appContext,
                    "after 1000ms focus=$focused -> " + if (focused) "fallback in-app panel" else "system chooser on top",
                )
                if (focused && _sharePanel.value == null) openSharePanel(outputs)
            }, 1000L)
            return
        }
        runCatching { host.startActivity(chooser) }
            .onFailure {
                ShareDebug.write(appContext, "fullscreen chooser failed: $it")
                openSharePanel(outputs)
            }
    }

    /** 用新任务启动系统分享选择器；返回是否成功发出启动请求。 */
    private fun launchChooserAsNewTask(activity: Activity, chooser: Intent): Boolean {
        val launch = Intent(chooser).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
        )
        val ok = runCatching { appContext.startActivity(launch) }
            .onFailure { ShareDebug.write(appContext, "new-task chooser failed: $it") }
            .isSuccess
        ShareDebug.write(
            appContext,
            "launchChooserAsNewTask ok=$ok multiWindow=${activity.isInMultiWindowMode}",
        )
        return ok
    }

    private fun openSharePanel(outputs: List<OutputRef>) {
        _sharePanel.value = SharePanelState(outputs = outputs, loading = true)
        scope.launch {
            val targets = withContext(Dispatchers.IO) {
                runCatching { mediaOutput.shareTargets(outputs) }.getOrDefault(emptyList())
            }
            _sharePanel.update { current ->
                if (current != null && current.outputs == outputs) {
                    current.copy(targets = targets, loading = false)
                } else {
                    current
                }
            }
        }
    }

    fun dismissSharePanel() {
        _sharePanel.value = null
    }

    fun shareToTarget(target: ShareTarget, host: Context) {
        val panel = _sharePanel.value ?: return
        val ok = runCatching { host.startActivity(mediaOutput.shareToTarget(panel.outputs, target)) }.isSuccess
        if (ok) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.share_target_opened, target.label),
                Toast.LENGTH_SHORT,
            ).show()
        }
        _sharePanel.value = null
    }

    /** 应用内面板里的「系统分享面板」：用户主动要求时再试一次。 */
    fun shareWithSystemChooser(host: Context) {
        val panel = _sharePanel.value ?: return
        val activity = host.findActivityOrNull()
        val chooser = mediaOutput.shareIntent(panel.outputs)
        runCatching {
            if (activity != null && activity.isInMultiWindowMode) {
                launchChooserAsNewTask(activity, chooser)
            } else {
                host.startActivity(chooser)
            }
        }
        _sharePanel.value = null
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

    /** 开始一次新的详情加载：取消上一次，并返回新的请求代号。 */
    private fun beginDetailRequest(): Int {
        detailJob?.cancel()
        detailJob = null
        return ++detailGeneration
    }

    companion object {
        const val DETAIL_PREVIEW_EDGE = 1600
    }
}

/** 供 UI 判定的形态文案（core 已带中文 label，这里只做 null 安全）。 */
fun Flavor.displayLabel(): String = label

private fun Context.findActivityOrNull(): Activity? {
    var current: Context? = this
    while (current != null) {
        if (current is Activity) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}
