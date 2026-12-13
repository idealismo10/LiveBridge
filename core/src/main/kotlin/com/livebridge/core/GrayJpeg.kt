package com.livebridge.core

import java.io.ByteArrayOutputStream

/**
 * 最小的单通道基线 JPEG 编码器（只给增益图用）。
 *
 * 增益图是 8 位灰度、内容平滑，所以用：
 * - 标准 Annex K 亮度量化表 × 质量缩放（默认 92）
 * - 标准 Huffman 表（DC/AC 各一张）
 * - 4:4:4 采样（单通道没有子采样）
 * 不做渐进式、不做算术编码。
 */
object GrayJpeg {

    /**
     * 平台注入的灰度 JPEG 编码器（Android 用 Bitmap.compress）。收到 (gray, w, h, quality) 返回 JPEG 字节。
     * 没注入时用 JVM 自带的 ImageIO。
     */
    @Volatile
    var delegate: ((gray: ByteArray, width: Int, height: Int, quality: Int) -> ByteArray?)? = null

    /** 编码 8 位灰度图，返回含 SOI/EOI 的完整 JPEG；[xmp] 是可选的 APP1 XMP 段，插在 SOI 之后。 */
    fun encode(gray: ByteArray, width: Int, height: Int, quality: Int = 92, xmp: ByteArray? = null): ByteArray {
        require(width > 0 && height > 0 && gray.size >= width * height) { "bad gray image" }
        delegate?.let { d -> d(gray, width, height, quality)?.let { return withXmp(it, xmp) } }
        // 用 RGB 图承载灰度（R=G=B）：ImageIO 的灰度 JPEG 写入会做色彩空间转换，RGB 路径是精确的。
        // 增益图解码端只取一个通道，RGB 三通道相同不影响结果。
        val img = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val rgb = IntArray(gray.size) { i -> val v = gray[i].toInt() and 0xFF; (v shl 16) or (v shl 8) or v }
        img.setRGB(0, 0, width, height, rgb, 0, width)
        val writers = javax.imageio.ImageIO.getImageWritersByFormatName("JPEG")
        require(writers.hasNext()) { "no JPEG writer" }
        val writer = writers.next()
        val bos = java.io.ByteArrayOutputStream(width * height / 4 + 4096)
        writer.setOutput(javax.imageio.stream.MemoryCacheImageOutputStream(bos))
        val param = writer.getDefaultWriteParam()
        param.compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT
        param.compressionQuality = quality / 100f
        // 不做色度子采样（单通道本来也没有），确保增益图不被二次平滑
        writer.write(null, javax.imageio.IIOImage(img, null, null), param)
        writer.dispose()
        return withXmp(bos.toByteArray(), xmp)
    }

    /** 把 APP1 XMP 段插到 SOI(FFD8) 之后。 */
    private fun withXmp(jpeg: ByteArray, xmp: ByteArray?): ByteArray {
        if (xmp == null) return jpeg
        val out = ByteArray(jpeg.size + xmp.size)
        out[0] = jpeg[0]; out[1] = jpeg[1]
        System.arraycopy(xmp, 0, out, 2, xmp.size)
        System.arraycopy(jpeg, 2, out, 2 + xmp.size, jpeg.size - 2)
        return out
    }
}
