package com.livebridge.hdr.ui.detail

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.livebridge.core.AssetReport
import com.livebridge.core.CheckResult
import com.livebridge.core.Target
import com.livebridge.core.Flavor
import com.livebridge.hdr.DetailState
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.GalleryItem
import kotlinx.coroutines.launch
import java.util.Locale

/** 详情页：预览 + 解析信息 + 按形态给出的操作 + 四关校验结果。 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DetailScreen(viewModel: MainViewModel, item: GalleryItem, onBack: () -> Unit) {
    val detail by viewModel.detail.collectAsState()

    LaunchedEffect(item.key) { viewModel.openDetail(item) }
    val close = {
        viewModel.closeDetail()
        onBack()
    }
    BackHandler(onBack = close)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.detail_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
        bottomBar = { DetailActionBar(detail = detail, onConvert = viewModel::convertDetail) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            DetailPreview(detail)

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
                IdentifyCard(report)
                VivoCard(report)
                VideoCard(report)
                SegmentCard(report)
                ContainerCard(report)
                WarningCard(report)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    val result = detail.result
    if (result != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDetailResult,
            title = {
                Text(
                    stringResource(
                        if (result.ok) R.string.result_success else R.string.result_failure,
                    ),
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(result.message, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    result.checks.forEach { CheckRow(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissDetailResult) {
                    Text(stringResource(R.string.result_close))
                }
            },
        )
    }
}

// ---------- 预览 ----------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailPreview(detail: DetailState) {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 2 })
    val current = pagerState.currentPage
    val sdr = detail.sdr
    val simulated = detail.simulated
    val realHdr = simulated?.hdrGainmap
    val hdrLabel = stringResource(R.string.detail_hdr)

    // 真实 HDR 只在窗口是 HDR 色彩模式时生效：硬件加速的 Canvas 才会自动套用增益图。
    // 离开详情页（或这张照片没有可挂的增益图）就恢复默认，免得相册页白白占用 HDR 资源。
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, realHdr) {
        activity?.window?.colorMode =
            if (realHdr != null) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        onDispose { activity?.window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT }
    }

    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(320.dp)
                .background(Color.Black),
        ) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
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
        SingleChoiceSegmentedButtonRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            listOf(R.string.detail_sdr, R.string.detail_hdr).forEachIndexed { index, labelRes ->
                SegmentedButton(
                    selected = current == index,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                    icon = {},
                    label = { Text(stringResource(labelRes), maxLines = 1) },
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

// ---------- 信息卡片 ----------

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
    var expanded by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.detail_section_segments), R.drawable.ic_table) {
        TextButton(onClick = { expanded = !expanded }) {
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

@Composable
private fun CheckRow(check: CheckResult) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (check.passed) R.drawable.ic_check_circle else R.drawable.ic_error),
            contentDescription = null,
            tint = if (check.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                stringResource(
                    if (check.passed) R.string.check_passed_kind else R.string.check_failed_kind,
                    check.kind.label,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(check.detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------- 底部操作 ----------

@Composable
private fun DetailActionBar(detail: DetailState, onConvert: (Target) -> Unit) {
    val report = detail.report ?: return
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            // 实况可来回转：vivo 双文件 → 标准单文件；标准单文件 → vivo 双文件。
            // HDR 只单向（vivo → Ultra HDR），因为 vivo 私有格式没有可逆的高光数据。
            val targets = buildList {
                if (report.flavor.isVivo) {
                    if (report.flavor.hasMotion) add(Target.MOTION_PHOTO)
                    if (report.flavor.hasHdr) add(Target.ULTRA_HDR)
                    if (report.flavor.hasMotion && report.flavor.hasHdr) add(Target.ULTRA_HDR_MOTION)
                } else {
                    if (report.flavor == Flavor.MOTION_PHOTO || report.flavor == Flavor.ULTRA_HDR_MOTION) add(Target.VIVO_PAIR)
                }
            }
            if (targets.isEmpty()) {
                Text(
                    stringResource(R.string.detail_no_action),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                targets.forEach { target ->
                    Button(
                        onClick = { onConvert(target) },
                        enabled = !detail.converting,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            target.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            if (detail.converting) {
                LinearProgressIndicator(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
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
