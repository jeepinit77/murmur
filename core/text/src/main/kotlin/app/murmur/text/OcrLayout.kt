package app.murmur.text

import app.murmur.web.ExtractOptions
import app.murmur.web.TableMode
import app.murmur.web.TableReader
import app.murmur.web.TableSummarizer
import org.jsoup.nodes.Element
import java.text.Normalizer
import java.util.IdentityHashMap

/** One line of recognized text, where it sits on the page in pixels, and which block it came in. */
data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val block: Int) {
    val height get() = bottom - top
}

/**
 * Turns text recognition results into text to read. Recognition returns blocks of lines, and a
 * table comes back one column after another. Here lines that sit side by side in at least
 * [MIN_TABLE_ROWS] rows are treated as a table and follow the Tables setting, like tables on web
 * pages: skipped, read row by row, or summarized.
 */
object OcrLayout {
    /** Rows, header included, before side-by-side lines count as a table. */
    const val MIN_TABLE_ROWS = 3
    /** Longer lines side by side are more likely two columns of ordinary text. */
    private const val MAX_CELL_CHARS = 40
    private val SENTENCE_END = Regex("""[.!?:"”’)]$""")
    private val HYPHEN_END = Regex("""\p{L}[-‐\u00AD]$""")
    /** Line endings that carry on into the next line. */
    private val RUNS_ON = Regex("""(?:[,;‐\u00AD-]|\b(?:and|or|but|the|a|an|of|to|in|with|for)\b)$""", RegexOption.IGNORE_CASE)
    /** Dot, diaeresis, ring, line and similar marks below a letter; not cedilla, ogonek or comma below, which are common. */
    private val STRAY_MARK = Regex("[\u0323\u0324\u0325\u0329-\u0333]")
    /** Letters this many times wider for their height are a different style (spaced capitals, condensed type). */
    private const val STYLE_CHANGE = 1.8
    /** Taller text by this factor is a different size (a heading, a caption). */
    private const val SIZE_CHANGE = 1.3
    /** Space beyond the usual gap, in line heights, that separates paragraphs. */
    private const val EXTRA_GAP = 0.5

    private class Table(val rows: List<List<String>>, val lines: List<OcrLine>) {
        val top get() = lines.minOf { it.top }
    }

    /**
     * The text in reading order, blocks separated by a blank line, with each table replaced by
     * the paragraphs [mode] and [summarizer] give it. A table that holds most of the text, as in a
     * screenshot of a table, is read even when tables are skipped or only announced, since
     * nothing else would be left to read.
     */
    fun text(recognized: List<OcrLine>, mode: TableMode = TableMode.READ, summarizer: TableSummarizer = TableReader): String {
        val lines = recognized.map { it.copy(text = withoutStrayMarks(it.text)) }
        val tables = tables(rows(lines.filter { it.text.isNotBlank() }))
        val tableChars = tables.sumOf { t -> t.lines.sumOf { it.text.length } }
        val minor = tableChars * 2 < lines.sumOf { it.text.length }
        val tableOf = IdentityHashMap<OcrLine, Table>()
        tables.forEach { t -> t.lines.forEach { tableOf[it] = t } }

        val blocks = lines.filter { it.text.isNotBlank() }.groupBy { it.block }
        val gap = typicalGap(blocks.values.map { b -> b.filter { it !in tableOf } })
        val parts = ArrayList<String>()
        val done = HashSet<Table>()
        var above: OcrLine? = null // the last line added, unless a table came after it
        fun addText(text: List<OcrLine>) {
            val apart = above?.let { endsAbove(it, text.first(), gap) } == true
            parts += (if (apart) "${PdfTextCleaner.PARAGRAPH_BREAK}\n" else "") + join(text, gap)
            above = text.last()
        }
        fun addTable(t: Table) {
            if (!done.add(t)) return
            val table = html(t.rows)
            val paragraphs = when {
                mode == TableMode.SKIP && minor -> return
                mode == TableMode.NOTICE && minor -> listOf(ExtractOptions.TABLE_NOTICE)
                mode == TableMode.SUMMARIZE -> summarizer.describe(table)
                else -> TableReader.describe(table)
            }
            if (paragraphs.isEmpty()) return
            // The text before a table, often its heading, ends so it isn't read into the table.
            parts.lastOrNull()?.let { last ->
                if (!SENTENCE_END.containsMatchIn(last)) parts[parts.size - 1] = "$last."
            }
            parts += paragraphs
            above = null
        }
        for ((_, blockLines) in blocks) {
            val before = ArrayList<OcrLine>()
            val after = ArrayList<OcrLine>()
            var table: Table? = null
            for (line in blockLines) {
                val t = tableOf[line]
                if (t != null) {
                    if (table == null) table = t
                    continue
                }
                if (table != null && line.top >= table.top) after += line else before += line
            }
            if (before.isNotEmpty()) addText(before)
            table?.let(::addTable)
            if (after.isNotEmpty()) addText(after)
        }
        return parts.joinToString("\n\n")
    }

    /**
     * A block's lines, one per line, with [PdfTextCleaner.PARAGRAPH_BREAK] between lines where
     * the layout shows a deliberate break: a larger gap, a change of text size, an indented first
     * line, or a line that ends although the next word would have fit. Recognition puts several
     * paragraphs, a heading and its text, or a list in one block, and only positions show where
     * one ends.
     */
    private fun join(lines: List<OcrLine>, typicalGap: Double): String {
        if (lines.size < 2) return lines.joinToString("\n") { it.text.trim() }
        val left = lines.minOf { it.left }
        val right = lines.maxOf { it.right }
        val breaks = BooleanArray(lines.size - 1) { i -> isBreak(lines[i], lines[i + 1], left, right, typicalGap) }
        // A list or a set of short notes: most lines end on purpose, but a line close to
        // the widest can't show it, so those lines end too unless they clearly run on.
        if (breaks.size >= 2 && breaks.count { it } * 2 >= breaks.size) {
            val runOn = breaks.indices.any { i -> !breaks[i] && (!startsItem(lines[i + 1]) || RUNS_ON.containsMatchIn(lines[i].text.trim())) }
            if (!runOn) breaks.fill(true)
        }
        return buildString {
            lines.forEachIndexed { i, line ->
                if (i > 0) append(if (breaks[i - 1]) "\n${PdfTextCleaner.PARAGRAPH_BREAK}\n" else "\n")
                append(line.text.trim())
            }
        }
    }

    /**
     * Whether [a], the last line of a block, ends its paragraph although it has no closing
     * punctuation: the next block's first line, [b], starts below it in larger or smaller text or
     * after a clear gap, like the text under a line of dates. Other blocks may continue a sentence.
     */
    private fun endsAbove(a: OcrLine, b: OcrLine, typicalGap: Double): Boolean {
        val text = a.text.trim()
        if (SENTENCE_END.containsMatchIn(text) || HYPHEN_END.containsMatchIn(text) || RUNS_ON.containsMatchIn(text)) return false
        if (!startsItem(b) || b.top < a.bottom || b.left >= a.right || b.right <= a.left) return false
        val h = maxOf(1, minOf(a.height, b.height)).toDouble()
        return maxOf(a.height, b.height) > h * SIZE_CHANGE || (b.top - a.bottom) / h > typicalGap + EXTRA_GAP
    }

    private fun isBreak(a: OcrLine, b: OcrLine, left: Int, right: Int, typicalGap: Double): Boolean {
        val textA = a.text.trim()
        if (HYPHEN_END.containsMatchIn(textA)) return false
        val h = maxOf(1, minOf(a.height, b.height)).toDouble()
        // A heading in larger text, or small print after it.
        if (maxOf(a.height, b.height) > h * SIZE_CHANGE) return true
        // A change of style at a similar height: widely spaced capitals under a small italic line,
        // as on a cover or title page.
        val widthA = a.charWidth() / a.height.coerceAtLeast(1)
        val widthB = b.charWidth() / b.height.coerceAtLeast(1)
        val measurable = textA.length >= 6 && b.text.trim().length >= 6
        if (measurable && maxOf(widthA, widthB) > minOf(widthA, widthB) * STYLE_CHANGE) return true
        if ((b.top - a.bottom) / h > typicalGap + EXTRA_GAP) return true
        if (!startsItem(b)) return false
        // An indented first line, under a line at the margin.
        if (b.left - left > h * 1.5 && a.left - left < h * 0.5) return true
        // The line ended early: the next line's first word would have fit after it.
        val textB = b.text.trim()
        val charWidth = (b.right - b.left).toDouble() / textB.length.coerceAtLeast(1)
        val word = textB.substringBefore(' ').length
        return a.right + (word + 1) * charWidth < right - h * 0.3
    }

    private fun OcrLine.charWidth() = (right - left).toDouble() / text.trim().length.coerceAtLeast(1)

    /**
     * Marks below letters in otherwise plain English text, such as the dot under the O that
     * recognition reads into decorative lettering ("SESSIỌN"). Lines with other accented letters
     * keep them, since there the marks are probably real (Vietnamese, Yoruba).
     */
    fun withoutStrayMarks(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        if (!STRAY_MARK.containsMatchIn(decomposed)) return text
        val rest = STRAY_MARK.replace(decomposed, "")
        if (rest.any { it.code > 0x7F && (it.isLetter() || Character.getType(it) == Character.NON_SPACING_MARK.toInt()) }) return text
        return Normalizer.normalize(rest, Normalizer.Form.NFC)
    }

    /** A line that can begin a new paragraph or item: a capital, a number, a bullet or a quote. */
    private fun startsItem(line: OcrLine): Boolean {
        val c = line.text.trim().firstOrNull() ?: return false
        return c.isUpperCase() || c.isDigit() || c in "•▪◦·-–—*\"“‘'(["
    }

    /** The usual space between lines of a block, as a share of line height. */
    private fun typicalGap(blocks: List<List<OcrLine>>): Double {
        val gaps = blocks.flatMap { b ->
            b.zipWithNext { x, y -> (y.top - x.bottom).toDouble() / maxOf(1, minOf(x.height, y.height)) }
        }.filter { it > -0.5 }.sorted()
        return if (gaps.isEmpty()) 0.3 else gaps[gaps.size / 2]
    }

    /** Lines grouped into rows by vertical overlap, each row left to right. */
    private fun rows(lines: List<OcrLine>): List<List<OcrLine>> {
        val rows = ArrayList<MutableList<OcrLine>>()
        for (line in lines.sortedBy { it.top }) {
            val row = rows.takeLast(2).lastOrNull { r -> r.any { overlapsVertically(it, line) } }
            if (row != null) row += line else rows += mutableListOf(line)
        }
        return rows.map { r -> r.sortedBy { it.left } }
    }

    private fun overlapsVertically(a: OcrLine, b: OcrLine): Boolean {
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return overlap >= 0.5 * minOf(a.height, b.height)
    }

    /** Runs of rows with two or more short lines side by side; the first row is the header. */
    private fun tables(rows: List<List<OcrLine>>): List<Table> {
        val tables = ArrayList<Table>()
        val lines = rows.flatten()
        var i = 0
        while (i < rows.size) {
            val header = rows[i]
            if (!isTableRow(header)) {
                i++
                continue
            }
            val cells = arrayListOf(header.map { it.text.trim() }.toMutableList())
            val used = ArrayList(header)
            var prev = header
            var j = i + 1
            while (j < rows.size) {
                val row = rows[j]
                if (row.size > header.size) break
                if (row.size >= 2 && isTableRow(row)) {
                    val values = MutableList(header.size) { "" }
                    row.forEach { line ->
                        val c = column(header, line)
                        values[c] = (values[c] + " " + line.text.trim()).trim()
                    }
                    cells += values
                } else if (row.size == 1 && cells.size > 1 && isWrappedCell(prev, row[0])) {
                    // A long value that wrapped onto a second line.
                    val c = column(header, row[0])
                    cells.last()[c] = (cells.last()[c] + " " + row[0].text.trim()).trim()
                } else {
                    break
                }
                used += row
                prev = row
                j++
            }
            if (cells.size >= MIN_TABLE_ROWS && !isColumnsOfProse(header, used, lines)) {
                tables += Table(cells, used)
                i = j
            } else {
                i++
            }
        }
        return tables
    }

    /**
     * Whether side-by-side lines are narrow columns of ordinary text, as in a newspaper, rather
     * than a table: every column reads as sentences wrapped from line to line. Each column is
     * judged by the whole blocks it belongs to, since only a few lines may have a neighbor (the
     * rest could be beside a photo).
     */
    private fun isColumnsOfProse(header: List<OcrLine>, used: List<OcrLine>, lines: List<OcrLine>): Boolean {
        val columns = used.groupBy { column(header, it) }
        return columns.size >= 2 && columns.values.all { cells ->
            val blocks = cells.map { it.block }.toSet()
            val left = cells.minOf { it.left }
            val right = cells.maxOf { it.right }
            isProse(lines.filter { it.block in blocks && it.left < right && it.right > left })
        }
    }

    /** Lines of several words where many carry on, in lowercase, from the line above. */
    private fun isProse(lines: List<OcrLine>): Boolean {
        if (lines.size < MIN_TABLE_ROWS) return false
        val texts = lines.map { it.text.trim() }
        val words = texts.sumOf { t -> t.split(' ').count { it.isNotEmpty() } }
        val continued = texts.count { it.first().isLowerCase() }
        return words >= texts.size * 3 && continued * 5 >= texts.size * 2
    }

    private fun isTableRow(row: List<OcrLine>) = row.size >= 2 && row.all { it.text.trim().length <= MAX_CELL_CHARS }

    /** A single line just under a row that lines up with one of its cells. */
    private fun isWrappedCell(prev: List<OcrLine>, line: OcrLine): Boolean {
        if (line.text.trim().length > MAX_CELL_CHARS) return false
        val prevBottom = prev.maxOf { it.bottom }
        val gap = line.top - prevBottom
        return gap < line.height * 0.6 && prev.any { kotlin.math.abs(it.left - line.left) < line.height }
    }

    /** The header column [line] overlaps most, or the nearest one. */
    private fun column(header: List<OcrLine>, line: OcrLine): Int {
        val best = header.indices.maxBy { c -> minOf(header[c].right, line.right) - maxOf(header[c].left, line.left) }
        val overlap = minOf(header[best].right, line.right) - maxOf(header[best].left, line.left)
        if (overlap > 0) return best
        return header.indices.minBy { c -> kotlin.math.abs((header[c].left + header[c].right) - (line.left + line.right)) }
    }

    /** The rows as an HTML table, first row as the header, so web table reading and summaries apply. */
    private fun html(rows: List<List<String>>): Element {
        val table = Element("table")
        val head = table.appendElement("thead").appendElement("tr")
        rows.first().forEach { head.appendElement("th").text(it) }
        val body = table.appendElement("tbody")
        rows.drop(1).forEach { r ->
            val tr = body.appendElement("tr")
            r.forEach { tr.appendElement("td").text(it) }
        }
        return table
    }
}
