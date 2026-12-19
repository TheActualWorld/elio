"""Spotify-like online music search, stream resolution, and offline downloader for Elio."""

from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import subprocess
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

import httpx

YTDLP_BIN = shutil.which("yt-dlp") or "yt-dlp"

YTM_ENDPOINT = "https://music.youtube.com/youtubei/v1/search"
YTM_SONGS_PARAMS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
YTM_VIDEOS_PARAMS = "EgWKAQIQAWoMEAMQBBAJEAoQBRAV"
YTM_CONTEXT = {
    "client": {
        "clientName": "WEB_REMIX",
        "clientVersion": "1.20250101.01.00",
        "hl": "en",
        "gl": "US",
    }
}

_STREAM_LOCK = threading.Lock()
_STREAM_CACHE: dict[str, tuple[float, str]] = {}
_STREAM_TTL_SEC = 20 * 60


@dataclass
class OnlineTrack:
    uri: str
    title: str
    artist: str
    album: str
    genre: str
    year: str
    duration: float
    source: str
    source_url: str
    artwork_url: str
    subtitle: str = ""


def _http_client(timeout: float = 10.0) -> httpx.Client:
    return httpx.Client(timeout=timeout, follow_redirects=True)


def _parse_duration_str(txt: str) -> float:
    parts = [p.strip() for p in txt.strip().split(":")]
    if not parts or not all(p.isdigit() for p in parts):
        return 0.0
    sec = 0
    for p in parts:
        sec = sec * 60 + int(p)
    return float(sec)


def _norm_key(title: str, artist: str) -> str:
    t = re.sub(r"[^a-z0-9]+", "", title.lower())
    a = re.sub(r"[^a-z0-9]+", "", artist.lower())
    return f"{t}|{a}"


def _ytm_runs_text(obj: dict) -> str:
    return "".join(r.get("text", "") for r in (obj or {}).get("runs", []))


def _search_ytm(query: str, params: str | None, limit: int = 20, source_tag: str = "YTM") -> list[OnlineTrack]:
    body: dict = {"context": YTM_CONTEXT, "query": query}
    if params:
        body["params"] = params

    with _http_client(timeout=10.0) as client:
        resp = client.post(YTM_ENDPOINT, json=body)
        resp.raise_for_status()
        data = resp.json()

    tabs = (((data.get("contents") or {}).get("tabbedSearchResultsRenderer") or {}).get("tabs") or [])
    if not tabs:
        return []
    sections = ((((tabs[0].get("tabRenderer") or {}).get("content") or {}).get("sectionListRenderer") or {}).get("contents") or [])

    results: list[OnlineTrack] = []
    seen_ids: set[str] = set()

    for sec in sections:
        shelf = sec.get("musicShelfRenderer")
        if not shelf:
            continue
        for item in shelf.get("contents") or []:
            rend = item.get("musicResponsiveListItemRenderer")
            if not rend:
                continue
            vid = (rend.get("playlistItemData") or {}).get("videoId") or ""
            if not vid:
                # Fallback lookup inside overlay play button or first flex column
                ov = (((rend.get("overlay") or {}).get("musicItemThumbnailOverlayRenderer") or {}).get("content") or {}).get("musicPlayButtonRenderer") or {}
                vid = ((ov.get("playNavigationEndpoint") or {}).get("watchEndpoint") or {}).get("videoId") or ""
            if not vid or vid in seen_ids:
                continue

            cols = rend.get("flexColumns") or []
            col_texts = [
                _ytm_runs_text((c.get("musicResponsiveListItemFlexColumnRenderer") or {}).get("text"))
                for c in cols
            ]
            title = (col_texts[0] if col_texts else "").strip()
            if not title:
                continue

            artist = ""
            album = ""
            dur = 0.0
            meta_line = col_texts[1] if len(col_texts) > 1 else ""
            if meta_line:
                parts = [p.strip() for p in meta_line.split("•") if p.strip()]
                # Skip leading type label like "Song" / "Video" if present
                if parts and parts[0].lower() in {"song", "video", "single", "ep", "album"}:
                    parts = parts[1:]
                for part in parts:
                    if re.fullmatch(r"\d{1,2}:\d{2}(?::\d{2})?", part):
                        dur = _parse_duration_str(part)
                    elif not artist:
                        artist = part
                    elif not album and not re.search(r"\b(views?|plays?)\b", part, re.I):
                        album = part

            thumbs = (((rend.get("thumbnail") or {}).get("musicThumbnailRenderer") or {}).get("thumbnail") or {}).get("thumbnails") or []
            art_url = thumbs[-1].get("url", "") if thumbs else ""
            if art_url and "=w" in art_url:
                art_url = re.sub(r"=w\d+-h\d+[^&]*", "=w544-h544-l90-rj", art_url)

            seen_ids.add(vid)
            results.append(
                OnlineTrack(
                    uri=f"online://yt/{vid}",
                    title=title,
                    artist=artist or "Unknown Artist",
                    album=album,
                    genre="",
                    year="",
                    duration=dur,
                    source=source_tag,
                    source_url=f"https://www.youtube.com/watch?v={vid}",
                    artwork_url=art_url,
                    subtitle=col_texts[2].strip() if len(col_texts) > 2 else "",
                )
            )
            if len(results) >= limit:
                return results
    return results


def _search_ytdlp(prefix: str, query: str, limit: int, source_tag: str) -> list[OnlineTrack]:
    cmd = [YTDLP_BIN, "--no-warnings", "--flat-playlist", "-J", f"{prefix}{limit}:{query}"]

    res = subprocess.run(cmd, capture_output=True, text=True, timeout=18)
    if res.returncode != 0 or not res.stdout.strip():
        return []
    data = json.loads(res.stdout)
    out: list[OnlineTrack] = []
    for entry in data.get("entries") or []:
        eid = str(entry.get("id") or "")
        url = str(entry.get("webpage_url") or entry.get("url") or "")
        raw_title = str(entry.get("title") or "").strip()
        if not raw_title or not url:
            continue
        uploader = str(entry.get("uploader") or entry.get("channel") or "").strip()
        artist = uploader or "Unknown Artist"
        title = raw_title
        if " - " in raw_title and source_tag == "YT":
            left, right = raw_title.split(" - ", 1)
            if left.strip() and right.strip():
                artist = left.strip()
                title = right.strip()
        dur = float(entry.get("duration") or 0.0)
        thumbs = entry.get("thumbnails") or []
        art = str(entry.get("thumbnail") or (thumbs[-1].get("url") if thumbs else "") or "")
        uid = eid or hashlib.sha1(url.encode("utf-8")).hexdigest()[:12]
        uri_ns = "sc" if source_tag == "SC" else "yt"
        out.append(
            OnlineTrack(
                uri=f"online://{uri_ns}/{uid}",
                title=title,
                artist=artist,
                album="",
                genre="",
                year="",
                duration=dur,
                source=source_tag,
                source_url=url,
                artwork_url=art,
                subtitle=uploader,
            )
        )
    return out


def _search_deezer(query: str, limit: int = 25, chart: bool = False) -> list[OnlineTrack]:
    url = f"https://api.deezer.com/chart/0/tracks?limit={limit}" if chart else "https://api.deezer.com/search"
    params = None if chart else {"q": query, "limit": limit}
    with _http_client(timeout=10.0) as client:
        resp = client.get(url, params=params)
        resp.raise_for_status()
        data = resp.json()

    out: list[OnlineTrack] = []
    for item in data.get("data") or []:
        tid = str(item.get("id") or "")
        title = str(item.get("title") or "").strip()
        if not tid or not title:
            continue
        artist_obj = item.get("artist") or {}
        album_obj = item.get("album") or {}
        artist = str(artist_obj.get("name") or "Unknown Artist").strip()
        album = str(album_obj.get("title") or "").strip()
        art = str(album_obj.get("cover_big") or album_obj.get("cover_medium") or album_obj.get("cover") or "")
        dur = float(item.get("duration") or 0.0)
        out.append(
            OnlineTrack(
                uri=f"online://dz/{tid}",
                title=title,
                artist=artist,
                album=album,
                genre="",
                year="",
                duration=dur,
                source="DEEZER",
                source_url=f"search://{artist} - {title}",
                artwork_url=art,
                subtitle=album,
            )
        )
    return out


def search_music(query: str, mode: str = "all", limit: int = 22) -> list[OnlineTrack]:
    """Search online music across YouTube Music, YouTube, SoundCloud, and Deezer catalog."""
    q = query.strip()
    if not q:
        return []

    mode = mode.lower()
    if mode == "ytm":
        return _search_ytm(q, YTM_SONGS_PARAMS, limit=limit, source_tag="YTM")
    if mode == "yt":
        return _search_ytdlp("ytsearch", q, limit=min(limit, 18), source_tag="YT")
    if mode == "sc":
        return _search_ytdlp("scsearch", q, limit=min(limit, 18), source_tag="SC")
    if mode == "catalog":
        return _search_deezer(q, limit=limit, chart=False)

    # "all" (Spotify-style unified search): YTM Songs + YTM Videos/Remixes merged, fallback to Deezer
    songs: list[OnlineTrack] = []
    videos: list[OnlineTrack] = []
    with ThreadPoolExecutor(max_workers=2) as pool:
        f_songs = pool.submit(_search_ytm, q, YTM_SONGS_PARAMS, limit, "YTM")
        f_vids = pool.submit(_search_ytm, q, YTM_VIDEOS_PARAMS, 10, "YT")
        try:
            songs = f_songs.result()
        except Exception:
            songs = []
        try:
            videos = f_vids.result()
        except Exception:
            videos = []

    merged: list[OnlineTrack] = []
    seen_keys: set[str] = set()
    seen_uris: set[str] = set()
    for t in songs + videos:
        k = _norm_key(t.title, t.artist)
        if t.uri in seen_uris:
            continue
        # Allow a remix/video even if same artist/title only when URI differs and songs didn't already saturate
        if t.source == "YTM" or k not in seen_keys:
            seen_uris.add(t.uri)
            seen_keys.add(k)
            merged.append(t)

    if not merged:
        for fallback in (lambda: _search_deezer(q, limit=limit), lambda: _search_ytdlp("ytsearch", q, limit=15, source_tag="YT")):
            try:
                merged = fallback()
                if merged:
                    break
            except Exception:
                continue
    return merged[:limit]


def browse_genre(tag: str, mode: str = "all", limit: int = 22) -> list[OnlineTrack]:
    """Browse curated genre/mood feeds when exploring without typing a specific track."""
    if tag.lower() in {"trending", "charts", "top charts"}:
        try:
            items = _search_deezer("", limit=limit, chart=True)
            if items:
                return items
        except Exception:
            pass
        return search_music("top hits music", mode=mode, limit=limit)
    return search_music(f"{tag} music", mode=mode, limit=limit)


def resolve_stream_url(source_url: str, title: str = "", artist: str = "", force: bool = False) -> str | None:
    """Resolve a direct playable HTTP audio stream URL via yt-dlp (cached 20 min)."""
    target = source_url.strip()
    if target.startswith("search://"):
        q = target[len("search://"):].strip()
        target = f"ytsearch1:{q}"
    elif not target and (title or artist):
        target = f"ytsearch1:{artist} - {title}".strip(" -")
    if not target:
        return None

    now = time.time()
    if not force:
        with _STREAM_LOCK:
            cached = _STREAM_CACHE.get(target)
            if cached and (now - cached[0]) < _STREAM_TTL_SEC:
                return cached[1]

    cmd = [
        YTDLP_BIN,
        "--no-warnings",
        "--no-playlist",
        "-f",
        "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio/best",
        "-g",
        target,
    ]

    res = subprocess.run(cmd, capture_output=True, text=True, timeout=22)
    if res.returncode != 0 or not res.stdout.strip():
        return None
    stream_url = res.stdout.strip().splitlines()[0].strip()
    if not stream_url.startswith(("http://", "https://")):
        return None

    with _STREAM_LOCK:
        _STREAM_CACHE[target] = (now, stream_url)
    return stream_url


def invalidate_stream_cache(source_url: str) -> None:
    target = source_url.strip()
    if target.startswith("search://"):
        target = f"ytsearch1:{target[len('search://'):].strip()}"
    with _STREAM_LOCK:
        _STREAM_CACHE.pop(target, None)


def fetch_remote_bytes(url: str) -> bytes | None:
    if not url or not url.startswith(("http://", "https://")):
        return None
    try:
        with _http_client(timeout=10.0) as client:
            r = client.get(url)
            if r.status_code == 200 and r.content:
                return r.content
    except Exception:
        pass
    return None


def _sanitize_filename(name: str) -> str:
    cleaned = re.sub(r'[\\/:*?"<>|\x00-\x1f]', "_", name).strip(" .")
    return cleaned[:140] or "track"


def download_track_to_music(
    track: OnlineTrack,
    dest_dir: Path,
    progress_cb: Callable[[int, str], None] | None = None,
) -> Path:
    """Download an online track as a tagged .mp3 with embedded artwork into dest_dir."""
    dest_dir.mkdir(parents=True, exist_ok=True)
    artist_clean = track.artist.strip() if track.artist and track.artist != "Unknown Artist" else ""
    base_name = _sanitize_filename(f"{artist_clean} - {track.title}" if artist_clean else track.title)
    out_mp3 = dest_dir / f"{base_name}.mp3"

    # Avoid clobbering an unrelated existing file while returning exact existing match if already present
    if out_mp3.is_file() and out_mp3.stat().st_size > 16384:
        if progress_cb:
            progress_cb(100, f"Already in Music: {out_mp3.name}")
        return out_mp3

    target = track.source_url.strip()
    if target.startswith("search://"):
        target = f"ytsearch1:{target[len('search://'):].strip()}"

    tmp_tpl = str(dest_dir / f".aimp_dl_{hashlib.sha1(track.uri.encode()).hexdigest()[:10]}.%(ext)s")
    cmd = [
        YTDLP_BIN,
        "--no-warnings",
        "--no-playlist",
        "--newline",
        "-f",
        "bestaudio/best",
        "-x",
        "--audio-format",
        "mp3",
        "--audio-quality",
        "0",
        "--embed-thumbnail",
        "--add-metadata",
        "-o",
        tmp_tpl,
        target,
    ]

    if progress_cb:
        progress_cb(2, f"Starting: {base_name}")

    proc = subprocess.Popen(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        bufsize=1,
    )
    assert proc.stdout is not None
    last_lines: list[str] = []
    for line in proc.stdout:
        s = line.strip()
        if s:
            last_lines.append(s)
            last_lines = last_lines[-10:]
        m = re.search(r"(\d{1,3}(?:\.\d+)?)%", s)
        if m and progress_cb:
            pct = max(5, min(92, int(float(m.group(1)))))
            progress_cb(pct, f"Downloading {base_name} ({pct}%)")
        elif "[ExtractAudio]" in s and progress_cb:
            progress_cb(94, f"Encoding MP3: {base_name}")

    rc = proc.wait()
    if rc != 0:
        raise RuntimeError("yt-dlp failed: " + " | ".join(last_lines[-3:]))

    dl_prefix = f".aimp_dl_{hashlib.sha1(track.uri.encode()).hexdigest()[:10]}"
    candidates = sorted(dest_dir.glob(f"{dl_prefix}*.mp3"))
    if not candidates:
        candidates = sorted(dest_dir.glob(f"{dl_prefix}*"))
    if not candidates:
        raise RuntimeError("Downloaded audio file not found")

    raw_out = candidates[0]
    if progress_cb:
        progress_cb(97, f"Tagging: {base_name}")

    # Stamp clean metadata tags onto final MP3 via ffmpeg
    tag_cmd = [
        "ffmpeg", "-y", "-v", "quiet",
        "-i", str(raw_out),
        "-c", "copy",
        "-id3v2_version", "3",
        "-metadata", f"title={track.title}",
        "-metadata", f"artist={artist_clean or 'Unknown Artist'}",
    ]
    if track.album:
        tag_cmd.extend(["-metadata", f"album={track.album}"])
    if track.genre:
        tag_cmd.extend(["-metadata", f"genre={track.genre}"])
    if track.year:
        tag_cmd.extend(["-metadata", f"date={track.year}"])
    tag_cmd.append(str(out_mp3))

    res = subprocess.run(tag_cmd, capture_output=True, timeout=20)
    if res.returncode == 0 and out_mp3.is_file():
        try:
            raw_out.unlink()
        except OSError:
            pass
    else:
        raw_out.replace(out_mp3)

    if progress_cb:
        progress_cb(100, f"Saved: {out_mp3.name}")
    return out_mp3
