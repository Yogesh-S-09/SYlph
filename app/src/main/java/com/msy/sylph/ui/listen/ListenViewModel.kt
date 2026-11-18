package com.msy.sylph.ui.listen

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.msy.sylph.SylphApplication
import com.msy.sylph.core.model.Entry
import com.msy.sylph.core.model.Installment
import com.msy.sylph.core.model.TextBlock
import com.msy.sylph.playback.ListenController
import com.msy.sylph.playback.ListenRequest
import com.msy.sylph.playback.ListenState
import com.msy.sylph.reader.epub.EpubBook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BookUi(
    val entry: Entry? = null,
    val installments: List<Installment> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

/**
 * Phase 0 proof of concept: open one EPUB, pick a chapter, hear it through Android TTS
 * and Media3. Replaced by the Library + reader features in Phase 1.
 */
class ListenViewModel(private val app: SylphApplication) : ViewModel() {
    private val controller = ListenController(app, app.listenHub)
    private var book: EpubBook? = null

    private val _book = MutableStateFlow(BookUi())
    val bookUi: StateFlow<BookUi> = _book.asStateFlow()
    val listen: StateFlow<ListenState> = controller.state

    init {
        viewModelScope.launch {
            val latest = app.epubLibrary.importedFiles().firstOrNull()
            if (latest == null) {
                _book.update { it.copy(loading = false) }
            } else {
                app.epubLibrary.open(latest).onSuccess(::show).onFailure(::showError)
            }
        }
    }

    fun import(uri: Uri) {
        _book.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            app.epubLibrary.import(uri).onSuccess(::show).onFailure(::showError)
        }
    }

    fun listen(installment: Installment) {
        val current = book ?: return
        _book.update { it.copy(error = null) }
        viewModelScope.launch {
            current.content(installment)
                .onSuccess { content ->
                    if (content.blocks.none { it.kind != TextBlock.Kind.SEPARATOR }) {
                        _book.update { it.copy(error = "“${installment.title}” has no text to read.") }
                    } else {
                        controller.play(ListenRequest(current.entry, installment, content))
                    }
                }
                .onFailure(::showError)
        }
    }

    fun togglePause() = controller.togglePause()
    fun next() = controller.next()
    fun previous() = controller.previous()
    fun stop() = controller.stop()

    private fun show(opened: EpubBook) {
        book?.close()
        book = opened
        _book.value = BookUi(opened.entry, opened.installments, loading = false)
    }

    private fun showError(e: Throwable) {
        _book.update { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }
    }

    override fun onCleared() {
        controller.release()
        book?.close()
    }
}
