package com.livebridge.hdr.ui.history

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.OutputRef
import com.livebridge.hdr.platform.ThumbnailLoader
import com.livebridge.hdr.ui.detail.DetailPreview
import com.livebridge.hdr.ui.detail.previewHeightFor
import com.livebridge.hdr.ui.rememberHaptics
import java.io.File
import java.text.DateFormat
import java.util.Date

/** 一次转换的全部记录（记录页里显示成一个「文件夹」）。 */
private data class HistorySession(
    val id: String,
    val entries: List<HistoryEntry>,
    val timeMs: Long,
    val outputs: List<OutputRef>,
) {
    val passedChecks: Int get() = entries.sumOf { e -> e.checks.count { it.passed } }
    val totalChecks: Int get() = entries.sumOf { it.checks.size }
    val allChecksPassed: Boolean get() = entries.all { e -> e.checks.isNotEmpty() && e.checks.all { it.passed } }
}

private fun groupSessions(entries: List<HistoryEntry>): List<HistorySession> {
    val grouped = LinkedHashMap<String, MutableList<HistoryEntry>>()
    for (entry in entries) {
        val key = entry.sessionId.ifEmpty { entry.id }
        grouped.getOrPut(key) { ArrayList() }.add(entry)
    }
    return grouped.map { (id, list) ->
        val sorted = list.sortedByDescending { it.timeMs }
        HistorySession(
            id = id,
            entries = sorted,
            timeMs = sorted.maxOf { it.timeMs },
            outputs = sorted.flatMap { it.outputs },
        )
    }.sortedByDescending { it.timeMs }
}

/** 记录页：按「每次转换」分文件夹，可回看输出、多选转发、确认后删除。 */
@Composable
fun HistoryScreen(viewModel: MainViewModel) {
    val entries by viewModel.history.collectAsState()
    val sessions = remember(entries) { groupSessions(entries) }
    var openSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val opened = sessions.firstOrNull { it.id == openSessionId }

    if (opened != null) {
        BackHandler { openSessionId = null }
        HistorySessionScreen(
            viewModel = viewModel,
            session = opened,
            onBack = { openSessionId = null },
        )
        return
    }

    HistorySessionsScreen(
        sessions = sessions,
        onOpen = { openSessionId = it.id },
    )
}

@Composable
private fun HistorySessionsScreen(
    sessions: List<HistorySession>,
    onOpen: (HistorySession) -> Unit,
) {
    val haptics = rememberHaptics()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Text(
            stringResource(R.string.history_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
        )

        if (sessions.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painterResource(R.drawable.ic_history),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.history_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = navBottom + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(sessions, key = { it.id }) { session ->
                    SessionCard(
                        session = session,
                        onClick = {
                            haptics.click()
                            onOpen(session)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionCard(session: HistorySession, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Box {
                SessionPreview(
                    outputs = session.outputs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp)),
                )
                Surface(
                    color = Color.Black.copy(alpha = 0.6f),
                    contentColor = Color.White,
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_folder),
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            stringResource(R.string.history_folder_count, session.entries.size),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_folder),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(session.timeMs)),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.history_session_summary, session.entries.size, session.outputs.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(
                        if (session.allChecksPassed) R.drawable.ic_check_circle else R.drawable.ic_warning,
                    ),
                    contentDescription = null,
                    tint = if (session.allChecksPassed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(R.string.history_checks, session.passedChecks, session.totalChecks),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 文件夹封面预览：最多 4 张输出缩略图拼成 2×2（优先选图片输出）。 */
@Composable
private fun SessionPreview(outputs: List<OutputRef>, modifier: Modifier = Modifier) {
    val preview = remember(outputs) {
        val images = outputs.filter { it.mime.startsWith("image/") }
        // 双文件转换的 JPG + MP4 只预览图片，视频图标没有信息量；只有纯视频输出时才退回视频。
        (if (images.isNotEmpty()) images else outputs).distinctBy { it.uri }.take(4)
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        when {
            preview.isEmpty() -> Icon(
                painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(36.dp),
            )

            preview.size == 1 -> OutputThumb(
                output = preview[0],
                modifier = Modifier.fillMaxSize(),
            )

            else -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    OutputThumb(preview[0], Modifier.weight(1f).fillMaxHeight())
                    OutputThumb(preview[1], Modifier.weight(1f).fillMaxHeight())
                }
                if (preview.size > 2) {
                    Row(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        OutputThumb(preview[2], Modifier.weight(1f).fillMaxHeight())
                        if (preview.size > 3) {
                            OutputThumb(preview[3], Modifier.weight(1f).fillMaxHeight())
                        } else {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutputThumb(output: OutputRef, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(output.uri) { mutableStateOf<Bitmap?>(null) }
    val isVideo = output.mime.startsWith("video/")
    LaunchedEffect(output.uri) {
        if (isVideo) return@LaunchedEffect
        val uri = runCatching { Uri.parse(output.uri) }.getOrNull()
        val file = output.path.takeIf { it.isNotEmpty() }?.let(::File)
        bitmap = runCatching {
            ThumbnailLoader.load(context, uri, null, 256)
                ?: file?.takeIf { it.isFile }?.let { ThumbnailLoader.load(context, null, it, 256) }
        }.getOrNull()
    }
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = output.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painterResource(if (isVideo) R.drawable.ic_video else R.drawable.ic_photo),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
private fun HistorySessionScreen(
    viewModel: MainViewModel,
    session: HistorySession,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var selecting by remember(session.id) { mutableStateOf(false) }
    var selected by remember(session.id) { mutableStateOf(emptySet<String>()) }
    var previewing by remember { mutableStateOf<HistoryEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<HistoryEntry?>(null) }

    val previewEntry = previewing
    if (previewEntry != null) {
        BackHandler {
            viewModel.closeDetail()
            previewing = null
        }
        HistoryOutputPreview(
            viewModel = viewModel,
            entry = previewEntry,
            onBack = {
                viewModel.closeDetail()
                previewing = null
            },
            onDelete = {
                viewModel.closeDetail()
                previewing = null
                pendingDelete = previewEntry
            },
        )
        return
    }

    val selectedEntries = session.entries.filter { it.id in selected }
    val selectedOutputs = selectedEntries.flatMap { it.outputs }.distinctBy { it.uri }

    val closeSelection = {
        selecting = false
        selected = emptySet()
    }

    Scaffold(
        bottomBar = {
            if (selecting) {
                HistorySelectionBar(
                    selectedCount = selectedEntries.size,
                    outputCount = selectedOutputs.size,
                    onSelectAll = {
                        haptics.click()
                        selected = session.entries.mapTo(HashSet()) { it.id }
                    },
                    onCancel = {
                        haptics.click()
                        closeSelection()
                    },
                    onShare = {
                        haptics.confirm()
                        viewModel.shareOutputs(selectedOutputs, context)
                        closeSelection()
                    },
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(padding),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        haptics.click()
                        if (selecting) closeSelection() else onBack()
                    },
                ) {
                    Icon(
                        painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.action_back),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(Date(session.timeMs)),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.history_session_summary, session.entries.size, session.outputs.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (!selecting) {
                    TextButton(
                        onClick = {
                            haptics.click()
                            selecting = true
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.history_select))
                    }
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 140.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(session.entries, key = { it.id }) { entry ->
                    HistoryEntryCell(
                        entry = entry,
                        selecting = selecting,
                        selected = entry.id in selected,
                        onClick = {
                            if (selecting) {
                                haptics.click()
                                selected = if (entry.id in selected) selected - entry.id else selected + entry.id
                            } else {
                                haptics.click()
                                previewing = entry
                                viewModel.openOutputDetail(entry.outputs)
                            }
                        },
                        onLongClick = {
                            haptics.longPress()
                            selecting = true
                            selected = selected + entry.id
                        },
                    )
                }
            }
        }
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.history_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.history_delete_desc,
                        entry.outputs.joinToString("\n") { it.name },
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.reject()
                        pendingDelete = null
                        viewModel.deleteHistory(entry) { ok ->
                            if (!ok) {
                                Toast.makeText(context, R.string.history_delete_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.history_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        haptics.click()
                        pendingDelete = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryEntryCell(
    entry: HistoryEntry,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val primaryOutput = remember(entry.outputs) {
        entry.outputs.firstOrNull { it.mime.startsWith("image/") } ?: entry.outputs.firstOrNull()
    }
    val passed = entry.checks.count { it.passed }
    val allPassed = entry.checks.isNotEmpty() && passed == entry.checks.size
    val selectionText = if (selected) {
        stringResource(R.string.gallery_selected_state)
    } else {
        stringResource(R.string.gallery_unselected_state)
    }
    val clickLabel = if (selecting) {
        stringResource(R.string.gallery_click_select)
    } else {
        stringResource(R.string.history_open)
    }
    val longClickLabel = stringResource(R.string.gallery_long_click_label)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .semantics {
                this.selected = selected
                this.stateDescription = selectionText
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = clickLabel,
                onLongClickLabel = longClickLabel,
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        ) {
            if (primaryOutput != null) {
                OutputThumb(output = primaryOutput, modifier = Modifier.fillMaxSize())
            }
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp),
            ) {
                Text(
                    entry.target.label,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (selected) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                )
                Icon(
                    painterResource(R.drawable.ic_check_circle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp),
                )
            }
        }
        Column(Modifier.padding(8.dp)) {
            Text(
                entry.sourceName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.history_outputs, entry.outputs.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(if (allPassed) R.drawable.ic_check_circle else R.drawable.ic_warning),
                    contentDescription = null,
                    tint = if (allPassed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    stringResource(R.string.history_checks, passed, entry.checks.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HistoryOutputPreview(
    viewModel: MainViewModel,
    entry: HistoryEntry,
    onBack: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val detail by viewModel.detail.collectAsState()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    DisposableEffect(Unit) {
        onDispose { viewModel.closeDetail() }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        haptics.click()
                        onBack()
                    },
                ) {
                    Icon(
                        painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.action_back),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.sourceName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.history_summary, entry.flavor.label, entry.target.label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val loaded = detail.item != null
            if (!loaded) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (detail.loading) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LoadingIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.detail_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            detail.error ?: stringResource(R.string.detail_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val previewHeight = previewHeightFor(maxHeight)
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = navBottom + 20.dp),
                    ) {
                        DetailPreview(detail, previewHeight)

                        detail.error?.let { error ->
                            Text(
                                error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp),
                            )
                        }

                        Column(
                            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val passed = entry.checks.count { it.passed }
                                val allPassed = entry.checks.isNotEmpty() && passed == entry.checks.size
                                Icon(
                                    painterResource(if (allPassed) R.drawable.ic_check_circle else R.drawable.ic_warning),
                                    contentDescription = null,
                                    tint = if (allPassed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    stringResource(R.string.history_checks, passed, entry.checks.size),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            entry.checks.forEach { check ->
                                Text(
                                    "${check.kind.label}：${if (check.passed) stringResource(R.string.check_ok) else stringResource(R.string.check_no)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.history_outputs, entry.outputs.size),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            entry.outputs.forEach { output ->
                                TextButton(
                                    onClick = {
                                        haptics.click()
                                        viewModel.openOutput(output)
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        "${output.name} · ${output.sizeBytes / 1024} KB",
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        haptics.confirm()
                                        viewModel.shareOutputs(entry.outputs, context)
                                    },
                                    enabled = entry.outputs.isNotEmpty(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.action_share))
                                }
                                OutlinedButton(
                                    onClick = {
                                        haptics.reject()
                                        onDelete()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.history_delete))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySelectionBar(
    selectedCount: Int,
    outputCount: Int,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    onShare: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(
                stringResource(R.string.history_selected_summary, selectedCount, outputCount),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onSelectAll,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_select_all), maxLines = 2)
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel), maxLines = 2)
                }
                Button(
                    onClick = onShare,
                    enabled = outputCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.history_share_selected), maxLines = 2)
                }
            }
        }
    }
}
