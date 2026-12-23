package app.murmur.text

/** One letter (or a few) on a page: its left and right edges, the line it stands on, and its size. */
data class Glyph(val text: String, val left: Float, val right: Float, val baseline: Float, val size: Float)

/** A horizontal line drawn on a page, such as a table's border. */
data class Rule(val left: Float, val right: Float, val y: Float)

/** Letters on one line with no wide gap between them: a line of text, or a table's cell. */
internal class Run(val text: String, val left: Float, val right: Float, val baseline: Float, val size: Float) {
    val chars = text.count { !it.isWhitespace() }
    val startsLower = text.first().isLowerCase()
}

/** Groups a page's letters into rows, and each row into runs. */
internal object PageRows {
    /** A gap this wide, in letter sizes, separates columns (or a justified line's words, harmlessly). */
    private const val GAP = 0.75f
    /** A gap this wide, in letter sizes, is a space between words. */
    private const val SPACE = 0.15f

    fun rows(glyphs: List<Glyph>): List<List<Run>> {
        val rows = ArrayList<MutableList<Glyph>>()
        for (g in glyphs.filter { it.text.isNotBlank() && it.size > 0 }.sortedBy { it.baseline }) {
            val row = rows.lastOrNull()
            if (row != null && g.baseline - row.first().baseline <= 0.3f * g.size) row += g else rows += mutableListOf(g)
        }
        return rows.map { row ->
            val runs = ArrayList<Run>()
            val current = ArrayList<Glyph>()
            fun flush() {
                if (current.isEmpty()) return
                val text = StringBuilder()
                current.forEachIndexed { i, g ->
                    if (i > 0 && g.left - current[i - 1].right > SPACE * g.size) text.append(' ')
                    text.append(g.text.trim())
                }
                runs += Run(text.toString(), current.minOf { it.left }, current.maxOf { it.right }, row.first().baseline, current.maxOf { it.size })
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
