package com.livebridge.hdr.ui.detail

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.widget.ImageView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.livebridge.hdr.DetailState
import com.livebridge.hdr.R
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.ui.motion.HeroController
import com.livebridge.hdr.ui.motion.HeroImage
import com.livebridge.hdr.ui.motion.HeroPhase
import com.livebridge.hdr.ui.rememberHaptics
import kotlinx.coroutines.launch

/**
 * 预览区高度：尽量贴合照片比例，夹在可用高度的 36%–62% 之间。
 * [aspect] 是缩略图的显示比例（宽 / 高），0 表示还不知道。
 */
fun previewHeightFor(availableHeight: Dp, availableWidth: Dp, aspect: Float): Dp {
    val natural = if (aspect > 0f) availableWidth / aspect else availableHeight * 0.5f
    return natural.coerceIn(availableHeight * 0.36f, availableHeight * 0.62f)
}

/**
 * 看图器：上面是固定不滚的预览区，下面是可滚的信息面板和固定在底部的操作栏。
 * 相册详情和记录里的输出预览共用这一个框架，区别只在 [sheet] 和 [actionBar] 里放什么。
 *
 * 一镜到底在这里落地：预览区把自己的位置报给 [hero]，入场时缩略图连续放大到预览区，
 * 返回时缩回去；系统返回手势的进度直接驱动这段动画。整页界面的透明度跟着同一个进度走。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoViewer(
    hero: HeroController,
    detail: DetailState,
    liveItem: GalleryItem?,
    thumbnail: Bitmap?,
    title: String,
    subtitle: String?,
    onClosed: () -> Unit,
    onDisposed: () -> Unit,
    sheet: @Composable ColumnScope.() -> Unit,
    actionBar: @Composable ColumnScope.() -> Unit,
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val hasHdr = detail.report?.flavor?.hasHdr == true
    val pagerState = rememberPagerState(pageCount = { if (hasHdr) 2 else 1 })
    val current = pagerState.currentPage
    val liveState = rememberLivePhotoState(liveItem)
    LaunchedEffect(current, liveState) { liveState?.stop() }
    // 开始往回缩就停掉实况：不然视频会盖在转场层下面继续响到看图器销毁。
    LaunchedEffect(hero.phase) {
        if (hero.phase == HeroPhase.CLOSING) liveState?.stop()
    }
    val livePlaying = liveState?.playing == true
    val realHdr = detail.simulated?.hdrGainmap
    val hdrLabel = stringResource(R.string.detail_hdr)

    // 真实 HDR 只在窗口是 HDR 色彩模式时生效：硬件加速的 Canvas 才会自动套用增益图。
    // 离开看图器（或这张照片没有可挂的增益图）就恢复默认，免得相册页白白占用 HDR 资源。
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, realHdr, livePlaying, current) {
        activity?.window?.colorMode =
            if (realHdr != null && !livePlaying && current == 1) {
                ActivityInfo.COLOR_MODE_HDR
            } else {
                ActivityInfo.COLOR_MODE_DEFAULT
            }
        onDispose { activity?.window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT }
    }

    DisposableEffect(Unit) {
        onDispose { onDisposed() }
    }

    // 返回：系统手势的进度驱动看图器缩回缩略图；松手取消时弹回，手势完成后才真正关闭。
    // 不支持预测性进度（或从左上角按钮返回）时，直接播一段收尾动画再关闭。
    var root by remember { mutableStateOf(Rect.Zero) }
    val currentOnClosed by rememberUpdatedState(onClosed)
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(backDispatcher) {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                hero.startClose(root)
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                hero.seek(backEvent.progress)
            }

            override fun handleOnBackPressed() {
                hero.commitClose { currentOnClosed() }
            }

            override fun handleOnBackCancelled() {
                hero.cancelClose()
            }
        }
        backDispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }

    // 预览区位置量到了就开始入场；预览区自己的图就绪后撤掉转场层。
    LaunchedEffect(hero.to) {
        if (hero.to != null) hero.startOpen()
    }
    LaunchedEffect(hero.phase, detail.sdr, detail.loading) {
        if (hero.phase == HeroPhase.OPEN && (detail.sdr != null || !detail.loading)) hero.settle()
    }

    LaunchedEffect(thumbnail) {
        if (thumbnail != null) hero.updateAspect(thumbnail.width.toFloat() / thumbnail.height)
    }

    // 转场层画的是当前这一页的图：HDR 页退场时不能突然换成 SDR 图。
    val heroImage = remember(detail.sdr, detail.simulated, thumbnail, current) {
        if (current == 1) {
            (detail.simulated?.hdr ?: detail.sdr)?.asImageBitmap()
        } else {
            (detail.sdr ?: thumbnail)?.asImageBitmap()
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // 看图器盖在页面上面：整屏吃掉触摸，免得点到下面的相册 / 记录格子。
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                }
            }
            .onGloballyPositioned { root = it.boundsInRoot() },
    ) {
        val portrait = maxHeight >= maxWidth
        // 竖屏：预览区占满宽度放在上面，信息面板占剩下的高度；横屏：预览区在左，信息面板在右占满高度。
        val sheetWidth = if (portrait) maxWidth else minOf(400.dp, maxWidth * 0.42f)
        val previewWidth = if (portrait) maxWidth else maxWidth - sheetWidth
        val previewHeight = if (portrait) previewHeightFor(maxHeight, maxWidth, hero.aspect) else maxHeight
        val sheetHeight = if (portrait) maxHeight - previewHeight else maxHeight

        Box(Modifier.fillMaxSize()) {
            // 垫底的黑：面板圆角和预览 / 面板的接缝处不要透出下面的页面，跟着转场进度淡入。
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = hero.progress }
                    .background(Color.Black),
            )

            // —— 预览区：SDR / HDR 两页，实况视频盖在上面 ——
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .size(previewWidth, previewHeight)
                    .onGloballyPositioned { hero.updateTarget(it.boundsInRoot()) }
                    .graphicsLayer {
                        alpha = hero.progress
                        if (!hero.anchored) {
                            val scale = 0.94f + 0.06f * hero.progress
                            scaleX = scale
                            scaleY = scale
                        }
                    }
                    .background(Color.Black),
            ) {
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = hasHdr,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (liveState != null) {
                                    Modifier.livePhotoLongPress(
                                        enabled = true,
                                        key = liveState,
                                        onStart = {
                                            haptics.longPress()
                                            liveState.pressStart()
                                        },
                                        onEnd = liveState::pressEnd,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        when (page) {
                            0 -> {
                                val sdr = detail.sdr
                                if (sdr != null) {
                                    Image(
                                        bitmap = sdr.asImageBitmap(),
                                        contentDescription = stringResource(R.string.detail_sdr),
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            // 转场层还在画同一张图时，这里跟着它的淡出一起淡入
                                            .graphicsLayer { alpha = if (hero.visible) 1f - hero.fade else 1f },
                                    )
                                } else {
                                    Placeholder(detail.error ?: stringResource(R.string.detail_loading))
                                }
                            }

                            else -> {
                                val hdr = detail.simulated?.hdr
                                when {
                                    hdr == null -> Placeholder(
                                        detail.previewError ?: stringResource(R.string.detail_loading),
                                    )
                                    // 挂载了增益图：走官方文档的路径（ImageView + HDR 色彩模式的窗口）
                                    realHdr != null -> AndroidView(
                                        modifier = Modifier.fillMaxSize(),
                                        factory = { ctx ->
                                            ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                                        },
                                        update = { view ->
                                            view.setImageBitmap(hdr)
                                            view.contentDescription = hdrLabel
                                        },
                                    )

                                    else -> Image(
                                        bitmap = hdr.asImageBitmap(),
                                        contentDescription = hdrLabel,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
                liveState?.let { state ->
                    LivePhotoLayer(state = state, modifier = Modifier.fillMaxSize())
                }
            }

            // —— 信息面板：可滚内容 + 固定在底部的操作栏 ——
            Column(
                Modifier
                    .align(if (portrait) Alignment.BottomStart else Alignment.TopEnd)
                    .size(sheetWidth, sheetHeight)
                    .graphicsLayer { alpha = hero.progress }
                    .clip(
                        if (portrait) {
                            RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                        } else {
                            RectangleShape
                        },
                    )
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(
                            if (portrait) {
                                Modifier
                            } else {
                                // 横屏：面板从窗口顶边开始，内容要避开状态栏和右侧的系统栏 / 挖孔。
                                Modifier.windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End),
                                )
                            },
                        )
                        .verticalScroll(rememberScrollState()),
                ) {
                    // 拖动条：提示下面这一块可以滚
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 10.dp)
                            .size(width = 36.dp, height = 4.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    if (subtitle != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                    if (current == 1) {
                        val simulated = detail.simulated
                        val source = when {
                            simulated == null -> ""
                            simulated.synthesized -> stringResource(R.string.detail_hdr_synthesized)
                            else -> stringResource(R.string.detail_hdr_existing)
                        }
                        val caption = when {
                            simulated == null -> detail.previewError.orEmpty()
                            realHdr != null -> stringResource(R.string.detail_hdr_real, source)
                            else -> stringResource(R.string.detail_hdr_tonemapped, source)
                        }
                        if (caption.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                caption,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    sheet()
                    Spacer(Modifier.height(24.dp))
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    content = actionBar,
                )
            }

            // —— 转场里的那张图：盖在预览区之上、浮动控件之下 ——
            HeroImage(hero = hero, image = heroImage, origin = root)

            // —— 预览区上方的浮动控件：返回、实况、SDR / HDR ——
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .size(previewWidth, previewHeight)
                    .graphicsLayer { alpha = hero.progress },
            ) {
                IconButton(
                    onClick = {
                        haptics.click()
                        hero.commitClose { currentOnClosed() }
                    },
                    // 打开 / 收回动画里按钮是透明的：这时点不到，也不该点得到。
                    enabled = hero.progress > 0.05f,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.action_back),
                        tint = Color.White,
                    )
                }
                if (liveState != null && hero.progress > 0.05f) {
                    LivePhotoChip(
                        state = liveState,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(8.dp),
                    )
                }
                if (hasHdr && hero.progress > 0.05f) {
                    HdrToggle(
                        selected = current,
                        onSelect = { index ->
                            haptics.click()
                            scope.launch { pagerState.animateScrollToPage(index) }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Placeholder(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}

/** 预览区底部的 SDR / HDR 切换。 */
@Composable
private fun HdrToggle(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = Color.Black.copy(alpha = 0.55f),
        contentColor = Color.White,
        shape = CircleShape,
        modifier = modifier,
    ) {
        Row(Modifier.padding(4.dp)) {
            listOf(R.string.detail_sdr, R.string.detail_hdr).forEachIndexed { index, labelRes ->
                val active = selected == index
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(if (active) Color.White.copy(alpha = 0.24f) else Color.Transparent)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) Color.White else Color.White.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}

/** 从 Compose 的 Context 找到所在的 Activity（拿它的 window 设色彩模式）。 */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
