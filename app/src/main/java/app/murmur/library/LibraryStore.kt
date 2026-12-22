package app.murmur.library

import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.builtins.MapSerializer
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import app.murmur.text.Document
import app.murmur.text.SentenceSegmenter
import app.murmur.text.Snippet
import app.murmur.text.TextSearch
import app.murmur.web.UrlNormalizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

@Serializable
data class DocMeta(
    val id: String,
    val title: String,
    val author: String? = null,
    /** Where it came from: a URL, a file name, or "Shared text". */
    val source: String,
    val kind: String,
    val addedAt: Long,
    val segmentCount: Int,
    /** Duplicate-detection keys for web articles (shared address and canonical address). */
    val urlKeys: List<String> = emptyList(),
    val status: DocStatus = DocStatus.READY,
    /** Why a pending or failed import hasn't worked yet. */
    val error: String? = null,
    /** 0 when not counted yet. */
    val wordCount: Int = 0,
    /** The article looks cut off by a paywall or sign-in prompt. */
    val incomplete: Boolean = false,
    val siteName: String? = null,
    /** Has tables waiting to be summarized when the on-device model can run. */
    val pendingTables: Boolean = false,
    /** File name of the imported file (PDF, EPUB, HTML or image) in the originals folder, for Open original. */
    val original: String? = null,
    /** How it was added: one of the [Origin] values, or null for items added before this was recorded. */
    val via: String? = null,
    /** The name of the app it was shared from, when Android said which one. */
    val sharedFrom: String? = null,
) {
    /** Came from a web address, whatever its format (a linked PDF or text file too). It can be loaded again from there. */
    val isWeb: Boolean get() = isWebAddress(source)
    val type: ItemType get() = ItemType.of(kind, source)
    val hasSavedPdf: Boolean get() = kind == Importer.KIND_PDF && original != null
    val hasSavedImage: Boolean get() = kind == Importer.KIND_IMAGE && original != null
}

/** What an item is, for its icon, the Type filter and Details. */
enum class ItemType {
    WEB, PDF, EPUB, IMAGE, TEXT;

    companion object {
        fun of(kind: String, source: String): ItemType = when {
            kind == Importer.KIND_PDF -> PDF
            kind == Importer.KIND_EPUB -> EPUB
            kind == Importer.KIND_IMAGE -> IMAGE
            // A plain-text page is still a web page.
            kind == Importer.KIND_WEB || isWebAddress(source) -> WEB
            else -> TEXT
        }
    }
}

/** True for a web address; false for a file name, even one like "http-notes.txt". */
fun isWebAddress(source: String): Boolean = source.startsWith("http://") || source.startsWith("https://")

/** A library search result. [snippet] and [count] describe matches in the text, when searched. */
data class SearchHit(val meta: DocMeta, val titleMatch: Boolean, val snippet: Snippet?, val count: Int)

@Serializable
enum class DocStatus {
    READY,
    /** A link saved while offline; [ImportWorker] imports it when the network is back. */
    PENDING,
    /** A link that can't be imported, with the reason in [DocMeta.error]. */
    FAILED,
}

/**
 * File-based library: an index plus one JSON file per document. Books can be megabytes of
 * text, which is simpler to keep in files than in database rows. Reading progress (the
 * current segment index) lives in SharedPreferences because it changes every sentence.
 */
class LibraryStore(context: Context, private val scope: CoroutineScope) {
    private val dir = File(context.filesDir, "library").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    /** Imported PDFs and images, kept for Open original. Left out of cloud backup (size). */
    private val originals = File(context.filesDir, "originals")
    private val progressPrefs = context.getSharedPreferences("progress", Context.MODE_PRIVATE)
    private val finishedPrefs = context.getSharedPreferences("finished", Context.MODE_PRIVATE)
    private val listenedPrefs = context.getSharedPreferences("last_listened", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    /** Loaded documents kept for repeat searches; the GC may drop them. */
    private val searchCache = ConcurrentHashMap<String, SoftReference<Document>>()

    private val _docs = MutableStateFlow<List<DocMeta>>(emptyList())
    val docs: StateFlow<List<DocMeta>> = _docs.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val progress: StateFlow<Map<String, Int>> = _progress.asStateFlow()

    private val _finished = MutableStateFlow<Set<String>>(emptySet())
    /** Items listened to the end, or marked as done. */
    val finished: StateFlow<Set<String>> = _finished.asStateFlow()

    private val _lastListened = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** When each item was last listened to (milliseconds); missing for items not listened to since this was added. */
    val lastListened: StateFlow<Map<String, Long>> = _lastListened.asStateFlow()

    /** Index entries this version can't read (for example from a newer version); written back unchanged. */
    private var unreadableItems: List<JsonElement> = emptyList()

    init {
        scope.launch(Dispatchers.IO) {
            try {
                // A restore cut off by the process ending leaves its staging folder behind.
                // Restores wait for loading, so none is running yet.
                dir.listFiles { f -> f.isDirectory && f.name.startsWith(RESTORE_PREFIX) }?.forEach { it.deleteRecursively() }
                val list = readIndex()
                _docs.value = list.sortedByDescending { it.addedAt }
                _progress.value = list.associate { it.id to progressPrefs.getInt(it.id, 0) }
                _lastListened.value = list.mapNotNull { m -> listenedPrefs.getLong(m.id, 0L).takeIf { it > 0 }?.let { m.id to it } }.toMap()
                _finished.value = list.mapTo(mutableSetOf()) { it.id }.filterTo(mutableSetOf()) { finishedPrefs.getBoolean(it, false) }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't load the library", e)
            } finally {
                // Changes wait for this, so it must happen even if loading failed.
                loaded.complete(Unit)
            }
            backfill()
        }
    }

    /** Fills in fields added after a document was saved: URL keys and word counts. */
    private suspend fun backfill() {
        val missing = _docs.value.filter { it.status == DocStatus.READY && (it.wordCount == 0 || (it.isWeb && it.urlKeys.isEmpty())) }
        if (missing.isEmpty()) return
        val updates = missing.associate { meta ->
            val words = if (meta.wordCount == 0) load(meta.id)?.wordCount() ?: 0 else meta.wordCount
            val keys = if (meta.isWeb && meta.urlKeys.isEmpty()) listOf(UrlNormalizer.key(meta.source)) else meta.urlKeys
            meta.id to meta.copy(wordCount = words, urlKeys = keys)
        }
        mutex.withLock {
            val list = _docs.value.map { updates[it.id] ?: it }
            writeIndex(list)
            _docs.value = list
        }
    }

    suspend fun add(
        document: Document,
        source: String,
        kind: String,
        segmentCount: Int,
        urlKeys: List<String> = emptyList(),
    ): DocMeta = withContext(Dispatchers.IO) {
        // Changes build on the loaded list; one made before it loads would replace the library.
        loaded.await()
        mutex.withLock {
            val meta = DocMeta(
                id = UUID.randomUUID().toString(),
                title = document.title,
                author = document.author,
                source = source,
                kind = kind,
                addedAt = System.currentTimeMillis(),
                segmentCount = segmentCount,
            ).withDocument(document, urlKeys)
            writeAtomically(File(dir, "${meta.id}.json"), json.encodeToString(Document.serializer(), document))
            val list = listOf(meta) + _docs.value
            writeIndex(list)
            _docs.value = list
            meta
        }
    }

    /** Adds a link that couldn't be imported yet, so it can be retried later. */
    suspend fun addPending(title: String, url: String, urlKeys: List<String>, error: String?): DocMeta =
        withContext(Dispatchers.IO) {
            loaded.await()
            mutex.withLock {
                val meta = DocMeta(
                    id = UUID.randomUUID().toString(),
                    title = title,
                    source = url,
                    kind = Importer.KIND_WEB,
                    addedAt = System.currentTimeMillis(),
                    segmentCount = 0,
                    urlKeys = urlKeys,
                    status = DocStatus.PENDING,
                    error = error,
                )
                val list = listOf(meta) + _docs.value
                writeIndex(list)
                _docs.value = list
                meta
            }
        }

    /** Replaces a document's content in place, keeping its id, position in the list and added date. */
    suspend fun replace(id: String, document: Document, source: String, kind: String, segmentCount: Int, urlKeys: List<String>): DocMeta? =
        withContext(Dispatchers.IO) {
            loaded.await()
            mutex.withLock {
                val old = _docs.value.firstOrNull { it.id == id } ?: return@withContext null
                // Reload replaces the saved copy; a crash mid-write must leave the old one, not half a file.
                writeAtomically(File(dir, "$id.json"), json.encodeToString(Document.serializer(), document))
                searchCache.remove(id)
                val meta = old.copy(
                    title = document.title, author = document.author, source = source, kind = kind,
                    segmentCount = segmentCount, status = DocStatus.READY, error = null,
                ).withDocument(document, (old.urlKeys + urlKeys).distinct())
                val list = _docs.value.map { if (it.id == id) meta else it }
                writeIndex(list)
                _docs.value = list
                meta
            }
        }

    /** Updates the status of a pending or failed link. */
    suspend fun setStatus(id: String, status: DocStatus, error: String?) = withContext(Dispatchers.IO) {
        loaded.await()
        mutex.withLock {
            val list = _docs.value.map { if (it.id == id) it.copy(status = status, error = error) else it }
            writeIndex(list)
            _docs.value = list
        }
    }

    /** Records how item [id] was added, unless that's already known. */
    suspend fun setOrigin(id: String, via: String, sharedFrom: String?): DocMeta? = withContext(Dispatchers.IO) {
        loaded.await()
        mutex.withLock {
            val old = _docs.value.firstOrNull { it.id == id } ?: return@withContext null
            if (old.via != null) return@withContext old
            val meta = old.copy(via = via, sharedFrom = sharedFrom)
            val list = _docs.value.map { if (it.id == id) meta else it }
            writeIndex(list)
            _docs.value = list
            meta
        }
    }

    /** A web article (ready or pending) saved under any of [keys]. */
    suspend fun findByUrlKey(vararg keys: String): DocMeta? {
        loaded.await()
        return _docs.value.firstOrNull { meta -> keys.any { it in meta.urlKeys } }
    }

    private fun DocMeta.withDocument(document: Document, keys: List<String>) = copy(
        urlKeys = keys,
        wordCount = document.wordCount(),
        incomplete = document.incomplete,
        siteName = document.siteName,
        pendingTables = document.pendingTables.isNotEmpty(),
    )

    suspend fun load(id: String): Document? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(Document.serializer(), File(dir, "$id.json").readText()) }.getOrNull()
    }

    /**
     * Documents whose title, author or site matches [query], and with [fullText] also those whose
     * text does. Title matches come first; otherwise the library order is kept.
     */
    suspend fun search(query: String, fullText: Boolean): List<SearchHit> = withContext(Dispatchers.IO) {
        val folded = TextSearch.prepare(query) ?: return@withContext emptyList()
        loaded.await()
        val hits = ArrayList<SearchHit>()
        for (meta in _docs.value) {
            ensureActive()
            val titleMatch = listOfNotNull(meta.title, meta.author, meta.siteName).any { TextSearch.contains(it, folded) }
            if (!fullText || meta.status != DocStatus.READY) {
                if (titleMatch) hits += SearchHit(meta, true, null, 0)
                continue
            }
            val doc = searchCache[meta.id]?.get() ?: load(meta.id)?.also { searchCache[meta.id] = SoftReference(it) }
            val matches = doc?.let { TextSearch.find(it, query, limit = MAX_COUNTED_MATCHES) }.orEmpty()
            if (!titleMatch && matches.isEmpty()) continue
            val snippet = matches.firstOrNull()?.let { m ->
                TextSearch.snippet(doc!!.chapters[m.chapter].paragraphs[m.paragraph], m.start, m.end)
            }
            hits += SearchHit(meta, titleMatch, snippet, matches.size)
        }
        hits.sortedByDescending { it.titleMatch }
    }

    fun meta(id: String): DocMeta? = _docs.value.firstOrNull { it.id == id }

    /** Every item, once the library has loaded. */
    suspend fun all(): List<DocMeta> {
        loaded.await()
        return _docs.value
    }

    /** Stores [file] as the original of item [id], then deletes [file]. */
    suspend fun setOriginal(id: String, file: File): DocMeta? = withContext(Dispatchers.IO) {
        loaded.await()
        mutex.withLock {
            val old = _docs.value.firstOrNull { it.id == id } ?: return@withContext null
            originals.mkdirs()
            val name = id + "." + file.extension.ifBlank { "bin" }
            val target = File(originals, name)
            // Copied, not moved: a file moved from the cache would still count as cache storage.
            file.copyTo(target, overwrite = true)
            file.delete()
            val meta = old.copy(original = name)
            val list = _docs.value.map { if (it.id == id) meta else it }
            writeIndex(list)
            _docs.value = list
            meta
        }
    }

    /** The original file of [meta], if it was kept and still exists. */
    fun originalFile(meta: DocMeta): File? = meta.original?.let { File(originals, it) }?.takeIf { it.exists() }

    fun delete(id: String) {
        scope.launch(Dispatchers.IO) {
            loaded.await()
            mutex.withLock {
                File(dir, "$id.json").delete()
                _docs.value.firstOrNull { it.id == id }?.original?.let { File(originals, it).delete() }
                searchCache.remove(id)
                val list = _docs.value.filterNot { it.id == id }
                writeIndex(list)
                _docs.value = list
                progressPrefs.edit { remove(id) }
                _progress.update { it - id }
                finishedPrefs.edit { remove(id) }
                listenedPrefs.edit { remove(id) }
                _lastListened.update { it - id }
                _finished.update { it - id }
            }
        }
    }

    fun progressOf(id: String): Int = _progress.value[id] ?: progressPrefs.getInt(id, 0)

    /**
     * Saves where an item continues. [listened] is true only when this is speech being heard: it
     * updates Last listened. Seeking, reading silently, restores and text maintenance move the place
     * without changing listening history.
     */
    fun setProgress(id: String, segmentIndex: Int, listened: Boolean) {
        _progress.update { it + (id to segmentIndex) }
        progressPrefs.edit { putInt(id, segmentIndex) }
        if (listened) {
            val now = System.currentTimeMillis()
            _lastListened.update { it + (id to now) }
            listenedPrefs.edit { putLong(id, now) }
        }
        // Listening to a finished item again moves it back to Reading, keeping the new place. Moving
        // the place silently doesn't: scrolling back after reaching the end leaves it Done.
        if (listened && segmentIndex > 0 && id in _finished.value) markFinished(id, false)
    }

    /** Marks an item as done or not, starting it from the beginning next time either way. */
    fun setFinished(id: String, done: Boolean) {
        markFinished(id, done)
        if (_progress.value[id] != 0) {
            _progress.update { it + (id to 0) }
            progressPrefs.edit { putInt(id, 0) }
        }
    }

    private fun markFinished(id: String, done: Boolean) {
        _finished.update { if (done) it + id else it - id }
        finishedPrefs.edit { if (done) putBoolean(id, true) else remove(id) }
    }

    /**
     * Writes the whole library to [out] as a zip: the index, every saved document, and reading
     * progress and Done state. Pending and failed links are included as links.
     */
    suspend fun exportTo(out: java.io.OutputStream): Int = withContext(Dispatchers.IO) {
        loaded.await()
        val list = mutex.withLock { _docs.value }
        java.util.zip.ZipOutputStream(out).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            put(EXPORT_INDEX, json.encodeToString(ListSerializer(DocMeta.serializer()), list))
            for (meta in list) {
                val file = File(dir, "${meta.id}.json")
                if (file.exists()) {
                    zip.putNextEntry(java.util.zip.ZipEntry("documents/${meta.id}.json"))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            val progress = list.associate { it.id to progressOf(it.id) }.filterValues { it > 0 }
            put(EXPORT_PROGRESS, json.encodeToString(MapSerializer(String.serializer(), Int.serializer()), progress))
            put(EXPORT_FINISHED, json.encodeToString(ListSerializer(String.serializer()), list.map { it.id }.filter { it in _finished.value }))
        }
        list.size
    }

    /**
     * Adds the items in an exported library to this one, with their progress and Done state.
     * Items already here (same id, or the same web address) are skipped. Returns how many were added.
     *
     * The export is untrusted input. Documents are streamed to a staging folder under size limits
     * (so a huge or malicious file can't exhaust memory or storage), every item is checked before
     * anything is published, and the current library is only changed at the end: a restore that
     * fails or is interrupted leaves it as it was.
     */
    suspend fun importFrom(input: java.io.InputStream): Int = withContext(Dispatchers.IO) {
        loaded.await()
        val staging = File(dir, "$RESTORE_PREFIX${System.nanoTime()}").apply { mkdirs() }
        try {
            restore(input, staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun restore(input: java.io.InputStream, staging: File): Int {
        var index: ByteArray? = null
        var progressBytes: ByteArray? = null
        var finishedBytes: ByteArray? = null
        val staged = HashMap<String, File>()
        var total = 0L
        var count = 0
        java.util.zip.ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (++count > MAX_RESTORE_ENTRIES) throw IOException("This library export has too many files")
                val budget = MAX_RESTORE_BYTES - total
                // Only the files an export contains, each read once; repeats of a name are ignored.
                val name = e.name
                val small = minOf(MAX_RESTORE_SMALL_BYTES, budget)
                when {
                    name == EXPORT_INDEX && index == null -> index = zip.readLimited(small).also { total += it.size }
                    name == EXPORT_PROGRESS && progressBytes == null -> progressBytes = zip.readLimited(small).also { total += it.size }
                    name == EXPORT_FINISHED && finishedBytes == null -> finishedBytes = zip.readLimited(small).also { total += it.size }
                    EXPORT_DOCUMENT.matches(name) -> {
                        val id = name.removePrefix("documents/").removeSuffix(".json")
                        if (id !in staged) {
                            val file = File(staging, "$id.json")
                            total += zip.copyLimited(file, minOf(MAX_RESTORE_DOCUMENT_BYTES, budget))
                            staged[id] = file
                        }
                    }
                }
            }
        }

        val indexText = index?.toString(Charsets.UTF_8) ?: throw IOException("This isn't a Murmur library export")
        val array = runCatching { json.parseToJsonElement(indexText).jsonArray }
            .getOrElse { throw IOException("This library export can't be read") }
        // Decoded one at a time, so one damaged entry doesn't stop the rest.
        val incoming = array.mapNotNull { runCatching { json.decodeFromJsonElement(DocMeta.serializer(), it) }.getOrNull() }
        val progress = progressBytes?.let {
            runCatching { json.decodeFromString(MapSerializer(String.serializer(), Int.serializer()), it.toString(Charsets.UTF_8)) }.getOrNull()
        }.orEmpty()
        val finished = finishedBytes?.let {
            runCatching { json.decodeFromString(ListSerializer(String.serializer()), it.toString(Charsets.UTF_8)) }.getOrNull()
        }.orEmpty().toSet()

        // Check every item before changing anything.
        val seen = HashSet<String>()
        val candidates = incoming.mapNotNull { meta ->
            if (!RESTORE_ID.matches(meta.id) || !seen.add(meta.id)) return@mapNotNull null
            // Exports don't include original files, so an item can't refer to one here.
            val clean = meta.copy(original = null, wordCount = meta.wordCount.coerceAtLeast(0), segmentCount = 0)
            if (meta.status != DocStatus.READY) return@mapNotNull clean to null
            val file = staged[meta.id] ?: return@mapNotNull null
            val doc = runCatching { json.decodeFromString(Document.serializer(), file.readText()) }.getOrNull() ?: return@mapNotNull null
            // Counted again rather than trusted, so restored progress can be kept in range.
            clean.copy(segmentCount = SentenceSegmenter().segment(doc).size) to file
        }

        val added = mutex.withLock {
            val current = _docs.value
            val ids = current.mapTo(HashSet()) { it.id }
            val keys = current.flatMapTo(HashSet()) { it.urlKeys }
            val new = ArrayList<Pair<DocMeta, File?>>()
            for (candidate in candidates) {
                val meta = candidate.first
                // Also skips a second copy of the same web page within the export.
                if (meta.id in ids || meta.urlKeys.any { it in keys }) continue
                keys += meta.urlKeys
                new += candidate
            }
            val moved = ArrayList<File>()
            try {
                for ((meta, file) in new) {
                    if (file == null) continue
                    val target = File(dir, "${meta.id}.json")
                    if (!file.renameTo(target)) throw IOException("Couldn't save ${meta.title}")
                    moved += target
                }
                val list = (current + new.map { it.first }).sortedByDescending { it.addedAt }
                writeIndex(list)
                _docs.value = list
            } catch (e: Exception) {
                // Leave the library as it was.
                moved.forEach { it.delete() }
                throw e
            }
            new.map { it.first }
        }
        for (meta in added) {
            // Restored progress isn't listening now, so it doesn't change the Last listened order.
            progress[meta.id]?.takeIf { it in 0 until meta.segmentCount }?.let { setProgress(meta.id, it, listened = false) }
            if (meta.id in finished) markFinished(meta.id, true)
        }
        return added.size
    }

    /** Reads this zip entry whole, failing once it passes [limit] bytes. */
    private fun java.util.zip.ZipInputStream.readLimited(limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        copyLimitedTo(out, limit)
        return out.toByteArray()
    }

    /** Writes this zip entry to [file], failing once it passes [limit] bytes. Returns its size. */
    private fun java.util.zip.ZipInputStream.copyLimited(file: File, limit: Long): Long =
        file.outputStream().buffered().use { copyLimitedTo(it, limit) }

    private fun java.util.zip.ZipInputStream.copyLimitedTo(out: java.io.OutputStream, limit: Long): Long {
        val buf = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val n = read(buf)
            if (n < 0) return size
            size += n
            if (size > limit) throw IOException(TOO_LARGE)
            out.write(buf, 0, n)
        }
    }

    /**
     * Reads the index without ever losing it. Entries are decoded one at a time, so one this
     * version can't read doesn't drop the rest; those are kept and written back as they were.
     * If the file can't be parsed at all (cut off by a crash), it's kept aside and the library is
     * rebuilt from the saved documents, rather than starting empty and saving that over it.
     */
    private fun readIndex(): List<DocMeta> {
        if (!indexFile.exists()) return emptyList()
        val array = runCatching { json.parseToJsonElement(indexFile.readText()).jsonArray }.getOrNull()
        if (array != null) {
            val items = ArrayList<DocMeta>()
            val unreadable = ArrayList<JsonElement>()
            for (element in array) {
                runCatching { json.decodeFromJsonElement(DocMeta.serializer(), element) }
                    .onSuccess { items += it }
                    .onFailure { unreadable += element }
            }
            if (unreadable.isNotEmpty()) Log.w(TAG, "Keeping ${unreadable.size} library entries this version can't read")
            unreadableItems = unreadable
            return items
        }
        Log.w(TAG, "The library index can't be read; rebuilding it from the saved documents")
        runCatching { indexFile.copyTo(File(dir, "index.json.unreadable-${System.currentTimeMillis()}"), overwrite = true) }
        val rebuilt = dir.listFiles { f -> f.name.endsWith(".json") && f.name != indexFile.name }.orEmpty().mapNotNull { f ->
            val doc = runCatching { json.decodeFromString(Document.serializer(), f.readText()) }.getOrNull() ?: return@mapNotNull null
            DocMeta(
                id = f.name.removeSuffix(".json"),
                title = doc.title,
                author = doc.author,
                source = doc.url ?: "Recovered",
                kind = if (doc.url != null) Importer.KIND_WEB else Importer.KIND_TEXT,
                addedAt = f.lastModified(),
                segmentCount = SentenceSegmenter().segment(doc).size,
            ).withDocument(doc, listOfNotNull(doc.url?.let { UrlNormalizer.key(it) }))
        }.sortedByDescending { it.addedAt }
        if (rebuilt.isNotEmpty()) writeIndex(rebuilt)
        return rebuilt
    }

    private fun writeIndex(list: List<DocMeta>) {
        val entries = json.encodeToJsonElement(ListSerializer(DocMeta.serializer()), list).jsonArray
        writeAtomically(indexFile, JsonArray(entries + unreadableItems).toString())
    }

    /** Writes a temp file and renames it over [file], so a crash leaves either the old or the new file. */
    private fun writeAtomically(file: File, text: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("Couldn't save ${file.name}")
        }
    }

    companion object {
        private const val TAG = "LibraryStore"
        private const val EXPORT_INDEX = "murmur-library.json"
        private const val EXPORT_PROGRESS = "progress.json"
        private const val EXPORT_FINISHED = "done.json"
        private val EXPORT_DOCUMENT = Regex("""documents/[A-Za-z0-9-]{1,64}\.json""")
        /** Item ids become file names, so only plain ids are restored. */
        private val RESTORE_ID = Regex("""[A-Za-z0-9-]{1,64}""")
        private const val RESTORE_PREFIX = "restore-"
        private const val TOO_LARGE = "This library export is too large to restore"
        /** The index, progress or Done list. */
        private const val MAX_RESTORE_SMALL_BYTES = 32L * 1024 * 1024
        private const val MAX_RESTORE_DOCUMENT_BYTES = 64L * 1024 * 1024
        /** Everything in the export, expanded. */
        private const val MAX_RESTORE_BYTES = 1024L * 1024 * 1024
        private const val MAX_RESTORE_ENTRIES = 50_000
        /** Match counts above this show as "100+". */
        const val MAX_COUNTED_MATCHES = 100
    }
}
