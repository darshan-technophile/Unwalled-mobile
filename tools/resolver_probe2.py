#!/usr/bin/env python3
"""Probe additional Innertube player clients (original code, stdlib only).
One request per client, no retries. Reports playability + direct-url formats.
"""
import json
import urllib.request

BASE = "https://www.youtube.com/youtubei/v1/player?key=AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8&prettyPrint=false"
VIDEO = "fTKqtvXjkvo"

CLIENTS = [
    ("IOS", "19.47.53", "5",
     "com.google.ios.youtube/19.47.53 (iPhone16,2; U; CPU iOS 18_1 like Mac OS X)",
     {"deviceMake": "Apple", "deviceModel": "iPhone16,2", "osName": "iOS",
      "osVersion": "18.1.0.22B83"}),
    ("TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0", "85",
     "Mozilla/5.0 (PlayStation; PlayStation 4/12.00) AppleWebKit/605.1.15 Version/13.0 Safari/605.1.15",
     {}),
    ("ANDROID", "19.47.53", "3",
     "com.google.android.youtube/19.47.53 (Linux; U; Android 14; en_US; Pixel 8) gzip",
     {"deviceMake": "Google", "deviceModel": "Pixel 8", "osName": "Android",
      "osVersion": "14", "androidSdkVersion": 34}),
    ("WEB_REMIX", "1.20241202.01.00", "67",
     "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36",
     {}),
    ("TVHTML5", "7.20241202.00.00", "7",
     "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.5) AppleWebkit/537.36 Chrome/120.0.6099.5 TV Safari/537.36",
     {}),
]

for name, version, cid, ua, extra in CLIENTS:
    client = {"clientName": name, "clientVersion": version, "hl": "en", "gl": "IN"}
    client.update(extra)
    body = {
        "context": {"client": client, "user": {"lockedSafetyMode": False}},
        "videoId": VIDEO,
        "racyCheckOk": True,
        "contentCheckOk": True,
    }
    if name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER":
        body["context"]["thirdParty"] = {"embedUrl": "https://www.youtube.com/"}
    req = urllib.request.Request(
        BASE,
        data=json.dumps(body).encode(),
        headers={
            "User-Agent": ua,
            "Content-Type": "application/json",
            "X-YouTube-Client-Name": cid,
            "X-YouTube-Client-Version": version,
            "Origin": "https://www.youtube.com",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            data = json.loads(resp.read().decode())
            status = data.get("playabilityStatus", {})
            streaming = data.get("streamingData", {})
            adaptive = streaming.get("adaptiveFormats", [])
            direct = [f for f in adaptive if f.get("url")]
            ciphered = [f for f in adaptive if f.get("signatureCipher")]
            itags = [f.get("itag") for f in direct if str(f.get("mimeType", "")).startswith("audio/")]
            print(f"{name}: http={resp.status} playability={status.get('status')} "
                  f"reason={status.get('reason')!r} adaptive={len(adaptive)} "
                  f"direct={len(direct)} ciphered={len(ciphered)} audio_itags_direct={itags[:8]}")
    except Exception as e:  # noqa: BLE001
        print(f"{name}: ERROR {e}")
