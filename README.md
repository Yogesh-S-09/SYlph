<p align="center">
  <img src="docs/brand/sylph-logo.svg" width="128" alt="Sylph logo" />
</p>

<h1 align="center">Sylph</h1>

<p align="center">
  An Android e-reader that reads your books aloud — with the spoken sentence and word
  highlighted on the page as you listen.
</p>

<p align="center">
  <b>v0.7.0 · preview</b> · Android 8.0+ · Kotlin · Jetpack Compose · Media3 · Readium · QuickJS
</p>

---

## Screenshots

| Library | Book details | Reader |
|:---:|:---:|:---:|
| <img src="docs/screenshots/library.png" width="240" /> | <img src="docs/screenshots/details.png" width="240" /> | <img src="docs/screenshots/reader.png" width="240" /> |
| **Listening** | **Reader settings** | **History** |
| <img src="docs/screenshots/listening.png" width="240" /> | <img src="docs/screenshots/tap-zones.png" width="240" /> | <img src="docs/screenshots/history.png" width="240" /> |
| **Browse** | **Catalogue** | **Download** |
| <img src="docs/screenshots/browse.png" width="240" /> | <img src="docs/screenshots/catalogue.png" width="240" /> | <img src="docs/screenshots/catalogue-book.png" width="240" /> |

## Features

### Library
- Import **several EPUBs at once**; covers, titles and authors are read from the book.
- **Resume** exactly where you stopped — chapter, paragraph and character — whether you were
  reading or listening. A *Continue reading* card takes you straight back.
- **History** of every chapter read or listened to, grouped by day.
- **Per-chapter progress**: every chapter remembers where you left it; finished chapters are
  faded with a check, part-read ones show how far you got. Long-press to mark read / unread.
- **Book details** with a chapter seek bar, *go to chapter #*, and read / listening markers;
  chapter filters, sorting and a fast-scroll bar for long books.
- **Filter, sort, display and group** like TachiyomiSY: tri-state filters (downloaded,
  unread, started, bookmarked, completed); sort by title, chapters, last read, last update
  check, unread count, latest chapter, chapter fetch date, date added or random; compact,
  comfortable, cover-only or list display with items per row and cover badges; tabs by
  category, source, status or author, or ungrouped. Search the library by title, author or
  source.
- **Categories** and a full-screen cover you can share, save or change.
- **Statistics**: books started and completed, chapters read, time spent reading and listening.
- **Open with / Share**: send an EPUB to Sylph from your file manager, browser or chat app.

### Browse
- **Online catalogues (OPDS)**: Project Gutenberg is built in; add your own **Calibre**,
  **Calibre-Web**, **Kavita** or **Komga** server, with a user name and password if it asks
  for one (Basic or Digest sign-in; kept on the phone, never in backups).
- Browse, search and scroll endless lists; each book has a page with its cover, details and
  every EPUB edition, smallest first. **Download** puts it straight into your library.
- **Sources, Extensions and Migrate** tabs, like Mihon: the last used and **pinned** sources
  come first, web sources are grouped by language with a **Latest** button, and **global
  search** asks every source (or the pinned ones) at once.
- **Migrate** a book to another source (or an EPUB to a web novel): read chapters, bookmarks,
  history, categories and a custom cover carry over; *Copy* keeps both.

### Novels · Comics · Anime
- Press **Library** again to switch between **Novels**, **Comics** and **Anime**; History and
  Browse follow. Move a book to another library from the selection bar.
- **Add files**: EPUB and **PDF**, comics (**CBZ**, **CBR**), audiobooks (**M4B** with its
  chapters, M4A, MP3) and videos (**MKV**, MP4, WebM, AVI). Audio and video stay where they
  are; Sylph only keeps a permission to read them. *Open with* and *Share* work for all of them.
- **Page reader** for comics and PDFs: right to left, left to right, vertical pages or a long
  strip (webtoon), pinch and double-tap zoom, preloading, progress per page.
- **Audiobooks** play in the background with the notification and lock-screen controls,
  chapters, ±30 s, speed and a sleep timer, and a mini player on the home screen.
- **Videos** play full screen with audio and subtitle tracks, speed, swipes for brightness
  and volume, picture-in-picture and resume, or in **another player** (VLC, mpv, MX, Just Player).

### Comics from Mihon extensions
- Add a **Mihon extension repository** you trust in *Browse › Extensions* (Comics), then
  install extensions. They're installed **privately** inside Sylph, with no system install, and
  updates must be signed with the same key as the repository's.
- Sylph carries **Mihon's own source API** (extension library 1.4 to 1.7, Apache-2.0), so
  current extensions run unchanged. Tested with MangaDex.
- **Paperback 0.8 sources** too: add a Paperback repository (`versioning.json`) the same way.
  Its sources run in Sylph's JavaScript sandbox and appear beside Mihon's.
- Browse popular and latest series, search with the source's **filters**, or search **all
  comic sources** at once; TachiyomiSY's **Feed** tab shows the newest series of the sources
  you choose.
- Each series has a page like TachiyomiSY's (In library, WebView, genres, chapter dates,
  Resume); chapters open in the page reader, which switches to the **long strip** for manhwa
  and webtoons.
- **Updates** tab: the new chapters each check finds, by day. **Download** chapters to read
  offline (Downloaded only), from a series, from Updates, or by the batch; More › **Download
  queue** shows them, and they keep going in the background.
- **Migrate** a series to another comic source, keeping read chapters, categories and cover.

### Anime from Aniyomi extensions
- Add an **Aniyomi extension repository** you trust in *Browse › Extensions* (Anime). Like
  Mihon's, the extensions stay **private** inside Sylph, and Anikku's extensions work too
  (extension library 14 to 17).
- Sylph carries **Aniyomi's own source API** (Apache-2.0), so the same screens as for comics
  work: Sources with filters, Feed, global search, Migrate, series pages and Updates.
- Episodes stream in Sylph's player, with the source's **hosters**, **qualities** (sub and
  dub) and **subtitles**. With several videos Sylph **asks which to play** (or always plays the
  preferred one: the player's menu). Episode **pictures and summaries** show when the extension
  has them.
- **Download episodes**: tap to download, pause or resume; long-press to choose the video,
  its **quality, audio languages and subtitles**. Expired links are fetched again.
- **Foldable lists**: seasons, runs of 100 and an EPUB's parts and volumes, as deep as you set.
- Aniyomi and Anikku **`.tachibk` backups** restore their anime, also for extensions not
  installed yet. Not yet: torrent sources.

### Web novels
- **LNReader plugins**: add a plugin repository you trust in *Browse › Extensions* (Sylph
  ships none), then install, update or remove the sources you want.
- Browse a source's **popular** and **latest** novels, **search** and **filter**; every novel
  has a page with its cover, summary, genres and chapters.
- **Add to library**, then read and **listen** like an EPUB: the next chapters load ahead.
  **Download** chapters to read or listen offline, and check one novel or the whole library
  for **new chapters**.
- Sources' own **settings** (such as *Hide locked chapters*), and a **built-in web page**
  for sites that check for bots. When a site refuses, Sylph says so and offers to open it.

### Reader
- Real **pages** like an e-reader, not a scrolling web view: justified serif text, running
  chapter title, page and book progress.
- **Fullscreen** with the reader's own status line: **time top-left, battery top-right**.
- **Tap zones** like Mihon — L shaped, Kindle-ish, Edge, Right and left or Disabled — with
  horizontal / vertical inversion and a coloured zone map when you change them.
- Swipe or **volume keys** to turn pages; chapters flow into each other.
- **Search in the book**, then open the page or listen from there.
- **Long-press to select** text: bookmark it with a note, copy it, or listen from there.
- Paper, Sepia, Night or App colours; font size, line spacing, bundled fonts, justify; a
  status line you set up yourself (time, battery, chapter, page, progress).

### Listening
- Reads chapters aloud with your device's **text-to-speech** voice, in the background, with
  a media notification, lock-screen and headset controls.
- **Highlights the sentence being spoken and the current word**, using the timing reported
  by the speech engine, and **turns pages with the voice**.
- Start listening from any page; continues into the next chapter automatically.
- **Listen without opening the app**: long-press the Sylph icon → *Continue listening*, or
  add a per-book listening shortcut to your home screen from the book's ⋮ menu.
- **Sleep timer**: presets, end of chapter or any length; warning sound and fade-out; −5 / +5
  min in the notification; restarts on the events you choose. A **night timer** stops
  late-night listening on its own, and **shaking the phone** just after it stops resumes.
- **Your notification buttons**: choose the two extra buttons beside previous / next (sleep
  timer, speed, paragraph, chapter, bookmark, stop), what previous / next skip, and whether
  the progress bar counts down the sleep timer or shows the chapter.
- Engine, language, voice, **speed and pitch**, and a **pronunciation dictionary**.
- **Pauses for calls** and carries on afterwards.
- **Keeps going after Android stops the app**: press play on your headset, Bluetooth
  device or car and Sylph carries on where you left off. A one-time prompt (and
  *Text-to-speech › Behaviour*) turns off battery optimisation so speech isn't cut off with
  the screen off.

### Your data
- **Incognito mode** (no history or progress kept) and **Downloaded only** (only what is on
  the phone, nothing fetched to read) are switches at the top of *More*, with a banner while on.
- A **storage folder** you choose on first start, like Mihon: a copy of every imported book
  and automatic **backups**. Back up or restore by hand in *More → Data and storage*, one
  library or all of them. Novels, Comics and Anime each keep their own database.
- **Mihon / TachiyomiSY backups both ways:** export Comics as a `.tachibk`, and restore
  `.tachibk` files from Mihon, TachiyomiSY, Aniyomi or Anikku into Comics.

### Look and feel
- 11 app themes (plus Material You on Android 12+), light / dark / system and pure-black AMOLED.
- Animated splash and an adaptive, themed launcher icon.

## Install

1. Download `Sylph-0.7.0-arm64-v8a.apk` from the [v0.7.0 release](https://github.com/Yogesh-S-09/SYlph/releases/tag/v0.7.0)
   (most phones; older 32-bit phones take `armeabi-v7a`, emulators `x86_64`).
2. Open it on your phone and allow installing from that source when Android asks.

Already on an earlier version? Install 0.7.0 over it; your library and progress are kept.

> From 0.3.0 Sylph is signed with its **permanent release key**. It keeps the certificate
> the previews were signed with, so you don't need to uninstall anything (the earlier note
> about uninstalling no longer applies).

Text-to-speech uses the engine installed on your phone (usually *Speech Services by
Google*). Install or update it from the Play Store if listening reports that no engine is
available.

## Build from source

Requirements: Android Studio (2026.x or newer, bundled JDK) and Android SDK 37.

```bash
git clone https://github.com/Yogesh-S-09/SYlph.git
cd SYlph
./gradlew assembleDebug        # → app/build/outputs/apk/debug/app-<abi>-debug.apk (one per phone type)
./gradlew testDebugUnitTest    # unit tests
```

Or open the folder in Android Studio, pick a device and press **Run**.

The JavaScript libraries given to web novel plugins are prebuilt into
`source/lnreader/src/main/resources/lnreader/libs.js`, with their licences in `NOTICE.txt`
beside it. To rebuild them (Node.js 20 or newer): `cd tools/lnreader-libs`, then
`npm ci` and `npm run build`.

Release builds are signed only when `keystore.properties` exists in the project folder
(it is git-ignored). `scripts/setup-release-signing.ps1` creates it; without it,
`assembleRelease` produces an unsigned APK.

The Gradle daemon runs on JDK 25 (Android Studio's bundled runtime). If Gradle tries to
download a JDK and fails, point it at Android Studio's runtime in
`~/.gradle/gradle.properties`:

```properties
org.gradle.java.installations.paths=C:/Program Files/Android/Android Studio/jbr
org.gradle.java.installations.auto-download=false
```

## Project structure

Sylph is built to grow beyond novels: everything outside the readers is keyed on a
media-agnostic model (`Entry`, `Installment`, `InstallmentContent`), so manga and video
can be added as new modules later.

```
app/                 Shell: navigation, splash, mini player, More tab, backups
core/model           Media-agnostic model (JVM)
core/designsystem    Themes, logo, icons, shared components
core/database        Room: books, progress, history, categories, bookmarks
core/data            Library repository, listening session
feature/library      Library, history, book details
feature/reader       Paginated reader, highlighting, reader settings
feature/browse       Browse tab: OPDS catalogues, web novel sources, Extensions
reader/epub          Readium-based EPUB import
reader/local         CBZ / CBR / PDF / audiobook / video files, MP4 chapter reader
feature/manga        Page reader for comics and PDFs
feature/player       Video player and audiobook player (Media3)
source/tachiyomi     Mihon's source API, and loading Mihon extension APKs (and Paperback sources)
source/paperback     Paperback 0.8 sources in QuickJS (Paperback's App API)
core/backup          The .tachibk backup format
tts/api, tts/android Speech engine contracts and the Android engine
playback             Media3 session that plays synthesised speech
source/api           Source / extension contracts (for later online sources)
source/opds          OPDS 1.x client and parser (JVM)
source/lnreader      LNReader plugin host: repositories, QuickJS runtime (JVM)
tools/lnreader-libs  npm bundle of the libraries plugins require
```

More detail: [docs/architecture.md](docs/architecture.md).

## Roadmap

- [x] **0.1** — local EPUB library, paginated reader, listening with sentence and word highlight
- [x] **0.2** — sleep timer, voice / speed / pitch settings, search, bookmarks, categories, backups
- [x] **0.3** — Browse: OPDS catalogues and downloads; listening survives Android stopping the app
- [x] **0.4** — web novels: LNReader plugins, read and listened to like EPUBs; TachiyomiSY-style
  library filters, sorts and groups; Browse tabs with pins, global search and migration;
  incognito and downloaded-only modes; open / share EPUBs
- [x] **0.5** — Novels · Comics · Anime libraries; page reader; CBZ / CBR / PDF, audiobooks and
      videos from the phone; Mihon extensions for comics
- [x] **0.6** — TachiyomiSY-style comics: Updates tab, chapter downloads and queue, filters,
      global search, migration and Feed for Mihon sources; extension settings, separate library
      databases, `.tachibk` backups both ways and Paperback sources (0.6.1–0.6.2); TachiyomiSY's
      reader menu and settings, continuous long strip, library update notifications and errors,
      scanlator filter, chapter swipes (0.6.3–0.6.7)
- [ ] **0.7** — Aniyomi anime extensions (0.7.0), Komga / Kavita comics, trackers
- [ ] **0.8** — Stremio add-ons, Jellyfin, SkyStream and CloudStream plugins
- [ ] **0.9** — Windows companion: media keys, now-playing overlay, speech from the PC
- [ ] **1.0** — chapters from the table of contents, images in books, TXT, accessibility

See [docs/development-roadmap.md](docs/development-roadmap.md).

## License

Sylph's own code is under the [Apache License 2.0](LICENSE).

The APKs also carry [NextLib](https://github.com/anilbeesetti/nextlib) (GNU GPL 3.0), FFmpeg's
decoders for Media3: audio phones can't decode themselves (E-AC-3, AC-3, DTS, TrueHD) and
styled subtitles (ASS, through libass). So the APKs as a whole are distributed under the
[GNU GPL 3.0](https://www.gnu.org/licenses/gpl-3.0.html); their full source is this
repository.
