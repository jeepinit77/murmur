package app.murmur.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportersTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun detectsSharedUrls() {
        assertEquals("https://a.com/x", PlainText.sharedUrl("https://a.com/x"))
        assertEquals("https://a.com/x", PlainText.sharedUrl("Great article https://a.com/x"))
        assertNull(PlainText.sharedUrl("A long note.\n" + "With lots of lines and more text. ".repeat(40) + " https://a.com"))
        assertNull(PlainText.sharedUrl("No links here at all."))
    }

    @Test fun plainTextJoinsWrappedLines() {
        val doc = PlainText.toDocument("This is a wrapped line that goes on for a while and\ncontinues here.\n\nSecond para.")
        assertEquals(
            listOf("This is a wrapped line that goes on for a while and continues here.", "Second para."),
            doc.chapters[0].paragraphs,
        )
    }

    @Test fun htmlParagraphsDoNotDuplicateNestedBlocks() {
        val body = org.jsoup.Jsoup.parse(
            "<div><p>One <b>bold</b>.</p><div>Loose text<p>Two.</p></div><script>x()</script><ul><li>Item</li></ul></div>",
        ).body()
        assertEquals(listOf("One bold.", "Loose text", "Two.", "Item"), HtmlParagraphs.extract(body))
    }

    @Test fun webArticleExtractsMainContent() {
        val html = """
            <html><head><title>Big News</title></head><body>
            <nav><a href="/">Home</a><a href="/about">About</a></nav>
            <article><h1>Big News</h1>
            ${(1..6).joinToString("") { "<p>Paragraph $it of the story has plenty of words so that readability treats it as real content, which it is, of course.</p>" }}
            </article>
            <footer>Copyright footer</footer></body></html>
        """.trimIndent()
        val doc = WebArticleExtractor.extract("https://news.example/big", html).document
        assertEquals("Big News", doc.title)
        val paras = doc.chapters[0].paragraphs
        assertEquals("Big News", paras.first())
        assertTrue(paras.any { it.startsWith("Paragraph 1 ") })
        assertFalse(paras.any { "Home" in it || "Copyright" in it })
    }

    @Test fun parsesEpubInSpineOrder() {
        val file = File(tmp.root, "book.epub")
        ZipOutputStream(file.outputStream()).use { z ->
            fun put(name: String, s: String) { z.putNextEntry(ZipEntry(name)); z.write(s.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("OEBPS/content.opf", """<?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/">
                <metadata><dc:title>My Book</dc:title><dc:creator>Ann Author</dc:creator></metadata>
                <manifest>
                  <item id="c2" href="text/ch%202.xhtml" media-type="application/xhtml+xml"/>
                  <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                  <item id="css" href="style.css" media-type="text/css"/>
                  <item id="notes" href="text/notes.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine><itemref idref="c1"/><itemref idref="c2"/><itemref idref="notes" linear="no"/></spine></package>""")
            put("OEBPS/text/ch1.xhtml", "<html><body><h1>Chapter One</h1><p>It begins.</p></body></html>")
            put("OEBPS/text/ch 2.xhtml", "<html><body><h2>Chapter Two</h2><p>It ends.</p></body></html>")
            put("OEBPS/text/notes.xhtml", "<html><body><h2>Notes</h2><p>Supplementary, not read.</p></body></html>")
        }
        val doc = EpubParser.parse(file)
        assertEquals("My Book", doc.title)
        assertEquals("Ann Author", doc.author)
        assertEquals(listOf("Chapter One", "Chapter Two"), doc.chapters.map { it.title })
        assertEquals(listOf("Chapter One", "It begins."), doc.chapters[0].paragraphs)
    }

    @Test fun epubThatExpandsPastTheLimitIsRefused() {
        // A chapter of blank space compresses to almost nothing but expands past the limit.
        val file = File(tmp.root, "bomb.epub")
        ZipOutputStream(file.outputStream()).use { z ->
            fun put(name: String, s: String) { z.putNextEntry(ZipEntry(name)); z.write(s.toByteArray()); z.closeEntry() }
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""")
            put("content.opf", """<package><manifest><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c"/></spine></package>""")
            z.putNextEntry(ZipEntry("c.xhtml"))
            val block = ByteArray(1024 * 1024) { ' '.code.toByte() }
            repeat((EpubParser.MAX_ENTRY_BYTES / block.size).toInt() + 1) { z.write(block) }
            z.closeEntry()
        }
        assertTrue(file.length() < 1024 * 1024)
        val e = org.junit.Assert.assertThrows(java.io.IOException::class.java) { EpubParser.parse(file) }
        assertEquals(EpubParser.TOO_LARGE, e.message)
    }

    @Test fun epubLanguageFootnotesPlusSignsAndEncryptedChapters() {
        val file = File(tmp.root, "notes.epub")
        ZipOutputStream(file.outputStream()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            fun put(name: String, s: String) = put(name, s.toByteArray())
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""")
            put("META-INF/encryption.xml", """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/>
                <CipherData><CipherReference URI="locked.xhtml"/></CipherData></EncryptedData></encryption>""")
            put(
                "b.opf",
                """<package><metadata><dc:title>Livre</dc:title><dc:language>fr-FR</dc:language></metadata><manifest>
                <item id="a" href="C++%20notes.xhtml" media-type="application/xhtml+xml"/>
                <item id="b" href="latin.xhtml" media-type="application/xhtml+xml"/>
                <item id="c" href="locked.xhtml" media-type="application/xhtml+xml"/>
                </manifest><spine><itemref idref="a"/><itemref idref="b"/><itemref idref="c"/></spine></package>""",
            )
            put(
                "C++ notes.xhtml",
                """<html><body><h1>Un</h1><p>Texte<a epub:type="noteref" href="#n1">1</a>.</p>
                <aside epub:type="footnote" id="n1"><p>Une note.</p></aside></body></html>""",
            )
            put("latin.xhtml", """<?xml version="1.0" encoding="ISO-8859-1"?><html><body><p>Café crème.</p></body></html>""".toByteArray(Charsets.ISO_8859_1))
            put("locked.xhtml", "<html><body><p>x\u0001\u0002 garbage</p></body></html>")
        }
        val doc = EpubParser.parse(file)
        assertEquals("fr", doc.language)
        assertEquals(listOf(listOf("Un", "Texte."), listOf("Café crème.")), doc.chapters.map { it.paragraphs })
    }

    @Test fun resolvesRelativePaths() {
        assertEquals("OEBPS/images/a.png", EpubParser.resolve("OEBPS/text", "../images/a.png"))
        assertEquals("a.xhtml", EpubParser.resolve("", "a.xhtml#frag"))
    }

    @Test fun pdfCleanerRemovesHeadersAndJoinsLines() {
        val pages = (1..4).map { n ->
            """
            Journal of Things
            This is the body text of page $n which wraps across several lines in the
            original document ${"and ".repeat(n)}contains a hyphen-
            ated word that should be joined back together on page $n, item ${"x".repeat(n)}.
            Page $n
            """.trimIndent()
        }
        val doc = PdfTextCleaner.clean("Paper", pages)
        val paras = doc.chapters[0].paragraphs
        assertFalse(paras.any { "Journal of Things" in it })
        assertTrue(paras[0].contains("hyphenated word"))
        assertTrue(paras[0].startsWith("This is the body text of page 1 which wraps"))
        assertEquals(4, paras.size)
    }

    @Test fun shortPdfsKeepTheirFirstAndLastLines() {
        val pages = listOf(
            "A Short Report\nThis is the first page, which ends with a sentence.",
            "The second page has more text that ends here.\nThanks for reading",
        )
        val text = PdfTextCleaner.clean("Report", pages).chapters[0].paragraphs.joinToString(" ")
        assertTrue(text.startsWith("A Short Report"))
        assertTrue(text.endsWith("Thanks for reading"))
    }

    @Test fun pdfPageNumbersOnlyAtTheEdgesOfAPage() {
        val pages = listOf(
            "The war began in\n1914\nand lasted four years.\n- 1 -",
            "ii\nFront matter ends here.",
        )
        val text = PdfTextCleaner.clean("History", pages).chapters[0].paragraphs.joinToString(" ")
        assertTrue(text, text.contains("began in 1914 and lasted"))
        assertFalse(text, text.contains("- 1 -"))
        assertFalse(text, text.startsWith("ii") || text.contains(" ii "))
    }

    @Test fun pdfSoftHyphensAndTableMarkers() {
        // The soft hyphen is invisible and removed; the hyphen (U+2010) at the line end joins the word.
        assertEquals(
            "An example of information.",
            PdfTextCleaner.clean("T", listOf("An exam\u00ADple of informa\u2010\ntion.")).chapters[0].paragraphs[0],
        )
        val pages = (1..4).map { "Table.\nName: Ann.\nEnd of table.\nPage $it body text that ends here." }
        val paras = PdfTextCleaner.clean("T", pages).chapters[0].paragraphs.joinToString(" ")
        assertTrue(paras, paras.contains("Table."))
        assertTrue(paras, paras.contains("End of table."))
    }

    @Test fun onePararaphPerLineTextKeepsItsParagraphs() {
        val book = listOf(
            "It was a bright cold day in April, and the clocks were striking thirteen.",
            "Winston slipped quickly through the glass doors, though not quickly enough to prevent a swirl of gritty dust from entering along with him.",
            "The hallway smelt of boiled cabbage.",
            "At one end of it a coloured poster, too large for indoor display, had been tacked to the wall.",
        ).joinToString("\n")
        assertEquals(4, PlainText.toDocument(book).chapters.single().paragraphs.size)
    }

    @Test fun hardWrappedProseIsStillJoined() {
        val wrapped = "This paragraph was wrapped by an editor so that\n" +
            "every line is about the same length, and the\n" +
            "sentence keeps going across the line breaks.\n" +
            "It should come out as a single paragraph here."
        assertEquals(1, PlainText.toDocument(wrapped).chapters.single().paragraphs.size)
    }
}
