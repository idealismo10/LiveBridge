package com.livebridge.hdr.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.livebridge.core.VerifyLevel
import com.livebridge.hdr.AppGraph
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.AppSettings
import com.livebridge.hdr.data.ImportStore
import com.livebridge.hdr.data.ReleaseInfo
import com.livebridge.hdr.data.UpdateChecker
import com.livebridge.hdr.platform.CrashLogger
import com.livebridge.hdr.platform.ExitKind
import com.livebridge.hdr.platform.ExitRecord
import com.livebridge.hdr.ui.components.ConfirmDialog
import com.livebridge.hdr.ui.components.SectionCard
import com.livebridge.hdr.ui.legal.LegalDoc
import com.livebridge.hdr.ui.legal.LegalDocumentScreen
import com.livebridge.hdr.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置页：常用的只有输出目录和校验级别；HDR 标定参数和实验开关收在「高级」里，默认不显示。
 * 「隐私与数据」提供政策全文、清除数据、系统权限设置和撤回同意；「诊断」默认收起，
 * 只有想排查问题时才展开看本机的崩溃 / 异常退出记录。
 */
@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var advanced by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    // 点开隐私政策 / 用户协议后覆盖显示全文，返回键回到设置页
    var openDoc by remember { mutableStateOf<LegalDoc?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmClearImports by remember { mutableStateOf(false) }
    var confirmWithdraw by remember { mutableStateOf(false) }
    // 诊断信息进入页面时读一次，不在组合过程中做磁盘 IO
    var crashCount by remember { mutableStateOf(0) }
    var exitCount by remember { mutableStateOf(0) }
    var exitRecords by remember { mutableStateOf<List<ExitRecord>>(emptyList()) }
    var crashText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            val exits = CrashLogger.exitHistory(context)
            Triple(CrashLogger.crashFiles(context).size, exits.size, exits.take(5))
        }
        crashCount = loaded.first
        exitCount = loaded.second
        exitRecords = loaded.third
    }

    val doc = openDoc
    if (doc != null) {
        BackHandler { openDoc = null }
        LegalDocumentScreen(doc = doc, onBack = { openDoc = null })
        return
    }

    // 根布局不再整体避让系统栏：列表内容可以滚到状态栏后面，底部留出导航条高度
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = statusTop + 16.dp,
            bottom = navBottom + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
        }

        item {
            SectionCard(stringResource(R.string.settings_section_output), R.drawable.ic_folder) {
                Text(
                    stringResource(R.string.settings_output_dir),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.settings_output_dir_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                OutputDirChoices(
                    current = settings.outputDir,
                    choices = AppSettings.OUTPUT_DIR_CHOICES,
                    onPick = { dir -> viewModel.updateSettings { s -> s.copy(outputDir = dir) } },
                )
            }
        }

        item {
            SectionCard(stringResource(R.string.settings_section_behavior), R.drawable.ic_check) {
                Text(
                    stringResource(R.string.settings_verify),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                val levels = VerifyLevel.entries
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    levels.forEachIndexed { index, level ->
                        SegmentedButton(
                            selected = settings.verify == level,
                            onClick = { viewModel.updateSettings { s -> s.copy(verify = level) } },
                            shape = SegmentedButtonDefaults.itemShape(index, levels.size),
                            icon = {},
                            label = {
                                Text(
                                    stringResource(
                                        if (level == VerifyLevel.FULL) {
                                            R.string.settings_verify_full
                                        } else {
                                            R.string.settings_verify_fast
                                        },
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        }

        item {
            SectionCard(stringResource(R.string.settings_section_privacy), R.drawable.ic_info) {
                ActionRow(stringResource(R.string.settings_privacy_policy)) { openDoc = LegalDoc.PRIVACY }
                ActionRow(stringResource(R.string.settings_terms)) { openDoc = LegalDoc.TERMS }
                ActionRow(stringResource(R.string.settings_clear_records)) { confirmClear = true }
                ActionRow(stringResource(R.string.settings_clear_imports)) { confirmClearImports = true }
                ActionRow(stringResource(R.string.settings_system_permissions)) {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    )
                    runCatching { context.startActivity(intent) }.onFailure {
                        Toast.makeText(context, R.string.settings_open_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                ActionRow(stringResource(R.string.settings_withdraw_consent), destructive = true) {
                    confirmWithdraw = true
                }
            }
        }

        item {
            SectionCard(stringResource(R.string.settings_section_advanced), R.drawable.ic_hdr) {
                SwitchRow(
                    label = stringResource(R.string.settings_advanced_toggle),
                    checked = advanced,
                    onChange = { advanced = it },
                )
                if (!advanced) {
                    Text(
                        stringResource(R.string.settings_advanced_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (advanced) {
                    Spacer(Modifier.height(6.dp))
                    SliderRow(
                        label = stringResource(R.string.settings_min_gain),
                        value = settings.minMaxGain,
                        range = 0f..1f,
                        valueText = format(settings.minMaxGain),
                    ) { v -> viewModel.updateSettings { s -> s.copy(minMaxGain = v) } }
                    SliderRow(
                        label = stringResource(R.string.settings_gain_scale),
                        value = settings.gainScale,
                        range = 0.25f..2f,
                        valueText = format(settings.gainScale),
                    ) { v -> viewModel.updateSettings { s -> s.copy(gainScale = v) } }
                    SliderRow(
                        label = stringResource(R.string.settings_max_log2),
                        value = settings.maxLog2,
                        range = 0.5f..4f,
                        valueText = format(settings.maxLog2),
                    ) { v -> viewModel.updateSettings { s -> s.copy(maxLog2 = v) } }
                    SliderRow(
                        label = stringResource(R.string.settings_mask_full),
                        value = settings.maskFull,
                        range = 0.05f..1f,
                        valueText = format(settings.maskFull),
                    ) { v -> viewModel.updateSettings { s -> s.copy(maskFull = v) } }
                    SliderRow(
                        label = stringResource(R.string.settings_mask_curve),
                        value = settings.maskCurve,
                        range = 0.2f..3f,
                        valueText = format(settings.maskCurve),
                    ) { v -> viewModel.updateSettings { s -> s.copy(maskCurve = v) } }
                    SliderRow(
                        label = stringResource(R.string.settings_knee),
                        value = settings.knee,
                        range = 0f..1f,
                        valueText = format(settings.knee),
                    ) { v -> viewModel.updateSettings { s -> s.copy(knee = v) } }
                    SwitchRow(
                        label = stringResource(R.string.settings_use_mask),
                        checked = settings.useMask,
                    ) { v -> viewModel.updateSettings { s -> s.copy(useMask = v) } }
                    SwitchRow(
                        label = stringResource(R.string.settings_write_vivo_tail),
                        checked = settings.writeVivoTail,
                    ) { v -> viewModel.updateSettings { s -> s.copy(writeVivoTail = v) } }
                    SwitchRow(
                        label = stringResource(R.string.settings_keep_vendor_xmp),
                        checked = settings.keepVendorXmp,
                    ) { v -> viewModel.updateSettings { s -> s.copy(keepVendorXmp = v) } }
                }
                Spacer(Modifier.height(4.dp))
                LinkRow(
                    stringResource(R.string.settings_advanced_guide_github),
                    stringResource(R.string.settings_advanced_guide_github_url),
                )
                LinkRow(
                    stringResource(R.string.settings_advanced_guide_gitee),
                    stringResource(R.string.settings_advanced_guide_gitee_url),
                )
            }
        }

        item {
            DiagnosticsGroup(
                crashCount = crashCount,
                exitCount = exitCount,
                exitRecords = exitRecords,
                open = diagnosticsOpen,
                onToggle = { diagnosticsOpen = !diagnosticsOpen },
                onView = {
                    scope.launch {
                        crashText = withContext(Dispatchers.IO) {
                            CrashLogger.latestCrashText(context) ?: ""
                        }
                    }
                },
                onShare = {
                    scope.launch {
                        val intent = withContext(Dispatchers.IO) { CrashLogger.shareIntent(context) }
                        runCatching { context.startActivity(intent) }.onFailure {
                            Toast.makeText(context, R.string.diagnostic_share_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onClear = {
                    scope.launch {
                        crashCount = withContext(Dispatchers.IO) {
                            CrashLogger.clear(context)
                            CrashLogger.crashFiles(context).size
                        }
                        crashText = null
                    }
                },
            )
        }

        item {
            AboutGroup(
                offlineMode = settings.offlineMode,
                onOfflineModeChange = { on -> viewModel.updateSettings { it.copy(offlineMode = on) } },
            )
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_records_title),
            text = stringResource(R.string.settings_clear_records_desc),
            confirmLabel = stringResource(R.string.settings_clear_records_confirm),
            destructive = true,
            onConfirm = {
                confirmClear = false
                viewModel.clearRecordsAndCache {
                    Toast.makeText(context, R.string.settings_cleared_toast, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { confirmClear = false },
        )
    }

    if (confirmWithdraw) {
        ConfirmDialog(
            title = stringResource(R.string.settings_withdraw_title),
            text = stringResource(R.string.settings_withdraw_desc),
            confirmLabel = stringResource(R.string.settings_withdraw_confirm),
            destructive = true,
            onConfirm = {
                confirmWithdraw = false
                // clearRecordsAndCache 的 onDone 在主线程回调，撤回后 StateFlow 变化会自动回到同意页
                viewModel.clearRecordsAndCache {
                    AppGraph.consent.withdraw()
                }
            },
            onDismiss = { confirmWithdraw = false },
        )
    }

    if (confirmClearImports) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_imports_title),
            text = stringResource(R.string.settings_clear_imports_desc),
            confirmLabel = stringResource(R.string.settings_clear_imports_confirm),
            destructive = true,
            onConfirm = {
                confirmClearImports = false
                scope.launch {
                    withContext(Dispatchers.IO) { ImportStore.clear(context) }
                    viewModel.invalidateScan()
                    Toast.makeText(context, R.string.settings_cleared_imports_toast, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { confirmClearImports = false },
        )
    }

    crashText?.let { text ->
        AlertDialog(
            onDismissRequest = { crashText = null },
            title = { Text(stringResource(R.string.diagnostic_crash_dialog_title)) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        if (text.isBlank()) stringResource(R.string.diagnostic_crash_none) else text,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { crashText = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.result_close))
                }
            },
        )
    }
}

/** 整行可点的设置项：左边标题，右边向右箭头；行高至少 48dp。 */
@Composable
private fun ActionRow(title: String, destructive: Boolean = false, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable {
                haptics.click()
                onClick()
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            painterResource(R.drawable.ic_expand_more),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(18.dp)
                .rotate(-90f),
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onChange: (Float) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelLarge)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

/** 整行可切换的开关行：点整行即可切换，Switch 自身不再响应点击（避免同一行两个点击目标）。 */
@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                onValueChange = {
                    haptics.click()
                    onChange(it)
                },
                role = Role.Switch,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** 输出目录：直接把三个常用目录摆出来选，不用再点开下拉菜单。 */
@Composable
private fun OutputDirChoices(current: String, choices: List<String>, onPick: (String) -> Unit) {
    val haptics = rememberHaptics()
    val all = if (current in choices) choices else listOf(current) + choices
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        all.forEach { choice ->
            val selected = choice == current
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .selectable(
                        selected = selected,
                        onClick = {
                            haptics.click()
                            onPick(choice)
                        },
                        role = Role.RadioButton,
                    )
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(choice, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (selected) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** 诊断：默认只显示一行摘要，点开才看崩溃日志和最近的异常退出。 */
@Composable
private fun DiagnosticsGroup(
    crashCount: Int,
    exitCount: Int,
    exitRecords: List<ExitRecord>,
    open: Boolean,
    onToggle: () -> Unit,
    onView: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
) {
    val haptics = rememberHaptics()
    SectionCard(stringResource(R.string.settings_section_diagnostics), R.drawable.ic_error) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .clickable {
                    haptics.click()
                    onToggle()
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.diagnostic_crash_count, crashCount),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.diagnostic_exit_count, exitCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = stringResource(
                    if (open) R.string.settings_diagnostics_collapse else R.string.settings_diagnostics_expand,
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(if (open) 180f else 0f),
            )
        }
        if (!open) return@SectionCard

        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.settings_diagnostics_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (crashCount > 0) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = {
                        haptics.click()
                        onView()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.diagnostic_view), maxLines = 1)
                }
                TextButton(
                    onClick = {
                        haptics.click()
                        onShare()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.diagnostic_share), maxLines = 1)
                }
                TextButton(
                    onClick = {
                        haptics.click()
                        onClear()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.diagnostic_clear), maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.diagnostic_exit_title),
            style = MaterialTheme.typography.titleSmall,
        )
        if (exitRecords.isEmpty()) {
            Text(
                stringResource(R.string.diagnostic_exit_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            exitRecords.forEach { record ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Text(
                        stringResource(
                            R.string.diagnostic_exit_meta,
                            formatTime(record.timeMs),
                            stringResource(record.kind.labelRes()),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val description = record.description
                    Text(
                        if (description.isBlank()) {
                            stringResource(R.string.diagnostic_exit_no_desc)
                        } else {
                            description
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutGroup(offlineMode: Boolean, onOfflineModeChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }
    var checking by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf<ReleaseInfo?>(null) }
    var upToDate by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    SectionCard(stringResource(R.string.settings_about), R.drawable.ic_info) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.settings_version, version ?: "-"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.settings_about_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            label = stringResource(R.string.settings_offline_mode),
            checked = offlineMode,
            onChange = onOfflineModeChange,
        )
        Text(
            stringResource(R.string.settings_offline_mode_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        UpdateRow(
            offlineMode = offlineMode,
            checking = checking,
            onClick = {
                if (!offlineMode && !checking) {
                    checking = true
                    scope.launch {
                        val current = version ?: "0"
                        val result = UpdateChecker.latest()
                        checking = false
                        result.onSuccess { release ->
                            if (UpdateChecker.isNewer(release, current)) {
                                available = release
                            } else {
                                upToDate = true
                            }
                        }.onFailure {
                            failed = true
                        }
                    }
                }
            },
        )
        Spacer(Modifier.height(4.dp))
        LinkRow(stringResource(R.string.settings_about_github), stringResource(R.string.settings_about_github_url))
        LinkRow(stringResource(R.string.settings_about_gitee), stringResource(R.string.settings_about_gitee_url))
    }

    available?.let { release ->
        AlertDialog(
            onDismissRequest = { available = null },
            title = { Text(stringResource(R.string.settings_update_available_title, release.version)) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        stringResource(
                            R.string.settings_update_available_desc,
                            version ?: "-",
                            release.version,
                        ),
                    )
                    if (release.notes.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(release.notes.trim(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.click()
                        val url = release.downloadTarget
                        available = null
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            .onFailure {
                                Toast.makeText(context, R.string.settings_open_failed, Toast.LENGTH_SHORT).show()
                            }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_update_download))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { available = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_update_later))
                }
            },
        )
    }

    if (upToDate) {
        AlertDialog(
            onDismissRequest = { upToDate = false },
            title = { Text(stringResource(R.string.settings_update_latest_title)) },
            text = { Text(stringResource(R.string.settings_update_latest_desc, version ?: "-")) },
            confirmButton = {
                TextButton(
                    onClick = { upToDate = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.dialog_ok))
                }
            },
        )
    }

    if (failed) {
        AlertDialog(
            onDismissRequest = { failed = false },
            title = { Text(stringResource(R.string.settings_update_failed_title)) },
            text = { Text(stringResource(R.string.settings_update_failed_desc)) },
            confirmButton = {
                TextButton(
                    onClick = { failed = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.dialog_ok))
                }
            },
        )
    }
}

/** “检查更新”入口：完全离线模式下禁用，检查中显示进度。 */
@Composable
private fun UpdateRow(offlineMode: Boolean, checking: Boolean, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val enabled = !offlineMode && !checking
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(enabled = enabled) {
                haptics.click()
                onClick()
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (checking) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                painterResource(R.drawable.ic_refresh),
                contentDescription = null,
                tint = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.settings_check_update),
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled || checking) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                stringResource(
                    when {
                        checking -> R.string.settings_checking_update
                        offlineMode -> R.string.settings_check_update_offline
                        else -> R.string.settings_check_update_subtitle
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 关于里的外部链接：点一下交给系统浏览器打开。 */
@Composable
private fun LinkRow(label: String, url: String) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable {
                haptics.click()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { Toast.makeText(context, R.string.settings_open_failed, Toast.LENGTH_SHORT).show() }
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_link),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                url.removePrefix("https://"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 异常退出类型 → 中文文案。 */
private fun ExitKind.labelRes(): Int = when (this) {
    ExitKind.CRASH -> R.string.diagnostic_kind_crash
    ExitKind.ANR -> R.string.diagnostic_kind_anr
    ExitKind.LOW_MEMORY -> R.string.diagnostic_kind_low_memory
    ExitKind.OTHER -> R.string.diagnostic_kind_other
}

/** 异常退出时间，和记录页一样用系统的日期时间格式。 */
private fun formatTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

private fun format(value: Float): String = String.format(Locale.US, "%.2f", value)
