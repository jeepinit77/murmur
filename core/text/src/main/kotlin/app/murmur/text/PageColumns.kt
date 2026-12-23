package app.murmur.text

/** One letter (or a few) on a page: its left and right edges, the line it stands on, and its size. */
data class Glyph(val text: String, val left: Float, val right: Float, val baseline: Float, val size: Float)

/** A part of a page to read on its own. Edges can be infinite, so nothing on the page is lost. */
data class PageRegion(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, baseline: Float) = x >= left && x < right && baseline >= top && baseline < bottom
}

/**
 * Finds columns of ordinary text on a PDF page, such as in an academic paper or a newsletter, from
 * where the letters are. Titles, wide figures and captions that cross the columns split the page
 * into bands; in each band the columns are read one after another. Tables have side-by-side text
 * too, but in short cells rather than lines that run on, so they stay whole.
 */
object PageColumns {
    /** A gap this wide, in letter sizes, separates columns (or a justified line's words, harmlessly). */
    private const val GAP = 0.75f
    /** The narrowest column, as a share of the text's width. */
    private const val MIN_WIDTH = 0.18f
    /** Lines of prose each side needs in one band before the page counts as having columns. */
    private const val MIN_LINES = 4
    private const val MIN_LINE_CHARS = 15
    private const val MIN_TABLE_ROWS = 3
    private const val STEP = 2f
    /** Most columns side by side: two splits, each side split again. */
    private const val MAX_DEPTH = 2

    /** Letters with no wide gap between them. */
    private class Run(val left: Float, val right: Float, val baseline: Float, val size: Float, val chars: Int, val startsLower: Boolean)

    private val WHOLE_PAGE = PageRegion(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)

    /** The page's regions in reading order; just one, the whole page, when it has no columns. */
    fun regions(glyphs: List<Glyph>): List<PageRegion> {
        val rows = rows(glyphs.filter { it.text.isNotBlank() && it.size > 0 })
        if (rows.size < MIN_LINES) return listOf(WHOLE_PAGE)
        val runs = rows.flatten()
        val pageWidth = runs.maxOf { it.right } - runs.minOf { it.left }
        return split(runs, edgeRows(rows).flatten().toSet(), WHOLE_PAGE, pageWidth, 0)
    }

    private fun split(runs: List<Run>, edges: Set<Run>, area: PageRegion, pageWidth: Float, depth: Int): List<PageRegion> {
        if (depth == MAX_DEPTH || runs.isEmpty()) return listOf(area)
        val left = runs.minOf { it.left }
        val right = runs.maxOf { it.right }
        val minWidth = pageWidth * MIN_WIDTH
        // The gap between columns is where the most prose lies on both sides; its middle is used.
        val scores = generateSequence(left + minWidth) { it + STEP }.takeWhile { it <= right - minWidth }
            .map { x -> x to bands(runs, edges, x).filter { it.isColumns() }.sumOf { minOf(it.left.size, it.right.size) } }.toList()
        val best = scores.maxOfOrNull { it.second } ?: return listOf(area)
        if (best == 0) return listOf(area)
        val start = scores.indexOfFirst { it.second == best }
        val end = (start until scores.size).takeWhile { scores[it].second == best }.last()
        val x = (scores[start].first + scores[end].first) / 2

        val out = ArrayList<PageRegion>()
        var top = area.top
        for (band in bands(runs, edges, x)) {
            if (!band.isColumns() && !band.isRestOfColumns()) continue
            val bandTop = maxOf(band.top, area.top)
            val bandBottom = minOf(band.bottom, area.bottom)
            // Whatever lies above, since the last columns, is read across the page.
            if (runs.any { it.baseline >= top && it.baseline < bandTop }) out += PageRegion(area.left, top, area.right, bandTop)
            out += split(band.left, emptySet(), PageRegion(area.left, bandTop, x, bandBottom), pageWidth, depth + 1)
            out += split(band.right, emptySet(), PageRegion(x, bandTop, area.right, bandBottom), pageWidth, depth + 1)
            top = bandBottom
        }
        if (runs.any { it.baseline >= top }) out += PageRegion(area.left, top, area.right, area.bottom)
        return out
    }

    /** The text between two lines that cross the gap, on each side of it. */
    private class Band(val top: Float, val bottom: Float, val left: List<Run>, val right: List<Run>) {
        fun isColumns() = isProse(left, MIN_LINES) && isProse(right, MIN_LINES) && !isTable(left, right)

        /** The last few lines of columns found elsewhere on the page. */
        fun isRestOfColumns() = left.isNotEmpty() && right.isNotEmpty() && (isProse(left, 1) || isProse(right, 1)) && !isTable(left, right) &&
            (left + right).sumOf { it.chars } >= (left.size + right.size) * MIN_LINE_CHARS
    }

    private fun bands(runs: List<Run>, edges: Set<Run>, x: Float): List<Band> {
        val crossing = runs.filter { it in edges || it.left < x && it.right > x }.sortedBy { it.baseline }
        val beside = runs.filterNot { it in edges || it.left < x && it.right > x }
        val out = ArrayList<Band>()
        fun add(top: Float, bottom: Float) {
            val inside = beside.filter { it.baseline >= top && it.baseline < bottom }
            if (inside.isNotEmpty()) out += Band(top, bottom, inside.filter { it.right <= x }, inside.filter { it.left >= x })
        }
        var top = Float.NEGATIVE_INFINITY
        for (line in crossing) {
            // Room for raised and lowered letters, which stand a little off their line.
            add(top, line.baseline - line.size * 0.5f)
            top = maxOf(top, line.baseline + line.size * 0.35f)
        }
        add(top, Float.POSITIVE_INFINITY)
        return out
    }

    /** Lines that mostly fill their column, many of them carrying on in lowercase from the one above. */
    private fun isProse(side: List<Run>, minLines: Int): Boolean {
        val long = side.filter { it.chars >= MIN_LINE_CHARS }
        if (long.isEmpty()) return false
        // Compared with the longer lines, not the whole side, which may hold two more columns.
        val width = long.map { it.right - it.left }.sorted()[long.size * 3 / 4]
        val lines = long.filter { it.right - it.left >= width * 0.6f }
        return lines.size >= minLines && lines.sumOf { it.chars } * 2 >= side.sumOf { it.chars } &&
            lines.count { it.startsLower } * 3 >= lines.size
    }

    /**
     * Whether text side by side is a table with long cells: each row starts at the same height on
     * both sides, and shorter cells leave space below them. Paragraphs in two columns rarely line
     * up, and leave no such space.
     */
    private fun isTable(left: List<Run>, right: List<Run>): Boolean {
        val a = blockStarts(left)
        val b = blockStarts(right)
        if (minOf(a.size, b.size) < MIN_TABLE_ROWS) return false
        val size = left.maxOf { it.size }
        if (blockStarts(left, 2.1f).size + blockStarts(right, 2.1f).size < 2) return false
        return a.count { y -> b.any { kotlin.math.abs(it - y) <= size * 0.15f } } * 4 >= maxOf(a.size, b.size) * 3
    }

    /**
     * Where text starts again after more than the usual space between lines ([minGap] times as
     * much). The top doesn't count: columns share it too.
     */
    private fun blockStarts(side: List<Run>, minGap: Float = 1.2f): List<Float> {
        val lines = side.map { it.baseline }.distinct().sorted()
        if (lines.size < 2) return emptyList()
        val gaps = lines.zipWithNext { y, next -> next - y }
        val usual = gaps.sorted()[gaps.size / 2]
        return lines.drop(1).filterIndexed { i, _ -> gaps[i] > usual * minGap }
    }

    /**
     * Rows at the top and bottom that belong to the page rather than a column: up to two that stand
     * apart (running headers, footers and page numbers), and a title in large text at the top,
     * which may be too short to cross the columns below it.
     */
    private fun edgeRows(rows: List<List<Run>>): List<List<Run>> {
        fun apart(a: List<Run>, b: List<Run>) =
            kotlin.math.abs(a.first().baseline - b.first().baseline) > 1.9f * maxOf(a.maxOf { it.size }, b.maxOf { it.size })
        fun edge(ordered: List<List<Run>>) = (2 downTo 1).firstOrNull { ordered.size > it && apart(ordered[it - 1], ordered[it]) }
            ?.let { ordered.take(it) }.orEmpty()
        val usual = rows.flatten().map { it.size }.sorted().let { it[it.size / 2] }
        val title = rows.takeWhile { it.size == 1 && it[0].size >= usual * 1.3f }
        return edge(rows) + title + edge(rows.asReversed())
    }

    /** Letters on the same line, split into runs at wide gaps. */
    private fun rows(glyphs: List<Glyph>): List<List<Run>> {
        val rows = ArrayList<MutableList<Glyph>>()
        for (g in glyphs.sortedBy { it.baseline }) {
            val row = rows.lastOrNull()
            if (row != null && g.baseline - row.first().baseline <= 0.3f * g.size) row += g else rows += mutableListOf(g)
        }
        return rows.map { row ->
            val runs = ArrayList<Run>()
            val current = ArrayList<Glyph>()
            fun flush() {
                if (current.isEmpty()) return
                runs += Run(
                    current.minOf { it.left }, current.maxOf { it.right }, row.first().baseline, current.maxOf { it.size },
                    current.sumOf { it.text.length }, current.first().text.first().isLowerCase(),
                )
                current.clear()
            }
            for (g in row.sortedBy { it.left }) {
                if (current.isNotEmpty() && g.left - current.last().right > GAP * g.size) flush()
                current += g
            }
            flush()
            runs
        }
    }
}
