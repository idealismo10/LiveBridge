package com.livebridge.hdr.ui.motion

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.livebridge.hdr.ui.components.ThumbCorner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 一镜到底：相册 / 记录里的缩略图和看图器的预览区是同一张图的两种形态，
 * 打开和返回时让这张图在两个位置之间连续移动，而不是整页切换。
 *
 * 只用稳定 API（位置测量 + 手写插值）实现，不依赖实验性的共享元素，也不引入第三方 AAR：
 * 缩略图格子把自己的位置登记到 [HeroAnchors]，看图器把预览区的位置报给 [HeroController]，
 * [HeroImage] 按进度在两个矩形之间插值。系统返回手势的进度可以直接驱动同一个进度值。
 */
enum class HeroPhase { IDLE, OPENING, OPEN, CLOSING }

/** 缩略图格子在根布局里的位置和显示比例；格子离开屏幕时注销。 */
class HeroAnchors {
    private val rects = HashMap<String, Rect>()
    private val aspects = HashMap<String, Float>()

    fun reportBounds(key: String, rect: Rect) {
        rects[key] = rect
    }

    /** 缩略图解码出来之后才知道显示比例（EXIF 旋转后的宽高比）。 */
    fun reportAspect(key: String, aspect: Float) {
        if (aspect > 0f) aspects[key] = aspect
    }

    fun forget(key: String) {
        rects.remove(key)
        aspects.remove(key)
    }

    fun rectOf(key: String): Rect? = rects[key]

    fun aspectOf(key: String): Float = aspects[key] ?: 0f
}

private val OpenSpec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 260f)
private val CancelSpec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)
private val CloseSpec = tween<Float>(durationMillis = 230, easing = FastOutLinearInEasing)
private val FadeSpec = tween<Float>(durationMillis = 160, easing = LinearOutSlowInEasing)

/**
 * 一次转场的状态机。
 *
 * [progress] 0 = 缩略图位置，1 = 预览区位置；看图器的界面透明度也跟着它走。
 * 入场：点缩略图 → [open] → 看图器量到预览区 → [startOpen] → [settle]（预览区自己的图就绪）。
 * 退场：返回手势 [startClose] / [seek] / [cancelClose]，或直接 [commitClose]。
 */
@Stable
class HeroController(private val scope: CoroutineScope) {

    val anchors = HeroAnchors()

    var key by mutableStateOf<String?>(null)
        private set
    var from by mutableStateOf(Rect.Zero)
        private set
    var to by mutableStateOf<Rect?>(null)
        private set

    /** 缩略图的显示比例（宽 / 高）；0 表示还不知道。 */
    var aspect by mutableFloatStateOf(0f)
        private set

    /** false = 找不到起点格子，退化成整页淡入淡出。 */
    var anchored by mutableStateOf(false)
        private set
    var phase by mutableStateOf(HeroPhase.IDLE)
        private set
    var settled by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(1f)
        private set

    /**
     * 转场层的透明度：入场和退场时是 1；预览区自己的图就绪后从 1 淡到 0，
     * 底下的清晰图同时淡入，这样不会从模糊缩略图「跳」成清晰图。
     */
    var fade by mutableFloatStateOf(1f)
        private set

    private var velocity = 0f
    /** 本次返回手势开始时的进度；手势进度按它折算，打开动画没播完就返回也不会跳。 */
    private var closeStartProgress = 1f
    private var job: Job? = null
    private var openStarted = false
    private var committing = false
    private var settling = false

    /** 现在要不要由转场层来画这张图。 */
    val visible: Boolean get() = key != null && to != null && anchored && !settled

    /** 源格子被点开：记下起点，等看图器量出预览区位置后开始入场。 */
    fun open(key: String) {
        cancelJob()
        val rect = anchors.rectOf(key)
        this.key = key
        from = rect ?: Rect.Zero
        aspect = anchors.aspectOf(key)
        anchored = rect != null
        to = null
        settled = false
        openStarted = false
        committing = false
        settling = false
        fade = 1f
        progress = 0f
        velocity = 0f
        phase = HeroPhase.OPENING
    }

    /** 看图器量到的预览区位置（根布局坐标）；只在还没开始退场时更新。 */
    fun updateTarget(rect: Rect) {
        if (phase == HeroPhase.OPENING || phase == HeroPhase.OPEN) to = rect
    }

    fun startOpen() {
        if (phase != HeroPhase.OPENING || to == null || openStarted) return
        openStarted = true
        job = scope.launch {
            animate(progress, 1f, velocity, OpenSpec) { value, v ->
                progress = value
                velocity = v
            }
            phase = HeroPhase.OPEN
        }
    }

    /**
     * 预览区自己的图已经就绪：转场层淡出，交给看图器自己画。
     * 起点和终点要留着，退场时还要靠它们把图缩回格子。
     */
    fun settle() {
        if (phase != HeroPhase.OPEN || settling) return
        settling = true
        cancelJob()
        job = scope.launch {
            animate(fade, 0f, 0f, FadeSpec) { value, _ -> fade = value }
            settled = true
            settling = false
        }
    }

    /** 缩略图解码晚于点击时，用看图器手里的图补上显示比例；预览区会跟着重新量位置。 */
    fun updateAspect(aspect: Float) {
        if (aspect > 0f && (phase == HeroPhase.OPENING || phase == HeroPhase.OPEN)) this.aspect = aspect
    }

    /** 返回手势开始：之后的位置由手势进度驱动。 */
    fun startClose(root: Rect?) {
        if (committing) return
        // CLOSING 也允许重新开始：上一次手势取消后的回弹动画可能还在跑。
        val canClose = phase == HeroPhase.OPEN ||
            (phase == HeroPhase.OPENING && to != null) ||
            phase == HeroPhase.CLOSING
        if (!canClose) return
        cancelJob()
        if (phase == HeroPhase.OPEN) {
            val rect = key?.let(anchors::rectOf)
            if (rect != null && (root == null || root.overlaps(rect))) {
                from = rect
                anchored = true
            } else {
                anchored = false
            }
        }
        closeStartProgress = progress
        settled = false
        settling = false
        fade = 1f
        phase = HeroPhase.CLOSING
    }

    /** 手势进度：0 = 还在预览区，1 = 回到缩略图。 */
    fun seek(gesture: Float) {
        if (phase != HeroPhase.CLOSING || committing) return
        progress = (closeStartProgress * (1f - gesture)).coerceIn(0f, 1f)
        velocity = 0f
    }

    /** 手势取消：弹回预览区。 */
    fun cancelClose() {
        if (phase != HeroPhase.CLOSING || committing) return
        cancelJob()
        job = scope.launch {
            animate(progress, 1f, 0f, CancelSpec) { value, v ->
                progress = value
                velocity = v
            }
            phase = HeroPhase.OPEN
        }
    }

    /** 确认关闭：缩回缩略图之后回调 [onDone]。 */
    fun commitClose(onDone: () -> Unit) {
        when (phase) {
            HeroPhase.IDLE -> {
                onDone()
                return
            }

            HeroPhase.OPENING -> {
                if (to == null) {
                    // 预览区还没量出来：直接关掉
                    reset()
                    onDone()
                    return
                }
                startClose(null)
            }

            HeroPhase.OPEN -> startClose(null)
            HeroPhase.CLOSING -> Unit
        }
        if (committing) return
        committing = true
        cancelJob()
        job = scope.launch {
            animate(progress, 0f, 0f, CloseSpec) { value, _ -> progress = value }
            // 先让页面离开组合，再把状态归零：归零会把进度置回 1，页面还没移除时会被画出一帧。
            onDone()
            reset()
        }
    }

    fun reset() {
        cancelJob()
        key = null
        to = null
        from = Rect.Zero
        anchored = false
        phase = HeroPhase.IDLE
        progress = 1f
        settled = false
        settling = false
        fade = 1f
        committing = false
        openStarted = false
        velocity = 0f
    }

    private fun cancelJob() {
        job?.cancel()
        job = null
    }
}

@Composable
fun rememberHeroController(): HeroController {
    val scope = rememberCoroutineScope()
    return remember(scope) { HeroController(scope) }
}

/**
 * 转场里的那张图：从缩略图矩形（裁切填满）连续变形到预览区矩形（完整显示）。
 * 画在看图器自己的图层里、盖在预览区之上；[origin] 是看图器根节点在根布局里的左上角。
 */
@Composable
fun HeroImage(hero: HeroController, image: ImageBitmap?, origin: Rect, modifier: Modifier = Modifier) {
    val to = hero.to
    if (!hero.visible || to == null) return
    val from = hero.from
    val p = hero.progress
    val density = LocalDensity.current
    val left = lerp(from.left, to.left, p) - origin.left
    val top = lerp(from.top, to.top, p) - origin.top
    val width = lerp(from.width, to.width, p)
    val height = lerp(from.height, to.height, p)
    val radius = with(density) { ThumbCorner.toPx() } * (1f - p)
    Box(
        modifier
            .graphicsLayer { alpha = hero.fade }
            .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
            .size(with(density) { width.toDp() }, with(density) { height.toDp() })
            .clip(RoundedCornerShape(with(density) { radius.toDp() }))
            .background(Color.Black),
    ) {
        if (image != null) {
            val imageWidth = image.width.toFloat()
            val imageHeight = image.height.toFloat()
            // 起点：填满矩形（和格子的裁切一致）；终点：完整显示（和预览区一致）
            val cover = max(width / imageWidth, height / imageHeight)
            val fit = min(width / imageWidth, height / imageHeight)
            val scale = lerp(cover, fit, p)
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(
                        with(density) { (imageWidth * scale).toDp() },
                        with(density) { (imageHeight * scale).toDp() },
                    ),
            )
        }
    }
}
