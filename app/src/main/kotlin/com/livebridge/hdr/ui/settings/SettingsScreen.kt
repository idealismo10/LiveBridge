package com.livebridge.hdr.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.livebridge.core.VerifyLevel
import com.livebridge.hdr.MainViewModel
import com.livebridge.hdr.R
import com.livebridge.hdr.data.AppSettings
import java.util.Locale

/**
 * 设置页：常用的只有输出目录和校验级别；HDR 标定参数和实验开关收在「高级」里，默认不显示。
 */
@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsState()
    var advanced by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
        }

        item {
            SettingsSection(stringResource(R.string.settings_section_output), R.drawable.ic_folder) {
                Text(
                    stringResource(R.string.settings_output_dir),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                OutputDirPicker(
                    current = settings.outputDir,
                    choices = AppSettings.OUTPUT_DIR_CHOICES,
                    onPick = { dir -> viewModel.updateSettings { s -> s.copy(outputDir = dir) } },
                )
            }
        }

        item {
            SettingsSection(stringResource(R.string.settings_section_behavior), R.drawable.ic_check) {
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
                                        if (level == VerifyLevel.FULL) R.string.settings_verify_full else R.string.settings_verify_fast,
                                    ),
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
            }
        }

        item {
            SettingsSection(stringResource(R.string.settings_section_advanced), R.drawable.ic_hdr) {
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
            }
        }

        item { AboutCard() }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    iconRes: Int,
    content: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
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

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun OutputDirPicker(current: String, choices: List<String>, onPick: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(current, maxLines = 1)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice) },
                    onClick = {
                        expanded = false
                        onPick(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }
    SettingsSection(stringResource(R.string.settings_about), R.drawable.ic_info) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.settings_about_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.settings_version, version ?: "-"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun format(value: Float): String = String.format(Locale.US, "%.2f", value)
