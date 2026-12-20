package com.livebridge.hdr.ui.detail

import android.content.Context
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.livebridge.core.LiveBridge
import com.livebridge.hdr.R
import com.livebridge.hdr.data.GalleryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** 这张照片有没有可播放的实况视频。 */
fun GalleryItem.canPlayLive(): Boolean =
    item.flavor.hasMotion && (item.video?.isFile == true || item.flavor.isStandard)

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

    private var pressed = false
    private var job: Job? = null

    init {
        videoFile = item.item.video?.takeIf { it.isFile }
    }

    fun pressStart() {
        pressed = true
        val cached = videoFile
        if (cached != null && cached.isFile) {
            playing = true
            return
        }
        if (preparing) return
        preparing = true
        job = scope.launch {
            val file = withContext(Dispatchers.IO) { preparePlayableVideo(context, item) }
            preparing = false
            if (file != null) {
                videoFile = file
                if (pressed) playing = true
            } else if (pressed) {
                Toast.makeText(context, R.string.detail_live_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun pressEnd() {
        pressed = false
        playing = false
    }

    fun stop() {
        pressed = false
        playing = false
    }

    fun dispose() {
        pressed = false
        playing = false
        job?.cancel()
        job = null
    }
}

@Composable
fun rememberLivePhotoState(item: GalleryItem?): LivePhotoState? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(item?.key) {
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
    onStart: () -> Unit,
    onEnd: () -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    pointerInput(Unit) {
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

/** 预览区覆盖层：未播放时提示“长按预览”，播放中显示视频，结束后回到静态图。 */
@Composable
fun LivePhotoLayer(state: LivePhotoState, modifier: Modifier = Modifier) {
    Box(modifier) {
        val file = state.videoFile
        if (state.playing && file != null) {
            LiveVideoPlayer(
                file = file,
                onFinished = { state.pressEnd() },
                modifier = Modifier.fillMaxSize(),
            )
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
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_play),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.detail_play_live),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveVideoPlayer(file: File, onFinished: () -> Unit, modifier: Modifier) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val holder = remember { VideoHolder() }
    DisposableEffect(file) {
        onDispose {
            holder.view?.stopPlayback()
            holder.view = null
        }
    }
    AndroidView(
        modifier = modifier.background(Color.Black),
        factory = { ctx ->
            VideoView(ctx).apply {
                setOnPreparedListener { mp ->
                    mp.isLooping = false
                    start()
                }
                setOnCompletionListener { currentOnFinished() }
                setOnErrorListener { _, _, _ ->
                    currentOnFinished()
                    true
                }
                setVideoPath(file.absolutePath)
                tag = file.absolutePath
                start()
                holder.view = this
            }
        },
        update = { videoView ->
            if (videoView.tag != file.absolutePath) {
                videoView.tag = file.absolutePath
                videoView.setVideoPath(file.absolutePath)
            }
        },
    )
}

private class VideoHolder {
    var view: VideoView? = null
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
