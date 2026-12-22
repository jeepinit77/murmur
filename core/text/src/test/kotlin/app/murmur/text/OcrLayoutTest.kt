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

    @Test fun summarizeUsesTheSummarizer() {
        val summarizer = app.murmur.web.TableSummarizer { t -> listOf("Table summary.", "Rows: ${t.select("tbody tr").size}.") }
        val paragraphs = OcrLayout.text(screenshot(), app.murmur.web.TableMode.SUMMARIZE, summarizer).split("\n\n")
        assertEquals(listOf("4. Major providers without confirmed\nBlack Friday sales.", "Table summary.", "Rows: 9."), paragraphs)
    }

    @Test fun skipKeepsATableThatIsMostOfTheImage() {
        val text = OcrLayout.text(screenshot(), app.murmur.web.TableMode.SKIP)
        assertEquals(true, text.contains("Provider: Cursor. Public sale found: None."))
    }

    @Test fun skipDropsASmallTableInLongerText() {
        val prose = (0 until 6).map { i ->
            OcrLine("A long line of ordinary text that keeps going on and on, number $i.", 20, 20 + i * 40, 900, 50 + i * 40, 0)
        }
        val table = listOf(
            OcrLine("A", 20, 400, 40, 430, 1), OcrLine("B", 400, 400, 420, 430, 2),
            OcrLine("1", 20, 450, 40, 480, 1), OcrLine("2", 400, 450, 420, 480, 2),
            OcrLine("3", 20, 500, 40, 530, 1), OcrLine("4", 400, 500, 420, 530, 2),
        )
        val text = OcrLayout.text(prose + table, app.murmur.web.TableMode.SKIP)
        assertEquals(false, text.contains("Table"))
        assertEquals(false, text.contains("A: 1"))
        assertEquals(true, text.contains("number 5."))
    }

    @Test fun noticeReplacesASmallTableButReadsATableThatIsMostOfTheImage() {
        val prose = (0 until 6).map { i ->
            OcrLine("A long line of ordinary text that keeps going on and on, number $i.", 20, 20 + i * 40, 900, 50 + i * 40, 0)
        }
        val table = listOf(
            OcrLine("A", 20, 400, 40, 430, 1), OcrLine("B", 400, 400, 420, 430, 2),
            OcrLine("1", 20, 450, 40, 480, 1), OcrLine("2", 400, 450, 420, 480, 2),
            OcrLine("3", 20, 500, 40, 530, 1), OcrLine("4", 400, 500, 420, 530, 2),
        )
        val text = OcrLayout.text(prose + table, app.murmur.web.TableMode.NOTICE)
        assertEquals(true, text.endsWith("A table appears here."))
        assertEquals(false, text.contains("A: 1"))
        assertEquals(true, OcrLayout.text(screenshot(), app.murmur.web.TableMode.NOTICE).contains("Provider: Cursor."))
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

    /**
     * A newspaper clipping, with the positions recognition gave a real one: a photo fills the top
     * of the right column, so only the last lines of the left column have text beside them.
     */
    private fun clipping() = listOf(
        OcrLine("Gardening", 85, 0, 568, 126, 0),
        OcrLine("Elm Street Garden Club", 171, 183, 1267, 313, 1),
        OcrLine("April 14, 1986 - October 15, 2026", 327, 320, 1091, 384, 2),
        OcrLine("The Elm Street Garden Club,", 79, 419, 646, 470, 3),
        OcrLine("the oldest in town, held its", 41, 465, 647, 518, 3),
        OcrLine("last meeting on Thursday at", 42, 513, 537, 558, 3),
        OcrLine("the public library.", 41, 561, 472, 600, 3),
        OcrLine("Members brought cuttings, old", 74, 1301, 652, 1342, 4),
        OcrLine("photos and a cake that", 40, 1342, 537, 1386, 4),
        OcrLine("lasted for far longer than", 42, 1390, 628, 1426, 4),
        OcrLine("most, and the treasurer, Ann", 42, 1434, 598, 1474, 4),
        OcrLine("Porter, who kept the books", 64, 1476, 576, 1521, 4),
        OcrLine("read the final report.", 39, 1516, 423, 1563, 4),
        OcrLine("A plant sale will be held at", 767, 1215, 1325, 1259, 5),
        OcrLine("the club's old shed. In place of", 738, 1260, 1285, 1305, 5),
        OcrLine("tickets, the club asks that you", 740, 1312, 1320, 1352, 5),
        OcrLine("consider a donation to a local", 736, 1348, 1263, 1396, 5),
        OcrLine("school garden, in honor of", 734, 1402, 1332, 1440, 5),
        OcrLine("everyone who ever had to weed", 730, 1446, 1276, 1491, 5),
        OcrLine("with us.", 728, 1490, 979, 1539, 5),
    )

    @Test fun narrowColumnsBesideAPhotoAreNotATable() {
        val expected = listOf(
            "Gardening", "Elm Street Garden Club", "April 14, 1986 - October 15, 2026",
            "The Elm Street Garden Club, the oldest in town, held its last meeting on Thursday at the public library.",
            "Members brought cuttings, old photos and a cake that lasted for far longer than most, and the treasurer, Ann Porter, who kept the books read the final report.",
            "A plant sale will be held at the club's old shed. In place of tickets, the club asks that you consider a donation to a local school garden, in honor of everyone who ever had to weed with us.",
        )
        for (mode in app.murmur.web.TableMode.entries) {
            val text = OcrLayout.text(clipping(), mode)
            assertEquals(expected, PdfTextCleaner.clean("t", listOf(text)).chapters.flatMap { it.paragraphs })
        }
    }

    @Test fun tableWithADescriptionColumnIsStillATable() {
        val rows = listOf(
            "Setting" to "What it does", "Speed" to "how fast the voice reads",
            "Pitch" to "how high the voice sounds", "Pause" to "how long to wait between paragraphs",
        )
        val lines = rows.flatMapIndexed { i, (name, note) ->
            listOf(
                OcrLine(name, 20, 20 + i * 50, 20 + name.length * 15, 50 + i * 50, 0),
                OcrLine(note, 400, 20 + i * 50, 400 + note.length * 15, 50 + i * 50, 1),
            )
        }
        assertEquals("Setting: Speed. What it does: how fast the voice reads.", OcrLayout.text(lines).split("\n\n")[1])
    }

    @Test fun aParagraphSplitAcrossBlocksStaysTogether() {
        val first = block(0, "The first half of this sentence stops above the", "photo in the column, and then the rest of it")
        val second = block(400, "continues underneath, where the column goes on", "to its end.", block = 1)
        assertEquals(1, read(first + second).size)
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

    /** One block of lines at a steady size and spacing, each line as wide as its text. */
    private fun block(top: Int, vararg lines: String, left: Int = 40, h: Int = 40, gap: Int = 12, block: Int = 0) =
        lines.mapIndexed { i, t -> OcrLine(t, left, top + i * (h + gap), left + t.length * 18, top + i * (h + gap) + h, block) }

    private fun read(lines: List<OcrLine>) = PdfTextCleaner.clean("t", listOf(OcrLayout.text(lines))).chapters.flatMap { it.paragraphs }

    @Test fun keepsListLinesApart() {
        assertEquals(
            listOf("Shopping list", "2 cups flour", "1 egg", "Butter", "Milk"),
            read(block(0, "Shopping list", "2 cups flour", "1 egg", "Butter", "Milk")),
        )
    }

    @Test fun keepsShortNotesApart() {
        assertEquals(
            listOf("Meeting moved to Thursday", "Bring the slides", "Lunch is provided", "Call me if you can't make it"),
            read(block(0, "Meeting moved to Thursday", "Bring the slides", "Lunch is provided", "Call me if you can't make it")),
        )
    }

    @Test fun headingInLargerTextStartsItsOwnParagraph() {
        val heading = OcrLine("Next steps", 40, 0, 400, 60, 0)
        val body = block(80, "When the import finishes the document opens and", "reading starts from the first sentence.")
        assertEquals(
            listOf("Next steps", "When the import finishes the document opens and reading starts from the first sentence."),
            read(listOf(heading) + body),
        )
    }

    @Test fun largerGapSeparatesParagraphsInOneBlock() {
        val first = block(0, "The first paragraph wraps across two lines and", "ends here without a period")
        val second = block(160, "Then a second paragraph starts and keeps going", "onto a second line")
        assertEquals(
            listOf("The first paragraph wraps across two lines and ends here without a period", "Then a second paragraph starts and keeps going onto a second line"),
            read(first + second),
        )
    }

    @Test fun indentedFirstLineStartsAParagraph() {
        val lines = block(0, "and so the first paragraph comes to its end", "with this line, which is long enough to fill") +
            OcrLine("Another begins with an indent and runs on", 120, 104, 120 + 41 * 18, 144, 0) +
            block(156, "across the full width of the column as well.")
        val paragraphs = read(lines)
        assertEquals(2, paragraphs.size)
        assertEquals(true, paragraphs[1].startsWith("Another begins"))
    }

    @Test fun wrappedProseInANarrowColumnStaysTogether() {
        // A phone screenshot: lines break wherever the next word doesn't fit, some before capitals.
        val lines = listOf(
            OcrLine("Murmur reads articles, books and", 40, 0, 640, 40, 0),
            OcrLine("PDFs aloud on your phone. Open", 40, 52, 620, 92, 0),
            OcrLine("Settings to choose a voice for", 40, 104, 600, 144, 0),
            OcrLine("Reading and Notifications.", 40, 156, 520, 196, 0),
        )
        assertEquals(
            listOf("Murmur reads articles, books and PDFs aloud on your phone. Open Settings to choose a voice for Reading and Notifications."),
            read(lines),
        )
    }

    /** A book cover read by recognition: a small italic tagline just above the author in spaced capitals. */
    private fun cover() = listOf(
        OcrLine("THE", 760, 60, 940, 160, 0),
        OcrLine("SESSIỌN", 300, 180, 1400, 360, 0),
        OcrLine("A Romantic Comedy", 560, 380, 1140, 430, 1),
        OcrLine("After all, it was supposed to be just a massage.", 300, 1400, 1300, 1440, 2),
        OcrLine("CRAIG PETERMAN", 280, 1470, 1320, 1520, 2),
    )

    @Test fun coverLinesInADifferentStyleStayApart() {
        val paragraphs = read(cover())
        assertEquals("After all, it was supposed to be just a massage.", paragraphs[paragraphs.size - 2])
        assertEquals("CRAIG PETERMAN", paragraphs.last())
    }

    @Test fun strayMarksUnderLettersAreRemoved() {
        assertEquals("THE SESSION", OcrLayout.withoutStrayMarks("THE SESSIỌN"))
        assertEquals("a garçon", OcrLayout.withoutStrayMarks("a garçon"))
        // Real marks stay where the line has other accented letters.
        assertEquals("Tiếng Việt có dấu chấm dưới: ạ", OcrLayout.withoutStrayMarks("Tiếng Việt có dấu chấm dưới: ạ"))
    }

    @Test fun recognizedCoverEndsBeforeTheTitlePage() {
        val titlePage = "\nADVANCE READER EDITION\n\nTHE SESSION\n\nA romantic comedy in twenty-one chapters\n\nCRAIG PETERMAN\n\n2026\n\n1\n"
        val note = "A note to the reader\nThe Session © 2026 Craig Peterman.\n\nAdvance reader edition • For private feedback, not for public\ndistribution.\n"
        // Pages of ordinary prose, so line lengths and page counts are like a real book's.
        val prose = "It began on an otherwise uneventful evening, as these things often do.\n" +
            "Martin had been searching for a new massage therapist. Someone who\nunderstood anatomy, knew how to work stubborn muscles, and was\n" +
            "experienced in reflexology, which turned out to matter more than expected.\n"
        val paragraphs = PdfTextCleaner.clean("t", listOf(OcrLayout.text(cover()), titlePage, note) + List(4) { prose })
            .chapters.flatMap { it.paragraphs }.takeWhile { !it.startsWith("It began") }
        assertEquals(
            listOf(
                "THE", "SESSION", "A Romantic Comedy", "After all, it was supposed to be just a massage.", "CRAIG PETERMAN",
                "ADVANCE READER EDITION", "THE SESSION", "A romantic comedy in twenty-one chapters", "CRAIG PETERMAN", "2026",
                "A note to the reader", "The Session © 2026 Craig Peterman.",
                "Advance reader edition • For private feedback, not for public distribution.",
            ),
            paragraphs,
        )
    }
}
