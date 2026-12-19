package com.livebridge.hdr.platform

import android.graphics.Bitmap
import com.livebridge.core.GrayJpeg
import java.io.ByteArrayOutputStream

/**
 * core 的 [GrayJpeg] 平台实现：手机上没有 javax.imageio，用 [Bitmap.compress] 编 JPEG。
 *
 * Bitmap.compress 的 JPEG 只接受 ARGB_8888 / RGB_565，不接受单通道位图，
 * 所以灰度用 R=G=B 的不透明 ARGB_8888 承载。解码端取亮度或各通道（R=G=B），
 * 三通道相同不影响结果；增益图在规范里允许是灰度图或彩色图。
 *
 * 像素全部是不透明色，位图是 sRGB，compress 不会做色彩空间转换，灰度值原样进 JPEG 的 Y 通道。
 */
object AndroidGrayJpeg {

    fun install() {
        GrayJpeg.delegate = ::encode
    }

    /** 返回 null 表示编码失败（尺寸不合法或 compress 返回 false），由 core 决定是否走兜底。 */
    private fun encode(gray: ByteArray, width: Int, height: Int, quality: Int): ByteArray? {
        if (width <= 0 || height <= 0) return null
        val count = width.toLong() * height
        if (count > gray.size || count > Int.MAX_VALUE) return null
        val pixels = IntArray(count.toInt()) { i ->
            val v = gray[i].toInt() and 0xFF
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return try {
            val out = ByteArrayOutputStream((count / 4 + 4096).toInt())
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)) {
                out.toByteArray()
            } else {
                null
            }
        } finally {
            bitmap.recycle()
        }
    }
}
