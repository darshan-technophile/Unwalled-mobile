# third-party dependencies

Unwalled Android is original code written for Darshan. It studies the
architecture of open-source Android music apps (see `RESEARCH.md`) and
borrows ideas only — no GPL/AGPL code is copied or linked. Every library
below is Apache-2.0 (JUnit is EPL-1.0, test-only).

| dependency | version | license | used for |
|---|---|---|---|
| AndroidX Core KTX | 1.15.0 | Apache-2.0 | Android platform helpers |
| AndroidX Activity Compose | 1.9.3 | Apache-2.0 | activity + Compose host |
| AndroidX Lifecycle | 2.8.7 | Apache-2.0 | lifecycle-aware state |
| Jetpack Compose (BOM) | 2024.12.01 | Apache-2.0 | UI |
| Compose Material 3 + icons | BOM-managed | Apache-2.0 | UI components/icons |
| AndroidX Media3 ExoPlayer | 1.5.1 | Apache-2.0 | audio playback engine |
| AndroidX Media3 Session | 1.5.1 | Apache-2.0 | MediaSessionService, notification/lock-screen controls |
| AndroidX Media3 DataSource | 1.5.1 | Apache-2.0 | lazy stream resolution |
| OkHttp | 4.12.0 | Apache-2.0 | HTTP (Innertube, LRCLIB, downloads) |
| Coil Compose | 2.7.0 | Apache-2.0 | artwork loading |
| Kotlinx Coroutines | 1.9.0 | Apache-2.0 | async work |
| Kotlinx Serialization JSON | 1.7.3 | Apache-2.0 | JSON parsing/persistence |
| JUnit | 4.13.2 | EPL-1.0 | unit tests only |

Services (not code dependencies):

- YouTube / YouTube Music Innertube endpoints — search and stream
  resolution happen on-device from the user's own connection. Unofficial
  client; use may violate YouTube's Terms of Service.
- LRCLIB (lrclib.net) — synced lyrics, free API, no key.
- SponsorBlock (sponsor.ajay.app) — community skip segments, optional.

Explicitly NOT used: NewPipeExtractor, youtubedl-android, yt-dlp, mpv,
or any code from Metrolist, SimpMusic, Musify, Spotube, BloomeeTunes,
NewPipe, or InterTune (all GPL/AGPL). Shellbeats (GPL-3.0) powers the
Linux app only and is not part of this Android app.
