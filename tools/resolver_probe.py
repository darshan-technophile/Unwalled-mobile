#!/usr/bin/env python3
"""Minimal InnerTube resolver smoke probe for Unwalled Android v1.

Original code, Python standard library only (urllib). Makes a handful of
sequential requests, no retries:

  1. search  via WEB_REMIX   (YouTube Music web client)
  2. search  via WEB         (plain YouTube web client, fallback check)
  3. player  via VISIONOS    for the first videoId found
  4. player  via ANDROID_VR  for the same videoId
  5. ranged GET (bytes 0-1023) on each itag-140 URL that was returned

Writes a Markdown report next to the android-app directory and prints it.
Signed stream URLs are never written out in full (host + itag only).
"""

import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

BASE = "https://www.youtube.com/youtubei/v1/"
QUERY = "trending music hits"
TIMEOUT = 25

# Public InnerTube client keys (the keys the official web/app clients ship
# with; they identify the client, they are not user credentials).
CLIENT_KEYS = {
    "WEB_REMIX": "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30",
    "WEB": "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
    "VISIONOS": "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUA",
    "ANDROID_VR": "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
}

CHROME_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)

CLIENTS = {
    "WEB_REMIX": {
        "user_agent": CHROME_UA,
        "origin": "https://music.youtube.com",
        "client": {
            "clientName": "WEB_REMIX",
            "clientVersion": "1.20241202.01.00",
            "hl": "en",
            "gl": "IN",
        },
    },
    "WEB": {
        "user_agent": CHROME_UA,
        "origin": "https://www.youtube.com",
        "client": {
            "clientName": "WEB",
            "clientVersion": "2.20241202.01.00",
            "hl": "en",
            "gl": "IN",
        },
    },
    "VISIONOS": {
        "user_agent": (
            "Mozilla/5.0 (Apple Vision Pro; U; CPU visionOS 1_2 like Mac OS X) "
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Safari/605.1.15"
        ),
        "origin": None,
        "client": {
            "clientName": "VISIONOS",
            "clientVersion": "1.02",
            "deviceMake": "Apple",
            "deviceModel": "RealityDevice14,1",
            "osName": "visionOS",
            "osVersion": "1.2",
            "hl": "en",
            "gl": "IN",
        },
    },
    "ANDROID_VR": {
        "user_agent": (
            "Mozilla/5.0 (Linux; Android 12L; Quest 3) AppleWebKit/537.36 "
            "(KHTML, like Gecko) OculusBrowser/35.0.0.0.0 "
            "SamsungBrowser/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        ),
        "origin": None,
        "client": {
            "clientName": "ANDROID_VR",
            "clientVersion": "1.62.27",
            "deviceMake": "Oculus",
            "deviceModel": "Quest 3",
            "osName": "Android",
            "osVersion": "12L",
            "androidSdkVersion": 32,
            "hl": "en",
            "gl": "IN",
        },
    },
}


def now_pair():
    utc = datetime.now(timezone.utc)
    ist = utc + timedelta(hours=5, minutes=30)
    return (
        utc.strftime("%Y-%m-%dT%H:%M:%SZ"),
        ist.strftime("%Y-%m-%d %H:%M:%S IST"),
    )


def post_innertube(endpoint, client_name, extra_body):
    """One POST to youtubei/v1/<endpoint>. Returns (http_status, parsed|None, error_str|None)."""
    spec = CLIENTS[client_name]
    url = BASE + endpoint + "?" + urllib.parse.urlencode(
        {"key": CLIENT_KEYS[client_name], "prettyPrint": "false"}
    )
    body = {"context": {"client": spec["client"]}}
    body.update(extra_body)
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "Accept-Language": "en-IN,en;q=0.9",
        "User-Agent": spec["user_agent"],
        "X-Goog-Api-Format-Version": "2",
    }
    if spec["origin"]:
        headers["Origin"] = spec["origin"]
        headers["Referer"] = spec["origin"] + "/"
    req = urllib.request.Request(
        url,
        data=json.dumps(body).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            raw = resp.read()
            status = resp.status
    except urllib.error.HTTPError as exc:
        raw = exc.read() if exc.fp else b""
        snippet = raw[:400].decode("utf-8", "replace").replace("\n", " ")
        return exc.code, None, f"HTTPError {exc.code} {exc.reason}: {snippet}"
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return None, None, f"{type(exc).__name__}: {exc}"
    try:
        return status, json.loads(raw.decode("utf-8", "replace")), None
    except json.JSONDecodeError as exc:
        snippet = raw[:400].decode("utf-8", "replace").replace("\n", " ")
        return status, None, f"JSONDecodeError: {exc}; body starts: {snippet}"


def text_of(node):
    """Best-effort plain text from an InnerTube title-ish node."""
    if isinstance(node, str):
        return node
    if isinstance(node, dict):
        if "simpleText" in node:
            return str(node["simpleText"])
        if "runs" in node:
            return "".join(str(r.get("text", "")) for r in node["runs"] if isinstance(r, dict))
    return ""


def find_video_id(node, depth=0):
    """First videoId anywhere inside a renderer subtree (bounded walk)."""
    if depth > 12:
        return None
    if isinstance(node, dict):
        vid = node.get("videoId")
        if isinstance(vid, str) and len(vid) == 11:
            return vid
        for value in node.values():
            found = find_video_id(value, depth + 1)
            if found:
                return found
    elif isinstance(node, list):
        for item in node:
            found = find_video_id(item, depth + 1)
            if found:
                return found
    return None


def extract_search_items(payload, limit=5):
    """Walk the response collecting (renderer_kind, videoId, title), de-duped."""
    found = []
    seen = set()

    def title_for(kind, renderer):
        if kind == "videoRenderer":
            return text_of(renderer.get("title"))
        # musicResponsiveListItemRenderer: first flexColumn holds the title.
        for col in renderer.get("flexColumns", []) or []:
            inner = col.get("musicResponsiveListItemFlexColumnRenderer", {}) if isinstance(col, dict) else {}
            title = text_of(inner.get("text"))
            if title:
                return title
        return text_of(renderer.get("title"))

    def walk(node):
        if len(found) >= limit:
            return
        if isinstance(node, dict):
            for kind in ("musicResponsiveListItemRenderer", "videoRenderer"):
                if kind in node and isinstance(node[kind], dict):
                    renderer = node[kind]
                    vid = find_video_id(renderer)
                    if vid and vid not in seen:
                        seen.add(vid)
                        found.append((kind, vid, title_for(kind, renderer) or "(no title parsed)"))
            for value in node.values():
                walk(value)
        elif isinstance(node, list):
            for item in node:
                walk(item)

    walk(payload)
    return found


def ranged_get(url, user_agent):
    """GET bytes 0-1023. Returns (http_status|None, detail_str)."""
    req = urllib.request.Request(
        url,
        headers={"User-Agent": user_agent, "Range": "bytes=0-1023"},
        method="GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            data = resp.read(2048)
            return resp.status, (
                f"read {len(data)} bytes, "
                f"Content-Range={resp.headers.get('Content-Range')!r}, "
                f"Content-Type={resp.headers.get('Content-Type')!r}"
            )
    except urllib.error.HTTPError as exc:
        body = exc.read()[:200].decode("utf-8", "replace").replace("\n", " ") if exc.fp else ""
        return exc.code, f"HTTPError {exc.code} {exc.reason}: {body}"
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return None, f"{type(exc).__name__}: {exc}"


def run_search(client_name, lines):
    status, payload, error = post_innertube("search", client_name, {"query": QUERY})
    lines.append(f"### Search — {client_name}")
    lines.append("")
    lines.append(f"- Endpoint: `POST {BASE}search` (query: `{QUERY}`)")
    lines.append(f"- HTTP status: `{status}`")
    items = []
    if error:
        lines.append(f"- Error: `{error}`")
    elif payload is not None:
        top_keys = ", ".join(sorted(payload.keys()))
        lines.append(f"- Response top-level keys: `{top_keys}`")
        items = extract_search_items(payload)
        if items:
            lines.append(f"- Parsed items (first {len(items)}):")
            for kind, vid, title in items:
                lines.append(f"  - `{vid}` via `{kind}` — {title}")
        else:
            lines.append("- Parsed items: none (no musicResponsiveListItemRenderer/videoRenderer with a videoId found)")
    lines.append("")
    return status, error, items


def run_player(client_name, video_id, lines):
    status, payload, error = post_innertube(
        "player",
        client_name,
        {"videoId": video_id, "contentCheckOk": True, "racyCheckOk": True},
    )
    lines.append(f"### Player — {client_name} (videoId `{video_id}`)")
    lines.append("")
    lines.append(f"- Endpoint: `POST {BASE}player`")
    lines.append(f"- HTTP status: `{status}`")
    result = {"playability": None, "itag140_url": None}
    if error:
        lines.append(f"- Error: `{error}`")
        lines.append("")
        return result
    if payload is None:
        lines.append("- Error: empty/unparsed payload")
        lines.append("")
        return result

    playability = payload.get("playabilityStatus") or {}
    p_status = playability.get("status")
    p_reason = playability.get("reason")
    result["playability"] = p_status
    lines.append(f"- playabilityStatus.status: `{p_status}`")
    if p_reason:
        lines.append(f"- playabilityStatus.reason: `{p_reason}`")
    if playability.get("errorScreen"):
        lines.append("- playabilityStatus.errorScreen: present")

    streaming = payload.get("streamingData")
    lines.append(f"- streamingData present: `{bool(streaming)}`")
    adaptive = (streaming or {}).get("adaptiveFormats") or []
    lines.append(f"- adaptiveFormats count: `{len(adaptive)}`")
    itags = [f.get("itag") for f in adaptive if isinstance(f, dict)]
    lines.append(f"- adaptive itags: `{itags}`")
    fmt140 = next((f for f in adaptive if isinstance(f, dict) and f.get("itag") == 140), None)
    if fmt140 is None:
        lines.append("- itag 140: absent")
    else:
        url = fmt140.get("url")
        lines.append(
            f"- itag 140: present, mimeType=`{fmt140.get('mimeType')}`, "
            f"bitrate=`{fmt140.get('bitrate')}`, direct url present: `{bool(url)}`"
            + (f", url host: `{urllib.parse.urlparse(url).netloc}`" if url else
               f", signatureCipher present: `{bool(fmt140.get('signatureCipher'))}`")
        )
        result["itag140_url"] = url

    if result["itag140_url"]:
        r_status, detail = ranged_get(result["itag140_url"], CLIENTS[client_name]["user_agent"])
        result["range_status"] = r_status
        lines.append(f"- Ranged GET itag 140 (Range: bytes=0-1023): HTTP `{r_status}` — {detail}")
    else:
        lines.append("- Ranged GET itag 140: skipped (no direct itag-140 URL)")
    lines.append("")
    return result


def main():
    started_utc, started_ist = now_pair()
    lines = [
        "# Unwalled Android v1 — InnerTube resolver smoke test",
        "",
        f"- Started: {started_utc} ({started_ist})",
        "- Run from: this VM (datacenter IP — the hard case for YouTube bot checks)",
        "- Probe: `tools/resolver_probe.py` (original code, Python stdlib/urllib only, no retries)",
        f"- Base: `{BASE}`",
        "",
        "## Results",
        "",
    ]

    _, _, remix_items = run_search("WEB_REMIX", lines)
    _, _, web_items = run_search("WEB", lines)

    video_id = None
    source = None
    if remix_items:
        video_id, source = remix_items[0][1], "WEB_REMIX search"
    elif web_items:
        video_id, source = web_items[0][1], "WEB search (fallback)"

    player_results = {}
    if video_id:
        lines.append(f"Player target: `{video_id}` (first result from {source}).")
        lines.append("")
        for client in ("VISIONOS", "ANDROID_VR"):
            player_results[client] = run_player(client, video_id, lines)
    else:
        lines.append("Player target: none — both searches returned no parseable videoId, "
                     "so VISIONOS/ANDROID_VR player checks were skipped.")
        lines.append("")

    ended_utc, ended_ist = now_pair()
    lines += [
        "## What this implies for a phone on residential/mobile IP",
        "",
    ]
    search_ok = bool(remix_items or web_items)
    playable = [c for c, r in player_results.items() if r.get("playability") == "OK" and r.get("itag140_url")]
    range_ok = [c for c, r in player_results.items() if r.get("range_status") in (200, 206)]
    if search_ok and playable and range_ok:
        lines.append(
            "- Even from a datacenter IP, search + player + a ranged read of the itag-140 "
            f"audio URL worked (playable via: {', '.join(playable)}; ranged GET OK via: "
            f"{', '.join(range_ok)}). A phone on a residential/mobile IP is an easier case "
            "than this VM, so this path looks viable for v1 — still keep the second player "
            "client as fallback, since per-client blocking can change without notice."
        )
    elif search_ok and not playable:
        statuses = ", ".join(
            f"{c}={r.get('playability')}" for c, r in player_results.items()
        ) or "no player run"
        lines.append(
            f"- Search worked from this datacenter IP but player resolve did not yield a "
            f"direct itag-140 URL ({statuses}). That is the classic datacenter-IP bot-check "
            "pattern (e.g. LOGIN_REQUIRED / 'confirm you're not a bot'); it does NOT prove "
            "the same clients fail on a phone, where the request comes from a "
            "residential/mobile IP with a normal device profile. The decisive test is the "
            "same probe logic running on-device (or via ADB on a real phone) — do not "
            "abandon these clients based on this VM result alone."
        )
    elif not search_ok:
        lines.append(
            "- Even search returned nothing parseable from this datacenter IP. That points "
            "at IP-level bot mitigation against this VM rather than at the client shapes "
            "themselves; a phone on residential/mobile IP is a materially easier case. "
            "Re-run the equivalent check on-device before drawing conclusions about the "
            "Android resolver design."
        )
    lines.append(
        "- Caveat either way: one run, one video, one IP. YouTube can change client "
        "acceptance at any time, so v1 should keep both player clients, surface the "
        "playability status in errors, and never assume a signed URL stays valid."
    )
    lines += ["", f"- Finished: {ended_utc} ({ended_ist})", ""]

    report = "\n".join(lines)
    out_path = Path(__file__).resolve().parent.parent / "RESOLVER_SMOKE.md"
    out_path.write_text(report, encoding="utf-8")
    print(report)
    print(f"[written to {out_path}]", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
