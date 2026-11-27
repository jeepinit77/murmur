package app.murmur.text

import app.murmur.web.ExtractOptions
import app.murmur.web.TableMode
import app.murmur.web.TableReader
import app.murmur.web.TableSummarizer
import org.jsoup.nodes.Element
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

    private class Table(val rows: List<List<String>>, val lines: List<OcrLine>) {
        val top get() = lines.minOf { it.top }
    }

    /**
     * The text in reading order, blocks separated by a blank line, with each table replaced by
     * the paragraphs [mode] and [summarizer] give it. A table that holds most of the text, as in a
     * screenshot of a table, is read even when tables are skipped or only announced, since
     * nothing else would be left to read.
     */
    fun text(lines: List<OcrLine>, mode: TableMode = TableMode.READ, summarizer: TableSummarizer = TableReader): String {
        val tables = tables(rows(lines.filter { it.text.isNotBlank() }))
        val tableChars = tables.sumOf { t -> t.lines.sumOf { it.text.length } }
        val minor = tableChars * 2 < lines.sumOf { it.text.length }
        val tableOf = IdentityHashMap<OcrLine, Table>()
        tables.forEach { t -> t.lines.forEach { tableOf[it] = t } }

        val parts = ArrayList<String>()
        val done = HashSet<Table>()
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
        }
        for ((_, blockLines) in lines.groupBy { it.block }) {
            val before = StringBuilder()
            val after = StringBuilder()
            var table: Table? = null
            for (line in blockLines) {
                val t = tableOf[line]
                if (t != null) {
                    if (table == null) table = t
                    continue
                }
                val text = line.text.trim()
                if (text.isEmpty()) continue
                val into = if (table != null && line.top >= table.top) after else before
                if (into.isNotEmpty()) into.append('\n')
                into.append(text)
            }
            if (before.isNotEmpty()) parts += before.toString()
            table?.let(::addTable)
            if (after.isNotEmpty()) parts += after.toString()
        }
        return parts.joinToString("\n\n")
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
            if (cells.size >= MIN_TABLE_ROWS) {
                tables += Table(cells, used)
                i = j
            } else {
                i++
            }
        }
        return tables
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
