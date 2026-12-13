package com.livebridge.hdr.platform

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.livebridge.core.DecodeCheck
import java.io.File

/**
 * Android 端的解码校验：core 默认用 javax.imageio（手机上没有），这里换成 BitmapFactory /
 * MediaMetadataRetriever。core 会把增益图 / 视频段切到临时文件再交过来，这里只回答「能不能解」。
 */
object AndroidDecodeCheck {

    fun install() {
        DecodeCheck.delegate = ::check
    }

    private fun check(kind: DecodeCheck.Kind, file: File): Boolean? = try {
        when (kind) {
            DecodeCheck.Kind.GAIN_MAP_JPEG -> decodeGainMap(file)
            DecodeCheck.Kind.VIDEO_MP4 -> decodeVideoFirstFrame(file)
        }
    } catch (t: Throwable) {
        false
    }

    private fun decodeGainMap(file: File): Boolean {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(file.path, opts) ?: return false
        val ok = bmp.width > 0 && bmp.height > 0
        bmp.recycle()
        return ok
    }

    private fun decodeVideoFirstFrame(file: File): Boolean {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(file.path)
            val frame = mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return false
            val ok = frame.width > 0 && frame.height > 0
            frame.recycle()
            return ok
        } finally {
            runCatching { mmr.release() }
        }
    }
}
