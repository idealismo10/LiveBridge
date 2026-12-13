package com.livebridge.hdr.convert

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * 清单里注册的转换前台服务。
 *
 * 当前批量转换在 [com.livebridge.hdr.MainViewModel] 的协程里完成（页面在前台时够用）；
 * 这个类先占位，保证 AndroidManifest 里的 `<service>` 有对应实现，后续再做真正的前台服务。
 */
class ConvertService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
}
