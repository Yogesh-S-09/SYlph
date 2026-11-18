# Development roadmap

Estimates assume one developer, roughly full-time. See `architecture.md` for module boundaries.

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
- [ ] Windows SMTC media keys + overlay → moved to Phase 3 (needs the companion app)

## Phase 1 — local reader (1–2 weeks)
Hilt, Room (`core/database`), DataStore (`core/preferences`), library, EPUB + TXT, reader UI, bookmarks, progress.

## Phase 2 — Android TTS (1–2 weeks)
`tts/android`, `playback` (Media3), chunk pre-generation, sentence highlight, background playback, voice/speed/pitch.

## Phase 3 — Windows companion (1–2 weeks)
`sync/protocol`, QR pairing, authenticated WebSocket, media-key forwarding, metadata + artwork, state sync.

## Phase 4 — Windows TTS (1–2 weeks)
`tts/windows` RemoteTtsEngine, voice enumeration, paragraph sync, engine switch mid-chapter.

## Phase 5 — online sources (2–3 weeks)
`source/local`, `source/opds`, `source/web`, downloads (WorkManager), extension loader.

## Phase 6 — polish (1–2 weeks)
Reconnection, ColorOS background limits, playback restore, performance, packaging.

## Later — more media kinds
- Manga: `reader/manga` + `MangaSource` extensions
- Anime / video: `player/video` (Media3) + `VideoSource` extensions, subtitles
- Tracking services, backup/restore, cloud sync
