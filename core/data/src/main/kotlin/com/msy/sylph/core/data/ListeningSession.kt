package com.msy.sylph.core.data

import android.content.Context
import com.msy.sylph.core.model.playback.PlaybackStatus
import com.msy.sylph.playback.ListenController
import com.msy.sylph.playback.ListenHub
import com.msy.sylph.playback.ListenRequest
import com.msy.sylph.playback.ListenState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * App-wide listening: starts chapters, saves progress as speech advances, records
 * history, and continues with the next chapter when one finishes.
 */
class ListeningSession(
    context: Context,
    private val repo: LibraryRepository,
    hub: ListenHub,
    private val scope: CoroutineScope,
) {
    private val controller = ListenController(context, hub)
    val state: StateFlow<ListenState> = hub.state

    /** Continue into the next chapter automatically. */
    var autoAdvance: Boolean = true

    private var blockCount = 1
    private var lastSaved: List<Any>? = null
    /** The chapter last asked to play; a completion only counts for this one. */
    private var requested: Pair<String, Int>? = null

    init {
        scope.launch {
            state.collect { st ->
                val entry = st.entry ?: return@collect
                val pos = st.position ?: return@collect
                when (pos.status) {
                    PlaybackStatus.PLAYING, PlaybackStatus.PAUSED -> {
                        val key = listOf(entry.key, st.installmentIndex, pos.blockIndex, st.chunkStart)
                        if (key != lastSaved) {
                            lastSaved = key
                            repo.saveProgress(
                                entry.key, st.installmentIndex, pos.blockIndex, st.chunkStart.coerceAtLeast(0),
                                pos.blockIndex.toFloat() / blockCount,
                            )
                        }
                    }
                    PlaybackStatus.COMPLETED -> {
                        val done = entry.key to st.installmentIndex
                        // Ignore stale COMPLETED states of an earlier chapter (e.g. while the
                        // next one is loading) so a chapter is never started twice.
                        if (requested == done) {
                            requested = null
                            repo.setChapterRead(entry.key, st.installmentIndex, read = true)
                            val next = st.installmentIndex + 1
                            val count = repo.open(entry.key).getOrNull()?.installments?.size ?: 0
                            if (autoAdvance && next < count) {
                                play(entry.key, next)
                            } else {
                                repo.saveProgress(entry.key, st.installmentIndex, pos.blockIndex, 0, 1f)
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Starts reading [chapterIndex] aloud from [startBlock]/[startChar]. */
    suspend fun play(bookKey: String, chapterIndex: Int, startBlock: Int = 0, startChar: Int = 0): Result<Unit> =
        runCatching {
            val book = repo.open(bookKey).getOrThrow()
            val chapter = repo.chapter(bookKey, chapterIndex).getOrThrow()
            blockCount = chapter.content.blocks.size.coerceAtLeast(1)
            requested = bookKey to chapterIndex
            controller.play(
                ListenRequest(
                    entry = book.entry,
                    installment = chapter.installment,
                    installmentIndex = chapterIndex,
                    content = chapter.content,
                    startBlock = startBlock,
                    startChar = startChar,
                ),
            )
            repo.recordVisit(bookKey, chapterIndex, chapter.installment.title, VisitMode.LISTEN)
        }

    fun togglePause() = withController { it.togglePause() }
    fun next() = withController { it.next() }
    fun previous() = withController { it.previous() }
    fun stop() = withController { it.stop() }

    private fun withController(action: (ListenController) -> Unit) {
        scope.launch {
            controller.connect()
            action(controller)
        }
    }
}
