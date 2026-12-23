package app.murmur.text

/**
 * Decides which pages of a PDF are scans. A scan can still have a little text of its own, such as
 * a scanning app's stamp, a library's download notice or a page number, so the text alone isn't
 * enough: a large image with little text beside it also counts.
 */
object ScannedPages {
    /** A page with fewer letters and digits than this has no text worth keeping. */
    const val MIN_PAGE_CHARS = 20
    /** Stamps and download notices are shorter than this; a page of ordinary text is longer. */
    const val MAX_STAMP_CHARS = 300
    /** Share of the page covered by images from which it may be a scan. */
    const val MIN_IMAGE_SHARE = 0.5f

    enum class Kind {
        /** Read from its text. */
        TEXT,
        /** No text to speak of: only text recognition can read it. */
        BLANK,
        /** Mostly image with a little text: a stamped scan, or a photo with a caption. */
        MOSTLY_IMAGE,
    }

    fun kind(text: String, imageShare: Float): Kind {
        val chars = chars(text)
        return when {
            chars < MIN_PAGE_CHARS -> Kind.BLANK
            chars < MAX_STAMP_CHARS && imageShare >= MIN_IMAGE_SHARE -> Kind.MOSTLY_IMAGE
            else -> Kind.TEXT
        }
    }

    /**
     * Whether [recognized] replaces the page's own [text]. The whole page is recognized, its own
     * text included, so one or the other is read, never both. A photo with a caption gives little
     * more than the caption, which is more accurate as it is.
     */
    fun prefersRecognized(text: String, recognized: List<OcrLine>): Boolean {
        val own = chars(text)
        return own < MIN_PAGE_CHARS || recognized.sumOf { chars(it.text) } >= own * 2
    }

    private fun chars(text: String) = text.count { it.isLetterOrDigit() }
}
