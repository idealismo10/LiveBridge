package com.livebridge.hdr.ui.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.livebridge.hdr.GalleryFilter
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.convert.ConvertManager
import com.livebridge.hdr.convert.QueueState
import com.livebridge.hdr.data.Direction
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.platform.ThumbnailLoader
import com.livebridge.hdr.ui.theme.expressiveBlobShape

/**
 * 相册页：扫描 → 选方向 → 筛选 → 多选 → 转换。
 *
 * 转换方向是顶部的常驻开关，记住上次的选择；每张照片转成什么由方向和它的形态决定，
 * 不用再手选目标格式。没选照片时底部没有转换按钮——整册批量是「筛可转 → 全选 → 转换」。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GalleryScreen(viewModel: MainViewModel, onOpenDetail: (GalleryItem) -> Unit) {
    val context = LocalContext.current
    val items by viewModel.items.collectAsState()
    val scanning by viewModel.scanning.collectAsState()
    val progress by viewModel.scanProgress.collectAsState()
    val error by viewModel.scanError.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val selected by viewModel.selected.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val queue by ConvertManager.state.collectAsState()
    val direction = settings.direction

    var granted by remember { mutableStateOf(hasGalleryPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted = hasGalleryPermission(context) }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(granted) {
        if (granted) viewModel.scan()
    }

    if (!granted) {
        PermissionRequest(onRequest = { permissionLauncher.launch(requiredGalleryPermissions()) })
        return
    }

    val visible = remember(items, filter, direction) { items.filter { filter.matches(it, settings) } }
    val selectedItems = remember(items, selected) { items.filter { it.key in selected } }
    val selectedConvertible = remember(selectedItems, direction) {
        selectedItems.filter { settings.targetFor(it.item) != null }
    }
    val convertibleTotal = remember(items, direction) { items.count { settings.targetFor(it.item) != null } }

    val startConvert = {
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
                onScan = viewModel::scan,
            )
            DirectionSwitch(direction = direction, onChange = viewModel::setDirection)
            FilterRow(current = filter, direction = direction, onSelect = viewModel::setFilter)
            if (error != null) {
                ErrorBanner(message = stringResource(R.string.gallery_error, error.orEmpty()))
            }
            if (queue.running) {
                QueueStrip(queue = queue, onStop = ConvertManager::stop)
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
                        onClick = { item ->
                            if (selected.isEmpty()) onOpenDetail(item) else viewModel.toggleSelection(item.key)
                        },
                        onLongClick = { item -> viewModel.toggleSelection(item.key) },
                    )
                }
            }
        }
    }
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
private fun GalleryHeader(status: String, scanning: Boolean, onScan: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.gallery_title), style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (scanning) {
                    LoadingIndicator(Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(onClick = onScan, enabled = !scanning) {
            Icon(painterResource(R.drawable.ic_scan), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.gallery_scan), maxLines = 1)
        }
    }
}

/** 常驻的转换方向开关：拨一次就定，下次打开还是它。 */
@Composable
private fun DirectionSwitch(direction: Direction, onChange: (Direction) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        val entries = Direction.entries
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = direction == entry,
                    onClick = { onChange(entry) },
                    shape = SegmentedButtonDefaults.itemShape(index, entries.size),
                    icon = {},
                    modifier = Modifier.height(44.dp),
                    label = {
                        Text(
                            entry.label,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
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

@Composable
private fun FilterRow(current: GalleryFilter, direction: Direction, onSelect: (GalleryFilter) -> Unit) {
    // HDR 只能单向，反向时没有「HDR」这个筛选项
    val filters = GalleryFilter.entries.filter { it != GalleryFilter.HDR || direction == Direction.VIVO_TO_STANDARD }
    SingleChoiceSegmentedButtonRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        filters.forEachIndexed { index, filter ->
            SegmentedButton(
                selected = current == filter,
                onClick = { onSelect(filter) },
                shape = SegmentedButtonDefaults.itemShape(index, filters.size),
                icon = {},
                label = {
                    Text(
                        stringResource(filter.labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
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

/** 转换进行中：一条进度 + 停止。 */
@Composable
private fun QueueStrip(queue: QueueState, onStop: () -> Unit) {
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
        TextButton(onClick = onStop) { Text(stringResource(R.string.queue_stop)) }
    }
}

/** 上一批转完了：结果摘要（通知里也有），点「知道了」收掉。 */
@Composable
private fun LastRunStrip(queue: QueueState, onDismiss: () -> Unit) {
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
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.queue_dismiss)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGrid(
    items: List<GalleryItem>,
    selected: Set<String>,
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
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    var bitmap by remember(item.key) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.key) {
        bitmap = ThumbnailLoader.load(context, item.uri, item.item.file, 256)
    }
    val flavor = item.item.flavor
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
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
                OutlinedButton(onClick = onSelectAll) {
                    Text(stringResource(R.string.action_select_all), maxLines = 1)
                }
                OutlinedButton(onClick = onClear) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1)
                }
                Button(
                    onClick = onConvert,
                    enabled = convertibleCount > 0,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(painterResource(R.drawable.ic_convert), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.convert_n, convertibleCount), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun PermissionRequest(onRequest: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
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
        Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.permission_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRequest) {
            Text(stringResource(R.string.permission_grant))
        }
    }
}

private fun requiredGalleryPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
} else {
    @Suppress("DEPRECATION")
    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun hasGalleryPermission(context: Context): Boolean = requiredGalleryPermissions().all { permission ->
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
