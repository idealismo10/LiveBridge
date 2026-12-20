package com.livebridge.hdr.data

import android.content.Context
import com.livebridge.core.ConvertOptions
import com.livebridge.core.HdrParams
import com.livebridge.core.ScanItem
import com.livebridge.core.Target
import com.livebridge.core.VerifyLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 转换方向：相册页顶部的常驻开关，记住上次的选择。 */
enum class Direction(val label: String) {
    VIVO_TO_STANDARD("vivo → 公版"),
    STANDARD_TO_VIVO("公版 → vivo"),
}

/** 相册页的排序方式；记住上次选择。 */
enum class GallerySort {
    TIME_DESC,
    TIME_ASC,
    NAME_ASC,
    NAME_DESC,
    SIZE_DESC,
    SIZE_ASC,
}

/** 用户可调的转换参数。HDR 强度部分对应 core 的 [HdrParams]。 */
data class AppSettings(
    /** 转换方向 */
    val direction: Direction = Direction.VIVO_TO_STANDARD,
    /** 相册排序 */
    val sort: GallerySort = GallerySort.TIME_DESC,
    /** 完全离线模式：开启后不访问网络，检查更新不可用 */
    val offlineMode: Boolean = false,
    /** maxGain 低于此值的照片不算 HDR。标定结论：maxGain 是「额外增益」，>0 就有 HDR 效果 */
    val minMaxGain: Float = 0.05f,
    /** HDR 强度：maxGain 的整体缩放 */
    val gainScale: Float = 1.0f,
    /** 增益上限（log2） */
    val maxLog2: Float = 3.0f,
    /** 蒙版编码值达到该值时增益取满（标定结论：蒙版满幅可用） */
    val maskFull: Float = 1.0f,
    /** 蒙版权重曲线指数 */
    val maskCurve: Float = 1.0f,
    /** 无蒙版时的启发式起点 */
    val knee: Float = 0.5f,
    val useMask: Boolean = true,
    val verify: VerifyLevel = VerifyLevel.FULL,
    /** 输出目录（相对外部存储根） */
    val outputDir: String = DEFAULT_OUTPUT_DIR,
    /** 反向转换时写 vivo 私有尾块（实验） */
    val writeVivoTail: Boolean = true,
    val keepVendorXmp: Boolean = false,
) {
    fun toHdrParams(): HdrParams = HdrParams(
        useMask = useMask,
        maskFull = maskFull,
        maskCurve = maskCurve,
        gainScale = gainScale,
        maxLog2 = maxLog2,
        knee = knee,
        minMaxGain = minMaxGain,
    )

    fun toConvertOptions(target: Target): ConvertOptions = ConvertOptions(
        target = target,
        hdr = toHdrParams(),
        minMaxGain = minMaxGain,
        verify = verify,
        writeVivoTail = writeVivoTail,
        keepVendorXmp = keepVendorXmp,
    )

    /** 这张照片的 HDR 增益够不够写增益图（与 core 的判定阈值一致）。 */
    fun hasHdr(item: ScanItem): Boolean {
        val gain = item.maxGain ?: 0f
        return gain > 0f && gain >= minMaxGain
    }

    /** 当前方向下这张照片转成什么；转不了返回 null。 */
    fun targetFor(item: ScanItem): Target? = when (direction) {
        Direction.VIVO_TO_STANDARD -> if (item.canConvert) item.forwardTarget(hasHdr(item)) else null
        Direction.STANDARD_TO_VIVO -> if (item.skip != com.livebridge.core.SkipReason.CORRUPT) item.reverseTarget() else null
    }

    companion object {
        const val DEFAULT_OUTPUT_DIR = "DCIM/LiveBridge"
        val OUTPUT_DIR_CHOICES = listOf("DCIM/LiveBridge", "Pictures/LiveBridge", "DCIM/Camera")
    }
}

/** 设置存 SharedPreferences；首次加载和每次写入都在 IO 线程。 */
class SettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    init {
        scope.launch { _state.value = load() }
    }

    fun current(): AppSettings = _state.value

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        _state.value = next
        scope.launch { persist(next) }
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(): AppSettings {
        val p = prefs()
        val d = AppSettings()
        return AppSettings(
            direction = p.getString(KEY_DIRECTION, null)?.let { name ->
                runCatching { Direction.valueOf(name) }.getOrNull()
            } ?: d.direction,
            sort = p.getString(KEY_SORT, null)?.let { name ->
                runCatching { GallerySort.valueOf(name) }.getOrNull()
            } ?: d.sort,
            offlineMode = p.getBoolean(KEY_OFFLINE_MODE, d.offlineMode),
            minMaxGain = p.getFloat(KEY_MIN_MAX_GAIN, d.minMaxGain),
            gainScale = p.getFloat(KEY_GAIN_SCALE, d.gainScale),
            maxLog2 = p.getFloat(KEY_MAX_LOG2, d.maxLog2),
            maskFull = p.getFloat(KEY_MASK_FULL, d.maskFull),
            maskCurve = p.getFloat(KEY_MASK_CURVE, d.maskCurve),
            knee = p.getFloat(KEY_KNEE, d.knee),
            useMask = p.getBoolean(KEY_USE_MASK, d.useMask),
            verify = p.getString(KEY_VERIFY, null)?.let { name ->
                runCatching { VerifyLevel.valueOf(name) }.getOrNull()
            } ?: d.verify,
            outputDir = p.getString(KEY_OUTPUT_DIR, null) ?: d.outputDir,
            writeVivoTail = p.getBoolean(KEY_WRITE_VIVO_TAIL, d.writeVivoTail),
            keepVendorXmp = p.getBoolean(KEY_KEEP_VENDOR_XMP, d.keepVendorXmp),
        )
    }

    private fun persist(s: AppSettings) {
        prefs().edit()
            .putString(KEY_DIRECTION, s.direction.name)
            .putString(KEY_SORT, s.sort.name)
            .putBoolean(KEY_OFFLINE_MODE, s.offlineMode)
            .putFloat(KEY_MIN_MAX_GAIN, s.minMaxGain)
            .putFloat(KEY_GAIN_SCALE, s.gainScale)
            .putFloat(KEY_MAX_LOG2, s.maxLog2)
            .putFloat(KEY_MASK_FULL, s.maskFull)
            .putFloat(KEY_MASK_CURVE, s.maskCurve)
            .putFloat(KEY_KNEE, s.knee)
            .putBoolean(KEY_USE_MASK, s.useMask)
            .putString(KEY_VERIFY, s.verify.name)
            .putString(KEY_OUTPUT_DIR, s.outputDir)
            .putBoolean(KEY_WRITE_VIVO_TAIL, s.writeVivoTail)
            .putBoolean(KEY_KEEP_VENDOR_XMP, s.keepVendorXmp)
            .apply()
    }

    private companion object {
        const val PREFS = "livebridge_settings"
        const val KEY_DIRECTION = "direction"
        const val KEY_SORT = "gallery_sort"
        const val KEY_OFFLINE_MODE = "offline_mode"
        const val KEY_MIN_MAX_GAIN = "min_max_gain"
        const val KEY_GAIN_SCALE = "gain_scale"
        const val KEY_MAX_LOG2 = "max_log2"
        const val KEY_MASK_FULL = "mask_full"
        const val KEY_MASK_CURVE = "mask_curve"
        const val KEY_KNEE = "knee"
        const val KEY_USE_MASK = "use_mask"
        const val KEY_VERIFY = "verify"
        const val KEY_OUTPUT_DIR = "output_dir"
        const val KEY_WRITE_VIVO_TAIL = "write_vivo_tail"
        const val KEY_KEEP_VENDOR_XMP = "keep_vendor_xmp"
    }
}
