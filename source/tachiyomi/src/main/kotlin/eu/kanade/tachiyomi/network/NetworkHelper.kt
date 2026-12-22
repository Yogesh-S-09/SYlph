@file:Suppress("unused")

package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * The HTTP client extensions use (`network.client`): Sylph's browser user agent and the
 * WebView's cookies, so a bot check passed in Sylph's web page lets the source through.
 */
class NetworkHelper(base: OkHttpClient, private val userAgent: () -> String) {
    val cookieJar: CookieJar = AndroidCookieJar()

    val client: OkHttpClient = base.newBuilder()
        // First, as in Mihon: an extension's crash in a request becomes an IOException (some
        // extensions check that it is there).
        .apply { interceptors().add(0, UncaughtExceptionInterceptor()) }
        .cookieJar(cookieJar)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.MINUTES)
        // Extensions check for interceptors of these names, as Mihon's client has them.
        .addInterceptor(UserAgentInterceptor(::defaultUserAgentProvider))
        .addInterceptor(CloudflareInterceptor())
        .build()

    @Deprecated("The regular client handles Cloudflare by default")
    val cloudflareClient: OkHttpClient = client

    fun defaultUserAgentProvider(): String = userAgent()
}

class AndroidCookieJar : CookieJar {
    private val manager: CookieManager? by lazy { runCatching { CookieManager.getInstance() }.getOrNull() }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val m = manager ?: return
        cookies.forEach { m.setCookie(url.toString(), it.toString()) }
        // Written to disk now: phones that kill apps in the background (ColorOS) would lose a
        // passed Cloudflare check before the WebView saved it on its own.
        if (cookies.isNotEmpty()) m.flush()
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val header = manager?.getCookie(url.toString()) ?: return emptyList()
        return header.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
    }

    fun get(url: HttpUrl): List<Cookie> = loadForRequest(url)

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
        val m = manager ?: return 0
        val cookies = m.getCookie(url.toString()) ?: return 0
        val names = cookies.split(';').map { it.substringBefore('=').trim() }.filter { cookieNames == null || it in cookieNames }
        names.forEach { m.setCookie(url.toString(), "$it=;Max-Age=$maxAge") }
        return names.size
    }
}
