"""Optional port 19122 HTTP compatibility server for external controllers and MPRIS bridges."""

from __future__ import annotations

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Callable
from urllib.parse import parse_qs, urlparse


class AimpHttpBridge:
    """Exposes AIMP Web Control endpoints on 127.0.0.1:19122 if port is available."""

    def __init__(
        self,
        get_status: Callable[[], dict[str, Any]],
        get_tracks: Callable[[int], list[dict[str, Any]]],
        dispatch_action: Callable[[str, dict[str, Any]], None],
        port: int = 19122,
    ) -> None:
        self._get_status = get_status
        self._get_tracks = get_tracks
        self._dispatch = dispatch_action
        self._port = port
        self._server: ThreadingHTTPServer | None = None
        self._thread: threading.Thread | None = None

    def start(self) -> bool:
        bridge = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: Any) -> None:
                return

            def _send_json(self, code: int, payload: Any) -> None:
                raw = json.dumps(payload).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def do_GET(self) -> None:
                parsed = urlparse(self.path)
                path = parsed.path.rstrip("/")
                if path == "/api/player/status":
                    self._send_json(200, bridge._get_status())
                    return
                if path == "/api/player/speed":
                    st = bridge._get_status()
                    self._send_json(200, {"speed": st.get("speed", 1.0)})
                    return
                if path.startswith("/api/playlists/") and path.endswith("/tracks"):
                    parts = path.split("/")
                    try:
                        pl_id = int(parts[3])
                    except (IndexError, ValueError):
                        pl_id = 0
                    tracks = bridge._get_tracks(pl_id)
                    self._send_json(200, {"tracks": tracks})
                    return
                self._send_json(404, {"error": "not_found"})

            def do_POST(self) -> None:
                parsed = urlparse(self.path)
                path = parsed.path.rstrip("/")
                qs = parse_qs(parsed.query)

                if path in ("/api/player/play", "/api/player/pause", "/api/player/stop",
                            "/api/player/next", "/api/player/prev", "/api/player/shuffle",
                            "/api/player/repeat"):
                    action = path.rsplit("/", 1)[-1]
                    bridge._dispatch(action, {})
                    self._send_json(200, {"ok": True})
                    return
                if path == "/api/player/position":
                    pos = float((qs.get("position") or ["0"])[0])
                    bridge._dispatch("seek", {"position": pos})
                    self._send_json(200, {"ok": True})
                    return
                if path == "/api/player/volume":
                    vol = int(float((qs.get("volume") or ["80"])[0]))
                    bridge._dispatch("volume", {"volume": vol})
                    self._send_json(200, {"ok": True})
                    return
                if path == "/api/player/speed":
                    spd = float((qs.get("speed") or ["1.0"])[0])
                    bridge._dispatch("speed", {"speed": spd})
                    self._send_json(200, {"ok": True})
                    return
                if path.startswith("/api/playlists/") and path.endswith("/play"):
                    parts = path.split("/")
                    try:
                        pl_id = int(parts[3])
                        tr_id = int(parts[5])
                        bridge._dispatch("play_track", {"playlist_id": pl_id, "track_id": tr_id})
                        self._send_json(200, {"ok": True})
                        return
                    except (IndexError, ValueError):
                        pass
                if path.startswith("/api/playlists/") and path.endswith("/select"):
                    self._send_json(200, {"ok": True})
                    return

                self._send_json(404, {"error": "not_found"})

        try:
            ThreadingHTTPServer.allow_reuse_address = True
            self._server = ThreadingHTTPServer(("127.0.0.1", self._port), Handler)
        except OSError:
            # Another process owns 19122; run standalone cleanly
            self._server = None
            return False

        self._thread = threading.Thread(target=self._server.serve_forever, daemon=True)
        self._thread.start()
        return True

    def stop(self) -> None:
        if self._server:
            try:
                self._server.shutdown()
                self._server.server_close()
            except Exception:
                pass
            self._server = None
