package app.murmur.web

import app.murmur.text.Chapter
import app.murmur.text.HtmlParagraphs
import org.jsoup.nodes.Element

/**
 * Shapes cleaned article HTML into chapters for listening: applies the table, code and caption
 * settings, splits at section headings, and filters page furniture out of the paragraphs.
 */
internal object ArticleShaper {

    /** Marks a paragraph that came from a section heading; never appears in real text. */
    private const val HEADING_MARK = ''
    /** Marks paragraphs Murmur wrote itself (table rows, captions, notices) so clutter rules leave them alone. */
    private const val GENERATED_MARK = ''
    private val IMAGE_FILE = Regex("""\.(jpe?g|png|gif|webp|svg|avif)$""", RegexOption.IGNORE_CASE)
    private val GENERIC_ALT = setOf("image", "photo", "picture", "img", "graphic", "illustration", "thumbnail", "logo", "icon")

    /** @param tables describes tables in [TableMode.SUMMARIZE]; [TableMode.READ] always uses [TableReader]. */
    fun applyOptions(root: Element, options: ExtractOptions, tables: TableSummarizer = TableReader) {
        // Which figures hold a table or code, before those are replaced, so captions say so.
        root.select("figure").forEach { fig ->
            val kind = when {
                fig.selectFirst("table") != null -> "table"
                fig.selectFirst("pre, code") != null -> "code"
                else -> return@forEach
            }
            fig.select("figcaption").attr(FIGURE_KIND, kind)
        }
        applyCode(root, options.code)
        applyTables(root, options.tables, tables)
        applyCaptions(root, options.readCaptions)
    }

    /**
     * Splits [root] into chapters. The first chapter starts with [lead] (title, intro lines);
     * each section heading starts a new chapter whose first paragraph is the heading itself.
     */
    fun chapters(root: Element, options: ExtractOptions, title: String, lead: List<String>): List<Chapter> {
        if (options.headingsAsChapters) markHeadings(root)
        val all = clean(HtmlParagraphs.extract(root))
        // The page's heading usually repeats the title, sometimes worded a little differently or
        // after a kicker or date line.
        val repeat = all.take(TITLE_SEARCH).indexOfFirst { sameTitle(it.trimStart(HEADING_MARK), title) }
        val paragraphs = if (repeat >= 0) all.filterIndexed { i, _ -> i != repeat } else all
        return build(paragraphs, lead)
    }

    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

    /** True when [paragraph] is [title] again: the same words, or nearly (one inside the other). */
    internal fun sameTitle(paragraph: String, title: String): Boolean {
        if (paragraph.length > 250) return false
        val a = paragraph.lowercase().replace(NOT_WORD, " ").trim()
        val b = title.lowercase().replace(NOT_WORD, " ").trim()
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val (short, long) = if (a.length < b.length) a to b else b to a
        return short.length >= long.length * 0.6 && short.length >= 12 && long.contains(short)
    }

    /** Groups already-extracted paragraphs, where heading paragraphs carry [HEADING_MARK]. */
    private fun build(paragraphs: List<String>, lead: List<String>): List<Chapter> {
        val out = ArrayList<Chapter>()
        var currentTitle: String? = null
        var current = ArrayList(lead)
        fun close() {
            val hasBody = if (currentTitle == null) current.isNotEmpty() else current.size > 1
            if (hasBody) out += Chapter(currentTitle, current)
        }
        for (p in paragraphs) {
            if (p.firstOrNull() == HEADING_MARK) {
                close()
                val heading = p.drop(1).trim()
                currentTitle = heading
                current = arrayListOf(heading)
            } else {
                current += p
            }
        }
        close()
        return out
    }

    /** Builds a chapter list from sections that are already separate (Wikipedia, comment threads). */
    fun section(root: Element, title: String?): Chapter? {
        val paragraphs = clean(HtmlParagraphs.extract(root))
        if (paragraphs.isEmpty()) return null
        val body = if (title != null && paragraphs.first().equals(title, ignoreCase = true)) paragraphs else listOfNotNull(title) + paragraphs
        return Chapter(title, body)
    }

    /** Removes the generated mark from paragraphs, for sources that skip the web clutter rules. */
    fun unmark(raw: List<String>): List<String> =
        raw.map { p -> if (p.firstOrNull() == GENERATED_MARK) p.drop(1).trim() else p }.filter { it.isNotEmpty() }

    /** Drops clutter and pronunciation notes; keeps heading marks, removes generated marks. */
    fun clean(raw: List<String>): List<String> = raw.mapNotNull { p ->
        when (p.firstOrNull()) {
            HEADING_MARK -> p
            GENERATED_MARK -> p.drop(1).trim().takeIf { it.isNotEmpty() }
            else -> BoilerplateStripper.cleanParagraph(p).takeIf { it.isNotBlank() && !BoilerplateStripper.isClutter(it) }
        }
    }

    /** Replaces [target] with one generated paragraph per entry of [lines]. */
    internal fun replaceWithParagraphs(target: Element, lines: List<String>) {
        lines.forEach { target.before(Element("p").text("$GENERATED_MARK$it")) }
        target.remove()
    }

    private fun markHeadings(root: Element) {
        // The level used for sections: one stray h2 (a subtitle, "Share") doesn't hide h3 sections.
        val h2 = root.select("h2").size
        val h3 = root.select("h3").size
        val level = when {
            h2 >= 2 || (h2 == 1 && h3 < 2) -> "h2"
            h3 >= 1 -> "h3"
            else -> return
        }
        root.select(level).forEach { h ->
            val text = h.text().trim()
            if (text.isEmpty()) h.remove() else h.replaceWith(Element("p").text("$HEADING_MARK$text"))
        }
    }

    fun applyCode(root: Element, mode: CodeMode) {
        // Line numbers beside code (in their own table cell or spans) aren't part of it.
        root.select(LINE_NUMBERS).remove()
        val pres = root.select("pre")
        // Preformatted text that isn't code (a poem, a plain-text email) is read as text, by paragraph.
        pres.filter { isProse(it) }.forEach { pre ->
            val paragraphs = pre.wholeText().split(Regex("""\n\s*\n""")).map { it.replace(Regex("""\s+"""), " ").trim() }.filter { it.isNotEmpty() }
            replaceWithParagraphs(pre, paragraphs)
        }
        // <code> outside <pre> is a block only when it's all its parent holds; otherwise it's a
        // word or two inside a sentence, even when the page's HTML wraps it onto two lines.
        val blocks = root.select("pre") + root.select("code").filter { it.closest("pre") == null && isCodeBlock(it) }
        blocks.forEach { block ->
            if (block.parent() == null) return@forEach
            val target = wrapperOf(block, root)
            when (mode) {
                CodeMode.SKIP -> target.remove()
                CodeMode.NOTICE -> replaceWithParagraphs(target, listOf(ExtractOptions.CODE_NOTICE))
                CodeMode.READ -> replaceWithParagraphs(target, block.wholeText().lines().map { it.trim() }.filter { it.isNotEmpty() })
            }
        }
        // Several code blocks in a row only need one notice.
        if (mode == CodeMode.NOTICE) {
            root.select("p").forEach { p ->
                val notice = "$GENERATED_MARK${ExtractOptions.CODE_NOTICE}"
                if (p.parent() != null && p.text() == notice && p.previousElementSibling()?.text() == notice) p.remove()
            }
        }
    }

    private fun isCodeBlock(code: Element): Boolean {
        val parent = code.parent() ?: return false
        return code.wholeText().contains('\n') && parent.text().trim() == code.text().trim() && parent.normalName() != "a"
    }

    /** A <pre> without code markup whose text reads as sentences rather than code. */
    private fun isProse(pre: Element): Boolean {
        if (pre.selectFirst("code") != null) return false
        if (CODE_CLASS.containsMatchIn(pre.className() + " " + (pre.parent()?.className() ?: ""))) return false
        val text = pre.wholeText()
        val letters = text.count { it.isLetter() }
        if (letters < 40) return false
        val symbols = text.count { it in CODE_SYMBOLS }
        return symbols * 50 < letters
    }

    /**
     * The outermost element around [block] that holds nothing else (highlighting wrappers such as
     * div.highlight), so it's replaced whole and notices for neighboring blocks can be merged.
     */
    private fun wrapperOf(block: Element, root: Element): Element {
        var w = block
        while (true) {
            val p = w.parent() ?: break
            if (p === root || p.normalName() !in WRAPPERS || p.children().size != 1 || p.ownText().isNotBlank()) break
            w = p
        }
        return w
    }

    private const val FIGURE_KIND = "data-murmur-kind"
    private const val TITLE_SEARCH = 3
    private const val LINE_NUMBERS = "td.gutter, td.linenos, .linenodiv, .line-numbers-rows, .gutter.line-numbers, span.linenos, .lineno"
    private val CODE_CLASS = Regex("""code|highlight|lang|source|syntax|prettyprint|hljs|shiki|prism""", RegexOption.IGNORE_CASE)
    private const val CODE_SYMBOLS = "{}[]();=<>|&$\\_"
    private val WRAPPERS = setOf("div", "figure", "section")

    private fun applyTables(root: Element, mode: TableMode, summarizer: TableSummarizer) =
        TableShaping.apply(root, mode, summarizer)

    private fun applyCaptions(root: Element, read: Boolean) {
        if (!read) {
            root.select("figcaption").remove()
            root.select("[class*=caption], [class*=credit]").forEach { if (it.parent() != null && it.text().length < 400) it.remove() }
            return
        }
        root.select("figcaption").forEach { cap ->
            val text = cap.text().trim().trimEnd('.')
            val line = when (cap.attr(FIGURE_KIND)) {
                "table" -> "Table: $text."
                "code" -> "$text."
                else -> "Image: $text."
            }
            if (text.isEmpty()) cap.remove() else replaceWithParagraphs(cap, listOf(line))
        }
        root.select("img[alt]").forEach { img ->
            if (img.closest("figure")?.selectFirst("p, figcaption") != null) return@forEach
            val alt = img.attr("alt").trim()
            val meaningful = alt.split(Regex("\\s+")).size >= 3 && !IMAGE_FILE.containsMatchIn(alt) && alt.lowercase() !in GENERIC_ALT
            if (meaningful) replaceWithParagraphs(img, listOf("Image: ${alt.trimEnd('.')}."))
        }
    }
}

/** Applies the Tables setting to data tables in any HTML: web pages, pasted Markdown, HTML files, EPUBs. */
object TableShaping {
    /**
     * Skips, reads or summarizes each data table in [root] according to [mode]. Layout tables are
     * left as ordinary text. Generated paragraphs carry a mark; remove it with [ArticleShaper.unmark]
     * or [ArticleShaper.clean] after [app.murmur.text.HtmlParagraphs.extract].
     */
    fun apply(root: Element, mode: TableMode, summarizer: TableSummarizer = TableReader) {
        root.select("table").forEach { table ->
            if (table.parent() == null || TableReader.isLayout(table)) return@forEach
            // Nested inside a data table that has already been handled.
            if (table.parents().any { it.normalName() == "table" && !TableReader.isLayout(it) }) return@forEach
            when (mode) {
                TableMode.SKIP -> table.remove()
                TableMode.NOTICE -> ArticleShaper.replaceWithParagraphs(table, listOf(ExtractOptions.TABLE_NOTICE))
                TableMode.READ -> ArticleShaper.replaceWithParagraphs(table, TableReader.describe(table))
                TableMode.SUMMARIZE -> ArticleShaper.replaceWithParagraphs(table, summarizer.describe(table))
            }
        }
    }
}
