package com.livebridge.hdr.ui.detail

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.View
import com.itgsa.animation.sharedview.ViewAnimationConfig
import com.itgsa.animation.sharedview.ViewAnimationExtras
import com.itgsa.animation.sharedview.ViewAnimationListener
import com.itgsa.animation.sharedview.ViewAnimationManager
import com.itgsa.animation.sharedview.ViewAnimationType
import com.livebridge.core.LiveBridge
import com.livebridge.hdr.data.GalleryItem
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 一镜到底（金标联盟 SharedViewKit）的接入层。
 *
 * 页面本身是 Compose，KIT 只认识 Activity 之间的 View 转场，所以详情页放在独立的
 * [DetailActivity]，并走 KIT 的 Bitmap 源重载：把相册格子的缩略图 + 格子屏幕坐标 +
 * 圆角半径交给 KIT。设备不支持、参数不全或 KIT 返回 null 时，全部降级成普通跳转。
 *
 * 返回时先刷新落点 bounds 再 finish；找不到源格子（被回收/旋转）时改用淡出兜底。
 */
object DetailTransition {

    /** 相册格子每次布局后登记：同一张照片的落点 + 共用外观参数。 */
    private class SourceEntry(
        val screen: Rect,
        val window: Rect,
        val radiusPx: Float,
        val color: Int,
    )

    private class Session(
        val key: String,
        val radiusPx: Float,
        val color: Int,
        val bitmap: Bitmap?,
    )

    private val sources = ConcurrentHashMap<String, SourceEntry>()
    private val protocolVersion: Int by lazy {
        runCatching { ViewAnimationManager.isViewAnimationSupported() }.getOrDefault(0)
    }

    /** 当前设备是否声明支持一镜到底（协议版本 > 0）。 */
    val isSupported: Boolean get() = protocolVersion > 0

    /** SharedViewKit 声明的协议版本（0 = 不支持）。 */
    val protocol: Int get() = protocolVersion

    /** 启动前把照片交给 [DetailActivity]；进程被杀后靠 Intent 里的路径重建。 */
    @Volatile
    var pendingItem: GalleryItem? = null
        private set

    @Volatile
    private var session: Session? = null

    /**
     * 相册格子布局时调用。[relative] 是格子相对 Compose 根 View 的矩形，
     * [rootView] 是 Compose 根 View，用来换算屏幕 / 窗口坐标。
     */
    fun updateSource(
        key: String,
        relative: Rect,
        rootView: View,
        radiusPx: Float,
        color: Int,
    ) {
        val screenLoc = IntArray(2)
        val windowLoc = IntArray(2)
        rootView.getLocationOnScreen(screenLoc)
        rootView.getLocationInWindow(windowLoc)
        val screen = Rect(
            relative.left + screenLoc[0],
            relative.top + screenLoc[1],
            relative.right + screenLoc[0],
            relative.bottom + screenLoc[1],
        )
        val window = Rect(
            relative.left + windowLoc[0],
            relative.top + windowLoc[1],
            relative.right + windowLoc[0],
            relative.bottom + windowLoc[1],
        )
        sources[key] = SourceEntry(screen, window, radiusPx, color)
    }

    fun removeSource(key: String) {
        sources.remove(key)
    }

    /**
     * 打开详情页。[bitmap] 是相册格子当前显示的缩略图（按正方形居中裁切），
     * 为空、设备不支持或 KIT 返回 null 时普通 startActivity。
     */
    fun launch(context: Context, item: GalleryItem, bitmap: Bitmap?, radiusPx: Float, color: Int) {
        pendingItem = item
        val intent = Intent(context, DetailActivity::class.java).apply {
            putExtra(EXTRA_JPG, item.item.file.absolutePath)
            putExtra(EXTRA_VIDEO, item.item.video?.absolutePath)
            putExtra(EXTRA_URI, item.uri?.toString())
            putExtra(EXTRA_COLOR, color)
        }

        var options: ActivityOptions? = null
        var usedBitmap: Bitmap? = null
        if (isSupported && bitmap != null && !bitmap.isRecycled) {
            val entry = sources[item.key]
            val bounds = entry?.let(::boundsForCurrentMode)
            if (bounds != null && !bounds.isEmpty) {
                val launchBitmap = centerCropSquare(bitmap)
                usedBitmap = launchBitmap
                options = runCatching {
                    val bundle = ViewAnimationConfig()
                        .setRadius(radiusPx)
                        .setColor(color)
                        .toBundle()
                    putFallbackIfSupported(bundle)
                    ViewAnimationManager.makeViewAnimationOptions(
                        launchBitmap,
                        bounds,
                        radiusPx,
                        bundle,
                        NoopListener,
                    )
                }.getOrNull()
            }
        }

        if (options != null) {
            session = Session(item.key, radiusPx, color, usedBitmap)
            try {
                context.startActivity(intent, options.toBundle())
                return
            } catch (t: Throwable) {
                session = null
            }
        }
        session = null
        context.startActivity(intent)
    }

    /** 在 [DetailActivity.finish] 之前调用：刷新返回落点并设置兜底动画。 */
    fun overrideReturn(activity: Activity) {
        val s = session ?: return
        val entry = sources[s.key]
        val bounds = entry?.let(::boundsForCurrentMode)
        val config = ViewAnimationConfig()
        if (bounds != null && !bounds.isEmpty) {
            config
                .setBounds(bounds)
                .setRadius(s.radiusPx)
                .setColor(s.color)
        } else if (supportsBackAnimType()) {
            // 源格子已经不在（列表回收、旋转等）：别飞到错误位置，用淡出兜底。
            config.setBackAnimType(ViewAnimationType.VIEW_ANIM_FADE_OUT)
        }
        val bundle = config.toBundle()
        putFallbackIfSupported(bundle)
        putBitmapIfSupported(bundle, s.bitmap)
        runCatching { ViewAnimationManager.overrideViewAnimationTransition(activity, bundle) }
    }

    fun clearSession() {
        session = null
    }

    fun takePendingItem(): GalleryItem? {
        val item = pendingItem
        pendingItem = null
        return item
    }

    /** 从 Intent 里的路径重建（进程被杀、旋转后）。调用方应在 IO 线程调用。 */
    fun reconstruct(intent: Intent): GalleryItem? {
        val jpg = intent.getStringExtra(EXTRA_JPG) ?: return null
        val video = intent.getStringExtra(EXTRA_VIDEO)
        val uri = intent.getStringExtra(EXTRA_URI)
        return runCatching {
            val file = File(jpg)
            if (!file.isFile) return@runCatching null
            val v = video?.let(::File)?.takeIf { it.isFile }
            GalleryItem(LiveBridge.scanItem(file, v), uri?.let(Uri::parse))
        }.getOrNull()
    }

    fun colorFromIntent(intent: Intent, fallback: Int): Int =
        intent.getIntExtra(EXTRA_COLOR, fallback)

    private val NoopListener = object : ViewAnimationListener {
        override fun onAnimationStart(animMode: Int) = Unit
        override fun onAnimationCancel(animMode: Int) = Unit
        override fun onAnimationEnd(animMode: Int) = Unit
    }

    private fun boundsForCurrentMode(entry: SourceEntry): Rect? {
        val meta = supportedExtras()?.get(ViewAnimationExtras.EXTRA_BOUNDS)
        return when (parseBoundsMode(meta)) {
            "WINDOW" -> entry.window
            else -> entry.screen
        }
    }

    private fun supportedExtras(): Map<String, String>? =
        runCatching { ViewAnimationManager.getViewAnimationExtras() }.getOrNull()

    private fun parseBoundsMode(meta: String?): String {
        if (meta.isNullOrBlank()) return "SCREEN"
        val parts = meta.split("|")
        if (parts.size >= 2) {
            val token = parts[1].trim().uppercase()
            if (token == "WINDOW" || token == "SCREEN") return token
        }
        return if (meta.uppercase().contains("WINDOW")) "WINDOW" else "SCREEN"
    }

    private fun supportsBackAnimType(): Boolean =
        supportedExtras()?.containsKey(ViewAnimationExtras.EXTRA_BACK_ANIM_TYPE) == true

    private fun putFallbackIfSupported(bundle: Bundle) {
        val extras = supportedExtras() ?: return
        if (extras.containsKey(ViewAnimationExtras.EXTRA_FALLBACK_ANIM_TYPE)) {
            bundle.putInt(
                ViewAnimationExtras.EXTRA_FALLBACK_ANIM_TYPE,
                ViewAnimationType.VIEW_ANIM_EXPLODE_OUT,
            )
        }
    }

    private fun putBitmapIfSupported(bundle: Bundle, bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        val extras = supportedExtras() ?: return
        if (extras.containsKey(ViewAnimationExtras.EXTRA_BITMAP)) {
            bundle.putParcelable(ViewAnimationExtras.EXTRA_BITMAP, bitmap)
        }
    }

    private fun centerCropSquare(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        if (size <= 0) return src
        if (src.width == size && src.height == size) return src
        val x = (src.width - size) / 2
        val y = (src.height - size) / 2
        return runCatching { Bitmap.createBitmap(src, x, y, size, size) }.getOrDefault(src)
    }

    const val EXTRA_JPG = "livebridge.detail.jpg"
    const val EXTRA_VIDEO = "livebridge.detail.video"
    const val EXTRA_URI = "livebridge.detail.uri"
    const val EXTRA_COLOR = "livebridge.detail.color"
}
