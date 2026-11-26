package app.murmur.playback

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Playback events written to a file in the app's storage as well as to logcat. Logcat is shared
 * with every app and rolls over within minutes, so this file is what explains a pause or a wrong
 * voice after the fact. Read it with:
 *   adb shell run-as app.murmur cat files/logs/playback.log
 * Two files of [MAX_BYTES] each are kept (playback.log and playback.old.log), several days of use.
 */
object PlaybackLog {

    private const val MAX_BYTES = 512 * 1024L
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "murmur-log") }
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    @Volatile private var dir: File? = null

    fun init(context: Context) {
        dir = File(context.filesDir, "logs").apply { mkdirs() }
    }

    fun i(tag: String, message: String) = write("I", tag, message, null).also { Log.i(tag, message) }

    fun w(tag: String, message: String, e: Throwable? = null) = write("W", tag, message, e).also { Log.w(tag, message, e) }

    fun e(tag: String, message: String, e: Throwable? = null) = write("E", tag, message, e).also { Log.e(tag, message, e) }

    private fun write(level: String, tag: String, message: String, e: Throwable?) {
        val folder = dir ?: return
        val now = Date()
        writer.execute {
            // Formatted here: SimpleDateFormat isn't thread-safe, and this thread is its only user.
            val line = buildString {
                append(time.format(now)).append(' ').append(level).append('/').append(tag).append(": ").append(message)
                if (e != null) append(" | ").append(e.javaClass.simpleName).append(": ").append(e.message)
                append('\n')
            }
            runCatching {
                val file = File(folder, "playback.log")
                if (file.length() > MAX_BYTES) file.renameTo(File(folder, "playback.old.log").apply { delete() })
                file.appendText(line)
            }
        }
    }
}
