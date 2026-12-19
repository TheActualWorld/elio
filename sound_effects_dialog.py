"""AIMP Sound Effects dialog (General, 20-Band Equalizer + Curve + Presets, Volume, Mixing, Remove Silence)."""

from __future__ import annotations

from PySide6.QtCore import QPointF, Qt, Signal
from PySide6.QtGui import QMouseEvent, QPainter, QPainterPath, QPen
from PySide6.QtWidgets import (
    QCheckBox,
    QComboBox,
    QDialog,
    QFrame,
    QGridLayout,
    QGroupBox,
    QHBoxLayout,
    QInputDialog,
    QLabel,
    QListWidget,
    QPushButton,
    QSlider,
    QTabWidget,
    QVBoxLayout,
    QWidget,
)

from mpv_engine import DspState
from theme import DEFAULT_EQ_PRESETS, EQ_LABELS, Obsidian, mono_font, qcolor


class ResettableSlider(QSlider):
    """QSlider that resets to its default value on right-click or double-click."""

    resetRequested = Signal()

    def __init__(self, orientation: Qt.Orientation, default_val: int = 0, parent: QWidget | None = None) -> None:
        super().__init__(orientation, parent)
        self._default_val = default_val

    def mousePressEvent(self, ev: QMouseEvent) -> None:
        if ev.button() == Qt.MouseButton.RightButton:
            self.setValue(self._default_val)
            self.resetRequested.emit()
            ev.accept()
            return
        super().mousePressEvent(ev)

    def mouseDoubleClickEvent(self, ev: QMouseEvent) -> None:
        if ev.button() == Qt.MouseButton.LeftButton:
            self.setValue(self._default_val)
            self.resetRequested.emit()
            ev.accept()
            return
        super().mouseDoubleClickEvent(ev)


class EqCurveWidget(QWidget):
    """Live frequency response curve graph matching AIMP's Equalizer panel."""

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setMinimumHeight(110)
        self._bands: list[float] = [0.0] * 20
        self._preamp: float = 0.0
        self._enabled: bool = False

    def set_curve(self, preamp: float, bands: list[float], enabled: bool) -> None:
        self._preamp = preamp
        self._bands = (list(bands) + [0.0] * 20)[:20]
        self._enabled = enabled
        self.update()

    def paintEvent(self, _event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        w = self.width()
        h = self.height()

        p.fillRect(0, 0, w, h, qcolor(Obsidian.BG_INPUT))
        p.setPen(QPen(qcolor(Obsidian.BORDER_BASE), 1))
        p.drawRect(0, 0, w - 1, h - 1)

        pad_l, pad_r, pad_t, pad_b = 10, 52, 10, 10
        gw = max(20, w - pad_l - pad_r)
        gh = max(20, h - pad_t - pad_b)

        def db_to_y(db: float) -> float:
            # Scale -15..+30 dB cleanly like AIMP graph
            clamped = max(-15.0, min(30.0, db))
            norm = (30.0 - clamped) / 45.0
            return pad_t + norm * gh

        # Horizontal dB gridlines
        p.setFont(mono_font(8))
        for db, label in [(30.0, "+30.0 dB"), (15.0, "+15.0 dB"), (0.0, "  0.0 dB"), (-15.0, "-15.0 dB")]:
            y = db_to_y(db)
            pen = QPen(
                qcolor(Obsidian.BORDER_BRIGHT if db == 0.0 else Obsidian.BORDER_DIM),
                1,
                Qt.PenStyle.DashLine if db == 0.0 else Qt.PenStyle.SolidLine,
            )
            p.setPen(pen)
            p.drawLine(pad_l, int(y), pad_l + gw, int(y))
            p.setPen(qcolor(Obsidian.TEXT_SECONDARY if db == 0.0 else Obsidian.TEXT_MUTED))
            p.drawText(pad_l + gw + 5, int(y) + 3, label)

        # Vertical band guides
        p.setPen(QPen(qcolor(Obsidian.BORDER_DIM), 1))
        for i in range(len(self._bands)):
            x = pad_l + (i / max(1, len(self._bands) - 1)) * gw
            p.drawLine(int(x), pad_t, int(x), pad_t + gh)

        # Smooth EQ curve
        pts: list[QPointF] = []
        for i, gain in enumerate(self._bands):
            x = pad_l + (i / max(1, len(self._bands) - 1)) * gw
            y = db_to_y(self._preamp + gain)
            pts.append(QPointF(x, y))

        if pts:
            path = QPainterPath(pts[0])
            for i in range(len(pts) - 1):
                p0 = pts[i]
                p1 = pts[i + 1]
                mid_x = (p0.x() + p1.x()) / 2.0
                path.cubicTo(QPointF(mid_x, p0.y()), QPointF(mid_x, p1.y()), p1)

            curve_col = Obsidian.TEXT_BRIGHT if self._enabled else Obsidian.TEXT_MUTED
            p.setPen(QPen(qcolor(curve_col), 2.0))
            p.drawPath(path)

        p.end()


class EqPresetsDialog(QDialog):
    """Popup preset manager matching AIMP's Presets window."""

    presetPreviewed = Signal(str)

    def __init__(self, dsp: DspState, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setWindowTitle("Equalizer Presets")
        self.resize(340, 420)
        self._dsp = dsp
        self._orig_preset = dsp.eq_preset
        self._orig_preamp = dsp.eq_preamp
        self._orig_bands = list(dsp.eq_bands)

        root = QHBoxLayout(self)
        root.setContentsMargins(10, 10, 10, 10)
        root.setSpacing(10)

        self.list_widget = QListWidget()
        self._reload_list()
        self.list_widget.currentTextChanged.connect(self._on_select)
        root.addWidget(self.list_widget, 1)

        btns = QVBoxLayout()
        btns.setSpacing(6)

        ok_btn = QPushButton("OK")
        ok_btn.setProperty("active", True)
        ok_btn.clicked.connect(self.accept)
        btns.addWidget(ok_btn)

        cancel_btn = QPushButton("Cancel")
        cancel_btn.clicked.connect(self._on_cancel)
        btns.addWidget(cancel_btn)

        save_btn = QPushButton("Save Current...")
        save_btn.clicked.connect(self._on_save)
        btns.addWidget(save_btn)

        del_btn = QPushButton("Delete")
        del_btn.clicked.connect(self._on_delete)
        btns.addWidget(del_btn)

        btns.addStretch(1)

        restore_btn = QPushButton("Restore")
        restore_btn.clicked.connect(self._on_restore)
        btns.addWidget(restore_btn)

        root.addLayout(btns)

    def _reload_list(self) -> None:
        self.list_widget.blockSignals(True)
        self.list_widget.clear()
        names = sorted(set(DEFAULT_EQ_PRESETS.keys()) | set(self._dsp.custom_presets.keys()), key=str.lower)
        for n in names:
            self.list_widget.addItem(n)
        matches = self.list_widget.findItems(self._dsp.eq_preset, Qt.MatchFlag.MatchExactly)
        if matches:
            self.list_widget.setCurrentItem(matches[0])
        self.list_widget.blockSignals(False)

    def _on_select(self, name: str) -> None:
        if not name:
            return
        self._dsp.apply_preset(name)
        self.presetPreviewed.emit(name)

    def _on_save(self) -> None:
        name, ok = QInputDialog.getText(self, "Save EQ Preset", "Preset name:", text=self._dsp.eq_preset)
        if ok and name.strip():
            clean = name.strip()
            self._dsp.custom_presets[clean] = {
                "preamp": self._dsp.eq_preamp,
                "bands": list(self._dsp.eq_bands),
            }
            self._dsp.eq_preset = clean
            self._reload_list()
            self.presetPreviewed.emit(clean)

    def _on_delete(self) -> None:
        item = self.list_widget.currentItem()
        if not item:
            return
        name = item.text()
        if name in self._dsp.custom_presets:
            del self._dsp.custom_presets[name]
            self._reload_list()
            if name in DEFAULT_EQ_PRESETS:
                self._dsp.apply_preset(name)
                self.presetPreviewed.emit(name)

    def _on_restore(self) -> None:
        item = self.list_widget.currentItem()
        if not item:
            return
        name = item.text()
        self._dsp.custom_presets.pop(name, None)
        if name in DEFAULT_EQ_PRESETS:
            self._dsp.apply_preset(name)
            self.presetPreviewed.emit(name)

    def _on_cancel(self) -> None:
        self._dsp.eq_preset = self._orig_preset
        self._dsp.eq_preamp = self._orig_preamp
        self._dsp.eq_bands = self._orig_bands
        self.presetPreviewed.emit(self._orig_preset)
        self.reject()


class SoundEffectsDialog(QDialog):
    """Audio Sound Effects dialog in Elio obsidian style."""

    dspChanged = Signal()

    def __init__(self, dsp: DspState, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setWindowTitle("Elio — Sound Effects")
        self.resize(760, 470)
        self._dsp = dsp
        self._syncing = False

        root = QVBoxLayout(self)
        root.setContentsMargins(12, 10, 12, 12)
        root.setSpacing(10)

        # Header
        hdr = QHBoxLayout()
        title_lbl = QLabel("ELIO  SOUND EFFECTS")
        title_lbl.setFont(mono_font(11, bold=True))
        title_lbl.setStyleSheet(f"color: {Obsidian.TEXT_BRIGHT}; letter-spacing: 1.2px;")
        hdr.addWidget(title_lbl)
        hdr.addStretch(1)
        hint_lbl = QLabel("Right-click or double-click any slider to reset")
        hint_lbl.setObjectName("Muted")
        hint_lbl.setFont(mono_font(9))
        hdr.addWidget(hint_lbl)
        root.addLayout(hdr)

        self.tabs = QTabWidget()
        self.tabs.addTab(self._build_general_tab(), "General")
        self.tabs.addTab(self._build_eq_tab(), "Equalizer")
        self.tabs.addTab(self._build_volume_tab(), "Volume")
        self.tabs.addTab(self._build_mixing_tab(), "Mixing")
        self.tabs.addTab(self._build_silence_tab(), "Remove Silence")
        self.tabs.addTab(self._build_extra_tab(), "DSP / Presets")
        self.tabs.currentChanged.connect(self._on_tab_changed)
        root.addWidget(self.tabs, 1)

        # Bottom bar
        bottom = QHBoxLayout()
        reset_btn = QPushButton("Reset to Defaults")
        reset_btn.clicked.connect(self._reset_all_defaults)
        bottom.addWidget(reset_btn)

        self.presets_btn = QPushButton("Presets...")
        self.presets_btn.clicked.connect(self._open_presets_dialog)
        bottom.addWidget(self.presets_btn)

        bottom.addStretch(1)
        close_btn = QPushButton("Close")
        close_btn.setProperty("active", True)
        close_btn.clicked.connect(self.hide)
        bottom.addWidget(close_btn)
        root.addLayout(bottom)

        self.sync_from_dsp()
        self._on_tab_changed(self.tabs.currentIndex())

    def show_tab(self, index: int) -> None:
        self.tabs.setCurrentIndex(index)
        self.show()
        self.raise_()
        self.activateWindow()

    # ── Tab 0: General (3x3 effects + checkboxes + Balance) ──────

    def _build_general_tab(self) -> QWidget:
        w = QWidget()
        layout = QVBoxLayout(w)
        layout.setContentsMargins(14, 14, 14, 14)
        layout.setSpacing(14)

        grid = QGridLayout()
        grid.setHorizontalSpacing(22)
        grid.setVerticalSpacing(14)

        self._gen_sliders: dict[str, tuple[ResettableSlider, QLabel, callable]] = {}

        def add_slider(row: int, col: int, key: str, label: str, min_v: int, max_v: int, default_v: int, fmt: callable) -> None:
            box = QVBoxLayout()
            box.setSpacing(4)
            top = QHBoxLayout()
            lbl = QLabel(label)
            lbl.setFont(mono_font(10))
            val_lbl = QLabel(fmt(default_v))
            val_lbl.setObjectName("Secondary")
            val_lbl.setFont(mono_font(9))
            top.addWidget(lbl)
            top.addStretch(1)
            top.addWidget(val_lbl)
            box.addLayout(top)

            sl = ResettableSlider(Qt.Orientation.Horizontal, default_v)
            sl.setRange(min_v, max_v)
            sl.setValue(default_v)
            sl.valueChanged.connect(lambda v, k=key: self._on_general_slider(k, v))
            sl.resetRequested.connect(lambda k=key, dv=default_v: self._on_general_slider(k, dv))
            box.addWidget(sl)
            grid.addLayout(box, row, col)
            self._gen_sliders[key] = (sl, val_lbl, fmt)

        # Col 0: Echo, Reverb, Flanger
        add_slider(0, 0, "echo", "Echo", 0, 100, 0, lambda v: f"{v}%")
        add_slider(1, 0, "reverb", "Reverb", 0, 100, 0, lambda v: f"{v}%")
        add_slider(2, 0, "flanger", "Flanger", 0, 100, 0, lambda v: f"{v}%")

        # Col 1: Chorus, Bass, Stereo enhancer
        add_slider(0, 1, "chorus", "Chorus", 0, 100, 0, lambda v: f"{v}%")
        add_slider(1, 1, "bass", "Bass", 0, 100, 0, lambda v: f"{v}%")
        add_slider(2, 1, "stereo_enhancer", "Stereo enhancer", 0, 100, 0, lambda v: f"{v}%")

        # Col 2: Speed (up to 3.00x!), Tempo (up to 3.00x!), Pitch (-12..+12 st)
        add_slider(0, 2, "speed", "Speed", 25, 300, 100, lambda v: f"{v / 100.0:.2f}x")
        add_slider(1, 2, "tempo", "Tempo", 25, 300, 100, lambda v: f"{v / 100.0:.2f}x")
        add_slider(2, 2, "pitch", "Pitch", -120, 120, 0, lambda v: f"{v / 10.0:+.1f} st")

        layout.addLayout(grid)
        layout.addStretch(1)

        bottom = QHBoxLayout()
        bottom.setSpacing(16)

        checks = QVBoxLayout()
        checks.setSpacing(7)
        self.chk_voice_remover = QCheckBox("Voice Remover (for Stereo Only)")
        self.chk_fade_pause = QCheckBox("Use sound fading (Pause / Resume)")
        self.chk_fade_seek = QCheckBox("Use sound fading on navigation within track")
        for chk in (self.chk_voice_remover, self.chk_fade_pause, self.chk_fade_seek):
            chk.toggled.connect(self._on_general_check)
            checks.addWidget(chk)
        bottom.addLayout(checks, 1)

        bal_box = QGroupBox("Balance")
        bal_box.setFixedWidth(240)
        bal_l = QVBoxLayout(bal_box)
        bal_l.setContentsMargins(10, 10, 10, 10)
        bal_l.setSpacing(4)
        self.sl_balance = ResettableSlider(Qt.Orientation.Horizontal, 0)
        self.sl_balance.setRange(-100, 100)
        self.sl_balance.setValue(0)
        self.sl_balance.valueChanged.connect(self._on_balance_changed)
        self.sl_balance.resetRequested.connect(lambda: self._on_balance_changed(0))
        self.lbl_balance = QLabel("Center")
        self.lbl_balance.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.lbl_balance.setObjectName("Secondary")
        self.lbl_balance.setFont(mono_font(9))
        bal_l.addWidget(self.sl_balance)
        bal_l.addWidget(self.lbl_balance)
        bottom.addWidget(bal_box)

        layout.addLayout(bottom)
        return w

    # ── Tab 1: Equalizer (20 bands + Preamp + Curve + Presets) ───

    def _build_eq_tab(self) -> QWidget:
        w = QWidget()
        layout = QVBoxLayout(w)
        layout.setContentsMargins(14, 12, 14, 12)
        layout.setSpacing(10)

        top = QHBoxLayout()
        self.chk_eq_enabled = QCheckBox("Switch on the Equalizer")
        self.chk_eq_enabled.toggled.connect(self._on_eq_toggled)
        top.addWidget(self.chk_eq_enabled)
        top.addStretch(1)
        self.lbl_eq_preset = QLabel("Flat")
        self.lbl_eq_preset.setObjectName("Bright")
        self.lbl_eq_preset.setFont(mono_font(10, bold=True))
        top.addWidget(self.lbl_eq_preset)
        layout.addLayout(top)

        self.eq_curve = EqCurveWidget()
        layout.addWidget(self.eq_curve)

        # 20 staggered bands + Preamp slider on far right
        sliders_row = QHBoxLayout()
        sliders_row.setSpacing(4)
        self._eq_band_sliders: list[ResettableSlider] = []

        for idx, freq_lbl in enumerate(EQ_LABELS):
            col = QVBoxLayout()
            col.setSpacing(2)
            top_lbl = QLabel(freq_lbl if idx % 2 == 0 else "")
            top_lbl.setAlignment(Qt.AlignmentFlag.AlignCenter)
            top_lbl.setFont(mono_font(8))
            top_lbl.setStyleSheet(f"color: {Obsidian.TEXT_SECONDARY};")
            col.addWidget(top_lbl)

            sl = ResettableSlider(Qt.Orientation.Vertical, 0)
            sl.setRange(-150, 150)
            sl.setValue(0)
            sl.setMinimumHeight(130)
            sl.valueChanged.connect(lambda v, i=idx: self._on_eq_band_changed(i, v))
            sl.resetRequested.connect(lambda i=idx: self._on_eq_band_changed(i, 0))
            col.addWidget(sl, 1, Qt.AlignmentFlag.AlignHCenter)
            self._eq_band_sliders.append(sl)

            bot_lbl = QLabel(freq_lbl if idx % 2 == 1 else "")
            bot_lbl.setAlignment(Qt.AlignmentFlag.AlignCenter)
            bot_lbl.setFont(mono_font(8))
            bot_lbl.setStyleSheet(f"color: {Obsidian.TEXT_SECONDARY};")
            col.addWidget(bot_lbl)

            sliders_row.addLayout(col, 1)

        # dB scale labels
        scale_col = QVBoxLayout()
        scale_col.setContentsMargins(6, 14, 2, 14)
        for txt in ("+15", "0", "-15"):
            l = QLabel(txt)
            l.setFont(mono_font(8))
            l.setObjectName("Muted")
            l.setAlignment(Qt.AlignmentFlag.AlignRight)
            scale_col.addWidget(l)
            if txt != "-15":
                scale_col.addStretch(1)
        sliders_row.addLayout(scale_col)

        # Preamp slider on far right
        pre_col = QVBoxLayout()
        pre_col.setSpacing(2)
        pre_top = QLabel("Pre")
        pre_top.setAlignment(Qt.AlignmentFlag.AlignCenter)
        pre_top.setFont(mono_font(8, bold=True))
        pre_top.setStyleSheet(f"color: {Obsidian.TEXT_BRIGHT};")
        pre_col.addWidget(pre_top)

        self.sl_preamp = ResettableSlider(Qt.Orientation.Vertical, 0)
        self.sl_preamp.setRange(-150, 150)
        self.sl_preamp.setValue(0)
        self.sl_preamp.setMinimumHeight(130)
        self.sl_preamp.valueChanged.connect(self._on_preamp_changed)
        self.sl_preamp.resetRequested.connect(lambda: self._on_preamp_changed(0))
        pre_col.addWidget(self.sl_preamp, 1, Qt.AlignmentFlag.AlignHCenter)

        self.lbl_preamp_val = QLabel("0.0")
        self.lbl_preamp_val.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.lbl_preamp_val.setFont(mono_font(8))
        self.lbl_preamp_val.setObjectName("Muted")
        pre_col.addWidget(self.lbl_preamp_val)
        sliders_row.addLayout(pre_col)

        layout.addLayout(sliders_row, 1)
        return w

    # ── Tab 2: Volume ────────────────────────────────────────────

    def _build_volume_tab(self) -> QWidget:
        w = QWidget()
        layout = QVBoxLayout(w)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(12)

        self.chk_normalize = QCheckBox("Auto-Normalize loudness (Dynamic Range Normalizer)")
        self.chk_normalize.toggled.connect(self._on_volume_tab_changed)
        layout.addWidget(self.chk_normalize)

        self.chk_limiter = QCheckBox("Soft Limiter (prevent clipping when boosting bass / EQ)")
        self.chk_limiter.toggled.connect(self._on_volume_tab_changed)
        layout.addWidget(self.chk_limiter)

        rg_row = QHBoxLayout()
        rg_row.addWidget(QLabel("ReplayGain mode:"))
        self.cmb_replaygain = QComboBox()
        self.cmb_replaygain.addItems(["no", "track", "album"])
        self.cmb_replaygain.currentTextChanged.connect(self._on_volume_tab_changed)
        rg_row.addWidget(self.cmb_replaygain)
        rg_row.addStretch(1)
        layout.addLayout(rg_row)

        layout.addStretch(1)
        return w

    # ── Tab 3: Mixing ────────────────────────────────────────────

    def _build_mixing_tab(self) -> QWidget:
        w = QWidget()
        layout = QVBoxLayout(w)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(12)

        self.chk_mix_fade_pause = QCheckBox("Smooth fade on Pause / Resume")
        self.chk_mix_fade_seek = QCheckBox("Smooth fade on Seek / Track navigation")
        self.chk_mix_fade_pause.toggled.connect(lambda v: self.chk_fade_pause.setChecked(v))
        self.chk_mix_fade_seek.toggled.connect(lambda v: self.chk_fade_seek.setChecked(v))
        layout.addWidget(self.chk_mix_fade_pause)
        layout.addWidget(self.chk_mix_fade_seek)

        info = QLabel("Gapless playback is active natively in libmpv for consecutive tracks.")
        info.setObjectName("Muted")
        layout.addWidget(info)
        layout.addStretch(1)
        return w

    # ── Tab 4: Remove Silence ────────────────────────────────────

    def _build_silence_tab(self) -> QWidget:
        w = QWidget()
        layout = QVBoxLayout(w)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(12)

        self.chk_remove_silence = QCheckBox("Enable automatic silence removal (trim leading & internal silence)")
        self.chk_remove_silence.toggled.connect(self._on_silence_changed)
        layout.addWidget(self.chk_remove_silence)

        thr_row = QHBoxLayout()
        thr_row.addWidget(QLabel("Silence threshold:"))
        self.sl_silence_thr = ResettableSlider(Qt.Orientation.Horizontal, -48)
        self.sl_silence_thr.setRange(-70, -15)
        self.sl_silence_thr.setValue(-48)
        self.sl_silence_thr.valueChanged.connect(self._on_silence_changed)
        self.sl_silence_thr.resetRequested.connect(lambda: self._on_silence_changed(-48))
        self.lbl_silence_thr = QLabel("-48 dB")
        self.lbl_silence_thr.setObjectName("Secondary")
        thr_row.addWidget(self.sl_silence_thr, 1)
        thr_row.addWidget(self.lbl_silence_thr)
        layout.addLayout(thr_row)
        layout.addStretch(1)
        return w

    # ── Tab 5: Quick DSP Combos ──────────────────────────────────

    def _build_extra_tab(self) -> QWidget:
        w = QWidget()
        layout = QVBoxLayout(w)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(10)

        lbl = QLabel("Quick Speed & DSP Combos (Instant Apply)")
        lbl.setObjectName("Bright")
        layout.addWidget(lbl)

        combos = [
            ("Normal (1.00x, Flat)", dict(speed=1.0, tempo=1.0, pitch=0.0, reverb=0.0, bass=0.0)),
            ("Slowed + Reverb (0.85x + Reverb 35%)", dict(speed=0.85, tempo=1.0, pitch=0.0, reverb=35.0, bass=15.0)),
            ("Nightcore / Sped Up (1.25x Speed)", dict(speed=1.25, tempo=1.0, pitch=0.0, reverb=0.0, bass=0.0)),
            ("Fast Study / Tempo 1.50x (Pitch Locked)", dict(speed=1.0, tempo=1.50, pitch=0.0, reverb=0.0, bass=0.0)),
            ("2.00x Speed", dict(speed=2.0, tempo=1.0, pitch=0.0, reverb=0.0, bass=0.0)),
            ("3.00x Max Speed", dict(speed=3.0, tempo=1.0, pitch=0.0, reverb=0.0, bass=0.0)),
        ]
        for title, cfg in combos:
            btn = QPushButton(title)
            btn.clicked.connect(lambda _=False, c=cfg: self._apply_quick_combo(c))
            layout.addWidget(btn)

        layout.addStretch(1)
        return w

    def _apply_quick_combo(self, cfg: dict[str, float]) -> None:
        self._dsp.speed = cfg["speed"]
        self._dsp.tempo = cfg["tempo"]
        self._dsp.pitch_semitones = cfg["pitch"]
        self._dsp.reverb = cfg["reverb"]
        self._dsp.bass = cfg["bass"]
        self.sync_from_dsp()
        self.dspChanged.emit()

    # ── Sync & Handlers ──────────────────────────────────────────

    def sync_from_dsp(self) -> None:
        self._syncing = True
        try:
            d = self._dsp
            self._set_gen_slider("echo", int(round(d.echo)))
            self._set_gen_slider("reverb", int(round(d.reverb)))
            self._set_gen_slider("flanger", int(round(d.flanger)))
            self._set_gen_slider("chorus", int(round(d.chorus)))
            self._set_gen_slider("bass", int(round(d.bass)))
            self._set_gen_slider("stereo_enhancer", int(round(d.stereo_enhancer)))
            self._set_gen_slider("speed", int(round(d.speed * 100)))
            self._set_gen_slider("tempo", int(round(d.tempo * 100)))
            self._set_gen_slider("pitch", int(round(d.pitch_semitones * 10)))

            self.chk_voice_remover.setChecked(d.voice_remover)
            self.chk_fade_pause.setChecked(d.fade_pause_resume)
            self.chk_fade_seek.setChecked(d.fade_seek)
            self.chk_mix_fade_pause.setChecked(d.fade_pause_resume)
            self.chk_mix_fade_seek.setChecked(d.fade_seek)

            self.sl_balance.setValue(int(round(d.balance)))
            self._update_balance_label(int(round(d.balance)))

            self.chk_eq_enabled.setChecked(d.eq_enabled)
            self.lbl_eq_preset.setText(d.eq_preset)
            self.sl_preamp.setValue(int(round(d.eq_preamp * 10)))
            self.lbl_preamp_val.setText(f"{d.eq_preamp:+.1f}")
            for i, sl in enumerate(self._eq_band_sliders):
                sl.setValue(int(round(d.eq_bands[i] * 10)))
            self.eq_curve.set_curve(d.eq_preamp, d.eq_bands, d.eq_enabled)

            self.chk_normalize.setChecked(d.auto_normalize)
            self.chk_limiter.setChecked(d.soft_limiter)
            self.cmb_replaygain.setCurrentText(d.replaygain_mode)

            self.chk_remove_silence.setChecked(d.remove_silence)
            self.sl_silence_thr.setValue(int(round(d.silence_threshold_db)))
            self.lbl_silence_thr.setText(f"{int(round(d.silence_threshold_db))} dB")
        finally:
            self._syncing = False

    def _set_gen_slider(self, key: str, val: int) -> None:
        sl, lbl, fmt = self._gen_sliders[key]
        sl.setValue(val)
        lbl.setText(fmt(val))

    def _on_tab_changed(self, idx: int) -> None:
        self.presets_btn.setVisible(idx == 1)

    def _on_general_slider(self, key: str, val: int) -> None:
        _, lbl, fmt = self._gen_sliders[key]
        lbl.setText(fmt(val))
        if self._syncing:
            return
        d = self._dsp
        if key == "echo":
            d.echo = float(val)
        elif key == "reverb":
            d.reverb = float(val)
        elif key == "flanger":
            d.flanger = float(val)
        elif key == "chorus":
            d.chorus = float(val)
        elif key == "bass":
            d.bass = float(val)
        elif key == "stereo_enhancer":
            d.stereo_enhancer = float(val)
        elif key == "speed":
            d.speed = val / 100.0
        elif key == "tempo":
            d.tempo = val / 100.0
        elif key == "pitch":
            d.pitch_semitones = val / 10.0
        self.dspChanged.emit()

    def _on_general_check(self) -> None:
        if self._syncing:
            return
        self._dsp.voice_remover = self.chk_voice_remover.isChecked()
        self._dsp.fade_pause_resume = self.chk_fade_pause.isChecked()
        self._dsp.fade_seek = self.chk_fade_seek.isChecked()
        self._syncing = True
        self.chk_mix_fade_pause.setChecked(self._dsp.fade_pause_resume)
        self.chk_mix_fade_seek.setChecked(self._dsp.fade_seek)
        self._syncing = False
        self.dspChanged.emit()

    def _update_balance_label(self, v: int) -> None:
        if v == 0:
            self.lbl_balance.setText("Center")
        elif v < 0:
            self.lbl_balance.setText(f"L {-v}%")
        else:
            self.lbl_balance.setText(f"R {v}%")

    def _on_balance_changed(self, v: int) -> None:
        self._update_balance_label(v)
        if self._syncing:
            return
        self._dsp.balance = float(v)
        self.dspChanged.emit()

    def _on_eq_toggled(self, checked: bool) -> None:
        if self._syncing:
            return
        self._dsp.eq_enabled = checked
        self.eq_curve.set_curve(self._dsp.eq_preamp, self._dsp.eq_bands, self._dsp.eq_enabled)
        self.dspChanged.emit()

    def _on_eq_band_changed(self, idx: int, raw: int) -> None:
        if self._syncing:
            return
        self._dsp.eq_bands[idx] = raw / 10.0
        self._dsp.eq_preset = "Custom"
        self.lbl_eq_preset.setText("Custom")
        self.eq_curve.set_curve(self._dsp.eq_preamp, self._dsp.eq_bands, self._dsp.eq_enabled)
        self.dspChanged.emit()

    def _on_preamp_changed(self, raw: int) -> None:
        val = raw / 10.0
        self.lbl_preamp_val.setText(f"{val:+.1f}")
        if self._syncing:
            return
        self._dsp.eq_preamp = val
        self.eq_curve.set_curve(self._dsp.eq_preamp, self._dsp.eq_bands, self._dsp.eq_enabled)
        self.dspChanged.emit()

    def _on_volume_tab_changed(self) -> None:
        if self._syncing:
            return
        self._dsp.auto_normalize = self.chk_normalize.isChecked()
        self._dsp.soft_limiter = self.chk_limiter.isChecked()
        self._dsp.replaygain_mode = self.cmb_replaygain.currentText()
        self.dspChanged.emit()

    def _on_silence_changed(self, *_args) -> None:
        v = self.sl_silence_thr.value()
        self.lbl_silence_thr.setText(f"{v} dB")
        if self._syncing:
            return
        self._dsp.remove_silence = self.chk_remove_silence.isChecked()
        self._dsp.silence_threshold_db = float(v)
        self.dspChanged.emit()

    def _open_presets_dialog(self) -> None:
        dlg = EqPresetsDialog(self._dsp, self)
        dlg.presetPreviewed.connect(self._on_preset_preview)
        dlg.exec()
        self.sync_from_dsp()
        self.dspChanged.emit()

    def _on_preset_preview(self, _name: str) -> None:
        self.sync_from_dsp()
        self.dspChanged.emit()

    def _reset_all_defaults(self) -> None:
        custom = dict(self._dsp.custom_presets)
        fresh = DspState(custom_presets=custom)
        # Preserve object identity in engine by mutating fields
        for k, v in vars(fresh).items():
            setattr(self._dsp, k, v)
        self.sync_from_dsp()
        self.dspChanged.emit()
