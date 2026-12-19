"""Main window for Elio in an obsidian monochrome style."""

from __future__ import annotations

import os
import random
import subprocess
import threading
import time
from pathlib import Path
from typing import Any

from PySide6.QtCore import QEasingCurve, QEvent, QObject, QPoint, QPropertyAnimation, QRectF, QSize, Qt, QTimer, Signal
from PySide6.QtGui import QAction, QColor, QIcon, QKeySequence, QMouseEvent, QPainter, QPixmap, QShortcut
from PySide6.QtWidgets import (
    QAbstractItemView,
    QComboBox,
    QDialog,
    QFileDialog,
    QFrame,
    QHBoxLayout,
    QHeaderView,
    QInputDialog,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMainWindow,
    QMenu,
    QMessageBox,
    QPlainTextEdit,
    QProgressBar,
    QPushButton,
    QScrollArea,
    QSlider,
    QSplitter,
    QStackedWidget,
    QTabBar,
    QTabWidget,
    QTableWidget,
    QTableWidgetItem,
    QTreeWidget,
    QTreeWidgetItem,
    QVBoxLayout,
    QWidget,
)

from http_api import AimpHttpBridge
from library import (
    AUDIO_EXTS,
    LibraryStore,
    Playlist,
    TrackInfo,
    cache_album_art_bytes,
    export_m3u8,
    extract_album_art,
    extract_waveform,
    fetch_lyrics_via_bridge,
    format_duration,
    is_online_uri,
    parse_aimppl4,
    parse_m3u,
)
from mpv_engine import DspState, MpvEngine
from online_music import (
    OnlineTrack,
    browse_genre,
    download_track_to_music,
    fetch_remote_bytes,
    invalidate_stream_cache,
    resolve_stream_url,
    search_music,
)
from sound_effects_dialog import ResettableSlider, SoundEffectsDialog
from animations import (
    DraggerTopBar,
    MacTrafficLights,
    RoundedArtWidget,
    ShellGlassFrame,
    SpringPlayButton,
    animate_pane_visibility,
    fade_in_widget,
    make_ambient_glow_pixmap,
    smooth_scroll_to,
)
from audio_fft import PipeWireFftAnalyzer
from stage_view import AppleMusicStageView
from theme import Obsidian, mono_font, qcolor


class _BgInvoker(QObject):
    """Marshals background thread callbacks cleanly onto the Qt main thread."""

    call = Signal(object)

    def __init__(self) -> None:
        super().__init__()
        self.call.connect(lambda fn: fn())


class MiniSpectrumWidget(QWidget):
    """Minimal monochrome animated level bar supporting live PipeWire FFT and smooth sine fallback."""

    def __init__(self, bar_count: int = 24, height: int = 14, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setFixedHeight(height)
        self._active = False
        self._phase = 0.0
        self._bars = [0.08] * bar_count

    def set_playing(self, playing: bool) -> None:
        self._active = playing
        self.update()

    def tick(self, speed: float = 1.0, live_bands: list[float] | None = None) -> None:
        if not self._active:
            settled = True
            for i, cur in enumerate(self._bars):
                nxt = cur + (0.08 - cur) * 0.28
                if abs(nxt - 0.08) > 0.008:
                    settled = False
                self._bars[i] = nxt if abs(nxt - 0.08) > 0.008 else 0.08
            if not settled:
                self.update()
            return

        n = len(self._bars)
        if live_bands:
            m = len(live_bands)
            for i in range(n):
                src_idx = min(m - 1, int((i / max(1, n)) * m))
                target = max(0.08, min(1.0, live_bands[src_idx]))
                self._bars[i] += (target - self._bars[i]) * 0.55
            self.update()
            return

        self._phase += 0.14 * max(0.5, min(2.5, speed))
        import math
        for i in range(n):
            target = 0.22 + 0.62 * abs(math.sin(self._phase + i * 0.42) * math.cos(self._phase * 0.5 + i * 0.17))
            target = min(1.0, max(0.1, target))
            self._bars[i] += (target - self._bars[i]) * 0.38
        self.update()

    def paintEvent(self, _ev) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        p.setPen(Qt.PenStyle.NoPen)
        w = self.width()
        h = self.height()
        n = len(self._bars)
        gap = 2 if n <= 24 else 3
        bw = max(2, (w - (n - 1) * gap) // n)
        total_w = n * bw + (n - 1) * gap
        start_x = max(0, (w - total_w) // 2)
        for i, val in enumerate(self._bars):
            x = start_x + i * (bw + gap)
            bh = max(2.0, val * (h - 2))
            col = Obsidian.TEXT_BRIGHT if (self._active and val > 0.65) else (Obsidian.TEXT_SECONDARY if self._active else Obsidian.TEXT_DISABLED)
            p.setBrush(qcolor(col))
            p.drawRoundedRect(QRectF(x, h - bh - 1, bw, bh), 1.4, 1.4)
        p.end()


class WaveformSeekBar(QWidget):
    """AIMP-style mirrored waveform seekbar with top-left/top-right timestamps and click-to-jump."""

    seekRequested = Signal(float)  # 0.0 .. 1.0
    scrubStarted = Signal()
    scrubMoved = Signal(float)
    scrubEnded = Signal(float)

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setMinimumHeight(54)
        self.setMaximumHeight(58)
        self.setMouseTracking(True)
        self.setCursor(Qt.CursorShape.PointingHandCursor)

        self._peaks: list[float] = []
        self._progress: float = 0.0
        self._pos_sec: float = 0.0
        self._dur_sec: float = 0.0
        self._dragging: bool = False
        self._hover_frac: float | None = None
        self._ab_a_frac: float | None = None
        self._ab_b_frac: float | None = None

    def set_peaks(self, peaks: list[float]) -> None:
        self._peaks = list(peaks)
        self.update()

    def set_time(self, pos_sec: float, dur_sec: float) -> None:
        self._pos_sec = max(0.0, pos_sec)
        self._dur_sec = max(0.0, dur_sec)
        if not self._dragging:
            self._progress = max(0.0, min(1.0, pos_sec / dur_sec)) if dur_sec > 0 else 0.0
        self.update()

    def set_ab_markers(self, a_sec: float | None, b_sec: float | None) -> None:
        if self._dur_sec > 0:
            self._ab_a_frac = max(0.0, min(1.0, a_sec / self._dur_sec)) if a_sec is not None else None
            self._ab_b_frac = max(0.0, min(1.0, b_sec / self._dur_sec)) if b_sec is not None else None
        else:
            self._ab_a_frac = None
            self._ab_b_frac = None
        self.update()

    def _frac_from_x(self, x: float) -> float:
        w = max(1, self.width() - 8)
        return max(0.0, min(1.0, (x - 4.0) / w))

    def mousePressEvent(self, ev: QMouseEvent) -> None:
        if ev.button() == Qt.MouseButton.LeftButton:
            self._dragging = True
            self._progress = self._frac_from_x(ev.position().x())
            self.scrubStarted.emit()
            self.scrubMoved.emit(self._progress)
            self.update()
            ev.accept()
            return
        super().mousePressEvent(ev)

    def mouseMoveEvent(self, ev: QMouseEvent) -> None:
        frac = self._frac_from_x(ev.position().x())
        self._hover_frac = frac
        if self._dragging:
            self._progress = frac
            self.scrubMoved.emit(frac)
        self.update()
        super().mouseMoveEvent(ev)

    def mouseReleaseEvent(self, ev: QMouseEvent) -> None:
        if ev.button() == Qt.MouseButton.LeftButton and self._dragging:
            self._dragging = False
            frac = self._frac_from_x(ev.position().x())
            self._progress = frac
            self.scrubEnded.emit(frac)
            self.seekRequested.emit(frac)
            self.update()
            ev.accept()
            return
        super().mouseReleaseEvent(ev)

    def leaveEvent(self, ev) -> None:
        self._hover_frac = None
        self.update()
        super().leaveEvent(ev)

    def paintEvent(self, _ev) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        w = self.width()
        h = self.height()

        pad_x = 6
        top_row_h = 18
        wave_y = top_row_h + 2
        wave_h = max(16, h - wave_y - 4)
        wave_w = max(10, w - pad_x * 2)
        mid_y = wave_y + wave_h // 2

        # Top timestamps: elapsed on left, hover preview pill near mouse, total duration on right
        p.setFont(mono_font(9))
        disp_pos = (self._progress * self._dur_sec) if self._dragging and self._dur_sec > 0 else self._pos_sec
        pos_txt = format_duration(disp_pos)
        dur_txt = format_duration(self._dur_sec)

        p.setPen(qcolor(Obsidian.TEXT_BRIGHT if self._dur_sec > 0 else Obsidian.TEXT_MUTED))
        p.drawText(pad_x, 12, pos_txt)

        p.setPen(qcolor(Obsidian.TEXT_SECONDARY if self._dur_sec > 0 else Obsidian.TEXT_MUTED))
        fm = p.fontMetrics()
        dur_w = fm.horizontalAdvance(dur_txt)
        p.drawText(w - pad_x - dur_w, 12, dur_txt)

        if self._hover_frac is not None and self._dur_sec > 0:
            hov_txt = format_duration(self._hover_frac * self._dur_sec)
            hw = fm.horizontalAdvance(hov_txt)
            hx = int(pad_x + self._hover_frac * wave_w - hw / 2)
            hx = max(pad_x + fm.horizontalAdvance(pos_txt) + 12, min(w - pad_x - dur_w - hw - 12, hx))
            pill = QRectF(hx - 5, 1.5, hw + 10, 14)
            p.setPen(QColor(255, 255, 255, 36))
            p.setBrush(QColor(24, 24, 24, 225))
            p.drawRoundedRect(pill, 4.0, 4.0)
            p.setPen(qcolor(Obsidian.TEXT_BRIGHT))
            p.drawText(hx, 12, hov_txt)

        # Center horizontal hairline
        play_x = pad_x + int(round(self._progress * wave_w))
        p.fillRect(pad_x, mid_y, max(0, play_x - pad_x), 1, qcolor(Obsidian.TEXT_BRIGHT))
        p.fillRect(play_x, mid_y, max(0, (pad_x + wave_w) - play_x), 1, QColor(255, 255, 255, 35))

        # Waveform bars (mirrored vertically with rounded macOS caps)
        peaks = self._peaks
        bar_step = 3
        n_bars = max(1, wave_w // bar_step)
        max_half = max(3, (wave_h // 2) - 1)

        p.setPen(Qt.PenStyle.NoPen)
        if peaks:
            pn = len(peaks)
            for i in range(n_bars):
                x = pad_x + i * bar_step
                idx = min(pn - 1, int((i / max(1, n_bars)) * pn))
                amp = peaks[idx]
                bh = max(1.5, amp * max_half)
                played = x <= play_x
                col = QColor(255, 255, 255, 235) if played else QColor(255, 255, 255, 68)
                p.setBrush(col)
                p.drawRoundedRect(QRectF(x, mid_y - bh, 1.6, bh * 2.0 + 1.0), 0.8, 0.8)
        else:
            for i in range(0, wave_w, 3):
                x = pad_x + i
                played = x <= play_x
                p.setBrush(QColor(255, 255, 255, 220 if played else 40))
                p.drawRoundedRect(QRectF(x, mid_y - 1.0, 1.5, 2.5), 0.75, 0.75)

        # A-B loop indicators
        if self._ab_a_frac is not None:
            ax = pad_x + int(round(self._ab_a_frac * wave_w))
            p.setBrush(qcolor(Obsidian.TEXT_BRIGHT))
            p.drawRoundedRect(QRectF(ax, wave_y, 2.0, wave_h), 1.0, 1.0)
        if self._ab_b_frac is not None:
            bx = pad_x + int(round(self._ab_b_frac * wave_w))
            p.setBrush(qcolor(Obsidian.TEXT_BRIGHT))
            p.drawRoundedRect(QRectF(bx, wave_y, 2.0, wave_h), 1.0, 1.0)

        # Hover vertical cursor
        if self._hover_frac is not None:
            hx = pad_x + int(round(self._hover_frac * wave_w))
            p.setBrush(QColor(255, 255, 255, 95))
            p.drawRoundedRect(QRectF(hx, wave_y, 1.5, wave_h), 0.75, 0.75)

        # Playhead vertical cursor with subtle halo
        if self._dur_sec > 0:
            px = max(pad_x, min(pad_x + wave_w - 2, play_x))
            p.setBrush(QColor(255, 255, 255, 45))
            p.drawRoundedRect(QRectF(px - 2, wave_y, 6.0, wave_h), 3.0, 3.0)
            p.setBrush(qcolor(Obsidian.TEXT_BRIGHT))
            p.drawRoundedRect(QRectF(px, wave_y, 2.2, wave_h), 1.1, 1.1)

        p.end()


class AimpMainWindow(QMainWindow):
    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("Elio")
        self.resize(1260, 800)
        self.setMinimumSize(780, 520)

        self._invoker = _BgInvoker()
        self._store = LibraryStore()
        self._cfg = self._store.load_config()
        self._dsp = DspState.from_dict(self._cfg.get("dsp", {}))

        saved_vis = self._cfg.get("visuals") if isinstance(self._cfg.get("visuals"), dict) else {}
        self._visuals: dict[str, bool] = {
            "frosted_glass": bool(saved_vis.get("frosted_glass", True)),
            "frameless": bool(saved_vis.get("frameless", True)),
            "ambient_glow": bool(saved_vis.get("ambient_glow", True)),
            "live_fft": bool(saved_vis.get("live_fft", True)),
        }
        if self._visuals["frameless"]:
            self.setWindowFlags(self.windowFlags() | Qt.WindowType.FramelessWindowHint)
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground, True)

        self._engine = MpvEngine(self)
        self._engine.set_dsp(self._dsp)

        self._tracks_by_path: dict[str, TrackInfo] = {}
        self._all_tracks: list[TrackInfo] = []
        self._playlists: list[Playlist] = []
        self._library_folders: list[str] = self._cfg.get("library_folders") or []
        self._active_view_playlist_id: str = ""
        self._playing_playlist_id: str = ""
        self._current_track_path: str = ""
        self._queue: list[str] = []
        self._play_history: list[str] = []
        self._shuffle: bool = bool(self._cfg.get("shuffle", False))
        self._repeat_mode: str = str(self._cfg.get("repeat_mode", "all"))  # off, all, one
        self._ab_a: float | None = None
        self._ab_b: float | None = None
        self._is_scrubbing = False
        self._compact_mode = False
        self._normal_geo = None

        self._lyrics_data: dict[str, Any] = {"found": False, "synced": False, "lines": [], "plain": []}
        self._lyrics_offsets_ms: dict[str, int] = dict(self._cfg.get("lyrics_offsets_ms", {}))
        self._current_lyric_idx: int = -1
        self._lyrics_track_key: str = ""
        self._art_cache: dict[str, QPixmap] = {}
        self._glow_cache: dict[str, QPixmap] = {}
        self._wave_cache: dict[str, list[float]] = {}
        self._fft = PipeWireFftAnalyzer(num_bands=32)
        if self._visuals["live_fft"]:
            self._fft.start()
        self._play_req_id: int = 0
        self._last_stream_retry_uri: str = ""
        self._active_pm_kind: str = "offline"

        self._search_mode: str = "all"
        self._search_req_id: int = 0
        self._search_results: list[OnlineTrack] = []
        self._search_art_cache: dict[str, QPixmap] = {}
        self._active_downloads: int = 0
        self._download_lock = threading.Lock()

        self._sfx_dialog = SoundEffectsDialog(self._dsp, self)
        self._sfx_dialog.dspChanged.connect(self._on_dsp_changed)

        self._build_ui()
        self._bind_shortcuts()
        self._connect_engine_signals()

        self._load_initial_data()

        self._http_bridge = AimpHttpBridge(
            get_status=self._http_get_status,
            get_tracks=self._http_get_tracks,
            dispatch_action=self._http_dispatch_action,
            port=19122,
        )
        self._http_active = self._http_bridge.start()
        self._update_status_bar()

        self._tick_timer = QTimer(self)
        self._tick_timer.setInterval(33)
        self._tick_timer.timeout.connect(self._on_tick)
        self._tick_timer.start()

        # Restore last volume
        vol = int(self._cfg.get("volume", 80))
        self._engine.set_volume(vol)
        self.sl_volume.setValue(vol)
        self.lbl_vol.setText(f"{vol}%")

    # ── UI Construction ──────────────────────────────────────────

    def _build_ui(self) -> None:
        self._shell = ShellGlassFrame()
        self._shell.set_frosted(self._visuals["frosted_glass"])
        self._shell.set_frameless(self._visuals["frameless"])
        self._shell.set_ambient_enabled(self._visuals["ambient_glow"])
        self.setCentralWidget(self._shell)
        root = QVBoxLayout(self._shell)
        root.setContentsMargins(0, 0, 0, 0)
        root.setSpacing(0)

        # 1. Unified macOS Glass Top Bar
        self._top_bar = DraggerTopBar()
        self._top_bar.set_frameless(self._visuals["frameless"])
        self._top_bar.setObjectName("TopBar")
        self._top_bar.setFixedHeight(46)
        tb = QHBoxLayout(self._top_bar)
        tb.setContentsMargins(16, 6, 16, 6)
        tb.setSpacing(8)

        self._traffic_lights = MacTrafficLights()
        self._traffic_lights.closeClicked.connect(self.close)
        self._traffic_lights.minimizeClicked.connect(self.showMinimized)
        self._traffic_lights.maximizeClicked.connect(
            lambda: self.showNormal() if self.isMaximized() else self.showMaximized()
        )
        self._traffic_lights.setVisible(self._visuals["frameless"])
        tb.addWidget(self._traffic_lights)

        brand = QLabel("ELIO")
        brand.setFont(mono_font(11, bold=True))
        brand.setStyleSheet(f"color: {Obsidian.TEXT_BRIGHT}; letter-spacing: 1.5px;")
        tb.addWidget(brand)

        self.dot_status = QLabel("●")
        self.dot_status.setFont(mono_font(9))
        self.dot_status.setStyleSheet(f"color: {Obsidian.TEXT_DISABLED};")
        tb.addWidget(self.dot_status)

        self.lbl_state = QLabel("STOPPED")
        self.lbl_state.setObjectName("Muted")
        self.lbl_state.setFont(mono_font(10, bold=True))
        tb.addWidget(self.lbl_state)

        self.lbl_codec = QLabel("")
        self.lbl_codec.setObjectName("Secondary")
        self.lbl_codec.setFont(mono_font(9))
        tb.addWidget(self.lbl_codec)

        tb.addStretch(1)

        # Centered macOS Segmented Mode Switcher
        seg = QFrame()
        seg.setObjectName("SegPill")
        seg_l = QHBoxLayout(seg)
        seg_l.setContentsMargins(3, 3, 3, 3)
        seg_l.setSpacing(2)

        self.btn_mode_playlists = QPushButton("Playlists")
        self.btn_mode_playlists.setProperty("active", True)
        self.btn_mode_playlists.clicked.connect(lambda: self._set_discover_mode(False))
        seg_l.addWidget(self.btn_mode_playlists)

        self.btn_discover = QPushButton("⌕ Discover")
        self.btn_discover.setToolTip("Spotify-style online music search (Ctrl+K)")
        self.btn_discover.clicked.connect(lambda: self._set_discover_mode(True))
        seg_l.addWidget(self.btn_discover)

        self.btn_stage = QPushButton("Stage")
        self.btn_stage.setToolTip("Apple Music-style Now Playing & Synced Lyrics Stage (Ctrl+L)")
        self.btn_stage.clicked.connect(self._toggle_stage_mode)
        seg_l.addWidget(self.btn_stage)
        tb.addWidget(seg)

        tb.addStretch(1)

        self.btn_eq_toggle = QPushButton("EQ: OFF")
        self.btn_eq_toggle.setProperty("ghost", True)
        self.btn_eq_toggle.clicked.connect(self._toggle_eq_quick)
        tb.addWidget(self.btn_eq_toggle)

        self.btn_sfx = QPushButton("FX")
        self.btn_sfx.setToolTip("Sound Effects")
        self.btn_sfx.setProperty("ghost", True)
        self.btn_sfx.clicked.connect(lambda: self._sfx_dialog.show_tab(0))
        tb.addWidget(self.btn_sfx)

        self.btn_eq_open = QPushButton("Equalizer")
        self.btn_eq_open.setProperty("ghost", True)
        self.btn_eq_open.clicked.connect(lambda: self._sfx_dialog.show_tab(1))
        tb.addWidget(self.btn_eq_open)

        self.btn_visuals = QPushButton("Visuals ▾")
        self.btn_visuals.setToolTip("Toggle macOS glass, ambient glow, and live FFT features")
        self.btn_visuals.setProperty("ghost", True)
        self.btn_visuals.clicked.connect(self._show_visuals_menu)
        tb.addWidget(self.btn_visuals)

        self.btn_lib_toggle = QPushButton("Library")
        self.btn_lib_toggle.setProperty("ghost", True)
        self.btn_lib_toggle.setProperty("active", True)
        self.btn_lib_toggle.clicked.connect(self._toggle_left_pane)
        tb.addWidget(self.btn_lib_toggle)

        self.btn_drawer_toggle = QPushButton("Lyrics")
        self.btn_drawer_toggle.setToolTip("Toggle Lyrics / Queue Drawer")
        self.btn_drawer_toggle.setProperty("ghost", True)
        self.btn_drawer_toggle.setProperty("active", True)
        self.btn_drawer_toggle.clicked.connect(self._toggle_right_pane)
        tb.addWidget(self.btn_drawer_toggle)

        self.btn_compact = QPushButton("Compact")
        self.btn_compact.setProperty("ghost", True)
        self.btn_compact.clicked.connect(self._toggle_compact_mode)
        tb.addWidget(self.btn_compact)

        root.addWidget(self._top_bar)

        # Main inner padding container
        body = QWidget()
        body_l = QVBoxLayout(body)
        body_l.setContentsMargins(12, 10, 12, 10)
        body_l.setSpacing(10)
        root.addWidget(body, 1)

        # 2. Workspace Stack: 3-Pane AIMP Workspace vs Apple Music Stage Mode
        self.workspace_stack = QStackedWidget()

        self.main_splitter = QSplitter(Qt.Orientation.Horizontal)
        self.main_splitter.setHandleWidth(6)

        self.left_pane = self._build_left_pane()
        self.center_pane = self._build_center_pane()
        self.right_pane = self._build_right_pane()

        self.main_splitter.addWidget(self.left_pane)
        self.main_splitter.addWidget(self.center_pane)
        self.main_splitter.addWidget(self.right_pane)
        self.main_splitter.setStretchFactor(0, 2)
        self.main_splitter.setStretchFactor(1, 5)
        self.main_splitter.setStretchFactor(2, 2)
        self.main_splitter.setSizes([270, 670, 290])

        stage_spec = MiniSpectrumWidget(bar_count=32, height=34)
        self.stage_view = AppleMusicStageView(stage_spec)
        self.stage_view.exitRequested.connect(lambda: self._set_stage_mode(False))
        self.stage_view.lyricSeekRequested.connect(self._seek_from_lyric_sec)
        self.stage_view.offsetAdjustRequested.connect(self._adjust_lyric_offset)
        self.stage_view.offsetResetRequested.connect(self._reset_lyric_offset)
        self.stage_view.refreshLyricsRequested.connect(lambda: self._load_lyrics_for_current(force=True))
        self.stage_view.editLyricsRequested.connect(self._edit_lyrics_dialog)

        self.workspace_stack.addWidget(self.main_splitter)
        self.workspace_stack.addWidget(self.stage_view)
        body_l.addWidget(self.workspace_stack, 1)

        # 3. Floating Glass Player Deck
        deck = QFrame()
        deck.setObjectName("Card")
        dl = QVBoxLayout(deck)
        dl.setContentsMargins(14, 10, 14, 10)
        dl.setSpacing(8)

        # Upper deck row: Transport on left + AIMP-style Waveform Seekbar spanning full width
        wave_row = QHBoxLayout()
        wave_row.setSpacing(8)

        self.btn_prev = QPushButton("󰒮")
        self.btn_prev.setProperty("ghost", True)
        self.btn_prev.setFixedSize(34, 34)
        self.btn_prev.clicked.connect(self.play_previous)
        wave_row.addWidget(self.btn_prev)

        self.btn_stop = QPushButton("󰓛")
        self.btn_stop.setProperty("ghost", True)
        self.btn_stop.setFixedSize(34, 34)
        self.btn_stop.clicked.connect(self.stop_playback)
        wave_row.addWidget(self.btn_stop)

        self.btn_play = SpringPlayButton("󰐊")
        self.btn_play.clicked.connect(self.toggle_play_pause)
        wave_row.addWidget(self.btn_play)

        self.btn_next = QPushButton("󰒭")
        self.btn_next.setProperty("ghost", True)
        self.btn_next.setFixedSize(34, 34)
        self.btn_next.clicked.connect(self.play_next)
        wave_row.addWidget(self.btn_next)

        self.waveform_seek = WaveformSeekBar()
        self.waveform_seek.scrubStarted.connect(self._on_seek_start)
        self.waveform_seek.scrubMoved.connect(self._on_waveform_scrub_move)
        self.waveform_seek.scrubEnded.connect(self._on_waveform_seek_release)
        wave_row.addWidget(self.waveform_seek, 1)

        dl.addLayout(wave_row)

        # Lower deck row: Shuffle / Repeat / A-B / Fav + Volume + Speed (up to 3.00x)
        ctrl_row = QHBoxLayout()
        ctrl_row.setSpacing(4)

        self.btn_shuffle = QPushButton("󰒝 Shuffle")
        self.btn_shuffle.setProperty("ghost", True)
        self.btn_shuffle.clicked.connect(self._toggle_shuffle)
        ctrl_row.addWidget(self.btn_shuffle)

        self.btn_repeat = QPushButton("󰑖 Repeat: All")
        self.btn_repeat.setProperty("ghost", True)
        self.btn_repeat.clicked.connect(self._cycle_repeat)
        ctrl_row.addWidget(self.btn_repeat)

        self.btn_ab = QPushButton("A-B")
        self.btn_ab.setProperty("ghost", True)
        self.btn_ab.setToolTip("Set A / Set B / Clear Loop")
        self.btn_ab.clicked.connect(self._cycle_ab_loop)
        ctrl_row.addWidget(self.btn_ab)

        self.btn_fav = QPushButton("♡")
        self.btn_fav.setProperty("ghost", True)
        self.btn_fav.setFixedWidth(32)
        self.btn_fav.clicked.connect(self._toggle_current_favorite)
        ctrl_row.addWidget(self.btn_fav)

        self.btn_mute = QPushButton("VOL")
        self.btn_mute.setProperty("ghost", True)
        self.btn_mute.setFixedWidth(36)
        self.btn_mute.setStyleSheet("padding: 2px 4px; font-size: 9px;")
        self.btn_mute.clicked.connect(self._toggle_mute)
        ctrl_row.addWidget(self.btn_mute)

        self.sl_volume = ResettableSlider(Qt.Orientation.Horizontal, 80)
        self.sl_volume.setRange(0, 100)
        self.sl_volume.setValue(80)
        self.sl_volume.setFixedWidth(100)
        self.sl_volume.valueChanged.connect(self._on_volume_changed)
        self.sl_volume.resetRequested.connect(lambda: self.sl_volume.setValue(80))
        ctrl_row.addWidget(self.sl_volume)

        self.lbl_vol = QLabel("80%")
        self.lbl_vol.setObjectName("Secondary")
        self.lbl_vol.setFixedWidth(36)
        self.lbl_vol.setAlignment(Qt.AlignmentFlag.AlignCenter)
        ctrl_row.addWidget(self.lbl_vol)

        ctrl_row.addStretch(1)

        spd_lbl = QLabel("SPD")
        spd_lbl.setObjectName("Muted")
        spd_lbl.setFont(mono_font(9, bold=True))
        ctrl_row.addWidget(spd_lbl)

        self.sl_speed = ResettableSlider(Qt.Orientation.Horizontal, 100)
        self.sl_speed.setRange(25, 300)
        self.sl_speed.setValue(100)
        self.sl_speed.setFixedWidth(110)
        self.sl_speed.valueChanged.connect(self._on_deck_speed_changed)
        self.sl_speed.resetRequested.connect(lambda: self._set_speed(1.0))
        ctrl_row.addWidget(self.sl_speed)

        self.btn_speed_val = QPushButton("1.00x")
        self.btn_speed_val.setProperty("ghost", True)
        self.btn_speed_val.setFixedWidth(56)
        self.btn_speed_val.setToolTip("Click to reset to 1.00x, right-click for presets")
        self.btn_speed_val.clicked.connect(lambda: self._set_speed(1.0))
        self.btn_speed_val.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.btn_speed_val.customContextMenuRequested.connect(self._show_speed_menu)
        ctrl_row.addWidget(self.btn_speed_val)

        # Quick speed preset ghost chips (up to 3.00x!)
        self._speed_preset_btns: list[tuple[float, QPushButton]] = []
        for preset in (0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0):
            b = QPushButton(f"{preset:.2f}x")
            b.setProperty("ghost", True)
            b.setStyleSheet("padding: 3px 6px; font-size: 10px;")
            b.clicked.connect(lambda _=False, sp=preset: self._set_speed(sp))
            ctrl_row.addWidget(b)
            self._speed_preset_btns.append((preset, b))

        dl.addLayout(ctrl_row)
        body_l.addWidget(deck)

        # 4. Status Bar
        status_bar = QFrame()
        status_bar.setObjectName("StatusBar")
        status_bar.setFixedHeight(24)
        sb = QHBoxLayout(status_bar)
        sb.setContentsMargins(12, 2, 12, 2)
        sb.setSpacing(12)

        self.lbl_status_left = QLabel("Ready")
        self.lbl_status_left.setObjectName("Secondary")
        self.lbl_status_left.setFont(mono_font(9))
        sb.addWidget(self.lbl_status_left)

        sb.addStretch(1)

        self.lbl_status_dsp = QLabel("")
        self.lbl_status_dsp.setObjectName("Muted")
        self.lbl_status_dsp.setFont(mono_font(9))
        sb.addWidget(self.lbl_status_dsp)

        root.addWidget(status_bar)

    def _build_left_pane(self) -> QWidget:
        panel = QFrame()
        panel.setObjectName("CardDark")
        l = QVBoxLayout(panel)
        l.setContentsMargins(10, 10, 10, 10)
        l.setSpacing(8)

        # Hero Now Playing Card at top of left sidebar
        np_card = QFrame()
        np_card.setObjectName("Card")
        np_l = QVBoxLayout(np_card)
        np_l.setContentsMargins(10, 10, 10, 10)
        np_l.setSpacing(8)

        np_top = QHBoxLayout()
        np_top.setSpacing(12)
        self.lbl_art = RoundedArtWidget(size=74, radius=12)
        np_top.addWidget(self.lbl_art)

        meta_col = QVBoxLayout()
        meta_col.setSpacing(3)
        self.lbl_title = QLabel("No Track Loaded")
        self.lbl_title.setFont(mono_font(11, bold=True))
        self.lbl_title.setStyleSheet(f"color: {Obsidian.TEXT_BRIGHT};")
        self.lbl_title.setWordWrap(True)
        meta_col.addWidget(self.lbl_title)

        self.lbl_artist = QLabel("Elio — Obsidian")
        self.lbl_artist.setObjectName("Secondary")
        self.lbl_artist.setFont(mono_font(9))
        meta_col.addWidget(self.lbl_artist)

        self.spectrum = MiniSpectrumWidget(bar_count=24, height=16)
        meta_col.addWidget(self.spectrum)
        np_top.addLayout(meta_col, 1)
        np_l.addLayout(np_top)

        self.lyric_strip_btn = QPushButton("♪  No active lyrics")
        self.lyric_strip_btn.setStyleSheet(
            f"text-align: left; background-color: rgba(255, 255, 255, 10); border: none; "
            f"color: {Obsidian.TEXT_SECONDARY}; padding: 5px 8px; border-radius: 7px; font-size: 10px;"
        )
        self.lyric_strip_btn.clicked.connect(self._open_lyrics_drawer)
        np_l.addWidget(self.lyric_strip_btn)
        l.addWidget(np_card)

        vsplit = QSplitter(Qt.Orientation.Vertical)
        vsplit.setHandleWidth(4)

        # Top: Music Library Tree
        lib_box = QWidget()
        lib_l = QVBoxLayout(lib_box)
        lib_l.setContentsMargins(0, 0, 0, 0)
        lib_l.setSpacing(4)

        lh = QHBoxLayout()
        lh_lbl = QLabel("MUSIC LIBRARY")
        lh_lbl.setFont(mono_font(9, bold=True))
        lh_lbl.setObjectName("Secondary")
        lh.addWidget(lh_lbl)
        lh.addStretch(1)
        btn_add_dir = QPushButton("+Dir")
        btn_add_dir.setProperty("ghost", True)
        btn_add_dir.setStyleSheet("padding: 2px 6px; font-size: 9px;")
        btn_add_dir.clicked.connect(self._add_library_folder)
        lh.addWidget(btn_add_dir)
        btn_scan = QPushButton("Scan")
        btn_scan.setProperty("ghost", True)
        btn_scan.setStyleSheet("padding: 2px 6px; font-size: 9px;")
        btn_scan.clicked.connect(self._rescan_library_async)
        lh.addWidget(btn_scan)
        lib_l.addLayout(lh)

        self.lib_tree = QTreeWidget()
        self.lib_tree.setHeaderHidden(True)
        self.lib_tree.itemClicked.connect(self._on_library_item_clicked)
        self.lib_tree.itemDoubleClicked.connect(self._on_library_item_double_clicked)
        self.lib_tree.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.lib_tree.customContextMenuRequested.connect(self._on_library_context_menu)
        lib_l.addWidget(self.lib_tree, 1)
        vsplit.addWidget(lib_box)

        # Bottom: Two-Part Playlist Manager (Offline vs Online)
        pm_box = QWidget()
        pm_l = QVBoxLayout(pm_box)
        pm_l.setContentsMargins(0, 0, 0, 0)
        pm_l.setSpacing(4)

        pm_split = QSplitter(Qt.Orientation.Vertical)
        pm_split.setHandleWidth(4)

        # Part 1: Offline Playlists
        off_w = QWidget()
        off_l = QVBoxLayout(off_w)
        off_l.setContentsMargins(0, 0, 0, 0)
        off_l.setSpacing(3)

        off_hdr = QHBoxLayout()
        off_lbl = QLabel("OFFLINE PLAYLISTS")
        off_lbl.setFont(mono_font(9, bold=True))
        off_lbl.setObjectName("Secondary")
        off_hdr.addWidget(off_lbl)
        off_hdr.addStretch(1)
        for txt, tip, fn in [
            ("+", "New Offline Playlist", lambda: self._create_playlist_dialog("offline")),
            ("Imp", "Import .aimppl4 / .m3u / .m3u8", self._import_playlist_dialog),
            ("Exp", "Export active playlist to .m3u8", self._export_active_playlist),
        ]:
            b = QPushButton(txt)
            b.setProperty("ghost", True)
            b.setToolTip(tip)
            b.setStyleSheet("padding: 2px 6px; font-size: 9px;")
            b.clicked.connect(fn)
            off_hdr.addWidget(b)
        off_l.addLayout(off_hdr)

        self.pm_offline_list = QListWidget()
        self.pm_offline_list.itemClicked.connect(lambda it: self._on_pm_item_clicked(it, "offline"))
        self.pm_offline_list.itemDoubleClicked.connect(lambda it: self._on_pm_item_double_clicked(it, "offline"))
        self.pm_offline_list.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.pm_offline_list.customContextMenuRequested.connect(lambda p: self._on_pm_context_menu(p, "offline"))
        off_l.addWidget(self.pm_offline_list, 1)
        pm_split.addWidget(off_w)

        # Part 2: Online Playlists
        on_w = QWidget()
        on_l = QVBoxLayout(on_w)
        on_l.setContentsMargins(0, 0, 0, 0)
        on_l.setSpacing(3)

        on_hdr = QHBoxLayout()
        on_lbl = QLabel("ONLINE PLAYLISTS")
        on_lbl.setFont(mono_font(9, bold=True))
        on_lbl.setObjectName("Secondary")
        on_hdr.addWidget(on_lbl)
        on_hdr.addStretch(1)
        for txt, tip, fn in [
            ("+", "New Online Playlist", lambda: self._create_playlist_dialog("online")),
            ("⌕", "Search Online Music (Ctrl+K)", lambda: self._set_discover_mode(True)),
        ]:
            b = QPushButton(txt)
            b.setProperty("ghost", True)
            b.setToolTip(tip)
            b.setStyleSheet("padding: 2px 6px; font-size: 9px;")
            b.clicked.connect(fn)
            on_hdr.addWidget(b)
        on_l.addLayout(on_hdr)

        self.pm_online_list = QListWidget()
        self.pm_online_list.itemClicked.connect(lambda it: self._on_pm_item_clicked(it, "online"))
        self.pm_online_list.itemDoubleClicked.connect(lambda it: self._on_pm_item_double_clicked(it, "online"))
        self.pm_online_list.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.pm_online_list.customContextMenuRequested.connect(lambda p: self._on_pm_context_menu(p, "online"))
        on_l.addWidget(self.pm_online_list, 1)
        pm_split.addWidget(on_w)
        pm_split.setSizes([160, 140])
        pm_l.addWidget(pm_split, 1)

        pm_foot = QHBoxLayout()
        pm_foot.setSpacing(4)
        for txt, fn in [
            ("Ren", self._rename_selected_pm_playlist),
            ("Dup", self._duplicate_selected_pm_playlist),
            ("Up", lambda: self._move_selected_pm_playlist(-1)),
            ("Dn", lambda: self._move_selected_pm_playlist(1)),
            ("Del", self._delete_selected_pm_playlist),
        ]:
            b = QPushButton(txt)
            b.setProperty("ghost", True)
            b.setStyleSheet("padding: 2px 6px; font-size: 9px;")
            b.clicked.connect(fn)
            pm_foot.addWidget(b)
        pm_l.addLayout(pm_foot)

        vsplit.addWidget(pm_box)
        vsplit.setSizes([280, 320])
        l.addWidget(vsplit, 1)
        return panel

    def _build_center_pane(self) -> QWidget:
        panel = QFrame()
        panel.setObjectName("CardDark")
        l = QVBoxLayout(panel)
        l.setContentsMargins(10, 10, 10, 10)
        l.setSpacing(8)

        # Playlist Tab Bar
        top_row = QHBoxLayout()
        top_row.setSpacing(6)

        self.pl_tabs = QTabBar()
        self.pl_tabs.setTabsClosable(True)
        self.pl_tabs.setMovable(True)
        self.pl_tabs.setExpanding(False)
        self.pl_tabs.currentChanged.connect(self._on_tab_changed)
        self.pl_tabs.tabCloseRequested.connect(self._on_tab_close_requested)
        self.pl_tabs.tabBarDoubleClicked.connect(self._on_tab_double_clicked)
        self.pl_tabs.tabMoved.connect(self._on_tab_moved)
        top_row.addWidget(self.pl_tabs, 1)

        btn_new_tab = QPushButton("+")
        btn_new_tab.setProperty("ghost", True)
        btn_new_tab.setFixedWidth(26)
        btn_new_tab.setToolTip("New Offline or Online Playlist (Ctrl+T)")
        btn_new_tab.clicked.connect(self._show_new_playlist_menu)
        top_row.addWidget(btn_new_tab)
        l.addLayout(top_row)

        self.center_stack = QStackedWidget()

        # Page 0: Playlist Track Table
        pl_page = QWidget()
        pl_l = QVBoxLayout(pl_page)
        pl_l.setContentsMargins(0, 0, 0, 0)
        pl_l.setSpacing(6)

        tools = QHBoxLayout()
        tools.setSpacing(6)

        self.txt_search = QLineEdit()
        self.txt_search.setPlaceholderText("Filter current playlist (title, artist, album, #)...")
        self.txt_search.textChanged.connect(self._refresh_playlist_table)
        tools.addWidget(self.txt_search, 1)

        self.cmb_sort = QComboBox()
        self.cmb_sort.addItems([
            "Sort...", "Title A-Z", "Artist", "Album", "Track #",
            "Year", "Duration", "Bitrate", "Randomize", "Reverse Order",
        ])
        self.cmb_sort.currentIndexChanged.connect(self._on_sort_selected)
        tools.addWidget(self.cmb_sort)

        self.btn_add_files = QPushButton("+Files")
        self.btn_add_files.setProperty("ghost", True)
        self.btn_add_files.clicked.connect(self._add_files_to_active_playlist)
        tools.addWidget(self.btn_add_files)

        self.btn_add_folder = QPushButton("+Folder")
        self.btn_add_folder.setProperty("ghost", True)
        self.btn_add_folder.clicked.connect(self._add_folder_to_active_playlist)
        tools.addWidget(self.btn_add_folder)

        self.btn_add_online_quick = QPushButton("+Search Online")
        self.btn_add_online_quick.setProperty("ghost", True)
        self.btn_add_online_quick.clicked.connect(lambda: self._set_discover_mode(True))
        tools.addWidget(self.btn_add_online_quick)

        btn_jump = QPushButton("Playing")
        btn_jump.setProperty("ghost", True)
        btn_jump.setToolTip("Jump to playing track (Ctrl+J)")
        btn_jump.clicked.connect(self._jump_to_playing_row)
        tools.addWidget(btn_jump)
        pl_l.addLayout(tools)

        cols = ["#", "Q", "Title", "Artist", "Album", "Trk", "Genre", "Year", "Folder", "Time", "Info"]
        self.table = QTableWidget(0, len(cols))
        self.table.setHorizontalHeaderLabels(cols)
        self.table.verticalHeader().setVisible(False)
        self.table.verticalHeader().setDefaultSectionSize(28)
        self.table.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        self.table.setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
        self.table.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        self.table.setAlternatingRowColors(True)
        self.table.setShowGrid(False)
        self.table.itemDoubleClicked.connect(self._on_table_double_clicked)
        self.table.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.table.customContextMenuRequested.connect(self._on_table_context_menu)

        hdr = self.table.horizontalHeader()
        hdr.setSectionResizeMode(QHeaderView.ResizeMode.Interactive)
        hdr.setStretchLastSection(False)
        widths = [38, 28, 230, 150, 130, 38, 80, 56, 100, 56, 86]
        for idx, w in enumerate(widths):
            self.table.setColumnWidth(idx, w)

        pl_l.addWidget(self.table, 1)
        self.center_stack.addWidget(pl_page)

        # Page 1: Spotify-Style Online Search & Discover
        self.center_stack.addWidget(self._build_discover_page())
        l.addWidget(self.center_stack, 1)
        return panel

    def _build_discover_page(self) -> QWidget:
        page = QWidget()
        dl = QVBoxLayout(page)
        dl.setContentsMargins(2, 2, 2, 2)
        dl.setSpacing(6)

        # Search bar + target playlists
        bar = QHBoxLayout()
        bar.setSpacing(6)
        self.txt_online_search = QLineEdit()
        self.txt_online_search.setPlaceholderText("Search Spotify-style across any genre, artist, remix, cover, or track...")
        self.txt_online_search.returnPressed.connect(self._run_online_search)
        bar.addWidget(self.txt_online_search, 1)

        self.btn_online_go = QPushButton("Search")
        self.btn_online_go.setProperty("active", True)
        self.btn_online_go.clicked.connect(self._run_online_search)
        bar.addWidget(self.btn_online_go)
        dl.addLayout(bar)

        # Source selector + target dropdowns
        meta_row = QHBoxLayout()
        meta_row.setSpacing(6)

        self._source_btns: list[tuple[str, QPushButton]] = []
        for mode_id, label in [
            ("all", "All"),
            ("ytm", "YTM Songs"),
            ("yt", "YouTube"),
            ("sc", "SoundCloud"),
            ("catalog", "Catalog"),
        ]:
            b = QPushButton(label)
            b.setStyleSheet("padding: 3px 8px; font-size: 10px;")
            b.setProperty("active", mode_id == self._search_mode)
            b.clicked.connect(lambda _=False, m=mode_id: self._set_search_mode(m))
            meta_row.addWidget(b)
            self._source_btns.append((mode_id, b))

        meta_row.addStretch(1)

        lbl_on = QLabel("Online:")
        lbl_on.setObjectName("Muted")
        lbl_on.setFont(mono_font(9))
        meta_row.addWidget(lbl_on)
        self.cmb_online_target = QComboBox()
        self.cmb_online_target.setMinimumWidth(115)
        meta_row.addWidget(self.cmb_online_target)

        lbl_off = QLabel("Offline:")
        lbl_off.setObjectName("Muted")
        lbl_off.setFont(mono_font(9))
        meta_row.addWidget(lbl_off)
        self.cmb_offline_target = QComboBox()
        self.cmb_offline_target.setMinimumWidth(115)
        meta_row.addWidget(self.cmb_offline_target)
        dl.addLayout(meta_row)

        # Genre / Taste Browse Strip (horizontal scroll)
        genre_scroll = QScrollArea()
        genre_scroll.setWidgetResizable(True)
        genre_scroll.setFixedHeight(32)
        genre_scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        genre_scroll.setVerticalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        genre_scroll.setFrameShape(QFrame.Shape.NoFrame)

        gw = QWidget()
        gl = QHBoxLayout(gw)
        gl.setContentsMargins(0, 0, 0, 0)
        gl.setSpacing(4)
        genres = [
            "Trending", "Metalcore", "Deathcore", "Hip-Hop", "Witch House",
            "Phonk", "Electronic", "Rock", "Pop", "Persian", "Classical",
            "Jazz", "Lo-Fi", "Anime OST", "Slowed Reverb",
        ]
        for g in genres:
            gb = QPushButton(g)
            gb.setProperty("ghost", True)
            gb.setStyleSheet("padding: 3px 9px; font-size: 9px;")
            gb.clicked.connect(lambda _=False, tag=g: self._browse_genre_tag(tag))
            gl.addWidget(gb)
        gl.addStretch(1)
        genre_scroll.setWidget(gw)
        dl.addWidget(genre_scroll)

        # Status + Download Progress Row
        stat_row = QHBoxLayout()
        stat_row.setSpacing(8)
        self.lbl_search_status = QLabel("Search any song or pick a genre above")
        self.lbl_search_status.setObjectName("Secondary")
        self.lbl_search_status.setFont(mono_font(9))
        stat_row.addWidget(self.lbl_search_status, 1)

        self.dl_progress = QProgressBar()
        self.dl_progress.setFixedWidth(180)
        self.dl_progress.setFixedHeight(12)
        self.dl_progress.setTextVisible(True)
        self.dl_progress.setStyleSheet(
            f"QProgressBar {{ background: {Obsidian.BG_INPUT}; border: 1px solid {Obsidian.BORDER_BASE}; "
            f"border-radius: 3px; font-size: 8px; color: {Obsidian.TEXT_BRIGHT}; text-align: center; }} "
            f"QProgressBar::chunk {{ background: {Obsidian.ACCENT_MUTED}; }}"
        )
        self.dl_progress.setVisible(False)
        stat_row.addWidget(self.dl_progress)
        dl.addLayout(stat_row)

        # Results Table
        scols = ["", "Title / Artist", "Album", "Src", "Time", "Add / Play"]
        self.search_table = QTableWidget(0, len(scols))
        self.search_table.setHorizontalHeaderLabels(scols)
        self.search_table.verticalHeader().setVisible(False)
        self.search_table.verticalHeader().setDefaultSectionSize(48)
        self.search_table.setIconSize(QSize(36, 36))
        self.search_table.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        self.search_table.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        self.search_table.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        self.search_table.setAlternatingRowColors(True)
        self.search_table.setShowGrid(False)
        self.search_table.itemDoubleClicked.connect(self._on_search_row_double_clicked)
        self.search_table.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.search_table.customContextMenuRequested.connect(self._on_search_context_menu)

        shdr = self.search_table.horizontalHeader()
        shdr.setStretchLastSection(False)
        shdr.setMinimumSectionSize(36)
        shdr.setSectionResizeMode(0, QHeaderView.ResizeMode.Fixed)
        shdr.setSectionResizeMode(1, QHeaderView.ResizeMode.Stretch)
        shdr.setSectionResizeMode(2, QHeaderView.ResizeMode.Interactive)
        shdr.setSectionResizeMode(3, QHeaderView.ResizeMode.Fixed)
        shdr.setSectionResizeMode(4, QHeaderView.ResizeMode.Fixed)
        shdr.setSectionResizeMode(5, QHeaderView.ResizeMode.Fixed)
        self.search_table.setColumnWidth(0, 46)
        self.search_table.setColumnWidth(2, 180)
        self.search_table.setColumnWidth(3, 56)
        self.search_table.setColumnWidth(4, 52)
        self.search_table.setColumnWidth(5, 220)

        dl.addWidget(self.search_table, 1)
        return page

    def _build_right_pane(self) -> QWidget:
        panel = QFrame()
        panel.setObjectName("CardDark")
        l = QVBoxLayout(panel)
        l.setContentsMargins(10, 10, 10, 10)
        l.setSpacing(6)

        self.right_tabs = QTabWidget()

        # Lyrics Tab
        lyr_w = QWidget()
        ll = QVBoxLayout(lyr_w)
        ll.setContentsMargins(2, 6, 2, 2)
        ll.setSpacing(6)

        lh1 = QHBoxLayout()
        self.lbl_lyr_status = QLabel("No Lyrics")
        self.lbl_lyr_status.setObjectName("Bright")
        self.lbl_lyr_status.setFont(mono_font(10, bold=True))
        lh1.addWidget(self.lbl_lyr_status, 1)

        btn_cur_lyr = QPushButton("Current")
        btn_cur_lyr.setProperty("ghost", True)
        btn_cur_lyr.setToolTip("Jump to current lyric line")
        btn_cur_lyr.clicked.connect(self._jump_to_current_lyric)
        lh1.addWidget(btn_cur_lyr)

        btn_ref_lyr = QPushButton("↻")
        btn_ref_lyr.setProperty("ghost", True)
        btn_ref_lyr.setFixedWidth(28)
        btn_ref_lyr.clicked.connect(lambda: self._load_lyrics_for_current(force=True))
        lh1.addWidget(btn_ref_lyr)
        ll.addLayout(lh1)

        lh2 = QHBoxLayout()
        lh2.setSpacing(4)
        for text, delta in [("-0.5s", -500), ("+0.5s", 500)]:
            b = QPushButton(text)
            b.setProperty("ghost", True)
            b.setStyleSheet("padding: 2px 6px; font-size: 9px;")
            b.clicked.connect(lambda _=False, d=delta: self._adjust_lyric_offset(d))
            lh2.addWidget(b)
        self.btn_lyr_offset = QPushButton("0.0s")
        self.btn_lyr_offset.setProperty("ghost", True)
        self.btn_lyr_offset.setStyleSheet("padding: 2px 6px; font-size: 9px;")
        self.btn_lyr_offset.clicked.connect(self._reset_lyric_offset)
        lh2.addWidget(self.btn_lyr_offset)
        lh2.addStretch(1)
        btn_edit_lyr = QPushButton("Edit .LRC")
        btn_edit_lyr.setProperty("ghost", True)
        btn_edit_lyr.setStyleSheet("padding: 2px 6px; font-size: 9px;")
        btn_edit_lyr.clicked.connect(self._edit_lyrics_dialog)
        lh2.addWidget(btn_edit_lyr)
        ll.addLayout(lh2)

        self.lyrics_list = QListWidget()
        self.lyrics_list.setWordWrap(True)
        self.lyrics_list.itemClicked.connect(self._on_lyric_clicked)
        ll.addWidget(self.lyrics_list, 1)
        self.right_tabs.addTab(lyr_w, "Lyrics")

        # Playback Queue Tab
        q_w = QWidget()
        ql = QVBoxLayout(q_w)
        ql.setContentsMargins(2, 6, 2, 2)
        ql.setSpacing(6)

        qh = QHBoxLayout()
        self.lbl_queue_title = QLabel("Queue (0)")
        self.lbl_queue_title.setObjectName("Bright")
        qh.addWidget(self.lbl_queue_title, 1)
        btn_q_clear = QPushButton("Clear")
        btn_q_clear.setProperty("ghost", True)
        btn_q_clear.clicked.connect(self._clear_queue)
        qh.addWidget(btn_q_clear)
        ql.addLayout(qh)

        self.queue_list = QListWidget()
        self.queue_list.itemDoubleClicked.connect(self._on_queue_double_clicked)
        ql.addWidget(self.queue_list, 1)

        qf = QHBoxLayout()
        for txt, fn in [
            ("Up", lambda: self._move_queue_item(-1)),
            ("Down", lambda: self._move_queue_item(1)),
            ("Remove", self._remove_queue_item),
        ]:
            b = QPushButton(txt)
            b.setProperty("ghost", True)
            b.clicked.connect(fn)
            qf.addWidget(b)
        ql.addLayout(qf)

        self.right_tabs.addTab(q_w, "Queue")
        self.right_tabs.currentChanged.connect(
            lambda _idx: fade_in_widget(self.right_tabs.currentWidget(), 170)
            if self.right_tabs.currentWidget() is not None
            else None
        )
        l.addWidget(self.right_tabs, 1)
        return panel

    def _bind_shortcuts(self) -> None:
        QShortcut(QKeySequence("Space"), self).activated.connect(self._space_toggle)
        QShortcut(QKeySequence("Ctrl+F"), self).activated.connect(lambda: self.txt_search.setFocus())
        QShortcut(QKeySequence("Ctrl+K"), self).activated.connect(lambda: self._set_discover_mode(True))
        QShortcut(QKeySequence("Ctrl+L"), self).activated.connect(self._toggle_stage_mode)
        QShortcut(QKeySequence("Ctrl+T"), self).activated.connect(self._show_new_playlist_menu)
        QShortcut(QKeySequence("Ctrl+J"), self).activated.connect(self._jump_to_playing_row)
        QShortcut(QKeySequence("Ctrl+E"), self).activated.connect(lambda: self._sfx_dialog.show_tab(1))
        QShortcut(QKeySequence("Ctrl+Right"), self).activated.connect(self.play_next)
        QShortcut(QKeySequence("Ctrl+Left"), self).activated.connect(self.play_previous)
        QShortcut(QKeySequence("Ctrl+Up"), self).activated.connect(lambda: self._set_speed(self._dsp.speed + 0.05))
        QShortcut(QKeySequence("Ctrl+Down"), self).activated.connect(lambda: self._set_speed(self._dsp.speed - 0.05))
        QShortcut(QKeySequence("Ctrl+N"), self).activated.connect(lambda: self._set_speed(1.0))
        QShortcut(QKeySequence("Delete"), self.table).activated.connect(self._remove_selected_tracks)
        QShortcut(QKeySequence("Alt+Up"), self.table).activated.connect(lambda: self._move_selected_tracks(-1))
        QShortcut(QKeySequence("Alt+Down"), self.table).activated.connect(lambda: self._move_selected_tracks(1))

    def _connect_engine_signals(self) -> None:
        self._engine.trackEnded.connect(self._on_engine_track_ended)
        self._engine.fileLoaded.connect(self._on_engine_file_loaded)
        self._engine.pauseChanged.connect(self._on_engine_pause_changed)
        self._engine.audioInfoChanged.connect(self._on_engine_audio_info)
        self._engine.errorOccurred.connect(self._on_engine_error)

    # ── Initial Data & Library Scanning ──────────────────────────

    def _load_initial_data(self) -> None:
        self._all_tracks = self._store.load_all_tracks()
        self._tracks_by_path = {t.path: t for t in self._all_tracks}
        self._playlists = self._store.load_playlists()

        if not self._playlists:
            local_paths = [t.path for t in self._all_tracks if t.source_kind != "online"]
            self._playlists = [
                Playlist(
                    id=self._store.new_playlist_id(),
                    name="Local files",
                    track_paths=local_paths,
                    kind="offline",
                )
            ]

        # Guarantee at least one offline and one online playlist exist
        changed = False
        if not any(p.kind == "offline" for p in self._playlists):
            local_paths = [t.path for t in self._all_tracks if t.source_kind != "online"]
            self._playlists.insert(0, Playlist(id=self._store.new_playlist_id(), name="Local files", track_paths=local_paths, kind="offline"))
            changed = True
        if not any(p.kind == "online" for p in self._playlists):
            self._playlists.append(Playlist(id=self._store.new_playlist_id(), name="Online Stream", track_paths=[], kind="online"))
            changed = True
        if changed or not self._store.playlists_path.is_file():
            self._store.save_playlists(self._playlists)

        saved_active = self._cfg.get("active_playlist_id", "")
        if any(p.id == saved_active for p in self._playlists):
            self._active_view_playlist_id = saved_active
        elif self._playlists:
            self._active_view_playlist_id = self._playlists[0].id
        self._playing_playlist_id = self._active_view_playlist_id

        self._rebuild_tabs()
        self._rebuild_playlist_manager()
        self._rebuild_library_tree()
        self._refresh_playlist_table()
        self._sync_dsp_ui()

        last_track = str(self._cfg.get("last_track_path", ""))
        if last_track and (os.path.isfile(last_track) or (is_online_uri(last_track) and last_track in self._tracks_by_path)):
            self._current_track_path = last_track
            self._update_now_playing_ui()
            self._load_lyrics_for_current()

        if self._library_folders:
            self._rescan_library_async()

    def _rescan_library_async(self) -> None:
        if not self._library_folders:
            return
        folders = list(self._library_folders)

        def worker() -> None:
            tracks = self._store.scan_folders(folders)
            self._invoker.call.emit(lambda: self._on_library_scanned(tracks))

        threading.Thread(target=worker, daemon=True).start()

    def _on_library_scanned(self, tracks: list[TrackInfo]) -> None:
        self._all_tracks = tracks
        self._tracks_by_path = {t.path: t for t in tracks}
        self._rebuild_library_tree()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()
        self._update_now_playing_ui()
        self._update_status_bar()

    # ── Library Tree & Playlist Manager ──────────────────────────

    def _rebuild_library_tree(self) -> None:
        self.lib_tree.clear()
        tracks = [t for t in self._all_tracks if t.source_kind != "online" and not is_online_uri(t.path)]
        online_tracks = [t for t in self._all_tracks if t.source_kind == "online" or is_online_uri(t.path)]

        def add_node(title: str, kind: str, payload: Any = None, parent: QTreeWidgetItem | None = None) -> QTreeWidgetItem:
            item = QTreeWidgetItem([title])
            item.setData(0, Qt.ItemDataRole.UserRole, (kind, payload))
            if parent is None:
                self.lib_tree.addTopLevelItem(item)
            else:
                parent.addChild(item)
            return item

        add_node(f"All Local Tracks ({len(tracks)})", "all")
        if online_tracks:
            add_node(f"Saved Online Tracks ({len(online_tracks)})", "online_all")
        fav_n = sum(1 for t in self._all_tracks if t.favorite)
        add_node(f"Favorites ({fav_n})", "favorites")
        add_node("Recently Added", "recent_added")
        add_node("Recently Played", "recent_played")
        add_node("Most Played", "most_played")

        # Folders
        folders_root = add_node("Folders", "folders_root")
        by_folder: dict[str, list[str]] = {}
        for t in tracks:
            d = str(Path(t.path).parent)
            by_folder.setdefault(d, []).append(t.path)
        for d in sorted(by_folder.keys()):
            add_node(f"{Path(d).name or d} ({len(by_folder[d])})", "folder", by_folder[d], folders_root)
        folders_root.setExpanded(True)

        # Artists
        artists_root = add_node("Artists", "artists_root")
        by_artist: dict[str, list[str]] = {}
        for t in tracks:
            by_artist.setdefault(t.artist or "Local Audio", []).append(t.path)
        for art in sorted(by_artist.keys(), key=str.lower):
            add_node(f"{art} ({len(by_artist[art])})", "group", (art, by_artist[art]), artists_root)

        # Albums
        albums_root = add_node("Albums", "albums_root")
        by_album: dict[str, list[str]] = {}
        for t in tracks:
            if t.album:
                by_album.setdefault(t.album, []).append(t.path)
        for alb in sorted(by_album.keys(), key=str.lower):
            add_node(f"{alb} ({len(by_album[alb])})", "group", (alb, by_album[alb]), albums_root)

        # Genres & Years
        genres_root = add_node("Genres", "genres_root")
        by_genre: dict[str, list[str]] = {}
        for t in tracks:
            if t.genre:
                by_genre.setdefault(t.genre, []).append(t.path)
        for g in sorted(by_genre.keys(), key=str.lower):
            add_node(f"{g} ({len(by_genre[g])})", "group", (g, by_genre[g]), genres_root)

        years_root = add_node("Years", "years_root")
        by_year: dict[str, list[str]] = {}
        for t in tracks:
            y = (t.year or "")[:4]
            if y.isdigit():
                by_year.setdefault(y, []).append(t.path)
        for y in sorted(by_year.keys(), reverse=True):
            add_node(f"{y} ({len(by_year[y])})", "group", (y, by_year[y]), years_root)

    def _resolve_library_item_paths(self, item: QTreeWidgetItem) -> tuple[str, list[str]]:
        data = item.data(0, Qt.ItemDataRole.UserRole)
        if not data:
            return "", []
        kind, payload = data
        local_tracks = [t for t in self._all_tracks if t.source_kind != "online" and not is_online_uri(t.path)]
        if kind == "all":
            return "All Tracks", [t.path for t in local_tracks]
        if kind == "online_all":
            return "Saved Online", [t.path for t in self._all_tracks if t.source_kind == "online" or is_online_uri(t.path)]
        if kind == "favorites":
            return "Favorites", [t.path for t in self._all_tracks if t.favorite]
        if kind == "recent_added":
            return "Recently Added", [t.path for t in sorted(local_tracks, key=lambda x: x.date_added, reverse=True)[:120]]
        if kind == "recent_played":
            played = [t for t in self._all_tracks if t.last_played > 0]
            return "Recently Played", [t.path for t in sorted(played, key=lambda x: x.last_played, reverse=True)[:120]]
        if kind == "most_played":
            played = [t for t in self._all_tracks if t.play_count > 0]
            return "Most Played", [t.path for t in sorted(played, key=lambda x: x.play_count, reverse=True)[:120]]
        if kind == "folder":
            return Path(payload[0]).parent.name if payload else "Folder", list(payload)
        if kind == "group":
            name, paths = payload
            return str(name), list(paths)
        return "", []

    def _on_library_item_clicked(self, _item: QTreeWidgetItem) -> None:
        pass

    def _on_library_item_double_clicked(self, item: QTreeWidgetItem) -> None:
        name, paths = self._resolve_library_item_paths(item)
        if not paths:
            return
        self._open_or_update_smart_playlist(name, paths)

    def _on_library_context_menu(self, pos: QPoint) -> None:
        item = self.lib_tree.itemAt(pos)
        if not item:
            return
        name, paths = self._resolve_library_item_paths(item)
        if not paths:
            return
        menu = QMenu(self)
        menu.addAction(f"Open '{name}' as Playlist Tab", lambda: self._open_or_update_smart_playlist(name, paths, new_tab=True))
        menu.addAction("Replace Active Playlist", lambda: self._replace_active_playlist(paths))
        menu.addAction("Append to Active Playlist", lambda: self._append_to_active_playlist(paths))
        menu.exec(self.lib_tree.mapToGlobal(pos))

    def _open_or_update_smart_playlist(self, name: str, paths: list[str], new_tab: bool = False) -> None:
        if not new_tab:
            for p in self._playlists:
                if p.name == name and not p.locked:
                    p.track_paths = list(paths)
                    p.open_in_tab = True
                    self._store.save_playlists(self._playlists)
                    self._active_view_playlist_id = p.id
                    self._rebuild_tabs()
                    self._rebuild_playlist_manager()
                    self._refresh_playlist_table()
                    return
        pl = Playlist(id=self._store.new_playlist_id(), name=name, track_paths=list(paths), open_in_tab=True)
        self._playlists.append(pl)
        self._store.save_playlists(self._playlists)
        self._active_view_playlist_id = pl.id
        self._rebuild_tabs()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _replace_active_playlist(self, paths: list[str]) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked:
            return
        pl.track_paths = list(paths)
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _append_to_active_playlist(self, paths: list[str]) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked:
            return
        pl.track_paths.extend(paths)
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _add_library_folder(self) -> None:
        d = QFileDialog.getExistingDirectory(self, "Add Library Folder", str(Path.home()))
        if d and d not in self._library_folders:
            self._library_folders.append(d)
            self._save_config()
            self._rescan_library_async()

    def _rebuild_playlist_manager(self) -> None:
        self.pm_offline_list.clear()
        self.pm_online_list.clear()
        for pl in self._playlists:
            tot_dur = sum(self._tracks_by_path[p].duration for p in pl.track_paths if p in self._tracks_by_path)
            if pl.id == self._playing_playlist_id:
                prefix = "▶ "
            elif pl.locked:
                prefix = "🔒 "
            elif pl.kind == "online":
                prefix = "☁ "
            else:
                prefix = "   "
            txt = f"{prefix}{pl.name}   ({len(pl.track_paths)} · {format_duration(tot_dur)})"
            item = QListWidgetItem(txt)
            item.setData(Qt.ItemDataRole.UserRole, pl.id)
            if pl.id == self._active_view_playlist_id:
                item.setFont(mono_font(9, bold=True))
            target_list = self.pm_online_list if pl.kind == "online" else self.pm_offline_list
            target_list.addItem(item)
        self._refresh_target_combos()

    def _refresh_target_combos(self) -> None:
        if not hasattr(self, "cmb_online_target") or not hasattr(self, "cmb_offline_target"):
            return
        prev_on = self.cmb_online_target.currentData()
        prev_off = self.cmb_offline_target.currentData()

        self.cmb_online_target.blockSignals(True)
        self.cmb_offline_target.blockSignals(True)
        self.cmb_online_target.clear()
        self.cmb_offline_target.clear()

        for pl in self._playlists:
            if pl.locked:
                continue
            if pl.kind == "online":
                self.cmb_online_target.addItem(pl.name, pl.id)
            else:
                self.cmb_offline_target.addItem(pl.name, pl.id)

        for cmb, prev in ((self.cmb_online_target, prev_on), (self.cmb_offline_target, prev_off)):
            if prev:
                idx = cmb.findData(prev)
                if idx >= 0:
                    cmb.setCurrentIndex(idx)
            cmb.blockSignals(False)

    def _on_pm_item_clicked(self, item: QListWidgetItem, kind: str = "offline") -> None:
        self._active_pm_kind = kind
        pl_id = item.data(Qt.ItemDataRole.UserRole)
        pl = self._get_playlist(pl_id)
        if not pl:
            return
        pl.open_in_tab = True
        self._active_view_playlist_id = pl.id
        self._store.save_playlists(self._playlists)
        self._set_discover_mode(False)
        self._rebuild_tabs()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _on_pm_item_double_clicked(self, item: QListWidgetItem, kind: str = "offline") -> None:
        self._on_pm_item_clicked(item, kind)
        pl = self._get_playlist(self._active_view_playlist_id)
        if pl and pl.track_paths:
            self.play_track_at(pl.id, 0)

    def _on_pm_context_menu(self, pos: QPoint, kind: str = "offline") -> None:
        self._active_pm_kind = kind
        lst = self.pm_online_list if kind == "online" else self.pm_offline_list
        item = lst.itemAt(pos)
        if not item:
            return
        pl = self._get_playlist(item.data(Qt.ItemDataRole.UserRole))
        if not pl:
            return
        menu = QMenu(self)
        menu.addAction("Open / Focus Tab", lambda: self._on_pm_item_clicked(item, kind))
        if pl.kind == "online":
            menu.addAction("Search Online to Add...", lambda: self._set_discover_mode(True))
        menu.addAction("Rename...", lambda: self._rename_playlist(pl))
        menu.addAction("Duplicate", lambda: self._duplicate_playlist(pl))
        menu.addAction("Unlock" if pl.locked else "Lock Playlist", lambda: self._toggle_lock_playlist(pl))
        if pl.kind == "offline":
            menu.addAction("Export .m3u8...", lambda: self._export_playlist(pl))
        menu.addSeparator()
        menu.addAction("Delete Playlist", lambda: self._delete_playlist(pl))
        menu.exec(lst.mapToGlobal(pos))

    def _show_new_playlist_menu(self) -> None:
        menu = QMenu(self)
        menu.addAction("New Offline Playlist", lambda: self._create_playlist_dialog("offline"))
        menu.addAction("New Online Playlist", lambda: self._create_playlist_dialog("online"))
        menu.exec(self.btn_mode_playlists.mapToGlobal(QPoint(0, self.btn_mode_playlists.height())))

    def _create_playlist_dialog(self, kind: str = "offline") -> None:
        label = "Online" if kind == "online" else "Offline"
        count = sum(1 for p in self._playlists if p.kind == kind) + 1
        name, ok = QInputDialog.getText(self, f"New {label} Playlist", f"{label} playlist name:", text=f"{label} {count}")
        if ok and name.strip():
            pl = Playlist(id=self._store.new_playlist_id(), name=name.strip(), open_in_tab=True, kind=kind)
            self._playlists.append(pl)
            self._active_view_playlist_id = pl.id
            self._store.save_playlists(self._playlists)
            self._set_discover_mode(False)
            self._rebuild_tabs()
            self._rebuild_playlist_manager()
            self._refresh_playlist_table()

    def _rename_playlist(self, pl: Playlist) -> None:
        name, ok = QInputDialog.getText(self, "Rename Playlist", "New name:", text=pl.name)
        if ok and name.strip():
            pl.name = name.strip()
            self._store.save_playlists(self._playlists)
            self._rebuild_tabs()
            self._rebuild_playlist_manager()
            self._update_status_bar()

    def _duplicate_playlist(self, pl: Playlist) -> None:
        dup = Playlist(
            id=self._store.new_playlist_id(),
            name=f"{pl.name} (Copy)",
            track_paths=list(pl.track_paths),
            open_in_tab=True,
            kind=pl.kind,
        )
        self._playlists.append(dup)
        self._active_view_playlist_id = dup.id
        self._store.save_playlists(self._playlists)
        self._rebuild_tabs()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _toggle_lock_playlist(self, pl: Playlist) -> None:
        pl.locked = not pl.locked
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()

    def _delete_playlist(self, pl: Playlist) -> None:
        same_kind = [p for p in self._playlists if p.kind == pl.kind]
        if len(same_kind) <= 1:
            QMessageBox.information(self, "Elio", f"Keep at least one {pl.kind} playlist.")
            return
        self._playlists = [p for p in self._playlists if p.id != pl.id]
        if self._active_view_playlist_id == pl.id:
            self._active_view_playlist_id = self._playlists[0].id
        self._store.save_playlists(self._playlists)
        self._rebuild_tabs()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _selected_pm_playlist(self) -> Playlist | None:
        lst = self.pm_online_list if self._active_pm_kind == "online" else self.pm_offline_list
        item = lst.currentItem()
        if item:
            return self._get_playlist(item.data(Qt.ItemDataRole.UserRole))
        return self._get_playlist(self._active_view_playlist_id)

    def _rename_selected_pm_playlist(self) -> None:
        pl = self._selected_pm_playlist()
        if pl:
            self._rename_playlist(pl)

    def _duplicate_selected_pm_playlist(self) -> None:
        pl = self._selected_pm_playlist()
        if pl:
            self._duplicate_playlist(pl)

    def _delete_selected_pm_playlist(self) -> None:
        pl = self._selected_pm_playlist()
        if pl:
            self._delete_playlist(pl)

    def _move_selected_pm_playlist(self, delta: int) -> None:
        pl = self._selected_pm_playlist()
        if not pl:
            return
        idx = self._playlists.index(pl)
        target = idx + delta
        if 0 <= target < len(self._playlists):
            self._playlists[idx], self._playlists[target] = self._playlists[target], self._playlists[idx]
            self._store.save_playlists(self._playlists)
            self._rebuild_tabs()
            self._rebuild_playlist_manager()

    def _import_playlist_dialog(self) -> None:
        path_str, _ = QFileDialog.getOpenFileName(
            self,
            "Import Playlist",
            str(Path.home()),
            "Playlists (*.aimppl4 *.m3u *.m3u8);;All Files (*)",
        )
        if not path_str:
            return
        p = Path(path_str)
        if p.suffix.lower() == ".aimppl4":
            name, paths = parse_aimppl4(p)
        else:
            name, paths = parse_m3u(p)
        if not paths:
            QMessageBox.warning(self, "Import Playlist", "No readable tracks found in playlist.")
            return
        self._all_tracks = self._store.ensure_tracks_in_db(paths)
        self._tracks_by_path = {t.path: t for t in self._all_tracks}
        pl = Playlist(id=self._store.new_playlist_id(), name=name, track_paths=paths, open_in_tab=True, kind="offline")
        self._playlists.append(pl)
        self._active_view_playlist_id = pl.id
        self._store.save_playlists(self._playlists)
        self._set_discover_mode(False)
        self._rebuild_tabs()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _export_active_playlist(self) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if pl:
            self._export_playlist(pl)

    def _export_playlist(self, pl: Playlist) -> None:
        out, _ = QFileDialog.getSaveFileName(self, "Export Playlist", f"{pl.name}.m3u8", "M3U8 (*.m3u8)")
        if out:
            export_m3u8(Path(out), pl.track_paths)

    # ── Tabs & Center Track Table ────────────────────────────────

    def _rebuild_tabs(self) -> None:
        self.pl_tabs.blockSignals(True)
        while self.pl_tabs.count() > 0:
            self.pl_tabs.removeTab(0)
        open_pls = [p for p in self._playlists if p.open_in_tab]
        if not open_pls and self._playlists:
            self._playlists[0].open_in_tab = True
            open_pls = [self._playlists[0]]
        active_tab_idx = 0
        for i, pl in enumerate(open_pls):
            label = f"☁ {pl.name}" if pl.kind == "online" else pl.name
            tab_idx = self.pl_tabs.addTab(label)
            self.pl_tabs.setTabData(tab_idx, pl.id)
            if pl.id == self._active_view_playlist_id:
                active_tab_idx = tab_idx
        self.pl_tabs.setCurrentIndex(active_tab_idx)
        self.pl_tabs.blockSignals(False)

    def _on_tab_changed(self, tab_idx: int) -> None:
        if tab_idx < 0:
            return
        pl_id = self.pl_tabs.tabData(tab_idx)
        if pl_id:
            self._active_view_playlist_id = str(pl_id)
            self._set_discover_mode(False)
            self._save_config()
            self._rebuild_playlist_manager()
            self._refresh_playlist_table()

    def _on_tab_close_requested(self, tab_idx: int) -> None:
        open_pls = [p for p in self._playlists if p.open_in_tab]
        if len(open_pls) <= 1:
            return
        pl_id = self.pl_tabs.tabData(tab_idx)
        pl = self._get_playlist(pl_id)
        if pl:
            pl.open_in_tab = False
            if self._active_view_playlist_id == pl.id:
                remaining = [p for p in self._playlists if p.open_in_tab]
                self._active_view_playlist_id = remaining[0].id if remaining else self._playlists[0].id
            self._store.save_playlists(self._playlists)
            self._rebuild_tabs()
            self._rebuild_playlist_manager()
            self._refresh_playlist_table()

    def _on_tab_double_clicked(self, tab_idx: int) -> None:
        if tab_idx < 0:
            return
        pl = self._get_playlist(self.pl_tabs.tabData(tab_idx))
        if pl:
            self._rename_playlist(pl)

    def _on_tab_moved(self, from_idx: int, to_idx: int) -> None:
        open_ids = [self.pl_tabs.tabData(i) for i in range(self.pl_tabs.count())]
        closed = [p for p in self._playlists if not p.open_in_tab]
        by_id = {p.id: p for p in self._playlists}
        self._playlists = [by_id[pid] for pid in open_ids if pid in by_id] + closed
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()

    def _refresh_playlist_table(self) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        self.table.setRowCount(0)
        if not pl:
            return

        is_online_pl = pl.kind == "online"
        self.btn_add_files.setVisible(not is_online_pl)
        self.btn_add_folder.setVisible(not is_online_pl)
        self.btn_add_online_quick.setVisible(is_online_pl)

        q = self.txt_search.text().strip().lower()
        rows: list[tuple[int, str, TrackInfo | None]] = []
        for idx, path in enumerate(pl.track_paths):
            t = self._tracks_by_path.get(path)
            if q:
                title = (t.title if t else Path(path).stem).lower()
                artist = (t.artist if t else "").lower()
                album = (t.album if t else "").lower()
                if q not in title and q not in artist and q not in album and q != str(idx + 1):
                    continue
            rows.append((idx, path, t))

        queue_pos = {p: i + 1 for i, p in enumerate(self._queue)}
        self.table.setRowCount(len(rows))
        for r_idx, (orig_idx, path, t) in enumerate(rows):
            is_cur = path == self._current_track_path and pl.id == self._playing_playlist_id
            q_num = str(queue_pos[path]) if path in queue_pos else ""
            title = t.title if t else Path(path).stem
            artist = t.artist if t else ""
            album = t.album if t else ""
            trk = t.track_num if t else ""
            genre = t.genre if t else ""
            year = t.year if t else ""
            folder = ("Online" if is_online_uri(path) else (t.folder if t else Path(path).parent.name))
            dur = format_duration(t.duration) if t else "0:00"
            if is_online_uri(path):
                info = f"STREAM {t.codec}" if (t and t.codec) else "STREAM"
            else:
                info = f"{t.codec} {t.bitrate}k" if (t and t.bitrate > 0) else (t.codec if t else "")

            vals = [str(orig_idx + 1), q_num, title, artist, album, trk, genre, year, folder, dur, info]
            for c_idx, val in enumerate(vals):
                item = QTableWidgetItem(val)
                item.setData(Qt.ItemDataRole.UserRole, (orig_idx, path))
                if c_idx in (0, 1, 5, 7, 9):
                    item.setTextAlignment(Qt.AlignmentFlag.AlignCenter)
                if is_cur:
                    item.setForeground(qcolor(Obsidian.TEXT_BRIGHT))
                    item.setBackground(qcolor(Obsidian.ITEM_ACTIVE))
                    item.setFont(mono_font(9, bold=True))
                elif c_idx in (0, 1, 5, 7, 10):
                    item.setForeground(qcolor(Obsidian.TEXT_MUTED))
                self.table.setItem(r_idx, c_idx, item)

        self._update_status_bar()

    def _on_table_double_clicked(self, item: QTableWidgetItem) -> None:
        data = item.data(Qt.ItemDataRole.UserRole)
        if not data:
            return
        orig_idx, _ = data
        self.play_track_at(self._active_view_playlist_id, orig_idx)

    def _selected_rows_info(self) -> list[tuple[int, str]]:
        seen: set[int] = set()
        out: list[tuple[int, str]] = []
        for idx in self.table.selectionModel().selectedRows():
            r = idx.row()
            if r in seen:
                continue
            seen.add(r)
            item = self.table.item(r, 0)
            if item:
                orig_idx, path = item.data(Qt.ItemDataRole.UserRole)
                out.append((orig_idx, path))
        return out

    def _on_table_context_menu(self, pos: QPoint) -> None:
        sel = self._selected_rows_info()
        if not sel:
            return
        first_idx, first_path = sel[0]
        paths = [p for _, p in sel]
        online_sel = [p for p in paths if is_online_uri(p)]
        local_sel = [p for p in paths if not is_online_uri(p)]

        menu = QMenu(self)
        menu.addAction("Play", lambda: self.play_track_at(self._active_view_playlist_id, first_idx))
        menu.addAction("Add to Queue (Q)", lambda: self._enqueue_paths(paths))
        menu.addAction("Play Next", lambda: self._enqueue_paths(paths, front=True))
        menu.addSeparator()

        if local_sel:
            add_off = menu.addMenu("Add to Offline Playlist")
            for pl in self._playlists:
                if pl.kind == "offline" and not pl.locked:
                    add_off.addAction(pl.name, lambda _=False, target=pl: self._add_paths_to_playlist(target, local_sel))

        if online_sel:
            add_on = menu.addMenu("Add to Online Playlist")
            for pl in self._playlists:
                if pl.kind == "online" and not pl.locked:
                    add_on.addAction(pl.name, lambda _=False, target=pl: self._add_paths_to_playlist(target, online_sel))

            dl_menu = menu.addMenu("Download to Offline Playlist")
            for pl in self._playlists:
                if pl.kind == "offline" and not pl.locked:
                    dl_menu.addAction(pl.name, lambda _=False, target=pl: self._download_saved_uris_to_playlist(online_sel, target.id))

        menu.addAction("Toggle Favorite", lambda: self._toggle_favorite_paths(paths))
        menu.addAction("Show Info", lambda: self._show_file_info_dialog(first_path))
        if not is_online_uri(first_path):
            menu.addAction("Open Folder", lambda: self._open_containing_folder(first_path))
        menu.addSeparator()
        menu.addAction("Remove from Playlist", self._remove_selected_tracks)
        menu.exec(self.table.viewport().mapToGlobal(pos))

    def _on_sort_selected(self, idx: int) -> None:
        if idx <= 0:
            return
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked:
            self.cmb_sort.setCurrentIndex(0)
            return

        def key_fn(attr: str):
            def k(p: str):
                t = self._tracks_by_path.get(p)
                if not t:
                    return ""
                val = getattr(t, attr)
                return val.lower() if isinstance(val, str) else val
            return k

        if idx == 1:
            pl.track_paths.sort(key=key_fn("title"))
        elif idx == 2:
            pl.track_paths.sort(key=key_fn("artist"))
        elif idx == 3:
            pl.track_paths.sort(key=key_fn("album"))
        elif idx == 4:
            pl.track_paths.sort(key=lambda p: int(self._tracks_by_path[p].track_num) if (p in self._tracks_by_path and self._tracks_by_path[p].track_num.isdigit()) else 9999)
        elif idx == 5:
            pl.track_paths.sort(key=key_fn("year"), reverse=True)
        elif idx == 6:
            pl.track_paths.sort(key=key_fn("duration"), reverse=True)
        elif idx == 7:
            pl.track_paths.sort(key=key_fn("bitrate"), reverse=True)
        elif idx == 8:
            random.shuffle(pl.track_paths)
        elif idx == 9:
            pl.track_paths.reverse()

        self.cmb_sort.setCurrentIndex(0)
        self._store.save_playlists(self._playlists)
        self._refresh_playlist_table()

    def _add_files_to_active_playlist(self) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked:
            return
        files, _ = QFileDialog.getOpenFileNames(
            self,
            "Add Audio Files",
            str(Path.home() / "Music"),
            "Audio Files (*.mp3 *.m4a *.flac *.aac *.ogg *.opus *.wav *.wma *.alac);;All Files (*)",
        )
        if not files:
            return
        self._all_tracks = self._store.ensure_tracks_in_db(files)
        self._tracks_by_path = {t.path: t for t in self._all_tracks}
        pl.track_paths.extend(files)
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _add_folder_to_active_playlist(self) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked:
            return
        d = QFileDialog.getExistingDirectory(self, "Add Folder to Playlist", str(Path.home() / "Music"))
        if not d:
            return
        found: list[str] = []
        for dp, _, fns in os.walk(d):
            for fn in sorted(fns):
                p = Path(dp) / fn
                if p.suffix.lower() in AUDIO_EXTS:
                    found.append(str(p))
        if found:
            self._all_tracks = self._store.ensure_tracks_in_db(found)
            self._tracks_by_path = {t.path: t for t in self._all_tracks}
            pl.track_paths.extend(found)
            self._store.save_playlists(self._playlists)
            self._rebuild_playlist_manager()
            self._refresh_playlist_table()

    def _add_paths_to_playlist(self, target: Playlist, paths: list[str]) -> None:
        target.track_paths.extend(paths)
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()
        if target.id == self._active_view_playlist_id:
            self._refresh_playlist_table()

    def _remove_selected_tracks(self) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked or self.txt_search.text().strip():
            return
        sel = sorted([idx for idx, _ in self._selected_rows_info()], reverse=True)
        if not sel:
            return
        for idx in sel:
            if 0 <= idx < len(pl.track_paths):
                pl.track_paths.pop(idx)
        self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()

    def _move_selected_tracks(self, delta: int) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if not pl or pl.locked or self.txt_search.text().strip():
            return
        sel = sorted([idx for idx, _ in self._selected_rows_info()])
        if not sel:
            return
        order = sel if delta < 0 else list(reversed(sel))
        moved = False
        new_sel: list[int] = []
        for idx in order:
            t = idx + delta
            if 0 <= t < len(pl.track_paths) and t not in new_sel:
                pl.track_paths[idx], pl.track_paths[t] = pl.track_paths[t], pl.track_paths[idx]
                new_sel.append(t)
                moved = True
            else:
                new_sel.append(idx)
        if moved:
            self._store.save_playlists(self._playlists)
            self._refresh_playlist_table()
            self.table.clearSelection()
            for r in new_sel:
                self.table.selectRow(r)

    def _jump_to_playing_row(self) -> None:
        if not self._current_track_path:
            return
        if self._playing_playlist_id and self._playing_playlist_id != self._active_view_playlist_id:
            self._active_view_playlist_id = self._playing_playlist_id
            self._rebuild_tabs()
            self._refresh_playlist_table()
        for r in range(self.table.rowCount()):
            it = self.table.item(r, 0)
            if it:
                _, path = it.data(Qt.ItemDataRole.UserRole)
                if path == self._current_track_path:
                    self.table.selectRow(r)
                    rect = self.table.visualItemRect(it)
                    vh = self.table.viewport().height()
                    target = self.table.verticalScrollBar().value() + rect.center().y() - vh // 2
                    smooth_scroll_to(self.table, target, 240)
                    break

    # ── Playback & Queue ─────────────────────────────────────────

    def _is_playable_path(self, path: str) -> bool:
        return is_online_uri(path) or os.path.isfile(path)

    def play_track_at(self, playlist_id: str, index: int) -> None:
        pl = self._get_playlist(playlist_id)
        if not pl or not (0 <= index < len(pl.track_paths)):
            return
        path = pl.track_paths[index]
        if not self._is_playable_path(path):
            return
        self._playing_playlist_id = playlist_id
        self._play_path(path)

    def _play_path(self, path: str, force_resolve: bool = False) -> None:
        if self._current_track_path and self._current_track_path != path:
            self._play_history.append(self._current_track_path)
            self._play_history = self._play_history[-100:]
        self._current_track_path = path
        if not force_resolve:
            self._last_stream_retry_uri = ""
        self._ab_a = None
        self._ab_b = None
        self.btn_ab.setProperty("active", False)
        self.btn_ab.setText("A-B")
        self._repolish(self.btn_ab)

        self._play_req_id += 1
        req_id = self._play_req_id

        if is_online_uri(path):
            t = self._tracks_by_path.get(path)
            src_url = t.source_url if t else path
            title = t.title if t else ""
            artist = t.artist if t else ""
            self._engine.stop()
            self.lbl_state.setText("RESOLVING...")
            self.lbl_codec.setText("·  Fetching stream")

            def resolve_worker() -> None:
                try:
                    stream_url = resolve_stream_url(src_url, title=title, artist=artist, force=force_resolve)
                except Exception:
                    stream_url = None
                self._invoker.call.emit(lambda: self._on_stream_resolved(req_id, path, stream_url))

            threading.Thread(target=resolve_worker, daemon=True).start()
        else:
            self._engine.load_file(path, paused=False)

        self._store.mark_played(path)
        if path in self._tracks_by_path:
            self._tracks_by_path[path].play_count += 1
            self._tracks_by_path[path].last_played = time.time()

        self._save_config()
        self._update_now_playing_ui()
        self._rebuild_playlist_manager()
        self._refresh_playlist_table()
        self._load_lyrics_for_current()

    def _on_stream_resolved(self, req_id: int, uri: str, stream_url: str | None) -> None:
        if req_id != self._play_req_id or uri != self._current_track_path:
            return
        if not stream_url:
            self.lbl_state.setText("STREAM ERR")
            self.lbl_codec.setText("·  Could not resolve stream")
            return
        self.lbl_state.setText("BUFFERING...")
        self.lbl_codec.setText("·  Streaming")
        self._engine.load_file(stream_url, paused=False)

    def _on_engine_error(self, msg: str) -> None:
        path = self._current_track_path
        if path and is_online_uri(path) and self._last_stream_retry_uri != path:
            self._last_stream_retry_uri = path
            t = self._tracks_by_path.get(path)
            if t and t.source_url:
                invalidate_stream_cache(t.source_url)
            self._play_path(path, force_resolve=True)
            return
        self.lbl_state.setText("ERROR")
        self.lbl_codec.setText(f"·  {msg}")

    def toggle_play_pause(self) -> None:
        if self._engine.is_idle():
            if self._current_track_path and self._is_playable_path(self._current_track_path):
                self._play_path(self._current_track_path)
            else:
                pl = self._get_playlist(self._active_view_playlist_id)
                if pl and pl.track_paths:
                    self.play_track_at(pl.id, 0)
            return
        self._engine.toggle_pause()

    def _space_toggle(self) -> None:
        if not self.txt_search.hasFocus() and not self.txt_online_search.hasFocus():
            self.toggle_play_pause()

    def stop_playback(self) -> None:
        self._play_req_id += 1
        self._engine.stop()
        self._on_engine_pause_changed(True)
        self.lbl_state.setText("STOPPED")
        dur = self._tracks_by_path[self._current_track_path].duration if self._current_track_path in self._tracks_by_path else 0.0
        self.waveform_seek.set_time(0.0, dur)

    def play_next(self) -> None:
        if self._queue:
            nxt = self._queue.pop(0)
            self._refresh_queue_ui()
            if self._is_playable_path(nxt):
                self._play_path(nxt)
                return

        pl = self._get_playlist(self._playing_playlist_id) or self._get_playlist(self._active_view_playlist_id)
        if not pl or not pl.track_paths:
            return
        if self._shuffle and len(pl.track_paths) > 1:
            candidates = [i for i, p in enumerate(pl.track_paths) if p != self._current_track_path]
            self.play_track_at(pl.id, random.choice(candidates))
            return

        cur_idx = pl.track_paths.index(self._current_track_path) if self._current_track_path in pl.track_paths else -1
        nxt_idx = cur_idx + 1
        if nxt_idx >= len(pl.track_paths):
            if self._repeat_mode == "all":
                nxt_idx = 0
            else:
                self.stop_playback()
                return
        self.play_track_at(pl.id, nxt_idx)

    def play_previous(self) -> None:
        if self._engine.position() > 3.0 and not self._engine.is_idle():
            self._engine.seek_abs(0.0)
            return
        if self._play_history:
            prev = self._play_history.pop()
            if self._is_playable_path(prev):
                self._play_path(prev)
                return
        pl = self._get_playlist(self._playing_playlist_id) or self._get_playlist(self._active_view_playlist_id)
        if not pl or not pl.track_paths:
            return
        cur_idx = pl.track_paths.index(self._current_track_path) if self._current_track_path in pl.track_paths else 0
        prev_idx = (cur_idx - 1) % len(pl.track_paths)
        self.play_track_at(pl.id, prev_idx)

    def _on_engine_track_ended(self) -> None:
        if self._repeat_mode == "one" and self._current_track_path:
            self._play_path(self._current_track_path)
        else:
            self.play_next()

    def _on_engine_file_loaded(self) -> None:
        self._update_now_playing_ui()

    def _on_engine_pause_changed(self, paused: bool) -> None:
        playing = not paused and not self._engine.is_idle()
        self.btn_play.setText("󰏤" if playing else "󰐊")
        self.lbl_state.setText("PLAYING" if playing else ("PAUSED" if not self._engine.is_idle() else "STOPPED"))
        self.dot_status.setStyleSheet(f"color: {Obsidian.TEXT_BRIGHT if playing else Obsidian.TEXT_MUTED};")
        self.spectrum.set_playing(playing)
        self.lbl_art.set_playing(playing)
        self.stage_view.set_playing(playing)
        self.stage_view.spectrum.set_playing(playing)

    def _on_engine_audio_info(self, info: str) -> None:
        self.lbl_codec.setText(f"·  {info}" if info else "")

    def _enqueue_paths(self, paths: list[str], front: bool = False) -> None:
        if front:
            self._queue = list(paths) + self._queue
        else:
            self._queue.extend(paths)
        self._refresh_queue_ui()
        self._refresh_playlist_table()

    def _refresh_queue_ui(self) -> None:
        self.queue_list.clear()
        self.lbl_queue_title.setText(f"Queue ({len(self._queue)})")
        for i, path in enumerate(self._queue):
            t = self._tracks_by_path.get(path)
            label = f"{i + 1}. {t.artist} - {t.title}" if t else f"{i + 1}. {Path(path).name}"
            self.queue_list.addItem(label)

    def _on_queue_double_clicked(self, item: QListWidgetItem) -> None:
        row = self.queue_list.row(item)
        if 0 <= row < len(self._queue):
            path = self._queue.pop(row)
            self._refresh_queue_ui()
            self._refresh_playlist_table()
            self._play_path(path)

    def _move_queue_item(self, delta: int) -> None:
        row = self.queue_list.currentRow()
        t = row + delta
        if 0 <= row < len(self._queue) and 0 <= t < len(self._queue):
            self._queue[row], self._queue[t] = self._queue[t], self._queue[row]
            self._refresh_queue_ui()
            self.queue_list.setCurrentRow(t)
            self._refresh_playlist_table()

    def _remove_queue_item(self) -> None:
        row = self.queue_list.currentRow()
        if 0 <= row < len(self._queue):
            self._queue.pop(row)
            self._refresh_queue_ui()
            self._refresh_playlist_table()

    def _clear_queue(self) -> None:
        self._queue.clear()
        self._refresh_queue_ui()
        self._refresh_playlist_table()

    # ── Deck Controls, Speed up to 3x, Volume, A-B Loop ──────────

    def _on_deck_speed_changed(self, raw: int) -> None:
        self._set_speed(raw / 100.0)

    def _set_speed(self, spd: float) -> None:
        clamped = round(max(0.25, min(3.0, spd)), 2)
        self._dsp.speed = clamped
        self._engine.apply_dsp()
        self._sfx_dialog.sync_from_dsp()
        self._sync_dsp_ui()
        self._save_config()

    def _show_speed_menu(self, pos: QPoint) -> None:
        menu = QMenu(self)
        for sp in (0.50, 0.75, 0.85, 1.00, 1.15, 1.25, 1.50, 1.75, 2.00, 2.50, 3.00):
            menu.addAction(f"{sp:.2f}x", lambda _=False, v=sp: self._set_speed(v))
        menu.exec(self.btn_speed_val.mapToGlobal(pos))

    def _on_volume_changed(self, vol: int) -> None:
        self._engine.set_volume(vol)
        self.lbl_vol.setText("MUTE" if self._engine.is_muted() else f"{vol}%")
        self._save_config()

    def _toggle_mute(self) -> None:
        self._engine.set_muted(not self._engine.is_muted())
        self.btn_mute.setProperty("active", self._engine.is_muted())
        self._repolish(self.btn_mute)
        self.lbl_vol.setText("MUTE" if self._engine.is_muted() else f"{self._engine.get_volume()}%")

    def _toggle_shuffle(self) -> None:
        self._shuffle = not self._shuffle
        self.btn_shuffle.setProperty("active", self._shuffle)
        self._repolish(self.btn_shuffle)
        self._save_config()

    def _cycle_repeat(self) -> None:
        order = ["off", "all", "one"]
        self._repeat_mode = order[(order.index(self._repeat_mode) + 1) % len(order)]
        labels = {"off": "󰑖 Repeat: Off", "all": "󰑖 Repeat: All", "one": "󰑘 Repeat: One"}
        self.btn_repeat.setText(labels[self._repeat_mode])
        self.btn_repeat.setProperty("active", self._repeat_mode != "off")
        self._repolish(self.btn_repeat)
        self._save_config()

    def _cycle_ab_loop(self) -> None:
        if self._engine.is_idle():
            return
        pos = self._engine.position()
        if self._ab_a is None:
            self._ab_a = pos
            self.btn_ab.setText(f"A:{format_duration(pos)}")
            self.btn_ab.setProperty("active", True)
        elif self._ab_b is None:
            if pos > self._ab_a + 0.3:
                self._ab_b = pos
                self.btn_ab.setText(f"A-B")
            else:
                self._ab_a = None
                self.btn_ab.setText("A-B")
                self.btn_ab.setProperty("active", False)
        else:
            self._ab_a = None
            self._ab_b = None
            self.btn_ab.setText("A-B")
            self.btn_ab.setProperty("active", False)
        self.waveform_seek.set_ab_markers(self._ab_a, self._ab_b)
        self._repolish(self.btn_ab)

    def _on_seek_start(self) -> None:
        self._is_scrubbing = True

    def _on_waveform_scrub_move(self, _frac: float) -> None:
        pass

    def _on_waveform_seek_release(self, frac: float) -> None:
        self._is_scrubbing = False
        dur = self._engine.duration()
        if dur > 0:
            self._engine.seek_abs(frac * dur)
            self.waveform_seek.set_time(frac * dur, dur)

    def _toggle_eq_quick(self) -> None:
        self._dsp.eq_enabled = not self._dsp.eq_enabled
        self._engine.apply_dsp()
        self._sfx_dialog.sync_from_dsp()
        self._sync_dsp_ui()
        self._save_config()

    def _on_dsp_changed(self) -> None:
        self._engine.apply_dsp()
        self._sync_dsp_ui()
        self._save_config()

    def _sync_dsp_ui(self) -> None:
        self.sl_speed.blockSignals(True)
        self.sl_speed.setValue(int(round(self._dsp.speed * 100)))
        self.sl_speed.blockSignals(False)
        self.btn_speed_val.setText(f"{self._dsp.speed:.2f}x")
        self.btn_speed_val.setProperty("active", abs(self._dsp.speed - 1.0) > 0.01)
        self._repolish(self.btn_speed_val)

        for preset, btn in self._speed_preset_btns:
            btn.setProperty("active", abs(self._dsp.speed - preset) < 0.015)
            self._repolish(btn)

        self.btn_eq_toggle.setText(f"EQ: {'ON' if self._dsp.eq_enabled else 'OFF'}")
        self.btn_eq_toggle.setProperty("active", self._dsp.eq_enabled)
        self._repolish(self.btn_eq_toggle)

        self.btn_shuffle.setProperty("active", self._shuffle)
        self._repolish(self.btn_shuffle)
        self._update_status_bar()

    # ── Favorites, Now Playing, Art & Lyrics ─────────────────────

    def _toggle_current_favorite(self) -> None:
        if self._current_track_path:
            self._toggle_favorite_paths([self._current_track_path])

    def _toggle_favorite_paths(self, paths: list[str]) -> None:
        for p in paths:
            t = self._tracks_by_path.get(p)
            if t:
                t.favorite = not t.favorite
                self._store.set_favorite(p, t.favorite)
        self._rebuild_library_tree()
        self._update_now_playing_ui()

    def _update_now_playing_ui(self) -> None:
        path = self._current_track_path
        t = self._tracks_by_path.get(path)
        if not path:
            self.lbl_title.setText("No Track Loaded")
            self.lbl_artist.setText("Elio — Obsidian Standalone")
            self.btn_fav.setText("♡")
            self.stage_view.set_track_meta("No Track Loaded", "Elio — Obsidian")
            self.stage_view.set_art(None)
            self._shell.set_ambient_pixmap(None)
            return

        pl = self._get_playlist(self._playing_playlist_id)
        pos_str = ""
        if pl and path in pl.track_paths:
            pos_str = f"#{pl.track_paths.index(path) + 1} "

        title = t.title if t else Path(path).stem
        artist = t.artist if t else "Local Audio"
        album = t.album if t else ""
        artist_album = f"{artist}" + (f" • {album}" if album else "")
        self.lbl_title.setText(pos_str + title)
        self.lbl_artist.setText(artist_album)
        self.stage_view.set_track_meta(title, artist_album)
        self.setWindowTitle(f"{title} — Elio")

        fav = bool(t and t.favorite)
        self.btn_fav.setText("♥" if fav else "♡")
        self.btn_fav.setProperty("active", fav)
        self._repolish(self.btn_fav)

        # Load art async (local embedded OR remote artwork_url for online tracks)
        if path in self._art_cache:
            self._apply_art_pixmap(self._art_cache[path])
        else:
            art_url = t.artwork_url if t else ""

            def art_worker(target_path: str, remote_url: str) -> None:
                raw = extract_album_art(target_path)
                if not raw and remote_url:
                    raw = fetch_remote_bytes(remote_url)
                    if raw:
                        cache_album_art_bytes(target_path, raw)
                self._invoker.call.emit(lambda: self._on_art_ready(target_path, raw))

            threading.Thread(target=art_worker, args=(path, art_url), daemon=True).start()

        # Load waveform peaks async (local files only; online streams use flat bar)
        if is_online_uri(path):
            self.waveform_seek.set_peaks([])
        elif path in self._wave_cache:
            self.waveform_seek.set_peaks(self._wave_cache[path])
        else:
            self.waveform_seek.set_peaks([])

            def wave_worker(target_path: str) -> None:
                peaks = extract_waveform(target_path, bins=320)
                if peaks:
                    self._invoker.call.emit(lambda: self._on_wave_ready(target_path, peaks))

            threading.Thread(target=wave_worker, args=(path,), daemon=True).start()

        dur_hint = t.duration if t else self._engine.duration()
        if self._engine.is_idle():
            self.waveform_seek.set_time(0.0, dur_hint)
        self.waveform_seek.set_ab_markers(self._ab_a, self._ab_b)

    def _on_wave_ready(self, path: str, peaks: list[float]) -> None:
        self._wave_cache[path] = peaks
        if path == self._current_track_path:
            self.waveform_seek.set_peaks(peaks)

    def _on_art_ready(self, path: str, raw: bytes | None) -> None:
        if raw:
            pix = QPixmap()
            if pix.loadFromData(raw):
                self._art_cache[path] = pix
                if path == self._current_track_path:
                    self._apply_art_pixmap(pix)
                return
        if path == self._current_track_path:
            self.lbl_art.clear_art()
            self.stage_view.set_art(None)
            self._shell.set_ambient_pixmap(None)

    def _apply_art_pixmap(self, pix: QPixmap) -> None:
        self.lbl_art.set_art(pix)
        self.stage_view.set_art(pix)
        path = self._current_track_path
        glow = self._glow_cache.get(path)
        if glow is None:
            glow = make_ambient_glow_pixmap(pix)
            if not glow.isNull() and path:
                self._glow_cache[path] = glow
        self._shell.set_ambient_pixmap(glow)

    def _load_lyrics_for_current(self, force: bool = False) -> None:
        path = self._current_track_path
        if not path:
            return
        t = self._tracks_by_path.get(path)
        title = t.title if t else Path(path).stem
        artist = t.artist if t else ""
        album = t.album if t else ""
        dur = t.duration if t else self._engine.duration()
        key = f"{path}|{title}|{artist}"
        if not force and key == self._lyrics_track_key:
            return
        self._lyrics_track_key = key
        self._current_lyric_idx = -1
        self.lbl_lyr_status.setText("Searching lyrics...")
        self.lyrics_list.clear()
        self.lyric_strip_btn.setText("♪  Searching lyrics...")
        self._sync_offset_label()

        def worker() -> None:
            lrc_file_arg = "" if is_online_uri(path) else path
            res = fetch_lyrics_via_bridge(title, artist, album, dur, lrc_file_arg, force=force)
            self._invoker.call.emit(lambda: self._on_lyrics_loaded(key, res))

        threading.Thread(target=worker, daemon=True).start()

    def _on_lyrics_loaded(self, key: str, res: dict[str, Any]) -> None:
        if key != self._lyrics_track_key:
            return
        self._lyrics_data = res
        self._current_lyric_idx = -1
        self.lyrics_list.clear()
        self.stage_view.set_lyrics_data(res)

        if not res.get("found"):
            self.lbl_lyr_status.setText("No Lyrics")
            self.lyric_strip_btn.setText("♪  No lyrics found (click to view)")
            return

        synced = bool(res.get("synced"))
        src = str(res.get("source") or "").strip()
        src_suffix = f" · {src}" if src and src != "none" else ""
        self.lbl_lyr_status.setText(("Synced Lyrics" if synced else "Plain Lyrics") + src_suffix)
        if synced:
            for item in res.get("lines", []):
                sec = float(item.get("time", 0.0))
                txt = str(item.get("text", ""))
                li = QListWidgetItem(f"[{format_duration(sec)}]  {txt}")
                li.setData(Qt.ItemDataRole.UserRole, sec)
                self.lyrics_list.addItem(li)
            self.lyric_strip_btn.setText("♪  Synced lyrics loaded (click to view)")
        else:
            plain = res.get("plainLines") or res.get("plain") or []
            for line in plain:
                li = QListWidgetItem(str(line))
                li.setData(Qt.ItemDataRole.UserRole, -1.0)
                self.lyrics_list.addItem(li)
            self.lyric_strip_btn.setText("♪  Plain lyrics loaded (click to view)")

    def _on_lyric_clicked(self, item: QListWidgetItem) -> None:
        sec = float(item.data(Qt.ItemDataRole.UserRole) or -1.0)
        self._seek_from_lyric_sec(sec)

    def _seek_from_lyric_sec(self, sec: float) -> None:
        if sec >= 0.0 and not self._engine.is_idle():
            off_sec = self._lyrics_offsets_ms.get(self._current_track_path, 0) / 1000.0
            self._engine.seek_abs(max(0.0, sec - off_sec))

    def _jump_to_current_lyric(self) -> None:
        if 0 <= self._current_lyric_idx < self.lyrics_list.count():
            item = self.lyrics_list.item(self._current_lyric_idx)
            rect = self.lyrics_list.visualItemRect(item)
            vh = self.lyrics_list.viewport().height()
            target = self.lyrics_list.verticalScrollBar().value() + rect.center().y() - vh // 2
            smooth_scroll_to(self.lyrics_list, target, 280)

    def _adjust_lyric_offset(self, delta_ms: int) -> None:
        if not self._current_track_path:
            return
        cur = self._lyrics_offsets_ms.get(self._current_track_path, 0)
        nxt = max(-15000, min(15000, cur + delta_ms))
        if nxt == 0:
            self._lyrics_offsets_ms.pop(self._current_track_path, None)
        else:
            self._lyrics_offsets_ms[self._current_track_path] = nxt
        self._sync_offset_label()
        self._save_config()

    def _reset_lyric_offset(self) -> None:
        self._lyrics_offsets_ms.pop(self._current_track_path, None)
        self._sync_offset_label()
        self._save_config()

    def _sync_offset_label(self) -> None:
        ms = self._lyrics_offsets_ms.get(self._current_track_path, 0)
        txt = f"{ms / 1000.0:+.1f}s" if ms != 0 else "0.0s"
        self.btn_lyr_offset.setText(txt)
        self.stage_view.set_offset_text(txt)

    def _edit_lyrics_dialog(self) -> None:
        if not self._current_track_path:
            return
        dlg = QDialog(self)
        dlg.setWindowTitle("Edit / Paste .LRC")
        dlg.resize(460, 420)
        l = QVBoxLayout(dlg)
        ed = QPlainTextEdit()
        if self._lyrics_data.get("synced"):
            lines = []
            for item in self._lyrics_data.get("lines", []):
                sec = float(item.get("time", 0.0))
                m = int(sec // 60)
                s = sec - m * 60
                lines.append(f"[{m:02d}:{s:05.2f}]{item.get('text', '')}")
            ed.setPlainText("\n".join(lines))
        else:
            plain = self._lyrics_data.get("plainLines") or self._lyrics_data.get("plain") or []
            ed.setPlainText("\n".join(plain))
        l.addWidget(ed, 1)

        btns = QHBoxLayout()
        btns.addStretch(1)
        save_b = QPushButton("Save Sidecar .lrc")
        save_b.setProperty("active", True)

        def save_lrc() -> None:
            if is_online_uri(self._current_track_path):
                QMessageBox.information(self, "Lyrics", "Download this track to an Offline playlist first to save a sidecar .lrc file.")
                return
            lrc_path = Path(self._current_track_path).with_suffix(".lrc")
            lrc_path.write_text(ed.toPlainText(), encoding="utf-8")
            dlg.accept()
            self._load_lyrics_for_current(force=True)

        save_b.clicked.connect(save_lrc)
        cancel_b = QPushButton("Cancel")
        cancel_b.clicked.connect(dlg.reject)
        btns.addWidget(save_b)
        btns.addWidget(cancel_b)
        l.addLayout(btns)
        dlg.exec()

    # ── Tick & Live Updates ──────────────────────────────────────

    def _on_tick(self) -> None:
        idle = self._engine.is_idle()
        paused = self._engine.is_paused()
        playing = not idle and not paused
        pos = self._engine.position() if not idle else 0.0
        dur = self._engine.duration() if not idle else 0.0

        live_bands = (
            self._fft.get_bands()
            if (self._visuals.get("live_fft", True) and self._fft.has_recent_signal())
            else None
        )
        self.spectrum.tick(self._dsp.speed, live_bands)
        self.stage_view.spectrum.tick(self._dsp.speed, live_bands)

        if not self._is_scrubbing:
            disp_dur = dur if dur > 0 else (
                self._tracks_by_path[self._current_track_path].duration
                if self._current_track_path in self._tracks_by_path else 0.0
            )
            self.waveform_seek.set_time(pos, disp_dur)

        # A-B Loop enforcement
        if playing and self._ab_a is not None and self._ab_b is not None and pos >= self._ab_b:
            self._engine.seek_abs(self._ab_a)

        # Synced lyric highlight
        if self._lyrics_data.get("found") and self._lyrics_data.get("synced"):
            off = self._lyrics_offsets_ms.get(self._current_track_path, 0) / 1000.0
            eff = pos + off + 0.12
            lines = self._lyrics_data.get("lines", [])
            new_idx = -1
            for i, line in enumerate(lines):
                t = float(line.get("time", -1.0))
                if 0.0 <= t <= eff:
                    new_idx = i
                elif t > eff:
                    break
            if new_idx != self._current_lyric_idx:
                if 0 <= self._current_lyric_idx < self.lyrics_list.count():
                    old_it = self.lyrics_list.item(self._current_lyric_idx)
                    old_it.setForeground(qcolor(Obsidian.TEXT_PRIMARY))
                    old_it.setBackground(QColor(0, 0, 0, 0))
                    old_it.setFont(mono_font(9, bold=False))
                self._current_lyric_idx = new_idx
                if 0 <= new_idx < self.lyrics_list.count():
                    cur_it = self.lyrics_list.item(new_idx)
                    cur_it.setForeground(qcolor(Obsidian.TEXT_BRIGHT))
                    cur_it.setBackground(qcolor(Obsidian.ITEM_ACTIVE))
                    cur_it.setFont(mono_font(9, bold=True))
                    txt = str(lines[new_idx].get("text", ""))
                    if txt and txt != "•••":
                        self.lyric_strip_btn.setText(f"♪  {txt}")
                self.stage_view.set_active_lyric(new_idx)

    # ── Misc Dialogs & Layout Toggles ────────────────────────────

    def _sync_mode_pills(self) -> None:
        in_stage = self.workspace_stack.currentIndex() == 1
        in_discover = (not in_stage) and (self.center_stack.currentIndex() == 1)
        in_playlists = (not in_stage) and (not in_discover)
        self.btn_mode_playlists.setProperty("active", in_playlists)
        self.btn_discover.setProperty("active", in_discover)
        self.btn_stage.setProperty("active", in_stage)
        self._repolish(self.btn_mode_playlists)
        self._repolish(self.btn_discover)
        self._repolish(self.btn_stage)

    def _toggle_stage_mode(self) -> None:
        self._set_stage_mode(self.workspace_stack.currentIndex() != 1)

    def _set_stage_mode(self, enabled: bool) -> None:
        if self._compact_mode and enabled:
            self._toggle_compact_mode()
        target_idx = 1 if enabled else 0
        if self.workspace_stack.currentIndex() != target_idx:
            self.workspace_stack.setCurrentIndex(target_idx)
            w = self.workspace_stack.currentWidget()
            if w is not None:
                fade_in_widget(w, 210)
        self._sync_mode_pills()
        if enabled:
            self.stage_view.set_active_lyric(self._current_lyric_idx)

    def _show_visuals_menu(self) -> None:
        menu = QMenu(self)
        items = [
            ("frosted_glass", "Frosted Glass Backdrop"),
            ("ambient_glow", "Ambient Album-Art Glow"),
            ("live_fft", "Live PipeWire FFT Spectrum"),
            ("frameless", "Frameless macOS Header (takes effect on relaunch)"),
        ]
        for key, label in items:
            act = menu.addAction(label)
            act.setCheckable(True)
            act.setChecked(self._visuals.get(key, True))
            act.triggered.connect(lambda checked, k=key: self._toggle_visual_feature(k, checked))

        menu.addSeparator()
        act_reset = menu.addAction("Disable All Rebuild Visuals")
        act_reset.triggered.connect(self._disable_all_visuals)
        menu.exec(self.btn_visuals.mapToGlobal(QPoint(0, self.btn_visuals.height() + 4)))

    def _toggle_visual_feature(self, key: str, enabled: bool) -> None:
        self._visuals[key] = bool(enabled)
        if key == "frosted_glass":
            self._shell.set_frosted(enabled)
        elif key == "ambient_glow":
            self._shell.set_ambient_enabled(enabled)
        elif key == "live_fft":
            if enabled:
                self._fft.start()
            else:
                self._fft.stop()
        self._save_config()

    def _disable_all_visuals(self) -> None:
        for key in ("frosted_glass", "ambient_glow", "live_fft", "frameless"):
            self._visuals[key] = False
        self._shell.set_frosted(False)
        self._shell.set_ambient_enabled(False)
        self._fft.stop()
        if self.workspace_stack.currentIndex() == 1:
            self._set_stage_mode(False)
        self._save_config()

    def _toggle_left_pane(self) -> None:
        vis = not self.left_pane.isVisible()
        self.btn_lib_toggle.setProperty("active", vis)
        self._repolish(self.btn_lib_toggle)
        animate_pane_visibility(self.left_pane, vis, remembered_width=270, duration_ms=230)

    def _toggle_right_pane(self) -> None:
        vis = not self.right_pane.isVisible()
        self.btn_drawer_toggle.setProperty("active", vis)
        self._repolish(self.btn_drawer_toggle)
        animate_pane_visibility(self.right_pane, vis, remembered_width=290, duration_ms=230)

    def _open_lyrics_drawer(self) -> None:
        if not self.right_pane.isVisible():
            self._toggle_right_pane()
        self.right_tabs.setCurrentIndex(0)

    def _toggle_compact_mode(self) -> None:
        self._compact_mode = not self._compact_mode
        old_anim = getattr(self, "_compact_anim", None)
        if old_anim is not None:
            old_anim.stop()

        if self._compact_mode:
            self._normal_geo = self.saveGeometry()
            self.workspace_stack.setVisible(False)
            self.setMinimumHeight(145)
            target_h = 172
        else:
            self.workspace_stack.setVisible(True)
            self.setMinimumHeight(520)
            target_h = 800
            if self._normal_geo:
                self.restoreGeometry(self._normal_geo)
                target_h = self.height()

        anim = QPropertyAnimation(self, b"size", self)
        anim.setDuration(220)
        anim.setStartValue(self.size())
        anim.setEndValue(QSize(self.width(), target_h))
        anim.setEasingCurve(QEasingCurve.Type.OutCubic)
        self._compact_anim = anim
        anim.start()

        self.btn_compact.setProperty("active", self._compact_mode)
        self._repolish(self.btn_compact)

    def _show_file_info_dialog(self, path: str) -> None:
        t = self._tracks_by_path.get(path)
        if not t:
            return
        if is_online_uri(path):
            info = (
                f"URI: {t.path}\n"
                f"Source: {t.codec}\n"
                f"Source URL: {t.source_url}\n"
                f"Title: {t.title}\n"
                f"Artist: {t.artist}\n"
                f"Album: {t.album}\n"
                f"Duration: {format_duration(t.duration)}\n"
                f"Play Count: {t.play_count}"
            )
        else:
            info = (
                f"File: {t.path}\n"
                f"Title: {t.title}\n"
                f"Artist: {t.artist}\n"
                f"Album: {t.album}\n"
                f"Genre: {t.genre}\n"
                f"Year: {t.year}\n"
                f"Duration: {format_duration(t.duration)}\n"
                f"Format: {t.codec} · {t.samplerate} Hz · {t.bitrate} kbps\n"
                f"Size: {t.size_bytes / (1024 * 1024):.2f} MB\n"
                f"Play Count: {t.play_count}"
            )
        QMessageBox.information(self, "Track Info", info)

    def _open_containing_folder(self, path: str) -> None:
        folder = str(Path(path).parent)
        subprocess.Popen(["xdg-open", folder], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def _update_status_bar(self) -> None:
        pl = self._get_playlist(self._active_view_playlist_id)
        if self._active_downloads > 0:
            dl_prefix = f"Downloading ({self._active_downloads}) · "
        else:
            dl_prefix = ""
        if pl:
            tot = sum(self._tracks_by_path[p].duration for p in pl.track_paths if p in self._tracks_by_path)
            kind_lbl = "Online" if pl.kind == "online" else "Offline"
            self.lbl_status_left.setText(f"{dl_prefix}{pl.name} [{kind_lbl}]: {len(pl.track_paths)} tracks · {format_duration(tot)} | Library: {len(self._all_tracks)}")
        else:
            self.lbl_status_left.setText(f"{dl_prefix}Library: {len(self._all_tracks)} tracks")

        tags: list[str] = []
        if self._dsp.eq_enabled:
            tags.append(f"EQ:{self._dsp.eq_preset}")
        if abs(self._dsp.speed - 1.0) > 0.01:
            tags.append(f"Spd:{self._dsp.speed:.2f}x")
        if abs(self._dsp.tempo - 1.0) > 0.01:
            tags.append(f"Tmp:{self._dsp.tempo:.2f}x")
        if abs(self._dsp.pitch_semitones) > 0.05:
            tags.append(f"Pit:{self._dsp.pitch_semitones:+.1f}")
        for name, val in [("Echo", self._dsp.echo), ("Rev", self._dsp.reverb), ("Bass", self._dsp.bass), ("Flg", self._dsp.flanger), ("Chr", self._dsp.chorus)]:
            if val > 0.5:
                tags.append(f"{name}:{int(val)}%")
        if self._dsp.voice_remover:
            tags.append("NoVoice")
        if self._dsp.remove_silence:
            tags.append("TrimSil")
        if getattr(self, "_http_active", False):
            tags.append("API:19122")
        self.lbl_status_dsp.setText("  |  ".join(tags) if tags else "DSP: Bypass")

    # ── Spotify-Style Online Search & Offline Downloader ─────────

    def _toggle_discover_view(self) -> None:
        self._set_discover_mode(self.center_stack.currentIndex() != 1)

    def _set_discover_mode(self, enabled: bool) -> None:
        if self.workspace_stack.currentIndex() == 1:
            self._set_stage_mode(False)
        target_idx = 1 if enabled else 0
        if self.center_stack.currentIndex() != target_idx:
            self.center_stack.setCurrentIndex(target_idx)
            w = self.center_stack.currentWidget()
            if w is not None:
                fade_in_widget(w, 190)
        self._sync_mode_pills()
        if enabled:
            self._refresh_target_combos()
            self.txt_online_search.setFocus()
            if not self._search_results:
                self._browse_genre_tag("Trending")

    def _set_search_mode(self, mode: str) -> None:
        self._search_mode = mode
        for mid, btn in self._source_btns:
            btn.setProperty("active", mid == mode)
            self._repolish(btn)
        if self.txt_online_search.text().strip():
            self._run_online_search()

    def _browse_genre_tag(self, tag: str) -> None:
        self._search_req_id += 1
        req_id = self._search_req_id
        self.lbl_search_status.setText(f"Browsing {tag}...")
        mode = self._search_mode

        def worker() -> None:
            try:
                items = browse_genre(tag, mode=mode, limit=24)
                err = ""
            except Exception as e:
                items = []
                err = str(e)
            self._invoker.call.emit(lambda: self._on_search_finished(req_id, f"Genre: {tag}", items, err))

        threading.Thread(target=worker, daemon=True).start()

    def _run_online_search(self) -> None:
        q = self.txt_online_search.text().strip()
        if not q:
            return
        self._search_req_id += 1
        req_id = self._search_req_id
        self.lbl_search_status.setText(f"Searching '{q}' ({self._search_mode})...")
        mode = self._search_mode

        def worker() -> None:
            try:
                items = search_music(q, mode=mode, limit=25)
                err = ""
            except Exception as e:
                items = []
                err = str(e)
            self._invoker.call.emit(lambda: self._on_search_finished(req_id, f"Results for '{q}'", items, err))

        threading.Thread(target=worker, daemon=True).start()

    def _on_search_finished(self, req_id: int, heading: str, items: list[OnlineTrack], err: str) -> None:
        if req_id != self._search_req_id:
            return
        self._search_results = items
        if err:
            self.lbl_search_status.setText(f"Search error: {err[:90]}")
        elif not items:
            self.lbl_search_status.setText(f"{heading} — 0 matches")
        else:
            self.lbl_search_status.setText(f"{heading} — {len(items)} tracks (double-click to stream)")
        self._render_search_results()

    def _render_search_results(self) -> None:
        self.search_table.setRowCount(0)
        self.search_table.setRowCount(len(self._search_results))
        for r_idx, tr in enumerate(self._search_results):
            # Col 0: Artwork thumbnail
            art_item = QTableWidgetItem()
            art_item.setData(Qt.ItemDataRole.UserRole, r_idx)
            if tr.uri in self._search_art_cache:
                art_item.setIcon(QIcon(self._search_art_cache[tr.uri]))
            elif tr.artwork_url:
                def fetch_thumb(idx: int, uri: str, url: str) -> None:
                    raw = fetch_remote_bytes(url)
                    if raw:
                        self._invoker.call.emit(lambda: self._on_search_thumb_ready(idx, uri, raw))
                threading.Thread(target=fetch_thumb, args=(r_idx, tr.uri, tr.artwork_url), daemon=True).start()
            self.search_table.setItem(r_idx, 0, art_item)

            # Col 1: Title + Artist
            title_item = QTableWidgetItem(f"{tr.title}\n{tr.artist}")
            title_item.setData(Qt.ItemDataRole.UserRole, r_idx)
            title_item.setFont(mono_font(9))
            self.search_table.setItem(r_idx, 1, title_item)

            # Col 2: Album / Subtitle
            alb_item = QTableWidgetItem(tr.album or tr.subtitle or "")
            alb_item.setForeground(qcolor(Obsidian.TEXT_SECONDARY))
            alb_item.setData(Qt.ItemDataRole.UserRole, r_idx)
            self.search_table.setItem(r_idx, 2, alb_item)

            # Col 3: Source badge
            src_item = QTableWidgetItem(tr.source)
            src_item.setTextAlignment(Qt.AlignmentFlag.AlignCenter)
            src_item.setForeground(qcolor(Obsidian.TEXT_MUTED))
            src_item.setData(Qt.ItemDataRole.UserRole, r_idx)
            self.search_table.setItem(r_idx, 3, src_item)

            # Col 4: Duration
            dur_item = QTableWidgetItem(format_duration(tr.duration) if tr.duration > 0 else "--:--")
            dur_item.setTextAlignment(Qt.AlignmentFlag.AlignCenter)
            dur_item.setForeground(qcolor(Obsidian.TEXT_MUTED))
            dur_item.setData(Qt.ItemDataRole.UserRole, r_idx)
            self.search_table.setItem(r_idx, 4, dur_item)

            # Col 5: Action buttons (Stream / +Online / ↓Offline / +Q)
            act_w = QWidget()
            al = QHBoxLayout(act_w)
            al.setContentsMargins(2, 4, 2, 4)
            al.setSpacing(4)

            btn_play = QPushButton("▶")
            btn_play.setFixedWidth(28)
            btn_play.setToolTip("Stream now")
            btn_play.setStyleSheet("padding: 3px 4px; font-size: 10px;")
            btn_play.clicked.connect(lambda _=False, t=tr: self._stream_online_track(t))
            al.addWidget(btn_play)

            btn_on = QPushButton("+Online")
            btn_on.setToolTip("Add to selected Online playlist")
            btn_on.setStyleSheet("padding: 3px 6px; font-size: 9px;")
            btn_on.clicked.connect(lambda _=False, t=tr: self._add_online_track_to_target(t))
            al.addWidget(btn_on)

            btn_off = QPushButton("↓Offline")
            btn_off.setToolTip("Download into Music folder & add to Offline playlist")
            btn_off.setStyleSheet("padding: 3px 6px; font-size: 9px;")
            btn_off.clicked.connect(lambda _=False, t=tr: self._download_online_track_to_target(t))
            al.addWidget(btn_off)

            btn_q = QPushButton("+Q")
            btn_q.setFixedWidth(28)
            btn_q.setToolTip("Add stream to Queue")
            btn_q.setStyleSheet("padding: 3px 4px; font-size: 9px;")
            btn_q.clicked.connect(lambda _=False, t=tr: self._queue_online_track(t))
            al.addWidget(btn_q)

            self.search_table.setCellWidget(r_idx, 5, act_w)

    def _on_search_thumb_ready(self, row_idx: int, uri: str, raw: bytes) -> None:
        pix = QPixmap()
        if not pix.loadFromData(raw):
            return
        scaled = pix.scaled(36, 36, Qt.AspectRatioMode.KeepAspectRatioByExpanding, Qt.TransformationMode.SmoothTransformation)
        self._search_art_cache[uri] = scaled
        if 0 <= row_idx < self.search_table.rowCount() and row_idx < len(self._search_results):
            if self._search_results[row_idx].uri == uri:
                it = self.search_table.item(row_idx, 0)
                if it:
                    it.setIcon(QIcon(scaled))

    def _on_search_row_double_clicked(self, item: QTableWidgetItem) -> None:
        idx = item.data(Qt.ItemDataRole.UserRole)
        if isinstance(idx, int) and 0 <= idx < len(self._search_results):
            self._stream_online_track(self._search_results[idx])

    def _on_search_context_menu(self, pos: QPoint) -> None:
        item = self.search_table.itemAt(pos)
        if not item:
            return
        idx = item.data(Qt.ItemDataRole.UserRole)
        if not isinstance(idx, int) or not (0 <= idx < len(self._search_results)):
            return
        tr = self._search_results[idx]
        menu = QMenu(self)
        menu.addAction("Stream Now", lambda: self._stream_online_track(tr))
        menu.addAction("Add to Queue", lambda: self._queue_online_track(tr))
        menu.addSeparator()

        on_menu = menu.addMenu("Add to Online Playlist")
        for pl in self._playlists:
            if pl.kind == "online" and not pl.locked:
                on_menu.addAction(pl.name, lambda _=False, pid=pl.id: self._add_online_track_to_playlist(tr, pid))

        off_menu = menu.addMenu("Download to Offline Playlist")
        for pl in self._playlists:
            if pl.kind == "offline" and not pl.locked:
                off_menu.addAction(pl.name, lambda _=False, pid=pl.id: self._download_online_track_to_playlist(tr, pid))

        menu.exec(self.search_table.viewport().mapToGlobal(pos))

    def _register_online_track(self, tr: OnlineTrack) -> TrackInfo:
        existing = self._tracks_by_path.get(tr.uri)
        info = TrackInfo(
            path=tr.uri,
            filename=tr.title,
            folder="Online",
            title=tr.title,
            artist=tr.artist,
            album=tr.album,
            track_num="",
            genre=tr.genre,
            year=tr.year,
            duration=tr.duration,
            bitrate=0,
            samplerate=0,
            codec=tr.source,
            size_bytes=0,
            mtime=0.0,
            date_added=existing.date_added if existing else time.time(),
            play_count=existing.play_count if existing else 0,
            last_played=existing.last_played if existing else 0.0,
            favorite=existing.favorite if existing else False,
            source_kind="online",
            source_url=tr.source_url,
            artwork_url=tr.artwork_url,
        )
        self._store.upsert_online_track(info)
        self._tracks_by_path[info.path] = info
        if all(x.path != info.path for x in self._all_tracks):
            self._all_tracks.append(info)
        return info

    def _stream_online_track(self, tr: OnlineTrack) -> None:
        info = self._register_online_track(tr)
        self._play_path(info.path)

    def _queue_online_track(self, tr: OnlineTrack) -> None:
        info = self._register_online_track(tr)
        self._enqueue_paths([info.path])
        self.lbl_search_status.setText(f"Queued: {tr.artist} - {tr.title}")

    def _add_online_track_to_target(self, tr: OnlineTrack) -> None:
        pid = self.cmb_online_target.currentData()
        if not pid:
            on_pls = [p for p in self._playlists if p.kind == "online" and not p.locked]
            if not on_pls:
                QMessageBox.information(self, "Online Playlist", "Create an unlocked Online playlist first.")
                return
            pid = on_pls[0].id
        self._add_online_track_to_playlist(tr, str(pid))

    def _add_online_track_to_playlist(self, tr: OnlineTrack, playlist_id: str) -> None:
        pl = self._get_playlist(playlist_id)
        if not pl or pl.locked:
            return
        info = self._register_online_track(tr)
        if info.path not in pl.track_paths:
            pl.track_paths.append(info.path)
            self._store.save_playlists(self._playlists)
        self._rebuild_playlist_manager()
        self._rebuild_library_tree()
        if self._active_view_playlist_id == pl.id:
            self._refresh_playlist_table()
        self.lbl_search_status.setText(f"Added to Online [{pl.name}]: {tr.artist} - {tr.title}")

    def _download_online_track_to_target(self, tr: OnlineTrack) -> None:
        pid = self.cmb_offline_target.currentData()
        if not pid:
            off_pls = [p for p in self._playlists if p.kind == "offline" and not p.locked]
            if not off_pls:
                QMessageBox.information(self, "Offline Playlist", "Create an unlocked Offline playlist first.")
                return
            pid = off_pls[0].id
        self._download_online_track_to_playlist(tr, str(pid))

    def _download_saved_uris_to_playlist(self, uris: list[str], target_pl_id: str) -> None:
        for uri in uris:
            t = self._tracks_by_path.get(uri)
            if not t:
                continue
            tr = OnlineTrack(
                uri=t.path,
                title=t.title,
                artist=t.artist,
                album=t.album,
                genre=t.genre,
                year=t.year,
                duration=t.duration,
                source=t.codec or "YTM",
                source_url=t.source_url or f"search://{t.artist} - {t.title}",
                artwork_url=t.artwork_url,
            )
            self._download_online_track_to_playlist(tr, target_pl_id)

    def _download_online_track_to_playlist(self, tr: OnlineTrack, playlist_id: str) -> None:
        pl = self._get_playlist(playlist_id)
        if not pl or pl.locked:
            return
        music_dir = Path(self._library_folders[0]).expanduser() if self._library_folders else (Path.home() / "Music")

        with self._download_lock:
            self._active_downloads += 1
        self.dl_progress.setVisible(True)
        self.dl_progress.setValue(0)
        self.lbl_search_status.setText(f"Downloading to {music_dir}: {tr.artist} - {tr.title}")
        self._update_status_bar()

        def on_prog(pct: int, msg: str) -> None:
            self._invoker.call.emit(lambda: self._on_download_progress(pct, msg))

        def worker() -> None:
            try:
                saved_path = download_track_to_music(tr, music_dir, progress_cb=on_prog)
                err = ""
            except Exception as e:
                saved_path = None
                err = str(e)
            self._invoker.call.emit(lambda: self._on_download_finished(tr, playlist_id, saved_path, err))

        threading.Thread(target=worker, daemon=True).start()

    def _on_download_progress(self, pct: int, msg: str) -> None:
        self.dl_progress.setVisible(True)
        self.dl_progress.setValue(pct)
        self.lbl_search_status.setText(msg)

    def _on_download_finished(self, tr: OnlineTrack, playlist_id: str, saved_path: Path | None, err: str) -> None:
        with self._download_lock:
            self._active_downloads = max(0, self._active_downloads - 1)
            remaining = self._active_downloads
        if remaining == 0:
            self.dl_progress.setVisible(False)

        if err or not saved_path:
            self.lbl_search_status.setText(f"Download failed: {err[:90]}")
            self._update_status_bar()
            return

        sp = str(saved_path)
        self._all_tracks = self._store.ensure_tracks_in_db([sp])
        self._tracks_by_path = {t.path: t for t in self._all_tracks}

        pl = self._get_playlist(playlist_id)
        if pl and not pl.locked and sp not in pl.track_paths:
            pl.track_paths.append(sp)
            self._store.save_playlists(self._playlists)

        self._rebuild_library_tree()
        self._rebuild_playlist_manager()
        if pl and self._active_view_playlist_id == pl.id:
            self._refresh_playlist_table()
        self._update_status_bar()
        pl_name = pl.name if pl else "Offline"
        self.lbl_search_status.setText(f"Saved to Music & added to [{pl_name}]: {saved_path.name}")

    # ── Port 19122 HTTP Compatibility Bridge ─────────────────────

    def _http_get_status(self) -> dict[str, Any]:
        idle = self._engine.is_idle()
        paused = self._engine.is_paused()
        state = "stopped" if idle else ("paused" if paused else "playing")
        pl = self._get_playlist(self._playing_playlist_id) or self._get_playlist(self._active_view_playlist_id)
        pl_idx = self._playlists.index(pl) if (pl and pl in self._playlists) else 0
        t = self._tracks_by_path.get(self._current_track_path)
        pos_in_pl = (pl.track_paths.index(self._current_track_path) + 1) if (pl and self._current_track_path in pl.track_paths) else 0

        playing_track = None
        if self._current_track_path:
            playing_track = {
                "id": pos_in_pl,
                "title": t.title if t else Path(self._current_track_path).stem,
                "artist": t.artist if t else "Local Audio",
                "album": t.album if t else "",
                "file_path": self._current_track_path,
                "position_in_playlist": pos_in_pl,
            }

        return {
            "state": state,
            "active": True,
            "position": self._engine.position() if not idle else 0.0,
            "duration": self._engine.duration() if not idle else (t.duration if t else 0.0),
            "volume": self._engine.get_volume(),
            "speed": self._dsp.speed,
            "shuffle": self._shuffle,
            "repeat": self._repeat_mode != "off",
            "playing_playlist": {
                "id": pl_idx,
                "name": pl.name if pl else "Local files",
                "track_count": len(pl.track_paths) if pl else 0,
            },
            "playing_track": playing_track,
        }

    def _http_get_tracks(self, pl_idx: int) -> list[dict[str, Any]]:
        pl = self._playlists[pl_idx] if (0 <= pl_idx < len(self._playlists)) else self._get_playlist(self._playing_playlist_id)
        if not pl:
            return []
        out = []
        for i, path in enumerate(pl.track_paths):
            t = self._tracks_by_path.get(path)
            out.append({
                "id": i + 1,
                "position_in_playlist": i + 1,
                "title": t.title if t else Path(path).stem,
                "artist": t.artist if t else "Local Audio",
                "album": t.album if t else "",
                "duration": t.duration if t else 0.0,
                "file_path": path,
            })
        return out

    def _http_dispatch_action(self, action: str, data: dict[str, Any]) -> None:
        def run() -> None:
            if action == "play":
                if self._engine.is_idle():
                    self.toggle_play_pause()
                else:
                    self._engine.play()
            elif action == "pause":
                self._engine.pause()
            elif action == "stop":
                self.stop_playback()
            elif action == "next":
                self.play_next()
            elif action == "prev":
                self.play_previous()
            elif action == "shuffle":
                self._toggle_shuffle()
            elif action == "repeat":
                self._cycle_repeat()
            elif action == "seek":
                self._engine.seek_abs(float(data.get("position", 0.0)))
            elif action == "volume":
                self.sl_volume.setValue(max(0, min(100, int(data.get("volume", 80)))))
            elif action == "speed":
                self._set_speed(float(data.get("speed", 1.0)))
            elif action == "play_track":
                pl_idx = int(data.get("playlist_id", 0))
                tr_id = int(data.get("track_id", 1))
                if 0 <= pl_idx < len(self._playlists):
                    self.play_track_at(self._playlists[pl_idx].id, tr_id - 1)

        self._invoker.call.emit(run)

    # ── Helpers & Cleanup ────────────────────────────────────────

    def _get_playlist(self, playlist_id: str | None) -> Playlist | None:
        if not playlist_id:
            return None
        for p in self._playlists:
            if p.id == playlist_id:
                return p
        return None

    @staticmethod
    def _repolish(w: QWidget) -> None:
        w.style().unpolish(w)
        w.style().polish(w)

    def _save_config(self) -> None:
        self._cfg = {
            "dsp": self._dsp.to_dict(),
            "library_folders": self._library_folders,
            "active_playlist_id": self._active_view_playlist_id,
            "last_track_path": self._current_track_path,
            "volume": self._engine.get_volume(),
            "shuffle": self._shuffle,
            "repeat_mode": self._repeat_mode,
            "lyrics_offsets_ms": self._lyrics_offsets_ms,
            "visuals": self._visuals,
        }
        self._store.save_config(self._cfg)

    def closeEvent(self, event) -> None:
        self._save_config()
        self._store.save_playlists(self._playlists)
        self._fft.stop()
        self._http_bridge.stop()
        self._engine.shutdown()
        super().closeEvent(event)
