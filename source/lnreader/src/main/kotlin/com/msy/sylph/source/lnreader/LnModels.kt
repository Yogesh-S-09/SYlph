package com.msy.sylph.source.lnreader

import org.json.JSONArray
import org.json.JSONObject

/** A novel in a source's list or search results. [path] is relative to the source's site. */
data class NovelItem(
    val name: String,
    val path: String,
    val cover: String? = null,
)

/** One chapter of a novel; [page] is the chapter-list page it is on, for paged sources. */
data class ChapterItem(
    val name: String,
    val path: String,
    val releaseTime: String? = null,
    val chapterNumber: Double? = null,
    val page: String? = null,
)

/** A novel's page: its details and chapters (the first page of them when [totalPages] > 1). */
data class SourceNovel(
    val path: String,
    val name: String,
    val cover: String? = null,
    val genres: List<String> = emptyList(),
    val summary: String? = null,
    val author: String? = null,
    val artist: String? = null,
    /** LNReader's NovelStatus values: "Ongoing", "Completed", "On Hiatus" … */
    val status: String? = null,
    val chapters: List<ChapterItem> = emptyList(),
    val totalPages: Int? = null,
)

/** What a plugin says about itself once loaded. */
data class PluginInfo(
    val id: String,
    val name: String,
    val site: String,
    val version: String,
    val filters: List<SourceFilter>,
    val settings: List<SourceSetting>,
    /** Headers covers need (a Referer, often): LNReader's `imageRequestInit`. */
    val imageHeaders: Map<String, String>,
    /** The chapter list comes in pages (`parsePage`). */
    val pagedChapters: Boolean,
)

/** A choice in a filter or setting. */
data class Option(val label: String, val value: String)

/** Search filters a plugin offers (LNReader's `filters`), with their default values. */
sealed interface SourceFilter {
    val key: String
    val label: String

    data class Picker(override val key: String, override val label: String, val options: List<Option>, val value: String) : SourceFilter
    data class Text(override val key: String, override val label: String, val value: String) : SourceFilter
    data class Switch(override val key: String, override val label: String, val value: Boolean) : SourceFilter
    data class Checkboxes(override val key: String, override val label: String, val options: List<Option>, val value: Set<String>) : SourceFilter

    /** Each option can be included, excluded or left out. */
    data class TriState(
        override val key: String,
        override val label: String,
        val options: List<Option>,
        val include: Set<String>,
        val exclude: Set<String>,
    ) : SourceFilter

    data class MultiText(override val key: String, override val label: String, val values: List<String>) : SourceFilter
}

/** A plugin's own settings (LNReader's `pluginSettings`), kept in the plugin's storage. */
sealed interface SourceSetting {
    val key: String
    val label: String

    data class Text(override val key: String, override val label: String, val default: String) : SourceSetting
    data class Switch(override val key: String, override val label: String, val default: Boolean) : SourceSetting
    data class Select(override val key: String, override val label: String, val options: List<Option>, val default: String) : SourceSetting
    data class Checkboxes(override val key: String, override val label: String, val options: List<Option>, val default: Set<String>) : SourceSetting
}

/** The filters' values as popularNovels takes them: `{ key: value }`. */
fun List<SourceFilter>.toValues(): JSONObject = JSONObject().also { out ->
    for (f in this) {
        val value: Any = when (f) {
            is SourceFilter.Picker -> f.value
            is SourceFilter.Text -> f.value
            is SourceFilter.Switch -> f.value
            is SourceFilter.Checkboxes -> JSONArray(f.value.toList())
            is SourceFilter.TriState -> JSONObject().put("include", JSONArray(f.include.toList())).put("exclude", JSONArray(f.exclude.toList()))
            is SourceFilter.MultiText -> JSONArray(f.values)
        }
        out.put(f.key, value)
    }
}

internal object LnJson {

    fun pluginInfo(json: String): PluginInfo {
        val o = JSONObject(json)
        val id = o.optString("id").ifBlank { throw SourceException("The plugin has no id") }
        return PluginInfo(
            id = id,
            name = o.optString("name").ifBlank { id },
            site = o.optString("site"),
            version = o.optString("version"),
            filters = o.optJSONObject("filters")?.let(::filters).orEmpty(),
            settings = o.optJSONObject("pluginSettings")?.let(::settings).orEmpty(),
            imageHeaders = o.optJSONObject("imageRequestInit")?.optJSONObject("headers")?.let { h ->
                h.keys().asSequence().associateWith { h.optString(it) }.filterValues { it.isNotEmpty() }
            }.orEmpty(),
            pagedChapters = o.optBoolean("hasParsePage"),
        )
    }

    fun novels(json: String): List<NovelItem> {
        val array = parseArray(json) ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val path = o.text("path") ?: return@mapNotNull null
            NovelItem(name = o.text("name") ?: path, path = path, cover = o.text("cover"))
        }.distinctBy { it.path }
    }

    fun novel(json: String, requestedPath: String): SourceNovel {
        val o = parseObject(json) ?: throw SourceException("The source returned no novel")
        val genres = when (val g = o.opt("genres")) {
            is JSONArray -> (0 until g.length()).mapNotNull { g.optString(it).trim().takeIf(String::isNotEmpty) }
            is String -> g.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
        return SourceNovel(
            path = o.text("path") ?: requestedPath,
            name = o.text("name") ?: throw SourceException("The source returned a novel without a name"),
            cover = o.text("cover"),
            genres = genres.distinct(),
            summary = o.text("summary"),
            author = o.text("author"),
            artist = o.text("artist"),
            status = o.text("status"),
            chapters = o.optJSONArray("chapters")?.let(::chapters).orEmpty(),
            totalPages = o.opt("totalPages").let { (it as? Number)?.toInt() ?: (it as? String)?.toIntOrNull() }?.takeIf { it > 0 },
        )
    }

    fun page(json: String): List<ChapterItem> {
        val o = parseObject(json) ?: return emptyList()
        return o.optJSONArray("chapters")?.let(::chapters).orEmpty()
    }

    fun chapters(array: JSONArray): List<ChapterItem> =
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val path = o.text("path") ?: return@mapNotNull null
            ChapterItem(
                name = o.text("name") ?: "Chapter ${i + 1}",
                path = path,
                releaseTime = o.text("releaseTime"),
                chapterNumber = o.opt("chapterNumber").let { (it as? Number)?.toDouble() ?: (it as? String)?.toDoubleOrNull() },
                page = o.text("page"),
            )
        }.distinctBy { it.path }

    fun string(json: String): String? = runCatching { JSONArray("[$json]").opt(0) as? String }.getOrNull()

    private fun parseArray(json: String): JSONArray? = runCatching { JSONArray(json) }.getOrNull()
    private fun parseObject(json: String): JSONObject? = runCatching { JSONObject(json) }.getOrNull()

    /** A string field, or a number written as one; null when missing or blank. */
    private fun JSONObject.text(name: String): String? = when (val v = opt(name)) {
        is String -> v.trim().takeIf { it.isNotEmpty() }
        is Number -> v.toString()
        else -> null
    }

    private fun options(array: JSONArray?): List<Option> =
        (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val o = array!!.optJSONObject(i) ?: return@mapNotNull null
            val value = o.opt("value")?.toString() ?: return@mapNotNull null
            Option(o.optString("label").ifBlank { value }, value)
        }

    private fun strings(v: Any?): List<String> = when (v) {
        is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it)?.toString() }
        is String -> listOf(v)
        else -> emptyList()
    }

    private fun filters(o: JSONObject): List<SourceFilter> = o.keys().asSequence().mapNotNull { key ->
        val f = o.optJSONObject(key) ?: return@mapNotNull null
        val label = f.optString("label").ifBlank { key }
        when (f.optString("type")) {
            "Picker" -> SourceFilter.Picker(key, label, options(f.optJSONArray("options")), f.opt("value")?.toString().orEmpty())
            "Text" -> SourceFilter.Text(key, label, f.optString("value"))
            "Switch" -> SourceFilter.Switch(key, label, f.optBoolean("value"))
            "Checkbox" -> SourceFilter.Checkboxes(key, label, options(f.optJSONArray("options")), strings(f.opt("value")).toSet())
            "XCheckbox" -> {
                val v = f.optJSONObject("value")
                SourceFilter.TriState(
                    key, label, options(f.optJSONArray("options")),
                    strings(v?.opt("include")).toSet(), strings(v?.opt("exclude")).toSet(),
                )
            }
            "MultiText" -> SourceFilter.MultiText(key, label, strings(f.opt("value")))
            else -> null
        }
    }.toList()

    private fun settings(o: JSONObject): List<SourceSetting> = o.keys().asSequence().mapNotNull { key ->
        val s = o.optJSONObject(key) ?: return@mapNotNull null
        val label = s.optString("label").ifBlank { key }
        when (s.optString("type").ifBlank { "Text" }) {
            "Text" -> SourceSetting.Text(key, label, s.opt("value")?.toString().orEmpty())
            "Switch" -> SourceSetting.Switch(key, label, s.optBoolean("value"))
            "Select" -> SourceSetting.Select(key, label, options(s.optJSONArray("options")), s.opt("value")?.toString().orEmpty())
            "CheckboxGroup" -> SourceSetting.Checkboxes(key, label, options(s.optJSONArray("options")), strings(s.opt("value")).toSet())
            else -> null
        }
    }.toList()
}

/** A source failed in a way worth showing (the message is written for the reader). */
class SourceException(message: String, cause: Throwable? = null) : Exception(message, cause)
