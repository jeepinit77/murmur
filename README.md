# Murmur

A free, open-source read-aloud app for Pixel (and other Android 10+) phones, using **on-device neural voices**. No accounts, ads or subscriptions. Reading is done entirely on the phone.

## Features

- **Share → it starts talking.** Share an article, a text selection, a PDF or an EPUB to *Read aloud now*. Speech starts within a second or two, you stay in the app you shared from, and there's no play button to tap. Use the media notification, lock screen or headset to pause or skip.
- **Other ways to add something**: *Read aloud with Murmur* in text-selection menus (`ACTION_PROCESS_TEXT`), Open with for web links, PDFs and EPUBs, a link you copied (offered when you open Murmur), and the Add button for pasted text, links and files. The *Murmur* entry in share menus offers Add to queue, Save for later and Open in Murmur.
- **Neural voices that run on the phone**, via [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx):
  - **Kokoro**: the most natural-sounding option, with 11 English speakers (v0.19) or 53 multilingual speakers (v1.0).
  - **Piper**: small, fast voices in many languages.
- **Google voices** (play build only): 8 voices in 21 languages from the ML Kit GenAI Text-to-Speech API, on phones that support it (Pixel 8 and later, recent Galaxy flagships). They also run on the phone, but Google's Speech Recognition & Synthesis app downloads and plays them.
- **Imports**: pasted text, web links (article extraction with Mozilla Readability), PDF (header, footer and hyphenation cleanup), EPUB (spine order, chapters), plain or HTML files, and in the Google Play build, scanned PDFs and photos or screenshots (on-device text recognition). Tables can be skipped (the default), read row by row or, on phones that support it, summarized on the device.
- **PDF listening** keeps numbered contents entries separate and lets you jump to recognized chapter headings. For a saved local PDF, choose **Refresh PDF text** in the reader menu or the item's menu in the library to reprocess the original and resume near your saved place.
- **Reader**: highlights the sentence being read and follows along. Tap any sentence to jump there. Includes chapter and sentence skip, 0.5–3× speed (pitch preserved), a sleep timer, a queue, and progress saved per document.
- **Reader mode**: full-screen reading with a choice of font, colors, spacing and margins.
- **Notification reading** (off by default): reads new notifications from the apps you choose, automatically or when you tap Play. Notification text is never saved.
- **Library export and import**: saves the library, with reading progress, to a file that another phone can import. Original files aren't included.
- **Backup**: the library and settings are part of the phone's own backup. **Back up library** in Settings leaves the library out.
- **Background playback** through a Media3 `MediaSessionService`, with lock-screen, Bluetooth and Android Auto controls, audio-focus handling, and a pause when headphones are unplugged.

## Build

```bash
./scripts/fetch-sherpa-onnx.sh   # downloads the sherpa-onnx AAR (version in gradle.properties)
./gradlew assemblePlayDebug      # app/build/outputs/apk/play/debug/app-play-debug.apk
./gradlew assembleFossDebug      # open-source voices only, without ML Kit
./gradlew :core:text:test        # pure-JVM unit tests for the text pipeline
```

Requirements: JDK 17+ and the Android SDK (API 36). CI (`.github/workflows/ci.yml`) runs the tests and lint and builds both flavors; the debug APKs are uploaded as artifacts. Release builds are signed only when the release key is configured (see `app/build.gradle.kts`); otherwise they're unsigned.

There are two product flavors. **foss** contains only open-source code and the sherpa-onnx voices. **play** adds Google's voices through ML Kit, which is a proprietary library.

Voices are not bundled. They're downloaded on demand (30–330 MB) from sherpa-onnx's `tts-models` GitHub release, which is listed in `app/src/main/assets/voices.json`.

## Layout

```
core/text/   Pure Kotlin/JVM: Document model, sentence segmentation, speech normalization,
             web/EPUB/PDF/plain-text extraction, voice catalog, PCM helpers (unit-tested)
app/
  voice/     VoiceSource (the voice-provider interface), VoiceSources (all sources + the selected voice),
             SherpaVoiceSource over VoiceRepository (packs), VoiceDownloadWorker and Synthesizer (sherpa-onnx)
  play/      MlKitVoiceSource: Google voices (play flavor only)
  library/   LibraryStore (JSON files + progress), Importer (URIs, URLs, PDF via pdfbox-android)
  playback/  Reader (synthesize-ahead → AudioTrack pipeline), SpeechPlayer (Media3), PlaybackService
  share/     ShareToSpeakActivity: the headless "share → speak now" entry point
  ui/        Compose screens: Library, Reader, Voices, Settings
```

### How "share → speak" works

`ShareToSpeakActivity` is translucent and never draws. In `onCreate` it reads the shared payload and calls `startForegroundService(PlaybackService, ACTION_SPEAK)`. This is allowed because the app is briefly in the foreground. It then shows a toast and calls `finish()`. The service immediately posts a "Preparing…" notification (`mediaPlayback` type), shows a placeholder in the media session, fetches and extracts the content, saves it to the library, and starts reading. To keep time-to-first-word low, the first sentence is split at its first clause, so the model only has to synthesize a few words before audio begins.

### Synthesis pipeline

`Reader` runs a producer coroutine that synthesizes up to four segments ahead on a dedicated TTS thread, and a consumer that writes float PCM to a streaming `AudioTrack` in roughly 100 ms slices. Each pause or seek starts a fresh track, so stale audio never plays. Speeds above 1.6× are produced by the model at 1.6× and then time-stretched by `AudioTrack` with pitch preserved.

Google voices can't use this pipeline: Google's speech app plays the audio itself. For those, `Reader` sends one request per sentence and highlights each sentence when its audio starts.

## Licenses

Murmur is GPL-3.0 because the sherpa-onnx voice frontends include espeak-ng (GPL-3.0). Each voice model has its own license, listed in `app/src/main/assets/voices.json`. Some Piper voices are non-commercial only.

The interface font is [Figtree](https://github.com/erikdkennedy/figtree), under the SIL Open Font License 1.1 (`licenses/Figtree-OFL.txt`).
