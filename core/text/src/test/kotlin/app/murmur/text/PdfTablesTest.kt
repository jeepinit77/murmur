package app.murmur.text

import app.murmur.web.ExtractOptions
import app.murmur.web.TableMode
import app.murmur.web.TableReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTablesTest {
    private val columns = listOf(50f, 200f, 300f, 400f, 500f)

    /** Text whose letters are 5 points wide, starting at [x] on the line at [y]. */
    private fun line(text: String, x: Float, y: Float) =
        text.mapIndexed { i, c -> Glyph(c.toString(), x + i * 5, x + (i + 1) * 5, y, 10f) }

    /** Rows of cells separated by "|", [gap] points apart. */
    private fun grid(vararg rows: String, gap: Float = 18f) = rows.flatMapIndexed { i, row ->
        row.split("|").flatMapIndexed { c, cell -> line(cell, columns[c], 100f + i * gap) }
    }

    private fun rules(count: Int) = (0 until count).map { Rule(45f, 560f, 88f + it * 18) }

    private fun read(glyphs: List<Glyph>, rules: List<Rule> = emptyList()) =
        PdfTables.find(glyphs, rules).flatMap { TableReader.describe(it.table) }.filter { ":" in it }

    private val prices = arrayOf("Model|Price|Rating", "Wren|$20|4.5", "Heron|$45|4.8", "Finch|$15|3.9")

    @Test fun columnsOfNumbersMakeATable() {
        assertEquals(
            listOf("Model: Wren. Price: $20. Rating: 4.5.", "Model: Heron. Price: $45. Rating: 4.8.", "Model: Finch. Price: $15. Rating: 3.9."),
            read(grid(*prices)),
        )
    }

    @Test fun textAroundATableIsNotPartOfIt() {
        val before = line("These are the prices of all the feeders that the shop had in stock this spring", 50f, 82f)
        val after = line("The heron costs the most, and it has the best rating of the three by some margin", 50f, 172f)
        val found = PdfTables.find(before + grid(*prices) + after).single()
        assertTrue(found.top > 82f && found.bottom > 154f && found.bottom < 172f)
    }

    @Test fun yearsAboveAmountsAreHeadings() {
        assertEquals(
            listOf("Region: East. 2024: 1,200. 2025: 1,350.", "Region: West. 2024: 900. 2025: 1,010.", "Region: North. 2024: 400. 2025: 380."),
            read(grid("Region|2024|2025", "East|1,200|1,350", "West|900|1,010", "North|400|380")),
        )
    }

    @Test fun headingsOverSeveralColumnsAreReadWithEach() {
        val over = line("Spring", 235f, 82f) + line("Summer", 435f, 82f)
        val table = grid("Gate|Adults|Children|Adults|Children", "North|110|31|250|77", "South|220|62|500|154", "West|330|93|750|231")
        assertEquals("Gate: North. Spring, Adults: 110. Spring, Children: 31. Summer, Adults: 250. Summer, Children: 77.", read(over + table).first())
    }

    @Test fun wrappedCellsAreJoined() {
        val rows = listOf("Wren" to "20", "Heron" to "45", "Finch" to "15", "Robin" to "30").flatMapIndexed { i, (name, price) ->
            val y = 130f + i * 40
            line(name, 50f, y) + line("A feeder for", 200f, y) + line(price, 400f, y) + line("small gardens", 200f, y + 12)
        }
        val head = line("Model", 50f, 100f) + line("Use", 200f, 100f) + line("Price", 400f, 100f)
        assertEquals(
            listOf("Wren" to 20, "Heron" to 45, "Finch" to 15, "Robin" to 30).map { (n, p) -> "Model: $n. Use: A feeder for small gardens. Price: $p." },
            read(head + rows),
        )
    }

    @Test fun wordsAloneNeedLinesAroundTheRows() {
        val table = grid("Feature|Basic|Pro", "Backup|No|Yes", "Voices|No|Yes", "Help|No|Yes")
        assertEquals(emptyList<String>(), read(table))
        assertEquals("Feature: Backup. Basic: No. Pro: Yes.", read(table, rules(5)).first())
    }

    @Test fun textThatLooksLikeATableStaysText() {
        val contents = grid("Rivers|3", "Rain|18", "Soil|42", "Valleys|77", "Storms|91")
        val numbered = (1..8).flatMap { line("$it.", 50f, 100f + it * 14) + line("Fill the feeder and hang it", 80f, 100f + it * 14) }
        val authors = grid("Ann Lee|Bo Park|Cy Diaz", "River Lab|Rain Lab|Soil Lab", "Ohio|Iowa|Utah")
        val resume = (0 until 5).flatMap {
            line("Company $it", 50f, 100f + it * 45) + line("201$it–201${it + 2}", 400f, 100f + it * 45) +
                line("Led the river group", 50f, 114f + it * 45)
        }
        val prose = (0 until 9).flatMap { line("and the 12 rivers rose by 3 feet in 2024 after the rain", 50f, 100f + it * 12) }
        for (page in listOf(contents, numbered, authors, resume, prose, emptyList())) assertEquals(0, PdfTables.find(page).size)
    }

    private val page = PageText(
        "Before the table. Model Wren After the table.",
        listOf(
            PageText.Piece.Text("Before the table."),
            PageText.Piece.Table(PdfTables.find(grid(*prices)).single().table),
            PageText.Piece.Text("After the table."),
        ),
    )

    private fun paragraphs(mode: TableMode, keep: Boolean = false) =
        PdfTextCleaner.clean("T", listOf(page.read(mode, TableReader, keep))).chapters.flatMap { it.paragraphs }

    @Test fun theTablesSettingDecidesWhatIsRead() {
        assertFalse(paragraphs(TableMode.SKIP).any { "Wren" in it })
        assertTrue(paragraphs(TableMode.SKIP).joinToString(" ").let { "Before the table." in it && "After the table." in it })
        assertTrue(ExtractOptions.TABLE_NOTICE in paragraphs(TableMode.NOTICE))
        assertTrue("Model: Wren. Price: $20. Rating: 4.5." in paragraphs(TableMode.READ))
        assertTrue("Model: Wren. Price: $20. Rating: 4.5." in paragraphs(TableMode.SKIP, keep = true))
    }

    @Test fun aPageThatIsMostlyATableIsNoticed() {
        val table = PageText.Piece.Table(PdfTables.find(grid(*prices)).single().table)
        val cells = table.table.text()
        assertTrue(PageText.mostlyTables(listOf(PageText("Prices $cells", listOf(PageText.Piece.Text("Prices"), table)))))
        assertFalse(PageText.mostlyTables(listOf(PageText("Prices $cells", listOf(table)), PageText("ordinary text ".repeat(20)))))
        assertFalse(PageText.mostlyTables(listOf(PageText(""))))
    }
}
