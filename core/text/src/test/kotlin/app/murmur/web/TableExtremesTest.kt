package app.murmur.web

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class TableExtremesTest {
    private fun extremes(header: String, vararg rows: String, foot: String? = null): List<String> {
        fun tr(row: String, tag: String) = row.split("|").joinToString("", "<tr>", "</tr>") { "<$tag>${it.trim()}</$tag>" }
        val html = "<table><thead>${tr(header, "th")}</thead><tbody>${rows.joinToString("") { tr(it, "td") }}</tbody>" +
            foot?.let { "<tfoot>${tr(it, "td")}</tfoot>" }.orEmpty() + "</table>"
        return TableReader.extremes(Jsoup.parse(html).selectFirst("table")!!)
    }

    @Test fun comparesNumbersByValueNotText() {
        assertEquals(
            listOf("Highest Price: $1,249.50, Lotos. Lowest Price: $98, Finch."),
            extremes("Model | Price", "Lotos | $1,249.50", "Heron | $320", "Finch | $98"),
        )
    }

    @Test fun negativeValuesAreLowest() {
        assertEquals(
            listOf("Highest Change: +4%, A. Lowest Change: −12%, C."),
            extremes("Fund | Change", "A | +4%", "B | -3%", "C | −12%"),
        )
    }

    @Test fun totalsDontCount() {
        val expected = listOf("Highest Sales: 30, West. Lowest Sales: 10, East.")
        assertEquals(expected, extremes("Region | Sales", "East | 10", "North | 20", "West | 30", "Total | 60"))
        assertEquals(expected, extremes("Region | Sales", "East | 10", "North | 20", "West | 30", foot = "All | 60"))
    }

    @Test fun yearsRanksAndPlacesAreNotAmounts() {
        assertEquals(
            listOf("Highest Wins: 9, Bears. Lowest Wins: 4, Rams."),
            extremes("Rank | Team | Founded | Wins", "1 | Bears | 1920 | 9", "2 | Lions | 1930 | 7", "3 | Rams | 1936 | 4"),
        )
        assertEquals(emptyList<String>(), extremes("Team | Finish", "Bears | 4th", "Lions | 5th", "Rams | 6th"))
    }

    @Test fun chartPositionsAreNotAmountsButPeakHeightsAre() {
        for (heading in listOf("Peak", "Chart position", "US peak")) {
            assertEquals(heading, emptyList<String>(), extremes("Title | $heading", "First | 1", "Second | 44", "Third | 3"))
        }
        assertEquals(
            listOf("Highest Peak: 14,505 ft, Whitney. Lowest Peak: 6,288 ft, Washington."),
            extremes("Mountain | Peak", "Whitney | 14,505 ft", "Washington | 6,288 ft", "Rainier | 14,410 ft"),
        )
    }

    @Test fun rowsCanBeNamedByYear() {
        assertEquals(
            listOf("Highest Visitors: 900, 2025. Lowest Visitors: 300, 2023."),
            extremes("Year | Visitors", "2023 | 300", "2024 | 500", "2025 | 900"),
        )
    }

    @Test fun missingValuesAreSkippedAndTiesNamed() {
        assertEquals(
            listOf("Highest Score: 8, B and D. Lowest Score: 5, A."),
            extremes("Name | Score", "A | 5", "B | 8", "C | N/A", "D | 8", "E | —"),
        )
    }

    @Test fun doubtfulColumnsAreLeftOut() {
        // Different units, ranges, footnote marks, words, and European thousands.
        for (cells in listOf(
            listOf("900 KB", "2 MB", "5 KB"), listOf("5–10", "7", "9"), listOf("12[1]", "14", "15"),
            listOf("5", "about 7", "9"), listOf("999", "1.234", "850"), listOf("4", "4", "4"), listOf("5 pm", "6 pm", "7 pm"),
        )) {
            val rows = cells.mapIndexed { i, c -> "Row ${'A' + i} | $c" }.toTypedArray()
            assertEquals("$cells", emptyList<String>(), extremes("Name | Value", *rows))
        }
    }

    @Test fun rowsThatCantBeToldApartAreLeftOut() {
        assertEquals(emptyList<String>(), extremes("Region | Sales", "East | 10", "East | 20", "West | 30"))
    }

    @Test fun modelTextSaysHowManyRowsFit() {
        val table = Jsoup.parse(
            "<table><tr><th>Name</th><th>Value</th></tr>" + (1..200).joinToString("") { "<tr><td>Row $it</td><td>$it</td></tr>" } + "</table>",
        ).selectFirst("table")!!
        val short = TableReader.toModelText(table, maxChars = 500)
        assertEquals(200, short.rows)
        assertEquals(short.text.lines().count { it.startsWith("Row ") }, short.rowsShown)
        val whole = TableReader.toModelText(table, maxChars = 100_000)
        assertEquals(200, whole.rowsShown)
    }
}
