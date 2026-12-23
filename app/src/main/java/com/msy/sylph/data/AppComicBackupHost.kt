package com.msy.sylph.data

import android.content.Context
import com.msy.sylph.core.backup.BackupExtensionRepos
import com.msy.sylph.core.backup.BackupPreference
import com.msy.sylph.core.backup.BackupSourcePreferences
import com.msy.sylph.core.backup.BooleanPreferenceValue
import com.msy.sylph.core.backup.FloatPreferenceValue
import com.msy.sylph.core.backup.IntPreferenceValue
import com.msy.sylph.core.backup.LongPreferenceValue
import com.msy.sylph.core.backup.StringPreferenceValue
import com.msy.sylph.core.backup.StringSetPreferenceValue
import com.msy.sylph.core.backup.ViewerFlags
import com.msy.sylph.core.data.ComicBackupHost
import com.msy.sylph.feature.manga.PageMode
import com.msy.sylph.feature.manga.PageReaderSettings
import com.msy.sylph.source.tachiyomi.TachiyomiExtensions
import java.io.File

/** Reading modes, repositories and extension settings, for comics backups. */
class AppComicBackupHost(
    private val context: Context,
    private val extensions: TachiyomiExtensions,
    private val animeExtensions: TachiyomiExtensions? = null,
) : ComicBackupHost {
    private val pages by lazy { PageReaderSettings(context) }

    override fun sourceName(id: Long): String? = extensions.source(id)?.name

    override fun animeSourceName(id: Long): String? = animeExtensions?.source(id)?.name

    override fun readingMode(key: String): Int? {
        if (!pages.hasModeFor(key)) return null
        return when (pages.modeFor(key, com.msy.sylph.core.model.MediaKind.MANGA)) {
            PageMode.LEFT_TO_RIGHT -> ViewerFlags.LEFT_TO_RIGHT
            PageMode.RIGHT_TO_LEFT -> ViewerFlags.RIGHT_TO_LEFT
            PageMode.VERTICAL -> ViewerFlags.VERTICAL
            PageMode.WEBTOON -> ViewerFlags.WEBTOON
            PageMode.WEBTOON_GAPS -> ViewerFlags.CONTINUOUS_VERTICAL
        }
    }

    override fun setReadingMode(key: String, mode: Int) {
        val page = when (mode) {
            ViewerFlags.LEFT_TO_RIGHT -> PageMode.LEFT_TO_RIGHT
            ViewerFlags.RIGHT_TO_LEFT -> PageMode.RIGHT_TO_LEFT
            ViewerFlags.VERTICAL -> PageMode.VERTICAL
            ViewerFlags.WEBTOON -> PageMode.WEBTOON
            ViewerFlags.CONTINUOUS_VERTICAL -> PageMode.WEBTOON_GAPS
            else -> return
        }
        pages.setMode(key, page)
    }

    // Mihon keeps a repository as its base address (index.min.json is read under it).
    // Paperback repositories stay out: Mihon can't read them.
    override fun repositories(): List<BackupExtensionRepos> = repositoriesOf(extensions)

    override fun animeRepositories(): List<BackupExtensionRepos> = animeExtensions?.let(::repositoriesOf).orEmpty()

    override suspend fun addRepositories(repos: List<BackupExtensionRepos>): Int = addTo(extensions, repos)

    override suspend fun addAnimeRepositories(repos: List<BackupExtensionRepos>): Int = animeExtensions?.let { addTo(it, repos) } ?: 0

    private fun repositoriesOf(extensions: TachiyomiExtensions): List<BackupExtensionRepos> = extensions.repositories.value.filterNot { r ->
        r.extensions.isNotEmpty() && r.extensions.all { it.pkg.startsWith("paperback.") }
    }.map { r ->
        val base = r.url.trimEnd('/')
        BackupExtensionRepos(
            baseUrl = base,
            name = r.name ?: base.substringAfter("://").substringBefore('/'),
            website = base,
            signingKeyFingerprint = r.signingKey.orEmpty(),
        )
    }

    private suspend fun addTo(extensions: TachiyomiExtensions, repos: List<BackupExtensionRepos>): Int {
        val known = extensions.repositories.value.map { it.url }.toSet()
        return repos.count { r ->
            TachiyomiExtensions.normalize(r.baseUrl) !in known && extensions.addRepository(r.baseUrl).isSuccess
        }
    }

    override fun sourcePreferences(): List<BackupSourcePreferences> {
        val dir = File(context.dataDir, "shared_prefs")
        val names = dir.listFiles { f -> f.name.startsWith("source_") && f.name.endsWith(".xml") }.orEmpty().map { it.name.removeSuffix(".xml") }
        return names.sorted().mapNotNull { name ->
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE).all.mapNotNull { (k, v) ->
                val value = when (v) {
                    is Int -> IntPreferenceValue(v)
                    is Long -> LongPreferenceValue(v)
                    is Float -> FloatPreferenceValue(v)
                    is String -> StringPreferenceValue(v)
                    is Boolean -> BooleanPreferenceValue(v)
                    is Set<*> -> StringSetPreferenceValue(v.filterIsInstance<String>().toSet())
                    else -> null
                }
                value?.let { BackupPreference(k, it) }
            }
            prefs.takeIf { it.isNotEmpty() }?.let { BackupSourcePreferences(name, it) }
        }
    }

    override fun restoreSourcePreferences(prefs: List<BackupSourcePreferences>) {
        for (source in prefs) {
            if (!source.sourceKey.startsWith("source_") || '/' in source.sourceKey) continue
            val edit = context.getSharedPreferences(source.sourceKey, Context.MODE_PRIVATE).edit()
            for (p in source.prefs) {
                when (val v = p.value) {
                    is IntPreferenceValue -> edit.putInt(p.key, v.value)
                    is LongPreferenceValue -> edit.putLong(p.key, v.value)
                    is FloatPreferenceValue -> edit.putFloat(p.key, v.value)
                    is StringPreferenceValue -> edit.putString(p.key, v.value)
                    is BooleanPreferenceValue -> edit.putBoolean(p.key, v.value)
                    is StringSetPreferenceValue -> edit.putStringSet(p.key, v.value)
                }
            }
            edit.apply()
        }
    }
}
