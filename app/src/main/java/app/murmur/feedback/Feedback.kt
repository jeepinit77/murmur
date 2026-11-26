package app.murmur.feedback

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import app.murmur.BuildConfig
import java.io.File

/**
 * Opens an email to the developer with the app version, the phone model and the playback log
 * attached. Nothing is sent until the user sends the email.
 */
object Feedback {

    const val ADDRESS = "jumblemint@gmail.com"

    fun send(context: Context) {
        val version = "Murmur ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR})"
        val body = buildString {
            append("\n\n\n---\n")
            append(version).append('\n')
            append("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
        }
        val subject = "$version feedback"
        val log = logFile(context)?.let { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }
        // Email apps are the ones that handle mailto: links. A send with a selector would limit the
        // choice to them too, but Android 16 refuses it when the app's compose screen differs.
        val emailApps = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0)
            .map { it.activityInfo.packageName }
            .distinct()
        fun withAttachment(pkg: String) = Intent(Intent.ACTION_SEND).apply {
            setPackage(pkg)
            type = "text/plain"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(ADDRESS))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            if (log != null) {
                putExtra(Intent.EXTRA_STREAM, log)
                clipData = ClipData.newRawUri(null, log)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val attempts = buildList {
            val sends = emailApps.map(::withAttachment)
                .filter { it.resolveActivity(context.packageManager) != null }
            when (sends.size) {
                0 -> Unit
                1 -> add(sends[0])
                else -> add(
                    Intent.createChooser(sends[0], "Send feedback")
                        .putExtra(Intent.EXTRA_INITIAL_INTENTS, sends.drop(1).toTypedArray()),
                )
            }
            // Without the log, for email apps that can't take an attachment.
            add(
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(ADDRESS))
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                },
            )
        }
        for (intent in attempts) {
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        Toast.makeText(context, "No email app found. Send feedback to $ADDRESS.", Toast.LENGTH_LONG).show()
    }

    /** Both playback log files, oldest first, copied into one file other apps can read. */
    private fun logFile(context: Context): File? = runCatching {
        val logs = File(context.filesDir, "logs")
        val parts = listOf("playback.old.log", "playback.log").map { File(logs, it) }.filter { it.exists() }
        if (parts.isEmpty()) return null
        val out = File(context.cacheDir, "feedback").apply { mkdirs() }.let { File(it, "murmur-playback-log.txt") }
        out.writeText(parts.joinToString("") { it.readText() })
        out
    }.getOrNull()
}
