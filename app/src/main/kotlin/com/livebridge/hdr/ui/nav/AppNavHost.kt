package com.livebridge.hdr.ui.nav

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.ui.consent.ConsentScreen
import com.livebridge.hdr.ui.detail.DetailScreen
import com.livebridge.hdr.ui.gallery.GalleryScreen
import com.livebridge.hdr.ui.history.HistoryScreen
import com.livebridge.hdr.ui.settings.SettingsScreen

/** 底部/侧边导航的三个主页面。 */
enum class AppTab(@StringRes val labelRes: Int, @DrawableRes val iconRes: Int) {
    GALLERY(R.string.nav_gallery, R.drawable.ic_gallery),
    HISTORY(R.string.nav_history, R.drawable.ic_history),
    SETTINGS(R.string.nav_settings, R.drawable.ic_settings),
}

/**
 * 应用导航：NavigationSuiteScaffold 在小屏显示 NavigationBar、大屏自动换成侧边栏；
 * 详情页是盖在主界面上的全屏层，返回键先关详情。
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
    var tabName by rememberSaveable { mutableStateOf(AppTab.GALLERY.name) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    val items by viewModel.items.collectAsState()
    val currentTab = runCatching { AppTab.valueOf(tabName) }.getOrDefault(AppTab.GALLERY)
    val detailItem = items.firstOrNull { it.key == detailKey }

    // 导航条适配：根布局不再整体避让系统栏（那会让导航条后面露出窗口底色）。
    // 状态栏 / 导航条的避让交给各页自己的 Scaffold 和 NavigationSuiteScaffold。
    Box(Modifier.fillMaxSize()) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                AppTab.entries.forEach { tab ->
                    item(
                        selected = currentTab == tab,
                        onClick = { tabName = tab.name },
                        icon = { Icon(painterResource(tab.iconRes), contentDescription = null) },
                        label = { Text(androidx.compose.ui.res.stringResource(tab.labelRes)) },
                    )
                }
            },
        ) {
            when (currentTab) {
                AppTab.GALLERY -> GalleryScreen(
                    viewModel = viewModel,
                    onOpenDetail = { detailKey = it.key },
                )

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
