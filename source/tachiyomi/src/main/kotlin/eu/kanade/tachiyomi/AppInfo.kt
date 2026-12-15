@file:Suppress("unused")

package eu.kanade.tachiyomi

import android.app.Application
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** What some extensions ask about the app (their user agent, image formats). */
object AppInfo {
    fun getVersionCode(): Int = runCatching {
        val app = Injekt.get<Application>()
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(app.packageName, 0).versionCode
    }.getOrDefault(0)

    fun getVersionName(): String = runCatching {
        val app = Injekt.get<Application>()
        app.packageManager.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull() ?: "0"

    fun getSupportedImageMimeTypes(): List<String> = listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/avif", "image/heif")
}
