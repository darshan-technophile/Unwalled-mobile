#!/usr/bin/env python3
"""Control: VISIONOS player with fresh visitorData + playbackContext, NO PO token,
NO BotGuard attestation in this process. Original code, stdlib only."""
import json, os, urllib.request

VIDEO = os.environ.get("VIDEO", "E0Y8OEo_zOc")
KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
VIS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

def post(endpoint, body, ua, cid, ver, origin="https://www.youtube.com"):
    req = urllib.request.Request(
        f"https://www.youtube.com/youtubei/v1/{endpoint}?key={KEY}&prettyPrint=false",
        data=json.dumps(body).encode(), method="POST",
        headers={"User-Agent": ua, "Content-Type": "application/json",
                 "X-YouTube-Client-Name": cid, "X-YouTube-Client-Version": ver,
                 "Origin": origin})
    with urllib.request.urlopen(req, timeout=20) as r:
        return r.status, json.loads(r.read().decode())

_, search = post("search",
    {"context": {"client": {"clientName": "WEB_REMIX", "clientVersion": "1.20241202.01.00",
                            "hl": "en", "gl": "IN"}}, "query": "trending music hits"},
    CHROME, "67", "1.20241202.01.00", "https://music.youtube.com")
vd = search.get("responseContext", {}).get("visitorData")
print("visitorData:", (vd[:24] + "...") if vd else None, "video:", VIDEO)

client = {"clientName": "VISIONOS", "clientVersion": "1.02", "hl": "en", "gl": "IN",
          "visitorData": vd, "deviceMake": "Apple", "deviceModel": "RealityDevice14,1",
          "osName": "visionOS", "osVersion": "2.0"}
body = {"context": {"client": client, "user": {"lockedSafetyMode": False}},
        "videoId": VIDEO, "racyCheckOk": True, "contentCheckOk": True,
        "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}}}
status, d = post("player", body, VIS_UA, "101", "1.02")
st = d.get("playabilityStatus", {})
ad = d.get("streamingData", {}).get("adaptiveFormats", [])
direct = [f for f in ad if f.get("url")]
audio = [f for f in direct if str(f.get("mimeType", "")).startswith("audio/")]
print(f"VISIONOS+visitorData+playbackCtx NO-PO: http={status} playability={st.get('status')} "
      f"reason={st.get('reason')!r} adaptive={len(ad)} direct={len(direct)} "
      f"audioItags={[f.get('itag') for f in audio]}")
if audio:
    f = next((x for x in audio if x.get("itag") == 140), audio[0])
    req = urllib.request.Request(f["url"], headers={"Range": "bytes=0-1023", "User-Agent": VIS_UA})
    with urllib.request.urlopen(req, timeout=20) as r:
        buf = r.read()
        print(f"RANGE itag={f.get('itag')} http={r.status} bytes={len(buf)} "
              f"contentRange={r.headers.get('Content-Range')} contentLength={f.get('contentLength')}")
