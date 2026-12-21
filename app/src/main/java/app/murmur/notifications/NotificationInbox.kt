package app.murmur.notifications

import android.content.Context
import android.util.Log
import app.murmur.playback.Interjection
import app.murmur.playback.PlaybackService
import app.murmur.playback.Reader
import app.murmur.playback.SoundCues
import app.murmur.settings.Settings
import app.murmur.text.Document
import app.murmur.voice.VoiceSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Notifications waiting to be read, kept in memory only. Shows Murmur's notification for each
 * batch and, when allowed, reads new batches automatically. Use from the main thread.
 */
class NotificationInbox(
    private val context: Context,
    private val settings: Settings,
    private val voices: VoiceSources,
    private val reader: Reader,
    private val cues: SoundCues,
    private val scope: CoroutineScope,
) {
    private val batcher = NotificationBatcher()
    private val autoPlayJobs = HashMap<Int, Job>()
    private val policy = AutoPlayPolicy(context, settings)

    fun offer(n: IncomingNotification) {
        val batch = batcher.offer(n) ?: return
        val autoPlayOn = batch.packageName in settings.autoPlayApps.value
        // Voice messages, photos, stickers and the like can't be read, so they're only worth
        // announcing when the app is read automatically. The batch is kept: a text message that
        // follows is offered with them.
        if (batch.nothingToRead && !autoPlayOn) return
        ReadNotifications.show(context, batch)
        if (autoPlayOn) {
            // Wait briefly so messages sent in quick succession are read together.
            autoPlayJobs.remove(batch.id)?.cancel()
            autoPlayJobs[batch.id] = scope.launch {
                delay(AUTO_PLAY_DELAY_MS)
                autoPlayJobs.remove(batch.id)
                if (batcher.get(batch.id) != null && voices.hasAnyInstalled() && policy.allows(batch.packageName)) {
                    if (settings.readingRule(batch.packageName).alertSound) cues.playAlert()
                    // The batch may have been played or dismissed during the alert.
                    if (batcher.get(batch.id) != null) autoPlay(batch.id)
                }
            }
        }
    }

    fun sourceRemoved(sourceKey: String) {
        batcher.removeSource(sourceKey)?.let { forget(it.id) }
    }

    /**
     * A batch for the reader. It is checked again when it starts: it must still be in the inbox
     * and, when [automatic], still allowed by its app's rule (headphones, Do Not Disturb, screen).
     * It leaves the inbox once reading starts; one that can't be read stays for manual Play.
     */
    fun interjection(id: Int, automatic: Boolean) = Interjection(
        key = "batch:$id",
        load = { if (mayRead(id, automatic)) peek(id) else null },
        onStart = { dismiss(id) },
        automatic = automatic,
    )

    private fun mayRead(id: Int, automatic: Boolean): Boolean {
        val batch = batcher.get(id) ?: return false
        return !automatic || policy.allows(batch.packageName)
    }

    /**
     * What to read for a batch, with a document id the library never stores. The batch stays in
     * the inbox until [dismiss], once reading has started.
     */
    fun peek(id: Int): Pair<String, Document>? {
        val batch = batcher.get(id) ?: return null
        return "${Reader.EPHEMERAL_PREFIX}${batch.id}:${System.nanoTime()}" to batch.toDocument(settings.readingRule(batch.packageName).parts)
    }

    fun dismiss(id: Int) {
        batcher.remove(id)
        forget(id)
    }

    fun clear() {
        val ids = batcher.all().map { it.id }
        batcher.clear()
        autoPlayJobs.values.forEach { it.cancel() }
        autoPlayJobs.clear()
        ReadNotifications.cancelAll(context, ids)
    }

    fun isEmpty(): Boolean = batcher.all().isEmpty()

    private fun forget(id: Int) {
        autoPlayJobs.remove(id)?.cancel()
        ReadNotifications.cancel(context, id)
    }

    private fun autoPlay(id: Int) {
        try {
            PlaybackService.speakNotification(context, id, automatic = true)
        } catch (e: Exception) {
            // Android may not allow starting a foreground service from the background. The process
            // is already running for the notification listener, so read it here instead.
            Log.w(TAG, "Couldn't start the playback service; reading in place", e)
            scope.launch { reader.interject(interjection(id, automatic = true)) }
        }
    }

    companion object {
        private const val TAG = "MurmurNotifications"
        private const val AUTO_PLAY_DELAY_MS = 4_000L
    }
}
