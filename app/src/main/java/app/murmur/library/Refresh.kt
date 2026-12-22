package app.murmur.library

import android.content.Context
import app.murmur.AppContainer
import app.murmur.container
import app.murmur.text.Document
import kotlinx.coroutines.CancellationException

/**
 * Reload, Refresh PDF text and Refresh image text, wherever they're chosen: fetches or reads the
 * item again, keeps its place, and updates the player if the item is loaded there, without
 * starting or stopping what's playing. Plays the loading sound, and the error sound on failure;
 * the caller shows the message.
 */
suspend fun AppContainer.refreshItem(id: String, onStage: (String) -> Unit = {}): Document {
    val loading = workingSounds.documentLoad()
    try {
        val (outcome, index) = imports.reload(id, onStage)
        reader.replaceDocument(id, outcome.document, index)
        return outcome.document
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        cues.playError()
        throw e
    } finally {
        loading.close()
    }
}

/** The menu item that runs [refreshItem] on [meta], or null when there's nothing to read again. */
fun refreshLabel(context: Context, meta: DocMeta): String? = when {
    meta.status != DocStatus.READY -> null
    meta.isWeb -> "Reload"
    !meta.hasSavedPdf && !meta.hasSavedImage -> null
    context.container.library.originalFile(meta) == null -> null
    meta.hasSavedPdf -> "Refresh PDF text"
    else -> "Refresh image text"
}
