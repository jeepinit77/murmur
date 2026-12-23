package app.murmur.text

import app.murmur.web.ExtractOptions
import app.murmur.web.TableMode
import app.murmur.web.TableReader
import app.murmur.web.TableSummarizer
import org.jsoup.nodes.Element

/** A PDF page's text in reading order, with its tables kept apart. */
class PageText(
    /** All the page's text, tables included, as PDFBox reads it. */
    val plain: String,
    private val pieces: List<Piece> = listOf(Piece.Text(plain)),
) {
    sealed interface Piece {
        class Text(val text: String) : Piece
        class Table(val table: Element) : Piece
    }

    /**
     * The page for [PdfTextCleaner], with each table read the way [mode] says. With [keepTables],
     * tables are read even when they'd be skipped or only announced.
     */
    fun read(mode: TableMode, summarizer: TableSummarizer, keepTables: Boolean = false): String = buildString {
        for (piece in pieces) {
            when (piece) {
                is Piece.Text -> append(piece.text).append('\n')
                is Piece.Table -> {
                    val paragraphs = when {
                        mode == TableMode.SUMMARIZE -> summarizer.describe(piece.table)
                        mode == TableMode.READ || keepTables -> TableReader.describe(piece.table)
                        mode == TableMode.NOTICE -> listOf(ExtractOptions.TABLE_NOTICE)
                        else -> emptyList()
                    }
                    // Without a break, a sentence that goes on after a skipped table stays whole.
                    if (paragraphs.isNotEmpty()) append(BREAK).append(paragraphs.joinToString(BREAK)).append(BREAK)
                }
            }
        }
    }

    companion object {
        private const val BREAK = "\n${PdfTextCleaner.PARAGRAPH_BREAK}\n"

        /**
         * Whether tables hold most of the text of [pages], as in a price list. They're then read
         * even when tables are skipped, since little else would be left to read.
         */
        fun mostlyTables(pages: List<PageText>): Boolean {
            fun chars(s: String) = s.count { it.isLetterOrDigit() }
            val inTables = pages.sumOf { p -> p.pieces.sumOf { if (it is Piece.Table) chars(it.table.text()) else 0 } }
            return inTables * 2 > pages.sumOf { chars(it.plain) }
        }
    }
}
