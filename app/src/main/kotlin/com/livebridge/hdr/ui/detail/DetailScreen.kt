package com.livebridge.hdr.ui.detail

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.livebridge.core.AssetReport
import com.livebridge.core.Flavor
import com.livebridge.core.SkipReason
import com.livebridge.core.Target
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
import com.livebridge.hdr.ui.components.KeyValueRow
import com.livebridge.hdr.ui.components.LoadingBlock
import com.livebridge.hdr.ui.components.SectionCard
import com.livebridge.hdr.ui.components.rememberThumbnail
import com.livebridge.hdr.ui.motion.HeroController
import com.livebridge.hdr.ui.rememberHaptics
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * 相册详情：预览（SDR / HDR、实况）+ 一张「会转成什么」的转换卡片 + 转换按钮和结果。
 * 技术参数折叠在「详细信息」里。
 */
@Composable
fun DetailScreen(
    viewModel: MainViewModel,
    item: GalleryItem,
    hero: HeroController,
    onClosed: () -> Unit,
) {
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

    val thumbnail = rememberThumbnail(item.key, item.uri, item.item.file, 256)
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

    val report = detail.report
    val subtitle = remember(report) {
        if (report == null) return@remember null
        val size = Formatter.formatShortFileSize(context, report.fileSize)
        val dimension = if (report.image.width > 0 && report.image.height > 0) {
            "${report.image.width} × ${report.image.height}"
        } else {
            null
        }
        listOfNotNull(report.flavor.label, dimension, size).joinToString(" · ")
    }

    PhotoViewer(
        hero = hero,
        detail = detail,
        liveItem = detail.item ?: item,
        thumbnail = thumbnail,
        title = item.item.name,
        subtitle = subtitle,
        onClosed = onClosed,
        onDisposed = { viewModel.closeDetail() },
        sheet = {
            Column(
                Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (report != null) {
                    ConversionCard(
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
                        MissingVideoCard(
                            onPick = {
                                haptics.click()
                                pickVideo.launch(arrayOf("video/mp4"))
                            },
                        )
                    }
                    DetailsSection(report)
                } else if (detail.loading) {
                    LoadingBlock(stringResource(R.string.detail_loading))
                }
                detail.error?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        actionBar = {
            DetailActionBar(
                target = target,
                task = task,
                onConvert = { viewModel.convert(listOf(item.item)) },
            )
        },
    )
}

// ---------- 转换卡片：这是什么、会转成什么、结果 ----------

@Composable
private fun ConversionCard(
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
    SectionCard(stringResource(R.string.detail_conversion_title), R.drawable.ic_convert) {
        Text(
            direction.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        if (target != null) {
            RecipeRow(source = report.flavor.label, target = target.label)
            Spacer(Modifier.height(10.dp))
            // 转换前的兼容提示：让用户知道对方设备/软件大概能看到什么
            Text(
                stringResource(compatHint(target)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            StatusLine(R.drawable.ic_info, whyNot(report, direction, forwardTarget))
        }
        if (task != null) {
            Spacer(Modifier.height(12.dp))
            when {
                task.cancelled -> StatusLine(R.drawable.ic_info, stringResource(R.string.detail_cancelled))
                task.running && task.stage == null ->
                    StatusLine(R.drawable.ic_tasks, stringResource(R.string.detail_queued))

                task.running -> StatusLine(
                    R.drawable.ic_convert,
                    stringResource(R.string.detail_stage, task.stage?.label.orEmpty(), (task.progress * 100).toInt()),
                )

                task.succeeded -> {
                    val path = output?.path ?: task.result?.outputs?.firstOrNull()?.absolutePath.orEmpty()
                    StatusLine(
                        R.drawable.ic_check_circle,
                        stringResource(R.string.detail_saved, path.removePrefix("/storage/emulated/0/")),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    val checks = task.result?.checks.orEmpty()
                    if (checks.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.detail_checks_passed, checks.count { it.passed }, checks.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (output != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    haptics.click()
                                    onOpen(output)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.detail_open))
                            }
                            Button(
                                onClick = {
                                    haptics.confirm()
                                    onShare(outputs.ifEmpty { listOf(output) })
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_share))
                            }
                        }
                    }
                }

                else -> StatusLine(
                    R.drawable.ic_error,
                    stringResource(R.string.detail_failed, task.error ?: task.result?.message.orEmpty()),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** 「源格式 → 目标格式」：一眼看出这次转换会得到什么。 */
@Composable
private fun RecipeRow(source: String, target: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RecipePill(
            text = source,
            container = MaterialTheme.colorScheme.surfaceContainerHighest,
            content = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painterResource(R.drawable.ic_arrow_forward),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        RecipePill(
            text = target,
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RecipePill(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.large, modifier = modifier) {
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatusLine(iconRes: Int, text: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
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
private fun MissingVideoCard(onPick: () -> Unit) {
    SectionCard(stringResource(R.string.detail_missing_video_title), R.drawable.ic_video) {
        Text(
            stringResource(R.string.detail_missing_video_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onPick, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.detail_pick_video))
        }
    }
}

// ---------- 底部操作栏 ----------

@Composable
private fun DetailActionBar(target: Target?, task: ConvertTask?, onConvert: () -> Unit) {
    val haptics = rememberHaptics()
    val busy = task != null && task.running
    if (target == null && !busy) {
        // 不能转：直接说原因，不放一个点不动的按钮
        Text(
            stringResource(R.string.detail_not_convertible),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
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
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
    ) {
        Text(stringResource(label), textAlign = TextAlign.Center)
    }
    if (busy && task != null) {
        LinearProgressIndicator(
            progress = { task.progress },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

// ---------- 详细信息（默认折叠） ----------

@Composable
private fun DetailsSection(report: AssetReport) {
    val haptics = rememberHaptics()
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .clickable {
                    haptics.click()
                    expanded = !expanded
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (expanded) R.string.detail_less else R.string.detail_more),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(if (expanded) 180f else 0f),
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                IdentifyCard(report)
                VivoCard(report)
                VideoCard(report)
                SegmentCard(report)
                ContainerCard(report)
                WarningCard(report)
            }
        }
    }
}

@Composable
private fun IdentifyCard(report: AssetReport) {
    val context = LocalContext.current
    SectionCard(stringResource(R.string.detail_section_identify), R.drawable.ic_info) {
        KeyValueRow(stringResource(R.string.field_flavor), report.flavor.label)
        KeyValueRow(
            stringResource(R.string.field_size),
            Formatter.formatShortFileSize(context, report.fileSize),
        )
        KeyValueRow(stringResource(R.string.field_dimension), "${report.image.width} × ${report.image.height}")
        KeyValueRow(
            stringResource(R.string.field_bit_depth),
            stringResource(R.string.field_bit_depth_value, report.image.bitDepth, report.image.components),
        )
        KeyValueRow(stringResource(R.string.field_orientation), report.image.exifOrientation.toString())
        KeyValueRow(stringResource(R.string.field_icc), report.image.iccName ?: stringResource(R.string.value_none))
        val skip = report.skip
        if (skip != null) {
            KeyValueRow(stringResource(R.string.field_skip), skip.text)
        }
    }
}

@Composable
private fun VivoCard(report: AssetReport) {
    val vivo = report.vivo ?: return
    SectionCard(stringResource(R.string.detail_section_vivo), R.drawable.ic_motion) {
        KeyValueRow(stringResource(R.string.field_max_gain), vivo.maxGain?.toString() ?: stringResource(R.string.value_none))
        KeyValueRow(stringResource(R.string.field_live_id), vivo.livePhotoId ?: stringResource(R.string.value_none))
        KeyValueRow(
            stringResource(R.string.field_mask_bytes),
            vivo.maskBytes?.toString() ?: stringResource(R.string.value_none),
        )
        KeyValueRow(stringResource(R.string.field_tail_bytes), vivo.tailBytes.toString())
        if (vivo.version != null) KeyValueRow(stringResource(R.string.field_version), vivo.version.toString())
    }
}

@Composable
private fun VideoCard(report: AssetReport) {
    val video = report.videoInfo ?: return
    val context = LocalContext.current
    SectionCard(stringResource(R.string.detail_section_video), R.drawable.ic_video) {
        KeyValueRow(stringResource(R.string.field_codec), video.codec)
        KeyValueRow(stringResource(R.string.field_duration), formatDuration(video.durationMs))
        KeyValueRow(stringResource(R.string.field_dimension), "${video.width} × ${video.height}")
        KeyValueRow(
            stringResource(R.string.field_size),
            Formatter.formatShortFileSize(context, video.sizeBytes),
        )
        KeyValueRow(
            stringResource(R.string.field_audio),
            stringResource(if (video.hasAudio) R.string.value_yes else R.string.value_no),
        )
        KeyValueRow(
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
                KeyValueRow(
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
                KeyValueRow(item.semantic.ifEmpty { item.mime }, "${item.length}B · pad ${item.padding}B")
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
