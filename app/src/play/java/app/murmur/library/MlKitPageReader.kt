package app.murmur.library

import android.graphics.Bitmap
import app.murmur.text.OcrLine
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutionException

/**
 * On-device text recognition (ML Kit, Latin script) through Google Play services, which
 * downloads the model itself, so it adds almost nothing to the app's size.
 */
class MlKitPageReader : PageReader {

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override fun read(page: Bitmap): List<OcrLine> {
        val result = try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(page, 0)))
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is MlKitException && cause.errorCode == MlKitException.UNAVAILABLE) {
                throw ImportException(
                    "Google Play services is still downloading text recognition. Try again in a few minutes.",
                    retryable = true,
                )
            }
            throw ImportException("Couldn't read the text in this PDF")
        }
        var n = 0
        return result.textBlocks.flatMapIndexed { b, block ->
            block.lines.map { line ->
                // Without a position, lines are stacked one under another so none look side by side.
                val box = line.boundingBox ?: android.graphics.Rect(0, n * 100, 1, n * 100 + 50)
                n++
                OcrLine(line.text, box.left, box.top, box.right, box.bottom, b)
            }
        }
    }
}
