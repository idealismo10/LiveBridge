package com.livebridge.hdr.platform

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 分享启动方式的临时诊断日志：写到应用专属外部目录（/sdcard/Android/data/<包名>/files/share_debug.log）。
 * 用来确认悬浮小窗模式下系统分享面板到底有没有显示到前台，不依赖 logcat。
 */
object ShareDebug {
    private const val TAG = "LiveBridgeShare"
    private const val MAX_BYTES = 64 * 1024L

    fun write(context: Context, message: String) {
        try {
            Log.d(TAG, message)
        } catch (_: Throwable) {
        }
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val file = File(dir, "share_debug.log")
            if (file.length() > MAX_BYTES) file.writeText("")
            val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            file.appendText("[$time] $message\n")
        }
    }
}
