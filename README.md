# unwalled — android

**music without paywalls.**

Unwalled for Android — **v1.0, the first stable release.** Search any
music and play it in full, with a real 5-band equalizer, lyrics that
follow the song, and downloads that land on your phone as actual files
in `Music/Unwalled`. No subscription, no ads, no account. Premium
features, free.

This is the Android companion to the Linux app. The Linux app is a GUI
around Shellbeats; Shellbeats can't run on Android, so this app is an
original native implementation (Kotlin + Jetpack Compose + Media3)
built around the same ideals. Architecture ideas were studied from
open-source Android music apps (see `RESEARCH.md`) — no code was copied
from them; every dependency is Apache-2.0 (see `THIRD_PARTY.md`).

## download

Latest stable (v1.0), one tap: **[download unwalled.apk](https://github.com/darshan-technophile/Unwalled-mobile/releases/latest/download/unwalled.apk)**

1. Download `unwalled.apk` and open it.
2. Allow installs from your browser/files app when Android asks.
3. If Play Protect warns, tap **Install anyway** — the build is
   debug-signed (same key as the betas, so it upgrades right over
   them) and the source is right here to read.

Android 8.0+. All releases:
https://github.com/darshan-technophile/Unwalled-mobile/releases

## features

- **trending first** — home opens on trending tracks, same as desktop,
  with browse chips for style, language and artists up top
- **search and stream** — search any music (regular videos too), or
  narrow to songs / music videos; load-more paging everywhere, no
  handful-of-results nonsense. Paste a YouTube link
  (links open in the app too), play full tracks in the background with
  lock-screen / notification controls
- **search that remembers** — recent searches show up first when you
  tap the search bar (last 20, remove one or clear all), autocomplete
  suggestions underneath as you type, and switching tabs doesn't
  throw your query or results away
- **queue** — play next, add to queue, shuffle, repeat, sleep timer,
  autoplay related songs when the queue ends
- **downloads are real files** — saved to `Music/Unwalled` as
  `Title [videoid].m4a`, visible to every other player, survive
  uninstall, play offline with the local file preferred. Drop your
  own .mp3s (or any audio) into `Music/Unwalled` and they show up in
  downloads too — no renaming needed
- **a real 5-band equalizer** — 60/230/910/3600/14000 Hz via the Android
  Equalizer effect on the playback session; if a device refuses the
  effect, the panel says so instead of pretending
- **synced lyrics** — from LRCLIB, tap a line to jump to it; no match?
  hum along, you know the words. (never faked)
- **playlists, favorites, history** — stored on-device only, clean
  empty state on first run
- **folder import** — pick any folder of local files (mp3/m4a/mp4/
  webm/flac/…) and it becomes a playlist; plain mp4s with no
  metadata play fine, title from the filename
- **playlist import** — paste a public Spotify, Apple Music or YouTube
  playlist link, or upload a JSON/CSV file (Exportify CSV, Spotify
  data-export JSON, generic title+artist JSON/CSV, M3U, or plain
  `artist - title` lines). Tracks are matched on YouTube with progress
  shown; anything that doesn't match gets named in a ghost list instead
  of vanishing. Max 200 tracks per import
- **mini player mode** — the YouTube embed in-app, like the original
  web app: toggle in settings/player for video, and it kicks in
  automatically when the resolver gets 403/sign-in walled. Downloads
  + EQ gray out in this mode; queue/shuffle/repeat/lyrics keep working
- **picture-in-picture** — leave the app while the mini player is
  playing and it pops out into a floating window over other apps,
  instead of pausing like it got shy
- **sponsorblock** — optional skipping of sponsor/intro/outro segments
- **light and dark** — Ultraviolet: lavender by day, violet-black by
  night, bottom tab bar and compact player
- **accent colours** — pick yours in settings (7 presets); ultraviolet
  is the house colour, the rest are guests

## how it works

Audio is resolved **on your phone**, from your own connection — no
server in the middle. Search uses YouTube's Innertube API (WEB_REMIX
with a WEB fallback); stream URLs are resolved lazily per track,
trying several player clients in order, because YouTube's acceptance
of each client changes over time and by network. When resolution
fails, the app shows the real error (for example a bot-check
`LOGIN_REQUIRED`) instead of spinning forever. Downloaded files always
play, online or not.

Playback lives in a Media3 `MediaSessionService` foreground service,
so music survives the lock screen and other apps.

## build

Needs JDK 17 and the Android SDK (platform 35, build-tools 35).
A user-space toolchain can live in `.toolchain/` (gitignored):

```bash
source .toolchain/env.sh   # if using the bundled toolchain layout
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
(package `app.unwalled`, minSdk 26).

Test on a device/emulator over ADB:

```bash
./test-adb.sh
```

## credit

Made by **Darshan** — Instagram [@darsh.ml](https://www.instagram.com/darsh.ml/),
GitHub [darshan-technophile](https://github.com/darshan-technophile).

## license

Unwalled is free software: you can redistribute it and/or modify it
under the terms of the GNU General Public License v3.0 — see
[`LICENSE`](LICENSE). Copyright (C) 2026 Darshan Saravanan.
Third-party libraries keep their own licenses — see `THIRD_PARTY.md`.
