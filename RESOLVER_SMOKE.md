# Unwalled Android v1 — InnerTube resolver smoke test

- Started: 2026-12-18T15:48:28Z (2026-12-18 21:18:28 IST)
- Run from: this VM (datacenter IP — the hard case for YouTube bot checks)
- Probe: `tools/resolver_probe.py` (original code, Python stdlib/urllib only, no retries)
- Base: `https://www.youtube.com/youtubei/v1/`

## Results

### Search — WEB_REMIX

- Endpoint: `POST https://www.youtube.com/youtubei/v1/search` (query: `trending music hits`)
- HTTP status: `200`
- Response top-level keys: `contents, responseContext, trackingParams`
- Parsed items (first 5):
  - `E0Y8OEo_zOc` via `musicResponsiveListItemRenderer` — Pop Music 2025 - Top Pop Songs 2025 - Billboard Top 100 🎧🔥 Justin Bieber Billie Eilish Miley Cyrus
  - `oi5U2k6o4Z8` via `musicResponsiveListItemRenderer` — Trending Songs 2026 ❤️ Best Hindi Love Songs | Latest Romantic Songs Playlist | New Song Hindi
  - `RkBG_WBi-NA` via `musicResponsiveListItemRenderer` — Best Trending Music on Spotify 2026🔊|| Top Hits English Songs Playlist --🌿Acoustic Chill Vibes Music
  - `8lGpmDxT98o` via `musicResponsiveListItemRenderer` — Top Hits 2026 Best English Songs 2026 -Trending Music 2026 New Pop & Latest Pop Songs
  - `BmRX2g6-iQI` via `musicResponsiveListItemRenderer` — Radhimaa [From "Think Indie"] (feat. Sai Smriti)

### Search — WEB

- Endpoint: `POST https://www.youtube.com/youtubei/v1/search` (query: `trending music hits`)
- HTTP status: `200`
- Response top-level keys: `contents, estimatedResults, header, responseContext, targetId, topbar, trackingParams`
- Parsed items (first 5):
  - `fTKqtvXjkvo` via `videoRenderer` — Top Hits 2026 ~ Trending Songs 2026 ~ Top Songs 2026 Top Music 🎶🎧
  - `iziwJVUxcTs` via `videoRenderer` — 🌟Top Trending Music on Spotify 2026 || Viral Tiktok Songs Playlist -- Chill Vibes English Songs🔥
  - `hpuQC5YcgKU` via `videoRenderer` — Trending Hits 2026 🎤 Spotify Pop Mix – Viral Music 2026 & Best Songs Playlist
  - `E0Y8OEo_zOc` via `videoRenderer` — Pop Music 2025 - Top Pop Songs 2025 - Billboard Top 100 🎧🔥 Justin Bieber Billie Eilish Miley Cyrus
  - `I48Nraj6T2s` via `videoRenderer` — Music Mix 2026 | Party Club Dance 2026 | Best Remixes Of Popular Songs 2026 MEGAMIX (DJ Silviu M)

Player target: `E0Y8OEo_zOc` (first result from WEB_REMIX search).

### Player — VISIONOS (videoId `E0Y8OEo_zOc`)

- Endpoint: `POST https://www.youtube.com/youtubei/v1/player`
- HTTP status: `200`
- playabilityStatus.status: `LOGIN_REQUIRED`
- playabilityStatus.reason: `Sign in to confirm you’re not a bot`
- streamingData present: `False`
- adaptiveFormats count: `0`
- adaptive itags: `[]`
- itag 140: absent
- Ranged GET itag 140: skipped (no direct itag-140 URL)

### Player — ANDROID_VR (videoId `E0Y8OEo_zOc`)

- Endpoint: `POST https://www.youtube.com/youtubei/v1/player`
- HTTP status: `200`
- playabilityStatus.status: `LOGIN_REQUIRED`
- playabilityStatus.reason: `Sign in to confirm you’re not a bot`
- streamingData present: `False`
- adaptiveFormats count: `0`
- adaptive itags: `[]`
- itag 140: absent
- Ranged GET itag 140: skipped (no direct itag-140 URL)

## What this implies for a phone on residential/mobile IP

- Search worked from this datacenter IP but player resolve did not yield a direct itag-140 URL (VISIONOS=LOGIN_REQUIRED, ANDROID_VR=LOGIN_REQUIRED). That is the classic datacenter-IP bot-check pattern (e.g. LOGIN_REQUIRED / 'confirm you're not a bot'); it does NOT prove the same clients fail on a phone, where the request comes from a residential/mobile IP with a normal device profile. The decisive test is the same probe logic running on-device (or via ADB on a real phone) — do not abandon these clients based on this VM result alone.
- Caveat either way: one run, one video, one IP. YouTube can change client acceptance at any time, so v1 should keep both player clients, surface the playability status in errors, and never assume a signed URL stays valid.

- Finished: 2026-12-18T15:48:34Z (2026-12-18 21:18:34 IST)

## Addendum — InstaBox Android machine IP (2026-12-18 ~21:25 IST)

Same probe re-run from the InstaBox machine (`brave-hawk-0289`, datacenter IP),
plus extra player-client probes (`tools/resolver_probe2.py` and follow-ups):

- Search WEB_REMIX + WEB: HTTP 200, results parsed (first hit `fTKqtvXjkvo`).
  Trending/search work from datacenter IPs.
- Player VISIONOS / ANDROID_VR / WEB_REMIX / TVHTML5: HTTP 200,
  `LOGIN_REQUIRED` — "Sign in to confirm you're not a bot", no streamingData.
- Player ANDROID_MUSIC: HTTP 200, `LOGIN_REQUIRED` — "Please sign in".
- Player IOS / ANDROID / TVHTML5_SIMPLY_EMBEDDED_PLAYER: HTTP 400
  FAILED_PRECONDITION / 403 — removed from the app's client rotation.
- Adding `visitorData` from the search response did not change the result.
- On-device (emulator, same egress IP) the app shows the honest banner:
  "could not resolve stream for fTKqtvXjkvo — VISIONOS: LOGIN_REQUIRED: …".

Conclusion: the wall is IP reputation, not client identity. Streaming and
downloading need a residential/mobile connection (the phone case, same as
Shellbeats on DS's Pi). If a phone connection is also walled, the next step
is PO-token minting (BotGuard in a WebView, the SimpMusic approach) — not in
v1. Local/downloaded playback, trending, search, lyrics and EQ are unaffected.

## Spike addendum — PO token + visitorData (2026-12-18 ~21:43–22:00 IST)

Question: can BotGuard PO-token minting lift the datacenter-IP
`LOGIN_REQUIRED` wall so streaming works on the InstaBox emulator?
Answer: **no on that IP; visitorData is the ingredient that matters
on non-walled IPs.** Probe volume kept to a handful per variant.
Scripts (original glue; bgutils-js MIT used only as spike tooling,
not shipped): `/tmp/unwalled-spike/` on the dev VM.

### Untried clients + page scrape (dev VM IP, video `fTKqtvXjkvo`)

- WEB_EMBEDDED_PLAYER: `ERROR` "This video is unavailable".
- MWEB: `UNPLAYABLE` "The page needs to be reloaded."
- TVHTML5_SIMPLY: `UNPLAYABLE` "Sign in to confirm you're not a bot".
- WEB_CREATOR / IOS_MUSIC / ANDROID_CREATOR: `LOGIN_REQUIRED`
  "Please sign in".
- Embed / embed-nocookie / music-watch pages: HTTP 200, no
  streamingData in HTML. Watch page: playability `OK` with
  streamingData, but SABR-only — 28 adaptiveFormats with **no `url`
  and no `signatureCipher`**, only `serverAbrStreamingUrl`. Not a
  direct-stream path.

### PO token minting (bgutils-js 4.0.3, MIT; requestKey default)

Flow worked end-to-end in both environments: CreateChallenge →
interpreter JS → snapshot → GenerateIT (HTTP 200, integrity token,
TTL 43200s) → mint videoId-bound PO token (116 chars).

- Dev VM IP (Fastly egress, NYC), JSDOM minting:
  - VISIONOS + PO + visitorData: **OK**, 19 direct formats, itag 140
    ranged GET **206**, `Content-Range: bytes 0-1023/145351879`.
  - VISIONOS + PO, **no** visitorData: `LOGIN_REQUIRED` bot check.
  - VISIONOS + visitorData, **no PO**: **OK**, same direct formats,
    ranged GET 206. Repeated 4× on a second video (`E0Y8OEo_zOc`),
    itag 140 `Content-Range: bytes 0-1023/121290828` every time.
  - WEB / WEB_REMIX + PO: `UNPLAYABLE` "The page needs to be
    reloaded." ANDROID_VR + PO: `LOGIN_REQUIRED` bot check.
- InstaBox IP (velia.net, Strasbourg — the emulator's egress):
  - VISIONOS + visitorData + playbackContext, no PO:
    `LOGIN_REQUIRED` bot check.
  - JSDOM-minted PO + visitorData (VISIONOS): `LOGIN_REQUIRED`.
  - **Real Chromium 154** on the machine, minting inside a
    youtube.com embed page context: VISIONOS+PO, VISIONOS no-PO,
    WEB_REMIX+PO, ANDROID_VR+PO — all `LOGIN_REQUIRED`
    "Sign in to confirm you're not a bot".
  - music.youtube.com host (WEB_REMIX, VISIONOS) + visitorData:
    `LOGIN_REQUIRED`. ANDROID_SDKLESS: HTTP 400.
    ANDROID_TESTSUITE: `UNPLAYABLE`. No IPv6 egress.

### Conclusions

1. The wall is IP reputation. A PO token — even minted by a real
   browser on the same IP — does not lift a hard datacenter bot
   check. Shipping WebView BotGuard minting would add complexity
   with no proven benefit; **not integrated**.
2. `visitorData` (from search `responseContext`) + the existing
   `playbackContext` **is** required: without it VISIONOS fails even
   with a PO token; with it, direct URLs return with no PO token on
   a non-walled connection. The app now captures visitorData from
   every Innertube response, sends it in every client context, and
   primes it with one search call if playback starts before any
   search. (Earlier "visitorData didn't help" probe lacked
   playbackContext and/or ran on the walled IP.)
3. Emulator streaming/download still cannot be proven from the
   InstaBox IP — expected honest `LOGIN_REQUIRED` banner there.
   The decisive test remains DS's phone on a home/mobile
   connection. Nothing here changes local/downloaded playback.
