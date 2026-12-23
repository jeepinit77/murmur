package app.murmur.ui.screens

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.layout.Box
import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.container
import app.murmur.library.DocMeta
import app.murmur.R
import app.murmur.library.DocStatus
import app.murmur.library.ItemType
import app.murmur.library.isWebAddress
import app.murmur.library.refreshItem
import app.murmur.library.refreshLabel
import app.murmur.library.Imports
import app.murmur.library.PendingImportException
import app.murmur.text.ListeningTime
import app.murmur.web.SharedLink
import app.murmur.web.SiteSignInActivity
import app.murmur.web.UrlNormalizer
import android.content.Intent
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import app.murmur.library.LibraryStore
import app.murmur.library.Origin
import app.murmur.library.SearchHit
import app.murmur.text.Snippet
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.murmur.text.WebArticleExtractor
import app.murmur.ui.library.DocIcon
import app.murmur.ui.library.Equalizer
import app.murmur.ui.library.AppLogo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpen: (String) -> Unit,
    /** Opens a document with its find bar showing the query. */
    onOpenFind: (String, String) -> Unit,
    onVoices: () -> Unit,
    onSettings: () -> Unit,
    onNowPlaying: () -> Unit,
    onNotificationReading: () -> Unit,
) {
    val context = LocalContext.current
    val c = context.container
    val docs by c.library.docs.collectAsStateWithLifecycle()
    // Deleted items disappear at once but are only removed after the Undo message has gone.
    val snackbar = remember { SnackbarHostState() }
    var pendingDeletes by remember { mutableStateOf(emptySet<String>()) }
    val progress by c.library.progress.collectAsStateWithLifecycle()
    val state by c.reader.state.collectAsStateWithLifecycle()
    val playingContent by c.reader.content.collectAsStateWithLifecycle()
    val rewindSeconds by c.settings.rewindSeconds.collectAsStateWithLifecycle()
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    val installed by c.voices.installed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var addMenu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) } // "text" | "url"
    // The item whose Details sheet is open.
    var detailsId by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf<String?>(null) }
    var importJob by remember { mutableStateOf<Job?>(null) }
    val speed by c.settings.speed.collectAsStateWithLifecycle()
    var clipboardLink by remember { mutableStateOf<SharedLink?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var fullText by rememberSaveable { mutableStateOf(true) }
    var hits by remember { mutableStateOf<List<SearchHit>?>(null) }
    val notificationReading by c.settings.notificationReading.collectAsStateWithLifecycle()
    val finished by c.library.finished.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var typeFilter by rememberSaveable { mutableStateOf(TypeFilter.ALL) }
    var filterPanel by rememberSaveable { mutableStateOf(false) }
    var sort by remember { mutableStateOf(LibrarySort.entries.firstOrNull { it.name == c.settings.librarySort } ?: LibrarySort.ADDED) }
    val lastListened by c.library.lastListened.collectAsStateWithLifecycle()
    // Ids of selected items; selection mode is on while any are selected.
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val selecting = selected.isNotEmpty()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    var notificationTip by remember { mutableStateOf(!c.settings.notificationTipDismissed) }

    LaunchedEffect(searching, query, fullText, docs) {
        hits = null
        if (!searching || query.isBlank()) return@LaunchedEffect
        delay(250) // wait for typing to pause
        hits = c.library.search(query, fullText)
    }
    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }
    BackHandler(enabled = selecting) { selected = emptyList() }

    /** Removes items after the Undo message has gone, unless Undo is tapped. */
    fun deleteItems(ids: List<String>, message: String) {
        val removing = ids.toSet()
        val restoreInPlayer = c.reader.removeItems(removing)
        pendingDeletes = pendingDeletes + removing
        // The removal waits for the Undo message's outcome. It runs in the app's scope,
        // so leaving the library doesn't cancel it; without an answer it goes ahead.
        val undone = CompletableDeferred<Boolean>()
        c.appScope.launch {
            if (withTimeoutOrNull(UNDO_WINDOW_MS) { undone.await() } == true) return@launch
            val gone = c.library.docs.value.filter { it.id in removing }
            for (doc in gone) {
                c.reader.removeFromQueue(doc.id)
                c.library.delete(doc.id)
            }
            for (doc in gone) {
                val site = c.siteIcons.key(doc.source)
                if (site != null && c.library.docs.value.none { it.id !in removing && c.siteIcons.key(it.source) == site }) {
                    c.siteIcons.remove(doc.source)
                }
            }
        }
        scope.launch {
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long)
            val undo = result == SnackbarResult.ActionPerformed
            undone.complete(undo)
            if (undo) {
                pendingDeletes = pendingDeletes - removing
                restoreInPlayer()
            }
        }
    }

    // Offer a link the user just copied, unless it's already in the library or was dismissed.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(400) // clipboard reads need window focus
            val link = clipboardLinkText(context)?.let { SharedLink.parse(it) }
            val key = link?.let { UrlNormalizer.key(it.url) }
            clipboardLink = link?.takeIf { key != c.settings.dismissedClipboardKey && c.library.findByUrlKey(key!!) == null }
        }
    }

    fun doImport(block: suspend (onStage: (String) -> Unit) -> Imports.Outcome) {
        busy = true
        val command = c.reader.beginSelection()
        importJob = scope.launch {
            val loading = c.workingSounds.documentLoad()
            try {
                val outcome = block { stage = it }
                if (outcome.existing) Toast.makeText(context, R.string.resuming_saved, Toast.LENGTH_SHORT).show()
                val opened = c.reader.open(
                    outcome.meta.id, outcome.document,
                    startIndex = if (outcome.existing) null else 0, autoplay = installed.isNotEmpty(), command = command,
                )
                if (!opened) return@launch
                c.reader.state.value.notice?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                onOpen(outcome.meta.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PendingImportException) {
                c.cues.playError()
                Toast.makeText(context, "${e.message}. ${context.getString(R.string.saved_for_later)}", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                c.cues.playError()
                Toast.makeText(context, e.message ?: "Import failed", Toast.LENGTH_LONG).show()
            } finally {
                loading.close()
                busy = false
                stage = null
            }
        }
    }

    /** Reload and the Refresh items: the row stays where it is and playback isn't touched. */
    fun refresh(id: String) {
        if (busy) return
        busy = true
        importJob = scope.launch {
            try {
                c.refreshItem(id) { stage = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Couldn't refresh the text", Toast.LENGTH_LONG).show()
            } finally {
                busy = false
                stage = null
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) doImport { onStage -> c.imports.withOrigin(Origin.PICKER) { c.imports.save(c.importer.fromUri(uri, onStage = onStage)) } }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                val visible = docs.filter { it.id !in pendingDeletes && typeFilter.matches(it) && filter.matches(it, progress[it.id] ?: 0, it.id in finished) }
                // Links still waiting to import can't be Done.
                val chosen = docs.filter { it.id in selected && it.status == DocStatus.READY }
                SelectionTopBar(
                    count = selected.size,
                    allSelected = visible.isNotEmpty() && visible.all { it.id in selected },
                    anyUnfinished = chosen.any { it.id !in finished },
                    onClose = { selected = emptyList() },
                    onSelectAll = { selected = (selected + visible.map { it.id }).distinct() },
                    onSetFinished = { done ->
                        chosen.forEach { c.library.setFinished(it.id, done) }
                        selected = emptyList()
                    },
                    onAddToQueue = {
                        val ready = chosen.filter { it.id != state.docId && it.id !in state.queuedIds }
                        // In the order they appear in the library.
                        ready.forEach { c.reader.enqueue(it.id) }
                        Toast.makeText(context, if (ready.size == 1) "Added 1 item to Up next" else "Added ${ready.size} items to Up next", Toast.LENGTH_SHORT).show()
                        selected = emptyList()
                    },
                    onDelete = {
                        val ids = selected
                        selected = emptyList()
                        deleteItems(ids, if (ids.size == 1) "Deleted 1 item" else "Deleted ${ids.size} items")
                    },
                )
            } else if (searching) {
                SearchTopBar(
                    query = query,
                    placeholder = "Search library",
                    onQueryChange = { query = it },
                    onClose = { searching = false; query = "" },
                )
            } else {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppLogo(32.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Murmur", style = MaterialTheme.typography.headlineSmall)
                        }
                    },
                    scrollBehavior = scrollBehavior,
                    actions = {
                        if (docs.isNotEmpty()) IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "Search") }
                        if (docs.size > 1) {
                            IconButton(onClick = { filterPanel = true }) {
                                BadgedBox(badge = { if (typeFilter != TypeFilter.ALL || sort != LibrarySort.ADDED) Badge() }) {
                                    Icon(Icons.Default.Tune, "Filter and sort")
                                }
                            }
                        }
                        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                    },
                )
            }
        },
        floatingActionButton = {
            if (searching || selecting) return@Scaffold // no Add button while searching or selecting
            // One sized child: Scaffold drops zero-size children of this slot, which hid the menu.
            Box {
                // The label helps while the library is empty; afterwards the + is enough.
                ExtendedFloatingActionButton(
                    onClick = { addMenu = true },
                    icon = { Icon(Icons.Default.Add, if (docs.isEmpty()) null else "Add") },
                    text = { Text("Add") },
                    expanded = docs.isEmpty(),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Paste text") }, leadingIcon = { Icon(Icons.Default.ShortText, null) },
                        onClick = { addMenu = false; dialog = "text" },
                    )
                    DropdownMenuItem(
                        text = { Text("Web page link") }, leadingIcon = { Icon(Icons.Default.Link, null) },
                        onClick = { addMenu = false; dialog = "url" },
                    )
                    DropdownMenuItem(
                        text = { Text(if (c.importer.readsImages) "PDF, EPUB, text, HTML or image file" else "PDF, EPUB, text or HTML file") },
                        leadingIcon = { Icon(Icons.Default.Description, null) },
                        onClick = {
                            addMenu = false
                            val types = arrayOf("application/pdf", "application/epub+zip", "text/plain", "text/html")
                            picker.launch(if (c.importer.readsImages) types + "image/*" else types)
                        },
                    )
                }
            }
        },
        bottomBar = {
            if (state.docId != null) {
                val meta = docs.firstOrNull { it.id == state.docId }
                NowPlayingBar(
                    state = state,
                    content = playingContent,
                    reader = c.reader,
                    rewindSeconds = rewindSeconds,
                    expanded = playerExpanded,
                    onExpandedChange = { playerExpanded = it },
                    onVoices = onVoices,
                    onOpen = onNowPlaying,
                    source = meta?.source,
                    kind = meta?.kind,
                    meta = meta,
                    onDetails = { meta?.let { detailsId = it.id } },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stage.orEmpty(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { importJob?.cancel() }) { Text(stringResource(R.string.cancel)) }
                }
            }
            clipboardLink?.let { link ->
                ClipboardLinkCard(
                    link = link,
                    onAdd = {
                        clipboardLink = null
                        doImport { onStage -> c.imports.withOrigin(Origin.CLIPBOARD) { c.imports.link(link.url, link.titleHint, onStage) } }
                    },
                    onDismiss = {
                        c.settings.dismissedClipboardKey = UrlNormalizer.key(link.url)
                        clipboardLink = null
                    },
                )
            }
            // Suggest notification reading once the library is in use; never shown again after Dismiss.
            if (notificationTip && !notificationReading && !searching && installed.isNotEmpty() && docs.isNotEmpty()) {
                NotificationReadingCard(
                    onSetUp = onNotificationReading,
                    onDismiss = {
                        c.settings.notificationTipDismissed = true
                        notificationTip = false
                    },
                )
            }
            if (installed.isEmpty()) {
                Card(Modifier.fillMaxWidth().padding(16.dp).clickable(onClick = onVoices)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Download a voice to get started", style = MaterialTheme.typography.titleMedium)
                        Text("Reading is done entirely on your phone.")
                    }
                }
            }
            if (searching) {
                SearchResults(
                    hits = hits,
                    query = query,
                    fullText = fullText,
                    onFullTextChange = { fullText = it },
                    progress = progress,
                    finished = finished,
                    speed = speed,
                    onOpen = { hit ->
                        when {
                            hit.meta.status != DocStatus.READY -> Unit
                            hit.snippet != null -> onOpenFind(hit.meta.id, query.trim())
                            else -> onOpen(hit.meta.id)
                        }
                    },
                )
            } else if (docs.isEmpty()) {
                EmptyLibrary()
            } else {
                val types = remember(docs) { TypeFilter.entries.filter { t -> t == TypeFilter.ALL || docs.any { t.matches(it) } } }
                // A type that no longer has any items (all deleted) falls back to all types.
                if (typeFilter !in types) typeFilter = TypeFilter.ALL
                FilterChips(
                    selected = filter,
                    onChange = { filter = it },
                    type = typeFilter,
                    onTypeChange = { typeFilter = it },
                )
                if (filterPanel) {
                    FilterPanel(
                        status = filter,
                        onStatusChange = { filter = it },
                        type = typeFilter,
                        types = types,
                        sort = sort,
                        onTypeChange = { typeFilter = it },
                        onSortChange = {
                            sort = it
                            c.settings.librarySort = it.name
                        },
                        onDismiss = { filterPanel = false },
                    )
                }
                // Remembered so the player's state changes (every sentence) don't re-sort the library.
                val shown = remember(docs, pendingDeletes, typeFilter, filter, sort, progress, finished, lastListened) {
                    sort.apply(
                        docs.filter { it.id !in pendingDeletes && typeFilter.matches(it) && filter.matches(it, progress[it.id] ?: 0, it.id in finished) },
                        progress, finished, lastListened,
                    )
                }
                if (shown.isEmpty()) {
                    Text(
                        filter.emptyText, style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
                LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp)) {
                    itemsIndexed(shown, key = { _, doc -> doc.id }) { index, doc ->
                        val nowPlaying = state.docId == doc.id
                        // Inset dividers between rows, left out next to the highlighted row.
                        if (index > 0 && !nowPlaying && shown[index - 1].id != state.docId) {
                            HorizontalDivider(
                                Modifier.padding(start = 84.dp, end = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            )
                        }
                        DocRow(
                            doc = doc,
                            progress = progress[doc.id] ?: 0,
                            speed = speed,
                            finished = doc.id in finished,
                            nowPlaying = nowPlaying,
                            playing = nowPlaying && state.isPlaying,
                            selected = if (selecting) doc.id in selected else null,
                            onLongClick = { if (doc.id !in selected) selected = selected + doc.id },
                            onClick = {
                                if (selecting) {
                                    selected = if (doc.id in selected) selected - doc.id else selected + doc.id
                                } else if (doc.status == DocStatus.READY) {
                                    onOpen(doc.id)
                                } else {
                                    scope.launch { c.imports.retry(doc.id) }
                                    Toast.makeText(context, "Trying again", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRefresh = { refresh(doc.id) },
                            onOpenOriginal = { openOriginal(context, doc) },
                            onDetails = { detailsId = doc.id },
                            onSignIn = { context.startActivity(SiteSignInActivity.intent(context, doc.source, doc.id)) },
                            onSetFinished = { done -> c.library.setFinished(doc.id, done) },
                            onDelete = { deleteItems(listOf(doc.id), "Deleted “${doc.title}”") },
                        )
                    }
                }
            }
        }
    }

    detailsId?.let { id -> docs.firstOrNull { it.id == id } }?.let { DetailsSheet(it, onDismiss = { detailsId = null }) }

    when (dialog) {
        "text" -> TextInputDialog(
            title = "Paste text",
            icon = Icons.Default.ShortText,
            initial = clipboardText(context),
            singleLine = false,
            onDismiss = { dialog = null },
            onConfirm = { text -> dialog = null; doImport { onStage -> c.imports.withOrigin(Origin.PASTED) { c.imports.text(text, onStage = onStage) } } },
        )
        "url" -> TextInputDialog(
            title = "Web page link",
            icon = Icons.Default.Link,
            initial = clipboardText(context)?.takeIf { it.startsWith("http") },
            singleLine = true,
            onDismiss = { dialog = null },
            onConfirm = { url ->
                dialog = null
                val fixed = if (url.trim().startsWith("http")) url.trim() else "https://${url.trim()}"
                doImport { onStage -> c.imports.withOrigin(Origin.LINK) { c.imports.link(fixed, onStage = onStage) } }
            },
        )
    }
}

@Composable
private fun SearchResults(
    hits: List<SearchHit>?,
    query: String,
    fullText: Boolean,
    onFullTextChange: (Boolean) -> Unit,
    progress: Map<String, Int>,
    finished: Set<String>,
    speed: Float,
    onOpen: (SearchHit) -> Unit,
) {
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = fullText, onClick = { onFullTextChange(true) }, label = { Text("Full text") })
        FilterChip(selected = !fullText, onClick = { onFullTextChange(false) }, label = { Text("Titles only") })
    }
    when {
        query.isBlank() -> Unit
        hits == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        hits.isEmpty() -> Text(
            "No results", style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        )
        else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(hits, key = { it.meta.id }) { hit ->
                DocRow(
                    doc = hit.meta,
                    progress = progress[hit.meta.id] ?: 0,
                    speed = speed,
                    finished = hit.meta.id in finished,
                    showDate = true,
                    onClick = { onOpen(hit) },
                    snippet = hit.snippet,
                    matchCount = hit.count,
                )
            }
        }
    }
}

/** A top app bar holding a search field, with a back button that closes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchTopBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onSearch: () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close search") }
        },
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(placeholder, maxLines = 1) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch(); keyboard?.hide() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        actions = {
            actions()
            if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Close, "Clear") }
        },
    )
}

/**
 * Reading and Unread, the filters switched most often, as toggles: tapping the active one shows
 * everything again. All and Done are in the Filter panel. Filters chosen there (Done, a type)
 * also show here as chips with an X, so a filtered list never looks like missing items.
 */
@Composable
private fun FilterChips(
    selected: LibraryFilter,
    onChange: (LibraryFilter) -> Unit,
    type: TypeFilter,
    onTypeChange: (TypeFilter) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (type != TypeFilter.ALL) {
            item { RemovableChip(type.label, type.icon) { onTypeChange(TypeFilter.ALL) } }
        }
        if (selected == LibraryFilter.DONE) {
            item { RemovableChip(LibraryFilter.DONE.label, LibraryFilter.DONE.icon) { onChange(LibraryFilter.ALL) } }
        }
        items(listOf(LibraryFilter.READING, LibraryFilter.UNREAD)) { f ->
            FilterChip(
                selected = selected == f,
                onClick = { onChange(if (selected == f) LibraryFilter.ALL else f) },
                label = { Text(f.label) },
                leadingIcon = { Icon(f.icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
                shape = CircleShape,
            )
        }
    }
}

/** An active filter set in the Filter panel; tapping it removes the filter. */
@Composable
private fun RemovableChip(label: String, icon: ImageVector, onRemove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null, Modifier.size(InputChipDefaults.IconSize)) },
        trailingIcon = { Icon(Icons.Default.Close, "Remove filter", Modifier.size(InputChipDefaults.IconSize)) },
        shape = CircleShape,
    )
}

/** Bottom panel with the status and type filters and the sort order. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterPanel(
    status: LibraryFilter,
    onStatusChange: (LibraryFilter) -> Unit,
    type: TypeFilter,
    types: List<TypeFilter>,
    sort: LibrarySort,
    onTypeChange: (TypeFilter) -> Unit,
    onSortChange: (LibrarySort) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 16.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filter and sort", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (status != LibraryFilter.ALL || type != TypeFilter.ALL || sort != LibrarySort.ADDED) {
                    TextButton(onClick = {
                        onStatusChange(LibraryFilter.ALL)
                        onTypeChange(TypeFilter.ALL)
                        onSortChange(LibrarySort.ADDED)
                    }) { Text("Reset") }
                }
            }
            Text(
                "Status", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryFilter.entries.forEach { f ->
                    FilterChip(
                        selected = f == status,
                        onClick = { onStatusChange(f) },
                        label = { Text(f.label) },
                        leadingIcon = { Icon(f.icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
                        shape = CircleShape,
                    )
                }
            }
            Text(
                "Sort by", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibrarySort.entries.forEach { s ->
                    FilterChip(
                        selected = s == sort,
                        onClick = { onSortChange(s) },
                        label = { Text(s.label) },
                        leadingIcon = if (s == sort) {
                            { Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
                        } else {
                            null
                        },
                        shape = CircleShape,
                    )
                }
            }
            if (types.size > 2) {
                Text(
                    "Type", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    types.forEach { t ->
                        FilterChip(
                            selected = t == type,
                            onClick = { onTypeChange(t) },
                            label = { Text(t.label) },
                            leadingIcon = { Icon(t.icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
                            shape = CircleShape,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SnippetText(snippet: Snippet, matchCount: Int) {
    val mark = MaterialTheme.colorScheme.tertiaryContainer
    val onMark = MaterialTheme.colorScheme.onTertiaryContainer
    val text = remember(snippet, mark) {
        buildAnnotatedString {
            append(snippet.text)
            addStyle(SpanStyle(background = mark, color = onMark, fontWeight = FontWeight.Medium), snippet.start, snippet.end)
        }
    }
    Column(Modifier.padding(top = 4.dp)) {
        Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (matchCount > 1) {
            val max = LibraryStore.MAX_COUNTED_MATCHES
            Text(
                if (matchCount >= max) "$max+ matches" else "$matchCount matches",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun EmptyLibrary() {
    val files = if (LocalContext.current.container.importer.readsImages) "PDF, EPUB, HTML file or image" else "PDF, EPUB or HTML file"
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Nothing here yet", style = MaterialTheme.typography.titleMedium)
        Text("Share any article, text selection, $files to Murmur and it starts reading immediately. You can also tap Add.")
        Text("Tip: select text in any app and choose “Read aloud”.", style = MaterialTheme.typography.bodySmall)
    }
}

/** Library order. The list from the library is newest first. */
private enum class LibrarySort(val label: String) {
    ADDED("Date added"), LISTENED("Last listened"), TITLE("Title"), TIME_LEFT("Time left");

    fun apply(docs: List<DocMeta>, progress: Map<String, Int>, finished: Set<String>, listened: Map<String, Long>): List<DocMeta> = when (this) {
        ADDED -> docs
        // Items not listened to yet follow, newest first.
        LISTENED -> docs.sortedByDescending { listened[it.id] ?: 0L }
        TITLE -> {
            val collator = java.text.Collator.getInstance().apply { strength = java.text.Collator.PRIMARY }
            docs.sortedWith(compareBy(collator) { WebArticleExtractor.displayTitle(it.title, it.source).trimStart('"', '“', '\'', '‘') })
        }
        // Shortest first; done items and items not yet counted go last.
        TIME_LEFT -> docs.sortedBy { d ->
            if (d.id in finished || d.wordCount <= 0 || d.segmentCount <= 0) Double.MAX_VALUE
            else d.wordCount * (1.0 - (progress[d.id] ?: 0).toDouble() / d.segmentCount)
        }
    }
}

/** What kind of item: web page, PDF, book, image, shared text or text file. */
private enum class TypeFilter(val label: String) {
    ALL("All types"), WEB("Web pages"), PDF("PDFs"), BOOK("Books"), IMAGE("Images"), SHARED("Shared text"), FILE("Text files");

    val icon: ImageVector
        get() = when (this) {
            ALL -> Icons.Default.Category
            WEB -> Icons.Default.Link
            PDF -> Icons.Default.PictureAsPdf
            BOOK -> Icons.Default.MenuBook
            IMAGE -> Icons.Default.Image
            SHARED -> Icons.Default.ShortText
            FILE -> Icons.Default.Description
        }

    fun matches(doc: DocMeta): Boolean = when (this) {
        ALL -> true
        WEB -> doc.type == ItemType.WEB
        PDF -> doc.type == ItemType.PDF
        BOOK -> doc.type == ItemType.EPUB
        IMAGE -> doc.type == ItemType.IMAGE
        SHARED -> doc.type == ItemType.TEXT && doc.source == "Shared text"
        FILE -> doc.type == ItemType.TEXT && doc.source != "Shared text"
    }
}

/** Replaces the library's top bar while items are selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    anyUnfinished: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onSetFinished: (Boolean) -> Unit,
    onAddToQueue: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cancel selection") } },
        title = { Text("$count selected") },
        actions = {
            if (!allSelected) IconButton(onClick = onSelectAll) { Icon(Icons.Default.SelectAll, "Select all") }
            IconButton(onClick = { onSetFinished(anyUnfinished) }) {
                Icon(if (anyUnfinished) Icons.Default.DoneAll else Icons.Default.RemoveDone, if (anyUnfinished) "Mark as done" else "Mark as unread")
            }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Delete") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Add to Up next") }, onClick = { menu = false; onAddToQueue() })
                }
            }
        },
    )
}

/** How the library list is narrowed down by the chips under the top bar. */
private enum class LibraryFilter(val label: String) {
    ALL("All"), READING("Reading"), UNREAD("Unread"), DONE("Done");

    val icon: ImageVector
        get() = when (this) {
            ALL -> Icons.AutoMirrored.Filled.List
            READING -> Icons.Default.PlayCircleOutline
            UNREAD -> Icons.Default.RadioButtonUnchecked
            DONE -> Icons.Default.Check
        }

    fun matches(doc: DocMeta, progress: Int, finished: Boolean): Boolean = when (this) {
        ALL -> true
        DONE -> finished
        READING -> !finished && progress > 0
        UNREAD -> !finished && progress <= 0
    }

    val emptyText: String
        get() = when (this) {
            ALL -> "Nothing here yet"
            READING -> "Nothing in progress"
            UNREAD -> "Nothing unread"
            DONE -> "Nothing marked as done"
        }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DocRow(
    doc: DocMeta,
    progress: Int,
    speed: Float,
    onClick: () -> Unit,
    finished: Boolean = false,
    /** The item loaded in the player; [playing] says whether it's being read right now. */
    nowPlaying: Boolean = false,
    playing: Boolean = false,
    showDate: Boolean = false,
    /** Null outside selection mode; otherwise whether this item is selected. */
    selected: Boolean? = null,
    /** Null disables long press (search results). */
    onLongClick: (() -> Unit)? = null,
    onRefresh: () -> Unit = {},
    onOpenOriginal: () -> Unit = {},
    onDetails: () -> Unit = {},
    onSignIn: () -> Unit = {},
    onSetFinished: (Boolean) -> Unit = {},
    /** Null hides the More options menu, as in search results. */
    onDelete: (() -> Unit)? = null,
    snippet: Snippet? = null,
    matchCount: Int = 0,
) {
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(MaterialTheme.shapes.large)
            .background(
                when {
                    selected == true -> colors.secondaryContainer
                    nowPlaying -> colors.primaryContainer.copy(alpha = 0.55f)
                    else -> Color.Transparent
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = if (onLongClick != null) "Select" else null)
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected == true) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(colors.primary),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Check, "Selected", tint = colors.onPrimary) }
        } else {
            DocIcon(doc.source, doc.kind, doc.status)
        }
        Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp)) {
            Text(
                WebArticleExtractor.displayTitle(doc.title, doc.source),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            when (doc.status) {
                DocStatus.PENDING -> Text(
                    listOfNotNull(sourceLabel(doc.source), "Waiting for network").joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                DocStatus.FAILED -> Text(
                    (doc.error ?: "Couldn't import") + " · Tap to try again",
                    style = MaterialTheme.typography.bodyMedium, color = colors.error,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                DocStatus.READY -> Text(
                    listOfNotNull(
                        doc.author,
                        sourceLabel(doc.source),
                        when {
                            finished -> "Done"
                            doc.wordCount > 0 -> ListeningTime.remainingLabel(doc.wordCount, progress, doc.segmentCount, speed)
                            else -> null
                        },
                        if (showDate) DateUtils.getRelativeTimeSpanString(doc.addedAt).toString() else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            snippet?.let { SnippetText(it, matchCount) }
            if (doc.incomplete && doc.status == DocStatus.READY) {
                Text(
                    "May be incomplete", style = MaterialTheme.typography.labelMedium,
                    color = colors.tertiary, modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (doc.status == DocStatus.READY && doc.segmentCount > 0) {
                val fraction = if (finished) 1f else (progress.toFloat() / doc.segmentCount).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(4.dp),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHighest,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
        if (nowPlaying) {
            Equalizer(
                playing = playing,
                modifier = Modifier.padding(horizontal = 4.dp)
                    .semantics { contentDescription = if (playing) "Playing" else "Paused" },
            )
        }
        if (onDelete != null && selected == null) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (doc.status == DocStatus.READY) {
                        if (finished) {
                            DropdownMenuItem(text = { Text("Mark as unread") }, onClick = { menu = false; onSetFinished(false) })
                        } else {
                            DropdownMenuItem(text = { Text("Mark as done") }, onClick = { menu = false; onSetFinished(true) })
                        }
                    }
                    refreshLabel(context, doc)?.let { label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onRefresh() })
                    }
                    if (hasOriginal(context, doc)) {
                        DropdownMenuItem(text = { Text("Open original") }, onClick = { menu = false; onOpenOriginal() })
                    }
                    DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; onDetails() })
                    if (doc.isWeb) {
                        DropdownMenuItem(text = { Text("Sign in to site") }, onClick = { menu = false; onSignIn() })
                    }
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun ClipboardLinkCard(link: SharedLink, onAdd: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ContentPaste, null)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Add link from clipboard", style = MaterialTheme.typography.titleSmall)
                Text(
                    link.titleHint ?: UrlNormalizer.displayHost(link.url) ?: link.url,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onAdd) { Text("Add") }
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Dismiss") }
        }
    }
}

@Composable
private fun NotificationReadingCard(onSetUp: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Notifications, null)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Read notifications aloud", style = MaterialTheme.typography.titleSmall)
                Text("Choose apps whose notifications Murmur can read to you.", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onSetUp) { Text("Set up") }
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Dismiss") }
        }
    }
}

/** Opens the kept file (PDF, EPUB, HTML or image) in another app, or the web page an article came from. */
fun openOriginal(context: Context, meta: DocMeta) {
    val file = context.container.library.originalFile(meta)
    if (file == null) {
        if (meta.isWeb) openInBrowser(context, meta.source)
        else Toast.makeText(context, "The original file is no longer on this phone", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure { Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show() }
}

fun openInBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show() }
}

internal fun sourceLabel(source: String): String =
    if (isWebAddress(source)) source.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
    else source

private var lastClipTimestamp = 0L

/**
 * The clipboard text when it probably holds a new link. Only the clip's description is checked
 * first, which doesn't trigger Android's "pasted from your clipboard" message, so the clip is
 * read only when it's new and (on Android 12+) classified as a link.
 */
private fun clipboardLinkText(context: Context): String? = runCatching {
    val cm = context.getSystemService(ClipboardManager::class.java)
    val desc = cm.primaryClipDescription ?: return null
    if (!desc.hasMimeType("text/*")) return null
    if (desc.timestamp == lastClipTimestamp) return null
    lastClipTimestamp = desc.timestamp
    if (Build.VERSION.SDK_INT >= 31) {
        if (desc.classificationStatus != ClipDescription.CLASSIFICATION_COMPLETE) return null
        if (desc.getConfidenceScore(TextClassifier.TYPE_URL) < 0.5f) return null
    }
    clipboardText(context)
}.getOrNull()

private fun clipboardText(context: Context): String? = runCatching {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
}.getOrNull()

@Composable
fun TextInputDialog(
    title: String,
    icon: ImageVector,
    initial: String?,
    singleLine: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    // The cursor goes at the end of any text taken from the clipboard.
    var value by remember { mutableStateOf(TextFieldValue(initial.orEmpty(), TextRange(initial.orEmpty().length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(icon, contentDescription = null) },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = singleLine,
                keyboardOptions = if (singleLine) KeyboardOptions(keyboardType = KeyboardType.Uri) else KeyboardOptions.Default,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (singleLine) 0.dp else 160.dp, max = 360.dp)
                    .focusRequester(focus),
            )
        },
        confirmButton = { TextButton(enabled = value.text.isNotBlank(), onClick = { onConfirm(value.text) }) { Text("Read") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** How long Undo is offered after deleting a library item. */
private const val UNDO_WINDOW_MS = 15_000L
