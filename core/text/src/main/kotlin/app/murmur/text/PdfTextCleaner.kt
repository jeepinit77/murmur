package app.murmur.text

/**
 * Turns raw per-page PDF text (hard-wrapped lines, running headers, page numbers,
 * hyphenated line breaks) into flowing paragraphs suitable for listening.
 */
object PdfTextCleaner {

    /**
     * A line holding only this always ends the paragraph (text recognition marks breaks it sees in
     * the layout). A private-use character: never in real text, and not whitespace, so trimming keeps it.
     */
    const val PARAGRAPH_BREAK = "\uE000"

    /** "12", "Page 12", "12 of 40", "- 12 -", "— 12 —". */
    private val PAGE_NUMBER = Regex("""^[-–—\s]*(page\s*)?\d{1,4}(\s*(of|/)\s*\d{1,4})?[-–—\s]*$""", RegexOption.IGNORE_CASE)
    /** Front matter is often numbered "ii", "xiv" (lowercase only, so words aren't caught). */
    private val ROMAN_PAGE_NUMBER = Regex("""^[-–—\s]*[ivxlc]{1,7}[-–—\s]*$""")
    private val SENTENCE_END = Regex("""[.!?…:"”’)]$""")
    private val CONTENTS = Regex("""(?:table of )?contents:?""", RegexOption.IGNORE_CASE)
    private val ENTRY = Regex("""(?:(chapter)\s+)?(\d{1,3})[.):]?\s+(?:[-–—]\s+)?(.+)""", RegexOption.IGNORE_CASE)
    private val LEADER = Regex("""\s*(?:[.·]\s*){3,}\d+\s*$""")
    private val CHAPTER = Regex("""c\s*h\s*a\s*p\s*t\s*e\s*r\s+(\d{1,3})(?:\s*[:.–—-]\s+(.+))?""", RegexOption.IGNORE_CASE)
    private val LIST_ITEM = Regex("""^(?:[•▪◦]|\d{1,3}[.)])\s+""")
    private val SPACE = Regex("""[\s\u00a0]+""")
    private const val SOFT_HYPHEN = '\u00AD'

    private fun isPageNumber(line: String) = PAGE_NUMBER.matches(line) || ROMAN_PAGE_NUMBER.matches(line)

    fun clean(title: String, pages: List<String>): Document {
        val raw = pages.map { page -> page.lines().map { it.replace(SPACE, " ").trim() } }
        val repeated = repeatedLines(raw)
        val body = raw.map { trimMargins(it, repeated) }.filter { it.isNotEmpty() }
        val typical = body.flatten().filter { it.length > 20 }.map { it.length }.sorted()
            .let { if (it.isEmpty()) 80 else it[it.size * 3 / 4] }
        val chapterNumbers = body.mapNotNull { CHAPTER.matchEntire(it.first())?.groupValues?.get(1)?.toInt() }.toSet()
        val titles = mutableMapOf<Int, String>()
        var inContents = false
        val chapters = mutableListOf<Chapter>()
        var heading: String? = null
        var chapterNumber: Int? = null
        val paragraphs = mutableListOf<String>()
        val current = StringBuilder()
        // The last line added to [current]: a line that ends early marks the end of a paragraph or
        // heading, however long the paragraph is.
        var lastLine = ""
        fun flush() {
            val p = current.toString().replace(SOFT_HYPHEN.toString(), "").trim()
            if (p.any { it.isLetterOrDigit() }) paragraphs += p
            current.setLength(0)
        }
        fun section(name: String) {
            flush()
            if (paragraphs.isNotEmpty()) chapters += Chapter(heading, paragraphs.toList())
            paragraphs.clear()
            heading = name
            paragraphs += name // Chapter titles alone aren't spoken by the segmenter.
        }
        for (page in body) {
            val first = page.first()
            var start = 0
            val chapter = CHAPTER.matchEntire(first)
            if (CONTENTS.matches(first)) {
                if (!inContents) section(first)
                inContents = true
                chapterNumber = null
                start = 1
            } else if (chapter != null && !(inContents && LEADER.containsMatchIn(first))) {
                inContents = false
                val number = chapter.groupValues[1].toInt()
                val label = "Chapter $number"
                val inline = chapter.groupValues[2]
                val titleLines = if (inline.isEmpty()) matchingTitleLines(page, titles[number]) else 0
                start = 1 + titleLines
                val subtitle = if (titleLines > 0) titles.getValue(number) else inline
                // A running chapter header can appear again during a sentence.
                if (number != chapterNumber) section(if (subtitle.isEmpty()) label else "$label: $subtitle")
                chapterNumber = number
            } else if (!inContents && current.isEmpty() && first.length < typical * 0.6 &&
                first.first().isUpperCase() && first.last().isLetter() &&
                page.getOrNull(1)?.firstOrNull()?.isUpperCase() == true
            ) {
                // A short, unpunctuated page heading followed by the start of a new sentence.
                paragraphs += first
                start = 1
            }

            for (i in start until page.size) {
                val line = page[i]
                if (line == PARAGRAPH_BREAK) {
                    flush()
                    continue
                }
                if (line.isEmpty()) {
                    // A gap detected inside a page can also follow an unpunctuated heading.
                    if (SENTENCE_END.containsMatchIn(current) ||
                        lastLine.length < typical * 0.7 && !current.endsInHyphen()
                    ) flush()
                    continue
                }
                if (inContents) {
                    val entry = ENTRY.matchEntire(line)
                    if (entry != null) {
                        flush()
                        val n = entry.groupValues[2].toInt()
                        val name = entry.groupValues[3].replace(LEADER, "")
                        titles[n] = name
                        val label = if (n in chapterNumbers || entry.groupValues[1].isNotEmpty()) "Chapter $n" else "$n"
                        paragraphs += "$label: $name"
                        continue
                    }
                    inContents = false
                }
                if (LIST_ITEM.containsMatchIn(line)) flush()
                if (current.endsInHyphen() && line.first().isLowerCase()) {
                    // Preserve compounds such as "AI-assisted" split after the hyphen.
                    if (!current[current.length - 2].isUpperCase()) current.setLength(current.length - 1)
                } else if (current.isNotEmpty()) {
                    current.append(' ')
                }
                current.append(line)
                lastLine = line
                if (line.length < typical * 0.7 && SENTENCE_END.containsMatchIn(line)) flush()
            }
            // A page turn alone mustn't interrupt a sentence, but a page whose last line ends early
            // (a cover, a title page, the end of a paragraph) ends what's on it.
            if (SENTENCE_END.containsMatchIn(current) || current.all { it.isDigit() } ||
                lastLine.length < typical * 0.7 && !current.endsInHyphen()
            ) flush()
        }
        flush()
        if (paragraphs.isNotEmpty() || chapters.isEmpty()) chapters += Chapter(heading, paragraphs)
        return Document(title = title, chapters = chapters)
    }

    private fun StringBuilder.endsInHyphen() = length > 1 && this[length - 2].isLetter() &&
        (last() == '-' || last() == '\u2010' || last() == SOFT_HYPHEN)

    // Remove at most one page number and one running line per end. A year above a
    // footer and words repeated in the body of a page are part of the document.
    private fun trimMargins(page: List<String>, repeated: Set<String>): List<String> {
        var first = page.indexOfFirst { it.isNotEmpty() }
        if (first < 0) return emptyList()
        var last = page.indexOfLast { it.isNotEmpty() }
        if (isPageNumber(page[first])) first++
        if (isPageNumber(page[last])) last--
        while (first <= last && page[first].isEmpty()) first++
        while (first <= last && page[last].isEmpty()) last--
        if (first <= last && page[first] in repeated) first++
        if (first <= last && page[last] in repeated) last--
        if (first > last) return emptyList()
        return page.subList(first, last + 1).dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
    }

    // An exact match lets us join wrapped headings without swallowing the first sentence.
    private fun matchingTitleLines(page: List<String>, title: String?): Int {
        if (title == null) return 0
        var text = ""
        for (i in 1 until page.size) {
            if (page[i].isEmpty()) continue
            text = if (text.isEmpty()) page[i] else "$text ${page[i]}"
            if (text.equals(title, ignoreCase = true)) return i
            if (text.length > title.length) break
        }
        return 0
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
        val needed = (pages.size + 1) / 2
        val frequent = counts.filter { it.value >= needed && it.key.length <= 80 }.keys
        return pages.flatMap { edgeLines(it) }.filter { it.replace(DIGITS, "#") in frequent }.toSet()
    }

    private fun edgeLines(page: List<String>): List<String> {
        val nonEmpty = page.filter { it.isNotEmpty() && !isPageNumber(it) }
        return listOfNotNull(nonEmpty.firstOrNull(), nonEmpty.lastOrNull())
            // Preserve complete sentences, including the labels added to scanned tables.
            .filterNot { CHAPTER.matches(it) || CONTENTS.matches(it) || SENTENCE_END.containsMatchIn(it) }
    }

    private const val MIN_PAGES_FOR_HEADERS = 4
    private val DIGITS = Regex("\\d+")
}
