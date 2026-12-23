package com.livebridge.hdr.ui.gallery

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.livebridge.hdr.data.GalleryAccess
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.data.GallerySort
import com.livebridge.hdr.data.MediaImporter
import com.livebridge.hdr.data.ForwardTarget
import com.livebridge.hdr.data.sorted
import com.livebridge.hdr.platform.ThumbnailLoader
import com.livebridge.hdr.ui.rememberHaptics
import com.livebridge.hdr.ui.theme.expressiveBlobShape
import kotlinx.coroutines.launch

/**
 * 相册页：扫描 → 选方向 → 筛选 → 多选 → 转换。
 *
 * 权限按「用到时才申请」来走：进来先说明为什么要读相册，用户点「授权」→ 说明弹窗 →
 * 只申请图片权限这一个；拿到完整图片权限后，需要的话再走一遍同样的流程申请视频权限，
 * 视频权限被拒也不拦着扫描，只在页面顶部提示。Android 14+ 选了「仅允许部分照片」也照常扫描。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GalleryScreen(viewModel: MainViewModel, onOpenDetail: (GalleryItem) -> Unit) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val items by viewModel.items.collectAsState()
    val scanning by viewModel.scanning.collectAsState()
    val progress by viewModel.scanProgress.collectAsState()
    val error by viewModel.scanError.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val sharedKeys by viewModel.sharedKeys.collectAsState()
    val selected by viewModel.selected.collectAsState()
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
    // 顶部菜单（方向 / 公版目标 / 筛选 / 排序）默认收起，只留一行摘要，把空间让给缩略图
    var optionsExpanded by rememberSaveable { mutableStateOf(false) }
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
                    append(context.getString(R.string.import_done, result.imported))
                } else {
                    append(result.message ?: context.getString(R.string.import_failed_toast))
                }
                if (result.failed > 0 && result.imported > 0) {
                    append(" · ")
                    append(context.getString(R.string.import_failed_some, result.failed))
                }
                if (result.skipped > 0) {
                    append(" · ")
                    append(context.getString(R.string.import_skipped_some, result.skipped))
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

    if (access == PhotoAccess.NONE && items.isEmpty()) {
        PermissionIntro(
            canAsk = canAskImage,
            onGrant = { showImageDialog = true },
            onOpenSettings = { openAppSettings(context) },
            onImport = { showImportChooser = true },
        )
        if (showImageDialog) {
            AlertDialog(
                onDismissRequest = { showImageDialog = false },
                title = { Text(stringResource(R.string.gallery_permission_dialog_title)) },
                text = { Text(stringResource(R.string.gallery_permission_dialog_desc)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showImageDialog = false
                            imagePermissionLauncher.launch(imagePermission)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.gallery_permission_continue)) }
                },
                dismissButton = {
                    TextButton(
                        onClick = { haptics.click(); showImageDialog = false },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
        if (showImportChooser) {
            ImportChoiceDialog(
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
        return
    }

    val visible = remember(items, filter, settings, sharedKeys) {
        settings.sort.sorted(items.filter { filter.matches(it, settings, sharedKeys) })
    }
    val selectedItems = remember(items, selected) { items.filter { it.key in selected } }
    val selectedConvertible = remember(selectedItems, settings) {
        selectedItems.filter { settings.targetFor(it.item) != null }
    }
    val convertibleTotal = remember(items, settings) { items.count { settings.targetFor(it.item) != null } }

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
        AlertDialog(
            onDismissRequest = { showVideoDialog = false },
            title = { Text(stringResource(R.string.gallery_permission_video_dialog_title)) },
            text = { Text(stringResource(R.string.gallery_permission_video_dialog_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.click()
                        showVideoDialog = false
                        videoPermission?.let { videoPermissionLauncher.launch(it) }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.gallery_permission_continue)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { haptics.click(); showVideoDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (showImageDialog) {
        AlertDialog(
            onDismissRequest = { showImageDialog = false },
            title = { Text(stringResource(R.string.gallery_permission_dialog_title)) },
            text = { Text(stringResource(R.string.gallery_permission_dialog_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.click()
                        showImageDialog = false
                        imagePermissionLauncher.launch(imagePermission)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.gallery_permission_continue)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { haptics.click(); showImageDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (showImportChooser) {
        ImportChoiceDialog(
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

    Scaffold(
        bottomBar = {
            if (selected.isNotEmpty()) {
                SelectionBar(
                    selectedCount = selected.size,
                    convertibleCount = selectedConvertible.size,
                    onSelectAll = { viewModel.selectAll(visible) },
                    onClear = viewModel::clearSelection,
                    onConvert = startConvert,
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            GalleryHeader(
                status = statusText(scanning, items.size, convertibleTotal, progress),
                scanning = scanning,
                importing = importing,
                onImport = { showImportChooser = true },
                onScan = { viewModel.scan(currentScanAccess()) },
            )
            if (access == PhotoAccess.NONE) {
                ImportOnlyBanner(
                    canAsk = canAskImage,
                    onGrant = { showImageDialog = true },
                    onOpenSettings = { openAppSettings(context) },
                )
            }
            if (access == PhotoAccess.PARTIAL) {
                PartialAccessBanner(
                    onManage = { reselectLauncher.launch(imagePermission) },
                    onOpenSettings = { openAppSettings(context) },
                )
            }
            // 部分授权时照片和视频都由用户的选择决定，不存在「单独缺视频权限」，不显示这条
            if (access == PhotoAccess.FULL && videoPermission != null && !hasVideo) {
                VideoMissingBanner(
                    // 视频说明弹窗只在刚拿到图片权限时自动弹一次；老用户可以在这里主动点「授权」
                    canAsk = canAskVideo,
                    onAsk = { showVideoDialog = true },
                    onOpenSettings = { openAppSettings(context) },
                )
            }
            GalleryOptions(
                expanded = optionsExpanded,
                onToggle = { optionsExpanded = !optionsExpanded },
                direction = direction,
                forwardTarget = settings.forwardTarget,
                filter = filter,
                sort = settings.sort,
                showShared = sharedKeys.isNotEmpty(),
                onChangeDirection = viewModel::setDirection,
                onChangeForwardTarget = viewModel::setForwardTarget,
                onSelectFilter = viewModel::setFilter,
                onChangeSort = { sort -> viewModel.updateSettings { it.copy(sort = sort) } },
            )
            if (error != null) {
                ErrorBanner(message = stringResource(R.string.gallery_error, error.orEmpty()))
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
                LastRunStrip(queue = queue, onDismiss = ConvertManager::clearFinished)
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    items.isEmpty() && scanning -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LoadingIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.scanning_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.empty_album),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(32.dp),
                        )
                    }

                    visible.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.empty_filter),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    else -> GalleryGrid(
                        items = visible,
                        selected = selected,
                        multiSelect = selected.isNotEmpty(),
                        onClick = { item ->
                            haptics.click()
                            if (selected.isEmpty()) onOpenDetail(item) else viewModel.toggleSelection(item.key)
                        },
                        onLongClick = { item ->
                            haptics.longPress()
                            viewModel.toggleSelection(item.key)
                        },
                    )
                }
            }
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GalleryHeader(
    status: String,
    scanning: Boolean,
    importing: Boolean,
    onImport: () -> Unit,
    onScan: () -> Unit,
) {
    val haptics = rememberHaptics()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(expressiveBlobShape())
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_gallery),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            // 标题：窄宽度下自动缩小字号，不折行、不截断（大字体时也放得下）
            BasicText(
                text = stringResource(R.string.gallery_title),
                // BasicText 不读 LocalContentColor，style 里没给颜色就是黑色，深色模式下会看不见
                style = MaterialTheme.typography.headlineMedium.copy(color = MaterialTheme.colorScheme.onBackground),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 16.sp,
                    maxFontSize = MaterialTheme.typography.headlineMedium.fontSize,
                    stepSize = 1.sp,
                ),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    haptics.click()
                    onImport()
                },
                enabled = !importing,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add_photo),
                    contentDescription = stringResource(R.string.import_action),
                )
            }
            Spacer(Modifier.width(4.dp))
            FilledTonalButton(
                onClick = {
                    haptics.click()
                    onScan()
                },
                enabled = !scanning && !importing,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(painterResource(R.drawable.ic_scan), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.gallery_scan), maxLines = 1)
            }
        }
        // 状态单独占一行（整行宽），大字体时自然折行，不会把最后一个字挤到下一行
        Row(
            Modifier.padding(start = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (scanning) {
                LoadingIndicator(Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 未授权相册：只显示导入的照片，提供授权入口。 */
@Composable
private fun ImportOnlyBanner(canAsk: Boolean, onGrant: () -> Unit, onOpenSettings: () -> Unit) {
    val haptics = rememberHaptics()
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.import_scan_banner),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    haptics.click()
                    if (canAsk) onGrant() else onOpenSettings()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    if (canAsk) stringResource(R.string.import_scan_grant) else stringResource(R.string.gallery_go_settings),
                    maxLines = 2,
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

@Composable
private fun ImportChoiceDialog(onDismiss: () -> Unit, onPicker: () -> Unit, onDocuments: () -> Unit) {
    val haptics = rememberHaptics()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_choose_title)) },
        text = { Text(stringResource(R.string.import_choose_desc)) },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        haptics.click()
                        onDocuments()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.import_from_documents), maxLines = 2)
                }
                TextButton(
                    onClick = {
                        haptics.click()
                        onPicker()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.import_from_picker), maxLines = 2)
                }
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
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** 常驻的转换方向开关：拨一次就定，下次打开还是它。 */
@Composable
private fun DirectionSwitch(direction: Direction, onChange: (Direction) -> Unit) {
    val haptics = rememberHaptics()
    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        val entries = Direction.entries
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = direction == entry,
                    onClick = {
                        haptics.click()
                        onChange(entry)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, entries.size),
                    icon = {},
                    modifier = Modifier.heightIn(min = 48.dp),
                    label = {
                        Text(
                            entry.label,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                        )
                    },
                )
            }
        }
        Text(
            stringResource(
                if (direction == Direction.VIVO_TO_STANDARD) R.string.direction_forward_hint else R.string.direction_reverse_hint,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )
    }
}

/**
 * 相册页顶部的选项菜单：方向 / 公版目标 / 筛选 / 排序。
 * 默认收起成一行当前选择，点一下展开完整控件；再点收起，减少对缩略图操作的遮挡。
 */
@Composable
private fun GalleryOptions(
    expanded: Boolean,
    onToggle: () -> Unit,
    direction: Direction,
    forwardTarget: ForwardTarget,
    filter: GalleryFilter,
    sort: GallerySort,
    showShared: Boolean,
    onChangeDirection: (Direction) -> Unit,
    onChangeForwardTarget: (ForwardTarget) -> Unit,
    onSelectFilter: (GalleryFilter) -> Unit,
    onChangeSort: (GallerySort) -> Unit,
) {
    val haptics = rememberHaptics()
    val filterLabel = stringResource(filter.labelRes)
    val sortLabel = stringResource(sort.labelRes())
    val summary = buildList {
        add(direction.label)
        if (direction == Direction.VIVO_TO_STANDARD && forwardTarget != ForwardTarget.AUTO) {
            add(forwardTarget.label)
        }
        add(filterLabel)
        add(sortLabel)
    }.joinToString(" · ")
    val stateText = stringResource(
        if (expanded) R.string.gallery_options_expanded else R.string.gallery_options_collapsed,
    )
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
            TextButton(
                onClick = {
                    haptics.click()
                    onToggle()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { stateDescription = stateText },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    summary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(if (expanded) 180f else 0f),
                )
            }
        }
        if (expanded) {
            DirectionSwitch(direction = direction, onChange = onChangeDirection)
            if (direction == Direction.VIVO_TO_STANDARD) {
                TargetRow(current = forwardTarget, onChange = onChangeForwardTarget)
            }
            FilterRow(
                current = filter,
                direction = direction,
                showShared = showShared,
                onSelect = onSelectFilter,
            )
            SortRow(current = sort, onChange = onChangeSort)
        }
    }
}

@Composable
private fun FilterRow(
    current: GalleryFilter,
    direction: Direction,
    showShared: Boolean,
    onSelect: (GalleryFilter) -> Unit,
) {
    val haptics = rememberHaptics()
    // HDR 只能单向，反向时没有「HDR」这个筛选项
    val filters = GalleryFilter.entries.filter {
        (it != GalleryFilter.HDR || direction == Direction.VIVO_TO_STANDARD) &&
            (it != GalleryFilter.SHARED || showShared)
    }
    SingleChoiceSegmentedButtonRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        filters.forEachIndexed { index, filter ->
            SegmentedButton(
                selected = current == filter,
                onClick = {
                    haptics.click()
                    onSelect(filter)
                },
                shape = SegmentedButtonDefaults.itemShape(index, filters.size),
                icon = {},
                modifier = Modifier.heightIn(min = 48.dp),
                label = {
                    Text(
                        stringResource(filter.labelRes),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun TargetRow(current: ForwardTarget, onChange: (ForwardTarget) -> Unit) {
    val haptics = rememberHaptics()
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.gallery_forward_target),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            TextButton(
                onClick = {
                    haptics.click()
                    expanded = true
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    current.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                ForwardTarget.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        leadingIcon = {
                            if (option == current) {
                                Icon(
                                    painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Spacer(Modifier.size(18.dp))
                            }
                        },
                        onClick = {
                            haptics.click()
                            expanded = false
                            onChange(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SortRow(current: GallerySort, onChange: (GallerySort) -> Unit) {
    val haptics = rememberHaptics()
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.gallery_sort),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Box {
            TextButton(
                onClick = {
                    haptics.click()
                    expanded = true
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    stringResource(current.labelRes()),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                GallerySort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(stringResource(option.labelRes())) },
                        leadingIcon = {
                            if (option == current) {
                                Icon(
                                    painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Spacer(Modifier.size(18.dp))
                            }
                        },
                        onClick = {
                            haptics.click()
                            expanded = false
                            onChange(option)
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

@Composable
private fun ErrorBanner(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_error), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 部分授权提示条：只显示用户授权的那部分照片，可去重新选择或改完整授权。 */
@Composable
private fun PartialAccessBanner(onManage: () -> Unit, onOpenSettings: () -> Unit) {
    val haptics = rememberHaptics()
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.gallery_partial_hint), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        haptics.click()
                        onManage()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.gallery_manage_photos))
                }
                TextButton(
                    onClick = {
                        haptics.click()
                        onOpenSettings()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.gallery_go_settings))
                }
            }
        }
    }
}

/** 没有视频权限的提示条：不拦着扫描，只是实况照片配不了对。 */
@Composable
private fun VideoMissingBanner(canAsk: Boolean, onAsk: () -> Unit, onOpenSettings: () -> Unit) {
    val haptics = rememberHaptics()
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.gallery_no_video_hint),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (canAsk) {
                TextButton(
                    onClick = {
                        haptics.click()
                        onAsk()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.gallery_permission_grant))
                }
            }
            TextButton(
                onClick = {
                    haptics.click()
                    onOpenSettings()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.gallery_go_settings))
            }
        }
    }
}

/** 上次转换被中断：一条提示 + 继续 / 放弃。 */
@Composable
private fun InterruptedStrip(count: Int, onResume: () -> Unit, onDiscard: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.gallery_interrupted, count),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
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

/** 转换进行中：一条进度 + 停止。 */
@Composable
private fun QueueStrip(queue: QueueState, onStop: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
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
                    .padding(top = 4.dp),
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

/** 上一批转完了：结果摘要（通知里也有），点「知道了」收掉。 */
@Composable
private fun LastRunStrip(queue: QueueState, onDismiss: () -> Unit) {
    val haptics = rememberHaptics()
    val text = when {
        queue.cancelled > 0 -> stringResource(R.string.queue_last_cancelled, queue.ok, queue.cancelled)
        queue.failed == 0 -> stringResource(R.string.queue_last_ok, queue.ok)
        queue.ok == 0 -> stringResource(R.string.queue_last_failed, queue.failed)
        else -> stringResource(R.string.queue_last_mixed, queue.ok, queue.failed)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(
                onClick = {
                    haptics.click()
                    onDismiss()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
            Text(stringResource(R.string.queue_dismiss))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGrid(
    items: List<GalleryItem>,
    selected: Set<String>,
    multiSelect: Boolean,
    onClick: (GalleryItem) -> Unit,
    onLongClick: (GalleryItem) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 106.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items, key = { it.key }) { item ->
            GalleryCell(
                item = item,
                selected = item.key in selected,
                multiSelect = multiSelect,
                onClick = { onClick(item) },
                onLongClick = { onLongClick(item) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryCell(
    item: GalleryItem,
    selected: Boolean,
    multiSelect: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    var bitmap by remember(item.key) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.key) {
        bitmap = ThumbnailLoader.load(context, item.uri, item.item.file, 256)
    }
    val flavor = item.item.flavor
    val selectionText = if (selected) stringResource(R.string.gallery_selected_state) else stringResource(R.string.gallery_unselected_state)
    val clickLabel = if (multiSelect) stringResource(R.string.gallery_click_select) else stringResource(R.string.gallery_click_open)
    val longClickLabel = stringResource(R.string.gallery_long_click_label)
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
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
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_photo),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(28.dp),
            )
        }

        Row(
            Modifier
                .align(Alignment.TopStart)
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (flavor.hasMotion) BadgePill(R.drawable.ic_motion, stringResource(R.string.badge_live))
            if (flavor.hasHdr) BadgePill(R.drawable.ic_hdr, stringResource(R.string.badge_hdr))
        }

        // 来源：vivo 拍的，还是已经转成公版的
        val source = when {
            flavor.isVivo -> stringResource(R.string.badge_vivo)
            flavor.isStandard -> stringResource(R.string.badge_standard)
            else -> null
        }
        if (source != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp),
            ) {
                Text(
                    source,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        if (selected) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            )
            Icon(
                painter = painterResource(R.drawable.ic_check_circle),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(22.dp),
            )
        }
    }
}

@Composable
private fun BadgePill(iconRes: Int, text: String) {
    Surface(
        color = Color.Black.copy(alpha = 0.55f),
        contentColor = Color.White,
        shape = CircleShape,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(2.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/** 多选时的底栏：选了多少、能转多少写清楚，转换按钮只转能转的。 */
@Composable
private fun SelectionBar(
    selectedCount: Int,
    convertibleCount: Int,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onConvert: () -> Unit,
) {
    val haptics = rememberHaptics()
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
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
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        haptics.click()
                        onSelectAll()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_select_all), maxLines = 2)
                }
                OutlinedButton(
                    onClick = {
                        haptics.click()
                        onClear()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel), maxLines = 2)
                }
                Button(
                    onClick = onConvert,
                    enabled = convertibleCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_convert), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.convert_n, convertibleCount), maxLines = 2)
                }
            }
        }
    }
}

/** 权限说明页：进相册但没有图片权限时显示，不自动弹系统授权框。 */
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
            .safeDrawingPadding()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_add_photo),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.gallery_permission_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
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
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                haptics.click()
                if (canAsk) onGrant() else onOpenSettings()
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                if (canAsk) stringResource(R.string.gallery_permission_grant) else stringResource(R.string.gallery_permission_open_settings),
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                haptics.click()
                onImport()
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                stringResource(R.string.import_permission_button),
                maxLines = 2,
                textAlign = TextAlign.Center,
            )
        }
    }
}
