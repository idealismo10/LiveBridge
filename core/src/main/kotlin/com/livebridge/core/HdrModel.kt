package com.livebridge.core

import kotlin.math.log2
import kotlin.math.pow

/**
 * vivo XDR → Ultra HDR 的增益模型。
 *
 * vivo 的 HDR 观感来自显示端：SDR 主图 + 尾部的高光蒙版（半分辨率 JPEG）+ `com.vivo.xdr.maxGain`。
 * 标定结论见 docs/HDR_CALIBRATION.md，摘要：
 *
 *  * `maxGain` 是**额外增益**（boost），不是总倍率：显示端按 `G = 1 + maxGain · v` 提亮线性亮度，
 *    `v` 是蒙版 JPEG 的 **8 位编码值**（0..1，不线性化）。峰值增益是 `1 + maxGain`，不是 `maxGain`。
 *    所以 `maxGain < 1` 依然有 HDR 效果；`maxGain = 0` 才表示「不是 HDR」。
 *    实测：maxGain=0.46 / 0.53 的照片高光被提亮，(G−1) 对 v 的斜率正好是 0.46 / 0.53。
 *  * 增益作用在**线性亮度**上（`HDR = SDR · G`），对 R/G/B 三通道同乘一个标量。
 *  * 增益图按 Ultra HDR 口径写：`GainMapMin = 0`、`GainMapMax = log2(1 + maxGain)`、
 *    `HDRCapacityMax = GainMapMax`、偏移量取 0（与本机上的 OPPO 参考样本一致）。
 */
data class HdrParams(
    /** 有高光蒙版时用蒙版定位增益；否则退回按亮度启发式 */
    val useMask: Boolean = true,
    /** 蒙版达到该值时增益取满。标定结论是 1.0：蒙版会一路涨到 255 */
    val maskFull: Float = 1.0f,
    /** 蒙版底噪：低于它的值当作 0 */
    val maskFloor: Float = 0.0f,
    /** 蒙版权重曲线指数：1 = 线性（标定结论），>1 更集中在高亮 */
    val maskCurve: Float = 1.0f,
    /** 蒙版是否按线性值解读。标定结论：false —— 直接用 JPEG 的编码值 */
    val maskLinear: Boolean = false,
    /** maxGain 的整体缩放（保守系数；标定结论是 1.0） */
    val gainScale: Float = 1.0f,
    /** 增益上限（log2）。maxGain=4.5 → log2(5.5)=2.46，留 3.0 作安全上限 */
    val maxLog2: Float = 3.0f,
    /** 无蒙版时的启发式起点（线性亮度） */
    val knee: Float = 0.5f,
    /** 增益图 XMP 的 hdrgm:Gamma */
    val gamma: Float = 1.0f,
    /** 增益图 XMP 的 hdrgm:OffsetSDR。取 0 才能精确还原「HDR = SDR · G」 */
    val offsetSdr: Float = 0f,
    /** 增益图 XMP 的 hdrgm:OffsetHDR */
    val offsetHdr: Float = 0f,
    /** 增益图 XMP 的 hdrgm:HDRCapacityMin */
    val hdrCapacityMin: Float = 0f,
    /** 低于该 maxGain 的照片不算 HDR（默认 0.05；maxGain 是额外增益，0 表示不是 HDR） */
    val minMaxGain: Float = 0.05f,
)

object HdrModel {

    /** sRGB / Display P3 共用同一条传递函数 */
    fun linearize(v: Float): Float =
        if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    /** Display P3 亮度系数 */
    fun luminance(r: Float, g: Float, b: Float): Float =
        0.2290f * r + 0.6917f * g + 0.0793f * b

    private fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 蒙版像素（编码值 0..1）→ 模型用的 v。
     * 标定结论是取最大通道的编码值本身；[HdrParams.maskLinear] 打开才线性化。
     */
    fun maskValue(r: Float, g: Float, b: Float, p: HdrParams): Float {
        val raw = maxOf(r, g, b).coerceIn(0f, 1f)
        return if (p.maskLinear) linearize(raw) else raw
    }

    /**
     * 单个像素的对数增益（log2）。返回值 >= 0：0 表示不提亮。
     *
     * @param baseY 主图的线性亮度（只在没有蒙版时用到）
     * @param maskV 蒙版值 v（0..1），用 [maskValue] 从蒙版像素算出来
     * @param maxGain 尾部 JSON 的 `com.vivo.xdr.maxGain`（额外增益，不是总倍率）
     * @param masked 这张照片有没有可用的蒙版。有蒙版时**蒙版说了算**：
     *        v = 0 表示「这里不提亮」，增益就是 0；只有整张照片都没有蒙版时，才退回按亮度启发式。
     */
    fun gainLog2(baseY: Float, maskV: Float, maxGain: Float, p: HdrParams, masked: Boolean): Float {
        val boost = maxGain * p.gainScale
        if (boost <= 0f) return 0f
        val w = if (masked) {
            // 蒙版是「哪里提亮」的权重图：v = 0 就是不提亮。
            // 不能把 v = 0 当成「没有蒙版」退回亮度启发式——那样纯白的水印条、白色墙面会被满幅提亮。
            val span = p.maskFull - p.maskFloor
            if (span <= 0f) {
                if (maskV >= p.maskFull) 1f else 0f
            } else {
                ((maskV - p.maskFloor) / span).coerceIn(0f, 1f).pow(p.maskCurve)
            }
        } else {
            smoothstep(p.knee, 1f, baseY)
        }
        return log2(1f + boost * w).coerceIn(0f, p.maxLog2)
    }

    /** 峰值增益（线性倍率）：1 + maxGain。maxGain=0 时是 1。 */
    fun peakGain(maxGain: Float, p: HdrParams): Float =
        1f + (maxGain * p.gainScale).coerceAtLeast(0f)

    /** 峰值增益的 log2，也就是增益图 XMP 的 GainMapMax / HDRCapacityMax。 */
    fun peakGainLog2(maxGain: Float, p: HdrParams): Float =
        log2(peakGain(maxGain, p)).coerceIn(0f, p.maxLog2)

    /** 这张照片值不值得写增益图。 */
    fun hasVisibleHdr(maxGain: Float, p: HdrParams): Boolean = maxGain > 0f && maxGain >= p.minMaxGain

    /**
     * 增益图 XMP 的推荐参数。
     *
     * `GainMapMin = 0`（不提亮）、`GainMapMax = log2(1 + maxGain)`；
     * `HDRCapacityMax` 与 `GainMapMax` 相等 —— 显示端余量不足时按比例缩小增益，
     * 高光不会被裁掉（与本机上的 OPPO 参考样本同一套取值）。
     * 偏移量取 0，解码端才能精确还原 `HDR = SDR · G`。
     */
    fun gainMapSpec(maxGain: Float, p: HdrParams = HdrParams()): GainMapSpec {
        val peak = peakGainLog2(maxGain, p)
        return GainMapSpec(
            gainMapMin = 0f,
            gainMapMax = peak,
            gamma = p.gamma,
            offsetSdr = p.offsetSdr,
            offsetHdr = p.offsetHdr,
            hdrCapacityMin = p.hdrCapacityMin,
            hdrCapacityMax = peak,
            baseRenditionIsHdr = false,
        )
    }

    /**
     * 按 Ultra HDR 的解码口径把增益图作用到主图上（用于自检和预览）。
     *
     * @param recovery 增益图里存的归一化值（0..1），不是 log2 增益；
     *                 实际 log2 增益 = GainMapMin + recovery · (GainMapMax − GainMapMin)
     * @param boostLog2 显示端的 HDR 余量（log2），例如 2 表示 4 倍亮度
     */
    fun applyGain(sdr: Float, recovery: Float, spec: GainMapSpec, boostLog2: Float): Float {
        val weight = ((boostLog2 - spec.hdrCapacityMin) /
            (spec.hdrCapacityMax - spec.hdrCapacityMin)).coerceIn(0f, 1f)
        val g = spec.gainMapMin + recovery * (spec.gainMapMax - spec.gainMapMin)
        return (sdr + spec.offsetSdr) * Math.pow(2.0, (g * weight).toDouble()).toFloat() - spec.offsetHdr
    }
}
