package com.livebridge.hdr.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import com.livebridge.core.PixelDecoder
import com.livebridge.core.RasterImage
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * core 的 [PixelDecoder] 实现。
 *
 * - 不套用 EXIF 旋转：ImageDecoder / BitmapFactory 默认都按存储方向解码；
 * - 软件位图、ARGB_8888，才能 getPixels；
 * - 不设置目标色彩空间，保留文件自带的色彩空间（如 Display P3），像素是文件里的编码值。
 */
class AndroidPixelDecoder : PixelDecoder {

    override fun decode(file: File, maxLongEdge: Int): RasterImage? {
        val bitmap = decodeBitmap(file, maxLongEdge) ?: return null
        // toRaster() 已把像素拷进 IntArray，立刻回收位图，降低峰值内存。
        // 只回收这里自己解出来的位图；decodeBitmap 的其它调用方（预览等）还要用位图，不要动它们。
        return try {
            bitmap.toRaster()
        } finally {
            bitmap.recycle()
        }
    }

    companion object {

        /** 长边不超过 [maxLongEdge] 的解码；原图更小时不放大。 */
        fun decodeBitmap(file: File, maxLongEdge: Int): Bitmap? {
            if (!file.isFile) return null
            val limit = maxLongEdge.coerceAtLeast(16)
            val viaDecoder = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val w = info.size.width
                    val h = info.size.height
                    val longEdge = max(w, h)
                    if (longEdge > limit) {
                        val s = limit.toDouble() / longEdge
                        decoder.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
                    }
                }
            }.getOrNull()
            return viaDecoder?.asArgb8888()
                ?: decodeWithBitmapFactory(file) { w, h -> fitLongEdge(w, h, limit) }
        }

        /** 精确缩放到 [targetWidth] x [targetHeight]（预览时让主图和蒙版尺寸一致）。 */
        fun decodeBitmap(file: File, targetWidth: Int, targetHeight: Int): Bitmap? {
            if (!file.isFile || targetWidth <= 0 || targetHeight <= 0) return null
            val viaDecoder = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    if (info.size.width != targetWidth || info.size.height != targetHeight) {
                        decoder.setTargetSize(targetWidth, targetHeight)
                    }
                }
            }.getOrNull()
            return viaDecoder?.asArgb8888()
                ?: decodeWithBitmapFactory(file) { _, _ -> targetWidth to targetHeight }
        }

        /** 把一段 JPEG 字节解码成软件位图（增益图、蒙版）。 */
        fun decodeJpeg(bytes: ByteArray): Bitmap? = runCatching {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
                inMutable = false
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()

        fun Bitmap.toRaster(): RasterImage {
            val w = width
            val h = height
            val pixels = IntArray(w * h)
            getPixels(pixels, 0, w, 0, 0, w, h)
            return RasterImage(w, h, pixels)
        }

        /**
         * 用 RasterImage 的像素建一张可显示的位图，**保留原色彩空间**（通常是 Display P3，设备屏幕能显示）。
         * `Bitmap.createBitmap(int[], …)` 没有带 ColorSpace 的重载，所以建好后 setColorSpace。
         * 这里写入的像素是原文件的编码值，和 [colorSpace] 是配套的，不会错标。
         */
        fun rasterToBitmap(raster: RasterImage, colorSpace: android.graphics.ColorSpace?): Bitmap {
            val bitmap = Bitmap.createBitmap(raster.width, raster.height, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(raster.pixels, 0, raster.width, 0, 0, raster.width, raster.height)
            colorSpace?.let { bitmap.setColorSpace(it) }
            return bitmap
        }

        private fun fitLongEdge(w: Int, h: Int, limit: Int): Pair<Int, Int> {
            val longEdge = max(w, h)
            if (longEdge <= limit || longEdge <= 0) return w to h
            val s = limit.toDouble() / longEdge
            return max(1, (w * s).roundToInt()) to max(1, (h * s).roundToInt())
        }

        private fun Bitmap.asArgb8888(): Bitmap {
            if (config == Bitmap.Config.ARGB_8888 && !isHardWare()) return this
            val copy = copy(Bitmap.Config.ARGB_8888, false) ?: return this
            if (copy !== this) recycle()
            return copy
        }

        private fun Bitmap.isHardWare(): Boolean = config == Bitmap.Config.HARDWARE

        /** ImageDecoder 失败时的兜底：BitmapFactory + inSampleSize，再缩放到目标尺寸。 */
        private fun decodeWithBitmapFactory(file: File, target: (Int, Int) -> Pair<Int, Int>): Bitmap? = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            val (tw, th) = target(w, h)
            var sample = 1
            while (w / (sample * 2) >= tw && h / (sample * 2) >= th) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
                inMutable = false
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            if (decoded.width == tw && decoded.height == th) {
                decoded.asArgb8888()
            } else {
                val scaled = Bitmap.createScaledBitmap(decoded, tw, th, true)
                if (scaled !== decoded) decoded.recycle()
                scaled.asArgb8888()
            }
        }.getOrNull()
    }
}
