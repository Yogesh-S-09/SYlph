package com.msy.sylph.source.opds

/**
 * One page of an OPDS 1.x catalogue (an Atom feed): navigation entries that lead to more
 * feeds, and publications that can be downloaded.
 */
data class OpdsFeed(
    /** Address the feed was loaded from (after redirects); relative links are resolved against it. */
    val url: String,
    val title: String,
    val subtitle: String? = null,
    val iconUrl: String? = null,
    val entries: List<OpdsEntry> = emptyList(),
    /** The next page of this feed (`rel="next"`). */
    val nextUrl: String? = null,
    /** The catalogue's first page (`rel="start"`). */
    val startUrl: String? = null,
    /** A search URL template with `{searchTerms}` (`rel="search"`, Atom type). */
    val searchTemplate: String? = null,
    /** An OpenSearch description to read the search template from (`rel="search"`). */
    val searchDescriptionUrl: String? = null,
) {
    val canSearch: Boolean get() = searchTemplate != null || searchDescriptionUrl != null

    /**
     * Two or three editions of one book on a page of their own (Project Gutenberg links each
     * title to such a page): shown as that book rather than as a list.
     */
    val isSingleBook: Boolean
        get() = entries.isNotEmpty() && entries.size <= 4 && nextUrl == null &&
            entries.all { it.isPublication } && entries.map { it.title.trim().lowercase() }.distinct().size == 1
}

data class OpdsEntry(
    val id: String,
    val title: String,
    val authors: List<String> = emptyList(),
    /** Plain text: the entry's summary, or its content when it has no summary. */
    val summary: String? = null,
    /** Plain text of the full description (content), when it differs from [summary]. */
    val content: String? = null,
    val language: String? = null,
    val publisher: String? = null,
    /** Publication date as given by the catalogue (ISO 8601 or a year). */
    val issued: String? = null,
    val categories: List<String> = emptyList(),
    val coverUrl: String? = null,
    val thumbnailUrl: String? = null,
    /** The feed a navigation entry leads to. */
    val navigationUrl: String? = null,
    val acquisitions: List<OpdsAcquisition> = emptyList(),
    /** Other feeds about this entry: "By the same author", subjects, shelves … */
    val related: List<OpdsLink> = emptyList(),
) {
    val isPublication: Boolean get() = acquisitions.isNotEmpty()

    /** Downloads Sylph can open now, smallest first. */
    val epubs: List<OpdsAcquisition> get() = acquisitions.filter { it.isEpub }.sortedBy { it.length ?: Long.MAX_VALUE }

    /** Text under the title in a list: the authors, or a short description. */
    val byline: String? get() = authors.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: summary?.lineSequence()?.firstOrNull()
}

data class OpdsAcquisition(
    val url: String,
    val type: String?,
    /** `http://opds-spec.org/acquisition`, `…/open-access`, `…/borrow`, `…/buy`, `…/sample` … */
    val rel: String,
    val title: String? = null,
    /** Size in bytes, when the catalogue says. */
    val length: Long? = null,
) {
    val isEpub: Boolean get() = type?.substringBefore(';')?.trim()?.equals(EPUB, ignoreCase = true) == true
    val isFree: Boolean get() = rel == ACQUISITION || rel.endsWith("/open-access") || rel.endsWith("/sample")

    companion object {
        const val ACQUISITION = "http://opds-spec.org/acquisition"
        const val EPUB = "application/epub+zip"
    }
}

data class OpdsLink(val url: String, val title: String?, val type: String?)

/** The catalogue could not be read: network, server or format problem, with a readable message. */
open class OpdsException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The server wants a user name and password (HTTP 401). [rejected]: a user name and password
 * were sent and not accepted; [unsupported]: the kind of sign-in it asks for, when Sylph knows
 * none of them (it answers Basic and Digest).
 */
class OpdsAuthException(val rejected: Boolean = false, val unsupported: String? = null) : OpdsException(
    when {
        unsupported != null -> "This server asks for $unsupported sign-in, which Sylph doesn't support. Allow Basic or Digest sign-in on the server, or access without a password."
        rejected -> "The server didn't accept the user name and password."
        else -> "This catalogue needs a user name and password."
    },
)
