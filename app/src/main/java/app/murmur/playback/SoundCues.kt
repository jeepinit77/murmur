package app.murmur.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import app.murmur.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Short sounds: a falling two-note sound when reading can't start, and the rising alert played
 * before a notification is read automatically. The looping sounds while something loads are
 * [WorkingSounds].
 */
class SoundCues(private val reader: Reader, private val settings: Settings, private val scope: CoroutineScope) {

    fun start() {
        scope.launch {
            var last: String? = reader.state.value.error
            reader.state.collect { s ->
                if (s.error != null && s.error != last) playError()
                last = s.error
            }
        }
    }

    /** For failures that don't reach the player, such as an import that fails while something else keeps playing. */
    fun playError() {
        if (!settings.soundCues.value) return
        scope.launch(Dispatchers.Default) {
            runCatching { playErrorTone() }.onFailure { Log.w(TAG, "Error sound failed", it) }
        }
    }

    /** Plays the alert before a notification is read automatically, and returns when it has finished. */
    suspend fun playAlert() = withContext(Dispatchers.Default) {
        runCatching { playNotes(listOf(783.99, 1046.5), ALERT_VOLUME) }.onFailure { Log.w(TAG, "Alert sound failed", it) }
        Unit
    }

    private fun attributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun format() = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
        .setSampleRate(RATE)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .build()

    /** Two soft notes falling a major third (E5 to C5). */
    private fun playErrorTone() = playNotes(listOf(659.25, 523.25), ERROR_VOLUME)

    /** Short soft notes in sequence (the error tone falls, the alert rises a fourth, G5 to C6). */
    private fun playNotes(frequencies: List<Double>, volume: Double) {
        val noteLen = (RATE * 0.17).toInt()
        val gap = (RATE * 0.03).toInt()
        val samples = FloatArray(noteLen * frequencies.size + gap * (frequencies.size - 1) + RATE / 10)
        fun note(start: Int, f: Double) {
            for (i in 0 until noteLen) {
                val t = i / RATE.toDouble()
                val attack = min(1.0, t / 0.012)
                val env = attack * exp(-t * 9.0)
                val v = sin(2 * PI * f * t) + 0.25 * sin(2 * PI * 2 * f * t)
                samples[start + i] += (v * env * volume).toFloat()
            }
        }
        frequencies.forEachIndexed { i, f -> note(i * (noteLen + gap), f) }
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes())
            .setAudioFormat(format())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 4)
            .build()
        try {
            track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            track.play()
            Thread.sleep(samples.size * 1000L / RATE + 50)
        } finally {
            runCatching { track.release() }
        }
    }

    companion object {
        private const val TAG = "MurmurCues"
        private const val RATE = 44_100
        private const val ERROR_VOLUME = 0.22
        private const val ALERT_VOLUME = 0.2
    }
}
