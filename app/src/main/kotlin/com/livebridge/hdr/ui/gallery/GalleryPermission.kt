package com.livebridge.hdr.ui.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** 相册照片的访问等级。 */
enum class PhotoAccess { NONE, PARTIAL, FULL }

/**
 * 相册权限的统一判断：按系统版本映射权限名，把「无 / 部分 / 完整」归一成 [PhotoAccess]。
 *
 * 这里只做判断，绝不弹系统授权框；弹框和申请交给 GalleryScreen 的 launcher。
 */
// 低版本要引用已废弃的 READ_EXTERNAL_STORAGE，统一在 object 上压制
@Suppress("DEPRECATION")
object GalleryPermission {

    /** 图片权限：Android 13+ 用 READ_MEDIA_IMAGES，以下用 READ_EXTERNAL_STORAGE。 */
    val imagePermission: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    /** 视频权限：Android 13+ 单独申请 READ_MEDIA_VIDEO；以下已包含在存储权限里（null 表示无需单独申请）。 */
    val videoPermission: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        null
    }

    fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * 图片权限等级：完整授权 → FULL；Android 14+ 只授权了部分照片 → PARTIAL；否则 NONE。
     * 「部分照片」的标志是 READ_MEDIA_VISUAL_USER_SELECTED 已授，而 READ_MEDIA_IMAGES 未授。
     */
    fun photoAccess(context: Context): PhotoAccess {
        if (granted(context, imagePermission)) return PhotoAccess.FULL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        ) {
            return PhotoAccess.PARTIAL
        }
        return PhotoAccess.NONE
    }

    /** 有没有视频权限；不需要单独申请视频权限的版本恒为 true。 */
    fun hasVideo(context: Context): Boolean {
        val p = videoPermission
        return p == null || granted(context, p)
    }
}
