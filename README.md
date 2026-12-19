# unwalled — android

**music without paywalls.**

Unwalled for Android: search anything on YouTube and play it in full,
with a real 5-band equalizer, lyrics that follow the song, and downloads
that land on your phone as actual files in `Music/Unwalled`. No
subscription, no ads, no account.

This is the Android companion to the Linux app. The Linux app is a GUI
around Shellbeats; Shellbeats can't run on Android, so this app is an
original native implementation (Kotlin + Jetpack Compose + Media3)
built around the same ideals. Architecture ideas were studied from
open-source Android music apps (see `RESEARCH.md`) — no code was copied
from them; every dependency is Apache-2.0 (see `THIRD_PARTY.md`).

## features

- **trending first** — home opens on trending tracks, same as desktop
- **search and stream** — search YouTube Music or paste a YouTube link
  (links open in the app too), play full tracks in the background with
  lock-screen / notification controls
- **queue** — play next, add to queue, shuffle, repeat, sleep timer,
  autoplay related songs when the queue ends
- **downloads are real files** — saved to `Music/Unwalled` as
  `Title [videoid].m4a`, visible to every other player, survive
  uninstall, play offline with the local file preferred
- **a real 5-band equalizer** — 60/230/910/3600/14000 Hz via the Android
  Equalizer effect on the playback session; the panel reports honestly
  if a device refuses the effect
- **synced lyrics** — from LRCLIB, tap a line to jump to it; no match is
  reported honestly, never faked
- **playlists, favorites, history** — stored on-device only, clean
  empty state on first run
- **sponsorblock** — optional skipping of sponsor/intro/outro segments
- **light and dark** — Ultraviolet: lavender by day, violet-black by
  night, bottom tab bar and compact player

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
Note: `gradle/wrapper/gradle-wrapper.jar` is not in this repo yet —
run `gradle wrapper` once (or open in Android Studio) to regenerate it
before using `./gradlew`.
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

## honest limitations

- Unofficial YouTube client: stream resolution can break when YouTube
  changes its clients, and use may violate YouTube's Terms of Service.
  Datacenter/VPN IPs get bot-checked (`LOGIN_REQUIRED`) far more often
  than home/mobile connections — probed 2026-12-18, even a
  BotGuard-minted PO token does not lift a hard datacenter bot check,
  so the app does not mint one; it does send the session
  `visitorData`, which stream resolution requires. See
  `RESOLVER_SMOKE.md`.
- No account, so no YouTube Music library sync, no Premium bitrates.
- Downloads are `.m4a` (or `.webm`/opus when that's all a track
  offers) — no MP3 transcoding without ffmpeg.
- Android Auto, casting, and scrobbling are not in v1.

## credit

Made by **Darshan** — Instagram [@darsh.ml](https://www.instagram.com/darsh.ml/),
GitHub [darshan-technophile](https://github.com/darshan-technophile).

## license

No license file yet for the Unwalled code, so default copyright
applies: all rights reserved by Darshan. Ask before reusing the code.
Third-party libraries keep their own licenses — see `THIRD_PARTY.md`.
