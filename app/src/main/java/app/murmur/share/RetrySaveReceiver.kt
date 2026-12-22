package app.murmur.share

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.murmur.playback.ShareNotifications
import app.murmur.playback.SpeakRequest

/** Retry on a failed Save for later: dismisses the notification and saves again with [SaveWorker]. */
class RetrySaveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getIntExtra(ShareNotifications.EXTRA_DISMISS, 0).takeIf { it != 0 }?.let { ShareNotifications.cancel(context, it) }
        SpeakRequest.fromServiceIntent(intent)?.let { SaveWorker.enqueue(context.applicationContext, it) }
    }

    companion object {
        fun intent(context: Context, request: SpeakRequest, notificationId: Int): Intent =
            Intent(context, RetrySaveReceiver::class.java)
                .putExtra(ShareNotifications.EXTRA_DISMISS, notificationId)
                .also { request.writeTo(context, it) }
    }
}
