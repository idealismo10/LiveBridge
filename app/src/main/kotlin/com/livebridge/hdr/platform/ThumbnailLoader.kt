package com.livebridge.hdr.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 缩略图加载器：内存 LruCache + 限并发的异步解码。
 *
 * 按目标尺寸解码（ImageDecoder.setTargetSize），不落盘、不引第三方库。
 * 缓存按字节数计上限；内存吃紧时由 App 回调 [trim]。
 */
object ThumbnailLoader {

    private val maxBytes: Int =
        (Runtime.getRuntime().maxMemory() / 8).coerceIn(16L shl 20, 96L shl 20).toInt()

    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val io = Dispatchers.IO.limitedParallelism(4)

    /** 只查缓存、不解码：给已经在内存里的缩略图一个同步初值，格子重新进入屏幕时不会先白一下。 */
    fun cached(uri: Uri?, file: File?, targetPx: Int): Bitmap? = cache.get(key(uri, file, targetPx))

    /** 缓存命中直接返回；否则切到 IO 线程解码。协程取消后结果会被丢弃（解码线程不可中断）。 */
    suspend fun load(context: Context, uri: Uri?, file: File?, targetPx: Int): Bitmap? {
        val key = key(uri, file, targetPx)
        cache.get(key)?.let { return it }
        return withContext(io) {
            coroutineContext.ensureActive()
            cache.get(key) ?: decode(context, uri, file, targetPx)?.also { cache.put(key, it) }
        }
    }

    /** 丢掉最近最少使用的一部分缓存，[fraction] = 0.5 表示清掉一半。 */
    fun trim(fraction: Float) {
        cache.trimToSize((maxBytes * (1f - fraction.coerceIn(0f, 1f))).toInt())
    }

    fun clear() = cache.evictAll()

    private fun key(uri: Uri?, file: File?, targetPx: Int): String =
        "${uri?.toString() ?: file?.absolutePath}@$targetPx"

    private fun decode(context: Context, uri: Uri?, file: File?, targetPx: Int): Bitmap? {
        fun from(source: ImageDecoder.Source): Bitmap? = runCatching {
            // 只有 (Source) 和 (Source, OnHeaderDecodedListener) 两个重载，没有 CancellationSignal 版
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val w = info.size.width
                val h = info.size.height
                val shortEdge = min(w, h)
                if (shortEdge > targetPx) {
                    val s = targetPx.toDouble() / shortEdge
                    decoder.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
                }
            }
        }.getOrNull()

        // 先按 MediaStore 的 uri 解；uri 失效（行已删、权限被收回）时退回文件路径。
        // 这个函数在 IO 线程里跑，文件是否存在也在这里判断。
        if (uri != null) {
            val source = runCatching { ImageDecoder.createSource(context.contentResolver, uri) }.getOrNull()
            if (source != null) from(source)?.let { return it }
        }
        if (file != null && file.isFile) {
            val source = runCatching { ImageDecoder.createSource(file) }.getOrNull()
            if (source != null) from(source)?.let { return it }
        }
        return null
    }
}
