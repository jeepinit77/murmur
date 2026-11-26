package app.murmur.library

import android.graphics.Bitmap

/** Reads the text in a picture of a page, for scanned PDFs. Only the play build has one. */
interface PageReader {
    /** The page's text, lines separated by "\n" and blocks by a blank line. Call off the main thread. */
    fun read(page: Bitmap): String
}
