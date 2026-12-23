package app.murmur.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PageColumnsTest {
    /** Text whose letters are half as wide as [size], starting at [x] on the line at [y]. */
    private fun line(text: String, x: Float, y: Float, size: Float = 10f) =
        text.mapIndexed { i, c -> Glyph(c.toString(), x + i * size / 2, x + (i + 1) * size / 2, y, size) }

    private fun lines(name: String, count: Int) =
        (0 until count).map { "${if (it % 5 == 0) "The" else "and"} $name line ${10 + it} of the river" }

    /** Lines of running text that fill a column, most starting in lowercase. */
    private fun column(name: String, x: Float, y: Float, count: Int) =
        lines(name, count).flatMapIndexed { i, text -> line(text, x, y + i * 12) }

    /** What is read: each region's lines from the top, left to right. */
    private fun read(glyphs: List<Glyph>): List<String> = PageColumns.regions(glyphs).flatMap { r ->
        glyphs.filter { r.contains((it.left + it.right) / 2, it.baseline) }
            .groupBy { it.baseline }.toSortedMap().values.map { row -> row.sortedBy { it.left }.joinToString("") { it.text } }
    }

    private val wide = "A caption that runs across both of the columns on this page to show where it goes"

    @Test fun columnsAreReadOneAfterAnother() {
        val page = column("left", 50f, 100f, 20) + column("right", 280f, 100f, 20)
        assertEquals(lines("left", 20) + lines("right", 20), read(page))
    }

    @Test fun aCaptionAcrossTheColumnsSplitsThem() {
        val page = column("one", 50f, 100f, 10) + column("two", 280f, 100f, 10) + line(wide, 50f, 240f) +
            column("three", 50f, 270f, 10) + column("four", 280f, 270f, 10)
        assertEquals(lines("one", 10) + lines("two", 10) + wide + lines("three", 10) + lines("four", 10), read(page))
    }

    @Test fun aRunningHeaderIsReadAsOneLine() {
        val page = line("River Notes", 50f, 60f) + line("Page 3", 440f, 60f) +
            column("left", 50f, 100f, 12) + column("right", 280f, 100f, 12)
        assertEquals(listOf("River NotesPage 3") + lines("left", 12) + lines("right", 12), read(page))
    }

    @Test fun threeColumnsUnderAShortTitleAreReadInOrderOnce() {
        val page = line("Valley News", 235f, 60f, size = 20f) +
            column("a", 20f, 100f, 15) + column("b", 220f, 100f, 15) + column("c", 420f, 100f, 15)
        assertEquals(listOf("Valley News") + lines("a", 15) + lines("b", 15) + lines("c", 15), read(page))
    }

    @Test fun ordinaryPagesAndTablesStayWhole() {
        val prose = (0 until 20).flatMap { line("and $wide", 50f, 100f + it * 12) }
        val cells = (0 until 20).flatMap { line("Model $it", 50f, 100f + it * 12) + line("$${it * 7}", 300f, 100f + it * 12) }
        val phrases = (0 until 20).flatMap {
            line("Session $it on rivers and rain", 50f, 100f + it * 12) + line("Room $it with the speaker", 300f, 100f + it * 12)
        }
        for (page in listOf(prose, cells, phrases, emptyList())) assertEquals(1, PageColumns.regions(page).size)
    }

    @Test fun tablesWithWrappedCellsStayWhole() {
        // Rows of a two-line cell beside a four-line one.
        val page = (0 until 6).flatMap { column("term", 50f, 100f + it * 60, 2) + column("meaning", 280f, 100f + it * 60, 4) }
        assertEquals(1, PageColumns.regions(page).size)
    }
}
