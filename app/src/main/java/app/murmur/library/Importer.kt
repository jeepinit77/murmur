package app.murmur.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.net.Uri
import android.provider.OpenableColumns
import app.murmur.text.Document
import app.murmur.text.EpubParser
import app.murmur.settings.Settings
import app.murmur.text.HtmlText
import app.murmur.text.PdfTextCleaner
import app.murmur.text.PlainText
import app.murmur.text.OcrLayout
import app.murmur.text.OcrLine
import app.murmur.text.ScannedPages
import app.murmur.web.CodeMode
import app.murmur.web.TableAi
import app.murmur.web.TableMode
import app.murmur.web.TableSummaries
import app.murmur.web.TableSummarizer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.File
import java.io.IOException
import java.io.InputStream

data class Imported(
    val document: Document,
    val source: String,
    val kind: String,
    /** A copy of the imported file (PDF, EPUB, HTML or image) for Open original; the library keeps it. */
    val original: File? = null,
)

class ImportException(
    message: String,
    /** Worth trying again later: no network, a timeout, or a temporary server error. */
    val retryable: Boolean = false,
    /** The site wants the user to sign in (HTTP 401/403). */
    val needsSignIn: Boolean = false,
    val httpStatus: Int? = null,
) : IOException(message)

/**
 * Converts anything the user shares or opens into a [Document]. Tables follow the Tables setting
 * in every format that keeps them (pasted Markdown, HTML, EPUB); [tableAi] summarizes them.
 */
class Importer(
    private val context: Context,
    private val settings: Settings,
    private val tableAi: TableAi? = null,
    /** Reads scanned pages; null in builds without text recognition. */
    private val pageReader: PageReader? = null,
) {

    @Volatile private var pdfBoxReady = false

    /** Shared or pasted text. Links are handled by [Imports.link] before this is called. */
    suspend fun fromText(text: String, subject: String? = null): Imported {
        val doc = withTables { mode, tables, code -> PlainText.toDocument(text, subject, mode, tables, code) }
        if (doc.isEmpty) throw ImportException("Nothing to read")
        return Imported(doc, "Shared text", KIND_TEXT)
    }

    suspend fun fromHtml(html: String, subject: String?): Imported {
        val doc = withTables { mode, tables, code -> HtmlText.toDocument(Jsoup.parse(html).body(), subject, mode, tables, code) }
        if (doc.isEmpty) throw ImportException("Nothing to read")
        return Imported(doc, "Shared text", KIND_TEXT)
    }

    /**
     * Runs [parse] off the main thread with the Tables and Code blocks settings, summarizing tables
     * when that's chosen and possible.
     */
    private suspend fun withTables(parse: (TableMode, TableSummarizer, CodeMode) -> Document): Document {
        val options = settings.extractOptions()
        return TableSummaries.extract(options, tableAi, defer = { doc, later -> doc.copy(pendingTables = later) }) { tables ->
            withContext(Dispatchers.Default) { parse(options.tables, tables, options.code) }
        }
    }

    /** @param onStage short progress text, such as which scanned page is being recognized. */
    suspend fun fromUri(
        uri: Uri,
        mimeHint: String? = null,
        nameHint: String? = null,
        onStage: (String) -> Unit = {},
    ): Imported = withContext(Dispatchers.IO) {
        try {
            importUri(uri, mimeHint, nameHint, onStage)
        } catch (e: OutOfMemoryError) {
            throw ImportException("This file is too large to import")
        }
    }

    private suspend fun importUri(uri: Uri, mimeHint: String?, nameHint: String?, onStage: (String) -> Unit): Imported {
        val resolver = context.contentResolver
        val mime = mimeHint?.takeIf { it != "*/*" } ?: resolver.getType(uri).orEmpty()
        val name = nameHint ?: displayName(uri) ?: uri.lastPathSegment ?: "Document"
        val lower = name.lowercase()
        fun open(): InputStream = resolver.openInputStream(uri) ?: throw ImportException("Can't open $name")
        fun copyTo(file: File) = open().use { input -> file.outputStream().use { input.copyTo(it) } }
        return when {
            // Books and PDFs are parsed from a file of their own, not held in memory whole.
            mime == "application/pdf" || lower.endsWith(".pdf") ->
                keepingFile(".pdf", ::copyTo) { Imported(extractPdf(it, name, onStage), name, KIND_PDF, original = it) }
            mime.startsWith("image/") || IMAGE_EXTENSIONS.any { lower.endsWith(it) } -> {
                val reader = pageReader ?: throw ImportException("Reading text in images isn't available in this version of Murmur")
                val ext = IMAGE_EXTENSIONS.firstOrNull { lower.endsWith(it) } ?: ".${mime.substringAfter('/').ifBlank { "jpg" }}"
                keepingFile(ext, ::copyTo) { Imported(readImage(it, name, reader), name, KIND_IMAGE, original = it) }
            }
            mime == "application/epub+zip" || lower.endsWith(".epub") -> keepingFile(".epub", ::copyTo) { file ->
                val doc = withTables { mode, tables, code -> EpubParser.parse(file, mode, tables, code) }
                if (doc.isEmpty) throw ImportException("This book has no readable text (it may be DRM-protected)")
                Imported(doc, name, KIND_EPUB, original = file)
            }
            mime == "text/html" || lower.endsWith(".html") || lower.endsWith(".htm") -> {
                val bytes = open().use { readCapped(it, name) }
                keepingFile(".html", { it.writeBytes(bytes) }) { file ->
                    fromHtml(decodeText(bytes, html = true), name.substringBeforeLast('.')).copy(source = name, original = file)
                }
            }
            else -> {
                val text = decodeText(open().use { readCapped(it, name) }, html = false)
                val doc = withTables { mode, tables, code -> PlainText.toDocument(text, name.substringBeforeLast('.'), mode, tables, code) }
                if (doc.isEmpty) throw ImportException("Nothing to read in $name")
                Imported(doc, name, KIND_TEXT)
            }
        }
    }

    /** Reads a downloaded PDF; used for links that point at PDF files. */
    suspend fun readPdf(bytes: ByteArray, name: String, onStage: (String) -> Unit = {}): Document = withContext(Dispatchers.IO) {
        try {
            withTempFile(".pdf", { it.writeBytes(bytes) }) { extractPdf(it, name, onStage) }
        } catch (e: OutOfMemoryError) {
            throw ImportException("This PDF is too large to import")
        }
    }

    /** Re-extracts a local PDF from the library without making a second copy. */
    internal suspend fun readSavedPdf(file: File, name: String, onStage: (String) -> Unit = {}): Document = withContext(Dispatchers.IO) {
        try {
            extractPdf(file, name, onStage)
        } catch (e: OutOfMemoryError) {
            throw ImportException("This PDF is too large to import")
        }
    }

    private suspend fun extractPdf(file: File, name: String, onStage: (String) -> Unit): Document {
        if (!pdfBoxReady) {
            PDFBoxResourceLoader.init(context)
            pdfBoxReady = true
        }
        // Temp files rather than memory for the parsed PDF, so large PDFs don't run out of memory.
        val loaded = try {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            throw ImportException("This PDF is password-protected")
        } catch (e: IOException) {
            throw ImportException("This PDF can't be read. It may be damaged.")
        }
        loaded.use { pdf ->
            val stripper = PageTextStripper().apply {
                sortByPosition = true
                // Keep PDFBox's spacing and indentation cues distinct from hard line wraps.
                paragraphStart = "\n"
            }
            val kinds = ArrayList<ScannedPages.Kind>()
            val pages = (1..pdf.numberOfPages).map { page ->
                currentCoroutineContext().ensureActive()
                stripper.startPage = page
                stripper.endPage = page
                stripper.getText(pdf).also { kinds += ScannedPages.kind(it, stripper.imageShare) }
            }
            val recognized = if (pageReader != null) {
                recognizeScans(file, kinds, pageReader, onStage)?.filter { (i, lines) -> ScannedPages.prefersRecognized(pages[i], lines) }
            } else {
                emptyMap()
            }
            // Null when the pages couldn't be drawn for text recognition (an encrypted PDF, for example).
            val unreadableScans = recognized == null
            val title = pdf.documentInformation?.title?.trim()
                ?.takeUnless { it.isEmpty() || it.startsWith("Microsoft Word - ", ignoreCase = true) }
                ?: name.substringBeforeLast('.')
            val doc = if (recognized.isNullOrEmpty()) {
                PdfTextCleaner.clean(title, pages)
            } else {
                withTables { mode, tables, _ ->
                    val text = pages.mapIndexed { i, page -> recognized[i]?.let { OcrLayout.text(it, mode, tables) } ?: page }
                    PdfTextCleaner.clean(title, text)
                }
            }
            if (doc.isEmpty) {
                throw ImportException(
                    when {
                        pageReader == null -> "This PDF has no text layer (it may be a scan)"
                        unreadableScans -> "The scanned pages in this PDF can't be read"
                        else -> "No text found in this PDF"
                    },
                )
            }
            return doc.copy(author = pdf.documentInformation?.author?.takeIf { it.isNotBlank() })
        }
    }

    /**
     * Recognizes the text of the pages that need it. Pages with a little text of their own
     * ([ScannedPages.Kind.MOSTLY_IMAGE]) can be photos in a digital PDF, so unless most of the PDF
     * looks scanned, they never make the import fail: they keep the text they have.
     */
    private suspend fun recognizeScans(
        file: File,
        kinds: List<ScannedPages.Kind>,
        reader: PageReader,
        onStage: (String) -> Unit,
    ): Map<Int, List<OcrLine>>? {
        val blank = kinds.indices.filter { kinds[it] == ScannedPages.Kind.BLANK }
        val scans = kinds.indices.filter { kinds[it] != ScannedPages.Kind.TEXT }
        if (scans.isEmpty()) return emptyMap()
        val mostlyScanned = scans.size * 2 >= kinds.size
        val indices = if (scans.size > MAX_SCANNED_PAGES && !mostlyScanned) blank else scans
        val required = if (mostlyScanned) scans else blank
        return recognizePages(file, indices, required.toSet(), reader, onStage)
    }

    /**
     * Reads pages [indices] by drawing each page and recognizing the text in it, for scanned PDFs
     * (or scanned pages in an otherwise digital PDF). Returns each page's lines by page index.
     * Pages that can't be recognized are left out, unless they're [required]. Stops between pages
     * when the import is canceled.
     */
    private suspend fun recognizePages(
        file: File,
        indices: List<Int>,
        required: Set<Int>,
        reader: PageReader,
        onStage: (String) -> Unit,
    ): Map<Int, List<OcrLine>>? {
        if (indices.size > MAX_SCANNED_PAGES) {
            throw ImportException("This scanned PDF has too many pages to read (over $MAX_SCANNED_PAGES)")
        }
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(fd)
        } catch (e: Exception) {
            fd.close()
            return null // Encrypted or unusual PDFs: keep whatever text was found.
        }
        val out = HashMap<Int, List<OcrLine>>()
        renderer.use {
            for ((n, i) in indices.withIndex()) {
                if (i >= renderer.pageCount) break
                currentCoroutineContext().ensureActive()
                onStage("Recognizing text: page ${n + 1} of ${indices.size}")
                renderer.openPage(i).use { page ->
                    // About 200 dpi for a letter-size page: clear enough for small print.
                    val scale = (OCR_WIDTH_PX.toFloat() / page.width).coerceAtMost(4f)
                    val bitmap = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out[i] = reader.read(bitmap)
                    } catch (e: ImportException) {
                        if (i in required) throw e
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
        return out
    }

    /** Recognizes the text in a saved image again, for Refresh image text. */
    internal suspend fun readSavedImage(file: File, name: String): Document = withContext(Dispatchers.IO) {
        val reader = pageReader ?: throw ImportException("Reading text in images isn't available in this version of Murmur")
        try {
            readImage(file, name, reader)
        } catch (e: OutOfMemoryError) {
            throw ImportException("This image is too large to read")
        }
    }

    /** Recognizes the text in a photo or screenshot. */
    private suspend fun readImage(file: File, name: String, reader: PageReader): Document {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                // ML Kit needs a bitmap it can read; large photos are scaled down to save memory.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                var sample = 1
                while (longest / sample > MAX_IMAGE_PX) sample *= 2
                if (sample > 1) decoder.setTargetSampleSize(sample)
            }
        } catch (e: Exception) {
            throw ImportException("Can't open this image")
        }
        val lines = try {
            reader.read(bitmap)
        } finally {
            bitmap.recycle()
        }
        val doc = withTables { mode, tables, _ -> PdfTextCleaner.clean(name.substringBeforeLast('.'), listOf(OcrLayout.text(lines, mode, tables))) }
        if (doc.isEmpty) throw ImportException("No text found in this image")
        return doc
    }

    /**
     * Like [withTempFile], but the file is kept when [use] succeeds, for the library to store as
     * the original. It's deleted if the import fails.
     */
    private inline fun <T> keepingFile(suffix: String, fill: (File) -> Unit, use: (File) -> T): T {
        val file = File.createTempFile("import-", suffix, context.cacheDir)
        try {
            fill(file)
            return use(file)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /** True when images can be imported (the build has text recognition). */
    val readsImages: Boolean get() = pageReader != null

    /** A file of its own in the cache, deleted afterward; concurrent imports never share one. */
    private inline fun <T> withTempFile(suffix: String, fill: (File) -> Unit, use: (File) -> T): T {
        val file = File.createTempFile("import-", suffix, context.cacheDir)
        try {
            fill(file)
            return use(file)
        } finally {
            file.delete()
        }
    }

    /**
     * Decodes a text or HTML file: a byte-order mark first (UTF-8, or UTF-16 from Windows Notepad),
     * then an HTML charset declaration, then UTF-8 if the bytes are valid UTF-8, otherwise
     * Windows-1252, the usual encoding of older Western text files.
     */
    private fun decodeText(bytes: ByteArray, html: Boolean): String {
        fun startsWith(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
        when {
            startsWith(0xEF, 0xBB, 0xBF) -> return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            startsWith(0xFF, 0xFE) -> return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            startsWith(0xFE, 0xFF) -> return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (html) {
            val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
            Regex("""<meta[^>]+charset=["']?([\w-]+)""", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
                ?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
                ?.let { return String(bytes, it) }
        }
        val utf8 = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return runCatching { utf8.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
            .getOrElse { String(bytes, java.nio.charset.Charset.forName("windows-1252")) }
    }

    /** Reads a text or HTML file, refusing ones too large to hold as text. */
    private fun readCapped(input: InputStream, name: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_TEXT_BYTES) throw ImportException("$name is too large to import (over ${MAX_TEXT_BYTES / 1_000_000} MB)")
        }
        return out.toByteArray()
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        /** Larger text files are refused rather than risking running out of memory. */
        private const val MAX_TEXT_BYTES = 20_000_000
        /** Each scanned page takes about a second to read. */
        private const val MAX_SCANNED_PAGES = 500
        private const val OCR_WIDTH_PX = 1700
        const val KIND_TEXT = "text"
        const val KIND_WEB = "web"
        const val KIND_PDF = "pdf"
        const val KIND_EPUB = "epub"
        const val KIND_IMAGE = "image"
        private val IMAGE_EXTENSIONS = listOf(".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif", ".gif", ".bmp")
        /** Longest side of an image for text recognition; larger photos are scaled down. */
        private const val MAX_IMAGE_PX = 3000
    }
}
