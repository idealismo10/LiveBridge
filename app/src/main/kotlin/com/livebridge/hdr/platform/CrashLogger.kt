package com.livebridge.hdr.platform

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import com.livebridge.hdr.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 进程异常退出的类型。 */
enum class ExitKind { CRASH, ANR, LOW_MEMORY, OTHER }

/** 一条进程异常退出记录。 */
data class ExitRecord(val timeMs: Long, val kind: ExitKind, val description: String)

/**
 * 崩溃与 ANR 记录：本地落盘，不引第三方 SDK。
 *
 * - 崩溃日志写到 filesDir/crash/，在原异常处理器里同步写，写完仍交给系统杀进程；
 * - 异常退出记录用 [ActivityManager.getHistoricalProcessExitReasons]（API 30+）。
 */
object CrashLogger {

    private const val DIR_NAME = "crash"
    private const val MAX_FILES = 20
    private const val EXIT_MAX = 10
    private const val SHARE_MAX_BYTES = 200 * 1024

    private lateinit var appContext: Context

    /** 在 App.onCreate 最前面调用：接管默认异常处理器，崩溃时同步落盘。 */
    fun install(context: Context) {
        appContext = context.applicationContext
        val original = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrash(thread, throwable)
            } catch (_: Throwable) {
                // 写日志失败也不能影响原来的处理
            }
            original?.uncaughtException(thread, throwable)
        }
    }

    /** 崩溃日志文件，新的在前；没有则空。 */
    fun crashFiles(context: Context): List<File> {
        val dir = crashDir(context)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.name }
            ?: emptyList()
    }

    /** 最新一份崩溃日志的全文；没有则 null。 */
    fun latestCrashText(context: Context): String? =
        crashFiles(context).firstOrNull()?.takeIf { it.isFile }
            ?.let { runCatching { it.readText() }.getOrNull() }

    /** 最近几次进程异常退出；API 29 上返回空。 */
    fun exitHistory(context: Context): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return exitHistoryApi30(context)
    }

    /** 删掉全部崩溃日志。 */
    fun clear(context: Context) {
        crashDir(context).deleteRecursively()
    }

    /** ACTION_SEND 纯文本分享（最新崩溃日志 + 异常退出记录），用 createChooser 包一下。 */
    fun shareIntent(context: Context): Intent {
        val sb = StringBuilder()
        latestCrashText(context)?.let { text -> sb.append(text).append("\n\n") }
        val exits = exitHistory(context)
        if (exits.isNotEmpty()) {
            sb.append("异常退出记录：\n")
            for (e in exits) {
                sb.append("· ").append(formatTime(e.timeMs)).append(' ')
                    .append(e.kind.name).append("：").append(e.description).append('\n')
            }
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, truncateUtf8(sb.toString(), SHARE_MAX_BYTES))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Intent.createChooser(send, context.getString(R.string.crash_share_title))
    }

    // ---------- 崩溃日志 ----------

    private fun crashDir(context: Context): File = File(context.applicationContext.filesDir, DIR_NAME)

    private fun writeCrash(thread: Thread, throwable: Throwable) {
        val dir = crashDir(appContext)
        if (!dir.isDirectory) dir.mkdirs()
        val body = buildString {
            append("时间：").append(formatTime(System.currentTimeMillis())).append('\n')
            append("App 版本：").append(versionName()).append('\n')
            append("Android：").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("机型：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("可用内存：").append(availMemMb()).append(" MB\n")
            append("线程：").append(thread.name).append('\n')
            append('\n')
            append(stackTrace(throwable))
        }
        File(dir, timestampName(dir)).writeText(body)
        trimOld(dir)
    }

    /** 含 cause 链的完整堆栈。 */
    private fun stackTrace(t: Throwable): String {
        val sb = StringBuilder()
        var cur: Throwable? = t
        var first = true
        while (cur != null) {
            if (!first) sb.append("Caused by: ")
            sb.append(cur.toString()).append('\n')
            for (el in cur.stackTrace) sb.append("    at ").append(el).append('\n')
            cur = cur.cause
            first = false
        }
        return sb.toString()
    }

    /** 保留最近 [MAX_FILES] 份，多的删最旧的。 */
    private fun trimOld(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: return
        files.sortedByDescending { it.name }.drop(MAX_FILES).forEach { it.delete() }
    }

    private fun versionName(): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    private fun availMemMb(): Long {
        val am = appContext.getSystemService(ActivityManager::class.java) ?: return -1
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem / (1024 * 1024)
    }

    // ---------- 异常退出 ----------

    @RequiresApi(Build.VERSION_CODES.R)
    private fun exitHistoryApi30(context: Context): List<ExitRecord> = runCatching {
        val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching emptyList()
        am.getHistoricalProcessExitReasons(context.packageName, 0, EXIT_MAX).mapNotNull { info ->
            val kind = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH -> ExitKind.CRASH
                ApplicationExitInfo.REASON_ANR -> ExitKind.ANR
                ApplicationExitInfo.REASON_LOW_MEMORY -> ExitKind.LOW_MEMORY
                else -> ExitKind.OTHER
            }
            ExitRecord(info.timestamp, kind, info.description ?: "")
        }
    }.getOrDefault(emptyList())

    // ---------- 时间 / 截断 ----------

    private fun formatTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    /** 文件名用时间戳 yyyyMMdd_HHmmss；同一秒内重复崩溃时加序号，避免覆盖。 */
    private fun timestampName(dir: File): String {
        val base = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        var name = "$base.txt"
        var i = 1
        while (File(dir, name).exists()) {
            name = "${base}_$i.txt"
            i++
        }
        return name
    }

    /** 按 UTF-8 字节数截断，不把一个多字节字符劈开。 */
    private fun truncateUtf8(s: String, maxBytes: Int): String {
        val bytes = s.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return s
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8)
    }
}
