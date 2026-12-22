package app.murmur.library

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import app.murmur.text.Chapter
import app.murmur.text.Document
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LibraryRestoreTest {
    private lateinit var root: File
    private lateinit var log: MockedStatic<Log>
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val prefs = HashMap<String, FakePrefs>()
    private lateinit var store: LibraryStore

    @Before fun setUp() {
        root = Files.createTempDirectory("library").toFile()
        log = mockStatic(Log::class.java)
        store = newStore()
    }

    @After fun tearDown() {
        scope.cancel()
        log.close()
        root.deleteRecursively()
    }

    private fun newStore(): LibraryStore {
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(root)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenAnswer { prefs.getOrPut(it.getArgument(0)) { FakePrefs() } }
        return LibraryStore(context, scope)
    }

    private fun doc(text: String) = Json.encodeToString(Document.serializer(), Document(text, chapters = listOf(Chapter(null, listOf(text)))))

    private fun meta(id: String, original: String? = null) =
        """{"id":"$id","title":"$id","source":"$id.pdf","kind":"pdf","addedAt":1,"segmentCount":999,"original":${original?.let { "\"$it\"" } ?: "null"}}"""

    private fun export(vararg entries: Pair<String, ByteArray>): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return ByteArrayInputStream(out.toByteArray())
    }

    private fun index(vararg metas: String) = "murmur-library.json" to "[${metas.joinToString(",")}]".toByteArray()
    private fun document(id: String, text: String) = "documents/$id.json" to doc(text).toByteArray()

    @Test fun restoresItemsWithProgressInRangeAndNoOriginalFile() = runBlocking {
        val added = store.importFrom(
            export(
                index(meta("a", original = "someone-elses.pdf"), meta("b")),
                document("a", "One. Two. Three."),
                document("b", "Only one."),
                "progress.json" to """{"a":2,"b":40}""".toByteArray(),
                "done.json" to """["b"]""".toByteArray(),
            ),
        )
        assertEquals(2, added)
        val a = store.meta("a")!!
        assertNull(a.original)
        assertEquals(3, a.segmentCount) // Counted again, not the 999 in the export.
        assertEquals(2, store.progressOf("a"))
        assertEquals(0, store.progressOf("b")) // 40 is past the end, so it isn't restored.
        assertTrue("b" in store.finished.value)
    }

    @Test fun skipsUnsafeIdsAndDocumentsThatCantBeRead() = runBlocking {
        val added = store.importFrom(
            export(
                index("""{"id":"../escape","title":"x","source":"x","kind":"text","addedAt":1,"segmentCount":1}""", meta("bad"), meta("good")),
                "documents/bad.json" to "not json".toByteArray(),
                document("good", "Fine."),
            ),
        )
        assertEquals(1, added)
        assertNotNull(store.meta("good"))
        assertNull(store.meta("bad"))
        assertFalse(File(root, "escape.json").exists())
        assertFalse(File(root, "library/bad.json").exists())
    }

    @Test fun repeatedEntriesAndIdsAreReadOnce() = runBlocking {
        // Java won't write two entries with one name, so the second is renamed in the bytes.
        val zip = export(index(meta("a"), meta("a")), document("a", "First."), document("z", "Second.")).readBytes()
        val patched = String(zip, Charsets.ISO_8859_1).replace("documents/z.json", "documents/a.json").toByteArray(Charsets.ISO_8859_1)
        val added = store.importFrom(ByteArrayInputStream(patched))
        assertEquals(1, added)
        assertEquals(1, store.docs.value.size)
        assertEquals("First.", store.load("a")!!.chapters.single().paragraphs.single())
    }

    @Test fun tooLargeExportLeavesTheLibraryAsItWas() = runBlocking {
        store.importFrom(export(index(meta("keep")), document("keep", "Kept.")))
        val huge = ByteArray(65 * 1024 * 1024) { ' '.code.toByte() }
        try {
            store.importFrom(export(index(meta("big")), "documents/big.json" to huge))
            fail("Expected the restore to be refused")
        } catch (e: IOException) {
            assertEquals("This library export is too large to restore", e.message)
        }
        assertEquals(listOf("keep"), store.docs.value.map { it.id })
        assertTrue(File(root, "library").listFiles()!!.none { it.isDirectory })
        // The index on disk is unchanged too.
        assertEquals(listOf("keep"), newStore().all().map { it.id })
    }

    @Test fun notAnExport() {
        val e = assertThrows(IOException::class.java) { runBlocking { store.importFrom(export("other.txt" to "x".toByteArray())) } }
        assertEquals("This isn't a Murmur library export", e.message)
    }

    @Test fun movingThePlaceWithoutListeningKeepsLastListened() = runBlocking {
        store.importFrom(export(index(meta("a")), document("a", "One. Two. Three.")))
        store.setProgress("a", 1, listened = true)
        val heard = store.lastListened.value.getValue("a")
        Thread.sleep(5)
        store.setProgress("a", 2, listened = false)
        assertEquals(2, store.progressOf("a"))
        assertEquals(heard, store.lastListened.value.getValue("a"))
    }

    @Test fun onlyListeningMovesADoneItemBackToReading() = runBlocking {
        store.importFrom(export(index(meta("a")), document("a", "One. Two. Three.")))
        store.setFinished("a", true)
        store.setProgress("a", 1, listened = false) // Scrolled back up after reaching the end.
        assertTrue("a" in store.finished.value)
        store.setProgress("a", 2, listened = true)
        assertFalse("a" in store.finished.value)
    }

    @Test fun anythingFromAWebAddressCanBeReloaded() {
        fun item(source: String, kind: String) = DocMeta("x", "x", source = source, kind = kind, addedAt = 1, segmentCount = 1)
        val pdf = item("https://example.com/paper.pdf", Importer.KIND_PDF)
        assertTrue(pdf.isWeb)
        assertEquals(ItemType.PDF, pdf.type)
        assertEquals(ItemType.WEB, item("https://example.com/notes.txt", Importer.KIND_TEXT).type)
        val file = item("http-notes.txt", Importer.KIND_TEXT)
        assertFalse(file.isWeb)
        assertEquals(ItemType.TEXT, file.type)
    }

    private class FakePrefs : SharedPreferences {
        val values = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = @Suppress("UNCHECKED_CAST") (values[key] as MutableSet<String>? ?: defValues)
        override fun getInt(key: String, defValue: Int) = values[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long) = values[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float) = values[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
        override fun contains(key: String) = key in values
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { values[key] = value }
            override fun putStringSet(key: String, value: MutableSet<String>?) = apply { values[key] = value }
            override fun putInt(key: String, value: Int) = apply { values[key] = value }
            override fun putLong(key: String, value: Long) = apply { values[key] = value }
            override fun putFloat(key: String, value: Float) = apply { values[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
            override fun remove(key: String) = apply { values.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }
}
