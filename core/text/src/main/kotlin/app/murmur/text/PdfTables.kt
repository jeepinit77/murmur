package app.murmur.text

import org.jsoup.nodes.Element
import kotlin.math.abs

/**
 * Finds tables on a PDF page from where the letters are: rows of short pieces of text whose left
 * and right edges line up in columns. With the Tables setting on Skip a table isn't read at all, so
 * text that only looks like one must not be taken for one. Lined-up text counts only with a column
 * of numbers after the first column, or with lines drawn around the rows. Contents pages, numbered
 * lists and authors' names side by side stay text.
 */
object PdfTables {
    /** A table found between [top] and [bottom], as HTML, so web table reading and summaries apply. */
    class Found(val top: Float, val bottom: Float, val table: Element)

    private const val MIN_ROWS = 3
    private const val MAX_COLUMNS = 15
    /** Longer text on its own in a row is a paragraph between two tables. */
    private const val MAX_LONE_CHARS = 60
    private const val MAX_AVERAGE_CELL_CHARS = 60
    /** Rows farther apart than this, in letter sizes, aren't in the same table. */
    private const val MAX_ROW_GAP = 4f
    /** Rows at either end that may turn out to be ordinary text. */
    private const val MAX_TRIM = 4
    private const val MAX_HEADER_ROWS = 3

    private val NUMBER = Regex("""[^\p{L}\d]{0,4}\d[\d.,:/%\s–−-]*[^\d]{0,8}""")
    private val YEAR = Regex("""(?:19|20)\d\d""")
    private val PAGE_NUMBER = Regex("""\d{1,4}""")
    private val LEADER = Regex("""(?:[.·…]\s*){4,}""")

    fun find(glyphs: List<Glyph>, rules: List<Rule> = emptyList()): List<Found> {
        val rows = PageRows.rows(glyphs)
        val out = ArrayList<Found>()
        var i = 0
        while (i < rows.size) {
            val end = if (rows[i].size >= 2) blockEnd(rows, i) else i
            val found = if (end - i >= MIN_ROWS) best(rows, i, end, rules) else null
            if (found != null) {
                out += found.first
                i = found.second
            } else {
                i = maxOf(end, i + 1)
            }
        }
        return out
    }

    /** The end of the rows from [start] that could be one table; the last has two or more pieces. */
    private fun blockEnd(rows: List<List<Run>>, start: Int): Int {
        var end = start + 1
        for (j in start + 1 until rows.size) {
            val row = rows[j]
            if (row[0].baseline - rows[j - 1][0].baseline > MAX_ROW_GAP * row.maxOf { it.size }) break
            if (row.size == 1 && row[0].chars > MAX_LONE_CHARS) break
            if (row.size >= 2) end = j + 1
        }
        return end
    }

    /** The table in rows [start] until [end], leaving out as few rows at the ends as possible, and the row after it. */
    private fun best(rows: List<List<Run>>, start: Int, end: Int, rules: List<Rule>): Pair<Found, Int>? {
        for (trim in 0..2 * MAX_TRIM) {
            for (top in maxOf(0, trim - MAX_TRIM)..minOf(trim, MAX_TRIM)) {
                val from = start + top
                val to = end - (trim - top)
                if (to - from < MIN_ROWS || rows[from].size < 2) continue
                build(rows, from, to, rules)?.let { return it }
            }
        }
        return null
    }

    private class Column(val left: Float, val right: Float) {
        val center get() = (left + right) / 2
        fun touches(run: Run) = run.right > left && run.left < right
        fun distance(run: Run) = maxOf(0f, left - run.right, run.left - right)
    }

    /** One row's text by column, and how many columns each piece of a heading covers. */
    private class Line(val cells: List<String>, val gap: Float, val runs: List<Run>)

    private fun build(all: List<List<Run>>, from: Int, end: Int, rules: List<Rule>): Pair<Found, Int>? {
        val rows = all.subList(from, end)
        val count = rows.filter { it.size >= 2 }.groupingBy { it.size }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key }).first().key
        val full = rows.filter { it.size == count }
        if (count > MAX_COLUMNS || full.size < MIN_ROWS || full.size * 2 < rows.count { it.size >= 2 }) return null
        val size = full.flatten().map { it.size }.sorted().let { it[it.size / 2] }
        val columns = (0 until count).map { c -> Column(full.minOf { it[c].left }, full.maxOf { it[c].right }) }
        if (columns.zipWithNext().any { (a, b) -> b.left - a.right < size * 0.3f }) return null

        // The last cell can go on below the last full row.
        var to = end
        while (to < all.size && all[to].size == 1 && all[to][0].baseline - all[to - 1][0].baseline <= size * 1.35f &&
            columns.count { it.touches(all[to][0]) } == 1 && !columns[0].touches(all[to][0])
        ) to++

        val firstFull = rows.indexOfFirst { it.size == count }
        if (firstFull >= MAX_HEADER_ROWS) return null
        val lines = all.subList(from, to).mapIndexed { i, row ->
            val cells = MutableList(count) { "" }
            for (run in row) {
                // A piece across several columns is a heading over them, or a label for the rows below.
                if (i > firstFull && columns.count { it.touches(run) } > 1 && (row.size > 1 || run.chars > MAX_LONE_CHARS)) return null
                val c = if (i > firstFull && row.size == 1 && columns[0].touches(run)) 0 else columns.indices.minBy { columns[it].distance(run) }
                cells[c] = (cells[c] + " " + run.text).trim()
            }
            Line(cells, if (i == 0) 0f else row[0].baseline - all[from + i - 1][0].baseline, row)
        }

        val numeric = columns.indices.filter { c ->
            val values = lines.drop(firstFull + 1).map { it.cells[c] }.filter { it.isNotEmpty() }
            values.size >= 2 && values.count(::isNumber) * 5 >= values.size * 3
        }
        val top = all[from][0].baseline - size
        val bottom = all[to - 1][0].baseline + size * 0.35f
        val width = columns.last().right - columns.first().left
        val drawn = rules.filter { it.y > top - size * 2 && it.y < bottom + size * 2 && minOf(it.right, columns.last().right) - maxOf(it.left, columns.first().left) >= width * 0.6f }
            .map { (it.y / 2).toInt() }.toSet().size
        // Numbers in the first column alone are a numbered list, line numbers or references.
        if (numeric.none { it > 0 } && drawn < (if (count == 2) 4 else 3)) return null

        // Lines between the rows that have only a first column: entries of a résumé, say, with dates beside them.
        val lone = lines.drop(firstFull).count { l -> l.cells[0].isNotEmpty() && l.cells.drop(1).all { it.isEmpty() } }
        if (drawn < 3 && lone * 3 > full.size) return null

        val headerEnd = headerEnd(lines, firstFull, numeric, drawn)
        val body = joinWrapped(lines.drop(headerEnd), numeric, size)
        if (body.size + (if (headerEnd > 0) 1 else 0) < MIN_ROWS) return null
        if (isContents(lines.take(headerEnd), body, numeric)) return null
        val cells = body.flatten().filter { it.isNotEmpty() }
        if (cells.sumOf { it.length } > cells.size * MAX_AVERAGE_CELL_CHARS) return null
        return Found(top, bottom, html(lines.take(headerEnd), body, columns, firstFull)) to to
    }

    private fun isNumber(text: String) = NUMBER.matches(text)

    /** How many rows at the top are headings: those before the first one with a number in a number column. */
    private fun headerEnd(lines: List<Line>, firstFull: Int, numeric: List<Int>, drawn: Int): Int {
        val columns = numeric.filter { it > 0 }
        // Without numbers to tell by, the first full row of a table with lines is its heading.
        if (columns.isEmpty()) return if (drawn > 0) firstFull + 1 else firstFull
        // "2024 | 2025" over columns of amounts.
        val first = lines[firstFull].cells
        val years = columns.all { YEAR.matches(first[it]) } &&
            columns.none { c -> lines.drop(firstFull + 1).all { YEAR.matches(it.cells[c]) || it.cells[c].isEmpty() } }
        if (years) return firstFull + 1
        val firstData = lines.indices.first { i -> i >= firstFull && (columns.any { isNumber(lines[i].cells[it]) } || i == lines.lastIndex) }
        return if (firstData - firstFull > MAX_HEADER_ROWS) firstFull + 1 else firstData
    }

    /** Joins the lines of cells whose text goes on below, so each result is one row of the table. */
    private fun joinWrapped(lines: List<Line>, numeric: List<Int>, size: Float): List<List<String>> {
        fun incomplete(line: Line) = line.cells.any { it.isEmpty() } && numeric.none { it > 0 && line.cells[it].isNotEmpty() }
        val gaps = lines.drop(1).map { it.gap }
        val lineGap = (gaps.minOrNull() ?: 0f) * 1.2f
        val close = lines.drop(1).filter { it.gap <= lineGap }
        // Rows stand farther apart than the lines inside a cell, if the closer lines aren't rows themselves.
        val spaced = close.size < gaps.size && close.count(::incomplete) * 10 >= close.size * 7
        val out = ArrayList<MutableList<String>>()
        lines.forEachIndexed { i, line ->
            val continues = i > 0 && incomplete(line) && (if (spaced) line.gap <= lineGap else line.cells[0].isEmpty() && line.gap <= size * 1.35f)
            if (!continues) {
                out += line.cells.toMutableList()
            } else {
                line.cells.forEachIndexed { c, text -> if (text.isNotEmpty()) out.last()[c] = join(out.last()[c], text) }
            }
        }
        return out
    }

    private fun join(a: String, b: String) = when {
        a.isEmpty() -> b
        a.length > 1 && a.last() in "-\u2010\u00AD" && a[a.length - 2].isLetter() && b.first().isLowerCase() -> a.dropLast(1) + b
        else -> "$a $b"
    }

    /** Titles with page numbers that only go up. */
    private fun isContents(header: List<Line>, body: List<List<String>>, numeric: List<Int>): Boolean {
        if (body.count { row -> row.any { LEADER.containsMatchIn(it) } } * 2 >= body.size) return true
        val last = body.first().lastIndex
        if (numeric.any { it in 1 until last }) return false
        val heading = header.lastOrNull()?.cells?.last().orEmpty()
        if (heading.isNotEmpty() && !heading.startsWith("page", ignoreCase = true)) return false
        val pages = body.map { it[last] }.filter { it.isNotEmpty() }
        return pages.isNotEmpty() && pages.all { PAGE_NUMBER.matches(it) } && pages.map { it.toInt() }.zipWithNext().all { (a, b) -> b >= a }
    }

    private fun html(header: List<Line>, body: List<List<String>>, columns: List<Column>, firstFull: Int): Element {
        val table = Element("table")
        if (header.isNotEmpty()) {
            val head = table.appendElement("thead")
            for (line in header.take(firstFull)) {
                val tr = head.appendElement("tr")
                // Headings over several columns: each column goes under the nearest one, except the
                // first, which often has none.
                val over = columns.mapIndexed { c, column ->
                    line.runs.minBy { r -> maxOf(0f, r.left - column.center, column.center - r.right) }.takeIf { c > 0 || column.touches(it) }
                }
                var c = 0
                while (c < columns.size) {
                    val span = (c until columns.size).takeWhile { over[it] === over[c] }.size
                    tr.appendElement("th").text(over[c]?.text.orEmpty()).attr("colspan", "$span")
                    c += span
                }
            }
            // A heading on several lines is one heading.
            val own = header.drop(firstFull)
            if (own.isNotEmpty()) {
                val tr = head.appendElement("tr")
                for (c in columns.indices) tr.appendElement("th").text(own.map { it.cells[c] }.reduce { a, b -> if (b.isEmpty()) a else join(a, b) })
            }
        }
        val rows = table.appendElement("tbody")
        for (cells in body) {
            val tr = rows.appendElement("tr")
            cells.forEach { tr.appendElement("td").text(it) }
        }
        return table
    }
}
