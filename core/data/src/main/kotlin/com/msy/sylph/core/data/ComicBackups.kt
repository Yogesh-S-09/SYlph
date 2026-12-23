package com.msy.sylph.core.data

import androidx.room.withTransaction
import com.msy.sylph.core.backup.BackupAnime
import com.msy.sylph.core.backup.BackupCategory
import com.msy.sylph.core.backup.BackupEpisode
import com.msy.sylph.core.backup.BackupChapter
import com.msy.sylph.core.backup.BackupExtensionRepos
import com.msy.sylph.core.backup.BackupHistory
import com.msy.sylph.core.backup.BackupManga
import com.msy.sylph.core.backup.BackupSource
import com.msy.sylph.core.backup.BackupSourcePreferences
import com.msy.sylph.core.backup.MangaStatus
import com.msy.sylph.core.backup.TachiBackup
import com.msy.sylph.core.backup.TachiBackupCodec
import com.msy.sylph.core.backup.ViewerFlags
import com.msy.sylph.core.database.BookCategoryEntity
import com.msy.sylph.core.database.CategoryEntity
import com.msy.sylph.core.database.ChapterProgressEntity
import com.msy.sylph.core.database.HistoryEntity
import com.msy.sylph.core.database.ProgressEntity
import com.msy.sylph.core.model.EntryStatus
import com.msy.sylph.core.model.Shelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

/** What the app adds to a comics backup: things kept outside the library database. */
interface ComicBackupHost {
    /** The installed source's name, or null if it isn't installed. */
    fun sourceName(id: Long): String?

    /** The installed Aniyomi source's name, or null if it isn't installed. */
    fun animeSourceName(id: Long): String? = null

    /** The series' own reading mode as a [ViewerFlags] value, or null if it has none. */
    fun readingMode(key: String): Int?
    fun setReadingMode(key: String, mode: Int)

    fun repositories(): List<BackupExtensionRepos>

    /** Adds the repositories not added yet; returns how many were added. */
    suspend fun addRepositories(repos: List<BackupExtensionRepos>): Int

    /** The same for Aniyomi (anime) extension repositories. */
    fun animeRepositories(): List<BackupExtensionRepos> = emptyList()
    suspend fun addAnimeRepositories(repos: List<BackupExtensionRepos>): Int = 0

    fun sourcePreferences(): List<BackupSourcePreferences>
    fun restoreSourcePreferences(prefs: List<BackupSourcePreferences>)
}

data class TachiExportResult(val series: Int, val skippedLocal: Int, val anime: Int = 0)

/** A `.tachibk` before it is restored. */
data class TachiPreview(
    val series: Int,
    val local: Int,
    val anime: Int,
    val categories: Int,
    val repositories: Int,
)

data class TachiRestoreResult(
    val added: Int,
    val merged: Int,
    val skippedLocal: Int,
    val repositories: Int,
    /** Sources the restored series need that aren't installed (their names, as the backup has them). */
    val missingSources: List<String>,
    /** Restored series without a cover yet (fetched afterwards). */
    val needCovers: List<String>,
    /** The backup's sources by library source key, so missing ones can be named later. */
    val sourceNames: Map<String, String> = emptyMap(),
    /** Anime series added to and merged into the Anime library. */
    val animeAdded: Int = 0,
    val animeMerged: Int = 0,
)

/**
 * The Comics library as a Mihon / TachiyomiSY backup (`.tachibk`), and such backups (also
 * Aniyomi's and Anikku's) merged back into it. Series from Mihon extensions travel; local
 * files don't, since another app can't open them from here. The Anime library's series from
 * Aniyomi extensions travel in the same file, as Aniyomi and Anikku keep them.
 */
class ComicBackups(private val repo: LibraryRepository, private val host: ComicBackupHost) {
    private val comics get() = repo.dbs.of(Shelf.COMICS)
    private val animeDb get() = repo.dbs.of(Shelf.ANIME)

    suspend fun export(out: OutputStream): TachiExportResult = withContext(Dispatchers.IO) {
        val backup = build()
        TachiBackupCodec.write(backup.first, out)
        backup.second
    }

    internal suspend fun build(): Pair<TachiBackup, TachiExportResult> {
        val web = repo.web ?: error("Online comics aren't available")
        val d = comics
        val categories = d.categories().all()
        val manga = mutableListOf<BackupManga>()
        var skippedLocal = 0
        for (key in d.books().keys()) {
            val row = d.books().get(key) ?: continue
            val (source, path) = WebKey.parse(key) ?: run { skippedLocal++; null } ?: continue
            val id = source.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull()
            if (id == null) {
                skippedLocal++
                continue
            }
            val stored = web.stored(key) ?: continue
            val chapters = stored.novel.chapters
            val progress = d.chapterProgress().all(key).associateBy { it.chapterIndex }
            val history = d.history().all(key)
            if (!row.inLibrary && history.isEmpty()) continue
            val categoryIds = d.categories().categoriesOf(key).toSet()
            manga += BackupManga(
                source = id,
                url = path,
                title = row.title,
                author = row.authors.ifBlank { null },
                description = row.description,
                genre = stored.novel.genres,
                status = statusOf(row.status),
                thumbnailUrl = stored.novel.coverUrl,
                dateAdded = row.addedAt,
                chapters = chapters.mapIndexed { i, c ->
                    val p = progress[i]
                    BackupChapter(
                        url = c.path,
                        name = c.title,
                        scanlator = c.scanlator,
                        read = p?.read == true,
                        lastPageRead = (p?.blockIndex ?: 0).toLong(),
                        dateFetch = row.addedAt,
                        dateUpload = c.releaseTime?.toLongOrNull() ?: 0,
                        chapterNumber = c.number ?: -1f,
                        // Sources list (and number) the newest first.
                        sourceOrder = (chapters.size - 1 - i).toLong(),
                        memo = c.memo?.toByteArray(),
                    )
                },
                categories = categories.filter { it.id in categoryIds }.map { it.sort.toLong() },
                favorite = row.inLibrary,
                viewerFlags = host.readingMode(key),
                history = history.mapNotNull { h -> chapters.getOrNull(h.chapterIndex)?.let { BackupHistory(it.path, h.visitedAt) } }
                    .groupBy { it.url }.map { (_, same) -> same.maxBy { it.lastRead } },
                memo = stored.novel.memo?.toByteArray(),
                initialized = true,
            )
        }
        val (anime, animeCategories) = buildAnime(web)
        val backup = TachiBackup(
            manga = manga,
            anime = anime,
            animeCategories = animeCategories,
            animeSources = anime.map { it.source }.distinct().map { BackupSource(host.animeSourceName(it).orEmpty(), it) },
            categories = categories.map { BackupCategory(it.name, order = it.sort.toLong(), id = it.id) },
            sources = manga.map { it.source }.distinct().map { BackupSource(host.sourceName(it).orEmpty(), it) },
            sourcePreferences = host.sourcePreferences(),
            extensionRepos = host.repositories(),
            animeExtensionRepos = host.animeRepositories(),
            isLegacy = false,
        )
        return backup to TachiExportResult(manga.size, skippedLocal, anime.size)
    }

    /** The Anime library's series from Aniyomi extensions, as Aniyomi's backup has them. */
    private suspend fun buildAnime(web: WebLibrary): Pair<List<BackupAnime>, List<BackupCategory>> {
        val d = animeDb
        val categories = d.categories().all()
        val out = mutableListOf<BackupAnime>()
        for (key in d.books().keys()) {
            val row = d.books().get(key) ?: continue
            val (source, path) = WebKey.parse(key) ?: continue
            val id = source.takeIf { it.startsWith(ANIME_PREFIX) }?.removePrefix(ANIME_PREFIX)?.toLongOrNull() ?: continue
            val stored = web.stored(key) ?: continue
            val episodes = stored.novel.chapters
            val progress = d.chapterProgress().all(key).associateBy { it.chapterIndex }
            val history = d.history().all(key)
            if (!row.inLibrary && history.isEmpty()) continue
            val categoryIds = d.categories().categoriesOf(key).toSet()
            out += BackupAnime(
                source = id,
                url = path,
                title = row.title,
                author = row.authors.ifBlank { null },
                description = row.description,
                genre = stored.novel.genres,
                status = statusOf(row.status),
                thumbnailUrl = stored.novel.coverUrl,
                dateAdded = row.addedAt,
                episodes = episodes.mapIndexed { i, e ->
                    val p = progress[i]
                    // Sylph keeps where an episode was left (ms) and how much of it was seen.
                    val at = (p?.charOffset ?: 0).toLong().coerceAtLeast(0)
                    val total = if (p != null && p.furthest > 0f && at > 0) (at / p.furthest).toLong() else 0L
                    BackupEpisode(
                        url = e.path,
                        name = e.title,
                        scanlator = e.scanlator,
                        seen = p?.read == true,
                        lastSecondSeen = at,
                        totalSeconds = total,
                        dateFetch = row.addedAt,
                        dateUpload = e.releaseTime?.toLongOrNull() ?: 0,
                        episodeNumber = e.number ?: -1f,
                        sourceOrder = (episodes.size - 1 - i).toLong(),
                        memo = e.memo?.toByteArray(),
                        summary = e.summary,
                        previewUrl = e.preview,
                    )
                },
                categories = categories.filter { it.id in categoryIds }.map { it.sort.toLong() },
                favorite = row.inLibrary,
                history = history.mapNotNull { h -> episodes.getOrNull(h.chapterIndex)?.let { BackupHistory(it.path, h.visitedAt) } }
                    .groupBy { it.url }.map { (_, same) -> same.maxBy { it.lastRead } },
                memo = stored.novel.memo?.toByteArray(),
            )
        }
        return out to categories.map { BackupCategory(it.name, order = it.sort.toLong(), id = it.id) }
    }

    /** What a `.tachibk` holds, read before restoring it: its series, and the sources not installed. */
    suspend fun inspect(input: InputStream): TachiPreview = withContext(Dispatchers.IO) {
        val b = TachiBackupCodec.read(input)
        val online = b.manga.filter { it.source != LOCAL_SOURCE }
        val ids = b.anime.mapNotNull { it.id }.toSet()
        TachiPreview(
            series = online.size,
            local = b.manga.size - online.size,
            // Counted as restore keeps them: seasons join their series when it is in the file, else stand alone.
            anime = b.anime.count { it.source != LOCAL_SOURCE && (it.parentId == null || it.parentId !in ids) },
            categories = b.categories.size,
            repositories = b.extensionRepos.size + b.animeExtensionRepos.size,
        )
    }

    suspend fun restore(input: InputStream): TachiRestoreResult = withContext(Dispatchers.IO) {
        restore(TachiBackupCodec.read(input))
    }

    internal suspend fun restore(backup: TachiBackup): TachiRestoreResult {
        val web = repo.web ?: error("Online comics aren't available")
        val d = comics
        // Categories by name: the backup's entries point at their categories' order values.
        val byOrder = backup.categories.associateBy { it.order }
        val categoryIds = HashMap<String, Long>()
        suspend fun categoryId(name: String): Long {
            categoryIds[name.lowercase()]?.let { return it }
            val existing = d.categories().all()
            val id = existing.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
                ?: d.categories().insert(CategoryEntity(name = name, sort = (existing.maxOfOrNull { it.sort } ?: -1) + 1))
            categoryIds[name.lowercase()] = id
            return id
        }
        // Categories come over in the backup's order, even empty ones.
        for (c in backup.categories.sortedBy { it.order }) categoryId(c.name)

        var added = 0
        var merged = 0
        var skippedLocal = 0
        val needCovers = mutableListOf<String>()
        val missing = LinkedHashSet<Long>()
        for (m in backup.manga) {
            if (m.source == LOCAL_SOURCE) {
                skippedLocal++
                continue
            }
            if (host.sourceName(m.source) == null) missing += m.source
            val key = WebKey.of(PREFIX + m.source, m.url)
            val chapters = m.chapters.sortedByDescending { it.sourceOrder }.map { c ->
                OnlineChapter(
                    path = c.url,
                    title = c.name.trim().ifBlank { "Chapter" },
                    scanlator = c.scanlator?.trim()?.takeIf { it.isNotBlank() },
                    number = c.chapterNumber.takeIf { it >= 0 },
                    releaseTime = c.dateUpload.takeIf { it > 0 }?.toString(),
                    memo = c.memo?.decodeToString()?.takeIf { it.isNotBlank() },
                )
            }
            val old = web.stored(key)
            val novel = old?.novel?.copy(chapters = chapters) ?: OnlineNovel(
                title = m.title,
                authors = listOfNotNull(m.author, m.artist).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                coverUrl = m.thumbnailUrl,
                description = m.description,
                genres = m.genre,
                status = entryStatusOf(m.status),
                chapters = chapters,
                memo = m.memo?.decodeToString()?.takeIf { it.isNotBlank() },
            )
            val existed = repo.db(key).books().get(key) != null
            val (stored, _) = web.save(key, novel, fetchCover = false)
            repo.upsertOnline(key, stored, 0, addToLibrary = m.favorite)
            if (stored.cover == null) needCovers += key
            if (existed) merged++ else added++

            val db = repo.db(key)
            val index = stored.novel.chapters.withIndex().associate { (i, c) -> c.path to i }
            db.withTransaction {
                val now = System.currentTimeMillis()
                for (c in m.chapters) {
                    if (!c.read && c.lastPageRead <= 0 && !c.bookmark) continue
                    val i = index[c.url] ?: continue
                    val had = db.chapterProgress().get(key, i)
                    val read = (had?.read ?: false) || c.read
                    db.chapterProgress().upsert(
                        ChapterProgressEntity(
                            bookKey = key,
                            chapterIndex = i,
                            blockIndex = maxOf(had?.blockIndex ?: 0, c.lastPageRead.toInt()),
                            charOffset = 0,
                            furthest = if (read) 1f else had?.furthest ?: 0f,
                            read = read,
                            updatedAt = maxOf(had?.updatedAt ?: 0, now),
                        ),
                    )
                }
                val visits = db.history().all(key).associateBy { it.chapterIndex }
                var latest: Pair<Int, Long>? = null
                for (h in m.history) {
                    val i = index[h.url] ?: continue
                    val at = maxOf(visits[i]?.visitedAt ?: 0, h.lastRead)
                    db.history().upsert(HistoryEntity(key, i, stored.novel.chapters[i].title, visits[i]?.mode ?: VisitMode.READ.name, at))
                    if (latest == null || h.lastRead > latest.second) latest = i to h.lastRead
                }
                val row = db.books().get(key)
                if (row != null) {
                    val lastRead = listOfNotNull(row.lastReadAt, latest?.second).maxOrNull()
                    val addedAt = m.dateAdded.takeIf { it > 0 }?.let { minOf(it, row.addedAt) } ?: row.addedAt
                    db.books().setDates(key, addedAt, lastRead)
                }
                // The resume point: the latest chapter read, where it was left.
                if (latest != null && db.progress().get(key) == null) {
                    val page = m.chapters.firstOrNull { it.url == stored.novel.chapters[latest.first].path }?.lastPageRead?.toInt() ?: 0
                    db.progress().upsert(ProgressEntity(key, latest.first, page, 0, 0f, latest.second))
                }
                val ids = m.categories.mapNotNull { byOrder[it]?.name }.map { categoryId(it) }
                if (ids.isNotEmpty() && db === d) db.categories().insertMemberships(ids.map { BookCategoryEntity(key, it) })
            }
            val mode = ViewerFlags.mode(m.viewerFlags ?: m.viewer)
            if (mode != ViewerFlags.DEFAULT && host.readingMode(key) == null) host.setReadingMode(key, mode)
        }
        val anime = restoreAnime(backup, web, needCovers)
        val repositories = runCatching { host.addRepositories(backup.extensionRepos) }.getOrDefault(0) +
            runCatching { host.addAnimeRepositories(backup.animeExtensionRepos) }.getOrDefault(0)
        if (backup.sourcePreferences.isNotEmpty()) host.restoreSourcePreferences(backup.sourcePreferences)
        val names = backup.sources.associate { it.sourceId to it.name }
        val animeNames = backup.animeSources.associate { it.sourceId to it.name }
        return TachiRestoreResult(
            added = added,
            merged = merged,
            skippedLocal = skippedLocal + anime.skippedLocal,
            repositories = repositories,
            missingSources = missing.map { names[it]?.takeIf(String::isNotBlank) ?: it.toString() } +
                anime.missing.map { animeNames[it]?.takeIf(String::isNotBlank) ?: it.toString() },
            needCovers = needCovers,
            sourceNames = backup.sources.filter { it.name.isNotBlank() }.associate { PREFIX + it.sourceId to it.name } +
                backup.animeSources.filter { it.name.isNotBlank() }.associate { ANIME_PREFIX + it.sourceId to it.name },
            animeAdded = anime.added,
            animeMerged = anime.merged,
        )
    }

    private class AnimeRestore(val added: Int, val merged: Int, val skippedLocal: Int, val missing: Set<Long>)

    /**
     * Aniyomi's and Anikku's anime, into the Anime library, whether or not their extensions are
     * installed (Library updates names the missing ones). A series' seasons, entries of their own
     * there, become groups of their series' episode list, as Sylph shows seasons.
     */
    private suspend fun restoreAnime(backup: TachiBackup, web: WebLibrary, needCovers: MutableList<String>): AnimeRestore {
        val d = animeDb
        val byOrder = backup.animeCategories.associateBy { it.order }
        val categoryIds = HashMap<String, Long>()
        suspend fun categoryId(name: String): Long {
            categoryIds[name.lowercase()]?.let { return it }
            val existing = d.categories().all()
            val id = existing.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
                ?: d.categories().insert(CategoryEntity(name = name, sort = (existing.maxOfOrNull { it.sort } ?: -1) + 1))
            categoryIds[name.lowercase()] = id
            return id
        }
        for (c in backup.animeCategories.sortedBy { it.order }) categoryId(c.name)

        val seasonsOf = backup.anime.filter { it.parentId != null }.groupBy { it.parentId }
        val ids = backup.anime.mapNotNull { it.id }.toSet()
        var added = 0
        var merged = 0
        var skippedLocal = 0
        val missing = LinkedHashSet<Long>()
        // Seasons whose series is in the backup go with it; the others stand alone.
        for (a in backup.anime.filter { it.parentId == null || it.parentId !in ids }) {
            if (a.source == LOCAL_SOURCE) {
                skippedLocal++
                continue
            }
            if (host.animeSourceName(a.source) == null) missing += a.source
            val key = WebKey.of(ANIME_PREFIX + a.source, a.url)
            val seasons = a.id?.let { seasonsOf[it] }.orEmpty().sortedWith(compareBy({ it.seasonNumber }, { it.seasonSourceOrder }))
            // Each part's episodes oldest first (sources give the newest first); seasons oldest first.
            val parts = (listOf(a to null) + seasons.map { s ->
                s to (s.title.ifBlank { null } ?: s.seasonNumber.takeIf { it > 0 }?.let { "Season ${it.toInt()}" } ?: "Season")
            })
            val all = parts.flatMap { (part, section) -> part.episodes.sortedByDescending { it.sourceOrder }.map { it to section } }
            val episodes = all.map { (e, section) ->
                OnlineChapter(
                    path = e.url,
                    title = e.name.trim().ifBlank { "Episode" }.let { t -> if (section != null && !t.contains(section, ignoreCase = true)) "$section · $t" else t },
                    scanlator = e.scanlator?.trim()?.takeIf { it.isNotBlank() },
                    number = e.episodeNumber.takeIf { it >= 0 },
                    releaseTime = e.dateUpload.takeIf { it > 0 }?.toString(),
                    memo = e.memo?.decodeToString()?.takeIf { it.isNotBlank() },
                    section = section,
                    preview = e.previewUrl?.takeIf { it.isNotBlank() },
                    summary = e.summary?.trim()?.takeIf { it.isNotBlank() },
                )
            }.distinctBy { it.path }
            val old = web.stored(key)
            // What the source gave last stays; the backup fills in a series not fetched yet.
            val novel = old?.novel?.takeIf { it.chapters.isNotEmpty() } ?: OnlineNovel(
                title = a.title,
                authors = listOfNotNull(a.author, a.artist).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                coverUrl = a.thumbnailUrl,
                description = a.description,
                genres = a.genre,
                status = entryStatusOf(a.status),
                chapters = episodes,
                memo = a.memo?.decodeToString()?.takeIf { it.isNotBlank() },
            )
            val existed = d.books().get(key) != null
            val (stored, _) = web.save(key, novel, fetchCover = false)
            repo.upsertOnline(key, stored, 0, addToLibrary = a.favorite || seasons.any { it.favorite })
            if (stored.cover == null) needCovers += key
            if (existed) merged++ else added++

            val db = repo.db(key)
            val index = stored.novel.chapters.withIndex().associate { (i, c) -> c.path to i }
            val backupEpisodes = all.map { it.first }.associateBy { it.url }
            val history = (listOf(a) + seasons).flatMap { it.history }
            db.withTransaction {
                val now = System.currentTimeMillis()
                for (e in backupEpisodes.values) {
                    if (!e.seen && e.lastSecondSeen <= 0) continue
                    val i = index[e.url] ?: continue
                    val had = db.chapterProgress().get(key, i)
                    val seenPart = if (e.totalSeconds > 0) (e.lastSecondSeen.toFloat() / e.totalSeconds).coerceIn(0f, 1f) else 0f
                    val read = (had?.read ?: false) || e.seen
                    db.chapterProgress().upsert(
                        ChapterProgressEntity(
                            bookKey = key,
                            chapterIndex = i,
                            blockIndex = 0,
                            // Where it was left, in ms, as the player keeps it.
                            charOffset = maxOf(had?.charOffset ?: 0, e.lastSecondSeen.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()),
                            furthest = if (read) 1f else maxOf(had?.furthest ?: 0f, seenPart),
                            read = read,
                            updatedAt = maxOf(had?.updatedAt ?: 0, now),
                        ),
                    )
                }
                val visits = db.history().all(key).associateBy { it.chapterIndex }
                var latest: Pair<Int, Long>? = null
                for (h in history) {
                    val i = index[h.url] ?: continue
                    val at = maxOf(visits[i]?.visitedAt ?: 0, h.lastRead)
                    db.history().upsert(HistoryEntity(key, i, stored.novel.chapters[i].title, visits[i]?.mode ?: VisitMode.READ.name, at))
                    if (latest == null || h.lastRead > latest.second) latest = i to h.lastRead
                }
                val row = db.books().get(key)
                if (row != null) {
                    val lastRead = listOfNotNull(row.lastReadAt, latest?.second).maxOrNull()
                    val addedAt = a.dateAdded.takeIf { it > 0 }?.let { minOf(it, row.addedAt) } ?: row.addedAt
                    db.books().setDates(key, addedAt, lastRead)
                }
                if (latest != null && db.progress().get(key) == null) {
                    val e = backupEpisodes[stored.novel.chapters[latest.first].path]
                    val at = e?.lastSecondSeen?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
                    val part = if (e != null && e.totalSeconds > 0) (e.lastSecondSeen.toFloat() / e.totalSeconds).coerceIn(0f, 1f) else 0f
                    db.progress().upsert(ProgressEntity(key, latest.first, 0, at, part, latest.second))
                }
                val cats = (listOf(a) + seasons).flatMap { it.categories }.distinct().mapNotNull { byOrder[it]?.name }.map { categoryId(it) }
                if (cats.isNotEmpty() && db === d) db.categories().insertMemberships(cats.map { BookCategoryEntity(key, it) })
            }
        }
        return AnimeRestore(added, merged, skippedLocal, missing)
    }

    companion object {
        /** Mihon sources' library prefix (see TachiyomiNovels). */
        const val PREFIX = "tachiyomi."

        /** Aniyomi sources' library prefix. */
        const val ANIME_PREFIX = "aniyomi."

        /** Mihon's and Aniyomi's local source. */
        const val LOCAL_SOURCE = 0L

        fun statusOf(status: String?): Int = when (status?.let { s -> EntryStatus.entries.firstOrNull { it.name == s } }) {
            EntryStatus.ONGOING -> MangaStatus.ONGOING
            EntryStatus.COMPLETED -> MangaStatus.COMPLETED
            EntryStatus.HIATUS -> MangaStatus.ON_HIATUS
            EntryStatus.CANCELLED -> MangaStatus.CANCELLED
            else -> MangaStatus.UNKNOWN
        }

        fun entryStatusOf(status: Int): EntryStatus = when (status) {
            MangaStatus.ONGOING -> EntryStatus.ONGOING
            MangaStatus.COMPLETED, MangaStatus.PUBLISHING_FINISHED -> EntryStatus.COMPLETED
            MangaStatus.ON_HIATUS -> EntryStatus.HIATUS
            MangaStatus.CANCELLED -> EntryStatus.CANCELLED
            else -> EntryStatus.UNKNOWN
        }
    }
}
