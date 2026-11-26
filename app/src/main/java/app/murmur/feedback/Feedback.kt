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
        val log = logFile(context)
        val email = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(ADDRESS))
            putExtra(Intent.EXTRA_SUBJECT, "$version feedback")
            putExtra(Intent.EXTRA_TEXT, body)
            if (log != null) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", log)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            // Only email apps, not every app that accepts text.
            selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        }
        try {
            context.startActivity(email)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No email app found. Send feedback to $ADDRESS.", Toast.LENGTH_LONG).show()
        }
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
