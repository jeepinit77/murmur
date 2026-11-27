package app.murmur.text

/** Helpers that prepare segment text for the speech model without changing what is displayed. */
object SpeechText {

    private val URL = Regex("""\bhttps?://[^\s)\]]+|\bwww\.[^\s)\]]+""", RegexOption.IGNORE_CASE)
    private val EMAIL = Regex("""\b[\w.+-]+@[\w-]+\.[\w.]+\b""")
    // Markdown left in plain text: bold and italic markers around words, backticks, and a heading
    // marker at the start. "C#", "5 * 3" and "__init__" keep their symbols.
    private val BOLD = Regex("""\*\*(?=\S)(.+?)(?<=\S)\*\*""")
    private val ITALIC = Regex("""(?<![\w*])\*(?=[^\s*])(.+?)(?<=[^\s*])\*(?![\w*])""")
    private val HEADING = Regex("""^#{1,6}\s+""")
    /** Trailing punctuation that ends the sentence, not the address. */
    private const val URL_TRAILING = ".,;:!?'\"”’"
    private val BRACKET_REF = Regex("""\[\d+(,\s*\d+)*]""") // citation markers like [12]
    private val WHITESPACE = Regex("""\s+""")
    // "!!!" and "?!" become one mark, but "1..10" (a range in code) stays as it is.
    private val REPEATED_PUNCT = Regex("""(?<!\d)[!?.]{2,}|[!?.]{2,}(?!\d)""")
    /** An ellipsis with more of the same sentence after it is a pause; at the end, a full stop. */
    private val ELLIPSIS_MID = Regex("""(\.\s?\.\s?\.|…)(?=\s*[\p{L}\d])""")
    /** Exponents written as superscript digits: "m²", "10⁶", "10⁻³". */
    private val EXPONENT = Regex("""(?<=[\p{L}\d)])(⁻?)([⁰¹²³⁴⁵⁶⁷⁸⁹]+)""")
    private const val SUPERSCRIPT_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    /** "10 - 3 = 7": subtraction, not a range or a dash. */
    private val MINUS = Regex("""(?<=\d)\s+[-–−]\s+(?=\d+(\.\d+)?\s*=)""")
    // A dash used as punctuation: spaced ("word - word", "word – word"), doubled ("word--word") or
    // an em dash. Hyphenated words ("well-known") and ranges ("1-5") are left alone.
    private val DASH = Regex("""\s+[-–—]+\s+|\s*—\s*|(?<=\w)--+(?=\w)""")
    private val SPACED_RANGE = Regex("""(?<=\d)\s+[-–]\s+(?=\d)""") // "10 – 12"
    // An attribution dash before a name ("-Trump", "— Mark Twain"), but not a negative number.
    private val LEADING_DASH = Regex("""^[-–—]+\s*(?=\p{L})""")

    /** Normalizes text for a TTS model: drops URLs/markup noise, expands a few symbols. */
    fun normalize(text: String): String {
        var t = text
        t = URL.replace(t) { m ->
            val trailing = m.value.takeLastWhile { it in URL_TRAILING }
            linkName(m.value.dropLast(trailing.length)) + trailing
        }
        t = EMAIL.replace(t) { m -> m.value.replace("@", " at ").replace(".", " dot ") }
        t = BRACKET_REF.replace(t, "")
        t = EXPONENT.replace(t) { m ->
            val n = m.groupValues[2].map { SUPERSCRIPT_DIGITS.indexOf(it) }.joinToString("")
            when {
                m.groupValues[1].isNotEmpty() -> " to the power of minus $n"
                n == "2" -> " squared"
                n == "3" -> " cubed"
                else -> " to the power of $n"
            }
        }
        t = BOLD.replace(t, "$1")
        t = ITALIC.replace(t, "$1")
        t = HEADING.replace(t.replace("`", ""), "")
        t = ELLIPSIS_MID.replace(t, ",")
        t = t.replace("&", " and ")
            .replace("%", " percent")
            .replace("…", "...")
            .replace('“', '"').replace('”', '"')
            .replace('‘', '\'').replace('’', '\'')
        t = REPEATED_PUNCT.replace(t) { it.value.first().toString() }
        // Some voices read a dash aloud ("minus", "dash"); a comma gives the pause it stands for.
        t = LEADING_DASH.replace(t.trimStart(), "")
        t = MINUS.replace(t, " minus ")
        t = SPACED_RANGE.replace(t, " to ")
        t = DASH.replace(t, ", ")
        return WHITESPACE.replace(t, " ").trim()
    }

    private fun linkName(url: String): String {
        val host = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .substringBefore('/').substringBefore('?')
        return if (host.isBlank()) "link" else "link to " + host.replace(".", " dot ")
    }

    /**
     * Prepares a sentence for an on-device voice (Kokoro, Piper). The voice engine splits text
     * after every ".", "?" and "!" and voices each piece on its own, so a closing quote or bracket
     * after one becomes a piece by itself, which Kokoro voices as a short gulp. Those marks are
     * dropped (they're never spoken), and text with no closing punctuation, as headings and list
     * items often have, ends with a full stop so the voice doesn't trail off; a trailing comma,
     * semicolon or colon becomes one.
     */
    fun forVoice(text: String): String {
        val t = CLOSER_AFTER_END.replace(text, "").trimEnd().trimEnd { it in CLOSING }.trimEnd()
        val last = t.lastOrNull() ?: return t
        return when {
            last in SENTENCE_END -> t
            last in OPEN_END -> t.dropLast(1).trimEnd() + "."
            else -> "$t."
        }
    }

    private const val SENTENCE_END = ".!?"
    private const val OPEN_END = ",;:"
    private const val CLOSING = "\"'”’»)]}"
    /** Closing quotes and brackets right after the end of a sentence: "bad?\"", "(see below.)". */
    private val CLOSER_AFTER_END = Regex("""(?<=[.!?])["'”’»)\]}]+""")

    /**
     * Splits [text] so the first piece is short and starts speaking quickly. Returns the
     * input as a single element when it is already short or has no good break point.
     */
    fun splitForFastStart(text: String, maxHead: Int = 80, minHead: Int = 15): List<String> {
        if (text.length <= maxHead + minHead) return listOf(text)
        val window = text.substring(0, maxHead)
        var cut = -1
        for (i in minHead until window.length) {
            val c = window[i]
            if ((c == ',' || c == ';' || c == ':' || c == '—') &&
                (i + 1 < text.length && text[i + 1].isWhitespace())
            ) {
                cut = i + 1
                break
            }
        }
        if (cut == -1) {
            val space = window.lastIndexOf(' ')
            if (space < minHead) return listOf(text)
            cut = space + 1
        }
        val head = text.substring(0, cut).trim()
        val tail = text.substring(cut).trim()
        return if (tail.isEmpty()) listOf(head) else listOf(head, tail)
    }
}
