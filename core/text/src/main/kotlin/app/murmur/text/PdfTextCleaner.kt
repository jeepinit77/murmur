package app.murmur.text

/**
 * Turns raw per-page PDF text (hard-wrapped lines, running headers, page numbers,
 * hyphenated line breaks) into flowing paragraphs suitable for listening.
 */
object PdfTextCleaner {

    /** "12", "Page 12", "12 of 40", "- 12 -", "— 12 —". */
    private val PAGE_NUMBER = Regex("""^[-–—\s]*(page\s*)?\d{1,4}(\s*(of|/)\s*\d{1,4})?[-–—\s]*$""", RegexOption.IGNORE_CASE)
    /** Front matter is often numbered "ii", "xiv" (lowercase only, so words aren't caught). */
    private val ROMAN_PAGE_NUMBER = Regex("""^[-–—\s]*[ivxlc]{1,7}[-–—\s]*$""")
    private val SENTENCE_END = Regex("""[.!?:"”’)]$""")
    /** The lines Murmur adds around tables found in scanned pages, which repeat on purpose. */
    private val TABLE_MARKER = Regex("""^(Table( with \d+ rows)?(:.*)?|End of table)\.$""")
    private const val SOFT_HYPHEN = '\u00AD'

    private fun isPageNumber(line: String) = PAGE_NUMBER.matches(line) || ROMAN_PAGE_NUMBER.matches(line)

    fun clean(title: String, pages: List<String>): Document {
        val pageLines = pages.map { page -> page.replace("\r", "").replace(SOFT_HYPHEN.toString(), "").lines().map { it.trim() } }
        val repeated = repeatedLines(pageLines)
        val lines = pageLines.flatMap { page ->
            // Page numbers are only taken off the top and bottom of a page; a number elsewhere
            // (a year on its own line, a table cell) is text.
            val nonEmpty = page.withIndex().filter { it.value.isNotEmpty() }
            val edges = setOfNotNull(nonEmpty.firstOrNull()?.index, nonEmpty.lastOrNull()?.index)
            page.filterIndexed { i, line -> line !in repeated && !(i in edges && isPageNumber(line)) } + ""
        }
        val typical = lines.filter { it.length > 20 }.map { it.length }.sorted()
            .let { if (it.isEmpty()) 80 else it[it.size * 3 / 4] }

        val paragraphs = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            val p = current.toString().replace(Regex("\\s+"), " ").trim()
            if (p.isNotEmpty() && p.any { it.isLetterOrDigit() }) paragraphs += p
            current.setLength(0)
        }
        for (line in lines) {
            if (line.isEmpty()) {
                // A blank line only ends a paragraph if the text so far reads as finished;
                // otherwise it is a page break in the middle of a sentence.
                if (SENTENCE_END.containsMatchIn(current.trimEnd())) flush()
                continue
            }
            if ((current.endsWith("-") || current.endsWith("\u2010")) && current.length > 1 &&
                current[current.length - 2].isLetter() && line.first().isLowerCase()
            ) {
                current.setLength(current.length - 1) // de-hyphenate "exam-\nple"
                current.append(line)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(line)
            }
            // A short line that ends a sentence is the end of a paragraph.
            if (line.length < typical * 0.7 && SENTENCE_END.containsMatchIn(line)) flush()
        }
        flush()
        return Document(title = title, chapters = listOf(Chapter(null, paragraphs)))
    }

    /**
     * Lines that appear at the top/bottom of at least half the pages (running headers/footers).
     * Needs at least 4 pages and 2 appearances: in shorter documents, every first and last line
     * would count, and the title and closing lines would be lost.
     */
    private fun repeatedLines(pages: List<List<String>>): Set<String> {
        if (pages.size < MIN_PAGES_FOR_HEADERS) return emptySet()
        val counts = HashMap<String, Int>()
        for (page in pages) {
            edgeLines(page).map { it.replace(DIGITS, "#") }.toSet().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val needed = maxOf(2, pages.size / 2)
        val frequent = counts.filter { it.value >= needed && it.key.length <= 80 && !TABLE_MARKER.matches(it.key) }.keys
        return pages.flatMap { edgeLines(it) }.filter { it.replace(DIGITS, "#") in frequent }.toSet()
    }

    private fun edgeLines(page: List<String>): List<String> {
        val nonEmpty = page.filter { it.isNotEmpty() && !isPageNumber(it) }
        return nonEmpty.take(1) + nonEmpty.takeLast(1)
    }

    private const val MIN_PAGES_FOR_HEADERS = 4
    private val DIGITS = Regex("\\d+")
}
