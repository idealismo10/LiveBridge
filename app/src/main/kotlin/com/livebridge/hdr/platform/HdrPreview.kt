package com.livebridge.hdr.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.livebridge.core.AssetReport
import com.livebridge.core.GainMapSpec
import com.livebridge.core.GainStats
import com.livebridge.core.HdrParams
import com.livebridge.core.LiveBridge
import com.livebridge.hdr.platform.AndroidPixelDecoder.Companion.rasterToBitmap
import com.livebridge.hdr.platform.AndroidPixelDecoder.Companion.toRaster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 「模拟 HDR」的结果：SDR、按增益图解码后的效果、增益图本身。 */
data class SimulatedHdr(
    val sdr: Bitmap,
    val hdr: Bitmap,
    val gainMap: Bitmap?,
    val spec: GainMapSpec,
    val stats: GainStats?,
    /** true = 现场合成的增益图（vivo 原片）；false = 文件里已有的增益图（标准格式） */
    val synthesized: Boolean,
    /**
     * 真实 HDR 预览（Android 14+）：SDR 主图 + 挂上去的 Gainmap，系统在 HDR 屏上按屏幕余量真实提亮。
     * 低版本为 null，界面退回 [hdr]（压回 8 位的模拟）。
     */
    val hdrGainmap: Bitmap? = null,
)

/** Android 14+ 的真实 HDR：带 Gainmap 的硬件位图。 */
data class RealHdr(
    val bitmap: Bitmap,
    /** 位图的 HardwareBuffer 是否带 USAGE_GAINMAP */
    val hardwareGainmap: Boolean,
)

/**
 * 详情页的 HDR 预览。
 *
 * - 模拟：走 core 的合成 + 解码口径（[LiveBridge.synthesizeGainMap] → [LiveBridge.renderHdrPreview]），
 *   与转换后别的手机看到的效果一致；
 * - 真实：Android 14+ 用 ImageDecoder 读出 Gainmap，交给 [com.livebridge.hdr.ui.detail.HdrSurfaceView] 显示。
 */
object HdrPreviewLoader {

    const val PREVIEW_LONG_EDGE = 1280

    /** 模拟时假设显示端有 4 倍亮度余量 */
    const val BOOST_LOG2 = 2f

    suspend fun simulate(
        context: Context,
        file: File,
        report: AssetReport,
        params: HdrParams,
        minMaxGain: Float,
    ): SimulatedHdr? = withContext(Dispatchers.IO) {
        runCatching {
            val baseBitmap = AndroidPixelDecoder.decodeBitmap(file, PREVIEW_LONG_EDGE) ?: return@runCatching null
            val base = baseBitmap.toRaster()
            val colorSpace = baseBitmap.colorSpace

            val existing = if (report.flavor.hasHdr && !report.flavor.isVivo) {
                LiveBridge.extractGainMap(file)
            } else {
                null
            }
            if (existing != null) {
                val spec = parseGainMapSpec(existing) ?: return@runCatching null
                val gainBitmap = AndroidPixelDecoder.decodeJpeg(existing) ?: return@runCatching null
                val hdr = LiveBridge.renderHdrPreview(base, gainBitmap.toRaster(), spec, BOOST_LOG2)
                val withGain = attachGainmap(baseBitmap, gainBitmap, spec)
                return@runCatching SimulatedHdr(
                    sdr = baseBitmap,
                    hdr = withGain ?: rasterToBitmap(hdr, colorSpace),
                    gainMap = gainBitmap,
                    spec = spec,
                    stats = null,
                    synthesized = false,
                    hdrGainmap = withGain,
                )
            }

            val maxGain = report.vivo?.maxGain ?: return@runCatching null
            if (maxGain <= 0f || maxGain < minMaxGain) return@runCatching null
            val maskFile = VivoMask.extract(file, report, File(context.cacheDir, "preview"))
            val mask = maskFile?.let { AndroidPixelDecoder.decodeBitmap(it, baseBitmap.width, baseBitmap.height) }
                ?.toRaster()
            val synthesized = LiveBridge.synthesizeGainMap(base, mask, maxGain, params)
            val gainBitmap = AndroidPixelDecoder.decodeJpeg(synthesized.jpeg) ?: return@runCatching null
            val hdr = LiveBridge.renderHdrPreview(base, gainBitmap.toRaster(), synthesized.spec, BOOST_LOG2)
            val withGain = attachGainmap(baseBitmap, gainBitmap, synthesized.spec)
            SimulatedHdr(
                sdr = baseBitmap,
                hdr = withGain ?: rasterToBitmap(hdr, colorSpace),
                gainMap = gainBitmap,
                spec = synthesized.spec,
                stats = synthesized.stats,
                synthesized = true,
                hdrGainmap = withGain,
            )
        }.getOrNull()
    }

    /** 文件里已经有增益图时（标准格式 / 转换结果），读出真实增益图。 */
    /**
     * 把增益图挂到主图上，得到 Android 14+ 的真实 HDR 位图。
     * hdrgm 参数 → Gainmap：
     *   ratioMax = 2^GainMapMax，ratioMin = 2^GainMapMin，gamma 同，
     *   epsilonSdr = OffsetSDR，epsilonHdr = OffsetHDR，
     *   displayRatioForFullHdr = 2^HDRCapacityMax，minDisplayRatioForHdrTransition = 2^HDRCapacityMin。
     */
    private fun attachGainmap(base: Bitmap, gain: Bitmap, spec: GainMapSpec): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return runCatching {
            // setGainmap 会改 bitmap 本身，所以必须拷一份，不能动「SDR 原图」页用的 base。
            // setGainmap 要求位图可变，copy 的第二个参数必须是 true，否则抛异常、被 runCatching 吞掉，
            // 界面就悄悄退回「压回 8 位的模拟 HDR」——看不出任何 HDR 效果。
            val sdr = base.copy(Bitmap.Config.ARGB_8888, true) ?: return@runCatching null
            // 增益图：单通道灰度 → ARGB，系统只取亮度
            val gainArgb = if (gain.config != Bitmap.Config.ARGB_8888) {
                gain.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
            } else gain
            val gm = android.graphics.Gainmap(gainArgb)
            val rMax = Math.pow(2.0, spec.gainMapMax.toDouble()).toFloat()
            val rMin = Math.pow(2.0, spec.gainMapMin.toDouble()).toFloat()
            gm.setRatioMax(rMax, rMax, rMax)
            gm.setRatioMin(rMin, rMin, rMin)
            gm.setGamma(spec.gamma, spec.gamma, spec.gamma)
            gm.setEpsilonSdr(spec.offsetSdr, spec.offsetSdr, spec.offsetSdr)
            gm.setEpsilonHdr(spec.offsetHdr, spec.offsetHdr, spec.offsetHdr)
            gm.setDisplayRatioForFullHdr(Math.pow(2.0, spec.hdrCapacityMax.toDouble()).toFloat())
            gm.setMinDisplayRatioForHdrTransition(Math.pow(2.0, spec.hdrCapacityMin.toDouble()).toFloat())
            sdr.setGainmap(gm)
            sdr
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun decodeRealHdr(context: Context, uri: Uri?, file: File?): RealHdr? {
        val source = when {
            uri != null -> ImageDecoder.createSource(context.contentResolver, uri)
            file != null -> ImageDecoder.createSource(file)
            else -> return null
        }
        // API 34 起 ImageDecoder 会自己解出 Ultra HDR 的增益图，没有 setDecodeAsUltraHdr 这个公开方法
        val bitmap = runCatching {
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
            }
        }.getOrNull() ?: return null
        if (!bitmap.hasGainmap()) {
            bitmap.recycle()
            return null
        }
        // 增益图挂在 Bitmap 上（Gainmap），HardwareBuffer 没有 USAGE_GAINMAP 这一位
        return RealHdr(bitmap, bitmap.gainmap != null)
    }

    /** 从增益图 JPEG 的 hdrgm XMP 里读出解码参数（属性写法或元素写法都认）。 */
    private fun parseGainMapSpec(jpeg: ByteArray): GainMapSpec? {
        val head = String(jpeg, 0, minOf(jpeg.size, 16 * 1024), Charsets.ISO_8859_1)
        if (!head.contains("hdrgm")) return null
        fun attr(name: String): Float? {
            val byAttr = Regex("""hdrgm:$name\s*=\s*"([^"]*)"""").find(head)?.groupValues?.get(1)
            val byElement = Regex("""<hdrgm:$name>\s*([^<]*?)\s*</hdrgm:$name>""").find(head)?.groupValues?.get(1)
            return (byAttr ?: byElement)?.trim()?.toFloatOrNull()
        }
        return GainMapSpec(
            gainMapMin = attr("GainMapMin") ?: return null,
            gainMapMax = attr("GainMapMax") ?: return null,
            gamma = attr("Gamma") ?: 1f,
            offsetSdr = attr("OffsetSDR") ?: 0f,
            offsetHdr = attr("OffsetHDR") ?: 0f,
            hdrCapacityMin = attr("HDRCapacityMin") ?: 0f,
            hdrCapacityMax = attr("HDRCapacityMax") ?: attr("GainMapMax") ?: return null,
            baseRenditionIsHdr = Regex("""hdrgm:BaseRenditionIsHDR\s*=\s*"([^"]*)"""").find(head)
                ?.groupValues?.get(1)?.equals("true", ignoreCase = true) == true,
        )
    }
}
