package app.murmur.text

import app.murmur.web.CodeMode
import app.murmur.web.TableMode
import app.murmur.web.TableReader
import app.murmur.web.TableShaping
import app.murmur.web.TableSummarizer
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.zip.ZipFile

/** Minimal EPUB 2/3 reader: container.xml → OPF → spine order → paragraphs per chapter. */
object EpubParser {
    /** One chapter or file of the book, expanded. */
    const val MAX_ENTRY_BYTES = 32L * 1024 * 1024
    /** Everything read from the book, expanded. */
    const val MAX_BOOK_BYTES = 256L * 1024 * 1024
    const val TOO_LARGE = "This book is too large to read"

    private fun readLimited(input: java.io.InputStream, limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            size += n
            if (size > limit) throw java.io.IOException(TOO_LARGE)
            out.write(buf, 0, n)
        }
    }

    /** @param tables how data tables in the book are read; see [TableShaping]. */
    fun parse(
        file: File,
        tables: TableMode = TableMode.READ,
        summarizer: TableSummarizer = TableReader,
        code: CodeMode = CodeMode.READ,
    ): Document = ZipFile(file).use { zip ->
        // Entry sizes in a zip can be false, so limits are counted while reading: a book is
        // compressed, and a small file could otherwise expand to fill memory.
        var total = 0L
        fun read(path: String): String? = zip.getEntry(path)?.let { e ->
            val bytes = zip.getInputStream(e).use { readLimited(it, minOf(MAX_ENTRY_BYTES, MAX_BOOK_BYTES - total)) }
            total += bytes.size
            decode(bytes)
        }

        val container = read("META-INF/container.xml") ?: error("Not an EPUB: missing container.xml")
        val opfPath = Jsoup.parse(container, "", Parser.xmlParser())
            .select("rootfile").firstOrNull()?.attr("full-path")
            ?.takeIf { it.isNotBlank() } ?: error("EPUB has no rootfile")
        val opfDir = opfPath.substringBeforeLast('/', "")
        val opf = Jsoup.parse(read(opfPath) ?: error("Missing $opfPath"), "", Parser.xmlParser())

        val title = opf.selectAny("dc|title", "title").firstOrNull()?.text()?.trim().orEmpty()
        val author = opf.selectAny("dc|creator", "creator").firstOrNull()?.text()?.trim()
        val language = opf.selectAny("dc|language", "language").firstOrNull()?.text()?.trim()
            ?.substringBefore('-')?.lowercase()?.takeIf { it.length in 2..3 }
        // Chapters a store encrypted (DRM) would only be read as noise.
        val encrypted = encryptedPaths(read("META-INF/encryption.xml"))

        val manifest = opf.selectAny("manifest > item", "opf|manifest > opf|item")
            .associate { it.attr("id") to it }
        // linear="no" is on the spine's itemref: covers, footnotes and other supplementary pages.
        val spine = opf.selectAny("spine > itemref", "opf|spine > opf|itemref")
            .filter { it.attr("linear") != "no" }
            .map { it.attr("idref") }

        val chapters = spine.mapNotNull { idref ->
            val item = manifest[idref] ?: return@mapNotNull null
            val type = item.attr("media-type")
            if (type.isNotEmpty() && "html" !in type) return@mapNotNull null
            val href = resolve(opfDir, item.attr("href"))
            if (href in encrypted) return@mapNotNull null
            val html = read(href) ?: return@mapNotNull null
            val body = Jsoup.parse(html).body()
            removeNotes(body)
            val heading = HtmlParagraphs.firstHeading(body)
            val paragraphs = HtmlText.paragraphs(body, tables, summarizer, code)
            if (paragraphs.isEmpty()) null else Chapter(heading, paragraphs)
        }
        Document(
            title = title.ifBlank { file.nameWithoutExtension },
            author = author?.takeIf { it.isNotBlank() },
            chapters = chapters,
            language = language,
        )
    }

    /** Text in the declared encoding (`<?xml ... encoding="..."?>`), UTF-8 otherwise. */
    private fun decode(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
        val declared = XML_ENCODING.find(head)?.groupValues?.get(1)
        val charset = declared?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, charset)
    }

    /** Files listed in META-INF/encryption.xml, except fonts that are only obfuscated. */
    private fun encryptedPaths(xml: String?): Set<String> {
        if (xml == null) return emptySet()
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        return doc.getElementsByTag("EncryptedData").ifEmpty { doc.getElementsByTag("enc:EncryptedData") }.mapNotNull { data ->
            val algorithm = data.getElementsByTag("EncryptionMethod").ifEmpty { data.getElementsByTag("enc:EncryptionMethod") }
                .firstOrNull()?.attr("Algorithm").orEmpty()
            if (algorithm in FONT_OBFUSCATION) return@mapNotNull null
            data.getElementsByTag("CipherReference").ifEmpty { data.getElementsByTag("enc:CipherReference") }
                .firstOrNull()?.attr("URI")?.takeIf { it.isNotBlank() }?.let { resolve("", it) }
        }.toSet()
    }

    /** Footnotes, endnotes and the links to them, which would otherwise be read mid-chapter. */
    private fun removeNotes(body: Element) {
        body.getAllElements().filter { e ->
            val type = (e.attr("epub:type") + " " + e.attr("role")).lowercase()
            NOTE_TYPES.any { it in type }
        }.forEach { if (it.parent() != null) it.remove() }
    }

    private val XML_ENCODING = Regex("""<\?xml[^>]*encoding=["']([\w.:-]+)["']""")
    private val NOTE_TYPES = listOf("footnote", "endnote", "rearnote", "noteref", "doc-footnote", "doc-endnote", "doc-noteref")
    private val FONT_OBFUSCATION = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

    internal fun resolve(baseDir: String, href: String): String {
        // Percent-decoding only: a "+" in a file name is a plus sign, not a space.
        val clean = URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8")
        val parts = ArrayList<String>()
        if (baseDir.isNotEmpty()) parts += baseDir.split('/')
        for (p in clean.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += p
            }
        }
        return parts.joinToString("/")
    }

    private fun Element.selectAny(vararg queries: String): List<Element> {
        for (q in queries) {
            val r = runCatching { select(q) }.getOrNull()
            if (!r.isNullOrEmpty()) return r
        }
        return emptyList()
    }
}
