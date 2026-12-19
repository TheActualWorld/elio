"""SQLite music library scanner, AIMP playlist manager (.aimppl4 / .m3u8), and lyrics bridge."""

from __future__ import annotations

import hashlib
import json
import os
import re
import sqlite3
import struct
import subprocess
import time
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

import httpx

AUDIO_EXTS = {
    ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".wma",
    ".alac", ".aiff", ".ape", ".wv", ".mpc", ".m4b", ".webm",
}

DATA_DIR = Path.home() / ".local" / "share" / "elio"
CACHE_DIR = Path.home() / ".cache" / "elio"
ART_CACHE_DIR = CACHE_DIR / "art"
WAVE_CACHE_DIR = CACHE_DIR / "waveforms"


@dataclass
class TrackInfo:
    path: str
    filename: str
    folder: str
    title: str
    artist: str
    album: str
    track_num: str
    genre: str
    year: str
    duration: float
    bitrate: int
    samplerate: int
    codec: str
    size_bytes: int
    mtime: float
    date_added: float
    play_count: int = 0
    last_played: float = 0.0
    favorite: bool = False
    source_kind: str = "local"  # "local" or "online"
    source_url: str = ""
    artwork_url: str = ""


@dataclass
class Playlist:
    id: str
    name: str
    track_paths: list[str] = field(default_factory=list)
    locked: bool = False
    open_in_tab: bool = True
    created_at: float = field(default_factory=time.time)
    kind: str = "offline"  # "offline" or "online"


def is_online_uri(path: str) -> bool:
    return path.startswith(("online://", "http://", "https://"))


def format_duration(sec: float) -> str:
    if sec <= 0 or sec != sec:
        return "0:00"
    total = int(round(sec))
    h = total // 3600
    m = (total % 3600) // 60
    s = total % 60
    if h > 0:
        return f"{h}:{m:02d}:{s:02d}"
    return f"{m}:{s:02d}"


def _clean_tag(val: str | None) -> str:
    if not val:
        return ""
    s = val.strip()
    return "" if s.lower() == "<unknown>" else s


def _parse_filename_meta(path: Path) -> tuple[str, str]:
    stem = path.stem.strip()
    if " - " in stem:
        left, right = stem.split(" - ", 1)
        return left.strip(), right.strip()
    return "", stem


def probe_track(path: Path) -> TrackInfo:
    st = path.stat()
    fallback_artist, fallback_title = _parse_filename_meta(path)
    title = fallback_title or path.name
    artist = fallback_artist or "Local Audio"
    album = ""
    track_num = ""
    genre = ""
    year = ""
    duration = 0.0
    bitrate = 0
    samplerate = 0
    codec = path.suffix.lstrip(".").upper()

    try:
        res = subprocess.run(
            [
                "ffprobe", "-v", "quiet", "-print_format", "json",
                "-show_format", "-show_streams", str(path),
            ],
            capture_output=True,
            text=True,
            timeout=5,
        )
        if res.returncode == 0 and res.stdout:
            data = json.loads(res.stdout)
            fmt = data.get("format", {}) or {}
            tags = {str(k).lower(): str(v) for k, v in (fmt.get("tags") or {}).items()}
            for stream in data.get("streams") or []:
                if stream.get("codec_type") == "audio":
                    codec = str(stream.get("codec_name") or codec).upper()
                    try:
                        samplerate = int(stream.get("sample_rate") or 0)
                    except (TypeError, ValueError):
                        pass
                    stags = {str(k).lower(): str(v) for k, v in (stream.get("tags") or {}).items()}
                    for k, v in stags.items():
                        tags.setdefault(k, v)
                    break

            try:
                duration = float(fmt.get("duration") or 0.0)
            except (TypeError, ValueError):
                duration = 0.0
            try:
                bitrate = int(int(fmt.get("bit_rate") or 0) / 1000)
            except (TypeError, ValueError):
                bitrate = 0

            t_title = _clean_tag(tags.get("title"))
            t_artist = _clean_tag(tags.get("artist") or tags.get("album_artist"))
            if t_title:
                title = t_title
            if t_artist:
                artist = t_artist
            album = _clean_tag(tags.get("album"))
            track_num = _clean_tag(tags.get("track"))
            if "/" in track_num:
                track_num = track_num.split("/", 1)[0].strip()
            genre = _clean_tag(tags.get("genre"))
            year = _clean_tag(tags.get("date") or tags.get("year"))[:10]
    except Exception:
        pass

    return TrackInfo(
        path=str(path),
        filename=path.name,
        folder=path.parent.name or str(path.parent),
        title=title,
        artist=artist,
        album=album,
        track_num=track_num,
        genre=genre,
        year=year,
        duration=duration,
        bitrate=bitrate,
        samplerate=samplerate,
        codec=codec,
        size_bytes=st.st_size,
        mtime=st.st_mtime,
        date_added=time.time(),
    )


def extract_album_art(track_path: str) -> bytes | None:
    ART_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    key = hashlib.sha256(track_path.encode("utf-8")).hexdigest()[:24]
    cache_file = ART_CACHE_DIR / f"{key}.img"
    miss_file = ART_CACHE_DIR / f"{key}.miss"
    if cache_file.is_file():
        return cache_file.read_bytes()
    if miss_file.is_file() or is_online_uri(track_path):
        return None
    try:
        res = subprocess.run(
            [
                "ffmpeg", "-v", "quiet", "-i", track_path,
                "-an", "-vcodec", "mjpeg", "-frames:v", "1", "-f", "image2pipe", "-",
            ],
            capture_output=True,
            timeout=5,
        )
        if res.returncode == 0 and res.stdout:
            cache_file.write_bytes(res.stdout)
            return res.stdout
    except Exception:
        pass
    miss_file.write_text("0")
    return None


def cache_album_art_bytes(track_path: str, data: bytes) -> None:
    if not data:
        return
    ART_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    key = hashlib.sha256(track_path.encode("utf-8")).hexdigest()[:24]
    (ART_CACHE_DIR / f"{key}.img").write_bytes(data)
    miss = ART_CACHE_DIR / f"{key}.miss"
    if miss.is_file():
        try:
            miss.unlink()
        except OSError:
            pass


def extract_waveform(track_path: str, bins: int = 320) -> list[float]:
    """Decode normalized audio peak envelope via ffmpeg and cache to disk."""
    WAVE_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    key = hashlib.sha256(f"{track_path}|{bins}".encode("utf-8")).hexdigest()[:24]
    cache_file = WAVE_CACHE_DIR / f"{key}.json"
    if cache_file.is_file():
        try:
            data = json.loads(cache_file.read_text(encoding="utf-8"))
            if isinstance(data, list) and len(data) == bins:
                return [float(x) for x in data]
        except Exception:
            pass

    try:
        res = subprocess.run(
            [
                "ffmpeg", "-v", "quiet", "-i", track_path,
                "-ac", "1", "-ar", "4000", "-f", "s16le", "-",
            ],
            capture_output=True,
            timeout=10,
        )
        raw = res.stdout
        n = len(raw) // 2
        if n >= bins:
            samples = struct.unpack(f"<{n}h", raw[: n * 2])
            step = max(1, n // bins)
            peaks = [
                max(abs(s) for s in samples[i * step : min(n, (i + 1) * step)]) / 32768.0
                for i in range(bins)
            ]
            max_p = max(peaks) or 1.0
            if max_p > 0.05:
                peaks = [min(1.0, p / max_p) for p in peaks]
            cache_file.write_text(json.dumps(peaks), encoding="utf-8")
            return peaks
    except Exception:
        pass
    return []


_LRC_LINE_RE = re.compile(r"^((?:\[\d+:\d+(?:[.:]\d+)?\])+)(.*)$")
_LRC_TS_RE = re.compile(r"\[(\d+):(\d+)(?:[.:](\d+))?\]")


def _parse_lrc_text(raw: str) -> dict[str, Any]:
    synced_lines: list[dict[str, Any]] = []
    plain_lines: list[str] = []
    for line in raw.splitlines():
        s = line.strip()
        if not s:
            continue
        m = _LRC_LINE_RE.match(s)
        if m:
            tags, text = m.group(1), m.group(2).strip()
            for tm in _LRC_TS_RE.finditer(tags):
                mins = int(tm.group(1))
                secs = int(tm.group(2))
                frac = tm.group(3) or "0"
                ms = int(frac.ljust(3, "0")[:3])
                t_sec = mins * 60.0 + secs + ms / 1000.0
                if text:
                    synced_lines.append({"time": t_sec, "text": text})
            if text:
                plain_lines.append(text)
        elif not s.startswith("["):
            plain_lines.append(s)
    synced_lines.sort(key=lambda x: x["time"])
    if synced_lines:
        return {"found": True, "synced": True, "lines": synced_lines, "plain": plain_lines, "source": "lrc"}
    if plain_lines:
        return {"found": True, "synced": False, "lines": [], "plain": plain_lines, "source": "plain"}
    return {"found": False, "synced": False, "lines": [], "plain": []}


def fetch_lyrics_via_bridge(
    title: str,
    artist: str,
    album: str,
    duration: float,
    filepath: str,
    force: bool = False,
) -> dict[str, Any]:
    if filepath and os.path.isfile(filepath):
        lrc_path = Path(filepath).with_suffix(".lrc")
        if lrc_path.is_file():
            try:
                parsed = _parse_lrc_text(lrc_path.read_text(encoding="utf-8", errors="replace"))
                if parsed.get("found"):
                    parsed["source"] = "local .lrc"
                    return parsed
            except Exception:
                pass

    if not title:
        return {"found": False, "synced": False, "lines": [], "plain": []}

    params: dict[str, Any] = {"track_name": title}
    if artist:
        params["artist_name"] = artist
    if album:
        params["album_name"] = album
    if duration and duration > 0:
        params["duration"] = int(round(duration))

    try:
        with httpx.Client(timeout=8.0, follow_redirects=True) as client:
            r = client.get("https://lrclib.net/api/get", params=params)
            if r.status_code == 200:
                data = r.json()
                synced = (data.get("syncedLyrics") or "").strip()
                if synced:
                    parsed = _parse_lrc_text(synced)
                    if parsed.get("found"):
                        parsed["source"] = "lrclib"
                        return parsed
                plain = (data.get("plainLyrics") or "").strip()
                if plain:
                    return {
                        "found": True,
                        "synced": False,
                        "lines": [],
                        "plain": [ln.strip() for ln in plain.splitlines() if ln.strip()],
                        "source": "lrclib",
                    }
    except Exception:
        pass
    return {"found": False, "synced": False, "lines": [], "plain": []}


def parse_aimppl4(path: Path) -> tuple[str, list[str]]:
    raw = path.read_bytes()
    text = raw.decode("utf-16-le", errors="replace").lstrip("\ufeff")
    name = path.stem
    paths: list[str] = []
    in_content = False
    for line in text.splitlines():
        s = line.strip()
        if not s:
            continue
        if s.startswith("Name=") and not in_content:
            name = s.split("=", 1)[1].strip() or name
        elif s == "#-----CONTENT-----#":
            in_content = True
        elif in_content:
            if s.startswith("#") or s.startswith("-"):
                continue
            # Format may be path|meta or Windows-style path
            item = s.split("|", 1)[0].strip()
            if item.lower().startswith("z:\\"):
                item = "/" + item[3:].replace("\\", "/")
            elif "\\" in item and item[1:3] == ":\\":
                item = item.replace("\\", "/")
            if os.path.isfile(item):
                paths.append(item)
    return name, paths


def parse_m3u(path: Path) -> tuple[str, list[str]]:
    text = path.read_text(encoding="utf-8", errors="replace")
    name = path.stem
    paths: list[str] = []
    base = path.parent
    for line in text.splitlines():
        s = line.strip()
        if not s or s.startswith("#"):
            continue
        if s.lower().startswith("z:\\"):
            s = "/" + s[3:].replace("\\", "/")
        else:
            s = s.replace("\\", "/")
        p = Path(s)
        if not p.is_absolute():
            p = (base / p).resolve()
        if p.is_file():
            paths.append(str(p))
    return name, paths


def export_m3u8(path: Path, track_paths: list[str]) -> None:
    lines = ["#EXTM3U", *track_paths]
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


class LibraryStore:
    def __init__(self) -> None:
        DATA_DIR.mkdir(parents=True, exist_ok=True)
        CACHE_DIR.mkdir(parents=True, exist_ok=True)
        self.db_path = DATA_DIR / "library.db"
        self.playlists_path = DATA_DIR / "playlists.json"
        self.config_path = DATA_DIR / "config.json"
        self._init_db()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path, timeout=15)
        conn.row_factory = sqlite3.Row
        return conn

    def _init_db(self) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS tracks (
                    path TEXT PRIMARY KEY,
                    filename TEXT NOT NULL,
                    folder TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT NOT NULL DEFAULT '',
                    track_num TEXT NOT NULL DEFAULT '',
                    genre TEXT NOT NULL DEFAULT '',
                    year TEXT NOT NULL DEFAULT '',
                    duration REAL NOT NULL DEFAULT 0.0,
                    bitrate INTEGER NOT NULL DEFAULT 0,
                    samplerate INTEGER NOT NULL DEFAULT 0,
                    codec TEXT NOT NULL DEFAULT '',
                    size_bytes INTEGER NOT NULL DEFAULT 0,
                    mtime REAL NOT NULL DEFAULT 0.0,
                    date_added REAL NOT NULL DEFAULT 0.0,
                    play_count INTEGER NOT NULL DEFAULT 0,
                    last_played REAL NOT NULL DEFAULT 0.0,
                    favorite INTEGER NOT NULL DEFAULT 0,
                    source_kind TEXT NOT NULL DEFAULT 'local',
                    source_url TEXT NOT NULL DEFAULT '',
                    artwork_url TEXT NOT NULL DEFAULT ''
                )
                """
            )
            cols = {r["name"] for r in conn.execute("PRAGMA table_info(tracks)").fetchall()}
            for col_name, col_def in [
                ("source_kind", "TEXT NOT NULL DEFAULT 'local'"),
                ("source_url", "TEXT NOT NULL DEFAULT ''"),
                ("artwork_url", "TEXT NOT NULL DEFAULT ''"),
            ]:
                if col_name not in cols:
                    conn.execute(f"ALTER TABLE tracks ADD COLUMN {col_name} {col_def}")
            conn.commit()

    def load_all_tracks(self) -> list[TrackInfo]:
        with self._connect() as conn:
            rows = conn.execute("SELECT * FROM tracks ORDER BY title COLLATE NOCASE ASC").fetchall()
        return [self._row_to_track(r) for r in rows]

    def scan_folders(self, folders: list[str]) -> list[TrackInfo]:
        existing: dict[str, tuple[float, int, int, float, int, float]] = {}
        with self._connect() as conn:
            for r in conn.execute("SELECT path, mtime, size_bytes, play_count, last_played, favorite, date_added, source_kind FROM tracks"):
                if r["source_kind"] == "online" or is_online_uri(r["path"]):
                    continue
                existing[r["path"]] = (
                    r["mtime"], r["size_bytes"], r["play_count"], r["last_played"], r["favorite"], r["date_added"]
                )

        discovered: list[Path] = []
        seen_paths: set[str] = set()
        for folder in folders:
            root = Path(folder).expanduser()
            if not root.is_dir():
                continue
            for dirpath, _, filenames in os.walk(root):
                for fn in filenames:
                    p = Path(dirpath) / fn
                    if p.suffix.lower() in AUDIO_EXTS:
                        sp = str(p)
                        if sp not in seen_paths:
                            seen_paths.add(sp)
                            discovered.append(p)

        to_probe: list[Path] = []
        for p in discovered:
            sp = str(p)
            try:
                st = p.stat()
            except OSError:
                continue
            prev = existing.get(sp)
            if prev is None or abs(prev[0] - st.st_mtime) > 0.01 or prev[1] != st.st_size:
                to_probe.append(p)

        probed: list[TrackInfo] = []
        if to_probe:
            with ThreadPoolExecutor(max_workers=8) as pool:
                futs = [pool.submit(probe_track, p) for p in to_probe]
                for fut in as_completed(futs):
                    try:
                        t = fut.result()
                        if t.path in existing:
                            _, _, pc, lp, fav, da = existing[t.path]
                            t.play_count = pc
                            t.last_played = lp
                            t.favorite = bool(fav)
                            t.date_added = da
                        probed.append(t)
                    except Exception:
                        pass

        with self._connect() as conn:
            for t in probed:
                conn.execute(
                    """
                    INSERT INTO tracks (
                        path, filename, folder, title, artist, album, track_num, genre, year,
                        duration, bitrate, samplerate, codec, size_bytes, mtime, date_added,
                        play_count, last_played, favorite
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(path) DO UPDATE SET
                        filename=excluded.filename, folder=excluded.folder, title=excluded.title,
                        artist=excluded.artist, album=excluded.album, track_num=excluded.track_num,
                        genre=excluded.genre, year=excluded.year, duration=excluded.duration,
                        bitrate=excluded.bitrate, samplerate=excluded.samplerate, codec=excluded.codec,
                        size_bytes=excluded.size_bytes, mtime=excluded.mtime
                    """,
                    (
                        t.path, t.filename, t.folder, t.title, t.artist, t.album, t.track_num,
                        t.genre, t.year, t.duration, t.bitrate, t.samplerate, t.codec,
                        t.size_bytes, t.mtime, t.date_added, t.play_count, t.last_played,
                        1 if t.favorite else 0,
                    ),
                )
            # Remove deleted local files only (never purge saved online tracks)
            for old_path in list(existing.keys()):
                if old_path not in seen_paths and not is_online_uri(old_path) and not os.path.isfile(old_path):
                    conn.execute("DELETE FROM tracks WHERE path = ?", (old_path,))
            conn.commit()

        return self.load_all_tracks()

    def upsert_online_track(self, t: TrackInfo) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                INSERT INTO tracks (
                    path, filename, folder, title, artist, album, track_num, genre, year,
                    duration, bitrate, samplerate, codec, size_bytes, mtime, date_added,
                    play_count, last_played, favorite, source_kind, source_url, artwork_url
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'online', ?, ?)
                ON CONFLICT(path) DO UPDATE SET
                    title=excluded.title, artist=excluded.artist, album=excluded.album,
                    genre=excluded.genre, year=excluded.year, duration=excluded.duration,
                    codec=excluded.codec, source_kind='online',
                    source_url=excluded.source_url, artwork_url=excluded.artwork_url
                """,
                (
                    t.path, t.filename, t.folder, t.title, t.artist, t.album, t.track_num,
                    t.genre, t.year, t.duration, t.bitrate, t.samplerate, t.codec,
                    t.size_bytes, t.mtime, t.date_added, t.play_count, t.last_played,
                    1 if t.favorite else 0, t.source_url, t.artwork_url,
                ),
            )
            conn.commit()

    def ensure_tracks_in_db(self, paths: list[str]) -> list[TrackInfo]:
        existing = {t.path: t for t in self.load_all_tracks()}
        missing = [Path(p) for p in paths if p not in existing and os.path.isfile(p)]
        if missing:
            with ThreadPoolExecutor(max_workers=6) as pool:
                new_items = list(pool.map(probe_track, missing))
            with self._connect() as conn:
                for t in new_items:
                    conn.execute(
                        """
                        INSERT OR IGNORE INTO tracks (
                            path, filename, folder, title, artist, album, track_num, genre, year,
                            duration, bitrate, samplerate, codec, size_bytes, mtime, date_added,
                            play_count, last_played, favorite
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0.0, 0)
                        """,
                        (
                            t.path, t.filename, t.folder, t.title, t.artist, t.album, t.track_num,
                            t.genre, t.year, t.duration, t.bitrate, t.samplerate, t.codec,
                            t.size_bytes, t.mtime, t.date_added,
                        ),
                    )
                conn.commit()
        return self.load_all_tracks()

    def mark_played(self, track_path: str) -> None:
        with self._connect() as conn:
            conn.execute(
                "UPDATE tracks SET play_count = play_count + 1, last_played = ? WHERE path = ?",
                (time.time(), track_path),
            )
            conn.commit()

    def set_favorite(self, track_path: str, fav: bool) -> None:
        with self._connect() as conn:
            conn.execute("UPDATE tracks SET favorite = ? WHERE path = ?", (1 if fav else 0, track_path))
            conn.commit()

    def load_playlists(self) -> list[Playlist]:
        if self.playlists_path.is_file():
            try:
                raw = json.loads(self.playlists_path.read_text(encoding="utf-8"))
                pls: list[Playlist] = []
                for item in raw:
                    if not isinstance(item, dict):
                        continue
                    kind = item.get("kind") or "offline"
                    pls.append(
                        Playlist(
                            id=str(item.get("id") or self.new_playlist_id()),
                            name=str(item.get("name") or "Playlist"),
                            track_paths=list(item.get("track_paths") or []),
                            locked=bool(item.get("locked", False)),
                            open_in_tab=bool(item.get("open_in_tab", True)),
                            created_at=float(item.get("created_at") or time.time()),
                            kind="online" if kind == "online" else "offline",
                        )
                    )
                if pls:
                    return pls
            except Exception:
                pass
        return []

    def save_playlists(self, playlists: list[Playlist]) -> None:
        data = [asdict(p) for p in playlists]
        tmp = self.playlists_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, indent=2), encoding="utf-8")
        tmp.replace(self.playlists_path)

    def load_config(self) -> dict[str, Any]:
        if self.config_path.is_file():
            try:
                return json.loads(self.config_path.read_text(encoding="utf-8"))
            except Exception:
                pass
        return {}

    def save_config(self, cfg: dict[str, Any]) -> None:
        tmp = self.config_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
        tmp.replace(self.config_path)

    @staticmethod
    def new_playlist_id() -> str:
        return f"pl_{uuid.uuid4().hex[:8]}"

    @staticmethod
    def _row_to_track(r: sqlite3.Row) -> TrackInfo:
        return TrackInfo(
            path=r["path"],
            filename=r["filename"],
            folder=r["folder"],
            title=r["title"],
            artist=r["artist"],
            album=r["album"],
            track_num=r["track_num"],
            genre=r["genre"],
            year=r["year"],
            duration=float(r["duration"] or 0.0),
            bitrate=int(r["bitrate"] or 0),
            samplerate=int(r["samplerate"] or 0),
            codec=r["codec"],
            size_bytes=int(r["size_bytes"] or 0),
            mtime=float(r["mtime"] or 0.0),
            date_added=float(r["date_added"] or 0.0),
            play_count=int(r["play_count"] or 0),
            last_played=float(r["last_played"] or 0.0),
            favorite=bool(r["favorite"]),
            source_kind=str(r["source_kind"] or "local"),
            source_url=str(r["source_url"] or ""),
            artwork_url=str(r["artwork_url"] or ""),
        )
