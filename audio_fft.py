"""Real-time PipeWire/PulseAudio monitor FFT analyzer for AIMP Full."""

from __future__ import annotations

import subprocess
import threading
import time
from typing import Optional

import numpy as np


class PipeWireFftAnalyzer:
    """Captures the default sink monitor via parec and computes 32 log-spaced FFT bands."""

    SAMPLE_RATE = 44100
    CHUNK_SAMPLES = 1024
    NUM_BANDS = 32

    def __init__(self, num_bands: int = NUM_BANDS) -> None:
        self._num_bands = num_bands
        self._lock = threading.Lock()
        self._bands = [0.0] * num_bands
        self._running = False
        self._thread: Optional[threading.Thread] = None
        self._proc: Optional[subprocess.Popen[bytes]] = None
        self._last_signal_ts = 0.0

        self._window = np.hanning(self.CHUNK_SAMPLES).astype(np.float32)
        freqs = np.fft.rfftfreq(self.CHUNK_SAMPLES, d=1.0 / self.SAMPLE_RATE)
        edges = np.geomspace(38.0, 15500.0, num_bands + 1)
        self._bin_slices: list[tuple[int, int]] = []
        for i in range(num_bands):
            lo = int(np.searchsorted(freqs, edges[i], side="left"))
            hi = int(np.searchsorted(freqs, edges[i + 1], side="right"))
            if hi <= lo:
                hi = min(len(freqs), lo + 1)
            self._bin_slices.append((lo, hi))

    def start(self) -> None:
        if self._running:
            return
        self._running = True
        self._thread = threading.Thread(target=self._run_loop, daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._running = False
        proc = self._proc
        self._proc = None
        if proc is not None:
            try:
                proc.terminate()
                proc.wait(timeout=0.5)
            except Exception:
                try:
                    proc.kill()
                except Exception:
                    pass
        with self._lock:
            self._bands = [0.0] * self._num_bands

    def get_bands(self) -> list[float]:
        with self._lock:
            return list(self._bands)

    def has_recent_signal(self, max_age_sec: float = 0.6) -> bool:
        return (time.monotonic() - self._last_signal_ts) <= max_age_sec

    @staticmethod
    def _default_monitor_source() -> str | None:
        try:
            out = subprocess.check_output(
                ["pactl", "get-default-sink"],
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=1.5,
            ).strip()
            if out:
                return f"{out}.monitor"
        except Exception:
            pass
        return None

    def _run_loop(self) -> None:
        chunk_bytes = self.CHUNK_SAMPLES * 4  # float32 mono
        smooth = np.zeros(self._num_bands, dtype=np.float32)

        while self._running:
            cmd = [
                "parec",
                "--format=float32le",
                f"--rate={self.SAMPLE_RATE}",
                "--channels=1",
                "--latency-msec=25",
            ]
            mon = self._default_monitor_source()
            if mon:
                cmd.extend(["-d", mon])

            try:
                proc = subprocess.Popen(
                    cmd,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL,
                )
                self._proc = proc
                assert proc.stdout is not None

                while self._running:
                    raw = proc.stdout.read(chunk_bytes)
                    if not raw or len(raw) < chunk_bytes:
                        break
                    samples = np.frombuffer(raw, dtype=np.float32)
                    peak = float(np.max(np.abs(samples)))
                    if peak < 1e-5:
                        smooth *= 0.78
                        with self._lock:
                            self._bands = [float(x) for x in smooth]
                        continue

                    self._last_signal_ts = time.monotonic()
                    spec = np.abs(np.fft.rfft(samples * self._window))

                    raw_bands = np.zeros(self._num_bands, dtype=np.float32)
                    for i, (lo, hi) in enumerate(self._bin_slices):
                        if hi > lo:
                            # Perceptual RMS energy + slight high-frequency tilt compensation
                            val = float(np.sqrt(np.mean(spec[lo:hi] ** 2)))
                            tilt = 1.0 + (i / max(1, self._num_bands - 1)) * 1.4
                            db = 20.0 * np.log10(max(1e-6, val * tilt / 18.0))
                            # Map [-48 dB .. +4 dB] -> [0.0 .. 1.0]
                            norm = max(0.0, min(1.0, (db + 48.0) / 52.0))
                            raw_bands[i] = norm

                    # Fast attack, smooth macOS-style exponential release
                    for i in range(self._num_bands):
                        if raw_bands[i] > smooth[i]:
                            smooth[i] += (raw_bands[i] - smooth[i]) * 0.65
                        else:
                            smooth[i] += (raw_bands[i] - smooth[i]) * 0.24

                    with self._lock:
                        self._bands = [float(x) for x in smooth]
            except Exception:
                pass
            finally:
                if self._proc is not None:
                    try:
                        self._proc.terminate()
                    except Exception:
                        pass
                    self._proc = None

            if self._running:
                time.sleep(0.5)
