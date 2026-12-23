package app.murmur.voices

import app.murmur.audio.Pcm
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceCatalogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun bundledCatalogParses() {
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val catalog = VoiceCatalog.parse(File(root, "app/src/main/assets/voices.json").readText())
        assertTrue(catalog.voices.size >= 3)
        assertEquals(catalog.voices.size, catalog.voices.map { it.id }.toSet().size)
        catalog.voices.forEach { v ->
            assertTrue(v.url.startsWith("https://"))
            assertTrue(v.url.endsWith(".tar.bz2"))
            // Every download is checked against a known digest before it's unpacked.
            assertTrue("${v.id} has no SHA-256", v.sha256?.matches(Regex("[0-9a-f]{64}")) == true)
            assertTrue(v.defaultSpeaker == 0 || v.speakers.isEmpty() || v.defaultSpeaker < v.speakers.size)
            assertTrue("${v.id} has unknown quality '${v.quality}'", v.qualityRank > 0)
            val genders = listOfNotNull(v.gender) + v.speakers.mapNotNull { it.gender }
            assertTrue("${v.id} has an unknown gender", genders.all { it == "female" || it == "male" })
            assertTrue("${v.id} has no gender", v.speakers.isNotEmpty() || v.gender != null)
            v.licenseUrl?.let { assertTrue("${v.id} licenseUrl must be https", it.startsWith("https://")) }
            v.modelCardUrl?.let { assertTrue("${v.id} modelCardUrl must be https", it.startsWith("https://")) }
            v.minRamMb?.let { assertTrue("${v.id} minRamMb must be positive", it > 0) }
            if (v.license.contains("non-commercial", ignoreCase = true) || v.license.contains("-NC", ignoreCase = true)) {
                assertTrue("${v.id} should set nonCommercial=true", v.nonCommercial)
            }
            v.speakers.forEach { s -> s.language?.let { assertTrue("${v.id}/${s.name}: $it", it in v.languages) } }
        }
        assertEquals(EngineType.KOKORO, catalog.voices.first().engine)
    }

    @Test fun discoversVoiceFiles() {
        val dir = tmp.newFolder("v")
        assertNull(VoiceFiles.discover(dir))
        File(dir, "model.onnx").writeText("x")
        File(dir, "model.int8.onnx").writeText("x")
        File(dir, "tokens.txt").writeText("x")
        File(dir, "espeak-ng-data").mkdir()
        File(dir, "lexicon-us-en.txt").writeText("x")
        val f = VoiceFiles.discover(dir)!!
        assertEquals("model.int8.onnx", f.model.name)
        assertNotNull(f.espeakData)
        assertNull(f.voicesBin)
        assertEquals(1, f.lexicons.size)
    }

    private fun voice(dir: File, marker: String) = dir.apply {
        mkdirs()
        File(this, "model.onnx").writeText(marker)
        File(this, "tokens.txt").writeText("x")
    }

    @Test fun replacingAVoiceSwapsInTheNewOne() {
        val dest = voice(File(tmp.root, "voices/v"), "old")
        VoicePackInstall.replace(voice(File(tmp.root, "voices/v.tmp"), "new"), dest)
        assertEquals("new", File(dest, "model.onnx").readText())
        // Nothing is left beside it.
        assertEquals(listOf("v"), File(tmp.root, "voices").list()!!.toList())
    }

    @Test fun anIncompleteDownloadNeverReplacesTheInstalledVoice() {
        val dest = voice(File(tmp.root, "voices/v"), "old")
        val broken = File(tmp.root, "voices/v.tmp").apply { mkdirs(); File(this, "model.onnx").writeText("new") }
        org.junit.Assert.assertThrows(java.io.IOException::class.java) { VoicePackInstall.replace(broken, dest) }
        assertEquals("old", File(dest, "model.onnx").readText())
    }

    @Test fun pcmConversion() {
        val bytes = Pcm.floatToPcm16(floatArrayOf(0f, 1f, -1f, 2f))
        assertArrayEquals(byteArrayOf(0, 0, 0xff.toByte(), 0x7f, 0x01, 0x80.toByte(), 0xff.toByte(), 0x7f), bytes)
    }

    @Test fun trimsSilence() {
        val s = FloatArray(1000) + floatArrayOf(0.5f, 0.5f) + FloatArray(1000)
        val t = Pcm.trimSilence(s, sampleRate = 1000, keepMs = 10)
        assertEquals(22, t.size)
    }
}
