package com.msy.sylph.source.opds

import org.jsoup.Jsoup
import org.jsoup.helper.W3CDom
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory

/** Reads OPDS 1.x (Atom) feeds and OpenSearch descriptions. */
object OpdsParser {
    private const val ATOM = "http://www.w3.org/2005/Atom"
    private const val OPENSEARCH = "http://a9.com/-/spec/opensearch/1.1/"
    private val DC = setOf("http://purl.org/dc/terms/", "http://purl.org/dc/elements/1.1/")

    private val IMAGE_RELS = setOf("http://opds-spec.org/image", "http://opds-spec.org/cover", "x-stanza-cover-image")
    private val THUMBNAIL_RELS = setOf(
        "http://opds-spec.org/image/thumbnail",
        "http://opds-spec.org/thumbnail",
        "x-stanza-cover-image-thumbnail",
    )
    private val BLOCKS = setOf(
        "p", "div", "li", "ul", "ol", "dl", "dt", "dd", "h1", "h2", "h3", "h4", "h5", "h6",
        "blockquote", "pre", "table", "tr", "section", "article", "header", "footer",
    )

    /** Parses an Atom feed, or a single Atom entry document, loaded from [url]. */
    fun parseFeed(input: InputStream, url: String): OpdsFeed {
        val root = parseXml(input).documentElement
            ?: throw OpdsException("The catalogue sent an empty page")
        if (root.namespaceURI != ATOM) throw notOpds(root)
        return when (root.localName) {
            "feed" -> feed(root, url)
            "entry" -> OpdsFeed(url = url, title = text(root, "title") ?: "", entries = listOf(entry(root, url)))
            else -> throw notOpds(root)
        }
    }

    /**
     * The Atom search template of an OpenSearch description, or null when it has none. A
     * template keeps its `{searchTerms}` placeholder: fill it with [OpenSearch.fill].
     */
    fun parseSearchTemplate(input: InputStream, url: String): String? {
        val root = parseXml(input).documentElement ?: return null
        if (root.localName != "OpenSearchDescription") return null
        val urls = root.childElements().filter { it.localName == "Url" && it.namespaceURI == OPENSEARCH }
        val best = urls.firstOrNull { it.getAttribute("type").startsWith("application/atom+xml") && "opds" in it.getAttribute("type") }
            ?: urls.firstOrNull { it.getAttribute("type").startsWith("application/atom+xml") }
            ?: urls.firstOrNull()
        val template = best?.getAttribute("template")?.takeIf { it.isNotBlank() } ?: return null
        return resolveTemplate(url, template)
    }

    private fun feed(root: Element, url: String): OpdsFeed {
        var next: String? = null
        var start: String? = null
        var searchTemplate: String? = null
        var searchDescription: String? = null
        for (link in root.childElements().filter { it.isAtom("link") }) {
            val rel = link.getAttribute("rel")
            val type = link.getAttribute("type").lowercase()
            val href = link.getAttribute("href").takeIf { it.isNotBlank() } ?: continue
            when (rel) {
                "next" -> next = resolve(url, href)
                "start" -> start = resolve(url, href)
                "search" -> when {
                    "{searchterms}" in href.lowercase() -> searchTemplate = resolveTemplate(url, href)
                    type.startsWith("application/opensearchdescription+xml") || type.isEmpty() -> searchDescription = resolve(url, href)
                }
            }
        }
        return OpdsFeed(
            url = url,
            title = text(root, "title").orEmpty(),
            subtitle = text(root, "subtitle"),
            iconUrl = text(root, "icon")?.let { resolve(url, it) },
            entries = root.childElements().filter { it.isAtom("entry") }.map { entry(it, url) },
            nextUrl = next,
            startUrl = start,
            searchTemplate = searchTemplate,
            searchDescriptionUrl = searchDescription,
        )
    }

    private fun entry(el: Element, base: String): OpdsEntry {
        var cover: String? = null
        var thumbnail: String? = null
        var navigation: String? = null
        val acquisitions = mutableListOf<OpdsAcquisition>()
        val related = mutableListOf<OpdsLink>()
        for (link in el.childElements().filter { it.isAtom("link") }) {
            val rel = link.getAttribute("rel").ifEmpty { "alternate" }
            val type = link.getAttribute("type").ifEmpty { null }
            val href = link.getAttribute("href").takeIf { it.isNotBlank() }?.let { resolve(base, it) } ?: continue
            val title = link.getAttribute("title").ifBlank { null }
            val feedType = type?.lowercase()?.let { it.startsWith("application/atom+xml") || it.startsWith("application/opds+json") } == true
            when {
                rel.startsWith(OpdsAcquisition.ACQUISITION) ->
                    acquisitions += OpdsAcquisition(href, type, rel, title, link.getAttribute("length").toLongOrNull())
                rel in IMAGE_RELS -> cover = cover ?: href
                rel in THUMBNAIL_RELS -> thumbnail = thumbnail ?: href
                !feedType -> Unit // a web page, an image of another kind …
                "type=entry" in type!!.lowercase() -> Unit // the same entry as a document of its own
                rel == "related" -> related += OpdsLink(href, title, type)
                rel == "self" -> Unit
                else -> navigation = navigation ?: href
            }
        }
        val summary = textContent(el.firstAtom("summary"))
        val content = textContent(el.firstAtom("content"))
        return OpdsEntry(
            id = text(el, "id") ?: navigation ?: acquisitions.firstOrNull()?.url ?: text(el, "title").orEmpty(),
            title = text(el, "title").orEmpty().ifBlank { "Untitled" },
            authors = el.childElements().filter { it.isAtom("author") }.mapNotNull { text(it, "name") },
            summary = summary ?: content,
            content = content?.takeIf { summary != null && it != summary },
            language = dc(el, "language"),
            publisher = dc(el, "publisher"),
            issued = dc(el, "issued") ?: text(el, "published"),
            categories = el.childElements().filter { it.isAtom("category") }
                .mapNotNull { c -> c.getAttribute("label").ifBlank { c.getAttribute("term") }.ifBlank { null } }
                .distinct(),
            coverUrl = cover ?: thumbnail,
            thumbnailUrl = thumbnail ?: cover,
            navigationUrl = navigation,
            acquisitions = acquisitions,
            related = related,
        )
    }

    // ---- XML helpers -------------------------------------------------------------------------

    private fun parseXml(input: InputStream): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            // No DTDs or external entities: a catalogue is untrusted input.
            listOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            ).forEach { (feature, on) -> runCatching { setFeature(feature, on) } }
        }
        return try {
            factory.newDocumentBuilder().apply { setErrorHandler(QuietErrors) }.parse(InputSource(input))
        } catch (e: Exception) {
            throw OpdsException("This address doesn't lead to an OPDS catalogue (the page isn't a catalogue feed)", e)
        }
    }

    /** Parse problems become the exception above instead of noise on stderr. */
    private object QuietErrors : org.xml.sax.ErrorHandler {
        override fun warning(e: org.xml.sax.SAXParseException) = Unit
        override fun error(e: org.xml.sax.SAXParseException) = Unit
        override fun fatalError(e: org.xml.sax.SAXParseException) = throw e
    }

    private fun notOpds(root: Element) = OpdsException(
        if (root.localName.equals("html", ignoreCase = true)) {
            "This address is a web page, not an OPDS catalogue. Use the catalogue's OPDS address (often ending in /opds)."
        } else {
            "This address doesn't lead to an OPDS catalogue"
        },
    )

    private fun Element.isAtom(name: String) = localName == name && namespaceURI == ATOM

    private fun Element.childElements(): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n is Element) out += n
            n = n.nextSibling
        }
        return out
    }

    private fun Element.firstAtom(name: String): Element? = childElements().firstOrNull { it.isAtom(name) }

    private fun text(el: Element, name: String): String? =
        el.firstAtom(name)?.textContent?.replace(WHITESPACE, " ")?.trim()?.ifEmpty { null }

    private fun dc(el: Element, name: String): String? =
        el.childElements().firstOrNull { it.localName == name && it.namespaceURI in DC }
            ?.textContent?.replace(WHITESPACE, " ")?.trim()?.ifEmpty { null }

    /** Plain text of an Atom text construct (type text, html or xhtml), keeping paragraphs. */
    private fun textContent(el: Element?): String? {
        el ?: return null
        val text = when (el.getAttribute("type").lowercase()) {
            "xhtml" -> blockText(el)
            "html", "text/html" -> htmlText(el.textContent)
            else -> {
                val raw = el.textContent
                // Some catalogues put HTML into plain text elements.
                if (HTML_TAG.containsMatchIn(raw)) htmlText(raw) else raw.lines().joinToString("\n") { it.replace(WHITESPACE, " ").trim() }
            }
        }
        return text.replace(BLANK_LINES, "\n\n").trim().ifEmpty { null }
    }

    private fun htmlText(html: String): String = blockText(W3CDom().fromJsoup(Jsoup.parseBodyFragment(html)).documentElement)

    /** Text of an (X)HTML tree: blocks become paragraphs, `<br>` a line break, other whitespace one space. */
    private fun blockText(root: Node): String {
        val sb = StringBuilder()
        fun walk(n: Node) {
            when (n.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(n.nodeValue.replace(WHITESPACE, " "))
                Node.ELEMENT_NODE -> {
                    val name = (n.localName ?: n.nodeName).lowercase()
                    if (name == "br") sb.append('\n')
                    val block = name in BLOCKS
                    if (block) sb.append("\n\n")
                    var c = n.firstChild
                    while (c != null) {
                        walk(c)
                        c = c.nextSibling
                    }
                    if (block) sb.append("\n\n")
                }
            }
        }
        walk(root)
        return sb.toString().lines().joinToString("\n") { it.trim() }.replace(BLANK_LINES, "\n\n").trim()
    }

    private val WHITESPACE = Regex("\\s+")
    private val BLANK_LINES = Regex("\n{3,}")
    private val HTML_TAG = Regex("<(p|br|div|i|b|em|strong|span|a)[\\s/>]", RegexOption.IGNORE_CASE)

    // ---- URLs ----------------------------------------------------------------------------------

    /** [href] made absolute against [base]; data: URIs and unparseable links are kept as they are. */
    internal fun resolve(base: String, href: String): String {
        val h = href.trim()
        if (h.startsWith("data:", ignoreCase = true)) return h
        return runCatching { URI(base).resolve(h.replace(" ", "%20")).toString() }.getOrDefault(h)
    }

    /** A search template made absolute; its `{…}` placeholders must survive, so they are masked. */
    private fun resolveTemplate(base: String, template: String): String {
        val masks = mutableListOf<String>()
        val masked = PLACEHOLDER.replace(template.trim()) { m ->
            masks += m.value
            "__sylph${masks.size - 1}__"
        }
        var out = resolve(base, masked)
        masks.forEachIndexed { i, value -> out = out.replace("__sylph${i}__", value) }
        return out
    }

    internal val PLACEHOLDER = Regex("\\{[^}]+\\}")
}

/** Fills OpenSearch URL templates such as `https://example.org/search?q={searchTerms}&page={startPage?}`. */
object OpenSearch {
    fun fill(template: String, query: String): String {
        val terms = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        return OpdsParser.PLACEHOLDER.replace(template) { m ->
            val raw = m.value.removeSurrounding("{", "}")
            val optional = raw.endsWith("?")
            when (raw.removeSuffix("?").substringAfter(':')) {
                "searchTerms" -> terms
                "startPage", "startIndex" -> if (optional) "" else "1"
                "inputEncoding", "outputEncoding" -> "UTF-8"
                "language" -> if (optional) "" else "*"
                else -> ""
            }
        }
    }
}
