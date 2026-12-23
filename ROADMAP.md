# Roadmap

Planned work for Murmur. Items move to the README's feature list once they ship.

Status: **Done** (on a branch, not released), **In progress**, **Planned**, **Idea** (not decided).

## Before first release

Gaps found in a review of the app (November 2026). The first group is needed for any public release; the rest should be in the first version.

### Third review (November 27, 2026)
A pass over web import, the text pipeline and file formats, and playback, library, sharing and notification reading. Confirmed bugs were fixed in five commits; improvements found along the way are listed in their own sections below (Reading, Importing, Playback, Smart web import).

**Fixed in this review**
- Library: listening again to a Done item keeps its place (it went back to the start); scrolling to the end in reader mode marks it Done; library import doesn't change the Last listened order.
- Playback: Forward on a long sentence moves ahead instead of restarting it; pausing a notification read lets other apps' music resume; a notification that can't be read (during a call) keeps its notification; Listen from here and Import again on the open item work; Play after the end goes on to Up next.
- Sharing: shared files are copied off the main thread; Save for later keeps long HTML (it was cut to 4,000 characters); each kind of notification has its own ids (import progress replaced the Preparing notification); Save for later's Cancel cancels the save; only content:// files are imported; Read clipboard and screen routes can't be triggered by other apps; a repeated "OK" in a chat is read after the chat was opened.
- Text: short PDFs keep their first and last lines; page numbers only removed at page edges; links at the end of a sentence keep the full stop; "C#", "5 * 3" and "__init__" keep their symbols; "etc.", "U.S." and "World War I." can end a sentence; exponents and ordinals in `<sup>` are kept; the Code blocks setting covers Markdown, HTML files and EPUBs; EPUB encoding, language, footnotes and DRM-encrypted chapters.
- Web import: tables with colspan, rowspan and several heading rows; inline code in a sentence is kept; one notice for wrapped code blocks; "next post" links aren't added as page 2; footnotes and reference sections left out; bot-check pages tried in the off-screen browser; `<meta refresh>` followed.

**Suspected, to check on the phone**
- Newspaper-style columns in photos may be read as a table.
- Two items opened quickly one after the other may finish loading out of order.
- The 15-minute guard against devices resuming playback uses Media3's deprecated `onPlayerCommandRequest`; check it still runs.
- Very large shared text plus HTML may still come close to Android's 1 MB limit for intents.
- Library documents are saved without fsync, so a power cut right after a save could leave an empty file; library import loads the whole export into memory.

### Second review (November 17, 2026)
A full pass over the code (playback, notifications, sharing, importing, library, reader, voices, settings, startup, build) plus a fresh-install run on the emulator. Most findings are fixed, each in its own commit; what's left is below. The items after this section are still open from the first review.

**Still open**
- **Release signing key.** Release builds are unsigned until a release key is configured (see below). Needs a key you create and keep.
- **Source code link.** The About page has no source link (open-sourcing is undecided). Send feedback is done.
- **Privacy policy for the Play listing.** The in-app Privacy page exists; Play also needs it at a public web address.
- **GPL-3.0 (`espeak-ng`) + proprietary ML Kit licensing (`play` flavor).** Decide before any public `play` release how to handle linking GPL-3.0 `espeak-ng` (bundled in `sherpa-onnx`) with proprietary Google ML Kit libraries in the same APK. Options: ship `play` without `espeak-ng` (using Google ML Kit GenAI TTS, System TTS, and/or non-GPL models), move `espeak-ng` into a separate open-source engine/plugin app, or confirm distribution terms with counsel. The `foss` flavor has no ML Kit and is clean.
- **"Read aloud with Murmur"** doesn't appear in Chrome's text selection menu (cause unknown).
- **Test on a phone**: library export and import, the Up next list, the About pages, and startup speed (the emulator froze repeatedly from memory pressure, so these weren't checked there).

**Fixed in this review**
- Security: the playback service ignores share, notification and cancel commands without Murmur's private token, and reads shared text files only by name from its cache.
- Library: an unreadable index is kept and the library rebuilt from saved documents; entries a version can't read are kept; changes wait for the library to load; documents are saved atomically; Undo after Delete.
- Targets Android 16 (API 36).
- Google voices (ML Kit) start only when one is selected or a voice screen opens, off the main thread.
- Notification reading: the article continues afterward even when the notification's sound paused it; other apps' music resumes (temporary audio focus); message text is cleared when reading is turned off; without a voice, Play keeps the message.
- Import: large PDFs are parsed from a file; text files over 20 MB are refused with a message; linked PDFs up to 100 MB; one-paragraph-per-line text keeps its paragraphs; UTF-16 and Windows-1252 text; EPUB non-linear pages left out; each import has its own temp file; shared files are copied before the share screen closes.
- Playback: Pause while preparing is respected; a deleted queued item can't leave the player stuck; audio tracks are always released; the Preparing/Saving notification keeps an article's media controls.
- Reader: scrolling to the end marks Done only in reader mode; Find runs off the main thread.
- Voices: delete runs in the background; failed downloads are cleaned up; free space is checked; one notification per download; an unavailable Google voice is replaced.
- App: rotation doesn't re-run how the app was opened; the notification permission is asked once; backup rules leave voices out; import machinery loads on first use.
- Welcome flow: shows Allowed after allowing; Skip still downloads the chosen voice; shows the download stage.
- Accessibility: sliders have names for TalkBack; compact rows are 48dp tall.
- Site sign-in survives rotation and saves cookies on Close.

**Added for release**
- Release build tested (R8 8.13 for Kotlin 2.3 metadata): launch, on-device voice and PDF import work.
- Save for later runs as a background data-sync job, not the media service.
- New launcher, splash and notification icons (violet waveform).
- About: version, Privacy, Open source licenses, Voice credits.
- Non-commercial voices labeled on Download voices.
- Up next list in the expanded player.
- Library export and import (Settings > Library).

### Release signing key — Planned
The build reads the key from Gradle properties or environment variables ([app/build.gradle.kts](app/build.gradle.kts)) and leaves release builds unsigned without one. Still to do: create a release key and keep it outside the repository, with a backup. An app published with one key can't switch to another without users uninstalling first.

### Backup rules — Done
The manifest allows backup but has no rules, so downloaded voices (30–330 MB each, in `files/voices`) count toward Android's 25 MB cloud backup limit. Once that limit is exceeded, Android skips the backup completely, so the library and settings probably aren't backed up today.
- Exclude `voices/` and `site-icons/` from cloud backup (`dataExtractionRules` for Android 12+, `fullBackupContent` for older versions)
- Website sign-ins are never backed up or transferred.
- **Back up library** (Settings › Library, on by default): when off, only the settings go into the phone's online backup. A direct transfer to a new phone still copies the library.
- Decide whether device-to-device transfer, which has no size limit, should copy voices

### Library export and import — Done
Export the library (documents, progress, Done state) to a file and import it on another phone. Listed under Ideas until now; moved here because a reset or new phone otherwise means starting over.

### About page — Done (except the source link)
Today it's one paragraph ([SettingsScreen.kt](app/src/main/java/app/murmur/ui/screens/SettingsScreen.kt)). Add:
- Version and a link to the source code (GPL-3.0 expects the source to be offered with the app)
- **Open source licenses**: sherpa-onnx, ONNX Runtime, espeak-ng, pdfbox-android, OkHttp, Commons Compress, AndroidX, Figtree
- **Voice credits and licenses**, from `voices.json`. Some Piper voices are non-commercial only, so the license should also be visible on the Voice screen.
- Privacy policy (see below)

### Privacy policy — Planned
Required for the Play Store, especially with notification access and internet access. Short, since reading is done entirely on the phone: what's fetched (web pages, site icons, voice downloads) that the library is in the phone's backup unless **Back up library** is off, and that notification text is kept in memory only.

### Send feedback — Done
There's no crash reporting, which fits the no-tracking promise, but also no way to report a problem.
- **Send feedback** in About opens an email to jumblemint@gmail.com with the app version in the subject, the phone model and Android version in the body, and the playback log attached (voices used, play, pause and audio focus times; not what was read). Nothing is sent until the user sends it. Described on the Privacy page.
- The playback log is `files/logs/playback.log` (two 512 KB files kept), also readable with `adb shell run-as app.murmur cat files/logs/playback.log`.
- Once the source is public, a GitHub Issues link could sit beside it for people with GitHub accounts.

### Test before release — Planned
- Notification reading on a phone (see Notification reading below)
- Smart web import on common news sites (see Smart web import below)
- TalkBack: the player card, swipeable rows, filter chips and the reader. People with low vision or dyslexia are likely users of a read-aloud app.
- Reader text contrast in the dark theme. Article text looked dark gray on a dark background on the emulator (possibly from work in progress).

### Also wanted for the first version
These are described in their own sections:
- Sort and selecting several items are done (see Library management).
- Bookmarks (under Ideas → Reader)
- Quick Settings tile to read the clipboard (Sharing)
- Word documents (Importing)

## In progress

### Smart web import — In progress
- Site handlers for common news sites
- Reading tables aloud, with optional on-device summaries (play build)
- Markdown and HTML file import
- Remaining: test on common news sites
- Ideas from the November 27 review:
  - Use the page's JSON-LD `articleBody` and its AMP version as other candidates, and keep the best text
  - Scroll the off-screen browser so pages that load more text on scroll are complete
  - Shape tables and code after Readability, on the kept content only, so sidebar tables aren't summarized and then dropped (also needed for "Change table and code reading for the current article")
  - Read math from its alt text or TeX annotation instead of leaving a gap
  - Spoken cues for quotes ("Quote… End of quote"), numbered lists and embedded videos
  - Table summaries in the article's language
  - Hacker News and Reddit link posts: offer to import the linked article

## Sharing

### Ask before resuming a saved page — Done
When a shared web page is already in the library, ask what to do instead of always resuming the saved copy. Starting partway through an article you forgot you'd started can be confusing.
- A popup with two buttons and a checkbox:
  - **Resume**: continue the saved copy from where you left off
  - **Import again**: fetch the page again, replace the saved copy, and start from the beginning
  - **Don't ask again** (checkbox): remember the button chosen and stop showing the popup (changeable in Settings)
- Setting: **When sharing a saved page**: Ask (default), Resume, Import again
- Share → speak normally runs without opening the app, so the popup needs its own small dialog activity shown over the app you shared from.

### Share menu: Read aloud now, and Murmur — Done
Murmur has two entries in other apps' share menus:
- **Read aloud now**: starts reading right away, with nothing in between (unchanged).
- **Murmur**: a popup over the app you shared from, with:
  - **Add to queue**: read it after what's playing, or now if nothing is
  - **Save for later**: add it to the library without reading it. Needs no voice. Hidden when the link is already saved.
  - **Open in Murmur**: import it and open it on screen in the reader, without playing
- When a shared link is already in the library, the popup shows its title and says so.

### Quick Settings tile to read the clipboard — Planned
A **Read clipboard** tile in Quick Settings that reads whatever text you last copied, from any app.
- Main use: WhatsApp and other apps that have Copy but no Share for messages. Copy the text, pull down Quick Settings, tap the tile.
- Android only lets the app in front read the clipboard, so the tile opens a brief invisible screen that reads it, then starts reading the same way a share does (saved to the library, playback notification, no need to open the app).
- If the clipboard holds a link, import the page instead of reading the address aloud.
- If the clipboard is empty or isn't text, show a short message ("Nothing to read on the clipboard").
- The tile has to be added once from the Quick Settings edit screen. Android 13+ can offer to add it from inside the app, for example from Settings.

### WhatsApp messages — Researched, needs a decision
Make it easy to listen to a WhatsApp message or conversation.

**What WhatsApp allows on Android (as of November 2026; recheck before building):**
- **No Share button for text messages.** Long-pressing a message offers Copy and Forward, and Forward only sends to other WhatsApp chats. WhatsApp tested a bar for sending messages to other apps in a 2024 beta, but there's no sign it reached the regular app.
- **Selecting part of a message** is in beta on Android (2025) and already available on iPhone. Where it's available, Murmur's existing "Read aloud" option in the text selection menu should appear.
- **Export chat** (⋮ → More → Export chat) sends a whole conversation through the share sheet: a .txt file without media, or a .zip containing the .txt and attachments with media. Each line looks like `11/15/26, 9:41 AM - Name: message`.

**Options, easiest first:**
1. **Read clipboard.** The flow would be: long-press a message, tap Copy, then start Murmur reading with one tap. Possible ways to start it:
   - A **Quick Settings tile** ("Read clipboard") that opens a brief invisible screen, which is allowed to read the clipboard, then starts reading like a share does. Works from any app, not just WhatsApp.
   - A **launcher shortcut** (long-press the Murmur icon) that does the same.
   - In the Library, offer copied text the same way copied links are offered now.
2. **Pixel screen selection.** In Recents, choose Select, highlight the message and choose Share → Murmur. This already works where Pixel shows Share for selected text (reports on the latest Pixel updates are mixed). Nothing to build. Could be mentioned in a help or tips screen.
3. **Exported chats.** Exporting without media already reaches Murmur as a text file today, but it's read with every date, time and name. Planned improvements:
   - Recognize the WhatsApp format and read it as "Name: message", leaving out repeated timestamps
   - Skip lines like "<Media omitted>", "This message was deleted" and the end-to-end encryption notice
   - Start a new chapter for each day
   - Accept the .zip export (with media) and read the chat text inside it
4. **Reading incoming messages from notifications** (notification access). Now built as **Notification reading** (see below), off by default.

**Suggested:** option 1 (Quick Settings tile, now its own Planned item above) and option 3 (exported chats).

### Notification reading — Built, needs testing on a phone
Settings → Notification reading. Off by default; needs notification access.
- Apps appear in a list after they send a notification. Only checked apps are read; for other apps, only the package name is stored.
- Murmur posts its own notification for each chat (or each notification from other apps) with Play and Dismiss. Messages that arrive close together are grouped ("Mom · 3 messages"), and the full message text is read, not just what's visible in the notification.
- Playing pauses what's being read, reads the notification, then resumes at the same sentence. Pausing while a notification is read keeps the article paused afterward, even if more notifications are read. Notification text is kept in memory only and never saved to the library.
- Auto-play (off by default), set per app. Each app has its own conditions: only with headphones or Bluetooth, respect Do Not Disturb, respect silent and vibrate, and a Screen choice (on, off, any time). What's read aloud and the sound played first are also set per app.
- Murmur's notifications use normal importance, so they appear with other notifications rather than under Silent, but without their own sound or vibration.
- Attachments in chats (voice messages, photos, videos, GIFs, stickers, documents, locations, contacts, polls) are recognized from WhatsApp's emoji labels or the attached file's type. Within a conversation they're named ("Voice message, 12 seconds.", "Photo: At the beach") instead of reading the emoji. A chat with only attachments and no captions gets no notification unless the app has Auto-play on; then it's announced ("WhatsApp. New voice message from Tim Jones."). Deleted messages are skipped.
- A one-time card on the home screen suggests it once the library has items.
- To check: whether Android allows auto-play to start the playback service from the background (there's a fallback that reads in place), and how WhatsApp's notifications look in practice.
- To decide: hide sender names from the lock screen and car display while a notification is read (today the readout's title, such as "Mom · 3 messages", shows there); and whether conversations allowed through Do Not Disturb should be read during it.

## Reading

### Reader mode — Done
Articles can be read on screen as well as listened to, without getting in the way of listening.
- **Open in Murmur** in the share menu popup opens an article straight into the reader.
- Opening an article while something else plays doesn't interrupt it. The article opens for reading with the player bar hidden and a **Play** button that switches the player to it, starting from the top of the screen.
- One place per article: in reader mode, scrolling moves where listening would continue, and listening moves where reading continues. Outside reader mode, scrolling is only looking around, so Play carries on where listening stopped (tap a sentence to listen from there). Scrolling to the end marks it as done.
- **Reader mode** (the Reader mode button in the top bar) opens the article on its own screen: full screen, with only a thin progress line at the bottom. It's for reading only: it has no player, and opening it pauses the article if it was playing. **Listen from here** in the ⋮ menu goes back to the article and reads aloud from the top of the screen. The phone's status and navigation bars stay hidden. Reader mode's own controls are floating bars, modeled on the DeepNotes reader. The top bar has Back, text size (− 100% +), and **Font**, **Colors** and **Spacing** menus. The ⋮ menu has Listen from here, Find in article and Chapters. Pinching also changes the text size. A tap shows or hides the bars and never starts listening, so getting ready to select text is safe. Scrolling down hides them again, scrolling up brings them back, and Back returns to the article at the place you reached.
- While reading, the screen doesn't jump to follow the voice, and tapping text only starts listening when the article is the one in the player.
- **Text settings** apply only in reader mode. You change them from reader mode's bar, or in Settings → Appearance → Reader mode. Outside reader mode, articles use the standard style. They include: colors (Match app, White, Gray, Sepia, Dark, Black, and Red, which is red text on black for reading at night), text size, font (Sans serif, Serif, Condensed, Monospace), line spacing, margins (Narrow, Normal, Wide), alignment (Left or Justified), and **Keep screen on** while reading (in Settings). In reader mode's bar, the Colors menu previews each choice as "Aa" in its own colors, and the Spacing menu shows line spacing, margins and alignment as small pictures.
- The top bar shows reading time left under the title once the header scrolls away. In reader mode, a bottom bar shows the chapter, how far along you are and the time left, with a slider to move through the article.
- Long press selects text, with Copy and Select all. Outside reader mode, a tap listens from that sentence.
- The header shows listening and reading time ("51 min listen · 34 min read").
- Not yet: images, tappable links, Share in the selection menu, bookmarks.

### URLs in text — Planned
Choose how web addresses written in the text are read.
- Setting: **Read web addresses**, with options:
  - **Say "link to [site]"** (default): reads `https://www.example.com/a/b` as "link to example dot com"
  - **Skip**: leaves addresses out completely
- Today every address is already read as "link to [site]" ([SpeechText.kt](core/text/src/main/kotlin/app/murmur/text/SpeechText.kt)), with no setting. This item adds the setting and the Skip option.
- Link text in web articles (the words you'd tap on) is read as normal text either way.

### Numbers, dates and symbols — Planned
Read numbers and symbols the way a person would, instead of leaving them to the voice. Today only links, emails, "&" and "%" are changed ([SpeechText.kt](core/text/src/main/kotlin/app/murmur/text/SpeechText.kt)).
- Years ("1999") vs. numbers, ordinals ("21st"), times ("10:30", "3pm"), dates ("2026-11-27", "Nov 27")
- Money with cents ("$249.98", "€5", "£3m"), percentages, ranges with an en dash ("$200–$400", "1914–1918")
- Units ("55A", "240V", "5/8\"", "°F"), fractions, negative numbers, phone numbers read digit by digit
- Roman numerals in names ("Chapter IV", "World War II"), bullets, and emoji (left out or named briefly)
- The words added ("and", "percent", "link to") follow the article's language

### Smarter code reading — Idea
- Say the language and length: "Kotlin code, 12 lines" (from the code fence or `class="language-…"`)
- In code that's read, say names the way they're meant: "getUserName" as "get user name", "max_speed" as "max speed", "src/main/App.kt" as "App dot k t"; read operators (`==`, `->`, `&&`) as words
- A mode that reads only function and class names and comments

### Smarter table reading — Idea
- AI summaries end with the highest and lowest value of up to 3 number columns, calculated from every row instead of by the model ([TableExtremes.kt](core/text/src/main/kotlin/app/murmur/web/TableExtremes.kt)), and say how many rows they cover when a table is too long for the model (done). Next: read the calculated values without AI too, and add totals
- Units from a column heading ("Price ($)") attached to each value
- Don't repeat long column headings on every row of a long table
- Tables in digital PDFs, using the text positions (done; see Better PDF layout)

### Change table and code reading for the current article — Planned
Switch how the open article handles tables while listening, without changing the default in Settings.
- **Tables**: Skip, Read row by row, Summarize with AI (when the phone supports it)
- **Code blocks**: Skip, Say "A code block appears here.", Read line by line (same options as Settings)
- In the reader's More options menu, or as a control in the expanded player. Only shown when the article has tables or code blocks.
- The choice is saved for that article. Settings stays the default for new imports.
- Today these modes are applied when the article is imported, and the original page isn't kept. Changing them means re-extracting the text, so this needs one of:
  - keeping the original HTML for each document, so it can be re-extracted offline, or
  - keeping every version of each table (skipped, rows, summary) in the document and choosing at playback time
- Playback should stay at the same place in the article after switching.

## Playback

### Unintended resuming — Done
Playback sometimes started again when it wasn't wanted. Fixes:
- **Devices:** after Murmur has been paused for 15 minutes, Play from headphones, car stereos, Android Auto and other apps is ignored. Murmur's own buttons and the phone's lock screen and notification media controls still work.
- **Interruptions:** after a call or another app takes the audio, Murmur resumes only if the interruption was shorter than 2 minutes, and only the same article.
- **Notifications:** pausing while a notification is read keeps the article paused afterward.
- **Scrolling:** outside reader mode, scrolling no longer moves where listening continues.

### Faster and steadier playback — Planned
Found in the November 27 review:
- Stop synthesis early after Pause, Seek or a speed change (sherpa-onnx can stop through its callback), so Kokoro doesn't finish a long stale sentence first
- Change speed without restarting the sentence, and keep the last sentences so Previous and Rewind are instant
- Skip a sentence the voice can't synthesize and keep reading
- A wake lock while synthesis runs with the screen off, if playback stalls on slow phones
- Load the voice while a shared page is imported, so reading starts sooner
- The media notification's subtitle shouldn't change every sentence (car displays flicker)
- Sleep timer: End of chapter, fade out, add 5 minutes; keep counting correctly while the phone sleeps
- After a restart, Play from headphones, the car or the system media controls resumes the last item (Media3 `onPlaybackResumption`); Up next is kept and can be reordered

### Slower and Faster in the notification — Done
The media notification's Speed button, which stepped up through 1.0×–2.0× and wrapped back to 1.0×, is replaced by Slower and Faster buttons ([MediaButtons.kt](app/src/main/java/app/murmur/playback/MediaButtons.kt)).
- Each button shows the speed it moves to, from 0.5×, 0.8×, 1.0×, 1.2×, 1.5×, 1.8×, 2.0×, 2.5× and 3.0×. Slower is always first and Faster second; at the slowest or fastest speed, Rewind takes the missing button's place.
- A speed slider can't open from the notification: on Android 13 and later the system draws the media controls, and a button tap only sends a command to the playback service, which isn't allowed to open a screen.
- Android's media controls have room for two custom buttons beside previous and next, so Rewind now shows only where there's more room (such as Android Auto). Previous sentence still goes back from the notification.
- Forward from a car, watch or headphones moves by the Rewind setting's seconds, as in the app.

## Voices

### Remove the Google voices setting — Done
Remove the **Google voices** switch from the bottom of the Voice screen ([VoicesScreen.kt](app/src/main/java/app/murmur/ui/screens/VoicesScreen.kt)), so Google voices appear on the Voice screen without turning them on first (play build, on phones that support them).
- Today they're opt-in (`requiresOptIn` in [VoiceSource.kt](app/src/main/java/app/murmur/voice/VoiceSource.kt), `googleVoices` in [Settings.kt](app/src/main/java/app/murmur/settings/Settings.kt)), and the voice list only loads after the switch is turned on. Without the switch, the list loads at startup, so check that this doesn't slow down opening the app.
- On phones where Google voices aren't available, nothing should appear, and no error should be shown.
- The switch's note that every Google voice can sound the same on some phones goes away with it. To decide: whether to keep that note somewhere, such as on the Voice screen.
- Remove the saved setting and the opt-in code once nothing uses them.

### Stop or switch voice previews — Done
Control voice previews on the Voice screen while one is playing.
- Today, tapping Play on a voice shows a spinner on that voice until the sample ends, and every other Play button is disabled meanwhile ([VoicesScreen.kt](app/src/main/java/app/murmur/ui/screens/VoicesScreen.kt)). There's no way to stop a sample early or try another voice without waiting.
- **Stop**: while a sample plays, its Play button becomes a Stop button. Tapping it stops the sample right away.
- **Switch**: Play stays enabled on the other voices. Tapping one stops the current sample and starts the new one.
- Show a spinner only while the sample is being prepared, then Stop once it's playing.
- Stop the sample when leaving the Voice screen.
- To check: stopping Google voices mid-sentence, since Google's speech app plays them rather than Murmur.

## Importing

### Scanned PDFs — Done (play build)
PDFs without a text layer, or with some scanned pages, are read with ML Kit text recognition on the phone ([MlKitPageReader.kt](app/src/play/java/app/murmur/library/MlKitPageReader.kt)).
- A page with fewer than 20 letters and digits is drawn at about 200 dpi and its text recognized. Pages with a full text layer are unchanged.
- A page with a little text (under 300 letters and digits) whose images cover at least half of it is recognized too, such as a scan stamped "Scanned with CamScanner". The recognized text is used only when it has at least twice as much; otherwise the page keeps its own text, such as a photo's caption ([ScannedPages.kt](core/text/src/main/kotlin/app/murmur/text/ScannedPages.kt)).
- The import shows which page is being recognized, and Cancel stops after the current page.
- Google Play services downloads the model (when Murmur is installed), so the app stays the same size. Until it has, the import fails with a message to try again in a few minutes.
- Latin script only (English, Spanish, French, German and so on). Up to 500 scanned pages, about a second each.
- Not yet: other scripts (Chinese, Japanese, Korean, Devanagari models exist); a scanned area on a page that also has plenty of text; progress and Cancel for a PDF opened with "Open with", which only plays the loading sound.
- The foss build has no text recognition; scanned PDFs show "This PDF has no text layer (it may be a scan)". Tesseract would work there but adds a lot to the app's size.

### Images and original files — Done
- **Images** (photos, screenshots) can be shared to Murmur or picked from Add, and their text is recognized and read (play build). Large photos are scaled to 3000 px on the longest side first.
- **Original files**: imported PDFs and images are kept in `files/originals`, and **Open original** (item menu and reader menu) opens them in the phone's PDF viewer or gallery. Left out of cloud backup because of their size, and not included in library export. Deleted with the item.
- PDFs imported before this change, and PDFs from web links, have no kept file (web links open the page instead).
- Not yet: several images shared at once as one item (pages of a scanned letter, for example).

### Better PDF layout — In progress
Use where each piece of text is on the page (PDFBox's text positions) rather than reading line by line:
- Done: pages with two or more columns of text are read one column after another. Titles and captions that cross the columns are read where they are, and tables stay whole ([PageColumns.kt](core/text/src/main/kotlin/app/murmur/text/PageColumns.kt)). **Refresh PDF text** applies it to PDFs already in the library.
- Headings found by font size, as chapters; PDF bookmarks as chapters when there are any
- Footnotes at the bottom of a page left out or read at the end, and footnote numbers in the text left out
- Running headers and footers found by position as well as by repeated text
- Done: tables follow the **Tables** setting ([PdfTables.kt](core/text/src/main/kotlin/app/murmur/text/PdfTables.kt)). Lined-up text counts as a table only with a column of numbers or lines drawn around the rows, so contents pages, lists and authors' names stay text. When tables hold most of a PDF's text, they're read even on **Skip**.
- Tables that go on over a page break as one table, with the headings from the first page

### More formats — Idea
- EPUB chapter names from the book's table of contents
- OpenDocument text (.odt), RTF, FB2, and Markdown, CSV and TSV files in the file picker and share menu
- Project Gutenberg books: leave out the license header and footer, and find "CHAPTER I" headings
- Recognize a file's format from its contents when it has no extension
- Text recognition for other scripts (Chinese, Japanese, Korean, Devanagari)
- A language guess for PDFs and text files, so the right voice is used

### Word documents (.docx) — Planned
Open and share Word documents. Today .docx files can't be picked from the Add menu or shared to Murmur.
- Read the text, headings (as chapters), lists and tables from the document. A .docx file is a zip of XML files, so this can use the existing XML and zip handling without adding a large library like Apache POI.
- Add the Word file type to the file picker and to the share and "Open with" targets.
- Older .doc files (before Word 2007) use a different binary format and aren't included.

## Library

### Library management — Done (not yet checked on the phone)
- **Filter and sort panel**: the Filter button in the top bar (with a dot when anything isn't the default) opens a bottom panel with **Status** (All, Reading, Unread, Done), **Sort by** (Date added, newest first, the default; Last listened; Title, A–Z ignoring case, accents and leading quotes; Time left, shortest first with done items last) and **Type** (All types, Web pages, PDFs, Books, Images, Shared text, Text files; only types in the library are listed), plus Reset. The sort is remembered. Last listened is recorded from this version on.
- The row below has just **Reading** and **Unread**, as toggles: tapping the active one shows everything again. Filters chosen in the panel (Done, a type) show at the start of the row as chips with an X.
- **Select several**: long-press an item to start selecting; tap others to add or remove them. The top bar shows the count, Select all (everything the filters show), Mark as done or unread, Delete (with Undo) and, under More options, Add to Up next. Back or the X ends selecting.

### More library management — Idea
- Clear done items: delete everything marked done, optionally automatically after 30 days
- Storage: how much space each item's kept original takes, with a way to remove originals but keep the text
- Tags or folders
- Duplicates: offer to remove items with the same title and text

### Mark as done, with a swipe — Planned
Mark items in the library as done by swiping them. **Mark as done** and **Mark as unread** in the item's menu are done, and so is marking an item done when it's read to the end.
- **Swipe** an item in the library list to mark it as done. Swiping a done item marks it as not done.
- An **Undo** button appears briefly in a message at the bottom of the screen after swiping.
- A done item shows a check mark, and its progress bar is hidden.
- To decide:
  - Whether done items stay in the list, move to the bottom, or are hidden behind a "Show done" filter
  - Whether swiping the other way does something too, such as delete (with Undo)

## Appearance

### Redesign, phase 1: theme and library — Done (`redesign-phase-1` branch)
- **Theme settings** at the top of Settings ([ui/theme](app/src/main/java/app/murmur/ui/theme)):
  - **Theme**: System default, Light, Dark
  - **Color**: Violet (default), Blue, Teal, Green, Orange, Rose, and Wallpaper on Android 12+
  - **Black background**: pure black instead of dark gray in the dark theme
- Rounder shapes and heavier headings across the app
- Library:
  - Murmur mark in the top bar
  - **All / Reading / Unread / Done** filter chips. An item is Done when it's listened to the end, or from **Mark as done** in its More options menu (**Mark as unread** undoes it)
  - Rows show the site's icon (downloaded once per site and kept on the phone) or a tile for the kind of item, time left and total ("2 min (8 min total)"), and a progress bar
  - The item being read is highlighted, with moving bars while it plays
  - Titles that are only a web address show the words from the address instead
  - Round + button; it shows "Add" while the library is empty
- One player, docked at the bottom of the library and the reader (replacing the reader's player card and bar and the library's mini player):
  - Collapsed by default: the item's icon, title, chapter and time left, Rewind, Play/Pause and a progress line
  - The chevron, a swipe up or tapping the title in the reader expands it: chapter skipping around the chapter name, a seek bar with sentence count and time left, Rewind and Forward by the Rewind setting's seconds, previous and next sentence, and Speed, Sleep and Voice buttons
  - Opens expanded when Murmur is opened from the playback notification; Back or a swipe down collapses it
- Figtree (OFL) bundled for the interface, so it doesn't depend on the phone's font. Article text keeps the phone's font.

### Redesign, phase 2 — In progress
Bring the rest of the app in line with the library.
- Done:
  - Settings opens to a list of categories, each with an icon and a summary of its current values: Voice, Playback, Appearance, Reading, Sharing, Notification reading and About. Each opens its own page, with options grouped in rounded cards
  - Settings with a few options (Rewind button, Code blocks, Tables, the sharing choices) are one row showing the current choice, which opens a dialog with the options
  - Voice moved from the library's top bar into Settings (the player's Voice button still opens it); the Google voices switch moved to the Voice screen
  - Sliders show their value beside the title; actions are rows instead of outlined buttons
  - Voice and Download voices: segmented card lists; the selected voice is highlighted with a check badge, other voices show their initial
  - Reader: a header with the site's icon and name, the title, author, date and listening time. The top bar shows the title only after the header scrolls away, and a first paragraph that repeats the title isn't shown twice. The sentence being read gets rounded bars per line, without changing the font weight
  - Dialogs: Paste text and Web page link show their Add menu icon, open the keyboard right away, and use the web address keyboard for links. Clear and Delete use the error color
  - The popup shown over other apps when sharing a saved page uses the app's theme and color instead of fixed navy and gold
- Planned:
  - Further player updates, such as a larger artwork tile in the expanded player
- To decide:
  - Reader-only color themes, such as sepia, separate from the app theme
  - Whether text size and font (listed under Ideas) belong in Settings too

## Search

Search has three scopes, built in this order.

### 1. Find in article — Done
Search inside the document that's open in the reader.
- Search icon in the reader's top bar opens a find bar
- Every match is highlighted; the current match is shown in a stronger color
- Previous and next arrows (and the keyboard's Search key) move between matches, with a "3/12" count
- Ignores case, accents and curly quotes ("cafe" finds "Café")

### 2. Library search, titles only — Done
Search titles, authors and site names across the library.
- Search icon on the Library screen, with a "Titles only" filter
- Instant, since it only uses the library index

### 3. Library search, full text — Done
Search the text of every saved document.
- "Full text" filter (the default), alongside "Titles only"
- Each result shows a snippet of the first match and the number of matches
- Opening a result opens the reader with the find bar at the first match

### Search follow-ups — Planned
- **Search index**: full-text search reads each document from disk, with a memory cache. Move to a SQLite FTS index if large libraries (hundreds of books) make it slow.
- **Read from match**: a "Read from here" action on the current match.
- **Filter results by type** (web, PDF, EPUB, text).

## Ideas

Not planned yet. These need a decision before they move up.

### Library
- Tags or folders

### Reader
- Bookmarks, with a list per document
- Copy or share a sentence or paragraph

### Playback
- Per-document speed and voice
- Pronunciation dictionary
- Continue to the next item in the queue automatically

### Other
- RSS feeds that save new items to the library
- Home screen widget
- Browse the library from Android Auto
- Export an article as an audio file
