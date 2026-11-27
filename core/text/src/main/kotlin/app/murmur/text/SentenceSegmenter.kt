package app.murmur.text

import java.text.BreakIterator
import java.util.Locale

/**
 * Splits a [Document] into speakable [Segment]s: one sentence each, with long
 * sentences broken at clause boundaries so neural models (which have a token
 * limit and whose latency grows with input length) get manageable chunks.
 */
class SentenceSegmenter(
    private val locale: Locale = Locale.US,
    private val maxChars: Int = 280,
) {

    fun segment(document: Document): List<Segment> {
        val out = ArrayList<Segment>()
        document.chapters.forEachIndexed { c, chapter ->
            chapter.paragraphs.forEachIndexed { p, paragraph ->
                val ranges = sentenceRanges(paragraph)
                ranges.forEachIndexed { i, r ->
                    out += Segment(
                        index = out.size,
                        chapter = c,
                        paragraph = p,
                        start = r.first,
                        end = r.last + 1,
                        text = paragraph.substring(r.first, r.last + 1),
                        endsParagraph = i == ranges.lastIndex,
                    )
                }
            }
        }
        return out
    }

    /** Character ranges (inclusive) of each speakable piece of [text], trimmed of whitespace. */
    fun sentenceRanges(text: String): List<IntRange> {
        if (text.isBlank()) return emptyList()
        val it = BreakIterator.getSentenceInstance(locale)
        it.setText(text)
        val raw = ArrayList<IntRange>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            raw += start until end
            start = end
            end = it.next()
        }
        val merged = mergeAbbreviations(text, raw)
        return merged.flatMap { splitLong(text, it) }.mapNotNull { trim(text, it) }
    }

    private fun mergeAbbreviations(text: String, ranges: List<IntRange>): List<IntRange> {
        if (ranges.isEmpty()) return ranges
        val out = ArrayList<IntRange>()
        var current = ranges[0]
        for (i in 1 until ranges.size) {
            val piece = text.substring(current.first, current.last + 1).trimEnd()
            val lastWord = piece.substringAfterLast(' ')
            val next = text.substring(ranges[i].first, ranges[i].last + 1).trimStart()
            if (continuesAfter(lastWord, next)) {
                current = current.first..ranges[i].last
            } else {
                out += current
                current = ranges[i]
            }
        }
        out += current
        return out
    }

    /**
     * True when the full stop of [word] doesn't end the sentence. Titles ("Dr.") and abbreviations
     * that come before something ("e.g.", "Fig.") never end one. Abbreviations that can end a
     * sentence ("etc.", "U.S.", "p.m.") and single letters ("J.", "B.") continue only when the
     * [next] piece starts in lowercase, with a digit, or with a capitalized word that doesn't
     * usually start a sentence: "John F. Kennedy", "No. 5", but "Plan B. Next" and "World War I. Then".
     */
    private fun continuesAfter(word: String, next: String): Boolean {
        val bare = word.trimStart('(', '"', '“', '\'')
        if (bare in TITLES || bare.lowercase(locale) in ALWAYS_BEFORE) return true
        val ambiguous = bare.lowercase(locale) in CAN_END || INITIAL.matches(bare)
        if (!ambiguous) return false
        val first = next.firstOrNull() ?: return false
        if (first.isLowerCase() || first.isDigit()) return true
        if (!first.isUpperCase()) return false
        val nextWord = next.takeWhile { it.isLetter() }.lowercase(locale)
        return nextWord !in SENTENCE_STARTERS
    }

    private fun splitLong(text: String, range: IntRange): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = range.first
        val end = range.last + 1
        while (end - start > maxChars) {
            val window = text.substring(start, start + maxChars)
            val cut = findCut(window, minPos = maxChars / 3)
            out += start until start + cut
            start += cut
        }
        if (start < end) out += start until end
        return out
    }

    private fun trim(text: String, range: IntRange): IntRange? {
        var s = range.first
        var e = range.last
        while (s <= e && text[s].isWhitespace()) s++
        while (e >= s && text[e].isWhitespace()) e--
        if (s > e) return null
        // Skip pieces with nothing pronounceable (stray bullets, lone punctuation).
        if ((s..e).none { text[it].isLetterOrDigit() }) return null
        return s..e
    }

    companion object {
        /** A single letter with a full stop: an initial, or a letter used as a name ("Plan B."). */
        private val INITIAL = Regex("^[A-Za-z]\\.$")
        /** Titles before a name, in their usual case (so "dr." in a sentence about drives isn't one). */
        private val TITLES = setOf(
            "Mr.", "Mrs.", "Ms.", "Dr.", "Prof.", "Sr.", "Jr.", "St.", "Gen.", "Gov.", "Sen.", "Rep.",
            "Mt.", "Lt.", "Col.", "Capt.", "Rev.", "Sgt.", "Hon.", "Pres.",
            "Jan.", "Feb.", "Mar.", "Apr.", "Jun.", "Jul.", "Aug.", "Sep.", "Sept.", "Oct.", "Nov.", "Dec.",
        )
        /** Abbreviations that come before what they refer to, so they don't end a sentence. */
        private val ALWAYS_BEFORE = setOf(
            "vs.", "e.g.", "i.e.", "cf.", "fig.", "figs.", "approx.", "dept.", "al.", "pp.", "vol.", "ch.", "ca.",
        )
        /** Abbreviations that can also end a sentence. */
        private val CAN_END = setOf(
            "etc.", "no.", "inc.", "ltd.", "co.", "corp.", "u.s.", "u.k.", "a.m.", "p.m.", "ph.d.", "ave.", "rd.", "jr.",
        )
        /** Capitalized words that usually start a new sentence rather than continue a name. */
        private val SENTENCE_STARTERS = setOf(
            "the", "a", "an", "it", "its", "this", "that", "these", "those", "then", "there", "they", "their",
            "he", "she", "his", "her", "we", "our", "you", "your", "i", "in", "on", "at", "but", "and", "so",
            "or", "if", "when", "after", "before", "next", "however", "meanwhile", "as", "for", "what", "why",
            "how", "who", "now", "today", "yesterday", "also", "still", "yet", "while", "since", "because",
        )

        private val CLAUSE_PUNCT = charArrayOf(';', ':', ',', '—', '–', ')')

        /**
         * Picks a cut position (exclusive) inside [window]: preferably right after the last
         * clause punctuation at or beyond [minPos], else at the last space, else hard cut.
         */
        internal fun findCut(window: String, minPos: Int): Int {
            for (i in window.length - 1 downTo minPos) {
                if (window[i] in CLAUSE_PUNCT && (i + 1 == window.length || window[i + 1].isWhitespace())) {
                    return i + 1
                }
            }
            val space = window.lastIndexOf(' ')
            return if (space >= minPos) space + 1 else window.length
        }
    }
}
