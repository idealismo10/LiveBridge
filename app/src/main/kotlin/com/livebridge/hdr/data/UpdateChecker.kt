package com.livebridge.hdr.data

import com.livebridge.core.VersionCompare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** Gitee 上的一条最新发行版信息。 */
data class ReleaseInfo(
    val version: String,
    val tag: String,
    val title: String,
    val notes: String,
    val downloadUrl: String?,
    val releaseUrl: String,
) {
    /** 下载时优先用发行版里的 APK，没有则退回发行版页面。 */
    val downloadTarget: String get() = downloadUrl ?: releaseUrl
}

/**
 * 检查更新：只在用户主动点击时访问一次 Gitee 公开 API。
 * 不携带照片、账号或其他用户信息；完全离线模式下界面不会调用这里。
 */
object UpdateChecker {
    private const val API =
        "https://gitee.com/api/v5/repos/idealismo10/LiveBridge/releases/latest"
    private const val RELEASE_PAGE =
        "https://gitee.com/idealismo10/LiveBridge/releases/tag/"

    suspend fun latest(): Result<ReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val obj = JSONObject(get(API))
            val tag = obj.optString("tag_name").trim()
            require(tag.isNotEmpty()) { "Gitee 返回的发行版缺少版本号" }
            val assets = obj.optJSONArray("assets")
            val apk = assets?.let { array ->
                (0 until array.length())
                    .asSequence()
                    .mapNotNull { array.optJSONObject(it) }
                    .firstOrNull { it.optString("name").lowercase().endsWith(".apk") }
                    ?.optString("browser_download_url")
                    ?.takeIf { it.isNotBlank() }
            }
            ReleaseInfo(
                version = VersionCompare.normalized(tag) ?: tag,
                tag = tag,
                title = obj.optString("name").ifBlank { tag },
                notes = obj.optString("body"),
                downloadUrl = apk,
                releaseUrl = RELEASE_PAGE + tag,
            )
        }
    }

    fun isNewer(latest: ReleaseInfo, currentVersion: String): Boolean =
        VersionCompare.compare(latest.tag, currentVersion) > 0

    private fun get(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "LiveBridge-UpdateCheck")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("Gitee 返回 HTTP $code")
            return connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
