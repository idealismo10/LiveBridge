package com.livebridge.hdr

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import androidx.core.content.getSystemService
import com.livebridge.hdr.data.HistoryStore
import com.livebridge.hdr.data.ConsentStore
import com.livebridge.hdr.data.PermissionPrefs
import com.livebridge.hdr.data.SettingsStore
import com.livebridge.hdr.platform.CrashLogger
import com.livebridge.hdr.platform.ShareDebug
import com.livebridge.hdr.platform.ThumbnailLoader

/**
 * 进程级单例的持有者。设置和历史在后台线程加载，界面只读 StateFlow，
 * 主线程不碰磁盘。
 */
object AppGraph {
    lateinit var appContext: Context
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var history: HistoryStore
        private set
    lateinit var consent: ConsentStore
        private set
    lateinit var permissionPrefs: PermissionPrefs
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        settings = SettingsStore(appContext)
        history = HistoryStore(appContext)
        consent = ConsentStore(appContext)
        permissionPrefs = PermissionPrefs(appContext)
    }
}

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        // 崩溃日志：接管默认异常处理器，最前面装好，之后的崩溃都能落盘
        com.livebridge.hdr.platform.CrashLogger.install(this)
        val crashes = CrashLogger.crashFiles(this)
        ShareDebug.write(this, "App.onCreate crashFiles=${crashes.size}")
        if (crashes.isNotEmpty()) {
            ShareDebug.write(
                this,
                "latestCrash=" + CrashLogger.latestCrashText(this)?.take(1200)?.replace('\n', '|'),
            )
        }
        AppGraph.init(this)
        createNotificationChannel()
        com.livebridge.hdr.platform.AndroidDecodeCheck.install()
        // 增益图编码：core 的 ImageIO 兜底在手机上不存在，必须注入 Bitmap.compress 实现
        com.livebridge.hdr.platform.AndroidGrayJpeg.install()
        // 转换队列：进程内单例，由前台服务托着在后台跑
        com.livebridge.hdr.convert.ConvertManager.init(this)
        // 转换时内存吃紧，系统回调一到就把缩略图缓存清掉
        registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    ThumbnailLoader.trim(if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) 1f else 0.5f)
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = ThumbnailLoader.trim(1f)
        })
    }

    private fun createNotificationChannel() {
        val manager = getSystemService<NotificationManager>() ?: return
        val channel = NotificationChannel(
            CHANNEL_CONVERT,
            getString(R.string.channel_convert_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.channel_convert_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
        val done = NotificationChannel(
            CHANNEL_DONE,
            getString(R.string.channel_done_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getString(R.string.channel_done_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(done)
    }

    companion object {
        const val CHANNEL_CONVERT = "convert"
        const val CHANNEL_DONE = "convert_done"
    }
}
