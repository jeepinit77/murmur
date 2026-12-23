package app.murmur.web

import org.jsoup.nodes.Element

/**
 * Turns an HTML table into sentences that make sense when heard. [TableReader] is the rule-based
 * one; the play build adds an on-device AI summary (see [PrecomputedTableSummaries]).
 */
fun interface TableSummarizer {
    /** Paragraphs to speak in place of [table]. */
    fun describe(table: Element): List<String>
}

/**
 * Rule-based [TableSummarizer]: reads every row, each value after its column heading, up to
 * [MAX_READ_ROWS] rows.
 */
object TableReader : TableSummarizer {
    /** Tables with more rows announce their length first. */
    const val MAX_ROWS = 8
    /** Rows read before the rest are skipped with a notice. */
    const val MAX_READ_ROWS = 100

    /**
     * True for tables used for page layout rather than data; their contents are ordinary text.
     * Data tables are recognized by headings, a caption or a table role, even when their cells
     * hold paragraphs, lists or code.
     */
    fun isLayout(table: Element): Boolean {
        val role = table.attr("role").lowercase()
        if (role == "presentation" || role == "none") return true
        if (table.selectFirst("table table") != null || table.select("table").size > 1) return true
        val rows = rows(table)
        if (rows.isEmpty()) return true
        if (rows.maxOf { cells(it).size } <= 1) return true
        if (rows.any { r -> cells(r).any { c -> c.text().length > 300 } }) return true
        val looksLikeData = table.selectFirst("th, thead, caption") != null || role == "table" || role == "grid"
        if (looksLikeData) return false
        return rows.any { r -> cells(r).any { c -> c.selectFirst("p, div > p, ul, ol") != null } }
    }

    override fun describe(table: Element): List<String> {
        val grid = filledGrid(table)
        if (grid.isEmpty()) return emptyList()
        val caption = table.selectFirst("caption")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val headerRows = headerRows(grid)
        val columns = grid.maxOf { it.cells.size }
        val header = headings(grid, headerRows)
        val body = grid.drop(headerRows.size).let { rows -> rows.filterNot { it.inFoot } + rows.filter { it.inFoot } }
            .map { r -> r.cells.filterNot { it.spanned }.map { it.text } to r.cells.filterNot { it.spanned }.map { it.column } }
        val out = ArrayList<String>()

        out += buildString {
            append("Table")
            // Long tables say how long they are, so listeners know what they're in for.
            if (body.size > MAX_ROWS) append(" with ${body.size} rows")
            if (caption != null) append(": ").append(caption.trimEnd('.'))
            append('.')
        }
        body.take(MAX_READ_ROWS).forEach { (row, cols) ->
            // Each value after its column heading: "Model: Lotos. Price: $249.98."
            val line = when {
                header != null -> row.mapIndexedNotNull { i, v ->
                    val h = header.getOrNull(cols[i]).orEmpty()
                    when {
                        v.isEmpty() -> null
                        h.isEmpty() || h == v -> v
                        else -> "$h: $v"
                    }
                }.joinToString(". ")
                // Two columns without headings are usually names and values: "Weight: 2 pounds."
                columns == 2 && row.size == 2 && row.all { it.isNotEmpty() } -> "${row[0].trimEnd(':')}: ${row[1]}"
                else -> row.filter { it.isNotEmpty() }.joinToString(", ")
            }
            if (line.isNotBlank()) out += line.trimEnd('.') + "."
        }
        if (body.size > MAX_READ_ROWS) out += "${body.size - MAX_READ_ROWS} more rows not read."
        out += "End of table."
        return out
    }

    /** Rows that hold at least one non-empty cell, header included. */
    fun rowCount(table: Element): Int = rows(table).count { r -> cells(r).any { it.text().isNotBlank() } }

    /**
     * The highest and lowest value of each number column, from every row of the table, one
     * paragraph per column. Empty when the table has no headings or no columns to compare.
     */
    fun extremes(table: Element): List<String> {
        val grid = filledGrid(table)
        val headerRows = headerRows(grid)
        val header = headings(grid, headerRows) ?: return emptyList()
        val body = grid.drop(headerRows.size).filterNot { it.inFoot }.map { r ->
            header.indices.map { c -> r.cells.getOrNull(c)?.takeUnless { it.spanned }?.text.orEmpty() }
        }
        return TableExtremes.describe(header, body)
    }

    /** A table as text for a language model, and how much of it fit. Rows don't count headings. */
    class ModelText(val text: String, val rowsShown: Int, val rows: Int)

    /** [toPlainText], with how many of the table's rows it holds. */
    fun toModelText(table: Element, maxChars: Int = 3000): ModelText {
        val text = toPlainText(table, maxChars)
        val total = rowCount(table)
        val left = ROWS_LEFT_OUT.find(text)?.groupValues?.get(1)?.toInt() ?: 0
        val headings = headerRows(filledGrid(table)).size
        return ModelText(text, rowsShown = (total - left - headings).coerceAtLeast(0), rows = total - headings)
    }

    /**
     * The table as plain text for a language model: the caption, then one line per row with cells
     * separated by " | ". Stops at [maxChars] and says how many rows were left out.
     */
    fun toPlainText(table: Element, maxChars: Int = 3000, maxCellChars: Int = 80): String {
        val sb = StringBuilder()
        table.selectFirst("caption")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { sb.append("Caption: ").append(it).append('\n') }
        val lines = rows(table)
            .map { r -> cells(r).map { c -> c.text().trim().let { t -> if (t.length > maxCellChars) t.take(maxCellChars - 1) + "…" else t } } }
            .filter { r -> r.any { it.isNotEmpty() } }
            .map { it.joinToString(" | ") }
        for ((i, line) in lines.withIndex()) {
            if (sb.length + line.length + 1 > maxChars) {
                sb.append("(${lines.size - i} more rows not shown)")
                break
            }
            sb.append(line).append('\n')
        }
        return sb.toString().trimEnd()
    }

    private fun filledGrid(table: Element): List<Row> = grid(table).filter { r -> r.cells.any { it.text.isNotEmpty() } }

    /** Those in <thead>, or the rows of only <th> cells at the top. */
    private fun headerRows(grid: List<Row>): List<Row> =
        grid.takeWhile { it.inHead || it.cells.all { c -> c.isHeader } }.takeIf { it.size < grid.size }.orEmpty()

    /** One heading per column, or null without any. Several rows combine: "2026, First quarter". */
    private fun headings(grid: List<Row>, headerRows: List<Row>): List<String>? =
        if (headerRows.isEmpty()) null else (0 until grid.maxOf { it.cells.size }).map { col ->
            headerRows.mapNotNull { r -> r.cells.getOrNull(col)?.text?.takeIf { it.isNotEmpty() } }.distinct().joinToString(", ")
        }

    private fun rows(table: Element): List<Element> =
        table.select("tr").filter { it.closest("table") === table }

    private fun cells(row: Element): List<Element> = row.children().filter { it.normalName() == "td" || it.normalName() == "th" }

    private class Cell(val text: String, val isHeader: Boolean, val column: Int, val spanned: Boolean)
    private class Row(val cells: List<Cell>, val inHead: Boolean, val inFoot: Boolean)

    /**
     * The table as a grid, with colspan and rowspan expanded so every value lines up with its
     * column heading. A cell copied across columns by colspan is [Cell.spanned] (read once); a
     * cell copied down by rowspan is read on each row it covers.
     */
    private fun grid(table: Element): List<Row> {
        val pending = HashMap<Int, Pair<Cell, Int>>() // column -> (cell, rows left) from rowspans above
        return rows(table).map { tr ->
            val out = ArrayList<Cell>()
            var col = 0
            fun fillFromAbove() {
                while (true) {
                    val (cell, left) = pending[col] ?: return
                    out += Cell(cell.text, cell.isHeader, col, spanned = false)
                    if (left <= 1) pending.remove(col) else pending[col] = cell to left - 1
                    col++
                }
            }
            for (td in cells(tr)) {
                fillFromAbove()
                val text = cellText(td)
                val header = td.normalName() == "th"
                val colspan = td.attr("colspan").toIntOrNull()?.coerceIn(1, MAX_SPAN) ?: 1
                val rowspan = td.attr("rowspan").toIntOrNull()?.coerceIn(1, MAX_SPAN) ?: 1
                for (k in 0 until colspan) {
                    val cell = Cell(text, header, col, spanned = k > 0)
                    out += cell
                    if (rowspan > 1) pending[col] = cell to rowspan - 1
                    col++
                }
            }
            fillFromAbove()
            val section = tr.parent()?.normalName()
            Row(out, inHead = section == "thead", inFoot = section == "tfoot")
        }
    }

    /** A cell's text, or for an icon-only cell (a check mark image, for example) its label. */
    private fun cellText(td: Element): String {
        val text = td.text().replace(PRIVATE_USE, "").trim()
        if (text.isNotEmpty()) return text
        return listOfNotNull(
            td.attr("aria-label"),
            td.selectFirst("img[alt]")?.attr("alt"),
            td.selectFirst("[aria-label]")?.attr("aria-label"),
            td.selectFirst("svg title")?.text(),
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

    private const val MAX_SPAN = 50
    /** The last line of [toPlainText] when the table didn't fit. */
    private val ROWS_LEFT_OUT = Regex("""\((\d+) more rows not shown\)$""")
    /** Marks Murmur adds to its own paragraphs (code read in a cell, for example). */
    private val PRIVATE_USE = Regex("[\\uE000-\\uE0FF]")
}

/**
 * Summaries worked out ahead of time, such as by an on-device language model, keyed by [key].
 * Tables without one are described by [fallback].
 */
class PrecomputedTableSummaries(
    private val summaries: Map<String, List<String>>,
    private val fallback: TableSummarizer = TableReader,
) : TableSummarizer {
    override fun describe(table: Element): List<String> = summaries[key(table)] ?: fallback.describe(table)

    companion object {
        private val SPACE = Regex("\\s+")

        /** Identifies a table by its text, so the same table matches across two extraction runs. */
        fun key(table: Element): String = table.text().replace(SPACE, " ").trim()
    }
}

/**
 * Describes tables with [fallback] and keeps a copy of each one, so they can be summarized
 * asynchronously and the page extracted again with [PrecomputedTableSummaries].
 */
class TableRecorder(private val fallback: TableSummarizer = TableReader) : TableSummarizer {
    private val _tables = ArrayList<Element>()
    val tables: List<Element> get() = _tables

    override fun describe(table: Element): List<String> {
        _tables += table.clone()
        return fallback.describe(table)
    }
}
