# Sylph — architecture

Sylph starts as a **novel reader with TTS** (Phases 0–4 of the roadmap) and is built so
that **manga (Mihon-style, Phase 5), anime (Aniyomi-style, Phase 6) and streaming add-ons
(Stremio / CloudStream-style, Phase 8)** can be added as new modules, without rewriting the
library, sources, downloads or settings.

## The rule that makes that possible

Everything outside a reader/player is keyed on `MediaKind`, not on "novel".

| Concept | Generic type (`:core:model`) | Novel | Manga | Anime / video |
|---|---|---|---|---|
| A title | `Entry` | novel | series | show / movie |
| A part of it | `Installment` | chapter | chapter | episode |
| Its payload | `InstallmentContent` | `Text(blocks)` | `Pages(images)` | `Streams(urls, subs)` |
| Where it comes from | `Source` + capability | `TextContentSource` | `PageContentSource` | `StreamContentSource` |
| Who renders it | feature module | `:reader:text` / `:reader:epub` | `:reader:manga` | `:player:video` |

The library, history, downloads, updates, backup and Browse screens only see
`Entry` / `Installment` / `Source`. Adding manga = add `MediaKind.MANGA` sources +
`:reader:manga`. Nothing else changes.

## Modules

```
SYlph/
├── build-logic/convention      Gradle convention plugins (sylph.android.library, sylph.android.compose, sylph.jvm.library)
├── app                         Shell: splash, Navigation 3 (Home tabs → Details → Reader), mini player, manual DI
│
├── core/
│   ├── model          [JVM]    MediaKind, Entry, Installment, InstallmentContent, Book, ReadingPlaybackState
│   ├── designsystem   [Compose] SylphTheme + 11 AppThemes, SylphLogo, icons, BookCover
│   ├── database                Room: books, progress (chapter/block/char), history (book × chapter); one database
│   │                           per library: sylph.db (Novels), sylph-comics.db, sylph-anime.db
│   ├── backup         [JVM]    .tachibk format (Mihon / TachiyomiSY / Aniyomi / Anikku protobuf, gzip)
│   └── data                    LibraryRepository (routes each book to its library's database), WebLibrary,
│                               ComicBackups (.tachibk ↔ Comics), ListeningSession
│
├── feature/
│   ├── library        [Compose] Library grid, History, Book details (chapter seek bar, go to chapter #)
│   ├── reader         [Compose] Paginated reader, sentence + word highlight, reader settings
│   ├── browse         [Compose] Browse tab: OPDS catalogues, web novel and comic sources, Extensions, Migrate
│   ├── manga          [Compose] Page reader for InstallmentContent.Pages (comics, PDFs)
│   └── player         [Compose] Video player and audiobook player for InstallmentContent.Streams
│
├── source/
│   ├── api            [JVM]    Source, CatalogueSource, Text/Page/StreamContentSource, Filter, SourceFactory, SourceRegistry
│   ├── opds           [JVM]    OPDS 1.x parser + OkHttp client: feeds, OpenSearch, Basic / Digest sign-in, downloads
│   ├── lnreader       [JVM]    LNReader plugin host: repositories, install / update, QuickJS runtime, plugin settings
│   ├── paperback      [JVM]    Paperback 0.8 sources: App API shim over the lnreader QuickJS runtime, versioning.json
│   └── tachiyomi               Mihon's source API (eu.kanade.tachiyomi.*), extension repositories, private install, APK
│                               loading; Paperback sources wrapped as Mihon CatalogueSources
│
├── reader/
│   ├── epub                    Readium import/open, HtmlBlocks (XHTML → TextBlocks)
│   └── local                   CBZ / CBR / PDF / audiobook / video files → PageBook / StreamBook
│
├── tts/
│   ├── api            [JVM]    TtsEngine (FileTtsEngine | RemoteTtsEngine), TtsVoice, Utterance
│   └── android                 AndroidTtsEngine: android.speech.tts → WAV chunks
│
├── playback                    PlaybackService (Media3 session), SpeechFeeder, SpeechChunker, ListenHub/Controller
│
└── tools/lnreader-libs         npm bundle of the libraries plugins require (cheerio, dayjs …) → libs.js + NOTICE.txt
```

Added as each phase needs them (create the module only when it gets real code):

```
core/preferences     DataStore (replaces AppearanceStore / ReaderSettingsStore)
reader/txt           Plain-text import → InstallmentContent.Text
Aniyomi anime extensions   eu.kanade.tachiyomi.animesource API beside the manga one in source/tachiyomi  (Phase 7)
source/stremio       Stremio add-on protocol (HTTP JSON)                                     (Phase 8)
sync/protocol  [JVM] Versioned JSON messages shared with the Windows companion              (Phase 9)
tts/windows          RemoteTtsEngine over the companion socket                               (Phase 9)
```

### Dependency rules

- `api` modules (`:source:api`, `:tts:api`, `:core:model`) are **pure Kotlin/JVM** —
  no Android. Extensions compile against them only, and they can move to Kotlin
  Multiplatform later.
- Feature modules depend on `api` modules, never on each other or on implementations.
- Only `:app` (later: a DI graph) knows concrete implementations.
- `SOURCE_API_VERSION` gates extension loading; bump it on breaking contract changes.
- Two deliberate exceptions: `:feature:browse` uses `:source:opds` and `:source:lnreader`
  directly. OPDS catalogues are navigated like folders, and LNReader plugins come with their
  own API (popular, search, filters, novel, chapter) that maps one to one onto the Browse
  screens; the `Source` contracts model neither yet.
- `:core:data` sees web novels only through its `OnlineNovels` interface; `:feature:browse`
  implements it with the plugin host and `:app` wires the two together.

## Sources & extensions

A source declares what it is (`kinds`) and what it can do by implementing capability
interfaces. `NovelSource`, `MangaSource`, `VideoSource` are just convenience
combinations. Built-in providers and installed extensions both register through
`SourceFactory`, so they are indistinguishable to the rest of the app.

Extensions will be separately installed, versioned packages loaded behind an
API-version and signature check — not arbitrary code downloaded into the main process.
Respect each site's terms and copyright.

### Web novels: LNReader plugins (0.4)

- **Repositories and plugins.** The user adds repositories by the address of their
  `plugins.min.json`; Sylph ships none. Installing downloads the plugin, loads it once to
  check it is the plugin it claims to be, and keeps it in `files/lnreader/plugins/<id>/`
  (`plugin.js`, `meta.json`, `storage.json`). An update is offered when a repository lists
  a newer version.
- **Runtime.** Each loaded plugin gets its own QuickJS context (the last three stay loaded)
  with a memory and stack limit, and calls run one at a time. `runtime.js` gives plugins
  what LNReader's app does through `require()`: `@libs/fetch`, `@libs/storage`,
  `@libs/pluginError`, `@libs/filterInputs`, `@libs/novelStatus`, `@libs/aes`, `cheerio`,
  `htmlparser2`, `dayjs` and more, built from `tools/lnreader-libs` into `libs.js`.
- **Network.** Plugin requests go through the app's OkHttp client with the WebView's cookie
  jar and the browser's user agent, so passing a site's bot check in Sylph's web page works
  for the plugin too. A site that refuses (a bot check, HTTP 401 / 403 / 429 / 503) is
  reported in words instead of an empty list.
- **Settings.** A plugin's `pluginSettings` (switches, text, choices) are edited in the
  source's menu and stored as LNReader stores them; the plugin is reloaded after a change.
- **Library.** A web novel's key is `web:<pluginId>:<path>`. `WebLibrary` keeps its details,
  chapter list and cover in `files/web/<sha1(key)>/` and fetched chapters in
  `files/web-chapters/` (left out of backups and cloud backup: they can be fetched again).
  A refresh keeps the known chapters in place and appends new ones. Reading or listening
  loads the next two chapters ahead; downloads pause between chapters to go easy on sites.

## TTS

Media3 owns playback, the media session, the queue and the position. Engines only
produce speech:

- `FileTtsEngine` (Android TTS) synthesises an `Utterance` (≈ one paragraph, long ones cut
  at sentences by `SpeechChunker`) to a WAV file; `SpeechFeeder` in `PlaybackService` stays
  3 chunks ahead of the one playing, so there are no gaps and no wasted synthesis.
- The UI submits a `ListenRequest` to the `ListenHub` and drives transport through a
  Media3 `MediaController` (`ListenController`), so the app, notification, lock screen and
  headset buttons all act on one session. The Application implements `PlaybackHost`
  until Hilt arrives.
- `RemoteTtsEngine` (Windows companion) speaks on the laptop and streams
  `RemoteSpeechEvent`s back.

`ReadingPlaybackState` (entry, installment, `blockIndex`, `sentenceIndex`, status,
engine) is the single source of truth for the reader highlight, the notification and
the companion. Positions use `TextBlock.index`, never page numbers (page numbers change
with font size / orientation).

## Library, progress and history

- A book is keyed by its stored file path (`Entry.key`). `progress` holds one resume point
  per book — chapter, `TextBlock.index` and character offset — so it survives font,
  size and orientation changes. `history` has one row per (book, chapter), refreshed on
  every visit and tagged READ or LISTEN.
- `chapter_progress` (DB v2, auto-migrated from v1) keeps one row per (book, chapter): the
  position to resume that chapter, the furthest point reached and a read flag (last page
  reached, or the chapter finished by voice). Opening a chapter resumes inside it unless
  it is finished.
- The reader saves progress when a page is shown (debounced); `ListeningSession` saves it
  as speech moves from chunk to chunk and continues into the next chapter when one ends.
- `LibraryRepository` caches the last 3 opened books and 8 parsed chapters, shared by the
  details page, reader and listening session.

## Reader

- `paginate()` measures each block with a `TextMeasurer` off the main thread using the
  exact `ReaderTypography` the page draws with, and cuts paragraphs at line boundaries.
  Positions are (block, char), so re-paginating (font size, theme, listening bar) keeps
  the place.
- Word timing comes from `onRangeStart` during `synthesizeToFile`: the frame offset of each
  word in the WAV. Google Speech Services reports `(frame, start, end)` instead of the
  documented `(start, end, frame)`; `decodeRanges` detects the order. Engines without
  ranges fall back to timings estimated from word length (`estimateTimings`).
- Pagination is asynchronous, so each result is tagged with its chapter and layout and only
  used when it matches what is on screen (using a stale result crashed chapter changes).
- Reader settings follow Mihon's reader sheet: Text / Display / Navigation tabs. Tap-zone
  layouts (`TapZones`: L shaped, Kindle-ish, Edge, Right and left, Disabled) with
  horizontal / vertical inversion and a coloured zone map, volume keys, fullscreen with
  the reader's own clock (top-left) and battery (top-right), page number, keep screen on.
- `SpeechChunk` is an exact slice of its block, so word ranges map straight onto the page.
  Highlight rectangles use `getHorizontalPosition` (justification-aware).

## Listening shortcuts

`ListenShortcutActivity` is the target of the static "Continue listening" launcher shortcut
and of per-book pinned shortcuts (`ListenShortcuts.pin`). It shows a small floating
"starting" card until speech is actually playing: a media service may only enter the
foreground while the app is visible, and without a visible window the app is frozen before
the first sentence is synthesised. If that book is already playing, it toggles pause.

## Theming & brand

- `AppTheme` enum: Sylph (brand), Dynamic (Material You, Android 12+), Tempest, Aurora,
  Ember, Sakura, Verdant, Midnight, Sepia, Nord, Catppuccin.
- Each theme is 4 colours per light/dark (`ThemePalette`); `deriveColorScheme` expands
  them to a full Material 3 scheme. `ColorSchemeContrastTest` fails the build if any theme
  drops below WCAG contrast minimums — add a theme, run the test.
- `ThemeMode` (System / Light / Dark) and a pure-black AMOLED toggle apply on top of any theme.
- Logo: a crimson Y with a sylph (wind-spirit serpent) weaving through it. The source of
  truth is `docs/brand/generate_logo.py` (serpent design: tapered body, head, horns,
  mane, whiskers, weave overlay) plus the Y / curl paths in `SylphLogoPaths.kt`.
  `python docs/brand/generate_logo.py` writes the SVGs (`sylph-logo.svg`,
  `sylph-icon-square.svg`), `SylphSerpentGeometry.kt` (used by the animated Compose
  logo), the splash / monochrome / badge drawables and the adaptive launcher icon.
  Render `app/src/main/ic_launcher-playstore.png` from `sylph-icon-square.svg`. Never
  hand-edit generated files.
- Splash: the system splash (light/dark navy) hands over to `SylphSplash`, which draws
  the serpent head-to-tail in the **user's chosen theme**, then fades into the app.
  Tap to skip; only on cold start.

## Build

- AGP 9.5 with built-in Kotlin 2.4.21 (Readium 3.4 needs 2.4+), core library desugaring, Gradle 9.6, compile/target SDK 37, min SDK 26, Java 17.
- Shared Android/JVM config lives in `build-logic/convention`. New module:

  ```kotlin
  plugins { alias(libs.plugins.sylph.jvm.library) }      // contracts / models
  plugins { alias(libs.plugins.sylph.android.library) }  // Android, no UI
  plugins { alias(libs.plugins.sylph.android.compose) }  // Android + Compose UI
  ```
  then `include(":group:name")` in `settings.gradle.kts`. Namespace is derived from the path.
