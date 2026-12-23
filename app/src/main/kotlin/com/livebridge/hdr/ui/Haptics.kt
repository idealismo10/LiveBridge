package com.livebridge.hdr.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * 系统触感反馈封装：走 View.performHapticFeedback，不新增 VIBRATE 权限，
 * 并且遵循系统设置里的「触感反馈」开关（关掉后不会再震）。
 */
class Haptics(private val view: View) {

    /** 普通按钮 / 列表项点击：轻触。 */
    fun click() = perform(HapticFeedbackConstants.CONTEXT_CLICK)

    /** 确认类操作（转换、分享、同意）：系统 CONFIRM 触感，旧系统退回轻触。 */
    fun confirm() = perform(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        },
    )

    /** 长按进入多选 / 长按预览。 */
    fun longPress() = perform(HapticFeedbackConstants.LONG_PRESS)

    /** 删除、失败、拒绝类操作。 */
    fun reject() = perform(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        },
    )

    private fun perform(type: Int) {
        runCatching { view.performHapticFeedback(type) }
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
