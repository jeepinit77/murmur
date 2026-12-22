package app.murmur.ui

import app.murmur.share.ShareToSpeakActivity
import android.content.ClipboardManager
import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavBackStackEntry
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.murmur.container
import app.murmur.playback.PlaybackService
import app.murmur.R
import app.murmur.library.Imports
import app.murmur.library.Origin
import app.murmur.playback.SpeakRequest
import app.murmur.ui.screens.LibraryScreen
import app.murmur.ui.theme.MurmurTheme
import app.murmur.ui.screens.NotificationReadingScreen
import app.murmur.ui.screens.ReaderScreen
import app.murmur.ui.screens.SettingsScreen
import app.murmur.ui.screens.SettingsPage
import app.murmur.ui.screens.SettingsPageScreen
import app.murmur.ui.screens.DownloadVoicesScreen
import app.murmur.ui.screens.ABOUT_LICENSES
import app.murmur.ui.screens.ABOUT_PRIVACY
import app.murmur.ui.screens.ABOUT_VOICES
import app.murmur.ui.screens.LicensesScreen
import app.murmur.ui.screens.PrivacyScreen
import app.murmur.ui.screens.VoiceCreditsScreen
import app.murmur.ui.screens.WelcomeScreen
import app.murmur.ui.screens.VoicesScreen
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private fun AnimatedContentTransitionScope<NavBackStackEntry>.toReaderMode() =
    targetState.destination.route?.startsWith(MainActivity.ROUTE_READER_MODE) == true

private fun AnimatedContentTransitionScope<NavBackStackEntry>.fromReaderMode() =
    initialState.destination.route?.startsWith(MainActivity.ROUTE_READER_MODE) == true

class MainActivity : ComponentActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val pendingRoute = mutableStateOf<String?>(null)
    /** Opened with Read aloud from the app icon: read the clipboard once the window has focus. */
    private var readClipboardOnFocus = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // New installs see the welcome flow, which asks for this with its reason.
        val showWelcome = !container.settings.welcomeDone && !container.voices.hasAnyInstalled()
        // Asked once, not at every launch and rotation; after that it's in Android's app settings.
        if (!showWelcome && savedInstanceState == null && Build.VERSION.SDK_INT >= 33 &&
            !container.settings.notificationPermissionAsked
        ) {
            container.settings.notificationPermissionAsked = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // A recreated activity (rotation, process death) or one reopened from Recents still holds
        // the intent it was first opened with; handling it again would import or read it again.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) handleIntent(intent)

        // Gemini Nano only runs while Murmur is on screen. Summarize tables postponed during
        // imports now, and whenever an item with postponed tables is saved while Murmur is open.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.library.docs.collect { docs ->
                    if (docs.any { it.pendingTables }) container.pendingTables.run()
                }
            }
        }

        setContent {
            MurmurTheme {
                val nav = rememberNavController()
                // Remembered: a changed start destination makes NavHost rebuild its graph and reset the back stack.
                val start = remember {
                    when {
                        showWelcome -> ROUTE_WELCOME
                        container.voices.hasAnyInstalled() -> ROUTE_LIBRARY
                        else -> ROUTE_VOICES
                    }
                }
                NavHost(navController = nav, startDestination = start) {
                    composable(ROUTE_LIBRARY) {
                        LibraryScreen(
                            onOpen = { id -> nav.navigate("$ROUTE_READER/$id") },
                            onOpenFind = { id, query -> nav.navigate("$ROUTE_READER/$id?find=${Uri.encode(query)}") },
                            onVoices = { nav.navigate(ROUTE_VOICES) },
                            onSettings = { nav.navigate(ROUTE_SETTINGS) },
                            onNotificationReading = { nav.navigate(ROUTE_NOTIFICATION_READING) },
                            onNowPlaying = { nav.navigate(ROUTE_NOW_PLAYING) },
                        )
                    }
                    composable(
                        "$ROUTE_READER/{id}?find={find}",
                        arguments = listOf(navArgument("find") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        exitTransition = { if (toReaderMode()) slideOutOfContainer(SlideDirection.Start) { it / 4 } else null },
                        popEnterTransition = { if (fromReaderMode()) slideIntoContainer(SlideDirection.End) { it / 4 } else null },
                    ) { entry ->
                        ReaderScreen(
                            docId = entry.arguments?.getString("id"),
                            initialFind = entry.arguments?.getString("find"),
                            onBack = { nav.popBackStack() },
                            onVoices = { nav.navigate(ROUTE_VOICES) },
                            onReaderMode = { id -> nav.navigate("$ROUTE_READER_MODE/$id") },
                            onSettings = { nav.navigate(ROUTE_SETTINGS) },
                        )
                    }
                    // Reader mode slides in from the side and back out. (A crossfade looked like a
                    // jump, since reader mode also hides the system bars.)
                    composable(
                        "$ROUTE_READER_MODE/{id}",
                        enterTransition = { slideIntoContainer(SlideDirection.Start) },
                        popExitTransition = { slideOutOfContainer(SlideDirection.End) },
                    ) { entry ->
                        ReaderScreen(
                            docId = entry.arguments?.getString("id"),
                            onBack = { nav.popBackStack() },
                            onVoices = { nav.navigate(ROUTE_VOICES) },
                            readerMode = true,
                            onSettings = { nav.navigate(ROUTE_SETTINGS) },
                        )
                    }
                    composable(
                        ROUTE_NOW_PLAYING,
                        exitTransition = { if (toReaderMode()) slideOutOfContainer(SlideDirection.Start) { it / 4 } else null },
                        popEnterTransition = { if (fromReaderMode()) slideIntoContainer(SlideDirection.End) { it / 4 } else null },
                    ) {
                        ReaderScreen(
                            docId = null,
                            onBack = { if (!nav.popBackStack()) nav.navigate(ROUTE_LIBRARY) },
                            onVoices = { nav.navigate(ROUTE_VOICES) },
                            onReaderMode = { id -> nav.navigate("$ROUTE_READER_MODE/$id") },
                            onSettings = { nav.navigate(ROUTE_SETTINGS) },
                        )
                    }
                    composable(ROUTE_VOICES) {
                        VoicesScreen(
                            onDone = {
                                if (!nav.popBackStack()) nav.navigate(ROUTE_LIBRARY) { popUpTo(ROUTE_VOICES) { inclusive = true } }
                            },
                            onDownloads = { nav.navigate(ROUTE_VOICE_DOWNLOADS) },
                        )
                    }
                    composable(ROUTE_VOICE_DOWNLOADS) { DownloadVoicesScreen(onBack = { nav.popBackStack() }) }
                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            onBack = { nav.popBackStack() },
                            onPage = { page -> nav.navigate("$ROUTE_SETTINGS/${page.route}") },
                            onVoices = { nav.navigate(ROUTE_VOICES) },
                            onNotificationReading = { nav.navigate(ROUTE_NOTIFICATION_READING) },
                        )
                    }
                    composable("$ROUTE_SETTINGS/{page}") { entry ->
                        val page = SettingsPage.fromRoute(entry.arguments?.getString("page"))
                        if (page != null) {
                            SettingsPageScreen(
                                page,
                                onBack = { nav.popBackStack() },
                                onWelcome = { nav.navigate(ROUTE_WELCOME) },
                                onAboutPage = { nav.navigate("$ROUTE_ABOUT/$it") },
                            )
                        }
                    }
                    composable("$ROUTE_ABOUT/{page}") { entry ->
                        val back = { nav.popBackStack(); Unit }
                        when (entry.arguments?.getString("page")) {
                            ABOUT_PRIVACY -> PrivacyScreen(back)
                            ABOUT_LICENSES -> LicensesScreen(back)
                            ABOUT_VOICES -> VoiceCreditsScreen(back)
                        }
                    }
                    composable(ROUTE_NOTIFICATION_READING) { NotificationReadingScreen(onBack = { nav.popBackStack() }) }
                    composable(ROUTE_WELCOME) {
                        WelcomeScreen(
                            onDone = {
                                // From Settings, back to it; on first launch, on to the library.
                                if (!nav.popBackStack()) nav.navigate(ROUTE_LIBRARY) { popUpTo(ROUTE_WELCOME) { inclusive = true } }
                            },
                        )
                    }
                }
                // Routes from intents (notification, share, "open with"). Read through snapshotFlow so
                // composition never depends on pendingRoute; on a cold start, wait until NavHost has
                // set its graph, since navigating before that would be undone.
                LaunchedEffect(nav) {
                    nav.currentBackStackEntryFlow.first()
                    snapshotFlow { pendingRoute.value }.filterNotNull().collect { route ->
                        nav.navigate(route) { launchSingleTop = true }
                        pendingRoute.value = null
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        // Binding a controller keeps the session service alive while the UI is open, so the
        // media notification appears as soon as playback starts from inside the app.
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // The activity is exported, so a route from another app must be one Murmur knows.
        intent.getStringExtra(EXTRA_ROUTE)?.takeIf { KNOWN_ROUTE.matches(it) }?.let { pendingRoute.value = it }
        if (intent.getBooleanExtra(EXTRA_SHOW_PLAYER, false)) container.playerExpandRequest.value = true
        if (intent.action == Intent.ACTION_VIEW) {
            intent.data?.takeIf { SpeakRequest.isSharedContent(this, it) }?.let { importAndPlay(it, intent.type, Origin.senderName(this)) }
        }
        if (intent.action == ACTION_READ_CLIPBOARD && PlaybackService.hasValidToken(this, intent)) readClipboardOnFocus = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android only lets an app read the clipboard while one of its windows has focus.
        if (hasFocus && readClipboardOnFocus) {
            readClipboardOnFocus = false
            readClipboardAloud()
        }
    }

    /** Reads the copied text aloud, the same way as sharing it to Read aloud. */
    private fun readClipboardAloud() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, "There's no copied text to read.", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(this, ShareToSpeakActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
                .putExtra(ShareToSpeakActivity.EXTRA_FROM_CLIPBOARD, true),
        )
    }

    /** Files opened with "Open with Murmur", by address, and the library item each became. */
    private val openedFiles by lazy { getSharedPreferences("opened_files", MODE_PRIVATE) }

    /** "Open with Murmur" for PDF/EPUB files: import, show the reader and start reading. */
    fun importAndPlay(uri: Uri, mime: String?, sender: String? = null) {
        val c = container
        val command = c.reader.beginSelection()
        lifecycleScope.launch {
            val loading = c.workingSounds.documentLoad()
            try {
                val outcome = try {
                    c.imports.withOrigin(Origin.OPENED, sender) { c.imports.save(c.importer.fromUri(uri, mime)) }
                        .also { openedFiles.edit().putString(uri.toString(), it.meta.id).apply() }
                } catch (e: SecurityException) {
                    // Android can relaunch Murmur with an old "Open with" request (after an update,
                    // or from Recents) once access to the file has ended. Show the item it opened.
                    val id = openedFiles.getString(uri.toString(), null)
                    val meta = id?.let { c.library.meta(it) }
                    val doc = meta?.let { c.library.load(it.id) }
                    if (meta == null || doc == null) {
                        c.cues.playError()
                        Toast.makeText(this@MainActivity, R.string.file_access_ended, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    Imports.Outcome(meta, doc, existing = true)
                }
                if (outcome.existing) Toast.makeText(this@MainActivity, R.string.resuming_saved, Toast.LENGTH_SHORT).show()
                val opened = c.reader.open(
                    outcome.meta.id, outcome.document, startIndex = if (outcome.existing) null else 0,
                    autoplay = c.voices.hasAnyInstalled(), command = command,
                )
                if (opened) pendingRoute.value = ROUTE_NOW_PLAYING
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                c.cues.playError()
                Toast.makeText(this@MainActivity, e.message ?: "Couldn't open file", Toast.LENGTH_LONG).show()
            } finally {
                loading.close()
            }
        }
    }

    companion object {
        const val EXTRA_ROUTE = "route"
        /** Read aloud from the app icon's long-press menu: read the copied text. */
        const val ACTION_READ_CLIPBOARD = "app.murmur.action.READ_CLIPBOARD"
        /** Opened from the playback notification: show the player expanded. */
        const val EXTRA_SHOW_PLAYER = "show_player"
        const val ROUTE_LIBRARY = "library"
        const val ROUTE_READER = "reader"
        const val ROUTE_READER_MODE = "reader_mode"
        const val ROUTE_NOW_PLAYING = "now_playing"
        const val ROUTE_VOICES = "voices"
        const val ROUTE_VOICE_DOWNLOADS = "voice_downloads"
        const val ROUTE_SETTINGS = "settings"
        const val ROUTE_WELCOME = "welcome"
        const val ROUTE_ABOUT = "about"
        const val ROUTE_NOTIFICATION_READING = "notification_reading"

        /** Routes intents may open: the plain ones, and a library item's reader by its id. */
        private val KNOWN_ROUTE = Regex(
            "(library|now_playing|voices|voice_downloads|settings|welcome|notification_reading)" +
                "|(reader|reader_mode)/[A-Za-z0-9-]+|(settings|about)/[a-z_]+",
        )
    }
}
