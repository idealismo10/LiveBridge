package com.livebridge.hdr.ui.detail

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.widget.Toast
import android.widget.ImageView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.livebridge.core.AssetReport
import com.livebridge.core.CheckResult
import com.livebridge.core.Flavor
import com.livebridge.core.SkipReason
import com.livebridge.core.Target
import com.livebridge.hdr.DetailState
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.convert.ConvertManager
import com.livebridge.hdr.convert.ConvertTask
import com.livebridge.hdr.data.Direction
import com.livebridge.hdr.data.ForwardTarget
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.data.ImportStore
import com.livebridge.hdr.data.MediaImporter
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.ui.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * 详情页：预览（SDR / HDR）+ 一句话说明「这是什么、会转成什么」+ 转换按钮和结果。
 * 技术参数折叠在「详细信息」里。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DetailScreen(viewModel: MainViewModel, item: GalleryItem, onBack: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val detail by viewModel.detail.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val queue by ConvertManager.state.collectAsState()
    val history by viewModel.history.collectAsState()
    val task = queue.tasks.lastOrNull { it.item.file.absolutePath == item.key }
    val target = settings.targetFor(item.item)
    val outputs = history.firstOrNull { it.sourcePath == item.key && it.outputs.isNotEmpty() }?.outputs.orEmpty()
    val output = outputs.firstOrNull()

    LaunchedEffect(item.key, item.item.video?.absolutePath) { viewModel.openDetail(item) }

    val imported = remember(item.key) {
        item.key.startsWith(ImportStore.dir(context).absolutePath + File.separator)
    }
    val needsPairVideo = imported && item.item.video == null &&
        item.item.flavor.isVivo && item.item.flavor.hasMotion
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val jpg = item.item.file
                val dest = File(jpg.parentFile, jpg.nameWithoutExtension + ".mp4")
                val ok = dest.isFile || MediaImporter.importTo(context, uri, dest)
                if (ok) {
                    Toast.makeText(context, R.string.detail_picked_video, Toast.LENGTH_SHORT).show()
                    viewModel.rescan()
                } else {
                    Toast.makeText(context, R.string.detail_pick_video_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val close = {
        viewModel.closeDetail()
        onBack()
    }
    // 预测性返回：系统手势的进度驱动详情层缩小、淡出，看到下面的相册；
    // 松手取消时回弹，手势完成后才真正关闭。
    var gestureProgress by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    val currentClose by rememberUpdatedState(close)
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(backDispatcher) {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                if (!closing) gestureProgress = 0f
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (!closing) gestureProgress = backEvent.progress
            }

            override fun handleOnBackPressed() {
                if (!closing) closing = true else currentClose()
            }

            override fun handleOnBackCancelled() {
                if (!closing) gestureProgress = 0f
            }
        }
        backDispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }
    // 不支持预测性进度（或从工具栏返回）时，也播放一段收尾过渡再关闭。
    LaunchedEffect(closing) {
        if (closing) {
            delay(180)
            currentClose()
        }
    }
    val visualProgress by animateFloatAsState(
        targetValue = if (closing) 1f else gestureProgress,
        animationSpec = when {
            closing -> tween(durationMillis = 180)
            gestureProgress == 0f -> spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
            else -> tween(durationMillis = 0)
        },
        label = "DetailBackProgress",
    )

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = 1f - 0.06f * visualProgress
                scaleX = scale
                scaleY = scale
                alpha = 1f - 0.25f * visualProgress
            },
        color = MaterialTheme.colorScheme.background,
    ) {
        Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item.item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.click()
                            if (!closing) closing = true else currentClose()
                        },
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
        bottomBar = {
            DetailActionBar(
                target = target,
                task = task,
                onConvert = { viewModel.convert(listOf(item.item)) },
            )
        },
    ) { padding ->
        // 这里取到的是 Scaffold 扣掉顶栏和底栏之后真正可用的内容区域：
        // 预览高度按它自适应，宽屏时把内容列限制在 720dp 并水平居中。
        BoxWithConstraints(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            val previewHeight = previewHeightFor(maxHeight)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .fillMaxHeight()
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    DetailPreview(detail, previewHeight)

                    if (detail.loading) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LoadingIndicator(Modifier.size(24.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.detail_loading), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    detail.error?.let { error ->
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(20.dp),
                        )
                    }

                    detail.report?.let { report ->
                        SummaryCard(
                            report = report,
                            direction = settings.direction,
                            forwardTarget = settings.forwardTarget,
                            target = target,
                            task = task,
                            output = output,
                            outputs = outputs,
                            onOpen = viewModel::openOutput,
                            onShare = { outs -> viewModel.shareOutputs(outs, context) },
                        )
                        if (needsPairVideo) {
                            SectionCard(
                                stringResource(R.string.detail_missing_video_title),
                                R.drawable.ic_video,
                            ) {
                                Text(
                                    stringResource(R.string.detail_missing_video_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        haptics.click()
                                        pickVideo.launch(arrayOf("video/mp4"))
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.detail_pick_video))
                                }
                            }
                        }
                        if (target != null) {
                            CompatibilityCard(target)
                        }

                        var expanded by remember { mutableStateOf(false) }
                        TextButton(
                            onClick = {
                                haptics.click()
                                expanded = !expanded
                            },
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(if (expanded) R.string.detail_less else R.string.detail_more))
                        }
                        if (expanded) {
                            IdentifyCard(report)
                            VivoCard(report)
                            VideoCard(report)
                            SegmentCard(report)
                            ContainerCard(report)
                            WarningCard(report)
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
    }
}

// ---------- 预览 ----------

/** 预览区高度：默认取可用高度的 45%（200–520dp），窗口很矮时取 60% 免得挤掉内容。 */
internal fun previewHeightFor(availableHeight: Dp): Dp =
    if (availableHeight < 480.dp) {
        availableHeight * 0.6f
    } else {
        (availableHeight * 0.45f).coerceIn(200.dp, 520.dp)
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DetailPreview(detail: DetailState, previewHeight: Dp) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 2 })
    val current = pagerState.currentPage
    val sdr = detail.sdr
    val simulated = detail.simulated
    val realHdr = simulated?.hdrGainmap
    val hdrLabel = stringResource(R.string.detail_hdr)
    val liveState = rememberLivePhotoState(detail.item)
    LaunchedEffect(current) { liveState?.stop() }
    val livePlaying = liveState?.playing == true

    // 真实 HDR 只在窗口是 HDR 色彩模式时生效：硬件加速的 Canvas 才会自动套用增益图。
    // 离开详情页（或这张照片没有可挂的增益图）就恢复默认，免得相册页白白占用 HDR 资源。
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, realHdr, livePlaying) {
        activity?.window?.colorMode =
            if (realHdr != null && !livePlaying) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        onDispose { activity?.window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT }
    }

    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(previewHeight)
                .background(Color.Black),
        ) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (liveState != null) {
                                Modifier.livePhotoLongPress(
                                    enabled = true,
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
                            if (sdr != null) {
                                Image(
                                    bitmap = sdr.asImageBitmap(),
                                    contentDescription = stringResource(R.string.detail_sdr),
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Placeholder(stringResource(R.string.detail_loading))
                            }
                        }

                        else -> {
                            val hdr = simulated?.hdr
                            when {
                                hdr == null -> Placeholder(detail.previewError ?: stringResource(R.string.detail_loading))
                                // 挂载了增益图：走官方文档的路径（ImageView + HDR 色彩模式的窗口）
                                realHdr != null -> AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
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
        SingleChoiceSegmentedButtonRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            listOf(R.string.detail_sdr, R.string.detail_hdr).forEachIndexed { index, labelRes ->
                SegmentedButton(
                    selected = current == index,
                    onClick = {
                        haptics.click()
                        scope.launch { pagerState.animateScrollToPage(index) }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    icon = {},
                    label = {
                        Text(
                            stringResource(labelRes),
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                        )
                    },
                )
            }
        }
        if (current == 1) {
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
                Text(
                    caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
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

// ---------- 摘要：这是什么、会转成什么、结果 ----------

@Composable
private fun SummaryCard(
    report: AssetReport,
    direction: Direction,
    forwardTarget: ForwardTarget,
    target: Target?,
    task: ConvertTask?,
    output: OutputRef?,
    outputs: List<OutputRef>,
    onOpen: (OutputRef) -> Unit,
    onShare: (List<OutputRef>) -> Unit,
) {
    val haptics = rememberHaptics()
    SectionCard(stringResource(R.string.detail_section_summary), R.drawable.ic_convert) {
        InfoRow(stringResource(R.string.detail_what), report.flavor.label)
        InfoRow(stringResource(R.string.detail_direction), direction.label)
        if (target != null) {
            InfoRow(stringResource(R.string.detail_will_be), target.label)
        } else {
            InfoRow(stringResource(R.string.detail_cannot), whyNot(report, direction, forwardTarget))
        }
        if (task != null) {
            Spacer(Modifier.height(8.dp))
            when {
                task.cancelled -> Text(stringResource(R.string.detail_cancelled), style = MaterialTheme.typography.bodyMedium)
                task.running && task.stage == null ->
                    Text(stringResource(R.string.detail_queued), style = MaterialTheme.typography.bodyMedium)

                task.running -> Text(
                    stringResource(R.string.detail_stage, task.stage?.label.orEmpty(), (task.progress * 100).toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                )

                task.succeeded -> {
                    val path = output?.path ?: task.result?.outputs?.firstOrNull()?.absolutePath.orEmpty()
                    Text(
                        stringResource(R.string.detail_saved, path.removePrefix("/storage/emulated/0/")),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val checks = task.result?.checks.orEmpty()
                    if (checks.isNotEmpty()) {
                        Text(
                            stringResource(R.string.detail_checks_passed, checks.count { it.passed }, checks.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (output != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    haptics.click()
                                    onOpen(output)
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.detail_open))
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics.confirm()
                                    onShare(outputs.ifEmpty { listOf(output) })
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_share))
                            }
                        }
                    }
                }

                else -> Text(
                    stringResource(R.string.detail_failed, task.error ?: task.result?.message.orEmpty()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** 转换前的兼容提示：让用户知道对方设备/软件大概能看到什么。 */
@Composable
private fun CompatibilityCard(target: Target) {
    SectionCard(stringResource(R.string.detail_compat_title), R.drawable.ic_info) {
        Text(
            stringResource(compatHint(target)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun compatHint(target: Target): Int = when (target) {
    Target.MOTION_PHOTO -> R.string.detail_compat_motion
    Target.ULTRA_HDR -> R.string.detail_compat_ultra_hdr
    Target.ULTRA_HDR_MOTION -> R.string.detail_compat_ultra_hdr_motion
    Target.VIVO_PAIR -> R.string.detail_compat_vivo_pair
    Target.VIVO_PAIR_ULTRA_HDR -> R.string.detail_compat_vivo_pair_ultra_hdr
}

/** 当前方向下不能转的原因（给人看的，不是内部状态名）。 */
@Composable
private fun whyNot(report: AssetReport, direction: Direction, forwardTarget: ForwardTarget): String {
    val skip = report.skip
    if (skip != null && skip != SkipReason.ALREADY_STANDARD) return skip.text
    val flavor = report.flavor
    return when {
        direction == Direction.VIVO_TO_STANDARD && flavor.isStandard && flavor.hasMotion ->
            stringResource(R.string.detail_why_already_standard_live)

        direction == Direction.VIVO_TO_STANDARD && flavor.isStandard ->
            stringResource(R.string.detail_why_already_standard)

        direction == Direction.VIVO_TO_STANDARD && forwardTarget != ForwardTarget.AUTO && flavor.isVivo ->
            stringResource(R.string.detail_why_target_not_applicable)

        direction == Direction.VIVO_TO_STANDARD && flavor.isVivo && flavor.hasMotion && report.video == null ->
            stringResource(R.string.detail_why_no_video)

        direction == Direction.VIVO_TO_STANDARD && flavor.isVivo ->
            stringResource(R.string.detail_why_no_hdr)

        direction == Direction.STANDARD_TO_VIVO && flavor.isVivo ->
            stringResource(R.string.detail_why_already_vivo)

        direction == Direction.STANDARD_TO_VIVO && flavor == Flavor.ULTRA_HDR ->
            stringResource(R.string.detail_why_hdr_one_way)

        direction == Direction.STANDARD_TO_VIVO && flavor.isStandard ->
            stringResource(R.string.detail_why_no_video)

        else -> stringResource(R.string.detail_why_plain)
    }
}

@Composable
private fun DetailActionBar(target: Target?, task: ConvertTask?, onConvert: () -> Unit) {
    val haptics = rememberHaptics()
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            val busy = task?.running == true
            val label = when {
                busy -> R.string.detail_converting
                task?.succeeded == true -> R.string.detail_convert_again
                task?.failed == true -> R.string.detail_retry
                else -> R.string.detail_convert
            }
            Button(
                onClick = {
                    haptics.confirm()
                    onConvert()
                },
                enabled = target != null && !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(label), textAlign = TextAlign.Center)
            }
            if (busy) {
                LinearProgressIndicator(
                    progress = { task.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        }
    }
}

// ---------- 信息卡片（折叠在「详细信息」里） ----------

@Composable
private fun SectionCard(
    title: String,
    iconRes: Int,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.5f),
        )
    }
}

@Composable
private fun IdentifyCard(report: AssetReport) {
    val context = LocalContext.current
    SectionCard(stringResource(R.string.detail_section_identify), R.drawable.ic_info) {
        InfoRow(stringResource(R.string.field_flavor), report.flavor.label)
        InfoRow(stringResource(R.string.field_size), android.text.format.Formatter.formatShortFileSize(context, report.fileSize))
        InfoRow(stringResource(R.string.field_dimension), "${report.image.width} × ${report.image.height}")
        InfoRow(
            stringResource(R.string.field_bit_depth),
            stringResource(R.string.field_bit_depth_value, report.image.bitDepth, report.image.components),
        )
        InfoRow(stringResource(R.string.field_orientation), report.image.exifOrientation.toString())
        InfoRow(stringResource(R.string.field_icc), report.image.iccName ?: stringResource(R.string.value_none))
        val skip = report.skip
        if (skip != null) {
            InfoRow(stringResource(R.string.field_skip), skip.text)
        }
    }
}

@Composable
private fun VivoCard(report: AssetReport) {
    val vivo = report.vivo ?: return
    SectionCard(stringResource(R.string.detail_section_vivo), R.drawable.ic_motion) {
        InfoRow(stringResource(R.string.field_max_gain), vivo.maxGain?.toString() ?: stringResource(R.string.value_none))
        InfoRow(stringResource(R.string.field_live_id), vivo.livePhotoId ?: stringResource(R.string.value_none))
        InfoRow(
            stringResource(R.string.field_mask_bytes),
            vivo.maskBytes?.toString() ?: stringResource(R.string.value_none),
        )
        InfoRow(stringResource(R.string.field_tail_bytes), vivo.tailBytes.toString())
        if (vivo.version != null) InfoRow(stringResource(R.string.field_version), vivo.version.toString())
    }
}

@Composable
private fun VideoCard(report: AssetReport) {
    val video = report.videoInfo ?: return
    val context = LocalContext.current
    SectionCard(stringResource(R.string.detail_section_video), R.drawable.ic_video) {
        InfoRow(stringResource(R.string.field_codec), video.codec)
        InfoRow(stringResource(R.string.field_duration), formatDuration(video.durationMs))
        InfoRow(stringResource(R.string.field_dimension), "${video.width} × ${video.height}")
        InfoRow(stringResource(R.string.field_size), android.text.format.Formatter.formatShortFileSize(context, video.sizeBytes))
        InfoRow(
            stringResource(R.string.field_audio),
            stringResource(if (video.hasAudio) R.string.value_yes else R.string.value_no),
        )
        InfoRow(
            stringResource(R.string.field_full_range),
            video.fullRange?.let { if (it) stringResource(R.string.value_yes) else stringResource(R.string.value_no) }
                ?: stringResource(R.string.value_unknown),
        )
    }
}

@Composable
private fun SegmentCard(report: AssetReport) {
    val haptics = rememberHaptics()
    var expanded by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.detail_section_segments), R.drawable.ic_table) {
        TextButton(
            onClick = {
                haptics.click()
                expanded = !expanded
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                stringResource(
                    if (expanded) R.string.detail_collapse else R.string.detail_expand,
                    report.segments.size,
                ),
            )
        }
        if (expanded) {
            report.segments.forEach { segment ->
                InfoRow(
                    segment.name,
                    "0x${segment.marker.toString(16)} · +${segment.offset} · ${segment.length}B",
                )
            }
        }
    }
}

@Composable
private fun ContainerCard(report: AssetReport) {
    val container = report.xmp?.container.orEmpty()
    SectionCard(stringResource(R.string.detail_section_container), R.drawable.ic_link) {
        if (container.isEmpty()) {
            Text(
                stringResource(R.string.value_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            container.forEach { item ->
                InfoRow(item.semantic.ifEmpty { item.mime }, "${item.length}B · pad ${item.padding}B")
            }
        }
    }
}

@Composable
private fun WarningCard(report: AssetReport) {
    if (report.warnings.isEmpty()) return
    SectionCard(stringResource(R.string.detail_section_warnings), R.drawable.ic_warning) {
        report.warnings.forEach { warning ->
            Text(
                "· $warning",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

private fun formatDuration(ms: Long): String =
    if (ms <= 0) "-" else String.format(Locale.US, "%.2f s", ms / 1000.0)

/** 从 Compose 的 Context 找到所在的 Activity（拿它的 window 设色彩模式）。 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
