@file:OptIn(ExperimentalSerializationApi::class)

package com.msy.sylph.core.backup

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/*
 * The `.tachibk` backup of Mihon and its forks: a gzip-compressed protocol buffer. The field
 * numbers follow Mihon's (manga, fields 1-106) and Aniyomi's (anime, fields 500-506) models,
 * so one file restores in Mihon, TachiyomiSY, Aniyomi and Anikku. Fields without a default
 * are required by those apps and are always written; others are written when not default.
 */

@Serializable
data class TachiBackup(
    @ProtoNumber(1) val manga: List<BackupManga> = emptyList(),
    @ProtoNumber(2) val categories: List<BackupCategory> = emptyList(),
    @ProtoNumber(101) val sources: List<BackupSource> = emptyList(),
    @ProtoNumber(105) val sourcePreferences: List<BackupSourcePreferences> = emptyList(),
    @ProtoNumber(106) val extensionRepos: List<BackupExtensionRepos> = emptyList(),
    /** Aniyomi: false when the file is in the current format (manga and anime). */
    @ProtoNumber(500) val isLegacy: Boolean = true,
    @ProtoNumber(501) val anime: List<BackupAnime> = emptyList(),
    @ProtoNumber(502) val animeCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(503) val animeSources: List<BackupSource> = emptyList(),
    /** Aniyomi's anime extension repositories. */
    @ProtoNumber(505) val animeExtensionRepos: List<BackupExtensionRepos> = emptyList(),
)

@Serializable
data class BackupManga(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: List<String> = emptyList(),
    @ProtoNumber(8) val status: Int = 0,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(13) val dateAdded: Long = 0,
    /** Mihon's reading mode in the low bits (see [ViewerFlags]). */
    @ProtoNumber(14) val viewer: Int = 0,
    @ProtoNumber(16) val chapters: List<BackupChapter> = emptyList(),
    /** The [BackupCategory.order] values of the entry's categories. */
    @ProtoNumber(17) val categories: List<Long> = emptyList(),
    @ProtoNumber(100) val favorite: Boolean = true,
    @ProtoNumber(101) val chapterFlags: Int = 0,
    @ProtoNumber(103) val viewerFlags: Int? = null,
    @ProtoNumber(104) val history: List<BackupHistory> = emptyList(),
    @ProtoNumber(105) val updateStrategy: Int = 0,
    @ProtoNumber(106) val lastModifiedAt: Long = 0,
    @ProtoNumber(107) val favoriteModifiedAt: Long? = null,
    @ProtoNumber(109) val version: Long = 0,
    @ProtoNumber(110) val notes: String = "",
    @ProtoNumber(111) val initialized: Boolean = false,
    /** What the source keeps with the entry: a JSON object, as UTF-8. */
    @ProtoNumber(112) val memo: ByteArray? = null,
) {
    override fun equals(other: Any?) = other is BackupManga && other.source == source && other.url == url
    override fun hashCode() = 31 * source.hashCode() + url.hashCode()
}

@Serializable
data class BackupChapter(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val scanlator: String? = null,
    @ProtoNumber(4) val read: Boolean = false,
    @ProtoNumber(5) val bookmark: Boolean = false,
    @ProtoNumber(6) val lastPageRead: Long = 0,
    @ProtoNumber(7) val dateFetch: Long = 0,
    @ProtoNumber(8) val dateUpload: Long = 0,
    @ProtoNumber(9) val chapterNumber: Float = 0f,
    @ProtoNumber(10) val sourceOrder: Long = 0,
    @ProtoNumber(11) val lastModifiedAt: Long = 0,
    @ProtoNumber(12) val version: Long = 0,
    @ProtoNumber(13) val memo: ByteArray? = null,
) {
    override fun equals(other: Any?) = other is BackupChapter && other.url == url
    override fun hashCode() = url.hashCode()
}

@Serializable
data class BackupCategory(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val order: Long = 0,
    @ProtoNumber(3) val id: Long = 0,
    @ProtoNumber(100) val flags: Long = 0,
)

@Serializable
data class BackupHistory(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val lastRead: Long,
    @ProtoNumber(3) val readDuration: Long = 0,
)

@Serializable
data class BackupSource(
    @ProtoNumber(1) val name: String = "",
    @ProtoNumber(2) val sourceId: Long,
)

@Serializable
data class BackupExtensionRepos(
    @ProtoNumber(1) val baseUrl: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val shortName: String? = null,
    @ProtoNumber(4) val website: String,
    @ProtoNumber(5) val signingKeyFingerprint: String,
)

/** An extension's own settings: [sourceKey] is its preferences' name (`source_<id>`). */
@Serializable
data class BackupSourcePreferences(
    @ProtoNumber(1) val sourceKey: String,
    @ProtoNumber(2) val prefs: List<BackupPreference> = emptyList(),
)

@Serializable
data class BackupPreference(
    @ProtoNumber(1) val key: String,
    @ProtoNumber(2) val value: PreferenceValue,
)

/** A preference value, named as in Mihon so the polymorphic encoding matches. */
@Serializable
sealed class PreferenceValue

@Serializable
@SerialName("eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue")
data class IntPreferenceValue(val value: Int) : PreferenceValue()

@Serializable
@SerialName("eu.kanade.tachiyomi.data.backup.models.LongPreferenceValue")
data class LongPreferenceValue(val value: Long) : PreferenceValue()

@Serializable
@SerialName("eu.kanade.tachiyomi.data.backup.models.FloatPreferenceValue")
data class FloatPreferenceValue(val value: Float) : PreferenceValue()

@Serializable
@SerialName("eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue")
data class StringPreferenceValue(val value: String) : PreferenceValue()

@Serializable
@SerialName("eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue")
data class BooleanPreferenceValue(val value: Boolean) : PreferenceValue()

@Serializable
@SerialName("eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue")
data class StringSetPreferenceValue(val value: Set<String>) : PreferenceValue()

/**
 * An Aniyomi/Anikku anime entry. A season of a series is an entry of its own whose
 * [parentId] is its series' [id].
 */
@Serializable
data class BackupAnime(
    @ProtoNumber(1) val source: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val artist: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val description: String? = null,
    @ProtoNumber(7) val genre: List<String> = emptyList(),
    @ProtoNumber(8) val status: Int = 0,
    @ProtoNumber(9) val thumbnailUrl: String? = null,
    @ProtoNumber(13) val dateAdded: Long = 0,
    @ProtoNumber(16) val episodes: List<BackupEpisode> = emptyList(),
    /** The [BackupCategory.order] values of the entry's anime categories. */
    @ProtoNumber(17) val categories: List<Long> = emptyList(),
    @ProtoNumber(100) val favorite: Boolean = true,
    @ProtoNumber(101) val episodeFlags: Int = 0,
    @ProtoNumber(104) val history: List<BackupHistory> = emptyList(),
    /** What the source keeps with the entry: a JSON object, as UTF-8. */
    @ProtoNumber(112) val memo: ByteArray? = null,
    @ProtoNumber(500) val backgroundUrl: String? = null,
    @ProtoNumber(502) val parentId: Long? = null,
    @ProtoNumber(503) val id: Long? = null,
    @ProtoNumber(505) val seasonNumber: Double = -1.0,
    @ProtoNumber(506) val seasonSourceOrder: Long = 0,
) {
    override fun equals(other: Any?) = other is BackupAnime && other.source == source && other.url == url
    override fun hashCode() = 31 * source.hashCode() + url.hashCode()
}

/** An Aniyomi episode. Its times are milliseconds, whatever their names say. */
@Serializable
data class BackupEpisode(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val scanlator: String? = null,
    @ProtoNumber(4) val seen: Boolean = false,
    @ProtoNumber(5) val bookmark: Boolean = false,
    @ProtoNumber(6) val lastSecondSeen: Long = 0,
    @ProtoNumber(16) val totalSeconds: Long = 0,
    @ProtoNumber(7) val dateFetch: Long = 0,
    @ProtoNumber(8) val dateUpload: Long = 0,
    @ProtoNumber(9) val episodeNumber: Float = 0f,
    @ProtoNumber(10) val sourceOrder: Long = 0,
    @ProtoNumber(13) val memo: ByteArray? = null,
    @ProtoNumber(501) val fillermark: Boolean = false,
    @ProtoNumber(502) val summary: String? = null,
    @ProtoNumber(503) val previewUrl: String? = null,
) {
    override fun equals(other: Any?) = other is BackupEpisode && other.url == url
    override fun hashCode() = url.hashCode()
}

/** Mihon's reading modes, kept in the low three bits of [BackupManga.viewerFlags]. */
object ViewerFlags {
    const val DEFAULT = 0
    const val LEFT_TO_RIGHT = 1
    const val RIGHT_TO_LEFT = 2
    const val VERTICAL = 3
    const val WEBTOON = 4
    const val CONTINUOUS_VERTICAL = 5
    const val MASK = 7

    fun mode(flags: Int?): Int = (flags ?: 0) and MASK
}

/** Mihon's publication status values ([BackupManga.status]). */
object MangaStatus {
    const val UNKNOWN = 0
    const val ONGOING = 1
    const val COMPLETED = 2
    const val LICENSED = 3
    const val PUBLISHING_FINISHED = 4
    const val CANCELLED = 5
    const val ON_HIATUS = 6
}

/** Reads and writes `.tachibk` files. */
object TachiBackupCodec {
    private val proto = ProtoBuf

    fun encode(backup: TachiBackup): ByteArray = proto.encodeToByteArray(TachiBackup.serializer(), backup)

    fun decode(bytes: ByteArray): TachiBackup = proto.decodeFromByteArray(TachiBackup.serializer(), bytes)

    fun write(backup: TachiBackup, out: OutputStream) {
        GZIPOutputStream(out).use { it.write(encode(backup)) }
    }

    /** Reads a backup, gzip-compressed (as the apps write it) or not. */
    fun read(input: InputStream): TachiBackup {
        val bytes = input.readBytes()
        val raw = if (isGzip(bytes)) GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes
        return decode(raw)
    }

    fun toBytes(backup: TachiBackup): ByteArray = ByteArrayOutputStream().also { write(backup, it) }.toByteArray()

    fun isGzip(head: ByteArray) = head.size >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()
}
