package com.livebridge.core

/** 位图小工具：缩放、亮度。像素是 ARGB_8888（保留文件里的编码值）。 */
internal object RasterOps {

    /** 双线性缩放到 w×h；尺寸相同则原样返回。 */
    fun scale(src: RasterImage, w: Int, h: Int): RasterImage {
        if (src.width == w && src.height == h) return src
        require(w > 0 && h > 0) { "bad size ${w}x$h" }
        val out = IntArray(w * h)
        val sx = src.width.toFloat() / w
        val sy = src.height.toFloat() / h
        val maxX = (src.width - 1).toFloat()
        val maxY = (src.height - 1).toFloat()
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, maxY)
            val y0 = fy.toInt()
            val y1 = minOf(y0 + 1, src.height - 1)
            val wy = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, maxX)
                val x0 = fx.toInt()
                val x1 = minOf(x0 + 1, src.width - 1)
                val wx = fx - x0
                val p00 = src.pixels[y0 * src.width + x0]
                val p01 = src.pixels[y0 * src.width + x1]
                val p10 = src.pixels[y1 * src.width + x0]
                val p11 = src.pixels[y1 * src.width + x1]
                val w00 = (1f - wx) * (1f - wy)
                val w01 = wx * (1f - wy)
                val w10 = (1f - wx) * wy
                val w11 = wx * wy
                val r = ((p00 shr 16) and 0xFF) * w00 + ((p01 shr 16) and 0xFF) * w01 +
                    ((p10 shr 16) and 0xFF) * w10 + ((p11 shr 16) and 0xFF) * w11
                val g = ((p00 shr 8) and 0xFF) * w00 + ((p01 shr 8) and 0xFF) * w01 +
                    ((p10 shr 8) and 0xFF) * w10 + ((p11 shr 8) and 0xFF) * w11
                val b = (p00 and 0xFF) * w00 + (p01 and 0xFF) * w01 +
                    (p10 and 0xFF) * w10 + (p11 and 0xFF) * w11
                out[y * w + x] = (0xFF shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    b.toInt().coerceIn(0, 255)
            }
        }
        return RasterImage(w, h, out)
    }

    /** 最近邻取样（尺寸不同的增益图 / 蒙版用）。 */
    fun sampleNearest(src: RasterImage, x: Int, y: Int, w: Int, h: Int): Int {
        if (src.width == w && src.height == h) return src.pixels[y * w + x]
        val sx = (x.toLong() * src.width / w).toInt().coerceIn(0, src.width - 1)
        val sy = (y.toLong() * src.height / h).toInt().coerceIn(0, src.height - 1)
        return src.pixels[sy * src.width + sx]
    }

    /** 线性 → sRGB 编码（0..1）。 */
    fun encodeSrgb(v: Float): Float =
        if (v <= 0.0031308f) v * 12.92f else 1.055f * Math.pow(v.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
}
