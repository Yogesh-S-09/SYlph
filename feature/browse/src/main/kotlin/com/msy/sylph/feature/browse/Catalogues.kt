package com.msy.sylph.feature.browse

import android.content.Context
import androidx.core.content.edit
import com.msy.sylph.source.opds.DigestChallenge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** An OPDS catalogue in Browse: Project Gutenberg, or the user's own Calibre / Kavita / Komga server. */
data class Catalogue(
    val id: String,
    val title: String,
    val url: String,
    /**
     * Search address with `{searchTerms}`, for catalogues whose own search description is
     * missing or broken (Project Gutenberg's answers 404).
     */
    val searchTemplate: String? = null,
    val username: String? = null,
    val password: String? = null,
) {
    val host: String get() = url.toHttpUrlOrNull()?.host ?: url
    val hasSignIn: Boolean get() = !username.isNullOrBlank()
}

/**
 * The catalogues in Browse, and which library books came from which catalogue entries.
 * Kept in the "browse" preferences, which backups include; user names and passwords live
 * in "browse_secrets", which backups (Sylph's and Android's) leave out.
 */
class CatalogueStore(context: Context) {
    private val prefs = context.getSharedPreferences("browse", Context.MODE_PRIVATE)
    private val secrets = context.getSharedPreferences("browse_secrets", Context.MODE_PRIVATE)

    private val _catalogues = MutableStateFlow(load())
    val catalogues: StateFlow<List<Catalogue>> = _catalogues.asStateFlow()

    fun get(id: String): Catalogue? = _catalogues.value.firstOrNull { it.id == id }

    /** Adds [catalogue], or replaces the one with its id. */
    fun save(catalogue: Catalogue) {
        val list = _catalogues.value.toMutableList()
        val i = list.indexOfFirst { it.id == catalogue.id }
        if (i >= 0) list[i] = catalogue else list += catalogue
        persist(list)
    }

    fun remove(id: String) = persist(_catalogues.value.filterNot { it.id == id })

    fun newId(): String = UUID.randomUUID().toString()

    /** Puts the presets that were removed back. */
    fun restorePresets() = persist(_catalogues.value + PRESETS.filter { p -> _catalogues.value.none { it.id == p.id } })

    val missingPresets: Boolean get() = PRESETS.any { p -> _catalogues.value.none { it.id == p.id } }

    /** The library book downloaded from any of [keys] (entry ids, download addresses), if any. */
    fun bookFor(keys: List<String>): String? = keys.firstNotNullOfOrNull { prefs.getString(BOOK_PREFIX + it, null) }

    fun rememberBook(bookKey: String, keys: List<String>) = prefs.edit { keys.forEach { putString(BOOK_PREFIX + it, bookKey) } }

    /** How each server (scheme, host and port) asked to sign in last: answered straight away next time. */
    private val schemes = ConcurrentHashMap<String, Any>()

    /**
     * Signs requests in with the user name and password of the catalogue on their server (same
     * scheme, host and port), unless a request carries its own. Digest sign-in (Calibre's on
     * http) sends only a hash of the password; Basic sends the password itself, so over plain
     * http it is only sent once the server asks for it. OkHttp drops the header on a redirect
     * to another server.
     */
    val signIn = Interceptor { chain ->
        val request = chain.request()
        val login = if (request.header("Authorization") == null) loginFor(request.url) else null
        if (login == null) return@Interceptor chain.proceed(request)
        val (user, password) = login
        val origin = "${request.url.scheme}://${request.url.host}:${request.url.port}"
        val known = schemes[origin]
        val first = when {
            known is DigestChallenge -> request.signedIn(known.authorization(request.method, pathOf(request), user, password))
            known == BASIC || request.url.isHttps -> request.signedIn(Credentials.basic(user, password, Charsets.UTF_8))
            else -> request
        }
        val response = chain.proceed(first)
        if (response.code != 401) return@Interceptor response

        // Asked to sign in: Digest when offered (the password isn't sent), else Basic.
        val challenges = response.challenges()
        val digest = challenges.firstOrNull { it.scheme.equals("Digest", ignoreCase = true) }?.let { DigestChallenge.parse(it.authParams) }
        val sent = first.header("Authorization")
        val retry = when {
            // The first answer to this challenge, or a new nonce after the old one expired.
            digest != null && (sent?.startsWith("Digest", ignoreCase = true) != true || digest.stale) -> {
                schemes[origin] = digest
                first.signedIn(digest.authorization(first.method, pathOf(first), user, password))
            }
            digest == null && sent == null && challenges.any { it.scheme.equals("Basic", ignoreCase = true) } -> {
                schemes[origin] = BASIC
                first.signedIn(Credentials.basic(user, password, Charsets.UTF_8))
            }
            // Turned down: the user name or password is wrong (or the sign-in kind unknown).
            else -> return@Interceptor response
        }
        response.close()
        chain.proceed(retry)
    }

    private fun Request.signedIn(authorization: String): Request = newBuilder().header("Authorization", authorization).build()

    /** The request's path and query, as Digest signs it. */
    private fun pathOf(request: Request): String =
        request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")

    private fun loginFor(url: HttpUrl): Pair<String, String>? = _catalogues.value.firstOrNull { c ->
        val u = c.url.toHttpUrlOrNull()
        c.hasSignIn && u != null && u.scheme == url.scheme && u.host.equals(url.host, ignoreCase = true) && u.port == url.port
    }?.let { it.username!! to it.password.orEmpty() }

    private fun load(): List<Catalogue> {
        val json = prefs.getString(KEY_CATALOGUES, null) ?: return PRESETS // first start
        val list = runCatching {
            val array = JSONArray(json)
            (0 until array.length()).map { array.getJSONObject(it).toCatalogue() }
        }.getOrElse { return PRESETS }
        return list.map { c ->
            val login = secrets.getString(c.id, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (login == null) c else c.copy(username = login.optString("user").ifEmpty { null }, password = login.optString("password"))
        }
    }

    private fun persist(list: List<Catalogue>) {
        prefs.edit { putString(KEY_CATALOGUES, JSONArray(list.map { it.toJson() }).toString()) }
        secrets.edit {
            clear()
            list.filter { it.hasSignIn }.forEach { c ->
                putString(c.id, JSONObject().put("user", c.username).put("password", c.password.orEmpty()).toString())
            }
        }
        _catalogues.value = list
    }

    private fun Catalogue.toJson() = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("url", url)
        .apply { searchTemplate?.let { put("searchTemplate", it) } }

    private fun JSONObject.toCatalogue() = Catalogue(
        id = getString("id"),
        title = optString("title").ifBlank { "Catalogue" },
        url = getString("url"),
        searchTemplate = optString("searchTemplate").ifEmpty { null },
    )

    companion object {
        private const val KEY_CATALOGUES = "catalogues"
        private const val BOOK_PREFIX = "book:"

        /** In [schemes]: the server asked for Basic sign-in. */
        private val BASIC = Any()

        val GUTENBERG = Catalogue(
            id = "gutenberg",
            title = "Project Gutenberg",
            url = "https://www.gutenberg.org/ebooks.opds/",
            searchTemplate = "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}",
        )

        /** Free catalogues offered on first start. */
        val PRESETS = listOf(GUTENBERG)
    }
}
