#!/usr/bin/env python3
"""Probe 6: music host, sdkless/testsuite clients. Stdlib only, 1 req each."""
import json, urllib.request, urllib.error

VIDEO = "fTKqtvXjkvo"
KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

def post(host, endpoint, body, ua, cid, ver, origin):
    req = urllib.request.Request(f"https://{host}/youtubei/v1/{endpoint}?key={KEY}&prettyPrint=false",
        data=json.dumps(body).encode(), method="POST",
        headers={"User-Agent": ua, "Content-Type": "application/json",
                 "X-YouTube-Client-Name": cid, "X-YouTube-Client-Version": ver, "Origin": origin})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        return e.code, {}

_, search = post("www.youtube.com", "search",
    {"context": {"client": {"clientName": "WEB_REMIX", "clientVersion": "1.20241202.01.00", "hl": "en", "gl": "IN"}},
     "query": "trending music hits"}, CHROME, "67", "1.20241202.01.00", "https://music.youtube.com")
vd = search.get("responseContext", {}).get("visitorData")
print("visitorData:", (vd[:20] + "...") if vd else None)

CASES = [
    ("music-host WEB_REMIX", "music.youtube.com", "WEB_REMIX", "1.20241202.01.00", "67", CHROME, {}, "https://music.youtube.com"),
    ("music-host VISIONOS", "music.youtube.com", "VISIONOS", "1.02", "101",
     "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 Version/26.0 Safari/605.1.15",
     {"deviceMake": "Apple", "deviceModel": "RealityDevice14,1", "osName": "visionOS", "osVersion": "2.0"},
     "https://music.youtube.com"),
    ("ANDROID_SDKLESS", "www.youtube.com", "ANDROID_SDKLESS", "20.10.38", "3",
     "com.google.android.youtube/20.10.38 (Linux; U; Android 14; en_US; Pixel 8) gzip",
     {"deviceMake": "Google", "deviceModel": "Pixel 8", "osName": "Android", "osVersion": "14", "androidSdkVersion": 34},
     "https://www.youtube.com"),
    ("ANDROID_TESTSUITE", "www.youtube.com", "ANDROID_TESTSUITE", "1.9", "30",
     "com.google.android.youtube/1.9 (Linux; U; Android 14; en_US) gzip",
     {"osName": "Android", "osVersion": "14", "androidSdkVersion": 34},
     "https://www.youtube.com"),
]
for label, host, name, ver, cid, ua, extra, origin in CASES:
    client = {"clientName": name, "clientVersion": ver, "hl": "en", "gl": "IN", "visitorData": vd, **extra}
    body = {"context": {"client": client, "user": {"lockedSafetyMode": False}},
            "videoId": VIDEO, "racyCheckOk": True, "contentCheckOk": True,
            "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}}}
    status, d = post(host, "player", body, ua, cid, ver, origin)
    st = d.get("playabilityStatus", {})
    ad = d.get("streamingData", {}).get("adaptiveFormats", [])
    print(f"{label}: http={status} playability={st.get('status')} reason={st.get('reason')!r} adaptive={len(ad)}")
