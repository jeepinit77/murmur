package app.murmur.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.core.content.ContextCompat

/** One Android focus request and unplug receiver for the whole listening session. */
class PlaybackFocus internal constructor(
    private val request: (Boolean, (Int) -> Unit) -> AutoCloseable?,
) {
    constructor(context: Context) : this({ transient, listener -> context.requestFocus(transient, listener) })

    private class Session(val transient: Boolean) {
        lateinit var handle: AutoCloseable
    }

    private var active: Session? = null

    fun ensure(transient: Boolean, onChange: (Int) -> Unit): Boolean {
        if (active?.transient == transient) return true
        release()
        val session = Session(transient)
        session.handle = request(transient) { change ->
            // Ignore callbacks queued before release, including a late gain after Pause.
            if (active === session) onChange(change)
        } ?: return false
        active = session
        return true
    }

    fun release() {
        val session = active ?: return
        active = null
        session.handle.close()
    }
}

private fun Context.requestFocus(transient: Boolean, onChange: (Int) -> Unit): AutoCloseable? {
    val audio = getSystemService(AudioManager::class.java)
    val gain = if (transient) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN
    val request = AudioFocusRequest.Builder(gain)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setOnAudioFocusChangeListener(onChange)
        .build()
    val result = audio.requestAudioFocus(request)
    PlaybackLog.i("MurmurFocus", "Request gain=$gain result=$result")
    if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                PlaybackLog.i("MurmurFocus", "Output disconnected")
                onChange(AudioManager.AUDIOFOCUS_LOSS)
            }
        }
    }
    ContextCompat.registerReceiver(
        this, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    return AutoCloseable {
        unregisterReceiver(receiver)
        audio.abandonAudioFocusRequest(request)
    }
}
