package app.murmur.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.SystemClock
import app.murmur.audio.Pcm
import app.murmur.library.LibraryStore
import app.murmur.settings.Settings
import app.murmur.text.Document
import app.murmur.text.Segment
import app.murmur.text.SentenceSegmenter
import app.murmur.text.SpeechText
import app.murmur.voice.PcmVoiceSource
import app.murmur.voice.PlayingVoiceSource
import app.murmur.voice.TransientSpeechException
import app.murmur.voice.Voice
import app.murmur.voice.VoiceSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlin.math.min

data class ReaderState(
    val docId: String? = null,
    val title: String = "",
    val segmentCount: Int = 0,
    val currentIndex: Int = 0,
    /** The user wants audio (may still be loading the model or fetching the article). */
    val playWhenReady: Boolean = false,
    /** Waiting for the first audio: importing, loading the model or synthesizing. */
    val buffering: Boolean = false,
    val ended: Boolean = false,
    val error: String? = null,
    val speed: Float = 1f,
    val sleepAtElapsed: Long? = null,
    val interruptedAt: Long? = null,
    /** Library ids waiting to be read after the current item, in order. */
    val queuedIds: List<String> = emptyList(),
    /** Something worth knowing that isn't an error, such as a missing voice for the article's language. */
    val notice: String? = null,
) {
    val isPlaying: Boolean get() = playWhenReady && interruptedAt == null && !buffering && !ended
}

/**
 * A notification to read. [load] gives its current text with a document id the library never
 * stores, or null when it may no longer be read (dismissed, or no longer allowed to play
 * automatically). [onStart] runs once reading it has begun. [key] identifies the batch.
 */
class Interjection(
    val key: String,
    val load: () -> Pair<String, Document>?,
    val onStart: () -> Unit = {},
    /** Read without Play being pressed. A manual request for the same batch replaces it. */
    val automatic: Boolean = false,
)

/** The loaded document and its segmentation, for the reader UI. */
class ReaderContent(val docId: String, val document: Document, val segments: List<Segment>) {
    /** Cumulative character count before each segment; used as a pseudo time axis. */
    val charOffsets: IntArray = IntArray(segments.size + 1).also { o ->
        segments.forEachIndexed { i, s -> o[i + 1] = o[i] + s.text.length }
    }

    fun indexForChar(char: Int): Int {
        var lo = 0
        var hi = segments.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (charOffsets[mid] <= char) lo = mid else hi = mid - 1
        }
        return lo.coerceAtLeast(0)
    }
}

/**
 * Streams a document as speech: synthesizes a few sentences ahead of playback on the TTS
 * thread while an [AudioTrack] plays what is ready. All public methods must be called on the
 * main thread; state is exposed as a [StateFlow].
 */
class Reader(
    private val focus: PlaybackFocus,
    private val scope: CoroutineScope,
    private val voices: VoiceSources,
    private val settings: Settings,
    private val library: LibraryStore,
    private val newTrack: (Int, Float) -> AudioTrack = ::createAudioTrack,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val _state = MutableStateFlow(ReaderState(speed = settings.speed.value))
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private val _content = MutableStateFlow<ReaderContent?>(null)
    val content: StateFlow<ReaderContent?> = _content.asStateFlow()

    private val segmenter = SentenceSegmenter()
    // A later transport command supersedes any suspended load, import or preview.
    private var commandId = 0L
    /** Notifications waiting to be read after the one being read now. */
    private val interjections = ArrayDeque<Interjection>()
    /** Where to go back to after reading notifications. */
    private var resumeAfter: Resume? = null
    private data class Resume(val content: ReaderContent, val index: Int, val play: Boolean)
    private var playJob: Job? = null
    private var sleepJob: Job? = null
    private var track: AudioTrack? = null
    private var ducked = false
    private var interruptionTimeout: Job? = null
    private var stoppedAt = 0L

    // ---- Loading -------------------------------------------------------------------------

    internal fun beginSelection(): Long = ++commandId

    fun showPreparing(title: String): Long {
        closeOutput()
        resumeAfter = null
        interjections.clear()
        _content.value = null
        _state.update {
            it.copy(
                docId = PREPARING_ID, title = title, segmentCount = 0, currentIndex = 0,
                playWhenReady = true, buffering = true, ended = false, error = null, notice = null,
            )
        }
        return beginSelection()
    }

    fun clearPreparing(command: Long, error: String? = null) {
        if (command != commandId || _state.value.docId != PREPARING_ID) return
        if (error == null) pauseAndClear() else showError(error)
    }

    private fun showError(message: String) {
        pause()
        _state.update { it.copy(docId = it.docId?.takeUnless { id -> id == PREPARING_ID }, error = message) }
    }

    /** Commit a selection only if it still belongs to the most recent command. */
    suspend fun open(
        docId: String,
        document: Document,
        startIndex: Int? = null,
        autoplay: Boolean,
        command: Long = beginSelection(),
    ): Boolean {
        if (command != commandId) return false
        val loaded = _content.value
        if (loaded?.docId == docId && loaded.document == document && !_state.value.ended) {
            if (startIndex != null && startIndex != _state.value.currentIndex) seekTo(startIndex)
            if (autoplay && !_state.value.playWhenReady) play()
            return true
        }
        val prepared = prepare(docId, document)
        if (command != commandId) return false
        val pausedDuringImport = _state.value.docId == PREPARING_ID && !isBusy()
        select(prepared, startIndex, autoplay && !pausedDuringImport)
        return true
    }

    private suspend fun prepare(id: String, document: Document) = withContext(Dispatchers.Default) {
        ReaderContent(id, document, segmenter.segment(document))
    }

    private fun select(content: ReaderContent, startIndex: Int?, autoplay: Boolean) {
        val id = content.docId
        if (!isEphemeral(id)) {
            resumeAfter = null
            interjections.clear()
            removeFromQueue(id)
        }
        if (!autoplay) closeOutput()
        val start = startIndex ?: if (isEphemeral(id)) 0 else library.progressOf(id)
        _content.value = content
        _state.update {
            it.copy(
                docId = id, title = content.document.title, segmentCount = content.segments.size,
                currentIndex = start.takeIf { i -> i in content.segments.indices } ?: 0,
                playWhenReady = autoplay, buffering = autoplay, ended = false, error = null,
                notice = languageNotice(content.document),
            )
        }
        if (autoplay) startPlayback()
    }

    /** A reload must never restart paused speech or replace a more recent selection. */
    suspend fun replaceDocument(docId: String, document: Document, index: Int) {
        val previous = _content.value?.takeIf { it.docId == docId } ?: return
        val updated = prepare(docId, document)
        if (_content.value !== previous) return
        if (_state.value.ended) {
            // Refresh a finished book without replaying it or disturbing a queue transition.
            _content.value = updated
            _state.update { it.copy(title = document.title, segmentCount = updated.segments.size) }
            return
        }
        select(updated, index, _state.value.playWhenReady)
    }

    /** "No voice installed for French" when the article's language has no installed voice. */
    private fun languageNotice(document: Document): String? {
        val lang = document.language ?: return null
        val current = voices.resolve() ?: return null
        if (voices.languageOf(current) == lang || voices.resolveFor(lang) != null) return null
        val name = java.util.Locale.forLanguageTag(lang).getDisplayLanguage(java.util.Locale.getDefault())
        return if (name.isBlank() || name == lang) null else "No voice installed for $name"
    }

    suspend fun openFromLibrary(docId: String, autoplay: Boolean): Boolean {
        val command = beginSelection()
        val doc = library.load(docId) ?: return false
        return open(docId, doc, autoplay = autoplay, command = command)
    }

    /**
     * Reads a notification now, or after the one being read. Returns false if it can't be read
     * now; it is then left for the caller (in the inbox, for manual Play). Its text is loaded,
     * and its permission checked, again right before it starts, since conditions can change
     * while it waits. Retains the interrupted article in memory so returning to it needs no
     * asynchronous reload.
     */
    suspend fun interject(item: Interjection): Boolean {
        val command = commandId
        if (isWaiting()) return false
        if (readingInterjection()) return queue(item)
        val (docId, document) = item.load() ?: return false
        require(isEphemeral(docId))
        val message = prepare(docId, document)
        if (command != commandId || isWaiting()) return false
        // Another message started while this one was prepared: read it after that one.
        if (readingInterjection()) return queue(item)
        // Permission may have changed while the text was prepared (headphones removed, for example).
        if (item.load() == null) return false
        val cur = _content.value
        val s = _state.value
        if (cur != null && !isEphemeral(cur.docId)) {
            resumeAfter = Resume(cur, s.currentIndex, s.playWhenReady && !s.ended)
        }
        select(message, 0, autoplay = true)
        if (_state.value.playWhenReady) {
            item.onStart()
            return true
        }
        returnToArticle()
        return false
    }

    private fun isWaiting() = _state.value.docId == PREPARING_ID || _state.value.interruptedAt != null

    private fun readingInterjection(): Boolean {
        val cur = _content.value ?: return false
        return isEphemeral(cur.docId) && _state.value.playWhenReady
    }

    /** The same notification offered again (a newer message, Play pressed twice) keeps its place. */
    private fun queue(item: Interjection): Boolean {
        val i = interjections.indexOfFirst { it.key == item.key }
        when {
            i < 0 -> interjections.addLast(item)
            interjections[i].automatic && !item.automatic -> interjections[i] = item
        }
        return true
    }

    fun removeFromQueue(docId: String) {
        _state.update { it.copy(queuedIds = it.queuedIds - docId) }
    }

    /**
     * Takes items being deleted out of the player and the queue. If one of them is loaded, the next
     * item in the queue takes its place, playing if that one was; the rest of the queue and the
     * sleep timer stay. The returned function undoes this: the items go back to their places in the
     * queue, and the loaded one comes back, paused, if nothing else is in the player.
     */
    fun removeItems(ids: Set<String>): () -> Unit {
        val before = _state.value
        val loaded = before.docId?.takeIf { it in ids }
        _state.update { it.copy(queuedIds = it.queuedIds.filterNot(ids::contains)) }
        if (resumeAfter?.content?.docId in ids) resumeAfter = null
        if (loaded != null) {
            if (_state.value.queuedIds.isEmpty()) {
                close()
            } else {
                pauseAndClear()
                val command = beginSelection()
                scope.launch { openNextInQueue(autoplay = before.playWhenReady && before.interruptedAt == null, command) }
            }
        }
        return {
            val now = _state.value
            // Items played or removed in the meantime stay out; ones added since go last.
            val restored = before.queuedIds.filter { it in now.queuedIds || (it in ids && it != now.docId) }
            _state.update { it.copy(queuedIds = restored + (now.queuedIds - before.queuedIds.toSet())) }
            if (loaded != null && now.docId == null) scope.launch { openFromLibrary(loaded, autoplay = false) }
        }
    }

    private suspend fun openNextInQueue(autoplay: Boolean, command: Long) {
        while (true) {
            val id = _state.value.queuedIds.firstOrNull() ?: return setSleepTimer(null)
            val doc = library.load(id)
            if (command != commandId) return
            if (doc != null) {
                open(id, doc, autoplay = autoplay, command = command)
                return
            }
            removeFromQueue(id)
        }
    }

    fun playFromQueue(docId: String) {
        scope.launch { openFromLibrary(docId, autoplay = true) }
    }

    fun enqueue(docId: String): Boolean {
        val s = _state.value
        if (docId == s.docId || docId == resumeAfter?.content?.docId || docId in s.queuedIds) return false
        _state.value = s.copy(queuedIds = s.queuedIds + docId)
        return true
    }

    fun isBusy(): Boolean = _state.value.playWhenReady

    // ---- Transport -----------------------------------------------------------------------

    fun play() {
        if (isBusy()) return
        if (_state.value.docId == PREPARING_ID) {
            _state.update { it.copy(playWhenReady = true, buffering = true) }
            return
        }
        if (_content.value == null) return
        beginSelection()
        _state.update { it.copy(playWhenReady = true, error = null) }
        startPlayback()
    }

    /** Only this path starts speech. Temporary loss suspends output without changing user intent. */
    private fun startPlayback() {
        val content = _content.value ?: return
        val s = _state.value
        if (!s.playWhenReady || s.interruptedAt != null) return
        if (s.ended && s.queuedIds.isNotEmpty()) {
            launchPlayback { advanceQueue() }
            return
        }
        if (content.segments.isEmpty()) {
            showError("Nothing to read")
            return
        }
        val transient = isEphemeral(content.docId) && resumeAfter?.play != true
        if (!focus.ensure(transient, ::onFocusChange)) {
            showError("Audio unavailable. Tap Play to try again.")
            return
        }
        val from = if (s.ended) 0 else s.currentIndex
        PlaybackLog.i(TAG, "Play ${content.docId} at sentence $from")
        _state.update { it.copy(ended = false, currentIndex = from, error = null) }
        startLoop(content, from)
    }

    fun pause() {
        // A visible import can still finish loading into a paused player.
        if (_state.value.docId != PREPARING_ID) beginSelection()
        if (isBusy()) {
            stoppedAt = now()
            PlaybackLog.i(TAG, "Paused at sentence ${_state.value.currentIndex}")
        }
        resumeAfter = resumeAfter?.copy(play = false)
        closeOutput()
        _state.update { it.copy(playWhenReady = false, buffering = false) }
    }

    internal fun pauseForPreview(): (() -> Unit)? {
        val canResume = _state.value.interruptedAt == null
        pause()
        if (!canResume) return null
        val command = commandId
        return { if (command == commandId) play() }
    }

    /** How long nothing has been playing, in milliseconds; 0 while playing. */
    fun idleMillis(): Long =
        if (_state.value.playWhenReady) 0L
        else if (stoppedAt == 0L) Long.MAX_VALUE
        else now() - stoppedAt

    fun toggle() = if (_state.value.playWhenReady) pause() else play()

    fun seekTo(index: Int) {
        val content = _content.value ?: return
        beginSelection()
        val i = index.coerceIn(0, (content.segments.size - 1).coerceAtLeast(0))
        _state.update { it.copy(currentIndex = i, ended = false) }
        // Playback records listening once the sentence is heard.
        saveProgress(content.docId, i, listened = false)
        restartIfPlaying()
    }

    fun next() = seekTo(_state.value.currentIndex + 1)

    fun previous() = seekTo(_state.value.currentIndex - 1)

    /** Jumps by roughly [seconds] of speech, using ~15 characters per second at 1x. */
    fun skipSeconds(seconds: Int) {
        val content = _content.value ?: return
        val here = content.charOffsets[_state.value.currentIndex]
        val target = (here + seconds * CHARS_PER_SECOND * _state.value.speed).toInt()
        val index = content.indexForChar(target.coerceAtLeast(0))
        // A sentence longer than the skip would otherwise just start again: move past it.
        seekTo(if (seconds > 0) maxOf(index, _state.value.currentIndex + 1) else index)
    }

    fun nextChapter() {
        val content = _content.value ?: return
        val chapter = content.segments.getOrNull(_state.value.currentIndex)?.chapter ?: return
        content.segments.firstOrNull { it.chapter > chapter }?.let { seekTo(it.index) }
    }

    /** Jumps to the start of chapter [chapter]. */
    fun seekToChapter(chapter: Int) {
        val content = _content.value ?: return
        content.segments.firstOrNull { it.chapter >= chapter }?.let { seekTo(it.index) }
    }

    fun previousChapter() {
        val content = _content.value ?: return
        val cur = content.segments.getOrNull(_state.value.currentIndex) ?: return
        val chapterStart = content.segments.first { it.chapter == cur.chapter }.index
        val target = if (cur.index - chapterStart > 3 || cur.chapter == 0) chapterStart
        else content.segments.lastOrNull { it.chapter < cur.chapter }?.let { prev ->
            content.segments.first { it.chapter == prev.chapter }.index
        } ?: chapterStart
        seekTo(target)
    }

    fun setSpeed(speed: Float) {
        val before = _state.value.speed
        settings.setSpeed(speed)
        // Changing the speed restarts the sentence, so the same speed again must do nothing.
        if (settings.speed.value == before) return
        _state.update { it.copy(speed = settings.speed.value) }
        restartIfPlaying()
    }

    /** Re-synthesizes from the current sentence, e.g. after the voice changed. */
    fun restartIfPlaying() {
        if (!_state.value.ended) startPlayback()
    }

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null) {
            _state.update { it.copy(sleepAtElapsed = null) }
            return
        }
        val at = now() + minutes * 60_000L
        _state.update { it.copy(sleepAtElapsed = at) }
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            pause()
            _state.update { it.copy(sleepAtElapsed = null) }
        }
    }

    fun close() {
        setSleepTimer(null)
        _state.update { it.copy(queuedIds = emptyList()) }
        pauseAndClear()
    }

    private fun pauseAndClear() {
        pause()
        if (_state.value.docId == PREPARING_ID) beginSelection()
        resumeAfter = null
        interjections.clear()
        _content.value = null
        _state.update { ReaderState(speed = it.speed, queuedIds = it.queuedIds, sleepAtElapsed = it.sleepAtElapsed) }
    }

    // ---- Streaming pipeline --------------------------------------------------------------

    /** Speech for segment [index], with the pause after it when it ends the segment. */
    private class Chunk(val index: Int, val samples: FloatArray, val sampleRate: Int, val heardMs: Long)

    private fun startLoop(content: ReaderContent, from: Int) {
        _state.update { it.copy(buffering = true) }
        launchPlayback {
            voices.awaitSelected()
            val voice = voices.resolveFor(content.document.language) ?: voices.resolve()
                ?: error("Download a voice first")
            PlaybackLog.i(TAG, "Reading with ${voice.id} (selected: ${settings.voice.value})")
            when (val source = voices.sourceOf(voice)) {
                is PcmVoiceSource -> streamPcm(source, voice, content, from)
                is PlayingVoiceSource -> {
                    if (ducked) {
                        interrupt()
                        return@launchPlayback
                    }
                    speakDirectly(source, voice, content, from)
                }
            }
            coroutineContext.ensureActive()
            onEnded(content)
        }
    }

    private fun launchPlayback(block: suspend CoroutineScope.() -> Unit) {
        stopAudio()
        // Publish the job before Main.immediate can finish a short item and start the next.
        playJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!coroutineContext.isActive) return@launch
                PlaybackLog.e(TAG, "Playback failed", e)
                showError(e.message ?: "Speech failed")
            }
        }
        playJob?.start()
    }

    /**
     * Synthesizes up to [LOOKAHEAD_MS] of speech ahead while an [AudioTrack] plays what is ready.
     * Measured in time rather than sentences, because a few short lines of dialogue last only a
     * few seconds, less than a long sentence can take to synthesize on a phone slowed by heat.
     */
    private suspend fun streamPcm(source: PcmVoiceSource, voice: Voice, content: ReaderContent, from: Int) = coroutineScope {
        val speed = _state.value.speed
        // Neural models sound best up to ~1.6x; go faster with pitch-preserving time-stretch.
        val modelSpeed = min(speed, MAX_MODEL_SPEED)
        val trackSpeed = speed / modelSpeed
        val pauseShort = 90
        val pausePara = settings.paragraphPauseMs.value

        fun heardMs(frames: Long, rate: Int) = (frames * 1000 / rate / trackSpeed).toLong()

        val chunks = Channel<Chunk>(Channel.UNLIMITED) // limited by aheadMs instead
        val aheadMs = MutableStateFlow(0L)
        launch(Dispatchers.Default) {
            try {
                var first = true
                for (i in from until content.segments.size) {
                    val seg = content.segments[i]
                    val text = SpeechText.normalize(seg.text)
                    val pieces = (if (first) SpeechText.splitForFastStart(text) else listOf(text)).filter(::isSpeakable)
                    first = false
                    for ((p, piece) in pieces.withIndex()) {
                        aheadMs.first { it < LOOKAHEAD_MS }
                        val last = p == pieces.lastIndex
                        // The sentence's last piece always ends like a sentence (see SpeechText.forVoice).
                        val input = if (last) SpeechText.forVoice(piece) else piece
                        val started = now()
                        val audio = source.synthesize(voice, input, modelSpeed)
                        val tookMs = now() - started
                        val rate = audio.sampleRate
                        val speech = Pcm.fadeEdges(Pcm.trimSilence(audio.samples, rate), rate)
                        val speechMs = heardMs(speech.size.toLong(), rate)
                        // Logged to help explain gaps in playback.
                        if (tookMs > speechMs) {
                            PlaybackLog.w(TAG, "Sentence $i took $tookMs ms to generate $speechMs ms of speech")
                        }
                        val samples = when {
                            !last -> speech
                            seg.endsParagraph -> speech + Pcm.silence(rate, pausePara)
                            else -> speech + Pcm.silence(rate, pauseShort)
                        }
                        val chunk = Chunk(i, samples, rate, heardMs(samples.size.toLong(), rate))
                        aheadMs.update { it + chunk.heardMs }
                        chunks.send(chunk)
                    }
                }
                chunks.close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                chunks.close(e)
            }
        }

        withContext(Dispatchers.IO) {
            var written = 0L
            var t: AudioTrack? = null
            // The rate of this loop's own track: the shared one may belong to a newer loop.
            var rate = 0
            // Every track made here is released here: when the article ends, and when playback is
            // cancelled (pause, seek, speed change) even if a newer track replaced it meanwhile.
            try {
                val ready = chunks.iterator()
                while (true) {
                    val bufferedMs = t?.let { heardMs(written - it.framesPlayed(), rate) }
                    val asked = now()
                    if (!ready.hasNext()) break
                    val chunk = ready.next()
                    aheadMs.update { it - chunk.heardMs }
                    val silentMs = if (bufferedMs == null) 0 else now() - asked - bufferedMs
                    if (silentMs > LOGGED_GAP_MS) {
                        PlaybackLog.w(TAG, "Silent for $silentMs ms waiting for sentence ${chunk.index}")
                    }
                    if (t == null || rate != chunk.sampleRate) {
                        t?.let { releaseTrack(it) }
                        t = newTrack(chunk.sampleRate, trackSpeed)
                        val output = t
                        withContext(Dispatchers.Main.immediate) {
                            if (ducked) output.setVolume(DUCK_VOLUME)
                            track = output
                            output.play()
                        }
                        rate = chunk.sampleRate
                        written = 0L
                    }
                    if (chunk.index != _state.value.currentIndex || _state.value.buffering) {
                        withContext(Dispatchers.Main) {
                            _state.update { it.copy(currentIndex = chunk.index, buffering = false) }
                            saveProgress(content.docId, chunk.index, listened = true)
                        }
                    }
                    written += writeBlocking(t, chunk.samples, rate)
                }
                // Let the tail of the last sentence play out.
                val output = t ?: return@withContext
                // A stopped audio device must not leave the player silently draining forever.
                withTimeoutOrNull(5_000L) {
                    while (output.framesPlayed() < written) delay(50)
                } ?: error("Audio output stalled. Tap Play to try again.")
            } finally {
                t?.let { releaseTrack(it) }
            }
        }
    }

    /**
     * For sources that play audio themselves: one request per sentence, highlighting each
     * sentence as its audio starts.
     */
    private suspend fun speakDirectly(source: PlayingVoiceSource, voice: Voice, content: ReaderContent, from: Int) {
        // No pause between sentences here: Google's audio ends with its own, while silence is trimmed
        // from the other voices' audio and put back at a fixed length.
        val pausePara = settings.paragraphPauseMs.value
        for (i in from until content.segments.size) {
            val seg = content.segments[i]
            val text = SpeechText.normalize(seg.text)
            if (!isSpeakable(text)) continue
            if (i != _state.value.currentIndex) {
                _state.update { it.copy(currentIndex = i) }
                saveProgress(content.docId, i, listened = true)
            }
            speakWithRetry(source, voice, text)
            if (seg.endsParagraph && pausePara > 0) delay(heardPauseMs(pausePara, _state.value.speed))
        }
    }

    /** Tries a sentence again a few times when the engine reports a temporary failure. */
    private suspend fun speakWithRetry(source: PlayingVoiceSource, voice: Voice, text: String) {
        var attempt = 0
        while (true) {
            try {
                source.speak(voice, text, _state.value.speed) {
                    if (_state.value.buffering) _state.update { it.copy(buffering = false) }
                }
                return
            } catch (e: TransientSpeechException) {
                if (attempt >= RETRY_DELAYS_MS.size) throw e
                PlaybackLog.w(TAG, "Speech failed, trying again: ${e.message}")
                delay(RETRY_DELAYS_MS[attempt++])
            }
        }
    }

    private fun isSpeakable(text: String) = text.isNotBlank() && text.any { it.isLetterOrDigit() }

    /** [listened]: the sentence is being spoken now, not just chosen. */
    private fun saveProgress(docId: String, index: Int, listened: Boolean) {
        if (!isEphemeral(docId)) library.setProgress(docId, index, listened)
    }

    private suspend fun onEnded(content: ReaderContent) {
        if (isEphemeral(content.docId)) {
            // Each waiting notification is checked again now; one that may no longer be read is
            // skipped and stays in the inbox for manual Play.
            while (true) {
                val next = interjections.removeFirstOrNull() ?: break
                val (docId, document) = next.load() ?: continue
                val message = prepare(docId, document)
                if (next.load() == null) continue
                select(message, 0, autoplay = true)
                if (_state.value.playWhenReady) next.onStart()
                return
            }
            returnToArticle()
            return
        }
        library.setFinished(content.docId, true)
        _state.update { it.copy(ended = true, currentIndex = 0) }
        advanceQueue()
    }

    /** Stay in the playback job. Pause cancels the load without losing the next item. */
    private suspend fun advanceQueue() {
        while (true) {
            val id = _state.value.queuedIds.firstOrNull() ?: break
            val next = library.load(id)?.let { prepare(id, it) }
            if (id != _state.value.queuedIds.firstOrNull()) continue
            if (next != null && next.segments.isNotEmpty() && id != _state.value.docId) {
                select(next, null, autoplay = true)
                return
            }
            removeFromQueue(id)
        }
        stoppedAt = now()
        closeOutput()
        _state.update { it.copy(playWhenReady = false, buffering = false, ended = true, currentIndex = 0) }
    }

    private fun returnToArticle() {
        val back = resumeAfter
        if (back != null && library.meta(back.content.docId) != null) {
            select(back.content, back.index, back.play)
        } else {
            pauseAndClear()
        }
    }

    private suspend fun writeBlocking(t: AudioTrack, samples: FloatArray, rate: Int): Long {
        var offset = 0
        val step = (rate / 10).coerceAtLeast(256) // ~100 ms slices keep pause/seek responsive
        while (offset < samples.size) {
            coroutineContext.ensureActive()
            val n = t.write(samples, offset, min(step, samples.size - offset), AudioTrack.WRITE_BLOCKING)
            if (n <= 0) {
                coroutineContext.ensureActive() // pause can interrupt a blocking write
                throw IllegalStateException("AudioTrack write failed: $n")
            }
            offset += n
        }
        return samples.size.toLong()
    }

    private fun AudioTrack.framesPlayed(): Long = playbackHeadPosition.toLong() and 0xffffffffL

    private suspend fun releaseTrack(t: AudioTrack) = withContext(NonCancellable) {
        // Cancellation must not skip release on the dispatch back to the writer thread.
        withContext(Dispatchers.Main.immediate) {
            if (track === t) track = null
        }
        t.release()
    }

    private fun stopAudio() {
        playJob?.cancel()
        playJob = null
        // Wake a blocking write now. The streaming job owns the track and releases it once.
        track?.let {
            it.pause()
            it.flush()
            track = null
        }
    }

    private fun closeOutput() {
        stopAudio()
        focus.release()
        ducked = false
        clearInterruption()
    }

    // ---- Audio focus ---------------------------------------------------------------------

    private fun onFocusChange(change: Int) {
        PlaybackLog.i(TAG, "Audio focus change: $change")
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Only the PCM player owns its output volume. Google voices play in another app.
                if (track?.setVolume(DUCK_VOLUME) == AudioTrack.SUCCESS) ducked = true
                else interrupt()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> interrupt()
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (ducked) track?.setVolume(1f)
                ducked = false
                val since = _state.value.interruptedAt ?: return
                clearInterruption()
                if (now() - since < FOCUS_RESUME_LIMIT_MS) startPlayback() else pause()
            }
        }
    }

    private fun interrupt() {
        if (!isBusy() || _state.value.interruptedAt != null) return
        ducked = false
        stopAudio()
        // Keep focus and the unplug receiver. A second loss must not extend the deadline.
        _state.update { it.copy(interruptedAt = now(), buffering = false) }
        interruptionTimeout = scope.launch {
            delay(FOCUS_RESUME_LIMIT_MS)
            pause()
        }
    }

    private fun clearInterruption() {
        interruptionTimeout?.cancel()
        interruptionTimeout = null
        _state.update { it.copy(interruptedAt = null) }
    }

    companion object {
        private const val TAG = "MurmurReader"
        const val PREPARING_ID = "__preparing__"
        /** Ids of notifications being read; never saved to the library. */
        const val EPHEMERAL_PREFIX = "notif:"
        fun isEphemeral(docId: String) = docId.startsWith(EPHEMERAL_PREFIX)
        const val CHARS_PER_SECOND = 15f
        /**
         * How long a pause lasts at [speed], the same for every voice: as set up to the fastest speed
         * voices speak at themselves, then shorter along with the time-stretched speech.
         */
        fun heardPauseMs(ms: Int, speed: Float): Long = (ms / maxOf(1f, speed / MAX_MODEL_SPEED)).toLong()
        /** After a call or other interruption longer than this, the article stays paused. */
        private const val FOCUS_RESUME_LIMIT_MS = 2 * 60_000L
        /** After being paused this long, Play from headphones, cars and other devices is ignored. */
        const val DEVICE_PLAY_LIMIT_MS = 15 * 60_000L
        private const val DUCK_VOLUME = 0.25f
        /** How much speech to have ready, as heard at the current speed. */
        internal const val LOOKAHEAD_MS = 30_000L
        /** Silences longer than this while waiting for speech are logged. */
        private const val LOGGED_GAP_MS = 100L
        private const val MAX_MODEL_SPEED = 1.6f
        private val RETRY_DELAYS_MS = longArrayOf(300, 800, 2000)
    }
}

/** A fresh track per play loop, so nothing stale from before a pause or seek can play. */
private fun createAudioTrack(rate: Int, speed: Float): AudioTrack {
    val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
    val t = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
        )
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(minBuf, rate)) // 4-byte floats: ~250 ms
        .build()
    if (speed != 1f) t.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
    return t
}
