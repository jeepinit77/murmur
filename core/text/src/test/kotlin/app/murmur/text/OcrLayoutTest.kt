package app.murmur.text

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrLayoutTest {
    private val providers = listOf(
        "ChatGPT Plus / Pro", "OpenAI API", "Claude subscriptions", "Anthropic direct API",
        "Cursor", "Windsurf / Devin", "Perplexity", "Replit", "Lovable",
    )

    /** A screenshot of a two-column table: recognition returns the heading, then each column as a block. */
    private fun screenshot(): List<OcrLine> {
        val lines = ArrayList<OcrLine>()
        lines += OcrLine("4. Major providers without confirmed", 30, 30, 685, 75, 0)
        lines += OcrLine("Black Friday sales", 30, 85, 348, 122, 0)
        lines += OcrLine("Provider", 30, 175, 122, 202, 1)
        providers.forEachIndexed { i, p -> lines += OcrLine(p, 30, 241 + i * 66, 30 + p.length * 11, 270 + i * 66, 1) }
        lines += OcrLine("Public sale found", 446, 175, 637, 202, 2)
        providers.indices.forEach { i -> lines += OcrLine("None", 446, 242 + i * 66, 505, 268 + i * 66, 2) }
        return lines
    }

    @Test fun readsSideBySideLinesAsATable() {
        val paragraphs = OcrLayout.text(screenshot()).split("\n\n")
        assertEquals("4. Major providers without confirmed\nBlack Friday sales.", paragraphs[0])
        assertEquals("Table with 9 rows.", paragraphs[1])
        assertEquals("Provider: ChatGPT Plus / Pro. Public sale found: None.", paragraphs[2])
        assertEquals("Provider: Lovable. Public sale found: None.", paragraphs[10])
        assertEquals("End of table.", paragraphs[11])
        assertEquals(12, paragraphs.size)
    }

    @Test fun tableReadsThroughTheCleaner() {
        val doc = PdfTextCleaner.clean("t", listOf(OcrLayout.text(screenshot())))
        val paragraphs = doc.chapters.single().paragraphs
        assertEquals("4. Major providers without confirmed Black Friday sales.", paragraphs[0])
        assertEquals("Provider: Cursor. Public sale found: None.", paragraphs[6])
    }

    @Test fun leavesOrdinaryTextAlone() {
        val lines = listOf(
            OcrLine("The first paragraph starts here and goes on", 20, 20, 700, 50, 0),
            OcrLine("to a second line.", 20, 55, 300, 85, 0),
            OcrLine("Another paragraph.", 20, 120, 330, 150, 1),
        )
        assertEquals(
            "The first paragraph starts here and goes on\nto a second line.\n\nAnother paragraph.",
            OcrLayout.text(lines),
        )
    }

    @Test fun twoColumnsOfProseAreNotATable() {
        val lines = (0 until 5).flatMap { i ->
            listOf(
                OcrLine("This is a long line of the left column $i", 20, 20 + i * 40, 500, 50 + i * 40, 0),
                OcrLine("And this is a long line of the right one $i", 540, 20 + i * 40, 1020, 50 + i * 40, 1),
            )
        }
        val text = OcrLayout.text(lines)
        assertEquals(false, text.contains("Table"))
        assertEquals(true, text.startsWith("This is a long line of the left column 0\nThis is a long line of the left column 1"))
    }

    @Test fun wrappedCellJoinsItsRow() {
        val lines = listOf(
            OcrLine("Name", 20, 20, 100, 50, 0), OcrLine("Note", 400, 20, 480, 50, 1),
            OcrLine("Alpha", 20, 70, 110, 100, 0), OcrLine("First line of a note", 400, 70, 700, 100, 1),
            OcrLine("that wraps", 400, 105, 560, 135, 1),
            OcrLine("Beta", 20, 160, 100, 190, 0), OcrLine("Short", 400, 160, 490, 190, 1),
        )
        val paragraphs = OcrLayout.text(lines).split("\n\n")
        assertEquals("Name: Alpha. Note: First line of a note that wraps.", paragraphs[1])
        assertEquals("Name: Beta. Note: Short.", paragraphs[2])
    }
}
