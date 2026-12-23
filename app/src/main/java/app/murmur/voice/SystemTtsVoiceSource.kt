package app.murmur.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Fallback voice source backed by Android's built-in [TextToSpeech] engine.
 * Requires no download and uses minimal RAM, making it useful on low-end devices
 * or when storage/data is limited.
 */
class SystemTtsVoiceSource(
    context: Context,
    private val scope: CoroutineScope,
) : PlayingVoiceSource {

    override val id = ID

    private val appContext = context.applicationContext
    private val activated = AtomicBoolean(false)

    private val _voices = MutableStateFlow<List<Voice>>(emptyList())
    override val voices: StateFlow<List<Voice>> = _voices.asStateFlow()

    private val _installed = MutableStateFlow<Set<String>>(emptySet())
    override val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    override val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    override val startsOnDemand = true

    private val systemVoices = ConcurrentHashMap<String, android.speech.tts.Voice>()
    private val listeners = ConcurrentHashMap<String, UtteranceCallbacks>()

    @Volatile
    private var engine: TextToSpeech? = null
    @Volatile
    private var engineReady = false

    private class UtteranceCallbacks(
        val onStart: () -> Unit,
        val onDone: () -> Unit,
        val onError: (Int) -> Unit,
    )

    override fun activate() {
        if (!activated.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Main) {
            initEngine()
        }
    }

    override fun refresh() {
        if (!activated.get()) return
        if (engineReady) {
            engine?.let(::loadVoices)
        } else {
            scope.launch(Dispatchers.Main) { initEngine() }
        }
    }

    override fun release() {
        val current = engine
        engine = null
        engineReady = false
        activated.set(false)
        current?.let {
            runCatching { it.stop() }
            runCatching { it.shutdown() }
        }
    }

    override fun downloadState(pkg: VoicePackage): Flow<DownloadState> = emptyFlow()

    override fun download(voice: Voice) = Unit

    override fun cancelDownload(pkg: VoicePackage) = Unit

    override fun delete(pkg: VoicePackage) = Unit

    override suspend fun speak(voice: Voice, text: String, speed: Float, onStart: () -> Unit) {
        val tts = ensureEngine()
        val sysVoice = systemVoices[voice.id] ?: error("This system voice is no longer available")
        val utteranceId = UUID.randomUUID().toString()
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                listeners[utteranceId] = UtteranceCallbacks(
                    onStart = onStart,
                    onDone = {
                        listeners.remove(utteranceId)
                        if (cont.isActive) cont.resume(Unit)
                    },
                    onError = { code ->
                        listeners.remove(utteranceId)
                        if (cont.isActive) {
                            val err = if (code == TextToSpeech.ERROR_SYNTHESIS || code == TextToSpeech.ERROR_SERVICE || code == TextToSpeech.STOPPED) {
                                TransientSpeechException("System speech error (code $code)")
                            } else {
                                IllegalStateException("System speech error (code $code)")
                            }
                            cont.resumeWithException(err)
                        }
                    },
                )
                tts.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                tts.voice = sysVoice
                tts.setSpeechRate(speed)
                tts.setPitch(1f)
                val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                if (result != TextToSpeech.SUCCESS) {
                    listeners.remove(utteranceId)
                    if (cont.isActive) {
                        cont.resumeWithException(TransientSpeechException("System speech engine refused to speak"))
                    }
                }
                cont.invokeOnCancellation {
                    listeners.remove(utteranceId)
                    runCatching { tts.stop() }
                }
            }
        } catch (e: CancellationException) {
            listeners.remove(utteranceId)
            runCatching { tts.stop() }
            throw e
        }
    }

    private suspend fun ensureEngine(): TextToSpeech {
        engine?.takeIf { engineReady }?.let { return it }
        return withContext(Dispatchers.Main) {
            engine?.takeIf { engineReady }?.let { return@withContext it }
            suspendCancellableCoroutine { cont ->
                var created: TextToSpeech? = null
                created = TextToSpeech(appContext) { status ->
                    val tts = created
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        attachListener(tts)
                        engine = tts
                        engineReady = true
                        loadVoices(tts)
                        _loaded.value = true
                        if (cont.isActive) cont.resume(tts)
                    } else {
                        tts?.shutdown()
                        _loaded.value = true
                        if (cont.isActive) {
                            cont.resumeWithException(IllegalStateException("System text-to-speech isn't available on this phone"))
                        }
                    }
                }
                cont.invokeOnCancellation {
                    if (engine !== created) created.shutdown()
                }
            }
        }
    }

    private fun initEngine() {
        if (engine != null) return
        var created: TextToSpeech? = null
        created = TextToSpeech(appContext) { status ->
            val tts = created
            if (status == TextToSpeech.SUCCESS && tts != null) {
                attachListener(tts)
                engine = tts
                engineReady = true
                loadVoices(tts)
            } else {
                Log.w(TAG, "System TTS init failed with status $status")
                tts?.shutdown()
            }
            _loaded.value = true
        }
    }

    private fun attachListener(tts: TextToSpeech) {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                utteranceId?.let { listeners[it]?.onStart?.invoke() }
            }

            override fun onDone(utteranceId: String?) {
                utteranceId?.let { listeners[it]?.onDone?.invoke() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                utteranceId?.let { listeners[it]?.onError?.invoke(TextToSpeech.ERROR) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                utteranceId?.let { listeners[it]?.onError?.invoke(errorCode) }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                utteranceId?.let { listeners[it]?.onError?.invoke(TextToSpeech.STOPPED) }
            }
        })
    }

    private fun loadVoices(tts: TextToSpeech) {
        val raw = runCatching { tts.voices }.getOrNull().orEmpty()
            .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
            .sortedWith(compareBy<android.speech.tts.Voice> { it.locale.toLanguageTag() }.thenBy { it.name })
        if (raw.isEmpty()) {
            systemVoices.clear()
            _voices.value = emptyList()
            _installed.value = emptySet()
            return
        }
        val pkg = VoicePackage(
            id = PKG_ID,
            name = "System TTS",
            sizeMb = 0,
            voiceCount = raw.size,
            license = null,
            description = "Uses the speech engine already installed on your phone. No download and very low memory use.",
            highlight = "No download",
        )
        val map = mutableMapOf<String, android.speech.tts.Voice>()
        val list = raw.map { v ->
            val id = "$ID:${v.name}"
            map[id] = v
            val langTag = v.locale.toLanguageTag()
            val label = v.name
                .removeSuffix("-local")
                .substringAfterLast("-x-", v.name.removeSuffix("-local"))
                .replace('_', ' ')
            Voice(
                id = id,
                sourceId = ID,
                name = "System ($label)",
                engine = ENGINE_LABEL,
                language = langTag,
                gender = null,
                quality = "Fair",
                qualityRank = 1,
                speed = "Fast",
                pkg = pkg,
            )
        }
        systemVoices.clear()
        systemVoices.putAll(map)
        _voices.value = list
        _installed.value = list.map { it.id }.toSet()
    }

    companion object {
        const val ID = "system"
        const val PKG_ID = "system-tts"
        const val ENGINE_LABEL = "System"
        private const val TAG = "SystemTtsVoices"
    }
}
