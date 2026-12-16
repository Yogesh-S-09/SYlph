package com.msy.sylph.source.lnreader

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import java.io.Closeable
import java.io.IOException
import java.nio.charset.Charset
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runs LNReader plugins: CommonJS JavaScript, each in its own QuickJS context with the APIs
 * LNReader gives them (fetch, storage, cheerio, dayjs …, see runtime.js). Requests go through
 * [http], so its cookie jar and proxy settings apply to plugins too.
 */
class PluginRuntime(
    private val http: OkHttpClient,
    private val userAgent: () -> String,
    private val log: (pluginId: String, level: String, message: String) -> Unit = { _, _, _ -> },
) {
    private val preludeLock = Mutex()
    private var prelude: List<ByteArray>? = null

    /**
     * Loads [code] (a compiled plugin) with [storage] as its `@libs/storage`. [name] is used in
     * messages until the plugin has said its own.
     */
    suspend fun load(code: String, storage: KeyValueStore, name: String): LnPlugin {
        val js = QuickJs.create(Dispatchers.Default)
        try {
            js.memoryLimit = MEMORY_LIMIT
            js.maxStackSize = STACK_SIZE
            val bridge = HostBridge(http, userAgent, storage) { level, message -> log(name, level, message) }
            bridge.bind(js)
            for (bytecode in preludeBytecode(js)) js.evaluate<Any?>(bytecode)
            val info = try {
                LnJson.pluginInfo(js.evaluate<String>("__sylphLoad(${jsString(code)})", "$name.js", false))
            } catch (e: QuickJsException) {
                throw SourceException("$name could not be loaded: ${jsMessage(e.message) ?: "it isn't a working plugin"}", e)
            }
            return LnPlugin(info, js, bridge)
        } catch (e: Throwable) {
            js.close()
            throw e
        }
    }

    /**
     * A context with the same browser-like globals plugins get (fetch, timers, cheerio as
     * `__sylphLibs.cheerio`, URL, TextDecoder …) but no plugin: for other kinds of JavaScript
     * sources (Paperback's), which add their own runtime on top with [JsEngine.evaluate].
     */
    suspend fun engine(storage: KeyValueStore, name: String): JsEngine {
        val js = QuickJs.create(Dispatchers.Default)
        try {
            js.memoryLimit = MEMORY_LIMIT
            js.maxStackSize = STACK_SIZE
            val bridge = HostBridge(http, userAgent, storage) { level, message -> log(name, level, message) }
            bridge.bind(js)
            for (bytecode in preludeBytecode(js)) js.evaluate<Any?>(bytecode)
            return JsEngine(name, js, bridge)
        } catch (e: Throwable) {
            js.close()
            throw e
        }
    }

    /** libs.js and runtime.js, compiled once: every plugin context runs the same bytecode. */
    private suspend fun preludeBytecode(js: QuickJs): List<ByteArray> = preludeLock.withLock {
        prelude ?: listOf("libs.js", "runtime.js").map { file ->
            val source = PluginRuntime::class.java.getResourceAsStream("/lnreader/$file")
                ?.use { it.readBytes().decodeToString() }
                ?: error("lnreader/$file is missing from the app")
            js.compile(source, file, false)
        }.also { prelude = it }
    }

    private companion object {
        const val MEMORY_LIMIT = 128L * 1024 * 1024
        const val STACK_SIZE = 1024L * 1024
    }
}

/** A loaded plugin. Calls are made one at a time; close it when it is no longer needed. */
class LnPlugin internal constructor(
    val info: PluginInfo,
    private val js: QuickJs,
    private val bridge: HostBridge,
) : Closeable {
    private val mutex = Mutex()
    @Volatile private var closed = false

    /** Popular novels, or the latest updated ones; [filters] are the filter values to use. */
    suspend fun popular(page: Int, latest: Boolean = false, filters: JSONObject? = null): List<NovelItem> = refusedIfEmpty {
        LnJson.novels(call("popularNovels", JSONArray().put(page).put(latest).put(filters ?: JSONObject.NULL), SHORT_CALL_MS))
    }

    suspend fun search(query: String, page: Int): List<NovelItem> = refusedIfEmpty {
        LnJson.novels(call("searchNovels", JSONArray().put(query).put(page), SHORT_CALL_MS))
    }

    suspend fun novel(path: String): SourceNovel = refusedIfEmpty {
        LnJson.novel(call("parseNovel", JSONArray().put(path), LONG_CALL_MS), path)
    }

    /** Chapters on [page] of a novel whose chapter list comes in pages. */
    suspend fun chapterPage(path: String, page: String): List<ChapterItem> = refusedIfEmpty {
        LnJson.page(call("parsePage", JSONArray().put(path).put(page), LONG_CALL_MS))
    }

    /** The chapter's text, as HTML. */
    suspend fun chapter(path: String): String = refusedIfEmpty {
        LnJson.string(call("parseChapter", JSONArray().put(path), SHORT_CALL_MS))?.takeIf { it.isNotBlank() }
            ?: throw SourceException("The source returned no text for this chapter")
    }

    /**
     * Many plugins don't notice when a site refuses them (a bot check, a block) and return
     * nothing, or fail parsing the refusal page: say what the site did instead.
     */
    private inline fun <T> refusedIfEmpty(block: () -> T): T {
        val result = try {
            block()
        } catch (e: SourceException) {
            bridge.refusal?.let { throw SourceException(it, e) }
            throw e
        }
        if (result is Collection<*> && result.isEmpty()) bridge.refusal?.let { throw SourceException(it) }
        return result
    }

    /** The web address of a novel or chapter page, to open it in a browser. */
    suspend fun webUrl(path: String, isNovel: Boolean): String? =
        LnJson.string(call("resolveUrl", JSONArray().put(path).put(isNovel), SHORT_CALL_MS))

    private suspend fun call(method: String, args: JSONArray, timeoutMs: Long): String = mutex.withLock {
        if (closed) throw SourceException("${info.name} was unloaded. Try again.")
        bridge.startCall()
        try {
            withTimeout(timeoutMs) {
                js.evaluate<String>("await __sylphCall(${jsString(method)}, ${jsString(args.toString())})", "call.js", false)
            }
        } catch (e: TimeoutCancellationException) {
            throw SourceException("${info.name} took too long to answer", e)
        } catch (e: QuickJsException) {
            throw SourceException(jsMessage(e.message) ?: "${info.name} failed", e)
        } finally {
            bridge.endCall()
        }
    }

    /** Frees the engine once a call in progress (another screen's, say) has finished. */
    override fun close() {
        if (closed) return
        closed = true
        closer.launch {
            mutex.withLock {
                bridge.endCall()
                js.close()
            }
        }
    }

    private companion object {
        val closer = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        const val SHORT_CALL_MS = 90_000L

        /** A novel's page may fetch many chapter-list pages. */
        const val LONG_CALL_MS = 300_000L
    }
}

/**
 * A JavaScript context of its own (see [PluginRuntime.engine]). Evaluations run one at a time;
 * each may `await`, and its requests end with it. Close it when it is no longer needed.
 */
class JsEngine internal constructor(
    private val name: String,
    private val js: QuickJs,
    private val bridge: HostBridge,
) : Closeable {
    private val mutex = Mutex()
    @Volatile private var closed = false

    /**
     * Runs [code] (which may use `await`) and returns its value as a string (null for none).
     * Errors come back as [SourceException]s with the script's message.
     */
    suspend fun evaluate(code: String, file: String = "call.js", timeoutMs: Long = 90_000): String? = mutex.withLock {
        if (closed) throw SourceException("$name was unloaded. Try again.")
        bridge.startCall()
        try {
            withTimeout(timeoutMs) { js.evaluate<Any?>(code, file, false)?.toString() }
        } catch (e: TimeoutCancellationException) {
            throw SourceException("$name took too long to answer", e)
        } catch (e: QuickJsException) {
            bridge.refusal?.let { throw SourceException(it, e) }
            throw SourceException(jsMessage(e.message) ?: "$name failed", e)
        } finally {
            bridge.endCall()
        }
    }

    /** Why a site refused a request in the last evaluation (a bot check, a block), if one did. */
    val refusal: String? get() = bridge.refusal

    override fun close() {
        if (closed) return
        closed = true
        engineCloser.launch {
            mutex.withLock {
                bridge.endCall()
                js.close()
            }
        }
    }

    private companion object {
        val engineCloser = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

/** [text] as a JavaScript string literal (for building calls to [JsEngine.evaluate]). */
fun jsLiteral(text: String): String = jsString(text)

/** A JavaScript error's message for the reader: without "Error: " and the stack's "at …" lines. */
internal fun jsMessage(raw: String?): String? = raw
    ?.lineSequence()
    ?.takeWhile { !it.trimStart().startsWith("at ") }
    ?.joinToString("\n")
    ?.trim()
    ?.removePrefix("Error: ")
    ?.trim()
    ?.ifBlank { null }

/** A plugin's `@libs/storage`: string values by key, kept between runs. */
interface KeyValueStore {
    fun get(key: String): String?
    fun set(key: String, value: String)
    fun delete(key: String)
    fun keys(): List<String>
    fun clear()
}

/** What bot-check pages say (Cloudflare's "Just a moment…", DDoS-Guard …). */
private val CHALLENGE_MARKS = listOf(
    "just a moment", "cf-chl", "challenge-platform", "attention required! | cloudflare", "bot verification", "ddos-guard",
    "checking your browser",
)

/** What runtime.js calls as `__host`: requests, timers, storage, charsets, logging. */
internal class HostBridge(
    private val http: OkHttpClient,
    private val userAgent: () -> String,
    private val storage: KeyValueStore,
    private val log: (level: String, message: String) -> Unit,
) {
    private class Body(val bytes: ByteArray, val contentType: String?)

    private val bodies = ConcurrentHashMap<Int, Body>()
    private val calls = ConcurrentHashMap<Int, Call>()
    private val sleepers = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()
    private val nextBody = AtomicInteger()
    private val noRedirects by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    fun bind(js: QuickJs) {
        js.define("__host") {
            function("log") { args ->
                log(args.getOrNull(0)?.toString() ?: "log", args.getOrNull(1)?.toString().orEmpty())
                null
            }
            function("userAgent") { _ -> userAgent() }
            // The sleep starts on another thread, so a timer may be cleared before its sleep
            // has begun: whichever comes first creates the entry, and an early wake ends the
            // sleep as soon as it starts.
            asyncFunction("sleep") { args ->
                val id = (args[0] as Number).toInt()
                val wake = sleepers.computeIfAbsent(id) { CompletableDeferred() }
                try {
                    withTimeoutOrNull((args[1] as Number).toLong()) { wake.await() }
                } finally {
                    sleepers.remove(id)
                }
                null
            }
            function("wake") { args ->
                sleepers.computeIfAbsent((args[0] as Number).toInt()) { CompletableDeferred() }.complete(Unit)
                null
            }
            asyncFunction("fetch") { args -> fetch(args[0] as String) }
            function("cancelFetch") { args ->
                calls.remove((args[0] as Number).toInt())?.cancel()
                null
            }
            function("bodyText") { args -> decode(body(args[0]).bytes, args.getOrNull(1)?.toString()) }
            function("bodyBase64") { args -> Base64.getEncoder().encodeToString(body(args[0]).bytes) }
            function("decode") { args -> decode(Base64.getDecoder().decode(args[0] as String), args.getOrNull(1)?.toString()) }
            function("storageGet") { args -> storage.get(args[0] as String) }
            function("storageSet") { args ->
                storage.set(args[0] as String, args[1] as String)
                null
            }
            function("storageDelete") { args ->
                storage.delete(args[0] as String)
                null
            }
            function("storageKeys") { _ -> JSONArray(storage.keys()).toString() }
            function("storageClear") { _ ->
                storage.clear()
                null
            }
        }
    }

    /** Why a site refused a request during the current call (a bot check, a block), if one did. */
    @Volatile
    var refusal: String? = null
        private set

    fun startCall() {
        refusal = null
    }

    /** Response bodies are kept until the plugin call that fetched them has returned. */
    fun endCall() {
        bodies.clear()
        calls.values.forEach { it.cancel() }
        calls.clear()
        sleepers.values.forEach { it.complete(Unit) }
    }

    private fun body(id: Any?): Body =
        bodies[(id as Number).toInt()] ?: throw IllegalStateException("The response body is no longer available")

    private suspend fun fetch(wire: String): String {
        val o = JSONObject(wire)
        val id = o.getInt("id")
        val method = o.optString("method", "GET").ifBlank { "GET" }.uppercase()
        val builder = try {
            Request.Builder().url(o.getString("url"))
        } catch (e: IllegalArgumentException) {
            throw IOException("Not a web address: ${o.optString("url")}")
        }
        var contentType: String? = null
        val headers = o.optJSONArray("headers") ?: JSONArray()
        val bodyJson = o.optJSONObject("body")
        for (i in 0 until headers.length()) {
            val pair = headers.getJSONArray(i)
            val name = pair.getString(0)
            val value = pair.getString(1)
            when (name.lowercase()) {
                // OkHttp sets these itself (and only unzips what it asked to be zipped).
                "accept-encoding", "content-length", "host", "connection", "transfer-encoding" -> Unit
                "content-type" -> {
                    contentType = value
                    // A form's boundary is OkHttp's to choose.
                    if (bodyJson?.optString("type") != "form") builder.header(name, value)
                }
                else -> builder.header(name, value)
            }
        }
        val body: RequestBody? = bodyJson?.let { b ->
            when (b.optString("type")) {
                "form" -> {
                    val fields = b.optJSONArray("fields") ?: JSONArray()
                    val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                    for (i in 0 until fields.length()) {
                        val f = fields.getJSONArray(i)
                        form.addFormDataPart(f.getString(0), f.getString(1))
                    }
                    if (fields.length() == 0) form.addFormDataPart("", "")
                    form.build()
                }
                "base64" -> Base64.getDecoder().decode(b.getString("data")).toRequestBody(contentType?.toMediaTypeOrNull())
                else -> b.optString("text").encodeToByteArray().toRequestBody(contentType?.toMediaTypeOrNull())
            }
        }
        when (method) {
            // As in browsers, a GET or HEAD request carries no body.
            "GET", "HEAD" -> builder.method(method, null)
            "POST", "PUT", "PATCH", "PROPPATCH", "REPORT" -> builder.method(method, body ?: ByteArray(0).toRequestBody(null))
            else -> builder.method(method, body)
        }

        val client = if (o.optString("redirect") == "manual") noRedirects else http
        val call = client.newCall(builder.build())
        calls[id] = call
        val fetched = try {
            call.await()
        } finally {
            calls.remove(id)
        }
        log("debug", "$method ${fetched.url} → ${fetched.code}, ${fetched.bytes.size} bytes")
        if (refusal == null) refusal = refusalOf(fetched)
        val bodyId = nextBody.incrementAndGet()
        bodies[bodyId] = Body(fetched.bytes, fetched.headers["Content-Type"])
        return JSONObject()
            .put("id", bodyId)
            .put("status", fetched.code)
            .put("statusText", fetched.message)
            .put("url", fetched.url)
            .put("redirected", fetched.redirected)
            .put("headers", JSONArray(fetched.headers.map { (k, v) -> JSONArray().put(k).put(v) }))
            .toString()
    }

    private class Fetched(val code: Int, val message: String, val url: String, val redirected: Boolean, val headers: Headers, val bytes: ByteArray)

    private fun refusalOf(f: Fetched): String? {
        val host = f.url.toHttpUrlOrNull()?.host ?: f.url
        val challenge = f.headers["cf-mitigated"].equals("challenge", ignoreCase = true) ||
            (f.code == 403 || f.code == 503) && looksLikeChallenge(f.bytes)
        return when {
            challenge -> "$host is checking for bots (HTTP ${f.code})"
            f.code == 401 -> "$host asks to sign in (HTTP 401)"
            f.code == 403 -> "$host blocked the request (HTTP 403)"
            f.code == 429 -> "$host got too many requests (HTTP 429). Wait a while, then try again."
            f.code == 503 -> "$host is unavailable or checking for bots (HTTP 503)"
            else -> null
        }
    }

    private fun looksLikeChallenge(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 64 * 1024), Charsets.UTF_8).lowercase()
        return CHALLENGE_MARKS.any { it in head }
    }

    /** Runs the call; the body is read on OkHttp's thread. */
    private suspend fun Call.await(): Fetched = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val fetched = try {
                    response.use { r ->
                        val length = r.body.contentLength()
                        if (length > MAX_BODY) throw IOException("The page is too large (${length / 1_000_000} MB)")
                        Fetched(r.code, r.message, r.request.url.toString(), r.priorResponse != null, r.headers, r.body.bytes())
                    }
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                    return
                }
                if (cont.isActive) cont.resume(fetched)
            }
        })
    }

    private fun decode(bytes: ByteArray, label: String?): String {
        val charset = label?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, charset).removePrefix("﻿")
    }

    private companion object {
        const val MAX_BODY = 50L * 1024 * 1024
    }
}

/** [text] as a JavaScript string literal; everything outside printable ASCII is escaped. */
internal fun jsString(text: String): String {
    val sb = StringBuilder(text.length + 16).append('"')
    for (c in text) {
        when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c.code < 0x20 || c.code > 0x7e -> sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> sb.append(c)
        }
    }
    return sb.append('"').toString()
}
