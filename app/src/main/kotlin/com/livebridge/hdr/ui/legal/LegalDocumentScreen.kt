package com.livebridge.hdr.ui.legal

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.livebridge.hdr.R
import com.livebridge.hdr.ui.rememberHaptics

/**
 * 法律文本：隐私政策 / 用户协议。首启同意页和设置页都用 [LegalDocumentScreen] 看全文。
 * 正文在 `res/values/strings_legal.xml`，和 `docs/PRIVACY.md`、`docs/TERMS.md` 是同一份。
 */
enum class LegalDoc(@param:StringRes val titleRes: Int, @param:StringRes val bodyRes: Int) {
    PRIVACY(R.string.legal_privacy_title, R.string.legal_privacy_body),
    TERMS(R.string.legal_terms_title, R.string.legal_terms_body),
}

@Composable
fun LegalDocumentScreen(doc: LegalDoc, onBack: () -> Unit) {
    val haptics = rememberHaptics()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(doc.titleRes)) },
                navigationIcon = {
                    IconButton(onClick = { haptics.click(); onBack() }) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        // 长文本：行距放宽一点，正文可以选中复制（方便把某一条发给别人看）。
        SelectionContainer(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(
                    stringResource(doc.bodyRes),
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 24.sp),
                )
            }
        }
    }
}
