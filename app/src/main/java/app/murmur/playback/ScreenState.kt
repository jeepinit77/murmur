package app.murmur.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the screen is on (including the lock screen), for skipping display-only work while it's off. */
class ScreenState(context: Context) {
    private val _on = MutableStateFlow(context.getSystemService(PowerManager::class.java).isInteractive)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> _on.value = true
                Intent.ACTION_SCREEN_OFF -> _on.value = false
            }
        }
    }

    init {
        // Screen on/off broadcasts only reach receivers registered at runtime.
        ContextCompat.registerReceiver(
            context.applicationContext, receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
