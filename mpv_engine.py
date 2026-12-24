"""Headless libmpv audio engine with real-time AIMP Sound Effects DSP pipeline."""

from __future__ import annotations

import ctypes
import ctypes.util
import locale
import os
import sys
import threading
import time
from dataclasses import asdict, dataclass, field
from typing import Any

from PySide6.QtCore import QObject, Signal

from theme import DEFAULT_EQ_PRESETS, EQ_FREQS


def _load_libmpv() -> ctypes.CDLL:
    """Load libmpv across Linux, Windows, and macOS (including PyInstaller bundles)."""
    if sys.platform == "win32":
        names = ["libmpv-2.dll", "mpv-2.dll", "mpv-1.dll", "libmpv.dll"]
    elif sys.platform == "darwin":
        names = [
            "libmpv.2.dylib",
            "libmpv.dylib",
            "/opt/homebrew/lib/libmpv.2.dylib",
            "/opt/homebrew/lib/libmpv.dylib",
            "/usr/local/lib/libmpv.2.dylib",
            "/usr/local/lib/libmpv.dylib",
        ]
    else:
        names = ["libmpv.so.2", "libmpv.so.1", "libmpv.so"]

    search_dirs: list[str] = []
    meipass = getattr(sys, "_MEIPASS", None)
    if meipass:
        search_dirs.append(meipass)
        search_dirs.append(os.path.join(meipass, "lib"))
    exe_dir = os.path.dirname(os.path.abspath(sys.executable))
    search_dirs.append(exe_dir)
    search_dirs.append(os.path.join(os.path.dirname(exe_dir), "Frameworks"))

    for d in search_dirs:
        for name in names:
            if os.path.isabs(name):
                continue
            cand = os.path.join(d, name)
            if os.path.exists(cand):
                return ctypes.CDLL(cand)

    for name in names:
        try:
            return ctypes.CDLL(name)
        except OSError:
            pass

    found = ctypes.util.find_library("mpv")
    if found:
        return ctypes.CDLL(found)
    raise RuntimeError(f"Could not locate libmpv shared library on {sys.platform}")


_lib = _load_libmpv()

_MPV_FORMAT_NONE = 0
_MPV_FORMAT_STRING = 1
_MPV_FORMAT_FLAG = 3
_MPV_FORMAT_INT64 = 4
_MPV_FORMAT_DOUBLE = 5

_MPV_EVENT_NONE = 0
_MPV_EVENT_SHUTDOWN = 1
_MPV_EVENT_END_FILE = 7
_MPV_EVENT_FILE_LOADED = 8
_MPV_EVENT_PROPERTY_CHANGE = 22

_MPV_END_FILE_REASON_EOF = 0
_MPV_END_FILE_REASON_ERROR = 4


class _MpvEvent(ctypes.Structure):
    _fields_ = [
        ("event_id", ctypes.c_int),
        ("error", ctypes.c_int),
        ("reply_userdata", ctypes.c_uint64),
        ("data", ctypes.c_void_p),
    ]


class _MpvEventProperty(ctypes.Structure):
    _fields_ = [
        ("name", ctypes.c_char_p),
        ("format", ctypes.c_int),
        ("data", ctypes.c_void_p),
    ]


class _MpvEventEndFile(ctypes.Structure):
    _fields_ = [
        ("reason", ctypes.c_int),
        ("error", ctypes.c_int),
        ("playlist_entry_id", ctypes.c_int64),
        ("playlist_insert_id", ctypes.c_int64),
        ("playlist_insert_num_entries", ctypes.c_int),
    ]


_lib.mpv_create.restype = ctypes.c_void_p
_lib.mpv_initialize.argtypes = [ctypes.c_void_p]
_lib.mpv_initialize.restype = ctypes.c_int
_lib.mpv_terminate_destroy.argtypes = [ctypes.c_void_p]
_lib.mpv_set_option_string.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_char_p]
_lib.mpv_set_option_string.restype = ctypes.c_int
_lib.mpv_set_property_string.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_char_p]
_lib.mpv_set_property_string.restype = ctypes.c_int
_lib.mpv_set_property.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_int, ctypes.c_void_p]
_lib.mpv_set_property.restype = ctypes.c_int
_lib.mpv_get_property.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_int, ctypes.c_void_p]
_lib.mpv_get_property.restype = ctypes.c_int
_lib.mpv_get_property_string.argtypes = [ctypes.c_void_p, ctypes.c_char_p]
_lib.mpv_get_property_string.restype = ctypes.c_void_p
_lib.mpv_free.argtypes = [ctypes.c_void_p]
_lib.mpv_command.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_char_p)]
_lib.mpv_command.restype = ctypes.c_int
_lib.mpv_observe_property.argtypes = [ctypes.c_void_p, ctypes.c_uint64, ctypes.c_char_p, ctypes.c_int]
_lib.mpv_observe_property.restype = ctypes.c_int
_lib.mpv_wait_event.argtypes = [ctypes.c_void_p, ctypes.c_double]
_lib.mpv_wait_event.restype = ctypes.POINTER(_MpvEvent)


@dataclass
class DspState:
    eq_enabled: bool = False
    eq_preset: str = "Flat"
    eq_preamp: float = 0.0
    eq_bands: list[float] = field(default_factory=lambda: [0.0] * 20)
    custom_presets: dict[str, dict[str, Any]] = field(default_factory=dict)

    # Speed/Tempo/Pitch (General tab)
    speed: float = 1.0          # 0.25 .. 3.00 (tape speed + pitch)
    tempo: float = 1.0          # 0.25 .. 3.00 (time stretch, pitch preserved)
    pitch_semitones: float = 0.0  # -12.0 .. +12.0

    # General effects (0..100)
    echo: float = 0.0
    reverb: float = 0.0
    flanger: float = 0.0
    chorus: float = 0.0
    bass: float = 0.0
    stereo_enhancer: float = 0.0
    voice_remover: bool = False
    balance: float = 0.0        # -100 .. +100

    # Fading / Volume / Mixing / Remove Silence
    fade_pause_resume: bool = True
    fade_seek: bool = True
    crossfade_ms: int = 0
    auto_normalize: bool = False
    soft_limiter: bool = True
    replaygain_mode: str = "no"  # no, track, album
    remove_silence: bool = False
    silence_threshold_db: float = -48.0

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "DspState":
        defaults = cls()
        kw: dict[str, Any] = {}
        for k, v in asdict(defaults).items():
            if k in data:
                kw[k] = data[k]
        st = cls(**kw)
        if len(st.eq_bands) != 20:
            st.eq_bands = (st.eq_bands + [0.0] * 20)[:20]
        return st

    def apply_preset(self, name: str) -> None:
        if name in self.custom_presets:
            entry = self.custom_presets[name]
            self.eq_preamp = float(entry.get("preamp", 0.0))
            bands = list(entry.get("bands", [0.0] * 20))
            self.eq_bands = (bands + [0.0] * 20)[:20]
            self.eq_preset = name
        elif name in DEFAULT_EQ_PRESETS:
            pre, bands = DEFAULT_EQ_PRESETS[name]
            self.eq_preamp = float(pre)
            self.eq_bands = list(bands)
            self.eq_preset = name


class MpvEngine(QObject):
    trackEnded = Signal()
    fileLoaded = Signal()
    pauseChanged = Signal(bool)
    audioInfoChanged = Signal(str)
    errorOccurred = Signal(str)

    def __init__(self, parent: QObject | None = None) -> None:
        super().__init__(parent)
        self._lock = threading.RLock()
        self._running = True
        self._dsp = DspState()
        self._volume = 80
        self._muted = False
        self._sample_rate = 48000
        self._fade_token = 0

        # libmpv strictly requires LC_NUMERIC="C" (Qt QApplication overrides locale)
        locale.setlocale(locale.LC_NUMERIC, "C")
        self._handle = _lib.mpv_create()
        if not self._handle:
            raise RuntimeError("Failed to create libmpv instance")

        for opt, val in [
            ("vid", "no"),
            ("audio-display", "no"),
            ("gapless-audio", "yes"),
            ("volume-max", "150"),
            ("keep-open", "no"),
            ("softvol", "yes"),
            ("terminal", "no"),
            ("ytdl", "no"),
            ("cache", "yes"),
            ("demuxer-max-bytes", "32MiB"),
        ]:
            _lib.mpv_set_option_string(self._handle, opt.encode(), val.encode())

        if _lib.mpv_initialize(self._handle) < 0:
            raise RuntimeError("Failed to initialize libmpv")

        _lib.mpv_observe_property(self._handle, 1, b"pause", _MPV_FORMAT_FLAG)
        _lib.mpv_observe_property(self._handle, 2, b"audio-params/samplerate", _MPV_FORMAT_INT64)

        self.set_volume(self._volume)
        self._event_thread = threading.Thread(target=self._event_loop, daemon=True)
        self._event_thread.start()

    @property
    def dsp(self) -> DspState:
        return self._dsp

    def set_dsp(self, dsp: DspState) -> None:
        self._dsp = dsp
        self.apply_dsp()

    def load_file(self, path: str, paused: bool = False) -> None:
        with self._lock:
            self._set_flag("pause", paused)
            self._command("loadfile", path, "replace")
            if not paused:
                self._set_flag("pause", False)

    def play(self) -> None:
        with self._lock:
            if self._dsp.fade_pause_resume and self.is_paused():
                self._set_double("volume", 0.0)
                self._set_flag("pause", False)
                self._ramp_volume_async(0.0, float(self._effective_volume()), 130)
            else:
                self._set_flag("pause", False)
                self._set_double("volume", float(self._effective_volume()))

    def pause(self) -> None:
        with self._lock:
            if self._dsp.fade_pause_resume and not self.is_paused():
                cur_vol = float(self._effective_volume())
                self._ramp_pause_async(cur_vol, 110)
            else:
                self._set_flag("pause", True)

    def toggle_pause(self) -> None:
        if self.is_paused():
            self.play()
        else:
            self.pause()

    def stop(self) -> None:
        with self._lock:
            self._command("stop")

    def seek_abs(self, seconds: float) -> None:
        sec = max(0.0, seconds)
        with self._lock:
            if self._dsp.fade_seek and not self.is_paused():
                self._fade_token += 1
                tok = self._fade_token
                eff = float(self._effective_volume())
                self._set_double("volume", eff * 0.25)
                self._command("seek", f"{sec:.3f}", "absolute+exact")
                self._ramp_volume_async(eff * 0.25, eff, 90, token=tok)
            else:
                self._command("seek", f"{sec:.3f}", "absolute+exact")

    def set_volume(self, vol: int) -> None:
        self._volume = max(0, min(100, int(vol)))
        with self._lock:
            self._set_double("volume", float(self._effective_volume()))

    def get_volume(self) -> int:
        return self._volume

    def set_muted(self, muted: bool) -> None:
        self._muted = bool(muted)
        with self._lock:
            self._set_double("volume", float(self._effective_volume()))

    def is_muted(self) -> bool:
        return self._muted

    def is_paused(self) -> bool:
        val = self._get_flag("pause")
        return True if val is None else val

    def is_idle(self) -> bool:
        val = self._get_flag("idle-active")
        return True if val is None else val

    def position(self) -> float:
        return max(0.0, self._get_double("time-pos") or 0.0)

    def duration(self) -> float:
        return max(0.0, self._get_double("duration") or 0.0)

    def audio_info_text(self) -> str:
        codec = (self._get_string("audio-codec-name") or "").upper()
        sr = self._get_int("audio-params/samplerate") or 0
        ch = self._get_int("audio-params/channel-count") or 0
        br = self._get_double("audio-bitrate") or 0.0
        parts = []
        if codec:
            parts.append(codec)
        if sr > 0:
            parts.append(f"{sr / 1000.0:.1f} kHz")
        if br > 0:
            parts.append(f"{int(round(br / 1000.0))} kbps")
        if ch > 0:
            parts.append("Stereo" if ch == 2 else ("Mono" if ch == 1 else f"{ch}ch"))
        return " · ".join(parts)

    def apply_dsp(self) -> None:
        d = self._dsp
        with self._lock:
            # Speed / Tempo / Pitch math
            speed = max(0.25, min(3.0, float(d.speed)))
            tempo = max(0.25, min(3.0, float(d.tempo)))
            pitch_st = max(-12.0, min(12.0, float(d.pitch_semitones)))
            combined_speed = max(0.25, min(4.0, speed * tempo))

            use_rubberband = abs(pitch_st) > 0.05 or (abs(speed - 1.0) > 0.01 and abs(tempo - 1.0) > 0.01)

            if use_rubberband:
                self._set_property_str("audio-pitch-correction", "yes")
            elif abs(tempo - 1.0) > 0.01:
                # Tempo mode preserves pitch
                self._set_property_str("audio-pitch-correction", "yes")
            else:
                # Tape speed mode shifts pitch naturally with speed (up to 3.00x)
                self._set_property_str("audio-pitch-correction", "no")

            self._set_double("speed", combined_speed)
            self._set_property_str("replaygain", d.replaygain_mode if d.replaygain_mode in ("no", "track", "album") else "no")

            # Build libavfilter graph
            lavfi_parts: list[str] = []
            max_eq_freq = max(8000.0, self._sample_rate * 0.47)

            if d.eq_enabled:
                if abs(d.eq_preamp) > 0.05:
                    lavfi_parts.append(f"volume={d.eq_preamp:.2f}dB")
                for freq, gain in zip(EQ_FREQS, d.eq_bands):
                    if abs(gain) > 0.05 and freq < max_eq_freq:
                        lavfi_parts.append(f"equalizer=f={freq}:t=q:w=2.4:g={gain:.2f}")

            if d.bass > 0.5:
                g = (d.bass / 100.0) * 14.0
                lavfi_parts.append(f"bass=g={g:.2f}:f=95:w=0.6")

            if d.echo > 0.5:
                amt = d.echo / 100.0
                delay_ms = int(60 + amt * 220)
                decay = round(0.15 + amt * 0.5, 2)
                lavfi_parts.append(f"aecho=0.8:0.88:{delay_ms}:{decay}")

            if d.reverb > 0.5:
                amt = d.reverb / 100.0
                d1 = int(35 + amt * 55)
                d2 = int(75 + amt * 110)
                dec1 = round(0.2 + amt * 0.42, 2)
                dec2 = round(0.15 + amt * 0.35, 2)
                lavfi_parts.append(f"aecho=0.8:0.85:{d1}|{d2}:{dec1}|{dec2}")

            if d.flanger > 0.5:
                amt = d.flanger / 100.0
                depth = round(1.0 + amt * 7.0, 2)
                regen = round(amt * 50.0, 1)
                lavfi_parts.append(f"flanger=delay=0:depth={depth}:regen={regen}:width=71:speed=0.5")

            if d.chorus > 0.5:
                amt = d.chorus / 100.0
                decay = round(0.2 + amt * 0.45, 2)
                depth = round(0.5 + amt * 2.5, 2)
                lavfi_parts.append(f"chorus=0.7:0.9:50|60:{decay}|{decay * 0.8:.2f}:0.25|0.35:{depth}|{depth}")

            if d.stereo_enhancer > 0.5:
                m = round(1.0 + (d.stereo_enhancer / 100.0) * 2.2, 2)
                lavfi_parts.append(f"extrastereo=m={m}")

            if d.voice_remover:
                lavfi_parts.append("stereotools=mode=ms>lr:mlev=0.0")

            if abs(d.balance) > 0.5:
                b = max(-100.0, min(100.0, d.balance)) / 100.0
                left_g = min(1.0, 1.0 - b) if b > 0 else 1.0
                right_g = min(1.0, 1.0 + b) if b < 0 else 1.0
                lavfi_parts.append(f"pan=stereo|c0={left_g:.3f}*c0|c1={right_g:.3f}*c1")

            if d.remove_silence:
                thr = max(-70.0, min(-15.0, float(d.silence_threshold_db)))
                lavfi_parts.append(
                    f"silenceremove=start_periods=1:start_threshold={thr:.1f}dB:stop_periods=-1:stop_threshold={thr:.1f}dB:stop_duration=0.35"
                )

            if d.auto_normalize:
                lavfi_parts.append("dynaudnorm=f=150:g=15:p=0.9:m=6.0")

            if d.soft_limiter and lavfi_parts:
                # Transparent lookahead limiter with Auto Release Control (asc=1) and slow
                # release so +15dB EQ preamp boosts headroom without waveshaper fuzz or 50ms pumping.
                lavfi_parts.append("alimiter=limit=0.98:attack=5:release=350:asc=1:asc_level=1.0")

            filters: list[str] = []
            if lavfi_parts:
                filters.append(f"lavfi=[{','.join(lavfi_parts)}]")

            if use_rubberband:
                pitch_scale = speed * (2.0 ** (pitch_st / 12.0))
                pitch_scale = max(0.25, min(4.0, pitch_scale))
                filters.append(f"rubberband=pitch-scale={pitch_scale:.5f}:pitch=consistency")

            af_str = ",".join(filters)
            rc = self._set_property_str("af", af_str)
            if rc < 0 and af_str:
                # Fallback without rubberband/alimiter if a rare codec complains
                self._set_property_str("af", "")
                self.errorOccurred.emit("DSP filter fallback applied")

    def shutdown(self) -> None:
        self._running = False
        with self._lock:
            if self._handle:
                _lib.mpv_terminate_destroy(self._handle)
                self._handle = None

    # ── Internal helpers ──────────────────────────────────────────

    def _effective_volume(self) -> float:
        if self._muted or self._volume <= 0:
            return 0.0
        # libmpv applies cubic volume scaling ((v/100)^3), making 50-80% noticeably
        # quieter than AIMP/BASS. Compensate to ~(v/100)^1.44 while keeping 100% = 0 dB.
        return 100.0 * ((self._volume / 100.0) ** 0.48)

    def _ramp_volume_async(self, start: float, end: float, duration_ms: int, token: int | None = None) -> None:
        if token is None:
            self._fade_token += 1
            token = self._fade_token

        def worker() -> None:
            steps = 8
            dt = max(0.008, (duration_ms / 1000.0) / steps)
            for i in range(1, steps + 1):
                if not self._running or token != self._fade_token:
                    return
                val = start + (end - start) * (i / steps)
                with self._lock:
                    if self._handle:
                        self._set_double("volume", val)
                time.sleep(dt)

        threading.Thread(target=worker, daemon=True).start()

    def _ramp_pause_async(self, start: float, duration_ms: int) -> None:
        self._fade_token += 1
        token = self._fade_token

        def worker() -> None:
            steps = 7
            dt = max(0.008, (duration_ms / 1000.0) / steps)
            for i in range(1, steps + 1):
                if not self._running or token != self._fade_token:
                    return
                val = start * (1.0 - (i / steps))
                with self._lock:
                    if self._handle:
                        self._set_double("volume", val)
                time.sleep(dt)
            if self._running and token == self._fade_token:
                with self._lock:
                    if self._handle:
                        self._set_flag("pause", True)
                        self._set_double("volume", float(self._effective_volume()))

        threading.Thread(target=worker, daemon=True).start()

    def _command(self, *args: str) -> int:
        if not self._handle:
            return -1
        c_args = (ctypes.c_char_p * (len(args) + 1))(*[a.encode("utf-8") for a in args], None)
        return _lib.mpv_command(self._handle, c_args)

    def _set_property_str(self, name: str, val: str) -> int:
        if not self._handle:
            return -1
        return _lib.mpv_set_property_string(self._handle, name.encode("utf-8"), val.encode("utf-8"))

    def _set_flag(self, name: str, val: bool) -> int:
        if not self._handle:
            return -1
        v = ctypes.c_int(1 if val else 0)
        return _lib.mpv_set_property(self._handle, name.encode("utf-8"), _MPV_FORMAT_FLAG, ctypes.byref(v))

    def _set_double(self, name: str, val: float) -> int:
        if not self._handle:
            return -1
        v = ctypes.c_double(val)
        return _lib.mpv_set_property(self._handle, name.encode("utf-8"), _MPV_FORMAT_DOUBLE, ctypes.byref(v))

    def _get_flag(self, name: str) -> bool | None:
        if not self._handle:
            return None
        v = ctypes.c_int(0)
        if _lib.mpv_get_property(self._handle, name.encode("utf-8"), _MPV_FORMAT_FLAG, ctypes.byref(v)) < 0:
            return None
        return bool(v.value)

    def _get_int(self, name: str) -> int | None:
        if not self._handle:
            return None
        v = ctypes.c_int64(0)
        if _lib.mpv_get_property(self._handle, name.encode("utf-8"), _MPV_FORMAT_INT64, ctypes.byref(v)) < 0:
            return None
        return int(v.value)

    def _get_double(self, name: str) -> float | None:
        if not self._handle:
            return None
        v = ctypes.c_double(0.0)
        if _lib.mpv_get_property(self._handle, name.encode("utf-8"), _MPV_FORMAT_DOUBLE, ctypes.byref(v)) < 0:
            return None
        return float(v.value)

    def _get_string(self, name: str) -> str | None:
        if not self._handle:
            return None
        ptr = _lib.mpv_get_property_string(self._handle, name.encode("utf-8"))
        if not ptr:
            return None
        try:
            return ctypes.string_at(ptr).decode("utf-8", errors="replace")
        finally:
            _lib.mpv_free(ptr)

    def _event_loop(self) -> None:
        while self._running and self._handle:
            ev_ptr = _lib.mpv_wait_event(self._handle, 0.25)
            if not ev_ptr:
                continue
            ev = ev_ptr.contents
            if ev.event_id == _MPV_EVENT_NONE:
                continue
            if ev.event_id == _MPV_EVENT_SHUTDOWN:
                break
            if ev.event_id == _MPV_EVENT_FILE_LOADED:
                sr = self._get_int("audio-params/samplerate") or 48000
                if sr != self._sample_rate and sr > 0:
                    self._sample_rate = sr
                    if self._dsp.eq_enabled:
                        self.apply_dsp()
                self.fileLoaded.emit()
                self.audioInfoChanged.emit(self.audio_info_text())
            elif ev.event_id == _MPV_EVENT_END_FILE and ev.data:
                ef = ctypes.cast(ev.data, ctypes.POINTER(_MpvEventEndFile)).contents
                if ef.reason == _MPV_END_FILE_REASON_EOF:
                    self.trackEnded.emit()
                elif ef.reason == _MPV_END_FILE_REASON_ERROR:
                    self.errorOccurred.emit(f"Playback error ({ef.error})")
            elif ev.event_id == _MPV_EVENT_PROPERTY_CHANGE and ev.data:
                prop = ctypes.cast(ev.data, ctypes.POINTER(_MpvEventProperty)).contents
                pname = prop.name.decode("utf-8", errors="replace") if prop.name else ""
                if pname == "pause" and prop.format == _MPV_FORMAT_FLAG and prop.data:
                    paused = bool(ctypes.cast(prop.data, ctypes.POINTER(ctypes.c_int)).contents.value)
                    self.pauseChanged.emit(paused)
                elif pname == "audio-params/samplerate" and prop.format == _MPV_FORMAT_INT64 and prop.data:
                    sr = int(ctypes.cast(prop.data, ctypes.POINTER(ctypes.c_int64)).contents.value)
                    if sr > 0 and sr != self._sample_rate:
                        self._sample_rate = sr
                        if self._dsp.eq_enabled:
                            self.apply_dsp()
                        self.audioInfoChanged.emit(self.audio_info_text())
