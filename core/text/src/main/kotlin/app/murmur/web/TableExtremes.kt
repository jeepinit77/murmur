package app.murmur.web

/**
 * The highest and lowest value of each number column, worked out from the cells rather than by a
 * language model. Only columns that can be compared safely count: every value is a plain number
 * with the same unit. Anything doubtful is left out, since a wrong value is worse than none.
 */
internal object TableExtremes {
    /** Columns described; more would take longer to hear than they're worth. */
    private const val MAX_COLUMNS = 3
    private const val MIN_VALUES = 3

    private val NUMBER = Regex("""([-−–+]?)((?:[A-Z]{0,3}\p{Sc}\s?)?)([-−–]?)(\d{1,3}(?:,\d{3})+|\d+)(\.\d+)?(\s?[\p{L}%°/. '"²³]{0,20})""")
    private val MISSING = Regex("""[-−–—.?]*|n/?a|none|unknown|tbd""", RegexOption.IGNORE_CASE)
    /** "4th", "5 pm": places and times, not amounts. */
    private val NOT_AMOUNT = Regex("""(?:st|nd|rd|th|[ap]\.?m\.?)""", RegexOption.IGNORE_CASE)
    /** Numbers that name or order a row instead of measuring it. */
    private val NAMING_HEADING = Regex("""(?:#|no\.?|number|(?:.* )?(?:rank|ranking|position)|pos\.?|id|code|zip|zip code|year|date|day|month|week|phone)""", RegexOption.IGNORE_CASE)
    /** A chart position, unless the values are clearly amounts ("Peak: 14,505 ft"). */
    private val PEAK_HEADING = Regex("""(?:.* )?peak""", RegexOption.IGNORE_CASE)
    private const val MAX_POSITION = 999.0
    private val TOTAL = Regex("""(?:(?:grand |sub-?)?totals?|sum|average|avg\.?|mean|median|overall|combined)\b.*""", RegexOption.IGNORE_CASE)

    private class Value(val row: Int, val text: String, val number: Double, val unit: String, val hasPoint: Boolean, val threeDecimals: Boolean)

    /** @param rows cell text by column; total rows are recognized and left out. */
    fun describe(header: List<String>, rows: List<List<String>>): List<String> {
        val data = rows.filterNot { r -> r.firstOrNull { it.isNotEmpty() }?.let(TOTAL::matches) == true }
        val numeric = header.indices.associateWith { c -> values(data, c) }
        val amounts = header.indices.filter { c -> numeric[c] != null && isAmount(header[c], numeric.getValue(c)!!) }
        // Rows are named by their first column of distinct words, or of distinct years or ranks.
        val names = (header.indices.filter { numeric[it] == null } + header.indices.filter { numeric[it] != null && it !in amounts })
            .firstOrNull { c -> data.map { it.getOrElse(c) { "" } }.let { n -> n.all(String::isNotEmpty) && n.toSet().size == n.size } }
            ?: return emptyList()
        return amounts.mapNotNull { c ->
            val values = numeric.getValue(c)!!
            val high = values.maxOf { it.number }
            val low = values.minOf { it.number }
            if (high == low) return@mapNotNull null
            fun say(word: String, number: Double): String {
                val at = values.filter { it.number == number }
                val where = when (at.size) {
                    1, 2 -> at.joinToString(" and ") { data[it.row][names] }
                    else -> "${at.size} rows"
                }
                return "$word ${header[c]}: ${at.first().text}, ${where.trimEnd('.')}."
            }
            "${say("Highest", high)} ${say("Lowest", low)}"
        }.take(MAX_COLUMNS)
    }

    /** The column's numbers, or null when any value isn't one or the values can't be compared. */
    private fun values(rows: List<List<String>>, column: Int): List<Value>? {
        val out = rows.mapIndexedNotNull { i, r ->
            val text = r.getOrElse(column) { "" }
            if (MISSING.matches(text)) null else parse(i, text) ?: return null
        }
        if (out.size < MIN_VALUES || out.map { it.unit }.toSet().size > 1) return null
        // "1.234" beside "999" is probably one thousand, written the European way.
        if (out.any { it.threeDecimals } && out.any { !it.hasPoint }) return null
        return out
    }

    private fun parse(row: Int, text: String): Value? {
        val (sign, currency, innerSign, whole, decimals, suffix) = NUMBER.matchEntire(text)?.destructured ?: return null
        if (NOT_AMOUNT.matches(suffix.trim())) return null
        val size = (whole.replace(",", "") + decimals).toDoubleOrNull() ?: return null
        val negative = (sign.isNotEmpty() && sign != "+") || innerSign.isNotEmpty()
        return Value(row, text, if (negative) -size else size, currency.trim() + "|" + suffix.trim(), decimals.isNotEmpty(), decimals.length == 4)
    }

    private fun isAmount(heading: String, values: List<Value>): Boolean {
        if (heading.isEmpty() || NAMING_HEADING.matches(heading.trim())) return false
        val positions = PEAK_HEADING.matches(heading.trim()) && values.all { it.unit == "|" && !it.hasPoint && it.number in 1.0..MAX_POSITION }
        if (positions) return false
        val years = values.all { it.unit == "|" && !it.hasPoint && it.number in 1800.0..2100.0 && ',' !in it.text }
        return !years
    }
}
