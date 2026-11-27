package app.murmur.text

import app.murmur.web.ArticleShaper
import app.murmur.web.CodeMode
import app.murmur.web.TableMode
import app.murmur.web.TableReader
import app.murmur.web.TableShaping
import app.murmur.web.TableSummarizer
import org.jsoup.nodes.Element

/** Builds a single-chapter document from HTML that isn't a web article: shared HTML, HTML files, pasted Markdown. */
object HtmlText {

    fun toDocument(
        root: Element,
        title: String? = null,
        tables: TableMode = TableMode.READ,
        summarizer: TableSummarizer = TableReader,
        code: CodeMode = CodeMode.READ,
    ): Document = PlainText.fromParagraphs(paragraphs(root, tables, summarizer, code), title)

    /** The readable paragraphs of [root] after applying the Code blocks and Tables settings. */
    fun paragraphs(root: Element, tables: TableMode, summarizer: TableSummarizer = TableReader, code: CodeMode = CodeMode.READ): List<String> {
        ArticleShaper.applyCode(root, code)
        TableShaping.apply(root, tables, summarizer)
        return ArticleShaper.unmark(HtmlParagraphs.extract(root))
    }
}
