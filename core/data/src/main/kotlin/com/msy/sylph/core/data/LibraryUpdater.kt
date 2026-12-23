package com.msy.sylph.core.data

import com.msy.sylph.core.model.Shelf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A series the last library update couldn't check, and why. */
data class UpdateError(
    val key: String,
    val title: String,
    val source: String,
    val message: String,
    val at: Long,
)

/**
 * Checks the library's online books for new chapters, as TachiyomiSY's library update: the
 * sources are checked side by side (a few at a time), the books of one source one after
 * another, gently. One update runs at a time, whichever screen starts it; [onStart] lets the
 * app show it (a notification that keeps it going in the background).
 */
class LibraryUpdater(
    private val repo: LibraryRepository,
    private val scope: CoroutineScope,
    private val errorsFile: File,
    /** Installed extensions have been loaded (before that, every source looks missing). */
    private val extensionsReady: Flow<Boolean> = flowOf(true),
    /** A missing source's name from the extension repositories ("Name (extension)"), if they list it. */
    private val repositoryName: (source: String) -> String? = { null },
    /** Changes when the repositories' lists do (names may be known then). */
    private val repositoriesChanged: Flow<Any?> = flowOf(Unit),
    private val onStart: () -> Unit = {},
) {
    /** The update in progress: books checked of all, and the ones being checked now. */
    data class Progress(val done: Int, val total: Int, val current: List<String>, val shelf: Shelf?)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _results = MutableSharedFlow<LibraryRepository.OnlineUpdate>(extraBufferCapacity = 4)

    /** Each finished update's result (new chapters, failures). */
    val results: SharedFlow<LibraryRepository.OnlineUpdate> = _results.asSharedFlow()

    private val _errors = MutableStateFlow(readErrors())

    /** Series the updates couldn't check (More › Library update errors). */
    val errors: StateFlow<List<UpdateError>> = _errors.asStateFlow()

    private var job: Job? = null

    init {
        // A series fixed by hand (opened and refreshed, or retried) leaves the errors list at once.
        scope.launch { repo.refreshed.collect { key -> if (_errors.value.any { it.key == key }) clearErrors(listOf(key)) } }
    }

    private val namesFile = File(errorsFile.parentFile, "source-names.json")
    private val sourceNames = MutableStateFlow(readNames())

    /**
     * Library series whose source's extension isn't installed (after a restore, say), as
     * errors of their own: "Source not found: <source> (extension not installed)". They leave once it is.
     */
    val missingExtensions: Flow<List<UpdateError>> = combine(repo.library, extensionsReady, sourceNames, repositoriesChanged) { books, ready, names, _ ->
        if (!ready) return@combine emptyList()
        books.filter { repo.isOnline(it.key) && repo.onlineSourceName(it.key) == null }.map { b ->
            val source = WebKey.parse(b.key)?.first.orEmpty()
            val name = names[source] ?: repositoryName(source) ?: sourceLabel(source)
            UpdateError(b.key, b.title, name, "Source not found: $name (extension not installed)", 0)
        }
    }

    /** What More › Library update errors lists: update failures and series missing their extension. */
    val allErrors: Flow<List<UpdateError>> = combine(errors, missingExtensions) { failed, missing ->
        val missingKeys = missing.mapTo(HashSet()) { it.key }
        missing + failed.filterNot { it.key in missingKeys }
    }

    /** Names sources by their library key ("tachiyomi.<id>"), from a restored backup. */
    fun rememberSourceNames(names: Map<String, String>) {
        if (names.isEmpty()) return
        val all = sourceNames.value + names
        sourceNames.value = all
        scope.launch(Dispatchers.IO) { runCatching { namesFile.writeText(JSONObject(all as Map<*, *>).toString()) } }
    }

    private fun readNames(): Map<String, String> = runCatching {
        val o = JSONObject(namesFile.readText())
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    private fun sourceLabel(source: String) = when {
        source.startsWith(ComicBackups.PREFIX) -> "Mihon source ${source.removePrefix(ComicBackups.PREFIX)}"
        source.startsWith("aniyomi.") -> "Aniyomi source ${source.removePrefix("aniyomi.")}"
        else -> source
    }

    /**
     * Starts an update of [shelf]'s online books (every library's with null), or only of [keys]
     * (Retry on the errors page); one update at a time.
     */
    fun start(shelf: Shelf? = null, keys: Set<String>? = null) {
        if (job?.isActive == true) return
        _progress.value = Progress(0, 0, emptyList(), shelf)
        onStart()
        job = scope.launch {
            try {
                _results.emit(run(shelf, keys))
            } finally {
                _progress.value = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(shelf: Shelf?, keys: Set<String>?): LibraryRepository.OnlineUpdate {
        val books = repo.library.first().filter {
            repo.isOnline(it.key) && it.inLibrary && (shelf == null || it.shelf == shelf) && (keys == null || it.key in keys)
        }
        val bySource = books.groupBy { WebKey.parse(it.key)?.first.orEmpty() }
        val updated = java.util.Collections.synchronizedList(ArrayList<Pair<String, Int>>())
        val failed = java.util.Collections.synchronizedList(ArrayList<UpdateError>())
        val checking = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        val finished = java.util.Collections.synchronizedSet(HashSet<String>())
        var done = 0
        fun report() = _progress.update { Progress(done, books.size, synchronized(checking) { checking.toList() }, shelf) }
        fun error(book: LibraryBook, message: String) = UpdateError(
            book.key, book.title, repo.onlineSourceName(book.key) ?: "Source not installed", message, System.currentTimeMillis(),
        )
        report()
        val slots = Semaphore(PARALLEL_SOURCES)
        try {
            coroutineScope {
                bySource.values.map { group ->
                    async {
                        slots.withPermit {
                            for ((i, book) in group.withIndex()) {
                                if (i > 0) delay(UPDATE_PAUSE_MS)
                                checking += book.title
                                report()
                                var blocked: String? = null
                                repo.refreshOnline(book.key)
                                    .onSuccess { added -> if (added > 0) updated += book.title to added }
                                    .onFailure { e ->
                                        if (e is CancellationException) throw e
                                        val message = e.message?.lineSequence()?.firstOrNull()?.take(200) ?: "The source failed"
                                        failed += error(book, message)
                                        if (isBlock(message)) blocked = message
                                    }
                                finished += book.key
                                checking -= book.title
                                synchronized(this@LibraryUpdater) { done++ }
                                report()
                                // The site refuses (a bot check, a block): its other series would only
                                // fail too. They wait in the errors list for WebView and Retry.
                                val reason = blocked
                                if (reason != null) {
                                    group.drop(i + 1).forEach { rest ->
                                        failed += error(rest, reason)
                                        finished += rest.key
                                    }
                                    synchronized(this@LibraryUpdater) { done += group.size - i - 1 }
                                    report()
                                    break
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        } catch (e: CancellationException) {
            // Cancelled: what wasn't checked waits in the errors list, to be retried.
            withContext(kotlinx.coroutines.NonCancellable) {
                val stopped = books.filter { it.key !in finished }.map { error(it, "Stopped: the update was cancelled") }
                saveErrors(books.filter { it.key in finished }.mapTo(HashSet()) { it.key } + stopped.map { it.key }, failed + stopped)
            }
            throw e
        }
        saveErrors(books.mapTo(HashSet()) { it.key }, failed)
        return LibraryRepository.OnlineUpdate(books.size, updated.toList(), failed.map { it.title to it.message })
    }

    /** The books checked now leave the errors list, or go back in with what failed this time. */
    private suspend fun saveErrors(checked: Set<String>, failed: List<UpdateError>) {
        val errors = _errors.value.filterNot { it.key in checked } + failed
        _errors.value = errors
        withContext(Dispatchers.IO) { writeErrors(errors) }
    }

    /** A site refusing readers (a bot check, a block, too many requests), not one series failing. */
    private fun isBlock(message: String): Boolean =
        BLOCKS.any { message.contains(it, ignoreCase = true) } || BLOCK_CODES.containsMatchIn(message)

    /** Forgets [keys]' errors (fixed, migrated, or removed from the library). */
    fun clearErrors(keys: Collection<String>? = null) {
        val left = if (keys == null) emptyList() else _errors.value.filterNot { it.key in keys }
        _errors.value = left
        scope.launch(Dispatchers.IO) { writeErrors(left) }
    }

    private fun readErrors(): List<UpdateError> = runCatching {
        val a = JSONArray(errorsFile.readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            UpdateError(o.getString("key"), o.optString("title"), o.optString("source"), o.optString("message"), o.optLong("at"))
        }
    }.getOrDefault(emptyList())

    private fun writeErrors(errors: List<UpdateError>) {
        runCatching {
            errorsFile.parentFile?.mkdirs()
            errorsFile.writeText(
                JSONArray(errors.map { JSONObject().put("key", it.key).put("title", it.title).put("source", it.source).put("message", it.message).put("at", it.at) }).toString(),
            )
        }
    }

    companion object {
        /** Sources checked at the same time (each still one book after another). */
        const val PARALLEL_SOURCES = 5

        private val BLOCKS = listOf(
            "browser check", "cloudflare", "checking for bots", "bot verification", "blocked the request",
            "too many requests",
        )

        /** Mihon's "HTTP error 403", Sylph's "(HTTP 503)" … */
        private val BLOCK_CODES = Regex("""HTTP(\s+error)?\s*(403|429|503)\b""", RegexOption.IGNORE_CASE)

        /** A pause between books of one source: sites block readers that fetch too fast. */
        private const val UPDATE_PAUSE_MS = 500L
    }
}
