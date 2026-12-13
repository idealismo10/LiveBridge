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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import com.livebridge.core.Target
import com.livebridge.hdr.GalleryFilter
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.platform.ThumbnailLoader
import com.livebridge.hdr.ui.theme.expressiveBlobShape

/** 相册页：扫描 → 筛选 → 多选 → 转换。 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GalleryScreen(
    viewModel: MainViewModel,
    onOpenDetail: (GalleryItem) -> Unit,
    onOpenTasks: () -> Unit,
) {
    val context = LocalContext.current
    val items by viewModel.items.collectAsState()
    val scanning by viewModel.scanning.collectAsState()
    val progress by viewModel.scanProgress.collectAsState()
    val error by viewModel.scanError.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val selected by viewModel.selected.collectAsState()

    var granted by remember { mutableStateOf(hasGalleryPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted = hasGalleryPermission(context) }

    LaunchedEffect(granted) {
        if (granted) viewModel.scan()
    }

    if (!granted) {
        PermissionRequest(onRequest = { permissionLauncher.launch(requiredGalleryPermissions()) })
        return
    }

    val visible = remember(items, filter) { items.filter { filter.matches(it) } }
    val convertible = remember(visible) { visible.filter { it.item.canConvert } }
    val selectedItems = remember(items, selected) { items.filter { it.key in selected } }
    val selectedConvertible = remember(selectedItems) { selectedItems.filter { it.item.canConvert } }
    var targetName by rememberSaveable { mutableStateOf(Target.MOTION_PHOTO.name) }
    val target = remember(targetName) { runCatching { Target.valueOf(targetName) }.getOrDefault(Target.MOTION_PHOTO) }

    val convertNow = {
        val source = if (selected.isNotEmpty()) selectedConvertible else convertible
        if (source.isNotEmpty()) {
            viewModel.startConversion(source.map { it.item }, target)
            viewModel.clearSelection()
            onOpenTasks()
        }
    }

    Scaffold(
        bottomBar = {
            if (items.isNotEmpty()) {
                ConvertBar(
                    count = if (selected.isNotEmpty()) selectedConvertible.size else convertible.size,
                    enabled = if (selected.isNotEmpty()) selectedConvertible.isNotEmpty() else convertible.isNotEmpty(),
                    target = target,
                    onTargetChange = { targetName = it.name },
                    onConvert = { convertNow() },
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
                title = stringResource(R.string.gallery_title),
                status = statusText(scanning, items.size, items.count { it.item.canConvert }, progress),
                scanning = scanning,
                onScan = viewModel::scan,
            )
            if (error != null) {
                ErrorBanner(message = stringResource(R.string.gallery_error, error.orEmpty()))
            }
            FilterRow(current = filter, onSelect = viewModel::setFilter)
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

                if (selected.isNotEmpty()) {
                    SelectionToolbar(
                        selectedCount = selectedConvertible.size,
                        onSelectAll = { viewModel.selectAll(visible) },
                        onConvert = { convertNow() },
                        onCancel = viewModel::clearSelection,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp),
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
private fun GalleryHeader(title: String, status: String, scanning: Boolean, onScan: () -> Unit) {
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
            Text(title, style = MaterialTheme.typography.headlineMedium)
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

@Composable
private fun FilterRow(current: GalleryFilter, onSelect: (GalleryFilter) -> Unit) {
    val filters = GalleryFilter.entries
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
    val skipped = item.item.skip != null
    val dim = if (skipped) 0.4f else 1f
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
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(dim),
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
            if (item.item.flavor.hasMotion) BadgePill(R.drawable.ic_motion, stringResource(R.string.badge_live))
            if (item.item.flavor.hasHdr) BadgePill(R.drawable.ic_hdr, stringResource(R.string.badge_hdr))
        }

        val skip = item.item.skip
        if (skip != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                Text(
                    skip.text,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SelectionToolbar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onConvert: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HorizontalFloatingToolbar(
        expanded = true,
        modifier = modifier,
        leadingContent = {
            Text(
                stringResource(R.string.selected_n, selectedCount),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        },
    ) {
        IconButton(onClick = onSelectAll) {
            Icon(
                painterResource(R.drawable.ic_select_all),
                contentDescription = stringResource(R.string.action_select_all),
            )
        }
        Button(onClick = onConvert, enabled = selectedCount > 0) {
            Icon(painterResource(R.drawable.ic_convert), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_convert), maxLines = 1)
        }
        IconButton(onClick = onCancel) {
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.action_cancel),
            )
        }
    }
}

@Composable
private fun ConvertBar(
    count: Int,
    enabled: Boolean,
    target: Target,
    onTargetChange: (Target) -> Unit,
    onConvert: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(
                stringResource(R.string.target_label, target.label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            SplitButtonLayout(
                modifier = Modifier.fillMaxWidth(),
                leadingButton = {
                    SplitButtonDefaults.LeadingButton(onClick = onConvert, enabled = enabled) {
                        Icon(
                            painterResource(R.drawable.ic_convert),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.convert_n, count), maxLines = 1)
                    }
                },
                trailingButton = {
                    Box {
                        SplitButtonDefaults.TrailingButton(
                            onClick = { menu = true },
                            enabled = enabled,
                        ) {
                            Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            Target.entries.filter { it != Target.VIVO_PAIR }.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        menu = false
                                        onTargetChange(option)
                                    },
                                )
                            }
                        }
                    }
                },
            )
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
            painterResource(R.drawable.ic_add_photo),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.permission_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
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
