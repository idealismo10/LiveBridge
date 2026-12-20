package com.livebridge.hdr.ui.detail

import android.graphics.Outline
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.data.GalleryItem
import com.livebridge.hdr.ui.theme.LiveBridgeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 详情页的独立 Activity：一镜到底（SharedViewKit）要求页面是 Activity 之间的转场，
 * 所以把原来盖在相册上的 Compose 详情层拆到这里。Compose 内容不变（[DetailScreen]）。
 *
 * 不支持一镜到底的设备 / KIT 返回 null 时由相册普通 startActivity 进来，行为与以前一致。
 */
class DetailActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val initial = DetailTransition.takePendingItem()
        val bgColor = DetailTransition.colorFromIntent(intent, 0)

        // 用一个容器包 ComposeView：KIT 目标页需要根 View；详情页是满屏方形，圆角 0。
        val root = FrameLayout(this).apply {
            if (bgColor != 0) setBackgroundColor(bgColor)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 0f)
                }
            }
        }
        val compose = ComposeView(this)
        root.addView(
            compose,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)

        compose.setContent {
            LiveBridgeTheme {
                DetailRoute(initialItem = initial)
            }
        }
    }

    @Composable
    private fun DetailRoute(initialItem: GalleryItem?) {
        var item by remember { mutableStateOf(initialItem) }
        var failed by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            if (item == null) {
                val loaded = withContext(Dispatchers.IO) { DetailTransition.reconstruct(intent) }
                if (loaded == null) failed = true else item = loaded
            }
        }
        if (failed) {
            LaunchedEffect(Unit) { finish() }
        }

        val current = item
        if (current == null) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            return
        }
        val viewModel = remember { MainViewModel() }
        DetailScreen(
            viewModel = viewModel,
            item = current,
            onBack = { finish() },
        )
    }

    override fun finish() {
        // 返回动画的落点必须在 finish 之前刷新；异常不能阻断关闭页面。
        runCatching { DetailTransition.overrideReturn(this) }
        super.finish()
    }

    override fun onDestroy() {
        DetailTransition.clearSession()
        super.onDestroy()
    }
}
