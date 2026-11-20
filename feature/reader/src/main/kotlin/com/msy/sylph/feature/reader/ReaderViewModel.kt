package com.msy.sylph.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.msy.sylph.core.data.Chapter
import com.msy.sylph.core.data.ChapterProgress
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.ListeningSession
import com.msy.sylph.core.data.VisitMode
import com.msy.sylph.core.model.Installment
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
            _ui.update { it.copy(title = book.entry.title, chapters = book.installments) }

            val progress = repo.progress(bookKey)
            val start = when {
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

    private fun open(position: ReaderPosition) {
        loadJob?.cancel()
        _ui.update { it.copy(loading = true, position = position) }
        loadJob = viewModelScope.launch {
            repo.chapter(bookKey, position.chapter)
                .onSuccess { chapter ->
                    _ui.update { it.copy(chapter = chapter, loading = false, error = null) }
                    repo.recordVisit(bookKey, chapter.index, chapter.installment.title, VisitMode.READ)
                }
                .onFailure { e -> _ui.update { it.copy(loading = false, error = e.message ?: "Cannot open chapter") } }
        }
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
        if (listen.value.entry?.key == bookKey && listen.value.isActive) {
            _ui.update { it.copy(following = false) }
        }
    }

    private fun follow(st: ListenState) {
        val ui = _ui.value
        if (!ui.following || !settings.value.followSpeech) return
        if (st.entry?.key != bookKey || !st.isActive || st.installmentIndex < 0) return
        val pos = st.position ?: return
        val char = maxOf(st.wordStart, st.chunkStart, 0)
        if (ui.chapter?.index != st.installmentIndex && ui.position?.chapter != st.installmentIndex) {
            open(ReaderPosition(st.installmentIndex, pos.blockIndex, char))
        } else if (ui.position?.block != pos.blockIndex || ui.position.char != char) {
            _ui.update { it.copy(position = ReaderPosition(st.installmentIndex, pos.blockIndex, char)) }
        }
    }
}
