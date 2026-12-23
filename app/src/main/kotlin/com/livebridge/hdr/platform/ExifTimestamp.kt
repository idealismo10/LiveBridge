package com.livebridge.hdr.platform

import android.media.ExifInterface
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 读取 JPG 的拍摄时间，用来把转换结果的文件时间、相册时间对齐到 EXIF 时间。
 *
 * 顺序：DateTimeOriginal → DateTimeDigitized → DateTime；有 OffsetTime* 就用它，
 * 没有按设备本地时区解释（和大多数相机/相册软件一致）。
 */
object ExifTimestamp {

    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

    fun read(jpgFile: File?): Long? {
        if (jpgFile == null || !jpgFile.isFile) return null
        return runCatching {
            val exif = ExifInterface(jpgFile.absolutePath)
            val candidates = listOf(
                ExifInterface.TAG_DATETIME_ORIGINAL to ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED to ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
                ExifInterface.TAG_DATETIME to ExifInterface.TAG_OFFSET_TIME,
            )
            for ((timeTag, offsetTag) in candidates) {
                val time = exif.getAttribute(timeTag)
                if (time.isNullOrBlank()) continue
                val millis = parse(time, exif.getAttribute(offsetTag))
                if (millis != null) return@runCatching millis
            }
            null
        }.getOrNull()
    }

    /** 解析 EXIF 时间字符串；格式不对或明显无效（1970 前的占位值）返回 null。 */
    fun parse(raw: String?, offset: String? = null): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val ldt = runCatching { LocalDateTime.parse(text, FORMAT) }.getOrNull() ?: return null
        if (ldt.year < 1970) return null
        val zone = offset?.trim()
            ?.takeIf { it.length >= 5 && (it[0] == '+' || it[0] == '-') }
            ?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }
            ?: ZoneId.systemDefault()
        return ldt.atZone(zone).toInstant().toEpochMilli()
    }
}
