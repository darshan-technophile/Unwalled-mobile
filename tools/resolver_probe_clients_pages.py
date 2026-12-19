#!/usr/bin/env python3
"""Spike probe 5: untried player clients + embed/watch page scrape.
Original code, stdlib only, one request per variant, no retries."""
import json, re, urllib.request, urllib.error

VIDEO = "fTKqtvXjkvo"
KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
BASE = f"https://www.youtube.com/youtubei/v1/player?key={KEY}&prettyPrint=false"
CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

CLIENTS = [
    ("WEB_EMBEDDED_PLAYER", "1.20241202.01.00", "56", CHROME, {}, True),
    ("MWEB", "2.20241202.01.00", "2",
     "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1",
     {}, False),
    ("TVHTML5_SIMPLY", "1.0", "74",
     "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.5) AppleWebkit/537.36 Chrome/120.0.6099.5 TV Safari/537.36",
     {}, False),
    ("WEB_CREATOR", "1.20241202.01.00", "62", CHROME, {}, False),
    ("IOS_MUSIC", "7.27.52", "26",
     "com.google.ios.youtubemusic/7.27.52 (iPhone16,2; U; CPU iOS 18_1 like Mac OS X)",
     {"deviceMake": "Apple", "deviceModel": "iPhone16,2", "osName": "iOS",
      "osVersion": "18.1.0.22B83"}, False),
    ("ANDROID_CREATOR", "24.47.100", "14",
     "com.google.android.apps.youtube.creator/24.47.100 (Linux; U; Android 14; en_US; Pixel 8) gzip",
     {"deviceMake": "Google", "deviceModel": "Pixel 8", "osName": "Android",
      "osVersion": "14", "androidSdkVersion": 34}, False),
]

for name, version, cid, ua, extra, embed in CLIENTS:
    client = {"clientName": name, "clientVersion": version, "hl": "en", "gl": "IN"}
    client.update(extra)
    ctx = {"client": client, "user": {"lockedSafetyMode": False}}
    if embed:
        ctx["thirdParty"] = {"embedUrl": "https://www.google.com/"}
    body = {"context": ctx, "videoId": VIDEO, "racyCheckOk": True, "contentCheckOk": True,
            "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}}}
    req = urllib.request.Request(BASE, data=json.dumps(body).encode(), method="POST",
        headers={"User-Agent": ua, "Content-Type": "application/json",
                 "X-YouTube-Client-Name": cid, "X-YouTube-Client-Version": version,
                 "Origin": "https://www.youtube.com"})
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            data = json.loads(resp.read().decode())
            st = data.get("playabilityStatus", {})
            ad = data.get("streamingData", {}).get("adaptiveFormats", [])
            direct = [f for f in ad if f.get("url")]
            print(f"{name}: http={resp.status} playability={st.get('status')} "
                  f"reason={st.get('reason')!r} adaptive={len(ad)} direct={len(direct)}", flush=True)
    except urllib.error.HTTPError as e:
        print(f"{name}: http={e.code} {e.read()[:160]!r}", flush=True)
    except Exception as e:
        print(f"{name}: ERROR {e}", flush=True)

for label, url in [
    ("embed", f"https://www.youtube.com/embed/{VIDEO}"),
    ("embed-nocookie", f"https://www.youtube-nocookie.com/embed/{VIDEO}"),
    ("watch", f"https://www.youtube.com/watch?v={VIDEO}"),
    ("music-watch", f"https://music.youtube.com/watch?v={VIDEO}"),
]:
    req = urllib.request.Request(url, headers={"User-Agent": CHROME,
        "Accept-Language": "en-IN,en;q=0.9"})
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            html = resp.read().decode("utf-8", "replace")
            status = re.findall(r'"playabilityStatus":\{"status":"([^"]+)"', html)
            reason = re.findall(r'"reason":"([^"]{0,80})"', html)[:1]
            print(f"{label}: http={resp.status} bytes={len(html)} "
                  f"streamingData={'streamingData' in html} "
                  f"adaptiveFormats={'adaptiveFormats' in html} "
                  f"playability={status[:2]} reason={reason} "
                  f"bot={'not a bot' in html} poToken={'poToken' in html}", flush=True)
    except urllib.error.HTTPError as e:
        print(f"{label}: http={e.code}", flush=True)
    except Exception as e:
        print(f"{label}: ERROR {e}", flush=True)
