package com.livebridge.hdr.ui.consent

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.R
import com.livebridge.hdr.data.ShareInbox
import com.livebridge.hdr.ui.legal.LegalDoc
import com.livebridge.hdr.ui.legal.LegalDocumentScreen
import com.livebridge.hdr.ui.rememberHaptics

/**
 * 首启同意页：未同意当前版本隐私政策 / 用户协议前全屏显示，不进入主界面。
 * 点「同意」记录同意；点「不同意」直接退出且不记录任何决定，下次打开仍显示本页。
 *
 * 摘要和协议链接可以滚，「同意 / 不同意」固定在底部：小屏或大字体下也不会把按钮挤出屏幕。
 */
@Composable
fun ConsentScreen() {
    // 点开《隐私政策》/《用户协议》后覆盖显示全文，返回键回到本页
    var openDoc by remember { mutableStateOf<LegalDoc?>(null) }
    val doc = openDoc
    if (doc != null) {
        BackHandler { openDoc = null }
        LegalDocumentScreen(doc = doc, onBack = { openDoc = null })
        return
    }

    val context = LocalContext.current
    val haptics = rememberHaptics()
    val summary = stringResource(R.string.consent_summary)

    // 外面必须包一层 Surface：MaterialTheme 不提供 LocalContentColor，裸 Text 的默认颜色是黑色，
    // 深色模式下会黑字黑底看不见。Surface 会把内容色设成 onBackground。
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(24.dp))
                // 前景是矢量图，外面套一个青色圆形底（不能用 layer-list：Compose 的 painterResource 不支持）
                Box(
                    Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(colorResource(R.color.ic_launcher_background)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.consent_title),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(24.dp))
                summary
                    .lines()
                    .filter { it.isNotBlank() }
                    .forEach { line -> SummaryRow(line) }
                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { haptics.click(); openDoc = LegalDoc.PRIVACY },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.consent_read_privacy))
                    }
                    TextButton(
                        onClick = { haptics.click(); openDoc = LegalDoc.TERMS },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.consent_read_terms))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Button(
                    onClick = {
                        haptics.confirm()
                        AppGraph.consent.accept()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.consent_agree))
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        haptics.reject()
                        // 不同意时不处理分享进来的文件，避免下次正常打开时被补导入
                        ShareInbox.clear()
                        val activity = context.findActivity()
                        if (activity != null) {
                            // 正常路径：结束当前 Activity（单 Activity 应用，finish 即退出）
                            activity.finish()
                        } else {
                            // 拿不到 Activity 时兜底结束进程，确保「不同意并退出」确实退出
                            // （finishAffinity 同样是 Activity 的方法，拿不到实例就调用不了）
                            android.os.Process.killProcess(android.os.Process.myPid())
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.consent_disagree))
                }
            }
        }
    }
}

/** 摘要的一行：勾选图标 + 文案。 */
@Composable
private fun SummaryRow(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** 从上下文链向上找 Activity（LocalContext.current 可能被 ContextWrapper 包着）。 */
private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
