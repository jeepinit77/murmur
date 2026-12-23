package app.murmur.playback

import android.media.AudioManager.AUDIOFOCUS_GAIN
import android.media.AudioManager.AUDIOFOCUS_LOSS
import android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
import android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
import android.media.AudioTrack
import android.util.Log
import app.murmur.library.DocMeta
import app.murmur.library.LibraryStore
import app.murmur.settings.Settings
import app.murmur.text.Chapter
import app.murmur.text.Document
import app.murmur.voice.Audio
import app.murmur.voice.PcmVoiceSource
import app.murmur.voice.PlayingVoiceSource
import app.murmur.voice.Voice
import app.murmur.voice.VoiceSource
import app.murmur.voice.VoiceSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderTest {
    private val requests = mutableListOf<(Int) -> Unit>()
    private var releases = 0
    private var denied = false
    private val focus = PlaybackFocus { _, callback ->
        requests += callback
        if (denied) null else AutoCloseable { releases++ }
    }
    private val library = mock(LibraryStore::class.java)
    private val spoken = mutableListOf<String>()
    private val finished = Channel<Unit>(Channel.UNLIMITED)
    private val speaker = object : PlayingVoiceSource by mock(PlayingVoiceSource::class.java) {
        override suspend fun speak(voice: Voice, text: String, speed: Float, onStart: () -> Unit) {
            spoken += text
            onStart()
            finished.receive()
        }
    }
    private lateinit var reader: Reader
    private val state get() = reader.state.value
    private fun article(text: String) = Document(text, chapters = listOf(Chapter(null, listOf(text))))

    private fun TestScope.createReader(source: VoiceSource, output: AudioTrack? = null): Reader {
        val settings = mock(Settings::class.java)
        `when`(settings.speed).thenReturn(MutableStateFlow(1f))
        `when`(settings.voice).thenReturn(MutableStateFlow("test"))
        `when`(settings.paragraphPauseMs).thenReturn(MutableStateFlow(0))
        val voices = mock(VoiceSources::class.java)
        val voice = mock(Voice::class.java)
        `when`(voices.resolve()).thenReturn(voice)
        `when`(voices.sourceOf(voice)).thenReturn(source)
        val meta = mock(DocMeta::class.java)
        `when`(library.meta("a")).thenReturn(meta)
        return Reader(focus, backgroundScope, voices, settings, library, { _, _ -> checkNotNull(output) }) { currentTime }
    }

    private fun checkPlayback(block: suspend TestScope.() -> Unit) = runTest {
        mockStatic(Log::class.java).use {
            reader = createReader(speaker)
            reader.open("a", article("Alpha."), autoplay = true)
            runCurrent()
            assertTrue(state.isPlaying)
            block()
        }
    }

    @Test fun repeatedLossAndGainResumeOnceWithoutRequestingFocusAgain() = checkPlayback {
        denied = true // A second request would be refused in the background.
        val event = requests.single()
        event(AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        advanceTimeBy(1_000)
        event(AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(0L, state.interruptedAt)
        assertFalse(state.isPlaying)
        assertEquals(0, releases)
        event(AUDIOFOCUS_GAIN)
        event(AUDIOFOCUS_GAIN)
        reader.play()
        runCurrent()
        assertEquals(1, requests.size)
        assertEquals(2, spoken.size)
        assertTrue(state.isPlaying)
    }

    @Test fun duckableSoundKeepsTheSamePcmStreamAndRestoresVolume() = runTest(timeout = 15.seconds) {
        val output = mock(AudioTrack::class.java)
        val released = CompletableDeferred<Unit>()
        doAnswer { released.complete(Unit); null }.`when`(output).release()
        `when`(output.write(any(FloatArray::class.java), anyInt(), anyInt(), anyInt()))
            .thenAnswer { it.getArgument<Int>(2) }
        val pcm = object : PcmVoiceSource by mock(PcmVoiceSource::class.java) {
            override suspend fun synthesize(voice: Voice, text: String, speed: Float) =
                Audio(FloatArray(1600) { 0.1f }, 16000)
        }
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            mockStatic(Log::class.java).use {
                reader = createReader(pcm, output)
                reader.open("a", article("Alpha."), autoplay = true)
                reader.state.first { it.isPlaying || it.error != null }
                assertNull(state.error)
                val event = requests.single()
                event(AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
                assertTrue(state.isPlaying)
                verify(output).setVolume(0.25f)
                event(AUDIOFOCUS_GAIN)
                verify(output).setVolume(1f)
                verify(output, never()).pause()
                verify(output).play()
                reader.pause()
                released.await()
                verify(output).release()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun shortSentencesAreSynthesizedHalfAMinuteAheadWithTheirPauses() = runTest(timeout = 15.seconds) {
        val output = mock(AudioTrack::class.java)
        val released = CompletableDeferred<Unit>()
        doAnswer { released.complete(Unit); null }.`when`(output).release()
        val firstWrite = CompletableDeferred<Int>()
        val unblock = CountDownLatch(1)
        `when`(output.write(any(FloatArray::class.java), anyInt(), anyInt(), anyInt())).thenAnswer {
            firstWrite.complete(it.getArgument<FloatArray>(0).size)
            unblock.await() // The first sentence is still playing.
            it.getArgument<Int>(2)
        }
        val synthesized = AtomicInteger()
        val pcm = object : PcmVoiceSource by mock(PcmVoiceSource::class.java) {
            override suspend fun synthesize(voice: Voice, text: String, speed: Float): Audio {
                synthesized.incrementAndGet()
                return Audio(FloatArray(16000) { 0.1f }, 16000)
            }
        }
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            mockStatic(Log::class.java).use {
                reader = createReader(pcm, output)
                reader.open("a", article("Hello there. ".repeat(100).trim()), autoplay = true)
                // One second of speech and the 90 ms pause after it, in one piece.
                assertEquals(16000 + 1440, firstWrite.await())
                // The one playing, and as many 1,090 ms sentences as it takes to reach the limit.
                val expected = 1 + (Reader.LOOKAHEAD_MS / 1090 + 1).toInt()
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5.seconds) { while (synthesized.get() < expected) delay(10) }
                    delay(200) // Nothing more is synthesized past the limit.
                }
                assertEquals(expected, synthesized.get())
                reader.pause()
                unblock.countDown()
                released.await()
            }
        } finally {
            unblock.countDown()
            Dispatchers.resetMain()
        }
    }

    @Test fun pauseAndOldCallbacksCannotRestartOrStopAnotherSession() = checkPlayback {
        val old = requests.single()
        old(AUDIOFOCUS_LOSS_TRANSIENT)
        reader.pause()
        old(AUDIOFOCUS_GAIN)
        runCurrent()
        assertFalse(state.playWhenReady)
        reader.play()
        old(AUDIOFOCUS_LOSS)
        runCurrent()
        assertTrue(state.isPlaying)
        assertEquals(2, requests.size)
    }

    @Test fun permanentLossOrUnplugDuringInterruptionCancelsResume() = checkPlayback {
        val event = requests.single()
        event(AUDIOFOCUS_LOSS_TRANSIENT)
        event(AUDIOFOCUS_LOSS)
        event(AUDIOFOCUS_GAIN)
        runCurrent()
        assertFalse(state.playWhenReady)
        assertEquals(1, releases)
    }

    @Test fun repeatedLossDoesNotExtendTheOriginalDeadline() = checkPlayback {
        val event = requests.single()
        event(AUDIOFOCUS_LOSS_TRANSIENT)
        advanceTimeBy(90_000)
        event(AUDIOFOCUS_LOSS_TRANSIENT)
        advanceTimeBy(30_001)
        event(AUDIOFOCUS_GAIN)
        assertFalse(state.playWhenReady)
        assertEquals(1, spoken.size)
    }

    @Test fun refusedRequestIsVisibleAndCanBeRetried() = checkPlayback {
        reader.pause()
        denied = true
        reader.play()
        assertNotNull(state.error)
        assertFalse(state.playWhenReady)
        denied = false
        reader.play()
        runCurrent()
        assertNull(state.error)
        assertTrue(state.isPlaying)
    }

    @Test fun closeCancelsHiddenTimerAndQueue() = checkPlayback {
        reader.enqueue("b")
        reader.setSleepTimer(1)
        reader.close()
        reader.open("c", article("Charlie."), autoplay = true)
        advanceTimeBy(61_000)
        assertTrue(state.isPlaying)
        assertNull(state.sleepAtElapsed)
        assertTrue(state.queuedIds.isEmpty())
        finished.send(Unit)
        runCurrent()
        assertTrue(state.ended)
        verify(library, never()).load("b")
    }

    @Test fun duplicateAndMissingItemsCannotStallTheQueue() = checkPlayback {
        `when`(library.load("b")).thenReturn(article("Bravo."))
        assertFalse(reader.enqueue("a"))
        assertTrue(reader.enqueue("missing"))
        assertTrue(reader.enqueue("b"))
        assertFalse(reader.enqueue("b"))
        finished.send(Unit)
        reader.state.first { it.docId == "b" && it.isPlaying }
        assertTrue(state.queuedIds.isEmpty())
        assertEquals(2, spoken.size)
        assertEquals(1, requests.size)
    }

    @Test fun pauseDuringQueueLoadKeepsNextItemPending() = checkPlayback {
        `when`(library.load("b")).thenAnswer {
            reader.pause()
            article("Bravo.")
        }
        reader.enqueue("b")
        finished.send(Unit)
        runCurrent()
        assertFalse(state.playWhenReady)
        assertEquals("a", state.docId)
        assertEquals(listOf("b"), state.queuedIds)
    }

    @Test fun timerDuringInterruptionWinsOverGain() = checkPlayback {
        val event = requests.single()
        reader.setSleepTimer(1)
        event(AUDIOFOCUS_LOSS_TRANSIENT)
        advanceTimeBy(60_001)
        event(AUDIOFOCUS_GAIN)
        runCurrent()
        assertNull(state.sleepAtElapsed)
        assertFalse(state.playWhenReady)
        assertEquals(1, spoken.size)
    }

    @Test fun explicitPauseOverridesPreviewAndAnOlderShare() = checkPlayback {
        val share = reader.beginSelection()
        val resume = checkNotNull(reader.pauseForPreview())
        reader.pause()
        resume()
        assertFalse(reader.open("b", article("Bravo."), autoplay = true, command = share))
        assertEquals("a", state.docId)
        assertFalse(state.playWhenReady)
    }

    @Test fun pausingVisibleImportLoadsItSilently() = checkPlayback {
        val share = reader.showPreparing("Loading")
        reader.pause()
        reader.open("b", article("Bravo."), autoplay = true, command = share)
        assertEquals("b", state.docId)
        assertFalse(state.playWhenReady)
    }

    @Test fun newSelectionSupersedesImportAndItsErrors() = checkPlayback {
        val command = reader.showPreparing("First")
        reader.open("b", article("Bravo."), autoplay = true)
        reader.clearPreparing(command, "Too late")
        assertFalse(reader.open("c", article("Charlie."), autoplay = true, command = command))
        runCurrent()
        assertEquals("b", state.docId)
        assertNull(state.error)
        assertTrue(state.isPlaying)
    }

    @Test fun notificationReturnsToArticleWithoutAnotherFocusRequest() = checkPlayback {
        assertTrue(reader.interject(Interjection("1", { "notif:1" to article("Message.") })))
        runCurrent()
        finished.send(Unit)
        runCurrent()
        assertEquals("a", state.docId)
        assertTrue(state.isPlaying)
        assertEquals(3, spoken.size)
        assertEquals(1, requests.size)
    }

    /** A notification whose permission and text can change while it waits, like the inbox's. */
    private inner class Message(val key: String, var text: String, val automatic: Boolean = false) {
        var allowed = true
        var started = 0
        var loads = 0
        fun item() = Interjection(key, { loads++; if (allowed) "notif:$key" to article(text) else null }, { started++ }, automatic)
    }

    @Test fun notificationNotAllowedWhenItWouldStartIsNotRead() = checkPlayback {
        val message = Message("1", "Message.")
        // Allowed when offered, then headphones are removed while it's prepared.
        val item = Interjection("1", { message.loads++; if (message.loads == 1) "notif:1" to article("Message.") else null }, { message.started++ })
        assertFalse(reader.interject(item))
        runCurrent()
        assertEquals(0, message.started)
        assertEquals("a", state.docId)
        assertTrue(state.isPlaying)
        assertFalse(spoken.contains("Message."))
    }

    @Test fun waitingNotificationIsCheckedAgainBeforeItIsRead() = checkPlayback {
        val first = Message("1", "First.")
        val second = Message("2", "Second.", automatic = true)
        assertTrue(reader.interject(first.item()))
        runCurrent()
        assertTrue(reader.interject(second.item()))
        assertEquals(1, first.started)
        assertEquals(0, second.started) // Queued, not yet read: it stays in the inbox.
        second.allowed = false // Its rule no longer allows it by the time the first one ends.
        finished.send(Unit)
        runCurrent()
        assertEquals(1, second.loads) // Checked when its turn came, then skipped.
        assertEquals(0, second.started)
        assertFalse(spoken.contains("Second."))
        assertEquals("a", state.docId)
        assertTrue(state.isPlaying)
    }

    @Test fun waitingNotificationReadsItsLatestTextOnce() = checkPlayback {
        val first = Message("1", "First.")
        val second = Message("2", "Second.", automatic = true)
        assertTrue(reader.interject(first.item()))
        runCurrent()
        assertTrue(reader.interject(second.item()))
        second.text = "Second. Third."
        assertTrue(reader.interject(second.item())) // The batch is offered again with a newer message.
        finished.send(Unit)
        reader.state.first { it.docId == "notif:2" } // Prepared off the main thread.
        runCurrent()
        assertEquals(1, second.started)
        finished.send(Unit)
        runCurrent()
        finished.send(Unit)
        reader.state.first { it.docId == "a" }
        runCurrent()
        assertEquals(1, spoken.count { it == "Second." })
        assertTrue(spoken.contains("Third."))
    }

    @Test fun pressingPlayReplacesAWaitingAutomaticRequest() = checkPlayback {
        val first = Message("1", "First.")
        val automatic = Message("2", "Second.", automatic = true).apply { allowed = false }
        val manual = Message("2", "Second.")
        assertTrue(reader.interject(first.item()))
        runCurrent()
        assertTrue(reader.interject(automatic.item()))
        assertTrue(reader.interject(manual.item()))
        finished.send(Unit)
        reader.state.first { it.docId == "notif:2" }
        assertEquals(1, manual.started)
        assertEquals(0, automatic.loads)
    }

    @Test fun choosingASentenceIsNotListeningButHearingOneIs() = runTest {
        mockStatic(Log::class.java).use {
            reader = createReader(speaker)
            reader.open("a", Document("a", chapters = listOf(Chapter(null, listOf("One. Two. Three.")))), autoplay = false)
            reader.seekTo(1)
            verify(library).setProgress("a", 1, false)
            verify(library, never()).setProgress(anyString(), anyInt(), eq(true))
            reader.play()
            runCurrent()
            finished.send(Unit) // "Two." has been heard; "Three." starts.
            runCurrent()
            verify(library).setProgress("a", 2, true)
        }
    }

    @Test fun deletingThePlayingItemMovesToTheNextAndKeepsTheQueueAndTimer() = checkPlayback {
        `when`(library.load("b")).thenReturn(article("Bravo."))
        reader.enqueue("b")
        reader.enqueue("c")
        reader.enqueue("d")
        reader.setSleepTimer(30)
        val undo = reader.removeItems(setOf("a", "c"))
        assertNotNull(state.sleepAtElapsed)
        reader.setSleepTimer(null) // Waiting below would run the test's clock through it.
        reader.state.first { it.docId == "b" && it.isPlaying }
        assertEquals(listOf("d"), state.queuedIds)
        undo() // "b" is playing now, so only the queue is put back.
        runCurrent()
        assertEquals("b", state.docId)
        assertEquals(listOf("c", "d"), state.queuedIds)
    }

    @Test fun deletingTheOnlyItemClosesThePlayerAndUndoBringsItBackPaused() = checkPlayback {
        `when`(library.load("a")).thenReturn(article("Alpha."))
        reader.setSleepTimer(30)
        val undo = reader.removeItems(setOf("a"))
        assertNull(state.docId)
        assertNull(state.sleepAtElapsed)
        undo()
        reader.state.first { it.docId == "a" }
        assertFalse(state.playWhenReady)
    }

    @Test fun deletingAQueuedItemLeavesPlaybackAlone() = checkPlayback {
        reader.enqueue("b")
        val undo = reader.removeItems(setOf("b"))
        assertTrue(state.isPlaying)
        assertTrue(state.queuedIds.isEmpty())
        undo()
        assertEquals(listOf("b"), state.queuedIds)
        assertEquals(1, spoken.size)
    }

    @Test fun settingTheSameSpeedDoesNotRestartTheSentence() = checkPlayback {
        reader.setSpeed(1f)
        runCurrent()
        assertEquals(1, spoken.size)
    }

    @Test fun pausesShortenOnlyAboveTheFastestModelSpeed() {
        assertEquals(400L, Reader.heardPauseMs(400, 0.5f))
        assertEquals(400L, Reader.heardPauseMs(400, 1.6f))
        assertEquals(200L, Reader.heardPauseMs(400, 3.2f))
    }

    @Test fun timeLeftNeverShowsSixtyMinutes() {
        fun left(minutes: Double) = timeLeft((minutes * 60 * Reader.CHARS_PER_SECOND).toInt(), 1f)
        assertEquals("Less than 1 min left", left(0.5))
        assertEquals("59 min left", left(59.2))
        assertEquals("1 hr left", left(59.8))
        assertEquals("1 hr 5 min left", left(65.0))
        assertEquals("2 hr left", left(119.7))
    }
}
