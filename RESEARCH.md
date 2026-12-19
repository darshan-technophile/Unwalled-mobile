# Unwalled Android v1 — Research Notes

Date: 2026-12-18. Method: shallow web/README research only (no clones kept, nothing built).
Scope: architecture and feature *ideas* from 7 open-source Android music apps.
**Clean-room rule: no code from any of these projects is copied here or should be copied
into Unwalled.** Six of seven are GPL-family (see licenses); only factual identifiers
(client names, library names, license names) are recorded. Unwalled code is original.

Unwalled ideals used as the yardstick throughout: no ads, no account required,
trending-first home, real-file downloads (user-visible files, not opaque cache),
5-band EQ, LRCLIB synced lyrics, on-device library.

---

## 1. Metrolist — MetrolistGroup/Metrolist

- **Stack:** Kotlin, Jetpack Compose (Material 3 Expressive), now Kotlin Multiplatform
  (Android 7+, iOS, desktop). Android playback on AndroidX Media3/ExoPlayer.
  Lineage: InnerTune family (the dominant YT Music client architecture).
- **License:** GPL-3.0. Its resolver library InnerTubeX is also GPL-3.0.
- **Resolver:** Own InnerTube client talking to `music.youtube.com` (WEB_REMIX-style
  context for browse/search/home/charts), with a separate *player* client for streams.
  Historically this family used the IOS player client because it returned direct
  (non-ciphered) stream URLs and worked logged-out; when YouTube restricts a client,
  they re-enable fallbacks (WEB_REMIX, ANDROID, TVHTML5, TVHTML5_SIMPLY_EMBEDDED_PLAYER).
  Newer InnerTubeX does player-cipher deobfuscation in Kotlin via a hosted QuickJS
  engine (QuackJS) — i.e. they now solve signature/`n` instead of only dodging it.
  Optional Google sign-in via WebView; cookie stored in app-private prefs (a review
  noted no app-level encryption — do not repeat that if we ever store cookies; we won't,
  no-account is an ideal).
- **Playback service:** Media3 foreground service + media session (notification, lock
  screen, Android Auto), queue/radio/autoplay, loudness normalization, SponsorBlock.
- **Download model:** Primarily Media3 cache/download-manager style offline storage —
  "downloaded" = pinned in app cache, playable offline in-app, not user-visible files.
  (InterTune, below, is the one that added real-file export on top of this lineage.)
- **Borrow as ideas:** trending/charts home from YT Music browse endpoints; radio/
  autoplay queue continuation; synced lyrics with translation/romanization;
  Listen Together; scrobbling (Last.fm/ListenBrainz); content filters; self-update
  outside Play Store; backup/restore of library.
- **Avoid:** GPL code (obviously); account-first features; cookie storage; feature
  sprawl (casting to everything, Shazam, Discord presence) for v1; cache-only
  "downloads" — conflicts with Unwalled's real-file ideal.

## 2. SimpMusic — maxrave-dev/SimpMusic

- **Stack:** Kotlin + Compose Multiplatform (Android, iOS, desktop from one codebase),
  Media3/ExoPlayer on Android, Room database. Beta-stage, very feature-dense.
- **License:** GPL-3.0. Ships two Android flavours: `full` and `foss` (no Play Services,
  no tracking, no keys) — a good distribution idea.
- **Resolver:** Own InnerTube implementation ("hidden API with tricks"). A fork's
  write-up describes the current approach: web client with a PO token first, then
  VISIONOS and TVHTML5_SIMPLY identities as fallbacks; PO token minted via BotGuard
  in a hidden WebView; signature cipher + `n` parameter solved on-device in QuickJS,
  never sent to a third-party server. That is the most "correct" modern pipeline:
  don't dodge the cipher, solve it locally; don't fake a token, mint a real one.
- **Playback service:** Media3 ExoPlayer in a foreground service, media session drives
  notification/lock screen/Android Auto; on-disk stream cache; crossfade, 10-band EQ
  with AutoEq profiles, delay/reverb, output-device picker.
- **Download model:** Caching + offline playback + "smart downloads" (auto-cache most
  played). Cache-centric, not real files.
- **Borrow as ideas:** PO-token-via-hidden-WebView + on-device QuickJS cipher solving
  as the resolver design target; client fallback chain order; LRCLIB among multiple
  lyrics providers with user-chosen priority and timing offset; word-by-word lyrics;
  charts home ("SimpMusic Chart" — trending-first precedent); foss/full flavour split;
  offline scrobble queue.
- **Avoid:** beta instability from feature sprawl; Spotify-canvas/lyrics tricks needing
  logins; AI lyrics translation with user API keys; smart-download auto-caching
  (surprising storage use, and again cache ≠ files).

## 3. Musify — gokadzev/Musify

- **Stack:** Flutter/Dart (Android + Linux/Windows beta, no iOS). Playback:
  `just_audio` engine + `audio_service` for background/MediaSession. Small APKs
  (~13 MB arm64).
- **License:** GPL-3.0.
- **Resolver:** Delegates to `youtube_explode_dart` (+ a YT Music metadata extension):
  reverse-engineered AJAX/InnerTube-style requests, no API key, no account. That
  library offers named client profiles (e.g. safari, androidVr, ios, androidMusic,
  androidSdkless) — some clients return streams needing no signature deciphering,
  others need a JS solver (it supports a Deno-based EJS solver on desktop-class
  runtimes). Lesson: in Dart-land the resolver is a library you depend on, so your
  playback reliability is hostage to that library's release cadence.
- **Playback service:** `audio_service` handler wrapping `just_audio` (which itself
  sits on ExoPlayer on Android) — background playback, lock-screen controls.
  Lock-screen skip can be slow (review note) — the Flutter bridge tax.
- **Download model:** Real offline downloads for in-app playback, plus local/downloaded
  song playback; import/export of user data. Closer to files than the Media3-cache
  apps, though still app-managed.
- **Borrow as ideas:** no-account search-with-suggestions UX; Spotify playlist import
  (metadata-only import, resolve audio locally); listening recaps; radio stations;
  built-in EQ with presets; data import/export so users never lose playlists;
  SponsorBlock; OLED theme; small-app discipline.
- **Avoid:** Flutter for Unwalled v1 if we want first-class Media3 session/Auto/EQ
  control (bridge layers leak); depending on a single third-party extractor library
  whose cipher/PO-token handling we don't control.

## 4. Spotube — team-spotube/spotube

- **Stack:** Flutter/Dart, cross-platform (mobile + desktop). Playback: `media_kit`
  (libmpv-based) + `audio_service` for background. State via Riverpod-style providers.
- **License:** BSD-4-Clause — the only non-copyleft license in this set. Still: we
  write original code; the license note matters only for dependency choices.
- **Resolver:** Two-layer model — *metadata* from Spotify's Web API, *audio* resolved
  by searching YouTube / Piped / JioSaavn and matching title+artist+duration.
  YouTube side via `youtube_explode_dart`; Piped via a `piped_client` (someone else's
  server does extraction — reliability/privacy tradeoff); JioSaavn via unofficial API
  client (relevant for Indian catalogue). Matching quality is the whole game:
  wrong-version/wrong-song matches are its classic failure.
- **Playback service:** `media_kit` player behind `audio_service`; local playback
  control, downloadable tracks.
- **Download model:** Freely downloadable tracks as real files, with metadata/tag
  writing (`metadata_god`) — downloads that are actual tagged audio files. This is
  the closest precedent to Unwalled's real-file ideal.
- **Borrow as ideas:** metadata/audio source separation; duration-aware match scoring
  if we ever match across sources; tagged real-file downloads; multi-source fallback
  (YouTube → Piped → JioSaavn) as a *concept*; LRC parsing for synced lyrics.
- **Avoid:** Spotify-account/API dependence (violates no-account ideal; Spotify API
  terms/rate limits, and their dev-mode restrictions keep tightening); Piped-instance
  dependence (public instances die/get blocked); mpv-based playback on Android when
  Media3 gives better session/Auto/power behaviour; match-based playback as the
  primary path when direct YT Music IDs are available.

## 5. BloomeeTunes (Bloomee) — HemantKArya/BloomeeTunes

- **Stack:** Flutter/Dart UI + Rust core via `flutter_rust_bridge`; BLoC state
  management; `just_audio` playback. Android/Windows/Linux.
- **License:** GPL-2.0.
- **Resolver:** Plugin-first: the app ships *no* hard-coded online source. Sources
  arrive as auto-updating `.bex` plugin packages executed in a Rust-backed sandboxed
  runtime (waclay + wasmi/WASM). Plugin types: contentResolver, chartProvider,
  lyricsProvider, searchSuggestionProvider, contentImporter. Country-aware plugin
  distribution, cross-plugin fallback/replacement when a track's source dies.
  Architecturally elegant: when YouTube changes something, a plugin update fixes it
  without an app release. Operationally heavy: plugin repos, signing/trust, sandbox.
- **Playback service:** `just_audio`-based with native media controls per platform;
  unified queue mixing local files and plugin streams; crossfade, global EQ
  (10-band), karaoke lyrics with manual offset.
- **Download model:** Bulk downloads (playlists/albums) via a download manager moved
  into Rust internals; downloaded library plays fully offline; local files are
  first-class in the same library/queue/search/playlists. Backup/restore as JSON/M3U.
- **Borrow as ideas:** unified local + streamed library/queue (one search, one queue);
  chartProvider as a first-class concept (trending-first home); lyrics offset control;
  auto-recovery when a stream source dies mid-playlist; JSON/M3U export (zero lock-in);
  offline-first caching of lyrics; playlist pinning/reordering.
- **Avoid:** building a plugin runtime/sandbox/repo system in v1 (huge scope, trust
  and security surface — fake-site/malware warnings already haunt this project);
  Flutter+Rust FFI complexity for a first Android version.

## 6. NewPipe — TeamNewPipe/NewPipe

- **Stack:** Native Android, Java/Kotlin (Compose migration in progress), no Google
  Play Services, no proprietary libraries. Player historically ExoPlayer-based;
  a Media3-based "NewPlayer" rewrite is in progress separately.
- **License:** GPL-3.0 (app and NewPipeExtractor both).
- **Resolver:** The reference implementation: NewPipeExtractor, a standalone Java
  library parsing/internal-API-ing YouTube (plus SoundCloud, PeerTube, Bandcamp,
  media.ccc.de). Clean signature/`n` deciphering, a `PoTokenProvider` interface
  (app supplies token generation), DASH manifest synthesis. Everyone else's 403
  post-mortems end with "NewPipe still works" — because extractor maintenance is
  its whole job. Note: depending on the extractor library itself would make
  Unwalled GPL-3.0; we study its *approach*, write our own.
- **Playback service:** Background audio player + popup (PiP) player, queue,
  local subscriptions/playlists/feed — all on-device, no account, privacy-first.
- **Download model:** Real files, user-chosen format/quality, saved to user-visible
  storage. The gold standard for the real-file ideal, with a proper download queue.
- **Borrow as ideas:** extractor-as-separate-module discipline (resolver isolated
  behind an interface, unit-testable, swappable when YouTube changes); PO token as
  a provider interface, not hard-coded; no-Play-Services/no-tracker stance;
  local-only subscriptions/library; download queue with format choice; fast
  hotfix-release cadence when extraction breaks; F-Droid + own-repo distribution.
- **Avoid:** GPL code/library dependence; video-first UX scope (popup player, feeds
  for 5 services) — Unwalled is music-first; their deliberately minimal feature set
  (no SponsorBlock upstream, no lyrics/EQ focus) — we want those.

## 7. InterTune — ItzSkyeYT/InterTune

- **Stack:** Kotlin + Jetpack Compose (Material 3 / Material You), Android 7+,
  ~17 MB APK. Fork of OuterTune, itself a fork of InnerTune. JDK 21, NDK/CMake in
  build (native components). F-Droid/Obtainium distribution, self-update.
- **License:** GPL-3.0-only.
- **Resolver:** InnerTune-lineage InnerTube client; maintains a public doc on why
  playback breaks in other apps (403s) and what they do about it — client rotation/
  fallback in the same family style as Metrolist (IOS restriction → WEB_REMIX /
  ANDROID / TVHTML5 / embedded-player fallbacks). Optional sign-in; everything
  works without an account.
- **Playback service:** Media3 service, Android Auto, casting (Chromecast/FCast/
  DLNA/AirPlay), Listen Together rooms, song recognition, on-device recommendations
  learned from skips/likes (no server profile).
- **Download model:** Best in set for our ideals: downloads for offline listening
  *kept in the app or in a folder*, exportable as MP3/M4A/FLAC/WAV with title,
  artist and cover art embedded, at a quality of their own, Wi-Fi-only option;
  removing a download never deletes the user's own files. Local files sit beside
  streamed tracks in one queue.
- **Borrow as ideas:** real-file download export with embedded tags/cover (directly
  maps to Unwalled ideal); on-device recommendation learning from skips/likes;
  word-by-word synced lyrics from multiple providers in user-chosen order
  (Better Lyrics, LRCLIB, KuGou, YT captions), each toggleable; romanization line;
  10-band EQ + AutoEq (we ship 5-band, same idea smaller); backup/restore + import
  from other apps (Metrolist backup, Spotify/Apple/Deezer/Tidal playlist import);
  play-history stats/recap computed on-device; straightforward privacy listing of every
  network call.
- **Avoid:** GPL code; casting-to-everything and Listen Together scope for v1;
  transcoding to FLAC/WAV (fake lossless — never upsample/pretend; ship the real
  codec); recommendation system complexity before basic trending works.

---

## Cross-cutting lessons

1. **Resolver is a maintenance treadmill, not a feature.** Every app breaks when
   YouTube rotates player cipher, `n` parameter, PO-token enforcement, or restricts
   a client (IOS restriction being the recent example). Survivors share: (a) a
   *chain* of player clients tried in order, (b) on-device JS solving (QuickJS) of
   signature/`n` rather than only dodging ciphered clients, (c) PO token minted
   properly (BotGuard in hidden WebView) behind a provider interface, (d) fast
   update channel outside Play Store. Budget for this from day one; isolate the
   resolver behind an interface (NewPipe's module discipline).
2. **Metadata client ≠ player client.** Browse/search/charts use a WEB_REMIX-style
   context on `music.youtube.com`; stream resolution uses whichever player client
   currently returns playable URLs. Keep them separate in code.
3. **Media3 foreground service is the Android answer.** All native apps converge on
   ExoPlayer + media session (notification, lock screen, Auto, audio focus).
   Flutter apps bridge to it (`just_audio`/`audio_service`) or replace it
   (`media_kit`/mpv) and pay in session quality or size. For a Kotlin v1 this is
   free — take it.
4. **Cache ≠ download.** The InnerTune lineage and SimpMusic call pinned cache
   "downloads"; users can't see, move, or keep those files. NewPipe, Spotube and
   InterTune prove real tagged files are feasible and loved. Unwalled: real files
   in a user-visible folder (MediaStore), tags + cover embedded, plus a stream
   cache purely as a performance layer (clearly labelled, size-capped).
5. **Lyrics: provider chain + offset + cache.** LRCLIB is in every serious app's
   chain; winners add user-ordered providers, synced (LRC/TTML) over plain,
   timing offset, and offline caching. Match on title/artist/duration — duration
   keying avoids wrong-cut drift.
6. **Local + streamed in one library/queue** (InterTune, Bloomee) is the direction
   of travel and matches an on-device-library ideal. Removing a download must
   never delete user files.
7. **No-account must be real.** Apps that need Spotify/Google login for core paths
   (Spotube metadata, optional-but-pushed sign-in elsewhere) inherit account risk
   and API-terms risk. Logged-out InnerTube + on-device library avoids both.
8. **Distribution:** none of these live on Play Store (policy). GitHub Releases +
   F-Droid/IzzyOnDroid + Obtainium + in-app update check is the proven path;
   signing-key continuity matters from the first release.

## Borrow list for Unwalled v1

Mapped to Unwalled ideals; all to be implemented as original code.

| Ideal | Borrow (idea source) | v1 shape |
|---|---|---|
| No ads / no account | Logged-out InnerTube, local-only library (NewPipe, InterTune, Musify); foss flavour discipline (SimpMusic) | No login UI at all in v1; no trackers, no Play Services dependency; every network call listed in About/privacy |
| Trending-first | Charts home (Metrolist/SimpMusic charts, Bloomee chartProvider) | Home = trending/charts browse (WEB_REMIX context) + search with suggestions; radio/autoplay queue continuation |
| Resolver that survives | Client fallback chain + QuickJS cipher/`n` solving + BotGuard PO token in hidden WebView (SimpMusic, Metrolist/InnerTubeX, NewPipe interface discipline) | Resolver module behind an interface; player-client chain (web+PO token → VISIONOS/TVHTML5_SIMPLY-style fallbacks, re-verified at build time); on-device JS solving; 403 → next client automatically |
| Playback | Media3 foreground service + session (Metrolist, SimpMusic, InterTune) | ExoPlayer service, notification/lock screen/Auto, audio focus, queue persisted across process death, loudness normalization |
| Real-file downloads | Tagged file export (InterTune, Spotube, NewPipe) | Download = real audio file in user-visible Music/Unwalled folder via MediaStore, title/artist/cover embedded, Wi-Fi-only option, download queue with pause/retry; stream cache separate, capped, labelled as cache |
| 5-band EQ | EQ + presets, AutoEq idea (SimpMusic, InterTune, Bloomee) | 5-band EQ with presets in the audio chain; per-output persistence if cheap; no fake "enhancement" claims |
| LRCLIB synced lyrics | Provider chain, offset, offline cache (all of them; InterTune ordering) | LRCLIB first, synced LRC preferred, duration-keyed matching, timing offset control, lyrics cached with downloads |
| On-device library | Unified local+streamed queue/library (InterTune, Bloomee); import/export (Musify, Bloomee, InterTune) | Room library: likes, playlists, history, downloads, local files in one queue; JSON/M3U export-import; on-device stats; skip/like signals stored locally for later recommendations |
| Resilience extras | Stream-death auto-recovery (Bloomee); SponsorBlock (Metrolist/SimpMusic/Musify); backup/restore (InterTune/Metrolist) | Re-resolve on 403 mid-queue; SponsorBlock skip as a toggle; one-tap library backup file |

Explicitly **not** in v1: plugin runtime (Bloomee), Spotify metadata dependence
(Spotube), casting/Listen Together/Shazam (Metrolist/InterTune), Flutter bridge
(Musify/Spotube/Bloomee), account sync, transcoding to lossless formats,
smart auto-downloads, AI features needing API keys.
