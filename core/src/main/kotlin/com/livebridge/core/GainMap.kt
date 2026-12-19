package com.livebridge.core

import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.log2

/** 增益图合成：按标定模型逐像素算 log2 增益，量化成 8 位，编码为灰度 JPEG。 */
internal object GainMap {

    /** 增益图最大边长：参考样本是 2048，再大对观感没有可见提升。 */
    const val MAX_EDGE = 2048

    /** 线性化查表（输入 0..255 的编码值 → 线性 0..1） */
    private val LIN = FloatArray(256) { i -> HdrModel.linearize(i / 255f) }

    /**
     * 把 base 和 mask 缩放到同一尺寸（长边 ≤ [MAX_EDGE]）。
     * 蒙版是半分辨率，直接按 base 的尺寸重采样；没有蒙版时 mask = null。
     */
    fun synthesize(
        base: RasterImage,
        mask: RasterImage?,
        maxGain: Float,
        params: HdrParams,
        onProgress: ((Float) -> Unit)?,
    ): GainMapResult {
        val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(base.width, base.height))
        val w = maxOf(1, Math.round(base.width * scale))
        val h = maxOf(1, Math.round(base.height * scale))
        val b = if (w == base.width && h == base.height) base else RasterOps.scale(base, w, h)
        val m = when {
            mask == null -> null
            mask.width == w && mask.height == h -> mask
            else -> RasterOps.scale(mask, w, h)
        }
        val spec = HdrModel.gainMapSpec(maxGain, params)
        val peak = spec.gainMapMax
        val gray = ByteArray(w * h)
        // 有蒙版就完全按蒙版算（v = 0 → 不提亮）；整张没有蒙版才走亮度启发式
        val masked = m != null && params.useMask
        var sumLog2 = 0.0
        var nz = 0
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val pool = Executors.newFixedThreadPool(threads)
        val futures = ArrayList<Future<*>>()
        val rowsPer = (h + threads - 1) / threads
        try {
            for (t in 0 until threads) {
                val y0 = t * rowsPer
                val y1 = minOf(h, y0 + rowsPer)
                if (y0 >= y1) continue
                futures.add(pool.submit {
                    var localSum = 0.0
                    var localNz = 0
                    for (y in y0 until y1) {
                        val rowBase = y * w
                        for (x in 0 until w) {
                            val bp = b.pixels[rowBase + x]
                            val br = (bp shr 16) and 0xFF
                            val bg = (bp shr 8) and 0xFF
                            val bb = bp and 0xFF
                            val baseY = 0.2290f * LIN[br] + 0.6917f * LIN[bg] + 0.0793f * LIN[bb]
                            val maskV = if (m != null) {
                                val mp = m.pixels[rowBase + x]
                                HdrModel.maskValue(((mp shr 16) and 0xFF) / 255f, ((mp shr 8) and 0xFF) / 255f, (mp and 0xFF) / 255f, params)
                            } else 0f
                            val g = HdrModel.gainLog2(baseY, maskV, maxGain, params, masked)
                            val q = if (peak <= 0f) 0 else Math.round(g / peak * 255f).coerceIn(0, 255)
                            gray[rowBase + x] = q.toByte()
                            if (q > 0) { localSum += g; localNz++ }
                        }
                        onProgress?.invoke((y + 1f) / h)
                    }
                    synchronized(this) { sumLog2 += localSum; nz += localNz }
                })
            }
            for (f in futures) f.get()
        } finally {
            pool.shutdown()
        }
        val xmpSeg = Xmp.app1Segment(Xmp.buildGainMap(spec))
        val jpeg = GrayJpeg.encode(gray, w, h, 92, xmpSeg)
        val stats = GainStats(
            maxGainLog2 = peak,
            meanGainLog2 = if (nz > 0) (sumLog2 / nz).toFloat() else 0f,
            coverage = if (w * h > 0) nz.toFloat() / (w * h) else 0f,
            usedMask = m != null,
            width = w,
            height = h,
        )
        return GainMapResult(jpeg, spec, stats)
    }

    /** 预览：把增益图作用到 base 上并压回 8 位。 */
    fun render(base: RasterImage, gain: RasterImage, spec: GainMapSpec, boostLog2: Float): RasterImage {
        val w = base.width
        val h = base.height
        val out = IntArray(w * h)
        for (i in out.indices) {
            val p = base.pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val rec = (gain.pixels[i] and 0xFF) / 255f
            val lr = HdrModel.applyGain(HdrModel.linearize(r), rec, spec, boostLog2)
            val lg = HdrModel.applyGain(HdrModel.linearize(g), rec, spec, boostLog2)
            val lb = HdrModel.applyGain(HdrModel.linearize(b), rec, spec, boostLog2)
            out[i] = (0xFF shl 24) or
                (encodeClamped(lr) shl 16) or (encodeClamped(lg) shl 8) or encodeClamped(lb)
        }
        return RasterImage(w, h, out)
    }

    private fun encodeClamped(linear: Float): Int {
        val v = linear.coerceIn(0f, 1f)
        val enc = if (v <= 0.0031308f) v * 12.92f else 1.055f * Math.pow(v.toDouble(), 1 / 2.4).toFloat() - 0.055f
        return Math.round(enc * 255f).coerceIn(0, 255)
    }
}
