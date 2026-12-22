package app.murmur.share

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import app.murmur.R
import app.murmur.container
import app.murmur.playback.PlaybackService
import app.murmur.playback.ShareAction
import app.murmur.playback.SpeakRequest
import app.murmur.library.DocMeta
import app.murmur.library.Origin
import app.murmur.settings.SavedPageMode
import app.murmur.settings.ShareMode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import app.murmur.ui.MainActivity

/**
 * The T2S-style "share → it just starts talking" path.
 *
 * This activity never draws anything: it turns the incoming intent into a [SpeakRequest],
 * starts [PlaybackService] as a foreground service (allowed because we are momentarily the
 * foreground app), and finishes, leaving the user in the app they shared from. A shared file is
 * copied first, so the see-through screen stays until that's done. The media notification then
 * provides pause/skip controls.
 */
class ShareToSpeakActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var handedOver = false
        try {
            handedOver = handle(intent)
        } finally {
            if (!handedOver) close(this)
        }
    }

    /** Returns true when [start] took over, which closes this screen itself once it's done. */
    private fun handle(intent: Intent): Boolean {
        val request = parse(intent, this)
        if (request == null) {
            Toast.makeText(this, R.string.nothing_to_read, Toast.LENGTH_SHORT).show()
            return false
        }
        if (!checkVoice(this)) return false
        // Shared with Read aloud (from the app icon or the shortcut): rank the shortcut higher.
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) ShareShortcuts.reportUsed(this)
        savedCopyToAskAbout(request)?.let { saved ->
            startActivity(SavedPageActivity.intent(this, request, saved.title))
            return false
        }
        if (droppedFiles(intent) > 0) Toast.makeText(this, R.string.only_first_file, Toast.LENGTH_LONG).show()
        start(this, request)
        return true
    }

    /**
     * A saved copy of a shared link, when the user wants to be asked whether to resume it.
     * The library index is in memory once loaded; the timeout only matters on a cold start.
     */
    private fun savedCopyToAskAbout(request: SpeakRequest): DocMeta? {
        val c = container
        if (c.settings.savedPageMode.value != SavedPageMode.ASK) return null
        val url = request.linkUrl() ?: return null
        return runBlocking { withTimeoutOrNull(1_000) { c.imports.savedCopy(url) } }
    }

    companion object {
        /**
         * True when a voice is installed. Otherwise, on a first run, says so and opens the voice
         * picker, since there is nothing to speak with yet.
         */
        fun checkVoice(context: Context): Boolean {
            if (context.container.voices.hasAnyInstalled()) return true
            Toast.makeText(context, R.string.need_voice, Toast.LENGTH_LONG).show()
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_VOICES)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }

        /**
         * Hands [request] to the playback service (or Save for later's job), says whether it's
         * reading or queued, and closes [activity]. A shared file is copied first, off the main
         * thread, while [activity] still holds the permission to read it, so the screen stays
         * open (it's see-through) until the copy is done.
         */
        fun start(activity: Activity, request: SpeakRequest) {
            val app = activity.applicationContext
            Thread {
                val prepared = runCatching {
                    val local = request.withLocalCopy(activity)
                    // Saving plays nothing, so it runs as a background job rather than in the
                    // playback service; the job says when the item is ready.
                    if (request.action == ShareAction.SAVE) {
                        SaveWorker.enqueue(app, local)
                        null
                    } else {
                        PlaybackService.speakIntent(app, local)
                    }
                }
                activity.runOnUiThread {
                    prepared.onSuccess { intent ->
                        if (intent != null) handOver(activity, request, intent)
                    }.onFailure {
                        Log.w(TAG, "Couldn't prepare the shared item", it)
                        Toast.makeText(app, R.string.nothing_to_read, Toast.LENGTH_SHORT).show()
                    }
                    close(activity)
                }
            }.start()
        }

        private fun handOver(activity: Activity, request: SpeakRequest, intent: Intent) {
            val c = activity.container
            // Checked before starting, since the service may be busy with this share a moment later.
            val queueWhenBusy = request.action == ShareAction.QUEUE || c.settings.shareMode.value == ShareMode.QUEUE
            val queued = queueWhenBusy && c.reader.isBusy()
            ContextCompat.startForegroundService(activity, intent)
            Toast.makeText(activity, if (queued) R.string.queued else R.string.reading, Toast.LENGTH_SHORT).show()
        }

        private fun close(activity: Activity) {
            activity.finish()
            activity.overridePendingTransition(0, 0)
        }

        /** Files in a several-file share that aren't read: only the first one is. */
        private fun droppedFiles(intent: Intent): Int {
            if (intent.action != Intent.ACTION_SEND_MULTIPLE) return 0
            if (!intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT).isNullOrEmpty()) return 0
            val streams = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            return ((streams?.size ?: 0) - 1).coerceAtLeast(0)
        }

        private const val TAG = "ShareToSpeak"

        /** Marks the Read aloud shortcut's clipboard text, sent by Murmur itself. */
        const val EXTRA_FROM_CLIPBOARD = "app.murmur.extra.FROM_CLIPBOARD"

        /**
         * The text, link or file shared in [intent], if there is one, with how it arrived and the
         * app that sent it to [activity].
         */
        fun parse(intent: Intent, activity: Activity): SpeakRequest? {
            val request = parseContent(intent) ?: return null
            val clipboard = intent.getBooleanExtra(EXTRA_FROM_CLIPBOARD, false) && Origin.fromSelf(activity)
            val via = when {
                clipboard -> Origin.CLIPBOARD
                intent.action == Intent.ACTION_PROCESS_TEXT -> Origin.SELECTION
                intent.action == Intent.ACTION_VIEW -> Origin.OPENED
                else -> Origin.SHARED
            }
            return request.copy(via = via, sharedFrom = if (clipboard) null else Origin.senderName(activity))
        }

        private fun parseContent(intent: Intent): SpeakRequest? {
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE)
            return when (intent.action) {
                Intent.ACTION_PROCESS_TEXT ->
                    intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                        ?.takeIf { it.isNotBlank() }?.let { SpeakRequest(text = it) }

                Intent.ACTION_SEND -> {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    val html = intent.getStringExtra(Intent.EXTRA_HTML_TEXT)
                    val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    when {
                        stream != null -> SpeakRequest(uri = stream, mime = intent.type, subject = subject)
                        !text.isNullOrBlank() -> SpeakRequest(text = text, subject = subject)
                        !html.isNullOrBlank() -> SpeakRequest(html = html, subject = subject)
                        else -> null
                    }
                }

                // "Open with" on a web link.
                Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "http" || it.scheme == "https" }
                    ?.let { SpeakRequest(text = it.toString(), subject = subject) }

                Intent.ACTION_SEND_MULTIPLE -> {
                    val texts = intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.map { it.toString() }
                    val streams = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    when {
                        !texts.isNullOrEmpty() -> SpeakRequest(text = texts.joinToString("\n\n"), subject = subject)
                        !streams.isNullOrEmpty() -> SpeakRequest(uri = streams.first(), mime = intent.type, subject = subject)
                        else -> null
                    }
                }

                else -> null
            }
        }
    }
}
