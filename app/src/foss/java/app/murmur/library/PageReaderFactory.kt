package app.murmur.library

import android.content.Context

/** The foss build has no text recognition, so scanned PDFs can't be read. */
fun pageReader(context: Context): PageReader? = null
