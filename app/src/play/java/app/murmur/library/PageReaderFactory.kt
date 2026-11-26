package app.murmur.library

import android.content.Context

/** The play build reads scanned PDFs with ML Kit text recognition. */
fun pageReader(context: Context): PageReader? = MlKitPageReader()
