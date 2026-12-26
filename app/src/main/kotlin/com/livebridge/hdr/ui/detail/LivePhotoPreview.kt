package com.livebridge.hdr.ui.detail

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.livebridge.core.LiveBridge
import com.livebridge.hdr.R
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.ui.rememberHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 这张照片有没有可播放的实况视频。 */
fun GalleryItem.canPlayLive(): Boolean =
    item.flavor.hasMotion && (item.video?.isFile == true || item.flavor.isStandard)

/**
 * 实况预览的临时诊断日志：写到应用专属外部目录（/sdcard/Android/data/<包名>/files/live_preview.log），
 * 不依赖 logcat，方便排查黑屏 / 播放失败；文件超过 64 KB 时清空重写。
 */
internal object LivePreviewLog {
    private const val TAG = "LiveBridgePreview"
    private const val MAX_BYTES = 64 * 1024L

    fun clear(context: Context) = write(context, "---- new preview ----")

    fun write(context: Context, message: String) {
        try {
            Log.d(TAG, message)
        } catch (_: Throwable) {
        }
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val file = File(dir, "live_preview.log")
            if (file.length() > MAX_BYTES) file.writeText("")
            val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            file.appendText("[$time] $message\n")
        }
    }
}

/**
 * 实况播放状态：按住预览时播放，松手停止。
 * vivo 实况直接播放同目录的配对 MP4；标准 Motion Photo 首次按住时把内嵌视频提取到缓存。
 */
class LivePhotoState(
    private val context: Context,
    private val item: GalleryItem,
    private val scope: CoroutineScope,
) {
    var playing by mutableStateOf(false)
        private set
    var preparing by mutableStateOf(false)
        private set
    var videoFile by mutableStateOf<File?>(null)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    /** 视频首帧已经渲染到 TextureView；首帧之前继续显示静态图，避免黑屏。 */
    var frameReady by mutableStateOf(false)
        private set

    private var pressed = false
    private var job: Job? = null
    /** 内嵌视频的提取任务还在跑（松手也不取消）：这时再按住就等它，不重复起任务。 */
    private var extracting = false

    init {
        videoFile = item.item.video?.takeIf { it.isFile }
    }

    fun pressStart() {
        pressed = true
        errorMessage = null
        frameReady = false
        LivePreviewLog.clear(context)
        LivePreviewLog.write(
            context,
            "pressStart item=${item.item.name} flavor=${item.item.flavor} " +
                "paired=${item.item.video?.absolutePath} standard=${item.item.flavor.isStandard}",
        )
        val cached = videoFile
        if (cached != null && cached.isFile) {
            playing = true
            return
        }
        if (preparing) return
        preparing = true
        // 上一次提取还在跑（松手不会取消它）：等它，别再起一个任务抢同一个临时文件。
        if (extracting) return
        extracting = true
        job = scope.launch {
            val file = withContext(Dispatchers.IO) { preparePlayableVideo(context, item) }
            extracting = false
            preparing = false
            LivePreviewLog.write(context, "preparePlayableVideo result=${file?.absolutePath} len=${file?.length()}")
            if (file != null) {
                videoFile = file
                if (pressed) playing = true
            } else if (pressed) {
                errorMessage = context.getString(R.string.detail_live_failed)
                Toast.makeText(context, R.string.detail_live_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun pressEnd() {
        pressed = false
        playing = false
        frameReady = false
        // 提取内嵌视频的任务不取消：让它跑完把结果缓存下来，下次按住立刻播放。
        // 取消会和下一次按住并发写同一个临时文件，反而可能误报「无法播放实况」。
        preparing = false
        LivePreviewLog.write(context, "pressEnd")
    }

    /** 左下角「实况」按钮：点击播放完整视频，再点停止（或播完自动停止）。 */
    fun toggleClickPlay() {
        if (playing || preparing) pressEnd() else pressStart()
    }

    fun stop() {
        pressed = false
        playing = false
        frameReady = false
        preparing = false
    }

    fun markFrameReady() {
        if (playing) frameReady = true
    }

    /** 播放器报错 / 首帧超时：回到静态图并显示原因。 */
    fun playbackFailed(message: String) {
        pressed = false
        playing = false
        frameReady = false
        errorMessage = message
        Toast.makeText(context, context.getString(R.string.detail_live_failed) + "：" + message, Toast.LENGTH_LONG).show()
    }

    fun dispose() {
        pressed = false
        playing = false
        frameReady = false
        preparing = false
        extracting = false
        job?.cancel()
        job = null
    }
}

@Composable
fun rememberLivePhotoState(item: GalleryItem?): LivePhotoState? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(item?.key, item?.item?.video?.absolutePath) {
        if (item != null && item.canPlayLive()) LivePhotoState(context, item, scope) else null
    }
    DisposableEffect(state) {
        onDispose { state?.dispose() }
    }
    return state
}

/**
 * 长按手势：按住约 0.4 秒触发播放，松手停止；不消费滑动事件，水平翻页仍然正常。
 * 手指移动被翻页器接管时也会停止。
 */
fun Modifier.livePhotoLongPress(
    enabled: Boolean,
    /** 状态实例换了（换了一张照片 / 配上了视频）就重新挂手势，免得操作到旧状态。 */
    key: Any? = Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val releasedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed || change.isConsumed) return@withTimeoutOrNull true
                }
                @Suppress("UNREACHABLE_CODE")
                true
            }
            if (releasedEarly == null) {
                onStart()
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed || change.isConsumed) break
                }
                onEnd()
            }
        }
    }
}

/** 预览区覆盖层：播放中显示视频，结束后回到静态图；播放按钮在 [LivePhotoChip]。 */
@Composable
fun LivePhotoLayer(state: LivePhotoState, modifier: Modifier = Modifier) {
    Box(modifier) {
        val file = state.videoFile
        if (state.playing && file != null) {
            LiveVideoPlayer(
                file = file,
                onFinished = { state.pressEnd() },
                onError = { state.playbackFailed(it) },
                onFirstFrame = state::markFrameReady,
                modifier = Modifier.fillMaxSize(),
            )
            if (!state.frameReady) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(36.dp),
                    color = Color.White,
                    strokeWidth = 3.dp,
                )
            }
        } else {
            if (state.preparing) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(36.dp),
                    color = Color.White,
                    strokeWidth = 3.dp,
                )
            }
            state.errorMessage?.let { message ->
                Surface(
                    color = Color.Black.copy(alpha = 0.7f),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(12.dp),
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * 预览区右上角的「实况」按钮：点一下播放，再点停止。
 * 按住预览区本身也会播放（见 [livePhotoLongPress]）。
 */
@Composable
fun LivePhotoChip(state: LivePhotoState, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val active = state.playing || state.preparing
    val label = stringResource(if (active) R.string.detail_live_stop else R.string.detail_live_play)
    Surface(
        color = Color.Black.copy(alpha = if (active) 0.4f else 0.6f),
        contentColor = Color.White,
        shape = RoundedCornerShape(50),
        modifier = modifier
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable {
                haptics.click()
                state.toggleClickPlay()
            },
    ) {
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_motion),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (active) R.string.detail_live_stop else R.string.badge_live),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * 用 TextureView + Google 官方 Media3 / ExoPlayer 播放实况。
 *
 * 之前用 VideoView（SurfaceView）：详情页外层套了 graphicsLayer（预测性返回的缩放/淡出），
 * SurfaceView 在这种离屏图层里容易整个黑掉；TextureView 把视频画进视图层，和详情页一起合成，
 * 不依赖独立 Surface / 窗口层级。准备、首帧、错误都会写到 LivePreviewLog。
 */
@Composable
private fun LiveVideoPlayer(
    file: File,
    onFinished: () -> Unit,
    onError: (String) -> Unit,
    onFirstFrame: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val currentOnFinished by rememberUpdatedState(onFinished)
    val currentOnError by rememberUpdatedState(onError)
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    val controller = remember(file) {
        LiveVideoController(
            context = context,
            file = file,
            onFinished = { currentOnFinished() },
            onError = { currentOnError(it) },
            onFirstFrame = { currentOnFirstFrame() },
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    AndroidView(
        // 不用黑色背景：首帧渲染出来之前保持透明，让下面的 SDR / HDR 静态图继续可见。
        modifier = modifier,
        factory = { ctx ->
            AspectTextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = controller
                controller.bind(this)
            }
        },
        update = { view ->
            controller.bind(view)
        },
    )
}

/** TextureView 的 SurfaceTexture 生命周期 + ExoPlayer 控制。 */
private class LiveVideoController(
    private val context: Context,
    private val file: File,
    private val onFinished: () -> Unit,
    private val onError: (String) -> Unit,
    private val onFirstFrame: () -> Unit,
) : TextureView.SurfaceTextureListener, Player.Listener {

    private val main = Handler(Looper.getMainLooper())
    private var view: AspectTextureView? = null
    private var surface: Surface? = null
    private var player: ExoPlayer? = null
    private var ready = false
    private var sizeKnown = false
    private var playStarted = false
    private var rendered = false
    private var released = false

    private val playFallback = Runnable {
        if (!released && ready && !playStarted) {
            LivePreviewLog.write(context, "video size not reported; starting playback anyway")
            main.removeCallbacks(frameTimeout)
            main.postDelayed(frameTimeout, FIRST_FRAME_TIMEOUT_MS)
            startPlaybackNow()
        }
    }

    private val frameTimeout = Runnable {
        if (!released && !rendered) {
            LivePreviewLog.write(context, "timeout: no first frame after ${FIRST_FRAME_TIMEOUT_MS}ms (ready=$ready)")
            fail("视频没有渲染出画面")
        }
    }

    fun bind(textureView: AspectTextureView) {
        if (released) return
        view = textureView
        textureView.surfaceTextureListener = this
        if (textureView.isAvailable && surface == null) {
            textureView.surfaceTexture?.let { onSurfaceTextureAvailable(it, textureView.width, textureView.height) }
        }
        player?.videoSize?.let { size ->
            if (size.width > 0 && size.height > 0) textureView.setVideoSize(size.width, size.height)
        }
    }

    override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        LivePreviewLog.write(context, "surface available ${width}x${height}")
        surface?.release()
        surface = Surface(surfaceTexture)
        startPlayerIfReady()
    }

    override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        view?.requestLayout()
    }

    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
        LivePreviewLog.write(context, "surface destroyed")
        stopPlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
        if (!rendered && player != null && ready && playStarted) {
            markRendered("texture updated")
        }
    }

    private fun startPlayerIfReady() {
        if (released || player != null || surface == null) return
        try {
            LivePreviewLog.write(
                context,
                "ExoPlayer prepare file=${file.absolutePath} exists=${file.isFile} len=${file.length()} readable=${file.canRead()}",
            )
            val p = ExoPlayer.Builder(context).build()
            player = p
            p.addListener(this)
            p.setVideoSurface(surface)
            p.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            // 先等画面尺寸回来、把 TextureView 的变换矩阵设置好，再开始播放，
            // 避免第一帧在矩阵生效前被拉伸（首次长按看到的一瞬间变形）。
            p.playWhenReady = false
            p.prepare()
            main.removeCallbacks(frameTimeout)
            main.postDelayed(frameTimeout, FIRST_FRAME_TIMEOUT_MS)
            LivePreviewLog.write(context, "ExoPlayer prepare() called, waiting for video size")
        } catch (t: Throwable) {
            LivePreviewLog.write(context, "prepare exception: ${t.javaClass.simpleName}: ${t.message}")
            fail("视频准备失败（${t.javaClass.simpleName}）")
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        val name = when (playbackState) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> playbackState.toString()
        }
        val p = player
        LivePreviewLog.write(
            context,
            "onPlaybackStateChanged $name duration=${p?.duration} size=${p?.videoSize?.width}x${p?.videoSize?.height}",
        )
        when (playbackState) {
            Player.STATE_READY -> {
                ready = true
                if (!sizeKnown) {
                    main.removeCallbacks(playFallback)
                    main.postDelayed(playFallback, SIZE_WAIT_MS)
                }
                maybeStartPlayback()
            }
            Player.STATE_ENDED -> {
                main.removeCallbacks(frameTimeout)
                if (!released) onFinished()
            }
        }
    }

    private fun maybeStartPlayback() {
        if (released || playStarted || !ready || !sizeKnown) return
        main.removeCallbacks(playFallback)
        startPlaybackNow()
    }

    private fun startPlaybackNow() {
        if (released || playStarted) return
        val p = player ?: return
        playStarted = true
        // 让尺寸变换先走一次布局/绘制，再开播
        view?.post {
            if (released || player !== p) return@post
            p.playWhenReady = true
            p.play()
            LivePreviewLog.write(context, "play() called isPlaying=${p.isPlaying}")
        }
    }

    override fun onRenderedFirstFrame() {
        markRendered("ExoPlayer onRenderedFirstFrame")
    }

    private fun markRendered(source: String) {
        if (rendered) return
        rendered = true
        main.removeCallbacks(frameTimeout)
        LivePreviewLog.write(context, "first frame rendered ($source)")
        if (!released) onFirstFrame()
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        LivePreviewLog.write(
            context,
            "onVideoSizeChanged ${videoSize.width}x${videoSize.height} rotation=${videoSize.unappliedRotationDegrees}",
        )
        if (videoSize.width > 0 && videoSize.height > 0) {
            sizeKnown = true
            main.removeCallbacks(playFallback)
            view?.setVideoSize(videoSize.width, videoSize.height)
            maybeStartPlayback()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        LivePreviewLog.write(
            context,
            "onPlayerError code=${error.errorCode} name=${error.errorCodeName} message=${error.message}",
        )
        fail("视频播放失败（${error.errorCodeName}）")
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        LivePreviewLog.write(context, "onIsPlayingChanged=$isPlaying")
    }

    private fun stopPlayer() {
        main.removeCallbacks(frameTimeout)
        main.removeCallbacks(playFallback)
        val p = player
        player = null
        ready = false
        sizeKnown = false
        playStarted = false
        rendered = false
        if (p != null) {
            runCatching { p.removeListener(this) }
            runCatching { p.stop() }
            runCatching { p.clearVideoSurface() }
            runCatching { p.release() }
        }
        runCatching { surface?.release() }
        surface = null
    }

    private fun fail(message: String) {
        if (released) return
        LivePreviewLog.write(context, "fail: $message")
        stopPlayer()
        onError(message)
    }

    fun release() {
        if (released) return
        released = true
        LivePreviewLog.write(context, "release")
        stopPlayer()
        view = null
    }

    private companion object {
        const val FIRST_FRAME_TIMEOUT_MS = 4000L
        const val SIZE_WAIT_MS = 250L
    }
}

/** 保持视频比例居中显示的 TextureView（和原 VideoView 的 FIT_CENTER 类似）。 */
private class AspectTextureView(context: Context) : TextureView(context) {
    private var videoWidth = 0
    private var videoHeight = 0

    fun setVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (width == videoWidth && height == videoHeight) return
        videoWidth = width
        videoHeight = height
        updateTransform()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateTransform()
    }

    private fun updateTransform() {
        if (videoWidth <= 0 || videoHeight <= 0 || width == 0 || height == 0) return
        val viewAspect = width.toFloat() / height
        val videoAspect = videoWidth.toFloat() / videoHeight
        val matrix = Matrix()
        if (videoAspect > viewAspect) {
            matrix.setScale(1f, viewAspect / videoAspect, width / 2f, height / 2f)
        } else {
            matrix.setScale(videoAspect / viewAspect, 1f, width / 2f, height / 2f)
        }
        setTransform(matrix)
    }
}

private fun preparePlayableVideo(context: Context, item: GalleryItem): File? {
    val scanItem = item.item
    val paired = scanItem.video
    if (paired != null && paired.isFile) return paired
    if (!scanItem.flavor.isStandard) return null
    val dir = File(context.cacheDir, "live_preview").apply { mkdirs() }
    val hash = Integer.toHexString(item.key.hashCode())
    val out = File(dir, "${scanItem.file.nameWithoutExtension}-$hash.mp4")
    if (out.isFile && out.length() > 0) return out
    return if (LiveBridge.extractVideoTo(scanItem.file, out)) {
        out
    } else {
        out.delete()
        null
    }
}
