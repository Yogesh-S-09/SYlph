package com.msy.sylph.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.msy.sylph.core.data.Bookmark
import com.msy.sylph.core.data.Chapter
import com.msy.sylph.core.data.ChapterProgress
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.data.SearchHit
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.model.Installment
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the reader is: a character in a block of a chapter. */
data class ReaderPosition(
    val chapter: Int,
    val block: Int = 0,
    val char: Int = 0,
    /** Show the chapter's last page (going back from the next chapter). */
    val atEnd: Boolean = false,
)

data class ReaderUi(
    val title: String = "",
    val chapters: List<Installment> = emptyList(),
    val chapter: Chapter? = null,
    val position: ReaderPosition? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** Pages follow the voice while listening; false after the reader turns pages by hand. */
    val following: Boolean = true,
)

class ReaderViewModel(
    private val repo: LibraryRepository,
    private val session: ListeningSession,
    private val settingsStore: ReaderSettingsStore,
    private val bookKey: String,
    requestedChapter: Int?,
    /** Exact start (a bookmark): block / character in [requestedChapter]. */
    requestedBlock: Int? = null,
    requestedChar: Int? = null,
) : ViewModel() {

    private val _ui = MutableStateFlow(ReaderUi())
    val ui: StateFlow<ReaderUi> = _ui.asStateFlow()
    val listen: StateFlow<ListenState> = session.state
    val settings: StateFlow<ReaderSettings> = settingsStore.settings
    val chapterProgress: StateFlow<Map<Int, ChapterProgress>> =
        repo.chapterProgress(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private var saveJob: Job? = null
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            val book = repo.open(bookKey).getOrElse {
                _ui.update { s -> s.copy(loading = false, error = it.message ?: "Cannot open this book") }
                return@launch
            }
            val title = repo.withLibraryInfo(book.entry).title
            _ui.update { it.copy(title = title, chapters = book.installments) }

            val progress = repo.progress(bookKey)
            val last = book.installments.lastIndex.coerceAtLeast(0)
            // "Continue" (no chapter given) opens the first chapter not marked read.
            val continueAt = if (requestedChapter == null) {
                (repo.continueChapter(bookKey) ?: progress?.chapterIndex)?.coerceIn(0, last)
            } else {
                null
            }
            val start = when {
                requestedChapter != null && requestedBlock != null ->
                    ReaderPosition(requestedChapter.coerceIn(0, last), requestedBlock, requestedChar ?: 0)
                continueAt != null && continueAt == progress?.chapterIndex ->
                    ReaderPosition(progress.chapterIndex, progress.blockIndex, progress.charOffset)
                continueAt != null -> resumePosition(continueAt)
                requestedChapter != null && requestedChapter == progress?.chapterIndex ->
                    ReaderPosition(progress.chapterIndex, progress.blockIndex, progress.charOffset)
                requestedChapter != null ->
                    resumePosition(requestedChapter.coerceIn(0, book.installments.lastIndex.coerceAtLeast(0)))
                progress != null -> ReaderPosition(progress.chapterIndex, progress.blockIndex, progress.charOffset)
                else -> ReaderPosition(0)
            }
            open(start)
        }
        viewModelScope.launch {
            listen.collect { st -> follow(st) }
        }
    }

    fun updateSettings(transform: (ReaderSettings) -> ReaderSettings) = settingsStore.update(transform)

    val bookmarks: StateFlow<List<Bookmark>> =
        repo.bookmarks(bookKey).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Bookmarks the current chapter's [page] at its first line, with [note]. */
    fun addBookmark(page: ReaderPage, note: String) {
        val chapter = _ui.value.chapter ?: return
        val first = page.first
        viewModelScope.launch {
            repo.addBookmark(bookKey, chapter.index, first.blockIndex, first.start, pageSnippet(page), note)
        }
    }

    /** Bookmarks selected text: at its start, with the text itself as the snippet. */
    fun addBookmarkAt(block: Int, char: Int, snippet: String, note: String) {
        val chapter = _ui.value.chapter ?: return
        viewModelScope.launch { repo.addBookmark(bookKey, chapter.index, block, char, snippet, note) }
    }

    /** The selected text (whole paragraphs joined by spaces). */
    internal fun selectedText(sel: TextSelection): String {
        val blocks = _ui.value.chapter?.content?.blocks ?: return ""
        return (sel.start.block..sel.end.block).mapNotNull { b ->
            val text = blocks.getOrNull(b)?.text ?: return@mapNotNull null
            sel.rangeIn(b, text.length)?.let { r -> text.substring(r.first.coerceAtMost(text.length), (r.last + 1).coerceAtMost(text.length)) }
        }.joinToString(" ").trim()
    }

    /** Reads aloud from [block] / [char] of the open chapter. */
    fun listenAt(block: Int, char: Int) {
        val chapter = _ui.value.chapter ?: return
        _ui.update { it.copy(following = true) }
        viewModelScope.launch {
            session.play(bookKey, chapter.index, block, char).onFailure { e -> _ui.update { it.copy(error = e.message) } }
        }
    }

    fun setBookmarkNote(id: Long, note: String) {
        viewModelScope.launch { repo.setBookmarkNote(bookKey, id, note) }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { repo.deleteBookmark(bookKey, id) }
    }

    /** Text at the start of [page], for a bookmark. */
    fun pageSnippet(page: ReaderPage): String {
        val blocks = _ui.value.chapter?.content?.blocks ?: return ""
        val text = StringBuilder()
        for (slice in page.slices) {
            val block = blocks.getOrNull(slice.blockIndex) ?: continue
            if (block.text.isEmpty()) continue
            if (text.isNotEmpty()) text.append(' ')
            text.append(block.text.substring(slice.start.coerceAtMost(block.text.length)))
            if (text.length >= SNIPPET) break
        }
        return text.toString().take(SNIPPET).trim().let { if (text.length > SNIPPET) "$it…" else it }
    }

    private val _search = MutableStateFlow(SearchUi())

    /** Search in this book; kept while the reader is open. */
    val search: StateFlow<SearchUi> = _search.asStateFlow()
    private var searchJob: Job? = null

    /** Searches every chapter for [query], shortly after typing stops. */
    fun search(query: String) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.length < MIN_SEARCH) {
            _search.value = SearchUi(query = query)
            return
        }
        _search.value = SearchUi(query = query, searching = true, total = _ui.value.chapters.size)
        searchJob = viewModelScope.launch {
            delay(SEARCH_DELAY_MS)
            repo.search(bookKey, q)
                .catch { _search.value = _search.value.copy(searching = false) }
                .collect { p ->
                    _search.value = SearchUi(query, p.hits, searching = !p.done, searched = p.searched, total = p.total, limited = p.limited)
                }
        }
    }

    /** Opens a search result and reads aloud from there. */
    fun listenFromHit(hit: SearchHit) {
        openAt(hit.chapterIndex, hit.blockIndex, hit.charOffset)
        _ui.update { it.copy(following = true) }
        viewModelScope.launch {
            session.play(bookKey, hit.chapterIndex, hit.blockIndex, hit.charOffset)
                .onFailure { e -> _ui.update { it.copy(error = e.message) } }
        }
    }

    /** Opens [chapter] exactly at [block] / [char] (a bookmark). */
    fun openAt(chapter: Int, block: Int, char: Int) {
        userNavigated()
        open(ReaderPosition(chapter, block, char))
    }

    /** Opens a chapter where it was left off (or at its start if it is finished or new). */
    fun openChapter(index: Int) {
        viewModelScope.launch { open(resumePosition(index)) }
    }

    private suspend fun resumePosition(index: Int): ReaderPosition {
        val cp = repo.chapterProgress(bookKey, index)
        return if (cp != null && !cp.read) ReaderPosition(index, cp.blockIndex, cp.charOffset) else ReaderPosition(index)
    }

    fun nextChapter(): Boolean {
        val current = _ui.value.chapter?.index ?: return false
        if (current + 1 >= _ui.value.chapters.size) return false
        userNavigated()
        open(ReaderPosition(current + 1))
        return true
    }

    fun previousChapter(): Boolean {
        val current = _ui.value.chapter?.index ?: return false
        if (current == 0) return false
        userNavigated()
        open(ReaderPosition(current - 1, atEnd = true))
        return true
    }

    /** The reader turned to [page] by hand. */
    fun turnTo(page: ReaderPage, pageIndex: Int, pageCount: Int) {
        userNavigated()
        setPosition(page.first.blockIndex, page.first.start, pageIndex, pageCount)
    }

    /** A page became visible (any cause); records progress. */
    fun onPageShown(page: ReaderPage, pageIndex: Int, pageCount: Int) {
        val pos = _ui.value.position ?: return
        if (pos.atEnd) {
            setPosition(page.first.blockIndex, page.first.start, pageIndex, pageCount)
        } else {
            scheduleSave(pos, pageIndex, pageCount)
        }
    }

    fun listenFrom(page: ReaderPage) {
        val chapter = _ui.value.chapter ?: return
        _ui.update { it.copy(following = true) }
        viewModelScope.launch {
            session.play(bookKey, chapter.index, page.first.blockIndex, page.first.start)
                .onFailure { e -> _ui.update { it.copy(error = e.message) } }
        }
    }

    fun followSpeech() {
        _ui.update { it.copy(following = true) }
        follow(listen.value)
    }

    fun togglePause() = session.togglePause()
    fun stopListening() = session.stop()
    fun nextParagraph() = session.next()
    fun previousParagraph() = session.previous()
    fun errorShown() = _ui.update { it.copy(error = null) }

    /**
     * Adds time the reader was on screen, for statistics. Not tied to viewModelScope: the
     * last stretch is reported while the reader is being closed.
     */
    @OptIn(DelicateCoroutinesApi::class)
    fun addReadingTime(millis: Long) {
        if (millis < 1_000) return
        GlobalScope.launch { repo.addTime(bookKey, VisitMode.READ, millis.coerceAtMost(MAX_STRETCH)) }
    }

    private companion object {
        /** One uninterrupted stretch counts for at most this long (screen left on). */
        const val MAX_STRETCH = 2 * 60 * 60 * 1000L

        const val SNIPPET = 160

        /** A search starts this long after the last key press. */
        const val SEARCH_DELAY_MS = 300L
    }

    /** A novel from an online source (not an EPUB). */
    val isOnline: Boolean get() = repo.isOnline(bookKey)

    /** Where a chapter last failed to load. */
    private var failedPosition: ReaderPosition? = null

    /** An online novel's chapter failed: the network or the site may do better on a second try. */
    val canRetry: Boolean
        get() = failedPosition != null && _ui.value.error != null && repo.isOnline(bookKey)

    fun retry() {
        val position = failedPosition ?: return
        errorShown()
        open(position)
    }

    private fun open(position: ReaderPosition) {
        loadJob?.cancel()
        // Where to go back to if the chapter can't be read: the page that is showing.
        val shown = _ui.value.position?.takeIf { it.chapter == _ui.value.chapter?.index }
        _ui.update { it.copy(loading = true, position = position) }
        loadJob = viewModelScope.launch {
            repo.chapter(bookKey, position.chapter)
                .onSuccess { chapter ->
                    failedPosition = null
                    _ui.update { it.copy(chapter = chapter, loading = false, error = null) }
                    repo.recordVisit(bookKey, chapter.index, chapter.installment.title, VisitMode.READ)
                }
                .onFailure { e ->
                    if (e is CancellationException) return@onFailure
                    failedPosition = position
                    val title = _ui.value.chapters.getOrNull(position.chapter)?.title ?: "This chapter"
                    _ui.update {
                        it.copy(
                            loading = false,
                            error = "$title can't be read: ${e.message ?: "the book's file is damaged"}",
                            position = shown ?: it.position,
                        )
                    }
                }
        }
    }

    /**
     * The chapter that couldn't be read when nothing else is showing (the book opened on it):
     * the next one, if there is one.
     */
    val brokenChapterWithNext: Int?
        get() {
            val s = _ui.value
            val failed = s.position?.chapter ?: return null
            return failed.takeIf { s.error != null && s.chapter?.index != failed && failed + 1 < s.chapters.size }
        }

    fun skipBrokenChapter() {
        val failed = brokenChapterWithNext ?: return
        errorShown()
        userNavigated()
        open(ReaderPosition(failed + 1))
    }

    private fun setPosition(block: Int, char: Int, pageIndex: Int, pageCount: Int) {
        val chapter = _ui.value.chapter?.index ?: return
        val pos = ReaderPosition(chapter, block, char)
        _ui.update { it.copy(position = pos) }
        scheduleSave(pos, pageIndex, pageCount)
    }

    private fun scheduleSave(pos: ReaderPosition, pageIndex: Int, pageCount: Int) {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(400)
            // (page + 1) / pages: reaching the last page means the chapter has been read.
            repo.saveProgress(bookKey, pos.chapter, pos.block, pos.char, (pageIndex + 1f) / pageCount.coerceAtLeast(1))
        }
    }

    private fun userNavigated() {
        if (listen.value.entry?.key == bookKey && listen.value.isListening) {
            _ui.update { it.copy(following = false) }
        }
    }

    private fun follow(st: ListenState) {
        val ui = _ui.value
        if (!ui.following || !settings.value.followSpeech) return
        if (st.entry?.key != bookKey || !st.isListening || st.installmentIndex < 0) return
        val pos = st.position ?: return
        val char = maxOf(st.wordStart, st.chunkStart, 0)
        if (ui.chapter?.index != st.installmentIndex && ui.position?.chapter != st.installmentIndex) {
            open(ReaderPosition(st.installmentIndex, pos.blockIndex, char))
        } else if (ui.position?.block != pos.blockIndex || ui.position.char != char) {
            _ui.update { it.copy(position = ReaderPosition(st.installmentIndex, pos.blockIndex, char)) }
        }
    }
}
