package app.murmur.playback

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.util.Log
import androidx.annotation.RawRes
import androidx.core.content.ContextCompat
import app.murmur.R
import app.murmur.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos

/**
 * The two looping "working" sounds: one while a document loads, one while the first speech is
 * being prepared. Only one plays at a time; switching fades the current one out before the
 * next starts.
 *
 * What should play is worked out from the reader's state (the share path's placeholder is a
 * document load; any other wait for the first audio is speech preparation) and from document
 * loads that screens report with [documentLoad]. Screen loads only count while Murmur is on
 * screen. Reader-driven sounds continue in the background, because that is how a shared item
 * is heard starting when Murmur isn't open.
 *
 * Nothing plays when "Loading and error sounds" is off or the phone is on silent or vibrate.
 *
 * The sounds are res/raw/loading_document.ogg and res/raw/preparing_speech.ogg, made by
 * scripts/make-working-sounds.py. Any mono, loop-ready OGG files with those names can replace them.
 */
class WorkingSounds(
    private val context: Context,
    private val reader: Reader,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    enum class Cue(@RawRes val res: Int, val graceMs: Long, val volume: Float) {
        DOCUMENT(R.raw.loading_document, graceMs = 800, volume = 0.8f),
        // The file is already quieter; a lower level keeps it well under the voice that follows.
        SPEECH(R.raw.preparing_speech, graceMs = 400, volume = 0.6f),
    }

    /** What should be heard now. [speaking] means speech just started, so a cue should get out of the way fast. */
    private data class Want(val cue: Cue?, val speaking: Boolean)

    private val screenLoads = MutableStateFlow(0)
    private val onScreen = MutableStateFlow(false)
    private var playing: Loop? = null
    /** Waiting out its grace delay. */
    private var queued: Cue? = null
    private var lastStop: Job? = null

    fun start() {
        trackOnScreen()
        val want = combine(reader.state, screenLoads, onScreen, settings.soundCues, ringerAllowsSound()) { s, loads, visible, enabled, ringer ->
            val waiting = s.playWhenReady && s.buffering && s.interruptedAt == null && s.error == null
            val cue = when {
                !enabled || !ringer -> null
                // Not under something already being read aloud.
                loads > 0 && visible && !s.isPlaying -> Cue.DOCUMENT
                waiting && s.docId == Reader.PREPARING_ID -> Cue.DOCUMENT
                waiting -> Cue.SPEECH
                else -> null
            }
            Want(cue, speaking = cue == null && s.isPlaying)
        }.distinctUntilChanged()

        scope.launch {
            var latest: Job? = null
            want.collect { w ->
                // Same cue already playing or queued: leave it alone, so retries don't restart it.
                if (w.cue != null && (playing?.cue == w.cue || queued == w.cue)) return@collect
                latest?.cancel()
                queued = null
                playing?.let { current ->
                    playing = null
                    lastStop = current.stop(if (w.speaking) HANDOFF_FADE_OUT_MS else FADE_OUT_MS)
                }
                val cue = w.cue ?: return@collect
                queued = cue
                latest = launch {
                    // Quick operations stay silent; a finish, failure or cancel before this cancels the start.
                    delay(cue.graceMs)
                    lastStop?.join()
                    queued = null
                    playing = Loop(cue).takeIf { it.start() }
                }
            }
        }
    }

    /**
     * Marks a document being loaded by a screen (an import, a reload). Close it when the load
     * finishes, fails or is canceled; overlapping loads share one sound.
     */
    fun documentLoad(): AutoCloseable {
        screenLoads.update { it + 1 }
        var closed = false
        return AutoCloseable {
            if (!closed) {
                closed = true
                screenLoads.update { it - 1 }
            }
        }
    }

    private fun trackOnScreen() {
        var started = 0
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                onScreen.value = ++started > 0
            }

            override fun onActivityStopped(activity: Activity) {
                started = maxOf(0, started - 1)
                onScreen.value = started > 0
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** True while the ringer is on normal (not silent or vibrate). */
    private fun ringerAllowsSound(): StateFlow<Boolean> {
        val audio = context.getSystemService(AudioManager::class.java)
        val flow = MutableStateFlow(audio.ringerMode == AudioManager.RINGER_MODE_NORMAL)
        scope.launch {
            callbackFlow {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: Intent) {
                        trySend(audio.ringerMode == AudioManager.RINGER_MODE_NORMAL)
                    }
                }
                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                awaitClose { context.unregisterReceiver(receiver) }
            }.collect { flow.value = it }
        }
        return flow
    }

    /** One looping cue on its own player, with its volume envelope. Used on the main thread. */
    private inner class Loop(val cue: Cue) {
        private var player: MediaPlayer? = null
        private var envelope: Job? = null
        private var gain = 0f

        fun start(): Boolean {
            val attributes = AudioAttributes.Builder()
                // Media usage so the media volume controls it, like the speech that follows. No audio
                // focus is requested, so it doesn't take over media controls or pause other apps.
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val audio = context.getSystemService(AudioManager::class.java)
            val p = runCatching { MediaPlayer.create(context, cue.res, attributes, audio.generateAudioSessionId()) }
                .onFailure { Log.w(TAG, "Working sound unavailable", it) }
                .getOrNull() ?: return false
            player = p
            p.isLooping = true
            p.setVolume(0f, 0f)
            p.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "Working sound failed ($what, $extra)")
                release()
                true
            }
            p.start()
            envelope = scope.launch {
                ramp(cue.volume, FADE_IN_MS)
                // A hung task shouldn't drone on: settle lower, then stop.
                delay(STALL_SOFTEN_AFTER_MS - FADE_IN_MS)
                ramp(cue.volume * STALL_LEVEL, STALL_SOFTEN_MS)
                delay(STALL_STOP_AFTER_MS - STALL_SOFTEN_AFTER_MS - STALL_SOFTEN_MS)
                ramp(0f, FADE_OUT_MS)
                release()
            }
            return true
        }

        /** Fades out over [fadeMs] and releases the player; the returned job finishes when it's released. */
        fun stop(fadeMs: Long): Job {
            envelope?.cancel()
            return scope.launch {
                withContext(NonCancellable) {
                    ramp(0f, fadeMs)
                    release()
                }
            }
        }

        private suspend fun ramp(target: Float, ms: Long) {
            val from = gain
            val steps = (ms / STEP_MS).coerceAtLeast(1)
            for (i in 1..steps) {
                if (player == null || !scope.isActive) return
                // Raised-cosine curve: no corner at either end.
                val p = (1 - cos(PI * i / steps)).toFloat() / 2
                gain = from + (target - from) * p
                runCatching { player?.setVolume(gain, gain) }
                delay(STEP_MS)
            }
        }

        private fun release() {
            val p = player ?: return
            player = null
            runCatching {
                p.stop()
                p.release()
            }
        }
    }

    companion object {
        private const val TAG = "MurmurWorkingSounds"
        private const val STEP_MS = 10L
        private const val FADE_IN_MS = 230L
        private const val FADE_OUT_MS = 200L
        /** When speech starts: out of the way before the first syllable is past. */
        private const val HANDOFF_FADE_OUT_MS = 110L
        private const val STALL_SOFTEN_AFTER_MS = 25_000L
        private const val STALL_SOFTEN_MS = 4_000L
        private const val STALL_LEVEL = 0.4f
        private const val STALL_STOP_AFTER_MS = 60_000L
    }
}
