# Sylph — architecture

Sylph starts as a **novel reader with TTS** (Phases 0–4 of the roadmap) and is built so
that **manga (Mihon-style, Phase 5), anime (Aniyomi-style, Phase 6) and streaming add-ons
(Stremio / CloudStream-style, Phase 7)** can be added as new modules, without rewriting the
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
│   ├── model          [JVM]    MediaKind, Entry, Installment, InstallmentContent, ReadingPlaybackState
│   ├── designsystem   [Compose] SylphTheme + 11 AppThemes, SylphLogo, icons, BookCover
│   ├── database                Room: books, progress (chapter/block/char), history (book × chapter)
│   └── data                    LibraryRepository (import, open/cache, progress, history), ListeningSession
│
├── feature/
│   ├── library        [Compose] Library grid, History, Book details (chapter seek bar, go to chapter #)
│   ├── reader         [Compose] Paginated reader, sentence + word highlight, reader settings
│   └── browse         [Compose] Browse tab: OPDS catalogues, search, book page, downloads into the library
│
├── source/
│   ├── api            [JVM]    Source, CatalogueSource, Text/Page/StreamContentSource, Filter, SourceFactory, SourceRegistry
│   └── opds           [JVM]    OPDS 1.x parser + OkHttp client: feeds, OpenSearch, sign-in errors, downloads
│
├── reader/
│   └── epub                    Readium import/open, HtmlBlocks (XHTML → TextBlocks)
│
├── tts/
│   ├── api            [JVM]    TtsEngine (FileTtsEngine | RemoteTtsEngine), TtsVoice, Utterance
│   └── android                 AndroidTtsEngine: android.speech.tts → WAV chunks
│
└── playback                    PlaybackService (Media3 session), SpeechFeeder, SpeechChunker, ListenHub/Controller
```

Added as each phase needs them (create the module only when it gets real code):

```
core/preferences     DataStore (replaces AppearanceStore / ReaderSettingsStore)
reader/txt           Plain-text import → InstallmentContent.Text
source/extension     Repositories, install / update, API-version + signature checks, trust  (Phase 4)
source/js            QuickJS plugin host: LNReader plugins, later SkyStream plugins          (Phase 4)
reader/manga         Pager / webtoon reader for InstallmentContent.Pages                     (Phase 5)
source/mihon         Compatibility layer for Mihon / Aniyomi extension APKs                  (Phase 5–6)
player/video         Media3 video player for InstallmentContent.Streams, "open in" players  (Phase 6)
source/stremio       Stremio add-on protocol (HTTP JSON)                                     (Phase 7)
sync/protocol  [JVM] Versioned JSON messages shared with the Windows companion              (Phase 8)
tts/windows          RemoteTtsEngine over the companion socket                               (Phase 8)
```

### Dependency rules

- `api` modules (`:source:api`, `:tts:api`, `:core:model`) are **pure Kotlin/JVM** —
  no Android. Extensions compile against them only, and they can move to Kotlin
  Multiplatform later.
- Feature modules depend on `api` modules, never on each other or on implementations.
- Only `:app` (later: a DI graph) knows concrete implementations.
- `SOURCE_API_VERSION` gates extension loading; bump it on breaking contract changes.
- One deliberate exception: `:feature:browse` uses `:source:opds` directly. OPDS catalogues
  are navigated like folders, which the `Source` contracts don't model; when extensions
  arrive (Phase 4) Browse gains a sources section built on `:source:api`.

## Sources & extensions

A source declares what it is (`kinds`) and what it can do by implementing capability
interfaces. `NovelSource`, `MangaSource`, `VideoSource` are just convenience
combinations. Built-in providers and installed extensions both register through
`SourceFactory`, so they are indistinguishable to the rest of the app.

Extensions will be separately installed, versioned packages loaded behind an
API-version and signature check — not arbitrary code downloaded into the main process.
Respect each site's terms and copyright.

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
