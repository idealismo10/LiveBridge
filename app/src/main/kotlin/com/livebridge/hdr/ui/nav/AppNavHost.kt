package com.livebridge.hdr.ui.nav

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.ui.detail.DetailScreen
import com.livebridge.hdr.ui.gallery.GalleryScreen
import com.livebridge.hdr.ui.history.HistoryScreen
import com.livebridge.hdr.ui.settings.SettingsScreen
import com.livebridge.hdr.ui.tasks.TasksScreen

/** 底部/侧边导航的四个主页面。 */
enum class AppTab(@StringRes val labelRes: Int, @DrawableRes val iconRes: Int) {
    GALLERY(R.string.nav_gallery, R.drawable.ic_gallery),
    TASKS(R.string.nav_tasks, R.drawable.ic_tasks),
    HISTORY(R.string.nav_history, R.drawable.ic_history),
    SETTINGS(R.string.nav_settings, R.drawable.ic_settings),
}

/**
 * 应用导航：NavigationSuiteScaffold 在小屏显示 NavigationBar、大屏自动换成侧边栏；
 * 详情页是盖在主界面上的全屏层，返回键先关详情。
 */
@Composable
fun AppNavHost() {
    val viewModel = remember { MainViewModel() }
    var tabName by rememberSaveable { mutableStateOf(AppTab.GALLERY.name) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    val items by viewModel.items.collectAsState()
    val currentTab = runCatching { AppTab.valueOf(tabName) }.getOrDefault(AppTab.GALLERY)
    val detailItem = items.firstOrNull { it.key == detailKey }

    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                AppTab.entries.forEach { tab ->
                    item(
                        selected = currentTab == tab,
                        onClick = { tabName = tab.name },
                        icon = { Icon(painterResource(tab.iconRes), contentDescription = null) },
                        label = { Text(stringResource(tab.labelRes)) },
                    )
                }
            },
        ) {
            when (currentTab) {
                AppTab.GALLERY -> GalleryScreen(
                    viewModel = viewModel,
                    onOpenDetail = { detailKey = it.key },
                    onOpenTasks = { tabName = AppTab.TASKS.name },
                )

                AppTab.TASKS -> TasksScreen(viewModel)
                AppTab.HISTORY -> HistoryScreen(viewModel)
                AppTab.SETTINGS -> SettingsScreen(viewModel)
            }
        }

        val opened = detailItem
        if (opened != null) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                DetailScreen(
                    viewModel = viewModel,
                    item = opened,
                    onBack = { detailKey = null },
                )
            }
        }
    }
}
