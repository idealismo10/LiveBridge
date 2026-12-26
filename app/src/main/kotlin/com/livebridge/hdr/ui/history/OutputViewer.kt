package com.livebridge.hdr.ui.history

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.livebridge.core.CheckResult
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.ui.components.ConfirmDialog
import com.livebridge.hdr.ui.components.OneLineText
import com.livebridge.hdr.ui.components.SectionCard
import com.livebridge.hdr.ui.detail.PhotoViewer
import com.livebridge.hdr.ui.motion.HeroController
import com.livebridge.hdr.ui.rememberHaptics

/**
 * 记录里的输出查看器：和相册详情共用 [PhotoViewer]（同一套预览区、一镜到底、返回手势），
 * 区别只在下面放的是这次转换的校验结果和输出文件，底部是分享 / 删除。
 */
@Composable
fun OutputViewerScreen(
    viewModel: MainViewModel,
    entry: HistoryEntry,
    hero: HeroController,
    onClosed: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val detail by viewModel.detail.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    val primary = remember(entry.outputs) {
        entry.outputs.firstOrNull { it.mime.startsWith("image/") } ?: entry.outputs.firstOrNull()
    }
    val thumbnail = rememberOutputThumbnail(primary)
    val passed = entry.checks.count { it.passed }

    // 加载由这条记录驱动：旋转或进程重建后也能自己把预览加载回来（重复调用是幂等的）。
    LaunchedEffect(entry.id) { viewModel.openOutputDetail(entry.outputs) }

    PhotoViewer(
        hero = hero,
        detail = detail,
        liveItem = detail.item,
        thumbnail = thumbnail,
        title = entry.sourceName,
        subtitle = stringResource(R.string.history_summary, entry.flavor.label, entry.target.label),
        onClosed = onClosed,
        onDisposed = { viewModel.closeDetail() },
        sheet = {
            Column(
                Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                detail.error?.let { error ->
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                SectionCard(
                    stringResource(R.string.history_checks, passed, entry.checks.size),
                    R.drawable.ic_check,
                ) {
                    if (entry.checks.isEmpty()) {
                        Text(
                            stringResource(R.string.value_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        entry.checks.forEach { check -> CheckRow(check) }
                    }
                }
                SectionCard(stringResource(R.string.history_output_files_title), R.drawable.ic_folder) {
                    if (entry.outputs.isEmpty()) {
                        Text(
                            stringResource(R.string.value_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        entry.outputs.forEach { output ->
                            OutputRow(output) {
                                haptics.click()
                                viewModel.openOutput(output)
                            }
                        }
                    }
                }
            }
        },
        actionBar = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        haptics.reject()
                        confirmDelete = true
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                ) {
                    Text(stringResource(R.string.history_delete))
                }
                Button(
                    onClick = {
                        haptics.confirm()
                        viewModel.shareOutputs(entry.outputs, context)
                    },
                    enabled = entry.outputs.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                ) {
                    Text(stringResource(R.string.action_share))
                }
            }
        },
    )

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.history_delete_title),
            text = stringResource(
                R.string.history_delete_desc,
                entry.outputs.joinToString("\n") { it.name },
            ),
            confirmLabel = stringResource(R.string.history_delete_confirm),
            destructive = true,
            onConfirm = {
                confirmDelete = false
                viewModel.deleteHistory(entry) { ok ->
                    if (!ok) {
                        Toast.makeText(context, R.string.history_delete_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                hero.commitClose { onClosed() }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun CheckRow(check: CheckResult) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painterResource(if (check.passed) R.drawable.ic_check_circle else R.drawable.ic_error),
            contentDescription = null,
            tint = if (check.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(check.kind.label, style = MaterialTheme.typography.bodyMedium)
            if (check.detail.isNotBlank()) {
                Text(
                    check.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(if (check.passed) R.string.check_ok else R.string.check_no),
            style = MaterialTheme.typography.labelMedium,
            color = if (check.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun OutputRow(output: OutputRef, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(
                if (output.mime.startsWith("video/")) R.drawable.ic_video else R.drawable.ic_photo,
            ),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        OneLineText(output.name, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            Formatter.formatShortFileSize(context, output.sizeBytes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
