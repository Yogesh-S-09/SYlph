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

## Phase 0 — technical proof of concept (2–3 days)
- [ ] Evaluate Readium 3.x against AGP 9.5 / Kotlin 2.2 (pick version; add to catalog)
- [ ] Import one EPUB, extract chapters → `InstallmentContent.Text`
- [ ] Android TTS: synthesise a paragraph to a WAV chunk
- [ ] Play chunks via Media3 with a MediaSession + notification
- [ ] Windows: SMTC media-key event + title/artwork in the Windows 11 overlay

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
