package com.msy.sylph.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.session.MediaController
import com.msy.sylph.core.model.playback.PlaybackStatus
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * UI-side handle on listening. Connecting a [MediaController] starts [PlaybackService];
 * transport controls go through the controller so the notification, lock screen and
 * headset buttons all act on the same session.
 */
class ListenController(context: Context, private val hub: ListenHub) {
    private val appContext = context.applicationContext
    private var controller: MediaController? = null

    val state: StateFlow<ListenState> get() = hub.state

    suspend fun play(request: ListenRequest) {
        controller()
        hub.submit(request)
    }

    /** Pauses while speech plays (or loads); otherwise plays, also during a call's interruption. */
    fun togglePause() {
        val c = controller ?: return
        val status = hub.state.value.status
        if (status == PlaybackStatus.PLAYING || status == PlaybackStatus.BUFFERING) c.pause() else c.play()
    }

    /** Player volume (0..1), for fading out; the system volume is not touched. */
    fun setVolume(volume: Float) {
        controller?.volume = volume
    }

    fun pause() {
        controller?.pause()
    }

    /** Plays on from where speech paused. */
    fun resume() {
        controller?.play()
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    fun previous() {
        // Not seekTo(position): the session reads that as a drag of the media controls' progress bar.
        controller?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(it.currentMediaItemIndex, 0) }
    }

    fun stop() {
        controller?.run {
            stop()
            clearMediaItems()
        }
    }

    fun release() {
        controller?.release()
        controller = null
    }

    /** Connects (and so starts [PlaybackService]) if not connected yet. */
    suspend fun connect() {
        controller()
    }

    private suspend fun controller(): MediaController {
        controller?.takeIf { it.isConnected }?.let { return it }
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        return MediaController.Builder(appContext, token).buildAsync().await().also { controller = it }
    }
}

private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
    addListener({
        try {
            cont.resume(get())
        } catch (e: ExecutionException) {
            cont.resumeWithException(e.cause ?: e)
        }
    }, Runnable::run)
    cont.invokeOnCancellation { cancel(false) }
}
