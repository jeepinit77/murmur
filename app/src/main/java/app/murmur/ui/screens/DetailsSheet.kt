package app.murmur.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.murmur.container
import app.murmur.library.DocMeta
import app.murmur.library.Importer
import app.murmur.library.Origin
import app.murmur.text.Document
import app.murmur.text.ListeningTime
import app.murmur.web.PageMetadata
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** True when Open original has something to open: the web page, or a kept file that still exists. */
fun hasOriginal(context: Context, meta: DocMeta): Boolean =
    meta.source.startsWith("http") || context.container.library.originalFile(meta) != null

/** A short name for where an item came from: the site, or the file name. Null for shared text. */
fun sourceName(meta: DocMeta): String? = when {
    meta.source.startsWith("http") -> meta.siteName?.takeIf { it.isNotBlank() } ?: sourceLabel(meta.source)
    meta.source == "Shared text" -> null
    else -> meta.source
}

/** What an item is, where it came from and how it was added, with Open original when there is one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsSheet(meta: DocMeta, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val document by produceState<Document?>(null, meta.id) { value = context.container.library.load(meta.id) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            Text("Details", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 12.dp))
            SelectionContainer {
                Column {
                    DetailRow("Title", meta.title)
                    DetailRow("Type", typeName(meta.kind))
                    if (meta.source.startsWith("http")) {
                        meta.siteName?.takeIf { it.isNotBlank() }?.let { DetailRow("Site", it) }
                        DetailRow("Address", meta.source)
                    } else {
                        sourceName(meta)?.let { DetailRow("File", it) }
                    }
                    (meta.author ?: document?.author)?.takeIf { it.isNotBlank() }?.let { DetailRow("Author", it) }
                    PageMetadata.formatDate(document?.published)?.let { DetailRow("Published", it) }
                    DetailRow("Added", listOfNotNull(formatDay(meta.addedAt), howAdded(meta)).joinToString(" · "))
                    if (meta.wordCount > 0) {
                        val words = NumberFormat.getIntegerInstance(Locale.US).format(meta.wordCount)
                        DetailRow("Length", "$words words · ${ListeningTime.label(meta.wordCount)}")
                    }
                    document?.language?.let { languageName(it) }?.let { DetailRow("Language", it) }
                    if (meta.incomplete) DetailRow("Note", "May be incomplete")
                }
            }
            if (hasOriginal(context, meta)) {
                FilledTonalButton(
                    onClick = { onDismiss(); openOriginal(context, meta) },
                    modifier = Modifier.padding(top = 16.dp),
                ) { Text("Open original") }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

private fun typeName(kind: String): String = when (kind) {
    Importer.KIND_WEB -> "Web page"
    Importer.KIND_PDF -> "PDF"
    Importer.KIND_EPUB -> "EPUB"
    Importer.KIND_IMAGE -> "Image"
    else -> "Text"
}

/** How the item was added, e.g. "Shared from WhatsApp"; null for items added before this was recorded. */
private fun howAdded(meta: DocMeta): String? {
    val app = meta.sharedFrom
    return when (meta.via) {
        Origin.SHARED -> app?.let { "Shared from $it" } ?: "Shared"
        Origin.SELECTION -> app?.let { "Selected text in $it" } ?: "Selected text"
        Origin.OPENED -> app?.let { "Opened from $it" } ?: "Opened from another app"
        Origin.CLIPBOARD -> "Clipboard"
        Origin.PASTED -> "Pasted text"
        Origin.LINK -> "Web page link"
        Origin.PICKER -> "File picker"
        else -> null
    }
}

private fun formatDay(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
        .format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US))

private fun languageName(tag: String): String? =
    Locale.forLanguageTag(tag).getDisplayLanguage(Locale.US).takeIf { it.isNotBlank() && it != tag }
