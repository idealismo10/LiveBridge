package com.livebridge.hdr.ui.history

import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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
import com.livebridge.hdr.platform.OriginalFile
import com.livebridge.hdr.platform.OriginalFiles
import com.livebridge.hdr.platform.ResolvedOriginals
import com.livebridge.hdr.ui.components.ConfirmDialog
import com.livebridge.hdr.ui.components.EmptyState
import com.livebridge.hdr.ui.components.OneLineText
import com.livebridge.hdr.ui.components.TagPill
import com.livebridge.hdr.ui.components.ThumbShape
import com.livebridge.hdr.ui.components.rememberThumbnail
import com.livebridge.hdr.ui.motion.HeroController
import com.livebridge.hdr.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val totalChecks: Int get() = entries.sumOf { e -> e.checks.size }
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

private fun formatTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** 记录页：按「每次转换」分文件夹，可回看输出、多选转发、确认后删除。 */
@Composable
fun HistoryScreen(
    viewModel: MainViewModel,
    hero: HeroController,
    onOpenOutput: (HistoryEntry) -> Unit,
) {
    val entries by viewModel.history.collectAsState()
    val sessions = remember(entries) { groupSessions(entries) }
    var openSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val opened = sessions.firstOrNull { it.id == openSessionId }

    if (opened != null) {
        BackHandler { openSessionId = null }
        SessionScreen(
            viewModel = viewModel,
            session = opened,
            hero = hero,
            onOpenOutput = onOpenOutput,
            onBack = { openSessionId = null },
        )
        return
    }

    SessionListScreen(
        sessions = sessions,
        onOpen = { openSessionId = it.id },
    )
}

// ---------- 批次列表 ----------

@Composable
private fun SessionListScreen(sessions: List<HistorySession>, onOpen: (HistorySession) -> Unit) {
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
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    iconRes = R.drawable.ic_history,
                    title = stringResource(R.string.history_empty),
                    description = stringResource(R.string.history_empty_desc),
                )
            }
            return@Column
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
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

@Composable
private fun SessionCard(session: HistorySession, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp)) {
            Box {
                SessionCover(
                    outputs = session.outputs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(ThumbShape),
                )
                TagPill(
                    text = stringResource(R.string.history_folder_count, session.entries.size),
                    iconRes = R.drawable.ic_folder,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            OneLineText(
                formatTime(session.timeMs),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                stringResource(R.string.history_session_summary, session.entries.size, session.outputs.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                    modifier = Modifier.size(14.dp),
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

/** 文件夹封面：最多 4 张输出缩略图拼成 2×2（优先选图片输出）。 */
@Composable
private fun SessionCover(outputs: List<OutputRef>, modifier: Modifier = Modifier) {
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

            preview.size == 1 -> OutputThumb(preview[0], Modifier.fillMaxSize())

            else -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    OutputThumb(preview[0], Modifier.weight(1f).fillMaxHeight())
                    OutputThumb(preview[1], Modifier.weight(1f).fillMaxHeight())
                }
                if (preview.size > 2) {
                    Row(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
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

/** 输出文件的缩略图：视频不解码，直接给个视频图标。 */
@Composable
internal fun OutputThumb(output: OutputRef?, modifier: Modifier = Modifier) {
    val bitmap = rememberOutputThumbnail(output)
    val isVideo = output?.mime?.startsWith("video/") == true
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = output?.name,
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

/** 输出缩略图：优先按 MediaStore 的 uri 解码，uri 不可用时退回文件路径。 */
@Composable
internal fun rememberOutputThumbnail(output: OutputRef?): Bitmap? {
    val isVideo = output?.mime?.startsWith("video/") == true
    val uri = remember(output?.uri, isVideo) {
        if (output == null || isVideo || output.uri.isBlank()) null else runCatching { Uri.parse(output.uri) }.getOrNull()
    }
    // 文件是否存在交给加载器在 IO 线程里判断；组合期不做磁盘 IO。
    val file = remember(output?.path, isVideo) {
        if (output == null || isVideo || output.path.isEmpty()) null else File(output.path)
    }
    return rememberThumbnail(output?.uri, uri, file, 256)
}

// ---------- 批次详情 ----------

@Composable
private fun SessionScreen(
    viewModel: MainViewModel,
    session: HistorySession,
    hero: HeroController,
    onOpenOutput: (HistoryEntry) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var selecting by remember(session.id) { mutableStateOf(false) }
    var selected by remember(session.id) { mutableStateOf(emptySet<String>()) }

    // ---------- 原文件索引 / 删除 ----------
    var originals by remember(session.id) { mutableStateOf<ResolvedOriginals?>(null) }
    var originalsExpanded by remember(session.id) { mutableStateOf(false) }
    var originalsRefresh by remember(session.id) { mutableStateOf(0) }
    var showDeleteOriginals by remember(session.id) { mutableStateOf(false) }
    // API 30+：等系统删除确认弹窗返回的原片清单
    var pendingDeleteTargets by remember(session.id) { mutableStateOf<List<OriginalFile>?>(null) }
    // API 29：没有 createDeleteRequest，只能逐个走 RecoverableSecurityException
    var api29Active by remember(session.id) { mutableStateOf(false) }
    var api29Phase by remember(session.id) { mutableStateOf(0) }
    var api29Queue by remember(session.id) { mutableStateOf<List<Uri>>(emptyList()) }
    var api29VerifyUri by remember(session.id) { mutableStateOf<Uri?>(null) }
    var api29Deleted by remember(session.id) { mutableStateOf(0) }
    var api29Targets by remember(session.id) { mutableStateOf<List<OriginalFile>?>(null) }

    fun finishOriginalDelete(deleted: Int, cancelled: Boolean) {
        pendingDeleteTargets = null
        api29Active = false
        api29Queue = emptyList()
        api29VerifyUri = null
        api29Targets = null
        originals = null
        originalsRefresh++
        viewModel.invalidateScan()
        when {
            cancelled -> Toast.makeText(context, R.string.history_originals_delete_cancelled, Toast.LENGTH_SHORT).show()
            deleted > 0 -> Toast.makeText(
                context,
                resources.getString(R.string.history_originals_deleted_toast, deleted),
                Toast.LENGTH_SHORT,
            ).show()
            else -> Toast.makeText(context, R.string.history_originals_delete_failed, Toast.LENGTH_SHORT).show()
        }
    }

    val deleteOriginalsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val targets = pendingDeleteTargets
            pendingDeleteTargets = null
            if (result.resultCode == Activity.RESULT_OK && targets != null) {
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        OriginalFiles.deleteApproved(context, targets)
                    }
                    finishOriginalDelete(deleted, cancelled = false)
                }
            } else {
                finishOriginalDelete(0, cancelled = true)
            }
        } else {
            if (result.resultCode == Activity.RESULT_OK && api29VerifyUri != null) {
                api29Phase++
            } else {
                api29VerifyUri = null
                finishOriginalDelete(api29Deleted, cancelled = true)
            }
        }
    }

    LaunchedEffect(session.id, originalsRefresh) {
        originals = withContext(Dispatchers.IO) {
            runCatching { OriginalFiles.resolve(context, session.entries) }.getOrNull()
        }
    }

    LaunchedEffect(api29Active, api29Phase) {
        if (!api29Active) return@LaunchedEffect
        val verify = api29VerifyUri
        if (verify != null) {
            val ok = withContext(Dispatchers.IO) { OriginalFiles.deleteAfterConsent(context, verify) }
            api29VerifyUri = null
            if (ok) api29Deleted++
        }
        while (true) {
            val uri = api29Queue.firstOrNull() ?: break
            api29Queue = api29Queue.drop(1)
            when (val outcome = withContext(Dispatchers.IO) { OriginalFiles.deleteOne(context, uri) }) {
                is OriginalFiles.DeleteOne.Deleted, is OriginalFiles.DeleteOne.Gone -> api29Deleted++
                is OriginalFiles.DeleteOne.NeedConsent -> {
                    api29VerifyUri = uri
                    val launched = runCatching {
                        deleteOriginalsLauncher.launch(IntentSenderRequest.Builder(outcome.sender).build())
                    }.isSuccess
                    if (!launched) {
                        api29VerifyUri = null
                        finishOriginalDelete(api29Deleted, cancelled = true)
                    }
                    return@LaunchedEffect
                }
                is OriginalFiles.DeleteOne.Failed -> Unit
            }
        }
        val privateDeleted = api29Targets?.let {
            withContext(Dispatchers.IO) { OriginalFiles.deletePrivateCopies(it) }
        } ?: 0
        finishOriginalDelete(api29Deleted + privateDeleted, cancelled = false)
    }

    fun startOriginalDelete(targets: List<OriginalFile>) {
        if (targets.isEmpty()) return
        val media = OriginalFiles.mediaUris(targets)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (media.isEmpty()) {
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) { OriginalFiles.deletePrivateCopies(targets) }
                    finishOriginalDelete(deleted, cancelled = false)
                }
                return
            }
            val request = OriginalFiles.createDeleteRequest(context, media)
            if (request == null) {
                Toast.makeText(context, R.string.history_originals_delete_failed, Toast.LENGTH_SHORT).show()
                return
            }
            pendingDeleteTargets = targets
            runCatching {
                deleteOriginalsLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }.onFailure {
                pendingDeleteTargets = null
                Toast.makeText(context, R.string.history_originals_delete_failed, Toast.LENGTH_SHORT).show()
            }
        } else {
            if (media.isEmpty()) {
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) { OriginalFiles.deletePrivateCopies(targets) }
                    finishOriginalDelete(deleted, cancelled = false)
                }
                return
            }
            api29Targets = targets
            api29Deleted = 0
            api29VerifyUri = null
            api29Queue = media
            api29Active = true
            api29Phase++
        }
    }

    val selectedEntries = session.entries.filter { it.id in selected }
    val selectedOutputs = selectedEntries.flatMap { it.outputs }.distinctBy { it.uri }

    val closeSelection = {
        selecting = false
        selected = emptySet()
    }

    // 多选时系统返回键先退出多选；它注册得比外层的「返回批次列表」晚，优先级更高。
    BackHandler(enabled = selecting) { closeSelection() }

    Scaffold(
        bottomBar = {
            if (selecting) {
                SessionSelectionBar(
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
                    OneLineText(formatTime(session.timeMs), style = MaterialTheme.typography.titleMedium)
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val resolvedOriginals = originals
                if (resolvedOriginals != null) {
                    item(key = "originals", span = { GridItemSpan(maxLineSpan) }) {
                        OriginalsCard(
                            resolved = resolvedOriginals,
                            expanded = originalsExpanded,
                            onToggle = {
                                haptics.click()
                                originalsExpanded = !originalsExpanded
                            },
                            onDelete = {
                                haptics.click()
                                showDeleteOriginals = true
                            },
                        )
                    }
                }
                items(session.entries, key = { it.id }) { entry ->
                    EntryCell(
                        entry = entry,
                        selecting = selecting,
                        selected = entry.id in selected,
                        hero = hero,
                        onClick = {
                            if (selecting) {
                                haptics.click()
                                selected = if (entry.id in selected) selected - entry.id else selected + entry.id
                            } else {
                                haptics.click()
                                onOpenOutput(entry)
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

    val resolvedForDialog = originals
    if (showDeleteOriginals && resolvedForDialog != null && resolvedForDialog.files.isNotEmpty()) {
        val targets = resolvedForDialog.files
        ConfirmDialog(
            title = stringResource(R.string.history_originals_delete_title),
            text = stringResource(R.string.history_originals_delete_desc, targets.size),
            confirmLabel = stringResource(R.string.history_originals_delete_confirm),
            destructive = true,
            onConfirm = {
                showDeleteOriginals = false
                startOriginalDelete(targets)
            },
            onDismiss = { showDeleteOriginals = false },
            extra = {
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    targets.forEach { file ->
                        Text(
                            if (file.privateCopy) {
                                stringResource(R.string.history_originals_import_copy_line, file.name)
                            } else {
                                file.name
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (resolvedForDialog.keptEntries > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.history_originals_kept, resolvedForDialog.keptEntries),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )
    }
}

/** 原文件索引：默认收起成一行，确认输出无误后再展开删除。 */
@Composable
private fun OriginalsCard(
    resolved: ResolvedOriginals,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val deletable = resolved.files
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .clickable(onClick = onToggle)
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_photo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.history_originals_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        if (deletable.isNotEmpty()) {
                            stringResource(R.string.history_originals_count, deletable.size)
                        } else {
                            stringResource(R.string.history_originals_empty)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    painterResource(R.drawable.ic_expand_more),
                    contentDescription = stringResource(
                        if (expanded) R.string.action_collapse else R.string.action_expand,
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(if (expanded) 180f else 0f),
                )
            }
            if (resolved.keptEntries > 0) {
                Text(
                    stringResource(R.string.history_originals_kept, resolved.keptEntries),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            if (expanded) {
                if (deletable.isNotEmpty()) {
                    Text(
                        deletable.joinToString("、") { it.name },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.history_originals_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (resolved.skippedFiles > 0) {
                        Text(
                            stringResource(R.string.history_originals_skipped, resolved.skippedFiles),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.history_originals_delete))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryCell(
    entry: HistoryEntry,
    selecting: Boolean,
    selected: Boolean,
    hero: HeroController,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val heroKey = "history:${entry.id}"
    val primary = remember(entry.outputs) {
        entry.outputs.firstOrNull { it.mime.startsWith("image/") } ?: entry.outputs.firstOrNull()
    }
    val bitmap = rememberOutputThumbnail(primary)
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

    // 一镜到底的起点：格子的位置和缩略图比例登记给转场控制器，格子离开屏幕时注销。
    LaunchedEffect(bitmap, heroKey) {
        if (bitmap != null) hero.anchors.reportAspect(heroKey, bitmap.width.toFloat() / bitmap.height)
    }
    DisposableEffect(heroKey) {
        onDispose { hero.anchors.forget(heroKey) }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .semantics {
                this.selected = selected
                stateDescription = selectionText
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = clickLabel,
                onLongClickLabel = stringResource(R.string.gallery_long_click_label),
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .onGloballyPositioned { hero.anchors.reportBounds(heroKey, it.boundsInRoot()) }
                .clip(ThumbShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            OutputThumb(primary, Modifier.fillMaxSize())
            TagPill(
                text = entry.target.label,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp),
            )
            if (selected) {
                Box(
                    Modifier
                        .matchParentSize()
                        .border(3.dp, MaterialTheme.colorScheme.primary, ThumbShape),
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(22.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        OneLineText(
            entry.sourceName,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(
            Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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

@Composable
private fun SessionSelectionBar(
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
                    Text(stringResource(R.string.action_select_all), maxLines = 1)
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1)
                }
                Button(
                    onClick = onShare,
                    enabled = outputCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.history_share_selected), maxLines = 1)
                }
            }
        }
    }
}
