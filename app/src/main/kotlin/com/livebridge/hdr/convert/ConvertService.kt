package com.livebridge.hdr.convert

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.livebridge.hdr.App
import com.livebridge.hdr.MainActivity
import com.livebridge.hdr.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 转换期间的前台服务：整册批量要跑很久，退到后台不能被系统冻住。
 *
 * 只负责托住进程和发通知；真正的转换在 [ConvertManager] 里。
 * 队列跑完就发一条结果通知，然后自己停掉。
 */
class ConvertService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            progressNotification(ConvertManager.state.value),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (!started) {
            started = true
            scope.launch {
                ConvertManager.state.collect { state ->
                    if (state.running) {
                        notify(NOTIFICATION_ID, progressNotification(state))
                    } else {
                        if (state.total > 0) notify(NOTIFICATION_DONE_ID, doneNotification(state))
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        started = false
        super.onDestroy()
    }

    private fun notify(id: Int, notification: Notification) {
        getSystemService(android.app.NotificationManager::class.java).notify(id, notification)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun progressNotification(state: QueueState): Notification =
        NotificationCompat.Builder(this, App.CHANNEL_CONVERT)
            .setSmallIcon(R.drawable.ic_stat_convert)
            .setContentTitle(getString(R.string.convert_notification_title, state.done, state.total))
            .setContentText(getString(R.string.convert_notification_text, state.ok, state.failed))
            .setProgress(state.total.coerceAtLeast(1), state.done, false)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .build()

    private fun doneNotification(state: QueueState): Notification {
        val text = when {
            state.cancelled > 0 -> getString(R.string.convert_done_cancelled, state.ok, state.cancelled)
            state.failed == 0 -> getString(R.string.convert_done_ok, state.ok)
            state.ok == 0 -> getString(R.string.convert_done_failed, state.failed)
            else -> getString(R.string.convert_done_mixed, state.ok, state.failed)
        }
        val firstError = state.tasks.firstOrNull { it.failed }?.error
        return NotificationCompat.Builder(this, App.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_convert)
            .setContentTitle(getString(R.string.convert_done_title))
            .setContentText(text)
            .apply { if (firstError != null) setStyle(NotificationCompat.BigTextStyle().bigText("$text\n$firstError")) }
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val NOTIFICATION_DONE_ID = 3

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ConvertService::class.java))
        }
    }
}
