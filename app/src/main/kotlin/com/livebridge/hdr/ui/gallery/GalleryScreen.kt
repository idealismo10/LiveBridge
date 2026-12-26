package com.livebridge.hdr.ui.gallery

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.GalleryFilter
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.convert.ConvertManager
import com.livebridge.hdr.convert.QueueState
import com.livebridge.hdr.data.Direction
import com.livebridge.hdr.data.ForwardTarget
import com.livebridge.hdr.data.GalleryAccess
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.data.GallerySort
import com.livebridge.hdr.data.MediaImporter
import com.livebridge.hdr.data.sortTimeMs
import com.livebridge.hdr.data.sorted
import com.livebridge.hdr.ui.components.EmptyState
import com.livebridge.hdr.ui.components.LoadingBlock
import com.livebridge.hdr.ui.components.NoticeBanner
import com.livebridge.hdr.ui.components.NoticeTone
import com.livebridge.hdr.ui.components.PhotoThumb
import com.livebridge.hdr.ui.components.TagPill
import com.livebridge.hdr.ui.components.ThumbShape
import com.livebridge.hdr.ui.components.rememberThumbnail
import com.livebridge.hdr.ui.motion.HeroController
import com.livebridge.hdr.ui.rememberHaptics
import com.livebridge.hdr.ui.theme.expressiveBlobShape
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

/**
 * 相册页：扫描 → 选方向 → 筛选 → 多选 → 转换。
 *
 * 标题和选项跟着网格一起滚走，把屏幕让给照片；权限状态和转换进度固定在顶部，随时看得到。
 * 权限按「用到时才申请」来走：进来先说明为什么要读相册，用户点「授权」→ 说明弹窗 →
 * 只申请图片权限这一个；拿到完整图片权限后，需要的话再走一遍同样的流程申请视频权限，
 * 视频权限被拒也不拦着扫描，只在页面顶部提示。Android 14+ 选了「仅允许部分照片」也照常扫描。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    viewModel: MainViewModel,
    hero: HeroController,
    gridState: LazyGridState,
    onOpenDetail: (GalleryItem) -> Unit,
    onOpenHistory: () -> Unit,
) {
    val context = LocalContext.current
    // 事件回调里拼 Toast 文案：用随配置更新的 Resources，不直接问 LocalContext。
    val resources = LocalResources.current
    val haptics = rememberHaptics()
    val items by viewModel.items.collectAsState()
    val scanning by viewModel.scanning.collectAsState()
    val progress by viewModel.scanProgress.collectAsState()
    val error by viewModel.scanError.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val sharedKeys by viewModel.sharedKeys.collectAsState()
    val selected by viewModel.selected.collectAsState()
    val selectionMode by viewModel.selectionMode.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val queue by ConvertManager.state.collectAsState()
    val interrupted by ConvertManager.interrupted.collectAsState()
    val direction = settings.direction

    // 队列从运行变为结束时给一次触感反馈：全部成功用确认，有失败用拒绝。
    var wasRunning by remember { mutableStateOf(false) }
    LaunchedEffect(queue.running) {
        if (wasRunning && !queue.running) {
            if (queue.failed > 0) haptics.reject() else haptics.confirm()
        }
        wasRunning = queue.running
    }

    val imagePermission = GalleryPermission.imagePermission
    val videoPermission = GalleryPermission.videoPermission
    // 冷却记录变化后要重新读 canAsk（拒绝返回时权限状态没变，否则不会触发重组）
    val permRevision by AppGraph.permissionPrefs.revision.collectAsState()
    val canAskImage = remember(permRevision) { AppGraph.permissionPrefs.canAsk(imagePermission) }
    val canAskVideo = remember(permRevision) { videoPermission?.let { AppGraph.permissionPrefs.canAsk(it) } ?: false }

    var access by remember { mutableStateOf(GalleryPermission.photoAccess(context)) }
    var hasVideo by remember { mutableStateOf(GalleryPermission.hasVideo(context)) }
    var showImageDialog by remember { mutableStateOf(false) }
    var showVideoDialog by remember { mutableStateOf(false) }
    var showImportChooser by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val scope = rememberCoroutineScope()

    fun currentScanAccess(): GalleryAccess = when (access) {
        PhotoAccess.FULL -> GalleryAccess.FULL
        PhotoAccess.PARTIAL -> GalleryAccess.PARTIAL
        PhotoAccess.NONE -> GalleryAccess.IMPORT_ONLY
    }

    fun beginImport(uris: List<Uri>) {
        if (uris.isEmpty() || importing) return
        scope.launch {
            importing = true
            importProgress = 0 to uris.size
            val result = runCatching {
                MediaImporter.import(context, uris) { done, total ->
                    scope.launch {
                        importProgress = done to total
                    }
                }
            }.getOrNull()
            importing = false
            importProgress = null
            if (result == null) {
                Toast.makeText(context, R.string.import_failed_toast, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val text = buildString {
                if (result.imported > 0) {
                    append(resources.getString(R.string.import_done, result.imported))
                } else {
                    append(result.message ?: resources.getString(R.string.import_failed_toast))
                }
                if (result.failed > 0 && result.imported > 0) {
                    append(" · ")
                    append(resources.getString(R.string.import_failed_some, result.failed))
                }
                if (result.skipped > 0) {
                    append(" · ")
                    append(resources.getString(R.string.import_skipped_some, result.skipped))
                }
            }
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            if (result.imported > 0) {
                viewModel.scan(currentScanAccess())
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris -> beginImport(uris) }

    val documentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> beginImport(uris) }

    fun launchPhotoPicker() {
        runCatching {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
            )
        }.onFailure {
            // 没有系统照片选择器时退回系统文件选择器，同样不需要相册权限
            documentLauncher.launch(arrayOf("*/*"))
        }
    }

    // 回到前台重新核对权限（用户可能去系统设置里改了授权）；已授权就清掉冷却记录
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        access = GalleryPermission.photoAccess(context)
        hasVideo = GalleryPermission.hasVideo(context)
        if (access == PhotoAccess.FULL) {
            AppGraph.permissionPrefs.clear(imagePermission)
        }
        videoPermission?.let { if (hasVideo) AppGraph.permissionPrefs.clear(it) }
    }

    // 图片权限：首次申请和「管理授权的照片」共用。选了「仅允许部分照片」不算拒绝，不记冷却。
    val imagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        val newAccess = GalleryPermission.photoAccess(context)
        val changed = newAccess != access
        access = newAccess
        hasVideo = GalleryPermission.hasVideo(context)
        when (newAccess) {
            PhotoAccess.NONE -> AppGraph.permissionPrefs.markDenied(imagePermission)
            else -> AppGraph.permissionPrefs.clear(imagePermission)
        }
        // 授权方式变了由 LaunchedEffect(access) 触发扫描；没变（只是重新选过照片）就这里手动重扫
        if (newAccess != PhotoAccess.NONE && !changed) {
            viewModel.scan(if (newAccess == PhotoAccess.FULL) GalleryAccess.FULL else GalleryAccess.PARTIAL)
        }
        // 图片完整授权后，如果还需要视频权限且不在冷却期，接着走视频说明弹窗
        if (newAccess == PhotoAccess.FULL && videoPermission != null && !hasVideo &&
            canAskVideo
        ) {
            showVideoDialog = true
        }
    }

    // 视频权限：被拒或还在冷却期都不拦着使用，页面顶部会有提示
    val videoPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        hasVideo = GalleryPermission.hasVideo(context)
        if (hasVideo) {
            videoPermission?.let { AppGraph.permissionPrefs.clear(it) }
            // 刚拿到视频权限：之前没配对上的实况要重新扫一遍才能配上
            if (access == PhotoAccess.FULL) viewModel.scan(GalleryAccess.FULL)
        } else {
            videoPermission?.let { AppGraph.permissionPrefs.markDenied(it) }
        }
    }

    // 「管理授权的照片」：重新请求图片权限，Android 14+ 会弹出系统的重新选择界面
    val reselectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        val newAccess = GalleryPermission.photoAccess(context)
        val changed = newAccess != access
        access = newAccess
        hasVideo = GalleryPermission.hasVideo(context)
        if (newAccess != PhotoAccess.NONE && !changed) {
            viewModel.scan(if (newAccess == PhotoAccess.FULL) GalleryAccess.FULL else GalleryAccess.PARTIAL)
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // access 从 NONE 变成 FULL/PARTIAL 时扫一次；冷启动已授权的话首帧后再扫。
    // 切页签会重新进入组合，所以交给 ViewModel 记住「这种授权方式已经自动扫过」。
    LaunchedEffect(access) {
        withFrameNanos { }
        viewModel.scanOnFirstFrame(currentScanAccess())
    }

    // 多选时返回键先退出多选，不退出页面。
    BackHandler(enabled = selectionMode) { viewModel.clearSelection() }

    val visible = remember(items, filter, settings, sharedKeys) {
        settings.sort.sorted(items.filter { filter.matches(it, settings, sharedKeys) })
    }
    val filterCounts = remember(items, settings, sharedKeys) {
        GalleryFilter.entries.associateWith { f -> items.count { f.matches(it, settings, sharedKeys) } }
    }
    val selectedItems = remember(items, selected) { items.filter { it.key in selected } }
    val selectedConvertible = remember(selectedItems, settings) {
        selectedItems.filter { settings.targetFor(it.item) != null }
    }
    val convertibleTotal = filterCounts[GalleryFilter.CONVERTIBLE] ?: 0
    val visibleConvertibleCount = remember(visible, settings) {
        visible.count { settings.targetFor(it.item) != null }
    }
    val groups = remember(visible, settings.sort) { groupPhotos(visible, settings.sort) }

    val startConvert = {
        haptics.confirm()
        // 转换在后台跑，结果靠通知告知；没有通知权限就顺手申请一下（不给也不影响转换）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.convert(selectedConvertible.map { it.item })
        viewModel.clearSelection()
    }

    if (showVideoDialog) {
        VideoPermissionDialog(
            onDismiss = { showVideoDialog = false },
            onContinue = {
                haptics.click()
                showVideoDialog = false
                videoPermission?.let { videoPermissionLauncher.launch(it) }
            },
        )
    }
    if (showImageDialog) {
        ImagePermissionDialog(
            onDismiss = { showImageDialog = false },
            onContinue = {
                haptics.click()
                showImageDialog = false
                imagePermissionLauncher.launch(imagePermission)
            },
        )
    }
    if (showImportChooser) {
        ImportSheet(
            onDismiss = { showImportChooser = false },
            onPicker = {
                showImportChooser = false
                launchPhotoPicker()
            },
            onDocuments = {
                showImportChooser = false
                documentLauncher.launch(arrayOf("*/*"))
            },
        )
    }

    if (access == PhotoAccess.NONE && items.isEmpty()) {
        PermissionIntro(
            canAsk = canAskImage,
            onGrant = { showImageDialog = true },
            onOpenSettings = { openAppSettings(context) },
            onImport = { showImportChooser = true },
        )
        return
    }

    Scaffold(
        bottomBar = {
            if (selectionMode) {
                SelectionBar(
                    selectedCount = selected.size,
                    convertibleCount = selectedConvertible.size,
                    visibleConvertibleCount = visibleConvertibleCount,
                    onSelectAll = { viewModel.selectAllConvertible(visible) },
                    onCancel = viewModel::clearSelection,
                    onConvert = startConvert,
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            // —— 固定在顶部：权限状态、导入进度、转换进度 ——
            if (access == PhotoAccess.NONE) {
                NoticeBanner(
                    iconRes = R.drawable.ic_info,
                    text = stringResource(R.string.import_scan_banner),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    TextButton(
                        onClick = {
                            haptics.click()
                            if (canAskImage) showImageDialog = true else openAppSettings(context)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            stringResource(
                                if (canAskImage) R.string.import_scan_grant else R.string.gallery_go_settings,
                            ),
                        )
                    }
                }
            }
            if (access == PhotoAccess.PARTIAL) {
                NoticeBanner(
                    iconRes = R.drawable.ic_info,
                    text = stringResource(R.string.gallery_partial_hint),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    TextButton(
                        onClick = {
                            haptics.click()
                            reselectLauncher.launch(imagePermission)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.gallery_manage_photos))
                    }
                    TextButton(
                        onClick = {
                            haptics.click()
                            openAppSettings(context)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.gallery_go_settings))
                    }
                }
            }
            // 部分授权时照片和视频都由用户的选择决定，不存在「单独缺视频权限」，不显示这条
            if (access == PhotoAccess.FULL && videoPermission != null && !hasVideo) {
                NoticeBanner(
                    iconRes = R.drawable.ic_video,
                    text = stringResource(R.string.gallery_no_video_hint),
                    tone = NoticeTone.WARN,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    if (canAskVideo) {
                        TextButton(
                            onClick = {
                                haptics.click()
                                showVideoDialog = true
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.gallery_permission_grant))
                        }
                    }
                    TextButton(
                        onClick = {
                            haptics.click()
                            openAppSettings(context)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.gallery_go_settings))
                    }
                }
            }
            if (error != null) {
                NoticeBanner(
                    iconRes = R.drawable.ic_error,
                    text = stringResource(R.string.gallery_error, error.orEmpty()),
                    tone = NoticeTone.ERROR,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            val importingProgress = importProgress
            if (importing && importingProgress != null) {
                ImportProgressStrip(
                    done = importingProgress.first,
                    total = maxOf(importingProgress.second, 1),
                )
            }
            val pending = interrupted
            if (queue.running) {
                QueueStrip(queue = queue, onStop = ConvertManager::stop)
            } else if (pending != null) {
                InterruptedStrip(
                    count = pending.count,
                    onResume = ConvertManager::resumeInterrupted,
                    onDiscard = ConvertManager::discardInterrupted,
                )
            } else if (queue.total > 0) {
                LastRunStrip(
                    queue = queue,
                    onView = {
                        haptics.click()
                        onOpenHistory()
                    },
                    onDismiss = ConvertManager::clearFinished,
                )
            }

            // —— 跟着网格滚走：标题、选项、日期分组、照片 ——
            GalleryGrid(
                state = gridState,
                groups = groups,
                selected = selected,
                selectionMode = selectionMode,
                hero = hero,
                onClick = { item ->
                    haptics.click()
                    if (selectionMode) viewModel.toggleSelection(item.key) else onOpenDetail(item)
                },
                onLongClick = { item ->
                    haptics.longPress()
                    viewModel.toggleSelection(item.key)
                },
                modifier = Modifier.weight(1f),
                header = {
                    GalleryHeader(
                        status = statusText(scanning, items.size, convertibleTotal, progress),
                        scanning = scanning,
                        importing = importing,
                        scanFraction = progress?.let { (done, total) ->
                            if (total > 0) done.toFloat() / total else null
                        },
                        showSelect = items.isNotEmpty() && !selectionMode,
                        onSelect = {
                            haptics.click()
                            viewModel.enterSelectionMode()
                        },
                        onImport = {
                            haptics.click()
                            showImportChooser = true
                        },
                        onScan = {
                            haptics.click()
                            viewModel.scan(currentScanAccess())
                        },
                    )
                },
                chips = {
                    GalleryChipRow(
                        direction = direction,
                        forwardTarget = settings.forwardTarget,
                        filter = filter,
                        sort = settings.sort,
                        counts = filterCounts,
                        showShared = sharedKeys.isNotEmpty(),
                        onDirection = viewModel::setDirection,
                        onForwardTarget = viewModel::setForwardTarget,
                        onFilter = viewModel::setFilter,
                        onSort = { sort -> viewModel.updateSettings { it.copy(sort = sort) } },
                    )
                },
                empty = {
                    when {
                        items.isEmpty() && scanning -> LoadingBlock(stringResource(R.string.scanning_hint))
                        items.isEmpty() -> EmptyState(
                            iconRes = R.drawable.ic_gallery,
                            title = stringResource(R.string.empty_album),
                            description = stringResource(R.string.empty_album_desc),
                        )

                        else -> EmptyState(
                            iconRes = R.drawable.ic_scan,
                            title = stringResource(R.string.empty_filter),
                            description = stringResource(R.string.empty_filter_desc),
                            action = if (filter != GalleryFilter.ALL) {
                                {
                                    TextButton(
                                        onClick = {
                                            haptics.click()
                                            viewModel.setFilter(GalleryFilter.ALL)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(stringResource(R.string.empty_filter_show_all))
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                },
            )
        }
    }
}

/** 打开本应用的系统权限/详情设置页。 */
private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    context.startActivity(intent)
}

/** 扫描状态的一句话摘要。 */
@Composable
private fun statusText(scanning: Boolean, total: Int, convertible: Int, progress: Pair<Int, Int>?): String =
    when {
        scanning && progress != null && progress.second > 0 ->
            stringResource(R.string.gallery_status_progress, progress.first, progress.second)

        scanning -> stringResource(R.string.gallery_scanning)
        total == 0 -> stringResource(R.string.gallery_status_idle)
        else -> stringResource(R.string.gallery_status_done, total, convertible)
    }

// ---------- 标题 ----------

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GalleryHeader(
    status: String,
    scanning: Boolean,
    importing: Boolean,
    scanFraction: Float?,
    showSelect: Boolean,
    onSelect: () -> Unit,
    onImport: () -> Unit,
    onScan: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.gallery_title),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (scanning) {
                        LoadingIndicator(Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showSelect) {
                TextButton(onClick = onSelect, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.gallery_select))
                }
            }
            IconButton(onClick = onImport, enabled = !importing) {
                Icon(
                    painterResource(R.drawable.ic_add_photo),
                    contentDescription = stringResource(R.string.import_action),
                )
            }
            IconButton(onClick = onScan, enabled = !scanning && !importing) {
                Icon(
                    painterResource(R.drawable.ic_scan),
                    contentDescription = stringResource(R.string.gallery_scan),
                )
            }
        }
        // 重新扫描时（已有照片）用一条细进度线表示正在刷新
        if (scanning && scanFraction != null) {
            LinearProgressIndicator(
                progress = { scanFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
    }
}

// ---------- 选项：方向 / 目标 / 筛选 / 排序 ----------

private const val MENU_DIRECTION = 1
private const val MENU_TARGET = 2
private const val MENU_FILTER = 3
private const val MENU_SORT = 4

/**
 * 一行选项芯片：每个芯片点开是一个菜单，默认只占一行高度。
 * 方向决定其它选项的含义，所以放在最前面并用选中样式强调。
 */
@Composable
private fun GalleryChipRow(
    direction: Direction,
    forwardTarget: ForwardTarget,
    filter: GalleryFilter,
    sort: GallerySort,
    counts: Map<GalleryFilter, Int>,
    showShared: Boolean,
    onDirection: (Direction) -> Unit,
    onForwardTarget: (ForwardTarget) -> Unit,
    onFilter: (GalleryFilter) -> Unit,
    onSort: (GallerySort) -> Unit,
) {
    val haptics = rememberHaptics()
    var openMenu by remember { mutableIntStateOf(0) }
    val filterLabel = stringResource(filter.labelRes)
    val sortLabel = stringResource(sort.labelRes())

    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            FilterChip(
                selected = true,
                onClick = {
                    haptics.click()
                    openMenu = MENU_DIRECTION
                },
                label = { Text(direction.label, maxLines = 1) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_convert), contentDescription = null, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
                },
            )
            DropdownMenu(expanded = openMenu == MENU_DIRECTION, onDismissRequest = { openMenu = 0 }) {
                Direction.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(option.label)
                                Text(
                                    stringResource(
                                        if (option == Direction.VIVO_TO_STANDARD) {
                                            R.string.direction_forward_hint
                                        } else {
                                            R.string.direction_reverse_hint
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        trailingIcon = {
                            if (option == direction) {
                                Icon(
                                    painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                        onClick = {
                            haptics.click()
                            openMenu = 0
                            onDirection(option)
                        },
                    )
                }
            }
        }

        if (direction == Direction.VIVO_TO_STANDARD) {
            Box {
                FilterChip(
                    selected = forwardTarget != ForwardTarget.AUTO,
                    onClick = {
                        haptics.click()
                        openMenu = MENU_TARGET
                    },
                    label = {
                        Text(
                            if (forwardTarget == ForwardTarget.AUTO) {
                                stringResource(R.string.gallery_target_auto)
                            } else {
                                forwardTarget.label
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 190.dp),
                        )
                    },
                    trailingIcon = {
                        Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                )
                DropdownMenu(expanded = openMenu == MENU_TARGET, onDismissRequest = { openMenu = 0 }) {
                    ForwardTarget.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            trailingIcon = {
                                if (option == forwardTarget) {
                                    Icon(
                                        painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                            onClick = {
                                haptics.click()
                                openMenu = 0
                                onForwardTarget(option)
                            },
                        )
                    }
                }
            }
        }

        Box {
            FilterChip(
                selected = filter != GalleryFilter.ALL,
                onClick = {
                    haptics.click()
                    openMenu = MENU_FILTER
                },
                label = { Text(filterLabel, maxLines = 1) },
                trailingIcon = {
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
                },
            )
            DropdownMenu(expanded = openMenu == MENU_FILTER, onDismissRequest = { openMenu = 0 }) {
                // HDR 只能单向，反向时没有「HDR」这个筛选项；没有分享导入时也不显示「分享」
                GalleryFilter.entries
                    .filter {
                        (it != GalleryFilter.HDR || direction == Direction.VIVO_TO_STANDARD) &&
                            (it != GalleryFilter.SHARED || showShared)
                    }
                    .forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.labelRes)) },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        (counts[option] ?: 0).toString(),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (option == filter) {
                                        Spacer(Modifier.width(12.dp))
                                        Icon(
                                            painterResource(R.drawable.ic_check),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                haptics.click()
                                openMenu = 0
                                onFilter(option)
                            },
                        )
                    }
            }
        }

        Box {
            FilterChip(
                selected = false,
                onClick = {
                    haptics.click()
                    openMenu = MENU_SORT
                },
                label = { Text(sortLabel, maxLines = 1) },
                trailingIcon = {
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
                },
            )
            DropdownMenu(expanded = openMenu == MENU_SORT, onDismissRequest = { openMenu = 0 }) {
                GallerySort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(stringResource(option.labelRes())) },
                        trailingIcon = {
                            if (option == sort) {
                                Icon(
                                    painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                        onClick = {
                            haptics.click()
                            openMenu = 0
                            onSort(option)
                        },
                    )
                }
            }
        }
    }
}

private fun GallerySort.labelRes(): Int = when (this) {
    GallerySort.TIME_DESC -> R.string.sort_time_desc
    GallerySort.TIME_ASC -> R.string.sort_time_asc
    GallerySort.NAME_ASC -> R.string.sort_name_asc
    GallerySort.NAME_DESC -> R.string.sort_name_desc
    GallerySort.SIZE_DESC -> R.string.sort_size_desc
    GallerySort.SIZE_ASC -> R.string.sort_size_asc
}

// ---------- 网格 ----------

/** 一组连续的照片；按时间排序时带日期，标题就显示在这一组上面。 */
private data class PhotoGroup(val date: LocalDate?, val items: List<GalleryItem>)

private fun groupPhotos(items: List<GalleryItem>, sort: GallerySort): List<PhotoGroup> {
    if (items.isEmpty()) return emptyList()
    val byTime = sort == GallerySort.TIME_DESC || sort == GallerySort.TIME_ASC
    if (!byTime) return listOf(PhotoGroup(null, items))
    val zone = ZoneId.systemDefault()
    return items
        .groupBy { Instant.ofEpochMilli(it.sortTimeMs()).atZone(zone).toLocalDate() }
        .map { (date, list) -> PhotoGroup(date, list) }
}

@Composable
private fun GalleryGrid(
    state: LazyGridState,
    groups: List<PhotoGroup>,
    selected: Set<String>,
    selectionMode: Boolean,
    hero: HeroController,
    onClick: (GalleryItem) -> Unit,
    onLongClick: (GalleryItem) -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
    chips: @Composable () -> Unit,
    empty: @Composable () -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 92.dp),
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
        item(key = "chips", span = { GridItemSpan(maxLineSpan) }) { chips() }
        if (groups.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { empty() }
        } else {
            groups.forEach { group ->
                val date = group.date
                if (date != null) {
                    item(key = "date:$date", span = { GridItemSpan(maxLineSpan) }) {
                        DateHeader(date = date, count = group.items.size)
                    }
                }
                items(group.items, key = { it.key }) { item ->
                    GalleryCell(
                        item = item,
                        selected = item.key in selected,
                        selectionMode = selectionMode,
                        hero = hero,
                        onClick = { onClick(item) },
                        onLongClick = { onLongClick(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DateHeader(date: LocalDate, count: Int) {
    val today = remember { LocalDate.now() }
    val label = when {
        date == today -> stringResource(R.string.date_today)
        date == today.minusDays(1) -> stringResource(R.string.date_yesterday)
        else -> {
            val locale = LocalLocale.current.platformLocale
            val day = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
            "$day ${date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)}"
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.gallery_group_count, count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 2.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryCell(
    item: GalleryItem,
    selected: Boolean,
    selectionMode: Boolean,
    hero: HeroController,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val bitmap = rememberThumbnail(item.key, item.uri, item.item.file, 256)
    val heroKey = "gallery:${item.key}"
    val flavor = item.item.flavor

    // 一镜到底的起点：格子的位置和缩略图比例登记给转场控制器，格子离开屏幕时注销。
    LaunchedEffect(bitmap, heroKey) {
        if (bitmap != null) hero.anchors.reportAspect(heroKey, bitmap.width.toFloat() / bitmap.height)
    }
    DisposableEffect(heroKey) {
        onDispose { hero.anchors.forget(heroKey) }
    }

    val badge = buildList {
        if (flavor.hasMotion) add(stringResource(R.string.badge_live))
        if (flavor.hasHdr) add(stringResource(R.string.badge_hdr))
    }.joinToString(" · ")
    // 来源：vivo 拍的，还是已经转成公版的
    val source = when {
        flavor.isVivo -> stringResource(R.string.badge_vivo)
        flavor.isStandard -> stringResource(R.string.badge_standard)
        else -> null
    }
    val description = listOfNotNull(item.item.name, badge.ifEmpty { null }, source).joinToString("，")
    val selectionText = stringResource(
        if (selected) R.string.gallery_selected_state else R.string.gallery_unselected_state,
    )
    val clickLabel = stringResource(
        if (selectionMode) R.string.gallery_click_select else R.string.gallery_click_open,
    )
    val longClickLabel = stringResource(R.string.gallery_long_click_label)
    val scale by animateFloatAsState(if (selected) 0.92f else 1f, label = "cellScale")

    Box(
        Modifier
            .aspectRatio(1f)
            .onGloballyPositioned { hero.anchors.reportBounds(heroKey, it.boundsInRoot()) }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(ThumbShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics {
                contentDescription = description
                this.selected = selected
                stateDescription = selectionText
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = clickLabel,
                onLongClickLabel = longClickLabel,
            ),
    ) {
        PhotoThumb(bitmap = bitmap, contentDescription = null, modifier = Modifier.fillMaxSize())
        if (badge.isNotEmpty()) {
            TagPill(badge, modifier = Modifier.align(Alignment.TopStart).padding(5.dp))
        }
        if (source != null) {
            TagPill(source, modifier = Modifier.align(Alignment.BottomStart).padding(5.dp))
        }
        if (selected) {
            Box(
                Modifier
                    .matchParentSize()
                    .border(3.dp, MaterialTheme.colorScheme.primary, ThumbShape),
            )
        }
        if (selectionMode) {
            SelectionMark(
                selected = selected,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp),
            )
        }
    }
}

/** 多选时的角标：选中是实心对勾，未选是空心圆。 */
@Composable
private fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    if (selected) {
        Box(
            modifier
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
    } else {
        Box(
            modifier
                .size(22.dp)
                .background(Color.Black.copy(alpha = 0.35f), CircleShape)
                .border(2.dp, Color.White, CircleShape),
        )
    }
}

// ---------- 多选底栏 ----------

/** 多选时的底栏：选了多少、能转多少写清楚，转换按钮只转能转的。 */
@Composable
private fun SelectionBar(
    selectedCount: Int,
    convertibleCount: Int,
    visibleConvertibleCount: Int,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    onConvert: () -> Unit,
) {
    val haptics = rememberHaptics()
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(
                stringResource(R.string.selection_summary, selectedCount, convertibleCount),
                style = MaterialTheme.typography.titleSmall,
            )
            if (selectedCount > convertibleCount) {
                Text(
                    stringResource(R.string.selection_some_skipped, selectedCount - convertibleCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        haptics.click()
                        onSelectAll()
                    },
                    // 还有没选的可转照片时才有用：选中的全是不可转的照片也不能把它禁用。
                    enabled = visibleConvertibleCount > 0 && convertibleCount < visibleConvertibleCount,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.selection_select_convertible), maxLines = 1)
                }
                IconButton(
                    onClick = {
                        haptics.click()
                        onCancel()
                    },
                ) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.selection_cancel),
                    )
                }
                Button(
                    onClick = onConvert,
                    enabled = convertibleCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(R.string.convert_n, convertibleCount),
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ---------- 转换进度 ----------

/** 转换进行中：一条进度 + 停止。 */
@Composable
private fun QueueStrip(queue: QueueState, onStop: () -> Unit) {
    val haptics = rememberHaptics()
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.queue_running, queue.done, queue.total),
                    style = MaterialTheme.typography.labelLarge,
                )
                LinearProgressIndicator(
                    progress = { queue.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = {
                    haptics.click()
                    onStop()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.queue_stop))
            }
        }
    }
}

/** 上次转换被中断：一条提示 + 继续 / 放弃。 */
@Composable
private fun InterruptedStrip(count: Int, onResume: () -> Unit, onDiscard: () -> Unit) {
    val haptics = rememberHaptics()
    NoticeBanner(
        iconRes = R.drawable.ic_warning,
        text = stringResource(R.string.gallery_interrupted, count),
        tone = NoticeTone.WARN,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        TextButton(
            onClick = {
                haptics.click()
                onResume()
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.gallery_resume))
        }
        TextButton(
            onClick = {
                haptics.reject()
                onDiscard()
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.gallery_discard))
        }
    }
}

/** 上一批转完了：结果摘要（通知里也有），可以直接去看记录。 */
@Composable
private fun LastRunStrip(queue: QueueState, onView: () -> Unit, onDismiss: () -> Unit) {
    val haptics = rememberHaptics()
    val text = when {
        queue.cancelled > 0 -> stringResource(R.string.queue_last_cancelled, queue.ok, queue.cancelled)
        queue.failed == 0 -> stringResource(R.string.queue_last_ok, queue.ok)
        queue.ok == 0 -> stringResource(R.string.queue_last_failed, queue.failed)
        else -> stringResource(R.string.queue_last_mixed, queue.ok, queue.failed)
    }
    val hasFailure = queue.failed > 0
    Surface(
        color = if (hasFailure) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (hasFailure) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (hasFailure) R.drawable.ic_warning else R.drawable.ic_check_circle),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onView, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.gallery_view_history))
            }
            IconButton(
                onClick = {
                    haptics.click()
                    onDismiss()
                },
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.queue_dismiss),
                )
            }
        }
    }
}

@Composable
private fun ImportProgressStrip(done: Int, total: Int) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Text(
            stringResource(R.string.import_progress, done, total),
            style = MaterialTheme.typography.labelLarge,
        )
        LinearProgressIndicator(
            progress = { if (total > 0) done.toFloat() / total else 0f },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}

// ---------- 权限说明、导入 ----------

@Composable
private fun ImagePermissionDialog(onDismiss: () -> Unit, onContinue: () -> Unit) {
    val haptics = rememberHaptics()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gallery_permission_dialog_title)) },
        text = { Text(stringResource(R.string.gallery_permission_dialog_desc)) },
        confirmButton = {
            TextButton(onClick = onContinue, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.gallery_permission_continue))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.click()
                    onDismiss()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun VideoPermissionDialog(onDismiss: () -> Unit, onContinue: () -> Unit) {
    val haptics = rememberHaptics()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gallery_permission_video_dialog_title)) },
        text = { Text(stringResource(R.string.gallery_permission_video_dialog_desc)) },
        confirmButton = {
            TextButton(onClick = onContinue, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.gallery_permission_continue))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.click()
                    onDismiss()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** 导入入口：从系统照片选择器或文件选择器选文件，都不需要相册权限。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(onDismiss: () -> Unit, onPicker: () -> Unit, onDocuments: () -> Unit) {
    val haptics = rememberHaptics()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(stringResource(R.string.import_choose_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.import_choose_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            ImportOption(
                iconRes = R.drawable.ic_gallery,
                title = stringResource(R.string.import_from_picker),
                onClick = {
                    haptics.click()
                    onPicker()
                },
            )
            Spacer(Modifier.height(8.dp))
            ImportOption(
                iconRes = R.drawable.ic_folder,
                title = stringResource(R.string.import_from_documents),
                onClick = {
                    haptics.click()
                    onDocuments()
                },
            )
        }
    }
}

@Composable
private fun ImportOption(iconRes: Int, title: String, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .heightIn(min = 60.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(14.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        }
    }
}

/** 权限说明页：进相册但没有图片权限时显示，不自动弹系统授权框。 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PermissionIntro(
    canAsk: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onImport: () -> Unit,
) {
    val haptics = rememberHaptics()
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(expressiveBlobShape())
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_gallery),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(R.string.gallery_permission_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.gallery_permission_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!canAsk) {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.gallery_permission_cooldown_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                haptics.click()
                if (canAsk) onGrant() else onOpenSettings()
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(
                stringResource(
                    if (canAsk) R.string.gallery_permission_grant else R.string.gallery_permission_open_settings,
                ),
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                haptics.click()
                onImport()
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(
                stringResource(R.string.import_permission_button),
                maxLines = 2,
                textAlign = TextAlign.Center,
            )
        }
    }
}
