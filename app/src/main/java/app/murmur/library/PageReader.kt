package app.murmur.library

import android.graphics.Bitmap
import app.murmur.text.OcrLine

/** Reads the text in a picture of a page, for images and scanned PDFs. Only the play build has one. */
interface PageReader {
    /** The page's lines with their positions, block by block. Call off the main thread. */
    fun read(page: Bitmap): List<OcrLine>
}
