package app.murmur.voice

import app.murmur.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** All voice sources together: the one place the app asks "which voices exist" and "speak with which". */
class VoiceSources(
    /** Every source in this build. Google voices are offered whenever the phone has them. */
    val sources: List<VoiceSource>,
    private val sherpa: SherpaVoiceSource,
    private val packs: VoiceRepository,
    private val settings: Settings,
    scope: CoroutineScope,
) {
    val voices: StateFlow<List<Voice>> = combine(sources.map { it.voices }) { lists -> lists.flatMap { it } }
        .stateIn(scope, SharingStarted.Eagerly, sources.flatMap { it.voices.value })

    val installed: StateFlow<Set<String>> = combine(sources.map { it.installed }) { sets -> sets.flatMap { it }.toSet() }
        .stateIn(scope, SharingStarted.Eagerly, sources.flatMap { it.installed.value }.toSet())

    init {
        // Re-check the selection when a slow source finishes loading.
        scope.launch {
            combine(sources.map { it.loaded }) { it.all { done -> done } }.collect { ensureSelection(installed.value) }
        }
        val selected = settings.voice.value
        sources.filter { !it.startsOnDemand || selected?.startsWith("${it.id}:") == true }.forEach { it.activate() }
        // Keep a downloaded voice selected, so share-to-speak works right after the first download.
        scope.launch { installed.collect { ensureSelection(it) } }
        // Remember the user's choice per language, for articles in that language.
        scope.launch {
            combine(settings.voice, voices) { id, _ -> byId(id) }.collect { v ->
                v?.let { settings.setVoiceForLanguage(languageOf(it), it.id) }
            }
        }
    }

    /** A voice to read a document in [language] ("fr"), or null when none is installed for it. */
    fun resolveFor(language: String?): Voice? {
        val current = resolve()
        if (language == null || current == null || languageOf(current) == language) return current
        val ready = installed.value
        byId(settings.voiceForLanguage(language))?.takeIf { it.id in ready }?.let { return it }
        return voices.value.filter { it.id in ready && languageOf(it) == language }.maxByOrNull { it.qualityRank }
    }

    /**
     * Waits (briefly) for the selected voice's source to finish loading its voice list. Google
     * voices load in the background, so right after the app starts (a share from another app, for
     * example) the selected voice isn't listed yet and [resolve] would fall back to another voice.
     */
    suspend fun awaitSelected() {
        val id = settings.voice.value ?: return
        if (byId(id) != null) return
        val source = sources.firstOrNull { id.startsWith("${it.id}:") } ?: return
        if (source.loaded.value) return
        source.activate()
        // Done as soon as the voice is listed; the source publishes its list language by language.
        withTimeoutOrNull(SOURCE_LOAD_WAIT_MS) {
            combine(source.voices, source.loaded) { list, done -> done || list.any { it.id == id } }.first { it }
        }
    }

    fun hasAnyInstalled(): Boolean = installed.value.isNotEmpty()

    // Straight from the sources, so a source that just finished loading is seen at once.
    fun byId(id: String?): Voice? = id?.let { wanted ->
        sources.firstNotNullOfOrNull { source -> source.voices.value.firstOrNull { it.id == wanted } }
    }

    fun sourceOf(voice: Voice): VoiceSource = sources.first { it.id == voice.sourceId }

    /** The selected voice if it is ready, otherwise any ready voice. */
    fun resolve(): Voice? {
        val ready = installed.value
        byId(settings.voice.value)?.takeIf { it.id in ready }?.let { return it }
        return fallback(ready)?.let(::byId)
    }

    fun release() = sources.forEach { it.release() }

    fun refresh() = sources.forEach { it.refresh() }

    /** Starts every source, including on-demand ones, for screens that list or download voices. */
    fun activateAll() = sources.forEach { it.activate() }

    fun languageOf(voice: Voice): String = java.util.Locale.forLanguageTag(voice.language).language

    @Volatile
    private var preferredPkgId: String? = null

    /**
     * Remembers [pkgId] (e.g. chosen during onboarding) and selects its best voice for the
     * device's locale immediately if ready, or as soon as it finishes installing.
     */
    fun selectOnInstall(pkgId: String) {
        val match = bestVoiceInPackage(pkgId, installed.value)
        if (match != null) {
            preferredPkgId = null
            settings.setVoice(match.id)
        } else {
            preferredPkgId = pkgId
        }
    }

    private fun bestVoiceInPackage(pkgId: String, ready: Set<String>): Voice? {
        val candidates = voices.value.filter { it.pkg.id == pkgId && it.id in ready }
        if (candidates.isEmpty()) return null
        val locale = java.util.Locale.getDefault()
        val tag = locale.toLanguageTag()
        val lang = locale.language
        val pack = packs.catalog.byId(pkgId)
        val defaultId = pack?.let { sherpa.defaultVoiceId(it, locale) }
        return candidates.firstOrNull { it.id == defaultId }
            ?: candidates.firstOrNull { it.language.equals(tag, ignoreCase = true) }
            ?: candidates.firstOrNull { languageOf(it) == lang }
            ?: candidates.first()
    }

    private fun ensureSelection(ready: Set<String>) {
        preferredPkgId?.let { pkgId ->
            val match = bestVoiceInPackage(pkgId, ready)
            if (match != null) {
                preferredPkgId = null
                settings.setVoice(match.id)
                return
            }
        }
        val current = settings.voice.value
        if (current != null && current in ready) return
        // A source (Google voices) may still be loading at startup; don't replace its voice yet.
        // Once it has loaded, a voice it doesn't have (Google's app removed) is replaced.
        val currentSource = current?.substringBefore(':')
        val stillLoading = current != null && byId(current) == null &&
            currentSource != SherpaVoiceSource.ID && sources.any { it.id == currentSource && !it.loaded.value }
        if (stillLoading) return
        fallback(ready)?.let { settings.setVoice(it) }
    }

    private fun fallback(ready: Set<String>): String? {
        packs.installedPacks().firstOrNull()?.let { return sherpa.defaultVoiceId(it) }
        val nonSystem = voices.value.filter { it.id in ready && it.sourceId != SystemTtsVoiceSource.ID }
        nonSystem.maxByOrNull { it.qualityRank }?.let { return it.id }
        val locale = java.util.Locale.getDefault()
        val tag = locale.toLanguageTag()
        val lang = locale.language
        val system = voices.value.filter { it.id in ready && it.sourceId == SystemTtsVoiceSource.ID }
        return system.firstOrNull { it.language.equals(tag, ignoreCase = true) }?.id
            ?: system.firstOrNull { languageOf(it) == lang }?.id
            ?: system.firstOrNull()?.id
    }

    private companion object {
        /**
         * How long playback waits for a slow voice source before using another voice. Google's
         * voice list can take well over 8 seconds with a weak signal.
         */
        const val SOURCE_LOAD_WAIT_MS = 30_000L
    }
}
