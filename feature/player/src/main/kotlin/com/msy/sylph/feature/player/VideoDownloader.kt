package com.msy.sylph.feature.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultRenderersFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import com.msy.sylph.core.data.EpisodeDownload
import com.msy.sylph.core.data.EpisodeDownloads
import com.msy.sylph.core.data.LibraryRepository
import com.msy.sylph.core.data.StreamTracks
import com.msy.sylph.core.data.TrackOption
import com.msy.sylph.core.data.TrackPick
import com.msy.sylph.core.model.Stream
import com.msy.sylph.core.model.StreamBook
import com.msy.sylph.core.model.SubtitleTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Anime episodes downloaded with Media3: one at a time, in [service] (a foreground service with
 * its notification), paused and resumed at will. Each download keeps its source's headers, and
 * when its link has expired (the download fails) the source is asked for the episode again and
 * the download carries on from the new link under the same id.
 */
@OptIn(UnstableApi::class)
class VideoDownloader(
    context: Context,
    private val repo: LibraryRepository,
    private val scope: CoroutineScope,
    private val service: Class<out DownloadService>,
) : EpisodeDownloads {
    private val context = context.applicationContext
    private val database = StandaloneDatabaseProvider(this.context)
    private val cache = SimpleCache(File(this.context.filesDir, "video-downloads"), NoOpCacheEvictor(), database)
    private val subtitlesDir = File(this.context.filesDir, "video-subtitles")

    /**
     * An episode's address now → the id its download has, for sources that put a token in
     * episodes' addresses: a refresh gives new ones ([moved]). Kept beside the cache, not in it.
     */
    private val aliasFile = File(this.context.filesDir, "video-download-aliases.json")
    private val aliases: MutableMap<String, String> by lazy {
        java.util.concurrent.ConcurrentHashMap<String, String>().also { map ->
            runCatching {
                val o = org.json.JSONObject(aliasFile.readText())
                o.keys().forEach { k -> map[k] = o.getString(k) }
            }
        }
    }

    private fun saveAliases() {
        runCatching { aliasFile.writeText(org.json.JSONObject(aliases.toMap()).toString()) }
    }

    /** The download id of [bookKey]'s episode at [path], following a changed address. */
    private fun idOf(bookKey: String, path: String): String = id(bookKey, path).let { aliases[it] ?: it }

    /** The address the episode of download [id] has now. */
    private fun pathNow(id: String, path: String): String =
        aliases.entries.firstOrNull { it.value == id }?.key?.substringAfter('\n') ?: path

    override fun moved(bookKey: String, paths: Map<String, String>) {
        var changed = false
        for ((old, new) in paths) {
            val target = idOf(bookKey, old)
            if (target !in downloads.value) continue
            aliases.entries.removeIf { it.value == target }
            if (id(bookKey, new) != target) aliases[id(bookKey, new)] = target
            changed = true
        }
        if (!changed) return
        saveAliases()
        downloads.value = downloads.value.mapValues { (id, d) -> d.copy(path = pathNow(id, d.path)) }
    }

    /** The headers of each download's hosts; requests to other hosts (a CDN's segments) take the running download's. */
    private val hostHeaders = ConcurrentHashMap<String, Map<String, String>>()

    @Volatile private var activeHeaders: Map<String, String> = emptyMap()

    private val http: DataSource.Factory = ResolvingDataSource.Factory(
        DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(20_000).setReadTimeoutMs(30_000),
    ) { spec ->
        val headers = spec.uri.host?.let(hostHeaders::get) ?: activeHeaders
        if (headers.isEmpty()) spec else spec.withAdditionalHeaders(headers)
    }

    val manager: DownloadManager = DownloadManager(this.context, database, cache, http, Executors.newFixedThreadPool(2)).apply {
        maxParallelDownloads = 1
    }

    private val downloads = MutableStateFlow<Map<String, EpisodeDownload>>(emptyMap())
    private val errors = ConcurrentHashMap<String, String>()

    /** Links fetched again this session, by download: a few times each, then it stays failed. */
    private val renewals = ConcurrentHashMap<String, Int>()

    /** Prepared playlists, by stream address, waiting for the tracks to be chosen. */
    private val helpers = ConcurrentHashMap<String, DownloadHelper>()

    init {
        manager.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) {
                scope.launch { reload() }
            }

            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                if (download.state == Download.STATE_DOWNLOADING) meta(download)?.let { activeHeaders = it.headers }
                if (download.state == Download.STATE_FAILED) {
                    finalException?.let { errors[download.request.id] = it.message ?: it.javaClass.simpleName }
                    renew(download)
                } else if (download.state == Download.STATE_COMPLETED) {
                    errors.remove(download.request.id)
                }
                update(download)
                if (download.state == Download.STATE_DOWNLOADING) watchProgress()
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                downloads.value = downloads.value - download.request.id
                meta(download)?.let { File(subtitlesDir, it.folder).deleteRecursively() }
                if (aliases.entries.removeIf { it.value == download.request.id }) saveAliases()
            }
        })
    }

    private suspend fun reload() {
        val all = withContext(Dispatchers.IO) {
            buildList { manager.downloadIndex.getDownloads().use { c -> while (c.moveToNext()) add(c.download) } }
        }
        for (d in all) meta(d)?.let { m -> Uri.parse(d.request.uri.toString()).host?.let { hostHeaders[it] = m.headers } }
        downloads.value = all.mapNotNull { d -> model(d)?.let { d.request.id to it } }.toMap()
        if (all.any { it.state == Download.STATE_DOWNLOADING }) watchProgress()
    }

    private var watching = false

    /** Progress isn't announced: it is read every second while something downloads. */
    private fun watchProgress() {
        if (watching) return
        watching = true
        scope.launch {
            try {
                while (true) {
                    delay(1_000)
                    val running = manager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }
                    running.forEach(::update)
                    if (running.isEmpty()) break
                }
            } finally {
                watching = false
            }
        }
    }

    private fun update(download: Download) {
        val m = model(download) ?: return
        downloads.value = downloads.value + (download.request.id to m)
    }

    private fun model(d: Download): EpisodeDownload? {
        val m = meta(d) ?: return null
        val state = when (d.state) {
            Download.STATE_COMPLETED -> EpisodeDownload.State.DONE
            Download.STATE_DOWNLOADING -> EpisodeDownload.State.DOWNLOADING
            Download.STATE_FAILED -> EpisodeDownload.State.FAILED
            Download.STATE_STOPPED -> EpisodeDownload.State.PAUSED
            Download.STATE_REMOVING -> return null
            else -> EpisodeDownload.State.QUEUED
        }
        val progress = if (d.state == Download.STATE_COMPLETED) 1f else d.percentDownloaded.takeIf { it >= 0 }?.div(100f) ?: -1f
        return EpisodeDownload(m.book, pathNow(d.request.id, m.path), m.title, state, progress, d.bytesDownloaded, errors[d.request.id])
    }

    override fun of(bookKey: String): Flow<Map<String, EpisodeDownload>> =
        downloads.map { all -> all.values.filter { it.bookKey == bookKey }.associateBy { it.path } }.distinctUntilChanged()

    // ------------------------------------------------------------------ adding

    override fun download(bookKey: String, episodes: Collection<Int>) {
        scope.launch {
            val book = repo.open(bookKey).getOrNull() as? StreamBook ?: return@launch
            for (i in episodes.sorted()) {
                val installment = book.installments.getOrNull(i) ?: continue
                if (downloads.value[idOf(bookKey, installment.key)]?.state == EpisodeDownload.State.DONE) continue
                val content = book.streams(installment).getOrElse { e ->
                    Log.w(TAG, "No video for ${installment.title}", e)
                    continue
                }
                val stream = content.streams.firstOrNull() ?: continue
                add(bookKey, i, installment.key, installment.title, stream, null, stream.subtitles.ifEmpty { content.subtitles })
            }
        }
    }

    override fun download(bookKey: String, episode: Int, stream: Stream, pick: TrackPick?, subtitles: List<SubtitleTrack>) {
        scope.launch {
            val book = repo.open(bookKey).getOrNull() as? StreamBook ?: return@launch
            val installment = book.installments.getOrNull(episode) ?: return@launch
            add(bookKey, episode, installment.key, installment.title, stream, pick, subtitles)
        }
    }

    private suspend fun add(bookKey: String, episode: Int, path: String, title: String, stream: Stream, pick: TrackPick?, subtitles: List<SubtitleTrack>) {
        val id = idOf(bookKey, path)
        register(stream)
        val uri = Uri.parse(stream.url)
        val adaptive = isAdaptive(stream)
        val streamKeys = if (adaptive) {
            val helper = helpers.remove(stream.url) ?: prepare(stream).getOrElse { e ->
                errors[id] = e.message ?: "The video's playlist couldn't be read"
                return
            }
            try {
                withContext(Dispatchers.Main) {
                    if (pick != null) select(helper, pick)
                    helper.getDownloadRequest(id, null).streamKeys
                }
            } finally {
                withContext(Dispatchers.Main) { helper.release() }
            }
        } else {
            emptyList()
        }
        val meta = Meta(bookKey, path, title, episode, stream.label, stream.quality, stream.headers, folder = sha1(id), subtitles = emptyList())
        val saved = withContext(Dispatchers.IO) { saveSubtitles(meta.folder, subtitles, stream.headers) }
        val request = DownloadRequest.Builder(id, uri)
            .setMimeType(mimeOf(stream))
            .setStreamKeys(streamKeys)
            // A single file keeps what came while its link changes (see renew).
            .setCustomCacheKey(if (adaptive) null else id)
            .setData(meta.copy(subtitles = saved).bytes())
            .build()
        errors.remove(id)
        renewals.remove(id)
        DownloadService.sendAddDownload(context, service, request, false)
    }

    // ------------------------------------------------------------------ tracks

    override suspend fun tracks(stream: Stream): Result<StreamTracks> {
        if (!isAdaptive(stream)) return Result.success(StreamTracks(emptyList(), emptyList(), emptyList()))
        register(stream)
        return prepare(stream).map { helper ->
            helpers.put(stream.url, helper)?.let { old -> withContext(Dispatchers.Main) { old.release() } }
            withContext(Dispatchers.Main) { tracksOf(helper) }
        }
    }

    private fun tracksOf(helper: DownloadHelper): StreamTracks {
        if (helper.periodCount == 0) return StreamTracks(emptyList(), emptyList(), emptyList())
        val groups = helper.getTracks(0).groups
        val video = mutableListOf<Pair<TrackOption, Int>>()
        val audio = LinkedHashMap<String, TrackOption>()
        val text = LinkedHashMap<String, TrackOption>()
        groups.forEachIndexed { g, group ->
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i, true)) continue
                val f = group.getTrackFormat(i)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        val label = listOfNotNull(
                            f.height.takeIf { it > 0 }?.let { "${it}p" },
                            f.bitrate.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f Mbps", it / 1_000_000f) },
                        ).joinToString(" · ").ifEmpty { "Video ${video.size + 1}" }
                        video += TrackOption("v:$g:$i", label, false) to (f.height * 10_000 + f.bitrate / 1000)
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        val lang = f.language ?: "und"
                        audio.getOrPut(lang) { TrackOption("a:$lang", languageLabel(lang, f.label), audio.isEmpty()) }
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val lang = f.language ?: "und"
                        text.getOrPut(lang) { TrackOption("t:$lang", languageLabel(lang, f.label), false) }
                    }
                }
            }
        }
        val sorted = video.sortedByDescending { it.second }.map { it.first }.distinctBy { it.label }
        return StreamTracks(
            video = sorted.mapIndexed { i, t -> t.copy(selected = i == 0) },
            audio = audio.values.toList(),
            text = text.values.toList(),
        )
    }

    private fun select(helper: DownloadHelper, pick: TrackPick) {
        val audio = pick.audio.map { it.removePrefix("a:") }.filter { it != "und" }
        val text = pick.text.map { it.removePrefix("t:") }
        for (p in 0 until helper.periodCount) {
            helper.clearTrackSelections(p)
            val groups = helper.getTracks(p).groups
            val params = DownloadHelper.DEFAULT_TRACK_SELECTOR_PARAMETERS.buildUpon()
            pick.video.firstOrNull()?.split(':')?.let { (_, g, i) ->
                groups.getOrNull(g.toInt())?.let { params.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, i.toInt())) }
            }
            audio.firstOrNull()?.let { params.setPreferredAudioLanguage(it) }
            helper.addTrackSelection(p, params.build())
        }
        if (audio.size > 1) helper.addAudioLanguagesToSelection(*audio.toTypedArray())
        if (text.isNotEmpty()) helper.addTextLanguagesToSelection("und" in text, *text.filter { it != "und" }.toTypedArray())
    }

    private suspend fun prepare(stream: Stream): Result<DownloadHelper> = withContext(Dispatchers.Main) {
        val item = MediaItem.Builder().setUri(stream.url).setMimeType(mimeOf(stream)).build()
        val helper = DownloadHelper.Factory()
            .setDataSourceFactory(http)
            .setRenderersFactory(NextRenderersFactory(context).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .create(item)
        suspendCancellableCoroutine { cont ->
            helper.prepare(object : DownloadHelper.Callback {
                override fun onPrepared(helper: DownloadHelper, tracksInfoAvailable: Boolean) {
                    if (cont.isActive) cont.resume(Result.success(helper))
                }

                override fun onPrepareError(helper: DownloadHelper, e: java.io.IOException) {
                    helper.release()
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
            })
            cont.invokeOnCancellation { helper.release() }
        }
    }

    // ------------------------------------------------------------------ control

    /** Starts the service, so downloads left unfinished (the app was closed) carry on. */
    fun carryOn() {
        runCatching { DownloadService.start(context, service) }
    }

    override fun pause(bookKey: String, path: String) =
        DownloadService.sendSetStopReason(context, service, idOf(bookKey, path), STOP_PAUSED, false)

    override fun resume(bookKey: String, path: String) {
        val id = idOf(bookKey, path)
        scope.launch {
            val download = withContext(Dispatchers.IO) { manager.downloadIndex.getDownload(id) } ?: return@launch
            if (download.state == Download.STATE_FAILED) {
                renewals.remove(id)
                renew(download)
            } else {
                DownloadService.sendSetStopReason(context, service, id, Download.STOP_REASON_NONE, false)
            }
        }
    }

    override fun remove(bookKey: String, paths: Collection<String>) {
        for (p in paths) DownloadService.sendRemoveDownload(context, service, idOf(bookKey, p), false)
    }

    override fun removeAll(bookKey: String) = remove(bookKey, downloads.value.values.filter { it.bookKey == bookKey }.map { it.path })

    /**
     * A failed download's episode asked of its source again: its links often expire (signed
     * addresses). The same video (by name, else quality) continues under the same id.
     */
    private fun renew(download: Download) {
        val id = download.request.id
        val tries = renewals.merge(id, 1, Int::plus)!!
        if (tries > MAX_RENEWALS) return
        val m = meta(download) ?: return
        scope.launch {
            runCatching {
                val book = repo.open(m.book).getOrThrow() as StreamBook
                val now = pathNow(id, m.path)
                val installment = book.installments.firstOrNull { it.key == now } ?: error("The episode is gone from the source")
                val streams = book.streams(installment).getOrThrow().streams
                val stream = streams.firstOrNull { it.label == m.label } ?: streams.firstOrNull { it.quality != null && it.quality == m.quality }
                    ?: streams.firstOrNull() ?: error("No video was found for this episode")
                register(stream)
                val request = DownloadRequest.Builder(id, Uri.parse(stream.url))
                    .setMimeType(download.request.mimeType)
                    .setStreamKeys(download.request.streamKeys)
                    .setCustomCacheKey(download.request.customCacheKey)
                    .setData(m.copy(headers = stream.headers, label = stream.label).bytes())
                    .build()
                Log.i(TAG, "New link for ${m.title} (try $tries)")
                DownloadService.sendAddDownload(context, service, request, false)
            }.onFailure { e ->
                Log.w(TAG, "No new link for ${m.title}", e)
                errors[id] = e.message ?: "The video's link has expired"
                update(download)
            }
        }
    }

    // ------------------------------------------------------------------ playing

    /** A finished download of [bookKey]'s episode at [path], to play from the phone; null if there is none. */
    suspend fun offline(bookKey: String, path: String): Offline? = withContext(Dispatchers.IO) {
        val d = runCatching { manager.downloadIndex.getDownload(idOf(bookKey, path)) }.getOrNull() ?: return@withContext null
        if (d.state != Download.STATE_COMPLETED) return@withContext null
        val m = meta(d) ?: return@withContext null
        Uri.parse(d.request.uri.toString()).host?.let { hostHeaders[it] = m.headers }
        val subtitles = m.subtitles.filter { File(it.url).exists() }.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(File(s.url)))
                .setMimeType(subtitleMime(s.url))
                .setLanguage(s.language)
                .setLabel(s.label)
                .build()
        }
        val item = d.request.toMediaItem().buildUpon().setSubtitleConfigurations(subtitles).build()
        val factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(http).setCacheWriteDataSinkFactory(null)
        Offline(item, factory, m.label)
    }

    class Offline(val item: MediaItem, val dataSource: DataSource.Factory, val label: String)

    // ------------------------------------------------------------------ helpers

    private fun register(stream: Stream) {
        Uri.parse(stream.url).host?.let { hostHeaders[it] = stream.headers }
        activeHeaders = stream.headers
    }

    private fun saveSubtitles(folder: String, subtitles: List<SubtitleTrack>, headers: Map<String, String>): List<SubtitleTrack> {
        val dir = File(subtitlesDir, folder).apply { mkdirs() }
        return subtitles.mapIndexedNotNull { i, s ->
            runCatching {
                val ext = s.url.substringBefore('?').substringAfterLast('.', "vtt").lowercase().takeIf { it in setOf("vtt", "srt", "ass", "ssa", "ttml") } ?: "vtt"
                val file = File(dir, "$i.$ext")
                val c = URL(s.url).openConnection() as HttpURLConnection
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                c.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                s.copy(url = file.absolutePath)
            }.onFailure { Log.w(TAG, "Subtitle ${s.label} not saved", it) }.getOrNull()
        }
    }

    private fun meta(d: Download): Meta? = Meta.parse(d.request.data)

    private data class Meta(
        val book: String,
        val path: String,
        val title: String,
        val episode: Int,
        val label: String,
        val quality: Int?,
        val headers: Map<String, String>,
        val folder: String,
        /** Saved subtitles: [SubtitleTrack.url] is the file. */
        val subtitles: List<SubtitleTrack>,
    ) {
        fun bytes(): ByteArray = JSONObject()
            .put("book", book).put("path", path).put("title", title).put("episode", episode).put("label", label)
            .apply { quality?.let { put("quality", it) } }
            .put("headers", JSONObject(headers as Map<*, *>))
            .put("folder", folder)
            .put("subtitles", JSONArray(subtitles.map { JSONObject().put("file", it.url).put("lang", it.language).put("label", it.label) }))
            .toString().toByteArray()

        companion object {
            fun parse(data: ByteArray): Meta? = runCatching {
                val o = JSONObject(data.decodeToString())
                val h = o.optJSONObject("headers")
                val subs = o.optJSONArray("subtitles") ?: JSONArray()
                Meta(
                    book = o.getString("book"),
                    path = o.getString("path"),
                    title = o.optString("title"),
                    episode = o.optInt("episode"),
                    label = o.optString("label"),
                    quality = if (o.has("quality")) o.getInt("quality") else null,
                    headers = h?.keys()?.asSequence()?.associateWith { h.getString(it) }.orEmpty(),
                    folder = o.optString("folder"),
                    subtitles = (0 until subs.length()).map { i ->
                        val s = subs.getJSONObject(i)
                        SubtitleTrack(s.getString("file"), s.optString("lang"), s.optString("label"))
                    },
                )
            }.getOrNull()
        }
    }

    companion object {
        private const val TAG = "SylphDownloads"
        private const val STOP_PAUSED = 1
        private const val MAX_RENEWALS = 3

        fun id(bookKey: String, path: String) = "$bookKey\n$path"

        private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun mimeOf(stream: Stream): String? = stream.mimeType ?: when (Util.inferContentType(Uri.parse(stream.url))) {
            C.CONTENT_TYPE_HLS -> MimeTypes.APPLICATION_M3U8
            C.CONTENT_TYPE_DASH -> MimeTypes.APPLICATION_MPD
            else -> null
        }

        private fun isAdaptive(stream: Stream): Boolean =
            Util.inferContentTypeForUriAndMimeType(Uri.parse(stream.url), mimeOf(stream)).let { it == C.CONTENT_TYPE_HLS || it == C.CONTENT_TYPE_DASH }

        private fun subtitleMime(file: String) = when (file.substringAfterLast('.').lowercase()) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml" -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.TEXT_VTT
        }

        private fun languageLabel(lang: String, label: String?): String {
            val name = if (lang == "und") "Unknown language" else Locale.forLanguageTag(lang).getDisplayName(Locale.getDefault()).ifBlank { lang }
            return if (label.isNullOrBlank() || label.equals(name, ignoreCase = true)) name else "$name · $label"
        }
    }
}
