"""Apple Music-inspired full-window Now Playing + Synced Lyrics Stage view."""

from __future__ import annotations

from typing import Any

from PySide6.QtCore import QSize, Qt, Signal
from PySide6.QtGui import QColor, QPixmap
from PySide6.QtWidgets import (
    QAbstractItemView,
    QFrame,
    QHBoxLayout,
    QLabel,
    QListWidget,
    QListWidgetItem,
    QPushButton,
    QVBoxLayout,
    QWidget,
)

from animations import RoundedArtWidget, smooth_scroll_to
from theme import Obsidian, mono_font


class AppleMusicStageView(QWidget):
    """Centered 2-column Now Playing + large depth-faded synced lyrics stage."""

    exitRequested = Signal()
    lyricSeekRequested = Signal(float)
    offsetAdjustRequested = Signal(int)
    offsetResetRequested = Signal()
    refreshLyricsRequested = Signal()
    editLyricsRequested = Signal()

    def __init__(self, spectrum_widget: QWidget, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self._current_idx: int = -1
        self._is_synced: bool = False

        root = QHBoxLayout(self)
        root.setContentsMargins(36, 20, 36, 16)
        root.setSpacing(42)

        # Left Stage Column: Big Squircle Art + Metadata + Live FFT Spectrum
        left_col = QWidget()
        left_col.setMaximumWidth(360)
        ll = QVBoxLayout(left_col)
        ll.setContentsMargins(0, 0, 0, 0)
        ll.setSpacing(12)
        ll.addStretch(1)

        art_row = QHBoxLayout()
        art_row.addStretch(1)
        self.art = RoundedArtWidget(size=260, radius=18)
        art_row.addWidget(self.art)
        art_row.addStretch(1)
        ll.addLayout(art_row)

        self.lbl_title = QLabel("No Track Loaded")
        self.lbl_title.setFont(mono_font(15, bold=True))
        self.lbl_title.setStyleSheet(f"color: {Obsidian.TEXT_BRIGHT};")
        self.lbl_title.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.lbl_title.setWordWrap(True)
        ll.addWidget(self.lbl_title)

        self.lbl_artist = QLabel("Elio — Obsidian")
        self.lbl_artist.setFont(mono_font(10))
        self.lbl_artist.setStyleSheet(f"color: {Obsidian.TEXT_SECONDARY};")
        self.lbl_artist.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.lbl_artist.setWordWrap(True)
        ll.addWidget(self.lbl_artist)

        self.spectrum = spectrum_widget
        ll.addWidget(self.spectrum)
        ll.addStretch(1)
        root.addWidget(left_col, 4)

        # Right Stage Column: Subtle Controls + Large Depth-Faded Synced Lyrics
        right_col = QFrame()
        right_col.setObjectName("CardDark")
        rl = QVBoxLayout(right_col)
        rl.setContentsMargins(20, 16, 20, 16)
        rl.setSpacing(10)

        hdr = QHBoxLayout()
        hdr.setSpacing(6)
        self.lbl_status = QLabel("STAGE LYRICS")
        self.lbl_status.setFont(mono_font(10, bold=True))
        self.lbl_status.setStyleSheet(f"color: {Obsidian.TEXT_SECONDARY}; letter-spacing: 1px;")
        hdr.addWidget(self.lbl_status)
        hdr.addStretch(1)

        for txt, delta in [("-0.5s", -500), ("+0.5s", 500)]:
            b = QPushButton(txt)
            b.setStyleSheet("padding: 3px 8px; font-size: 9px;")
            b.clicked.connect(lambda _=False, d=delta: self.offsetAdjustRequested.emit(d))
            hdr.addWidget(b)

        self.btn_offset = QPushButton("0.0s")
        self.btn_offset.setStyleSheet("padding: 3px 8px; font-size: 9px;")
        self.btn_offset.clicked.connect(self.offsetResetRequested.emit)
        hdr.addWidget(self.btn_offset)

        btn_ref = QPushButton("↻")
        btn_ref.setFixedWidth(28)
        btn_ref.setStyleSheet("padding: 3px 6px; font-size: 10px;")
        btn_ref.clicked.connect(self.refreshLyricsRequested.emit)
        hdr.addWidget(btn_ref)

        btn_edit = QPushButton("Edit .LRC")
        btn_edit.setStyleSheet("padding: 3px 8px; font-size: 9px;")
        btn_edit.clicked.connect(self.editLyricsRequested.emit)
        hdr.addWidget(btn_edit)

        btn_exit = QPushButton("Exit Stage")
        btn_exit.setProperty("active", True)
        btn_exit.setStyleSheet("padding: 4px 10px; font-size: 10px;")
        btn_exit.clicked.connect(self.exitRequested.emit)
        hdr.addWidget(btn_exit)
        rl.addLayout(hdr)

        self.lyrics_list = QListWidget()
        self.lyrics_list.setWordWrap(True)
        self.lyrics_list.setUniformItemSizes(False)
        self.lyrics_list.setVerticalScrollMode(QAbstractItemView.ScrollMode.ScrollPerPixel)
        self.lyrics_list.setStyleSheet(
            "QListWidget { background: transparent; border: none; padding: 6px; }"
            "QListWidget::item { padding: 10px 14px; border-radius: 10px; margin: 2px 0px; }"
            "QListWidget::item:hover { background-color: rgba(255, 255, 255, 14); }"
            "QListWidget::item:selected { background-color: rgba(255, 255, 255, 18); }"
        )
        self.lyrics_list.itemClicked.connect(self._on_item_clicked)
        rl.addWidget(self.lyrics_list, 1)

        root.addWidget(right_col, 6)

    def set_track_meta(self, title: str, artist_album: str) -> None:
        self.lbl_title.setText(title or "No Track Loaded")
        self.lbl_artist.setText(artist_album or "Elio — Obsidian")

    def set_playing(self, playing: bool) -> None:
        self.art.set_playing(playing)

    def set_art(self, pix: QPixmap | None) -> None:
        if pix is None or pix.isNull():
            self.art.clear_art()
        else:
            self.art.set_art(pix)

    def set_offset_text(self, text: str) -> None:
        self.btn_offset.setText(text)

    def set_lyrics_data(self, res: dict[str, Any]) -> None:
        self.lyrics_list.clear()
        self._current_idx = -1
        if not res.get("found"):
            self._is_synced = False
            self.lbl_status.setText("NO LYRICS")
            it = QListWidgetItem("No lyrics loaded for this track")
            it.setData(Qt.ItemDataRole.UserRole, -1.0)
            it.setForeground(QColor(255, 255, 255, 95))
            it.setFont(mono_font(13))
            it.setTextAlignment(Qt.AlignmentFlag.AlignCenter)
            self.lyrics_list.addItem(it)
            return

        synced = bool(res.get("synced"))
        src = str(res.get("source") or "").strip().upper()
        src_suffix = f" · {src}" if src and src != "NONE" else ""
        self._is_synced = synced
        self.lbl_status.setText(("SYNCED LYRICS" if synced else "PLAIN LYRICS") + src_suffix)

        if synced:
            for item in res.get("lines", []):
                sec = float(item.get("time", 0.0))
                txt = str(item.get("text", "")).strip() or "•••"
                li = QListWidgetItem(txt)
                li.setData(Qt.ItemDataRole.UserRole, sec)
                li.setFont(mono_font(12, bold=False))
                li.setForeground(QColor(255, 255, 255, 80))
                self.lyrics_list.addItem(li)
            self.set_active_lyric(-1)
        else:
            plain = res.get("plainLines") or res.get("plain") or []
            for line in plain:
                li = QListWidgetItem(str(line))
                li.setData(Qt.ItemDataRole.UserRole, -1.0)
                li.setFont(mono_font(12, bold=False))
                li.setForeground(QColor(255, 255, 255, 190))
                self.lyrics_list.addItem(li)

    def set_active_lyric(self, new_idx: int) -> None:
        if not self._is_synced or new_idx == self._current_idx:
            return
        self._current_idx = new_idx
        count = self.lyrics_list.count()
        for i in range(count):
            it = self.lyrics_list.item(i)
            dist = abs(i - new_idx) if new_idx >= 0 else 99
            if i == new_idx:
                it.setFont(mono_font(16, bold=True))
                it.setForeground(QColor(255, 255, 255, 255))
                it.setBackground(QColor(255, 255, 255, 20))
            elif dist == 1:
                it.setFont(mono_font(13, bold=False))
                it.setForeground(QColor(255, 255, 255, 165))
                it.setBackground(QColor(0, 0, 0, 0))
            elif dist == 2:
                it.setFont(mono_font(12, bold=False))
                it.setForeground(QColor(255, 255, 255, 100))
                it.setBackground(QColor(0, 0, 0, 0))
            else:
                it.setFont(mono_font(11, bold=False))
                it.setForeground(QColor(255, 255, 255, 52))
                it.setBackground(QColor(0, 0, 0, 0))
        self.lyrics_list.doItemsLayout()

        if 0 <= new_idx < count and not self.lyrics_list.underMouse():
            target_item = self.lyrics_list.item(new_idx)
            rect = self.lyrics_list.visualItemRect(target_item)
            vh = self.lyrics_list.viewport().height()
            target = self.lyrics_list.verticalScrollBar().value() + rect.center().y() - vh // 2
            smooth_scroll_to(self.lyrics_list, target, 300)

    def _on_item_clicked(self, item: QListWidgetItem) -> None:
        sec = float(item.data(Qt.ItemDataRole.UserRole) or -1.0)
        if sec >= 0.0:
            self.lyricSeekRequested.emit(sec)
