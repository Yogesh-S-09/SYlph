package com.msy.sylph.about

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Where Sylph is published. */
object SylphLinks {
    const val REPOSITORY = "https://github.com/Yogesh-S-09/SYlph"
    const val RELEASES = "$REPOSITORY/releases"
    private const val LATEST_API = "https://api.github.com/repos/Yogesh-S-09/SYlph/releases/latest"

    internal val latestApi get() = LATEST_API
}

data class AppVersion(val name: String, val code: Long)

fun Context.appVersion(): AppVersion {
    val info = packageManager.getPackageInfo(packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    return AppVersion(info.versionName ?: "?", code)
}

data class Release(val tag: String, val name: String, val notes: String, val pageUrl: String, val apkUrl: String?)

sealed interface UpdateResult {
    data class Available(val release: Release) : UpdateResult
    data class UpToDate(val latest: String?) : UpdateResult
    data class Failed(val message: String) : UpdateResult
}

/**
 * Asks GitHub for the latest published release and compares its tag (e.g. "v0.2.0")
 * with [current]. This is the only network request Sylph makes on its own.
 */
suspend fun checkForUpdate(current: String): UpdateResult = withContext(Dispatchers.IO) {
    runCatching {
        val connection = (URL(SylphLinks.latestApi).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Sylph-Android")
        }
        try {
            when (connection.responseCode) {
                HttpURLConnection.HTTP_NOT_FOUND -> UpdateResult.UpToDate(null) // no release published yet
                HttpURLConnection.HTTP_OK -> {
                    val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    val assets = json.optJSONArray("assets")
                    val apk = (0 until (assets?.length() ?: 0))
                        .map { assets!!.getJSONObject(it).optString("browser_download_url") }
                        .firstOrNull { it.endsWith(".apk", ignoreCase = true) }
                    val release = Release(
                        tag = json.optString("tag_name"),
                        name = json.optString("name").ifBlank { json.optString("tag_name") },
                        notes = json.optString("body"),
                        pageUrl = json.optString("html_url", SylphLinks.RELEASES),
                        apkUrl = apk,
                    )
                    if (isNewer(release.tag, current)) UpdateResult.Available(release) else UpdateResult.UpToDate(release.tag)
                }
                else -> UpdateResult.Failed("GitHub answered ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }.getOrElse { UpdateResult.Failed(it.message ?: "No connection") }
}

/** True if version [candidate] ("v0.2.0") is later than [current] ("0.1.1"). */
internal fun isNewer(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        .split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}
