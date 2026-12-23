package app.murmur.ui.screens

import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.AppContainer
import app.murmur.container
import app.murmur.voice.DownloadState
import app.murmur.voice.Gender
import app.murmur.voice.PcmVoiceSource
import app.murmur.voice.PlayingVoiceSource
import app.murmur.voice.TransientSpeechException
import app.murmur.voice.Voice
import app.murmur.voice.VoicePackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// ---- Voice: choose one of the voices you have -----------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicesScreen(onDone: () -> Unit, onDownloads: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val all by c.voices.voices.collectAsStateWithLifecycle()
    val installed by c.voices.installed.collectAsStateWithLifecycle()
    val selected by c.settings.voice.collectAsStateWithLifecycle()
    val selectedOnOpen by rememberSaveable { mutableStateOf(c.settings.voice.value) }
    val deviceLanguage = remember { Locale.getDefault().language }
    val deviceLocale = remember { Locale.getDefault().toLanguageTag() }
    val scope = rememberCoroutineScope()

    var genderFilter by rememberSaveable { mutableStateOf<Gender?>(null) }
    var languageFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var engineFilter by rememberSaveable { mutableStateOf<String?>(null) }
    // Voices can be deleted in Google's app while this screen is in the background.
    LifecycleResumeEffect(Unit) {
        c.voices.activateAll()
        c.voices.refresh()
        onPauseOrDispose { }
    }
    var previewing by remember { mutableStateOf<String?>(null) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    // An article that was playing when a sample started; it plays again when this screen closes.
    var resumeAfterPreview by remember { mutableStateOf<(() -> Unit)?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            previewJob?.cancel()
            resumeAfterPreview?.invoke()
        }
    }

    val mine = all.filter { it.id in installed }
    // Two downloads can contain a voice with the same name (e.g. Bella); name the download then.
    val duplicateNames = mine.groupBy { it.name }.filterValues { it.size > 1 }.keys
    val shown = mine
        .filter { genderFilter == null || it.gender == genderFilter }
        .filter { languageFilter == null || it.language == languageFilter }
        .filter { engineFilter == null || it.engine == engineFilter }
        .sortedWith(
            // The voice that was current when the screen opened goes first. Not the live
            // selection: tapping a voice must not move it while you're looking at the list.
            compareBy<Voice> { it.id != selectedOnOpen }
                // The phone's own locale (e.g. English (US)) before other regions of its language.
                .thenBy { it.language != deviceLocale }
                .thenBy { languageOf(it) != deviceLanguage }
                .thenBy { it.language }
                // Pad numbers so "Google voice 2" sorts before "Google voice 16".
                .thenBy { v -> v.name.replace(DIGITS) { it.value.padStart(4, '0') } },
        )

    // Starting a preview stops the one playing; tapping the playing one again just stops it.
    fun preview(voice: Voice) {
        val stopOnly = previewing == voice.id
        previewJob?.cancel()
        previewing = null
        if (stopOnly) return
        if (c.reader.isBusy()) {
            resumeAfterPreview = c.reader.pauseForPreview()
        }
        previewing = voice.id
        previewJob = scope.launch {
            try {
                preview(c, voice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Preview failed", Toast.LENGTH_LONG).show()
            } finally {
                if (previewing == voice.id) previewing = null
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Voice") }, navigationIcon = { BackIcon(onDone) }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (mine.isEmpty()) {
                item(key = "empty") {
                    SettingsCard(Modifier.padding(SCREEN_PADDING)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("You haven't downloaded any voices yet.", style = MaterialTheme.typography.bodyMedium)
                            DownloadVoicesButton(onDownloads)
                        }
                    }
                }
                return@LazyColumn
            }
            // Each filter appears only when your voices differ in it.
            val locales = mine.map { it.language }.distinct()
                .sortedWith(compareBy<String> { it != deviceLocale }.thenBy { localeName(it) })
            val genders = Gender.entries.filter { g -> mine.any { it.gender == g } }
            val engines = mine.map { it.engine }.distinct().sorted()
            if (mine.size > 3 && (locales.size > 1 || genders.size > 1 || engines.size > 1)) {
                item(key = "filters") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = SCREEN_PADDING, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (locales.size > 1) {
                            FilterMenu("Language", "All languages", locales.map { it to localeName(it) }, languageFilter) { languageFilter = it }
                        }
                        if (genders.size > 1) {
                            FilterMenu("Gender", "All genders", genders.map { it to it.label }, genderFilter) { genderFilter = it }
                        }
                        if (engines.size > 1) {
                            FilterMenu("Engine", "All engines", engines.map { it to it }, engineFilter) { engineFilter = it }
                        }
                    }
                }
            }
            item(key = "h-mine") { CardHeader("Your voices") }
            if (shown.isEmpty()) {
                item(key = "no-match") {
                    Surface(
                        shape = cardRowShape(0, 1),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = SCREEN_PADDING),
                    ) { SettingsNote("No voices match these filters.") }
                }
            }
            itemsIndexed(shown, key = { _, v -> v.id }) { i, voice ->
                VoiceRow(
                    voice = voice,
                    details = listOfNotNull(
                        voice.gender?.label,
                        voice.sound.takeIf { it.isNotEmpty() },
                        localeName(voice.language),
                        voice.pkg.name.takeIf { voice.name in duplicateNames },
                    ).joinToString(" · "),
                    selected = voice.id == selected,
                    previewing = previewing == voice.id,
                    shape = cardRowShape(i, shown.size),
                    divider = i > 0,
                    onSelect = {
                        c.settings.setVoice(voice.id)
                        c.reader.restartIfPlaying()
                    },
                    onPreview = { preview(voice) },
                )
            }
            item(key = "downloads") {
                Box(Modifier.padding(SCREEN_PADDING)) { DownloadVoicesButton(onDownloads) }
            }
        }
    }
}

@Composable
private fun DownloadVoicesButton(onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) {
        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text("Download voices")
    }
}

/**
 * One voice in a segmented list. The selected voice is highlighted and its badge shows a check;
 * the others show the voice's initial.
 */
@Composable
private fun VoiceRow(
    voice: Voice,
    details: String,
    selected: Boolean,
    previewing: Boolean,
    shape: Shape,
    divider: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onSelect,
        shape = shape,
        color = if (selected) colors.secondaryContainer else colors.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SCREEN_PADDING)
            .semantics { this.selected = selected },
    ) {
      Column {
        if (divider) SectionDivider(start = 60.dp)
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.primary else colors.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(18.dp))
                } else {
                    Text(
                        voice.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(
                    voice.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                )
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                )
            }
            FilledTonalIconButton(
                onClick = onPreview,
                modifier = Modifier.size(36.dp),
                colors = if (selected) {
                    IconButtonDefaults.filledTonalIconButtonColors(containerColor = colors.surface, contentColor = colors.onSurface)
                } else {
                    IconButtonDefaults.filledTonalIconButtonColors()
                },
            ) {
                if (previewing) Icon(Icons.Filled.Stop, contentDescription = "Stop preview", modifier = Modifier.size(20.dp))
                else Icon(Icons.Filled.PlayArrow, contentDescription = "Preview ${voice.name}", modifier = Modifier.size(20.dp))
            }
        }
      }
    }
}

// ---- Download voices: one row per download ---------------------------------------------------

/** A download and the voices it provides. */
private class Download(val pkg: VoicePackage, val voices: List<Voice>) {
    val languages: Set<String> = voices.map(::languageOf).toSet()
    val qualityRank: Int = voices.maxOf { it.qualityRank }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadVoicesScreen(onBack: () -> Unit) {
    val c = LocalContext.current.container
    val all by c.voices.voices.collectAsStateWithLifecycle()
    val installed by c.voices.installed.collectAsStateWithLifecycle()
    val deviceLanguage = remember { Locale.getDefault().language }

    val downloads = all.groupBy { it.pkg.id }.values.map { Download(it.first().pkg, it) }
    var languageFilter by rememberSaveable {
        mutableStateOf(deviceLanguage.takeIf { lang -> all.any { languageOf(it) == lang } })
    }
    var confirmDelete by remember { mutableStateOf<Download?>(null) }
    LifecycleResumeEffect(Unit) {
        c.voices.activateAll()
        c.voices.refresh()
        onPauseOrDispose { }
    }

    val languages = downloads.flatMap { it.languages }.distinct()
        .sortedWith(compareBy<String> { it != deviceLanguage }.thenBy { languageName(it) })
    val order = if (c.deviceProfile.tier == app.murmur.voice.DeviceTier.LOW) {
        compareBy<Download> { deviceLanguage !in it.languages }
            .thenBy { it.pkg.minRamMb ?: Int.MAX_VALUE }
            .thenByDescending { it.qualityRank }
            .thenBy { it.pkg.sizeMb ?: Int.MAX_VALUE }
            .thenBy { it.pkg.name }
    } else {
        compareBy<Download> { deviceLanguage !in it.languages }
            .thenByDescending { it.qualityRank }
            .thenBy { it.pkg.sizeMb ?: Int.MAX_VALUE }
            .thenBy { it.pkg.name }
    }
    val visible = downloads.filter { languageFilter == null || languageFilter in it.languages }
    val done = visible.filter { d -> d.voices.any { it.id in installed } }.sortedWith(order)
    val available = visible.filter { d -> d.voices.none { it.id in installed } }.sortedWith(order)

    Scaffold(
        topBar = { TopAppBar(title = { Text("Download voices") }, navigationIcon = { BackIcon(onBack) }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "filters") {
                Box(Modifier.padding(horizontal = SCREEN_PADDING, vertical = 4.dp)) {
                    FilterMenu("Language", "All languages", languages.map { it to languageName(it) }, languageFilter) { languageFilter = it }
                }
            }
            if (done.isNotEmpty()) {
                item(key = "h-done") { CardHeader("Downloaded") }
                itemsIndexed(done, key = { _, d -> d.pkg.id }) { i, d ->
                    DownloadRow(c, d, isInstalled = true, shape = cardRowShape(i, done.size), divider = i > 0, onDelete = { confirmDelete = d })
                }
            }
            if (available.isNotEmpty()) {
                item(key = "h-available") { CardHeader("Available") }
                itemsIndexed(available, key = { _, d -> d.pkg.id }) { i, d ->
                    DownloadRow(c, d, isInstalled = false, shape = cardRowShape(i, available.size), divider = i > 0, onDelete = {})
                }
            }
        }
    }

    confirmDelete?.let { d ->
        val source = sourceFor(c, d.voices.first())
        val google = d.voices.first().engine == "Google"
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${d.pkg.name}?") },
            text = {
                Text(
                    when {
                        google ->
                            "This removes these voices from Murmur. Google's Speech Recognition & Synthesis app " +
                                "keeps the voice files, which Murmur can't delete. You can download them again later."
                        d.pkg.voiceCount > 1 -> "This removes its ${d.pkg.voiceCount} voices. You can download them again later."
                        else -> "You can download this voice again later."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        source.delete(d.pkg)
                        confirmDelete = null
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DownloadRow(c: AppContainer, d: Download, isInstalled: Boolean, shape: Shape, divider: Boolean, onDelete: () -> Unit) {
    val source = remember(d.pkg.id) { sourceFor(c, d.voices.first()) }
    val state by remember(d.pkg.id) { source.downloadState(d.pkg) }.collectAsState(initial = DownloadState.Idle)
    val pkg = d.pkg
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SCREEN_PADDING),
    ) {
      Column {
        if (divider) SectionDivider(start = 14.dp)
        Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(pkg.name, style = MaterialTheme.typography.bodyMedium)
                // A download with one locale whose name doesn't say it (Piper voices) shows it here.
                val locales = d.voices.map { it.language }.distinct()
                val locale = locales.singleOrNull()?.let(::localeName)
                    ?.takeIf { !pkg.name.contains(languageName(languageOf(d.voices.first()))) }
                Text(
                    listOfNotNull(
                        if (pkg.voiceCount == 1) "1 voice" else "${pkg.voiceCount} voices",
                        locale,
                        d.languages.size.takeIf { it > 2 }?.let { "$it languages" },
                        pkg.sizeMb?.let { "$it MB" },
                        pkg.highlight.takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pkg.description.isNotBlank()) {
                    Text(
                        pkg.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (c.deviceProfile.isHeavyForDevice(pkg)) {
                    Text(
                        "Large model — may run slowly on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                // Some voices may only be used non-commercially; say so before downloading.
                if (pkg.nonCommercial) {
                    Text(
                        pkg.license?.let { "Non-commercial use only ($it)" } ?: "Non-commercial use only",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                when (val s = state) {
                    is DownloadState.Running -> {
                        val fraction = s.fraction
                        Text(
                            s.phase + (fraction?.let { " ${(it * 100).toInt()}%" } ?: "…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp),
                                strokeCap = StrokeCap.Round,
                                gapSize = 0.dp,
                                drawStopIndicator = {},
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp), strokeCap = StrokeCap.Round)
                        }
                    }
                    DownloadState.Queued -> Text(
                        "Waiting for network…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    is DownloadState.Failed -> Text(
                        s.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    DownloadState.Idle -> Unit
                }
            }
            val busy = state is DownloadState.Running || state == DownloadState.Queued
            val builtIn = d.voices.first().sourceId == app.murmur.voice.SystemTtsVoiceSource.ID
            when {
                builtIn -> Text(
                    "Built in",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                busy -> IconButton(onClick = { source.cancelDownload(pkg) }) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel download")
                }
                isInstalled -> TextButton(onClick = onDelete) { Text("Delete") }
                else -> FilledTonalButton(
                    onClick = { source.download(d.voices.first()) },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.height(36.dp),
                ) { Text("Download", style = MaterialTheme.typography.labelMedium) }
            }
        }
      }
    }
}

// ---- Shared pieces -----------------------------------------------------------------------------

private fun sourceFor(c: AppContainer, voice: Voice) = c.voices.sourceOf(voice)

/** The top of a card in a list: a small heading inside it, with the card's rows below. */
@Composable
private fun CardHeader(title: String) {
    Surface(
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(start = SCREEN_PADDING, end = SCREEN_PADDING, top = SCREEN_PADDING),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
        )
    }
}

/** Row [index] of [count] under a [CardHeader]: square on top, and the last one rounded at the bottom. */
private fun cardRowShape(index: Int, count: Int): Shape {
    val bottom = if (index == count - 1) 16.dp else 0.dp
    return RoundedCornerShape(bottomStart = bottom, bottomEnd = bottom)
}

/** A filter chip named [name] (or showing the chosen option) that opens a menu of [options]. */
@Composable
private fun <T> FilterMenu(name: String, allLabel: String, options: List<Pair<T, String>>, selected: T?, onPick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { open = true },
            label = { Text(options.firstOrNull { it.first == selected }?.second ?: name) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(allLabel) }, onClick = { open = false; onPick(null) })
            options.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(value) })
            }
        }
    }
}

private fun languageOf(voice: Voice): String = Locale.forLanguageTag(voice.language).language

/** "en" -> "English", in the phone's language. */
private fun languageName(code: String): String =
    Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }

/** "en-US" -> "English (US)"; regions other than the US and UK use their full names. */
private fun localeName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    val region = when (locale.country) {
        "", "XA" -> return languageName(locale.language)
        "US" -> "US"
        "GB" -> "UK"
        else -> locale.getDisplayCountry(Locale.getDefault())
    }
    return "${languageName(locale.language)} ($region)"
}

private val DIGITS = Regex("\\d+")

private val PREVIEW_RETRY_DELAYS_MS = longArrayOf(300, 800, 2000)

private const val PREVIEW_TEXT = "Hello! This is how I sound. I can read your articles, documents and books aloud."

/** Speaks a sample sentence once, outside the reader and media session. Cancelling stops it. */
private suspend fun preview(c: AppContainer, voice: Voice) {
    when (val source = c.voices.sourceOf(voice)) {
        is PlayingVoiceSource -> {
            // Google's engine often fails its first sentence after starting up; the reader retries
            // the same way.
            var attempt = 0
            while (true) {
                try {
                    source.speak(voice, PREVIEW_TEXT, c.settings.speed.value)
                    return
                } catch (e: TransientSpeechException) {
                    if (attempt >= PREVIEW_RETRY_DELAYS_MS.size) throw e
                    delay(PREVIEW_RETRY_DELAYS_MS[attempt++])
                }
            }
        }
        is PcmVoiceSource -> {
            val audio = source.synthesize(voice, PREVIEW_TEXT, c.settings.speed.value.coerceAtMost(1.6f))
            currentCoroutineContext().ensureActive()
            // Built here rather than on another dispatcher, so a cancel can't leave it playing unseen.
            run {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(audio.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(audio.samples.size * 4)
                    .build()
                try {
                    track.write(audio.samples, 0, audio.samples.size, AudioTrack.WRITE_BLOCKING)
                    track.play()
                    delay(audio.samples.size * 1000L / audio.sampleRate + 200)
                } finally {
                    runCatching { track.stop() }
                    track.release()
                }
            }
        }
    }
}
