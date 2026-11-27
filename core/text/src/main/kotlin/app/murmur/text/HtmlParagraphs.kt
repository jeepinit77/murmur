package app.murmur.text

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Flattens an HTML tree into readable paragraphs without duplicating nested blocks. */
object HtmlParagraphs {

    private val BLOCK = setOf(
        "p", "div", "section", "article", "main", "header", "footer", "aside", "blockquote",
        "h1", "h2", "h3", "h4", "h5", "h6", "li", "ul", "ol", "dl", "dt", "dd", "pre",
        "table", "tr", "td", "th", "tbody", "thead", "figure", "figcaption", "hr", "br",
        "body", "html", "nav",
    )
    private val SKIP = setOf(
        "script", "style", "noscript", "svg", "nav", "head", "title", "iframe", "button",
        "form", "input", "select", "textarea", "math", "rt", "rp",
    )
    private val ORDINAL_SUFFIX = Regex("""^(st|nd|rd|th|er|re|e|ème|o|a)$""", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""^[-−]?\d{1,3}$""")
    private val NOTE_CLASS = Regex("""ref|note|foot|cite""", RegexOption.IGNORE_CASE)
    private const val SUPERSCRIPT_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    fun extract(root: Element): List<String> {
        val out = ArrayList<String>()
        val inline = StringBuilder()
        walk(root, out, inline)
        flush(out, inline)
        return out
    }

    /** First heading text inside [root], useful as a chapter title. */
    fun firstHeading(root: Element): String? =
        root.select(HEADINGS.joinToString(", ")).firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }

    private fun walk(node: Node, out: MutableList<String>, inline: StringBuilder) {
        for (child in node.childNodes()) {
            when (child) {
                is TextNode -> inline.append(child.text())
                is Element -> {
                    val tag = child.normalName()
                    when {
                        tag in SKIP -> Unit
                        tag == "sup" -> superscript(child, inline)
                        tag == "br" -> inline.append(' ')
                        tag in BLOCK -> {
                            flush(out, inline)
                            walk(child, out, inline)
                            flush(out, inline)
                        }
                        tag == "img" -> Unit
                        else -> walk(child, out, inline)
                    }
                }
            }
        }
    }

    /**
     * Footnote markers are left out ("word¹" reads as "word"), but ordinals keep their ending
     * ("1st") and exponents become superscript digits ("10⁶", "m²"), which [SpeechText] reads.
     */
    private fun superscript(sup: Element, inline: StringBuilder) {
        val text = sup.text().trim()
        val isNote = sup.selectFirst("a") != null || NOTE_CLASS.containsMatchIn(sup.className() + " " + sup.id())
        if (isNote || text.isEmpty()) return
        val before = inline.trimEnd()
        val previous = before.lastOrNull()
        when {
            ORDINAL_SUFFIX.matches(text) && previous?.isDigit() == true -> inline.append(text)
            // After a number, a bracket, a variable or a short unit ("x", "km"); after a longer
            // word it's a footnote number.
            NUMBER.matches(text) && previous != null && inline.lastOrNull()?.isWhitespace() != true &&
                (previous.isDigit() || previous == ')' || before.takeLastWhile { it.isLetter() }.length in 1..2) ->
                inline.append(text.map { c -> if (c.isDigit()) SUPERSCRIPT_DIGITS[c - '0'] else '⁻' }.joinToString(""))
            // Anything else (footnote numbers after a word, symbols like †) is a marker.
            else -> Unit
        }
    }

    private fun flush(out: MutableList<String>, inline: StringBuilder) {
        val text = inline.toString().replace(Regex("\\s+"), " ").trim()
        inline.setLength(0)
        if (text.isNotEmpty() && text.any { it.isLetterOrDigit() }) out += text
    }
}
