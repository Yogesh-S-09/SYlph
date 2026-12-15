package eu.kanade.tachiyomi.network.interceptor

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Notices a site's Cloudflare check. Extensions look for an interceptor of this name in the
 * client. Mihon passes the check in a hidden web view; Sylph asks the user to open the site
 * in its own web page once, whose cookies the client then sends.
 */
class CloudflareInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (response.code in CHALLENGE_CODES && response.header("Server").orEmpty().contains("cloudflare", ignoreCase = true) &&
            response.peekBody(PEEK).string().let { body -> MARKERS.any { it in body } }
        ) {
            response.close()
            throw IOException("${chain.request().url.host} asks for a browser check. Open the site in Sylph's web page, pass the check, then try again.")
        }
        return response
    }

    private companion object {
        val CHALLENGE_CODES = setOf(403, 503)
        val MARKERS = listOf("cf-chl", "challenge-platform", "Just a moment", "cf_chl_opt")
        const val PEEK = 64L * 1024
    }
}
