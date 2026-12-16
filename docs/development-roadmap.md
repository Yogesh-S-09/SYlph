# Development roadmap

Estimates assume one developer, roughly full-time. See `architecture.md` for module boundaries.

Order of work: **Browse (0.3) → web novels (0.4) → manga (0.5) → anime (0.6) → streaming
add-ons (0.7) → Windows companion (0.8) → 1.0.** Web novels come before manga because they
feed Sylph's core (reading aloud) and build the extension machinery — repositories,
install / update, trust prompts — that manga and anime extensions then reuse.

Sylph ships **no extensions and no repositories**. You add the repositories you choose,
as in Mihon. Respect each site's terms and copyright.

## Done — project foundation
- [x] Multi-module Gradle build with convention plugins (`build-logic/`)
- [x] Media-agnostic model (`Entry`, `Installment`, `InstallmentContent`, `MediaKind`)
- [x] Source contracts with per-media capabilities (novel / manga / video) + extension entry point
- [x] TTS engine contracts (file-based Android engine, remote Windows engine)
- [x] Brand: vector logo (SVG + Compose + VectorDrawable), themed monochrome launcher icon
- [x] Splash: system splash → animated, theme-aware in-app splash
- [x] 11 app themes + System/Light/Dark + AMOLED, Mihon-style picker, contrast test

## Done — Phase 0: technical proof of concept
- [x] Readium 3.4.0 on AGP 9.5 — needs Kotlin 2.4 (project moved to 2.4.21) and core library desugaring
- [x] Import an EPUB (`:reader:epub`), map its reading order to `Installment`s, HTML → `InstallmentContent.Text`
- [x] Android TTS synthesises chunks to WAV (`:tts:android`, `AndroidTtsEngine`)
- [x] Media3 `MediaSessionService` plays the chunks, 3 ahead of playback (`:playback`); media notification,
      lock screen and headset keys work; cover art sent as bytes
- [x] Listen tab: open EPUB → chapters → play / pause / skip / stop, reopens the last book

## Done — Phase 1: local library and reader (0.1, 0.1.1)
- [x] Room library (`core/database`, `core/data`): import several EPUBs at once, remove books
- [x] Resume: chapter + paragraph + character, saved by reading and by listening
- [x] History tab: chapters read / listened, grouped by day, remove or clear
- [x] Book details: chapter seek bar, "go to chapter #", continue / listen, read markers
- [x] Paginated e-reader: tap zones + swipe, immersive, header / footer, contents, chapter seek,
      Paper / Sepia / Night / App themes, size, spacing, serif, justify
- [x] Listening highlight: spoken sentence + animated word marker; pages follow the voice;
      auto-continue to the next chapter; mini player on the home screen
- [x] Listening shortcuts (launcher and per book), per-chapter progress

## Done — Phase 2: listening and library (0.2)
- [x] Engine, language, voice, speed and pitch; pronunciation dictionary
- [x] Sleep timer with warning sound, fade-out, ±5 min in the notification, restart events;
      night timer; shake to resume
- [x] Pause for calls, audio focus, playback restored after the process is killed
- [x] Search in the book, text selection, bookmarks with notes
- [x] Categories, display options, chapter filters, statistics, cover viewer
- [x] Storage folder, automatic backups, backup and restore by hand; About and update check

## Done — Phase 3: Browse, OPDS catalogues (0.3)
- [x] `source/opds`: OPDS 1.x parser — navigation and acquisition feeds, covers and
      thumbnails (inline `data:` images too), paging, OpenSearch; readable errors for web
      pages, sign-in and network failures
- [x] Browse tab: catalogue list with Project Gutenberg preset; add your own server
      (Calibre, Calibre-Web, Kavita, Komga) with Basic sign-in kept out of backups
- [x] Search, endless lists, book page with editions (smallest EPUB first), download
      straight into the library, "In your library" / Open
- [x] Background listening: headset, Bluetooth and car play buttons restart listening after
      Android has killed the app (media button receiver + playback resumption)
- [x] One-time prompt to turn off battery optimisation; ColorOS / realme / OnePlus hint for
      "Allow background activity"; status in Text-to-speech › Behaviour
- [x] Permanent release key: the preview certificate moved into a password-protected
      keystore, so 0.3 installs over 0.1–0.2 (`scripts/setup-release-signing.ps1`)
- [x] Digest sign-in (Calibre's default) — in 0.4
- [ ] OPDS 2 (JSON) — Project Gutenberg plans to retire its OPDS 1 feeds
- [ ] Facets (sort / filter), downloads that survive the app being closed (WorkManager)

## Done — Phase 4: Web novels (0.4)
Online novels, read and listened to like EPUBs.
- [x] `source/lnreader`: repositories added by URL (`plugins.min.json`), install / update /
      remove, a trust warning when adding a repository; a plugin must load as the plugin it
      claims to be. LNReader plugins aren't signed, so there is no signature check.
- [x] JavaScript plugin host (QuickJS through quickjs-kt) with fetch, cheerio, htmlparser2,
      dayjs, storage and AES bridges, memory and stack limits
- [x] LNReader-compatible plugins: popular, latest, search, filters, novel details, paged
      chapter lists, chapter text → `InstallmentContent.Text`; the plugins' own settings
      (such as *Hide locked chapters*)
- [x] Library entries from sources: check one novel or the whole library for new chapters;
      new chapters count as unread
- [x] Download chapters for offline reading and listening; a built-in web page for sites
      that check for bots, sharing its cookies and user agent with the sources; sites that
      refuse are reported in words with *Open the site*
- [x] Listening streams across online chapters (the next two load ahead) and stops with a
      message when a chapter can't be fetched
- [x] Also in 0.4: open and share EPUBs into Sylph, customisable notification buttons with
      a sleep-timer progress bar, and fixes from an audit (restore confirmation, removed
      books stop playing, cleaner failed imports, edits kept on re-import, and more)
- [x] Also in 0.4, after Mihon / TachiyomiSY: library Filter · Sort · Display · Group sheet
      (tri-state filters, nine sort orders, four display modes with items per row and
      badges, tabs by category / source / status / author) and library search; Browse tabs
      Sources · Extensions · Migrate with pinned and last-used sources, *Latest* buttons,
      global search, and migration between sources (chapters matched by number, then title);
      *Incognito mode* and *Downloaded only* in More
- [ ] Later: an Updates list and automatic update checks (WorkManager), sign-in for sources
      that need an account, global search over OPDS catalogues

## Done — Phase 5: Comics, and local audio and video (0.5)
In the spirit of Mihon / TachiyomiSY.
- [x] **Library switcher:** press *Library* again to choose **Novels · Comics · Anime**;
      Library, History, Browse and Migrate follow; books can be moved between libraries
- [x] `feature/manga`: paged (right-to-left, left-to-right, vertical) and long strip, pinch and
      double-tap zoom, tap zones, preloading, reading mode per book and default per kind
- [x] Local files (`reader/local`): CBZ / ZIP and CBR (repacked as CBZ), PDF (PdfRenderer),
      audiobooks (M4B / M4A chapters from Nero `chpl` or the QuickTime chapter track, MP3) and
      videos (MKV, MP4, WebM, AVI, MOV, TS); large files are linked, not copied
- [x] `feature/player`: Media3 video player (tracks, subtitles, speed, swipes, PiP, resume,
      next episode, *open in* another player) and an audiobook service with its notification
- [x] Mihon extensions (`source/tachiyomi`): Mihon's own source API and network helpers
      (Apache-2.0) so extension library 1.4–1.7 APKs run unchanged; private install with the
      repository's signing key checked; repositories in both index formats (`index.json`,
      `index.min.json`); browse, search, series pages, library, page reader

## Done — TachiyomiSY-style comics (0.6)
Compared side by side with TachiyomiSY 1.13 on an OPPO CPH2495.
- [x] **Updates** tab: chapters each check finds (Room 7 `updates` table), by day, unread dots,
      download buttons, selection; a badge for unread updates since the tab was last opened
- [x] Comic chapter **downloads** (pages under `web-chapters/<book>/<chapter>/`, `.done` when
      complete), read offline and in Downloaded only; More › **Download queue** (two books at a
      time) and a foreground service so ColorOS-style background limits don't stop it
- [x] Source **filters** (Mihon's Filter types), **global search** across comic sources,
      **migration** between comic sources, TachiyomiSY's **Feed** tab
- [x] Series page: In library / WebView actions, genre chips, status · source, chapter dates
      and page progress, per-chapter downloads, Resume button
- [x] Page reader: page slider (right to left in manga mode), auto long strip for manhwa,
      manhua and webtoons (by genre or very tall pages); per-series reading mode
- [x] Library count pills and joined badges; More laid out like TachiyomiSY with Settings and
      Help; a Tachiyomi theme
- [x] Extensions' `memo` (series and chapter data current extensions keep) stored and given back
- [x] Mihon extension settings screens (`ConfigurableSource`), logos, language filter,
      repository manager, read without adding (0.6.1)
- [x] One database per library (`sylph.db`, `sylph-comics.db`, `sylph-anime.db`) with their own
      categories and history; backups by library (0.6.2)
- [x] `.tachibk` backups both ways: Comics exported for Mihon / TachiyomiSY / Aniyomi, and their
      backups (and Anikku's) merged into Comics (0.6.2)
- [x] Paperback 0.8 sources (`versioning.json` repositories) in QuickJS, as Mihon sources (0.6.2)
- [ ] Paperback settings forms (DUI) and 0.9 sources (still alpha upstream)
- [ ] Comics from your own server: Komga, Kavita, Suwayomi (OPDS + page streaming, OPDS-PSE)
- [ ] SY-style extras: merged entries, saved searches, recommendations

## Phase 7 — Anime sources (0.7, 4–6 weeks)
Local videos and the player arrived in 0.5.
In the spirit of Aniyomi forks such as Anikku and Animetail.
- [ ] Player on Media3 ExoPlayer: HLS (m3u8), DASH and progressive streams, request
      headers, quality / audio / subtitle tracks (SRT, VTT, embedded), speed, gestures for
      seek / brightness / volume, picture-in-picture, resume position
- [ ] **Open in another player:** VLC, Just Player, MX Player, mpv or any app that plays
      m3u8 — with title, start position, subtitles and headers where the player accepts
      them; the returned position marks the episode watched
- [ ] Anime extensions built for Aniyomi and its forks (`tachiyomi.animeextension`) through
      the same compatibility layer as manga; video hosters and quality choice
- [ ] Episode downloads (Media3 downloads for HLS), seen markers, next-episode autoplay
- [ ] AniSkip: skip openings and endings

## Phase 8 — Streaming add-ons (0.8, 3–5 weeks)
- [ ] **Stremio add-ons** (HTTP JSON protocol — no code runs on the phone): install by
      manifest URL; catalogues, details, streams and subtitles; plays streams that are web
      addresses (HTTP / HLS). Torrent streams are not planned.
- [ ] **Jellyfin** (and Emby) servers for your own films, series and books
- [ ] **SkyStream** plugins (JavaScript) on the Phase 4 plugin host
- [ ] **CloudStream** plugins (`.cs3`, Kotlin / dex): needs a licence decision first —
      CloudStream and its plugin API are GPL-3.0 while Sylph is Apache-2.0, so a
      compatibility layer would be written from scratch against the published API or
      shipped as a separate GPL add-on
- [ ] Tracking: AniList, MyAnimeList, Kitsu, MangaUpdates (sync progress for manga, anime
      and web novels)

## Phase 9 — Windows companion (0.9, 2–4 weeks)
- [ ] `sync/protocol`, QR pairing, authenticated WebSocket
- [ ] Media keys on the PC, now-playing overlay, metadata and artwork, state sync
- [ ] `tts/windows` RemoteTtsEngine: Windows voices, paragraph sync, engine switch mid-chapter

## 1.0 — polish (2–3 weeks)
- [ ] Chapters from the book's table of contents, not its files (Project Gutenberg books
      pack several chapters per file)
- [ ] Images inside books, TXT import
- [ ] Reconnection and background limits on more phone brands; performance pass
- [ ] Accessibility (TalkBack) and translations
- [ ] Opt-in crash reports, release automation (signed builds from CI)
- [ ] Store listing: Google Play refuses uploads signed with a debug certificate
      ("CN=Android Debug"), which the permanent key keeps. Before a Play release, check
      whether Play App Signing accepts it as the app signing key behind a new upload key;
      if not, Play needs a new key. GitHub releases are unaffected.
