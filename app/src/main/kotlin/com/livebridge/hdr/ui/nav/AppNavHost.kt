package com.livebridge.hdr.ui.nav

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.GalleryAccess
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.data.HistoryEntry
import com.livebridge.hdr.data.MediaImporter
import com.livebridge.hdr.data.ShareInbox
import com.livebridge.hdr.data.SharedMediaCompleter
import com.livebridge.hdr.data.SharedMediaResolver
import com.livebridge.hdr.platform.ShareDebug
import com.livebridge.hdr.ui.consent.ConsentScreen
import com.livebridge.hdr.ui.detail.DetailScreen
import com.livebridge.hdr.ui.gallery.GalleryPermission
import com.livebridge.hdr.ui.gallery.GalleryScreen
import com.livebridge.hdr.ui.gallery.PhotoAccess
import com.livebridge.hdr.ui.history.HistoryScreen
import com.livebridge.hdr.ui.history.OutputViewerScreen
import com.livebridge.hdr.ui.motion.rememberHeroController
import com.livebridge.hdr.ui.rememberHaptics
import com.livebridge.hdr.ui.settings.SettingsScreen
import com.livebridge.hdr.ui.share.InAppShareSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 底部/侧边导航的三个主页面。 */
enum class AppTab(@StringRes val labelRes: Int, @DrawableRes val iconRes: Int) {
    GALLERY(R.string.nav_gallery, R.drawable.ic_gallery),
    HISTORY(R.string.nav_history, R.drawable.ic_history),
    SETTINGS(R.string.nav_settings, R.drawable.ic_settings),
}

/**
 * 应用导航：NavigationSuiteScaffold 在小屏显示 NavigationBar、大屏自动换成侧边栏。
 *
 * 看图器（相册详情和记录里的输出预览）是盖在主界面上的全屏层，返回键先关它。
 * 一镜到底的转场控制器 [rememberHeroController] 也放在这一层：相册格子和记录格子
 * 登记起点，看图器量出预览区位置后在两者之间连续变形。
 *
 * 首启同意：未同意当前版本政策时只显示 [ConsentScreen]（全屏、不创建 ViewModel、不扫描），
 * 同意后照常显示主界面；设置页撤回同意后 StateFlow 变化会自动回到同意页。
 */
@Composable
fun AppNavHost() {
    val consentState by AppGraph.consent.state.collectAsState()
    if (!consentState.acceptedCurrent) {
        ConsentScreen()
        return
    }

    val viewModel = remember { MainViewModel() }
    val hero = rememberHeroController()
    // 相册网格的滚动位置放在这一层：切页签再回来不会回到顶部。
    val gridState = rememberLazyGridState()
    var tabName by rememberSaveable { mutableStateOf(AppTab.GALLERY.name) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var outputId by rememberSaveable { mutableStateOf<String?>(null) }
    // 打开时留一份快照：列表刷新、或者这条记录刚被删掉时，看图器不会突然消失。
    var detailSnapshot by remember { mutableStateOf<GalleryItem?>(null) }
    var outputSnapshot by remember { mutableStateOf<HistoryEntry?>(null) }
    val items by viewModel.items.collectAsState()
    val history by viewModel.history.collectAsState()
    val currentTab = runCatching { AppTab.valueOf(tabName) }.getOrDefault(AppTab.GALLERY)
    val detailItem = items.firstOrNull { it.key == detailKey } ?: detailSnapshot?.takeIf { it.key == detailKey }
    val outputEntry = history.firstOrNull { it.id == outputId } ?: outputSnapshot?.takeIf { it.id == outputId }
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val sharedUris by ShareInbox.uris.collectAsState()
    val sharePanel by viewModel.sharePanel.collectAsState()

    // 两个看图器都关掉了：转场状态也归零，免得下次打开时带着上一次的状态。
    LaunchedEffect(detailKey, outputId) {
        if (detailKey == null && outputId == null) hero.reset()
    }

    // 系统分享进来：先尝试补出同名 JPG/MP4，再导入到应用私有目录并重新扫描。
    LaunchedEffect(sharedUris) {
        if (sharedUris.isEmpty()) return@LaunchedEffect
        val batch = sharedUris
        ShareDebug.write(context, "share inbox batch=${batch.size} uris=$batch")
        tabName = AppTab.GALLERY.name
        detailKey = null
        outputId = null
        scope.launch {
            val resolved = withContext(Dispatchers.IO) { SharedMediaResolver.resolve(context, batch) }
            ShareDebug.write(context, "share resolved=${resolved.size} uris=$resolved")
            val result = MediaImporter.import(context, resolved)
            ShareDebug.write(
                context,
                "share import imported=${result.imported} skipped=${result.skipped} failed=${result.failed} " +
                    "files=${result.files.map { it.name }} message=${result.message}",
            )
            if (result.imported == 0) {
                Toast.makeText(
                    context,
                    result.message ?: resources.getString(R.string.share_import_failed),
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }
            Toast.makeText(context, resources.getString(R.string.import_done, result.imported), Toast.LENGTH_SHORT).show()
            val jpgPaths = result.files.filter {
                val name = it.name.lowercase()
                name.endsWith(".jpg") || name.endsWith(".jpeg")
            }.mapTo(HashSet()) { it.absolutePath }
            val access = when (GalleryPermission.photoAccess(context)) {
                PhotoAccess.FULL -> GalleryAccess.FULL
                PhotoAccess.PARTIAL -> GalleryAccess.PARTIAL
                PhotoAccess.NONE -> GalleryAccess.IMPORT_ONLY
            }
            if (jpgPaths.isEmpty()) {
                Toast.makeText(
                    context,
                    resources.getString(R.string.share_import_video_only, result.imported),
                    Toast.LENGTH_LONG,
                ).show()
                viewModel.scan(access)
            } else {
                viewModel.scan(access) { scanned ->
                    val keys = jpgPaths.filterTo(HashSet()) { path -> scanned.any { it.key == path } }
                    ShareDebug.write(
                        context,
                        "share scan scanned=${scanned.size} matchedJpg=${keys.size} total=${jpgPaths.size}",
                    )
                    if (keys.isNotEmpty()) {
                        scope.launch {
                            val copied = withContext(Dispatchers.IO) {
                                SharedMediaCompleter.completeFromScan(scanned, keys)
                            }
                            if (copied) {
                                viewModel.scan(access) { rescanned ->
                                    val keys2 = jpgPaths.filterTo(HashSet()) { path ->
                                        rescanned.any { it.key == path }
                                    }
                                    if (keys2.isNotEmpty()) viewModel.showShared(keys2)
                                }
                            } else {
                                viewModel.showShared(keys)
                            }
                        }
                    }
                }
            }
        }
        ShareInbox.remove(batch)
    }

    // 导航条适配：根布局不再整体避让系统栏（那会让导航条后面露出窗口底色）。
    // 状态栏 / 导航条的避让交给各页自己的 Scaffold 和 NavigationSuiteScaffold。
    Box(Modifier.fillMaxSize()) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                AppTab.entries.forEach { tab ->
                    item(
                        selected = currentTab == tab,
                        onClick = {
                            haptics.click()
                            tabName = tab.name
                        },
                        icon = { Icon(painterResource(tab.iconRes), contentDescription = null) },
                        label = { Text(androidx.compose.ui.res.stringResource(tab.labelRes)) },
                    )
                }
            },
        ) {
            when (currentTab) {
                AppTab.GALLERY -> GalleryScreen(
                    viewModel = viewModel,
                    hero = hero,
                    gridState = gridState,
                    onOpenDetail = { item ->
                        if (detailItem == null && outputEntry == null) {
                            hero.open("gallery:${item.key}")
                            detailSnapshot = item
                            detailKey = item.key
                        }
                    },
                    onOpenHistory = { tabName = AppTab.HISTORY.name },
                )

                AppTab.HISTORY -> HistoryScreen(
                    viewModel = viewModel,
                    hero = hero,
                    onOpenOutput = { entry ->
                        if (detailItem == null && outputEntry == null) {
                            hero.open("history:${entry.id}")
                            outputSnapshot = entry
                            outputId = entry.id
                        }
                    },
                )

                AppTab.SETTINGS -> SettingsScreen(viewModel)
            }
        }

        val opened = detailItem
        val output = outputEntry
        when {
            opened != null -> DetailScreen(
                viewModel = viewModel,
                item = opened,
                hero = hero,
                onClosed = {
                    detailKey = null
                    detailSnapshot = null
                },
            )

            output != null -> OutputViewerScreen(
                viewModel = viewModel,
                entry = output,
                hero = hero,
                onClosed = {
                    outputId = null
                    outputSnapshot = null
                },
            )
        }

        sharePanel?.let { panel ->
            InAppShareSheet(
                state = panel,
                viewModel = viewModel,
                onDismiss = viewModel::dismissSharePanel,
            )
        }
    }
}
