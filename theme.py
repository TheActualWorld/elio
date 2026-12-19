"""Obsidian monochrome theme tokens and AIMP equalizer presets for AIMP Full."""

from __future__ import annotations

from PySide6.QtGui import QColor, QFont


class Obsidian:
    BG_VOID = "#000000"
    BG_BASE = "#050505"
    BG_SURFACE = "#0a0a0a"
    BG_OVERLAY = "#101010"
    BG_ELEVATED = "#161616"
    BG_CARD = "#0e0e0e"
    BG_CARD_HOVER = "#1a1a1a"
    BG_INPUT = "#080808"

    BAR_BG = "#080808"
    BAR_BORDER = "#1c1c1c"
    ITEM_BG = "#121212"
    ITEM_HOVER = "#1c1c1c"
    ITEM_ACTIVE = "#282828"

    BORDER_DIM = "#161616"
    BORDER_BASE = "#222222"
    BORDER_BRIGHT = "#333333"
    SEPARATOR = "#1f1f1f"

    TEXT_BRIGHT = "#ffffff"
    TEXT_PRIMARY = "#e4e4e4"
    TEXT_SECONDARY = "#999999"
    TEXT_MUTED = "#555555"
    TEXT_DISABLED = "#333333"
    TEXT_ON_ACCENT = "#000000"

    ACCENT = "#ffffff"
    ACCENT_HOVER = "#e0e0e0"
    ACCENT_MUTED = "#666666"

    FONT_FAMILY = "JetBrainsMono Nerd Font"


def qcolor(hex_str: str, alpha: int = 255) -> QColor:
    c = QColor(hex_str)
    c.setAlpha(alpha)
    return c


def mono_font(size_pt: int = 10, bold: bool = False) -> QFont:
    f = QFont(Obsidian.FONT_FAMILY, size_pt)
    if bold:
        f.setBold(True)
    return f


# Exact 20-band AIMP equalizer frequencies (Hz) matching screenshot 1
EQ_FREQS: list[int] = [
    31, 43, 63, 87, 125, 175, 250, 350, 500, 700,
    1000, 1400, 2000, 2800, 4000, 5600, 8000, 11200, 16000, 22000,
]

EQ_LABELS: list[str] = [
    "31", "43", "63", "87", "125", "175", "250", "350", "500", "700",
    "1.0 k", "1.4 k", "2.0 k", "2.8 k", "4.0 k", "5.6 k", "8.0 k", "11.2 k", "16.0 k", "22.0 k",
]


def _interp_10_to_20(v10: list[float]) -> list[float]:
    """Interpolate 10-band EQ curve smoothly to 20 AIMP bands."""
    # v10 corresponds roughly to [31, 63, 125, 250, 500, 1k, 2k, 4k, 8k, 16k]
    out: list[float] = []
    for i in range(10):
        out.append(round(v10[i], 1))
        if i < 9:
            out.append(round((v10[i] + v10[i + 1]) / 2.0, 1))
        else:
            out.append(round(v10[9], 1))
    return out


DEFAULT_EQ_PRESETS: dict[str, tuple[float, list[float]]] = {
    "Flat": (0.0, [0.0] * 20),
    "Alternative": (0.0, _interp_10_to_20([3.0, 2.0, 0.0, -1.5, -2.0, 0.5, 2.5, 3.5, 4.0, 3.0])),
    "Ballad": (0.0, _interp_10_to_20([3.5, 2.5, 1.5, 0.0, -1.5, -1.0, 1.5, 2.5, 3.0, 2.0])),
    "Classic": (0.0, _interp_10_to_20([0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -3.5, -3.5, -3.5, -5.0])),
    "Club": (0.0, _interp_10_to_20([0.0, 0.0, 3.0, 4.0, 4.0, 4.0, 2.5, 0.0, 0.0, 0.0])),
    "Dance": (-1.0, _interp_10_to_20([6.0, 4.5, 1.5, 0.0, 0.0, -3.5, -4.5, -4.5, 0.0, 0.0])),
    "Full Bass": (-2.0, _interp_10_to_20([6.5, 6.5, 6.5, 4.0, 1.5, -2.5, -5.0, -6.0, -6.5, -6.5])),
    "Full Bass & Treble": (-1.5, _interp_10_to_20([4.5, 3.5, 0.0, -4.5, -3.0, 1.0, 5.0, 6.5, 7.0, 7.0])),
    "Full Treble": (-1.5, _interp_10_to_20([-6.0, -6.0, -6.0, -2.5, 1.5, 6.5, 9.0, 9.0, 9.0, 9.5])),
    "Headphones": (2.5, [1.0, 1.0, 1.0, 1.0, 1.0, 1.0, -0.8, -2.0, -4.0, -3.8, -3.5, -2.5, -1.8, -1.0, 0.0, 0.5, 1.0, 2.0, 4.5, 4.5]),
    "Heavy Metal": (-1.0, _interp_10_to_20([4.5, 2.5, 0.0, -2.5, -1.5, 1.5, 4.0, 5.5, 4.5, 2.5])),
    "Hip-Hop": (-1.0, _interp_10_to_20([5.5, 4.5, 1.5, 3.0, -1.5, -1.5, 1.5, -1.0, 2.5, 3.5])),
    "Industrial": (-0.5, _interp_10_to_20([3.5, 2.0, 0.0, -1.5, 2.0, 1.0, 2.5, 3.5, 4.0, 2.0])),
    "Jazz": (0.0, _interp_10_to_20([4.0, 3.0, 1.5, 2.0, -1.5, -1.5, 0.0, 1.5, 3.0, 4.0])),
    "Large hall": (0.0, _interp_10_to_20([6.5, 6.5, 3.5, 3.5, 0.0, -3.0, -3.0, -3.0, 0.0, 0.0])),
    "Live": (0.0, _interp_10_to_20([-3.0, 0.0, 2.5, 3.5, 3.5, 3.5, 2.5, 2.0, 1.5, 1.5])),
    "Party": (0.0, _interp_10_to_20([4.5, 4.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 4.5, 4.5])),
    "Pop": (0.0, _interp_10_to_20([-1.5, 3.0, 4.5, 5.0, 3.5, -1.0, -1.5, -1.5, -1.0, -1.0])),
    "Reggae": (0.0, _interp_10_to_20([0.0, 0.0, -0.5, -3.5, 0.0, 4.0, 4.0, 0.0, 0.0, 0.0])),
    "Rock": (-0.5, _interp_10_to_20([5.0, 3.0, -3.5, -5.0, -2.0, 2.5, 5.5, 6.5, 6.5, 6.5])),
    "Ska": (0.0, _interp_10_to_20([-1.5, -3.0, -2.5, -0.5, 2.5, 3.5, 5.5, 6.0, 6.5, 6.0])),
    "Soft": (0.0, _interp_10_to_20([3.0, 1.0, -1.0, -1.5, -1.0, 2.5, 5.0, 6.0, 6.5, 7.0])),
    "Soft Rock": (0.0, _interp_10_to_20([2.5, 2.5, 1.5, -0.5, -2.5, -3.5, -2.0, -0.5, 1.5, 5.5])),
    "Techno": (-1.0, _interp_10_to_20([5.0, 3.5, 0.0, -3.5, -3.0, 0.0, 5.0, 6.0, 6.0, 5.5])),
}


STYLESHEET = f"""
* {{
    font-family: "{Obsidian.FONT_FAMILY}", "JetBrains Mono", monospace;
    color: {Obsidian.TEXT_PRIMARY};
    selection-background-color: {Obsidian.ITEM_ACTIVE};
    selection-color: {Obsidian.TEXT_BRIGHT};
}}

QMainWindow {{
    background-color: transparent;
}}

QDialog {{
    background-color: {Obsidian.BG_BASE};
}}

QWidget {{
    background-color: transparent;
}}

QFrame#Card, QWidget#Card {{
    background-color: rgba(20, 20, 20, 132);
    border: 1px solid rgba(255, 255, 255, 24);
    border-radius: 14px;
}}

QFrame#CardDark, QWidget#CardDark {{
    background-color: rgba(10, 10, 10, 104);
    border: 1px solid rgba(255, 255, 255, 16);
    border-radius: 14px;
}}

QFrame#TopBar, QFrame#StatusBar {{
    background-color: rgba(10, 10, 10, 128);
    border-bottom: 1px solid rgba(255, 255, 255, 16);
}}

QFrame#StatusBar {{
    border-bottom: none;
    border-top: 1px solid rgba(255, 255, 255, 14);
}}

QFrame#SegPill {{
    background-color: rgba(255, 255, 255, 10);
    border: 1px solid rgba(255, 255, 255, 18);
    border-radius: 10px;
}}

QFrame#SegPill QPushButton {{
    background-color: transparent;
    border: none;
    border-radius: 7px;
    padding: 4px 12px;
    font-size: 11px;
    color: {Obsidian.TEXT_SECONDARY};
}}

QFrame#SegPill QPushButton:hover {{
    color: {Obsidian.TEXT_BRIGHT};
    background-color: rgba(255, 255, 255, 12);
}}

QFrame#SegPill QPushButton[active="true"] {{
    background-color: {Obsidian.ACCENT};
    color: {Obsidian.TEXT_ON_ACCENT};
    font-weight: bold;
}}

QLabel {{
    background-color: transparent;
    border: none;
}}

QLabel#Muted {{
    color: {Obsidian.TEXT_MUTED};
}}

QLabel#Secondary {{
    color: {Obsidian.TEXT_SECONDARY};
}}

QLabel#Bright {{
    color: {Obsidian.TEXT_BRIGHT};
    font-weight: bold;
}}

QPushButton {{
    background-color: rgba(255, 255, 255, 10);
    color: {Obsidian.TEXT_PRIMARY};
    border: 1px solid rgba(255, 255, 255, 14);
    border-radius: 7px;
    padding: 5px 11px;
    font-size: 11px;
}}

QPushButton:hover {{
    background-color: rgba(255, 255, 255, 20);
    border-color: rgba(255, 255, 255, 36);
    color: {Obsidian.TEXT_BRIGHT};
}}

QPushButton:pressed {{
    background-color: rgba(255, 255, 255, 30);
}}

QPushButton[active="true"] {{
    background-color: rgba(255, 255, 255, 28);
    border-color: rgba(255, 255, 255, 58);
    color: {Obsidian.TEXT_BRIGHT};
    font-weight: bold;
}}

QPushButton[ghost="true"] {{
    background-color: transparent;
    border: 1px solid transparent;
    border-radius: 7px;
    color: {Obsidian.TEXT_SECONDARY};
}}

QPushButton[ghost="true"]:hover {{
    background-color: rgba(255, 255, 255, 16);
    border-color: rgba(255, 255, 255, 20);
    color: {Obsidian.TEXT_BRIGHT};
}}

QPushButton[ghost="true"][active="true"] {{
    background-color: rgba(255, 255, 255, 26);
    border-color: rgba(255, 255, 255, 42);
    color: {Obsidian.TEXT_BRIGHT};
    font-weight: bold;
}}

QPushButton#PlayBtn {{
    background-color: {Obsidian.ACCENT};
    color: {Obsidian.TEXT_ON_ACCENT};
    border: none;
    border-radius: 19px;
    font-weight: bold;
    font-size: 14px;
    padding: 0px;
}}

QPushButton#PlayBtn:hover {{
    background-color: {Obsidian.ACCENT_HOVER};
}}

QLineEdit, QSpinBox, QDoubleSpinBox {{
    background-color: rgba(0, 0, 0, 140);
    color: {Obsidian.TEXT_BRIGHT};
    border: 1px solid rgba(255, 255, 255, 20);
    border-radius: 8px;
    padding: 5px 10px;
    font-size: 11px;
}}

QLineEdit:focus, QSpinBox:focus, QDoubleSpinBox:focus {{
    border-color: rgba(255, 255, 255, 72);
    background-color: rgba(8, 8, 8, 220);
}}

QComboBox {{
    background-color: rgba(255, 255, 255, 10);
    color: {Obsidian.TEXT_PRIMARY};
    border: 1px solid rgba(255, 255, 255, 18);
    border-radius: 7px;
    padding: 4px 10px;
    font-size: 11px;
}}

QComboBox:hover {{
    border-color: rgba(255, 255, 255, 42);
    background-color: rgba(255, 255, 255, 16);
}}

QComboBox QAbstractItemView {{
    background-color: {Obsidian.BG_ELEVATED};
    color: {Obsidian.TEXT_PRIMARY};
    border: 1px solid rgba(255, 255, 255, 32);
    border-radius: 8px;
    padding: 4px;
    selection-background-color: {Obsidian.ITEM_ACTIVE};
    selection-color: {Obsidian.TEXT_BRIGHT};
}}

QCheckBox {{
    spacing: 7px;
    color: {Obsidian.TEXT_PRIMARY};
    font-size: 11px;
}}

QCheckBox::indicator {{
    width: 14px;
    height: 14px;
    border: 1px solid rgba(255, 255, 255, 45);
    border-radius: 4px;
    background-color: {Obsidian.BG_INPUT};
}}

QCheckBox::indicator:checked {{
    background-color: {Obsidian.ACCENT};
    border-color: {Obsidian.ACCENT};
}}

QGroupBox {{
    border: 1px solid rgba(255, 255, 255, 18);
    border-radius: 9px;
    margin-top: 8px;
    padding-top: 8px;
    font-size: 11px;
    color: {Obsidian.TEXT_SECONDARY};
}}

QGroupBox::title {{
    subcontrol-origin: margin;
    left: 10px;
    padding: 0 4px;
    color: {Obsidian.TEXT_PRIMARY};
}}

QTabWidget::pane {{
    border: none;
    background-color: transparent;
    top: 0px;
}}

QTabBar::tab {{
    background-color: transparent;
    color: {Obsidian.TEXT_SECONDARY};
    border: none;
    padding: 5px 12px;
    margin-right: 4px;
    border-radius: 7px;
    font-size: 11px;
}}

QTabBar::tab:hover {{
    background-color: rgba(255, 255, 255, 14);
    color: {Obsidian.TEXT_PRIMARY};
}}

QTabBar::tab:selected {{
    background-color: rgba(255, 255, 255, 26);
    color: {Obsidian.TEXT_BRIGHT};
    font-weight: bold;
}}

QTreeWidget, QListWidget, QTableWidget, QTableView {{
    background-color: transparent;
    alternate-background-color: rgba(255, 255, 255, 4);
    border: none;
    border-radius: 8px;
    gridline-color: transparent;
    outline: none;
    font-size: 11px;
    padding: 2px;
}}

QTreeWidget::item, QListWidget::item {{
    padding: 5px 8px;
    border-radius: 6px;
}}

QTreeWidget::item:hover, QListWidget::item:hover, QTableWidget::item:hover {{
    background-color: rgba(255, 255, 255, 12);
}}

QTreeWidget::item:selected, QListWidget::item:selected, QTableWidget::item:selected {{
    background-color: rgba(255, 255, 255, 24);
    color: {Obsidian.TEXT_BRIGHT};
}}

QHeaderView::section {{
    background-color: rgba(255, 255, 255, 4);
    color: {Obsidian.TEXT_SECONDARY};
    border: none;
    border-bottom: 1px solid rgba(255, 255, 255, 16);
    padding: 6px 8px;
    font-size: 10px;
    font-weight: bold;
}}

QHeaderView::section:hover {{
    color: {Obsidian.TEXT_BRIGHT};
    background-color: rgba(255, 255, 255, 12);
}}

QSplitter::handle {{
    background-color: transparent;
}}

QSplitter::handle:hover {{
    background-color: rgba(255, 255, 255, 24);
    border-radius: 2px;
}}

QSlider::groove:horizontal {{
    height: 4px;
    background: rgba(255, 255, 255, 18);
    border: none;
    border-radius: 2px;
}}

QSlider::sub-page:horizontal {{
    background: {Obsidian.TEXT_BRIGHT};
    border-radius: 2px;
}}

QSlider::handle:horizontal {{
    background: {Obsidian.TEXT_BRIGHT};
    border: 1px solid rgba(0, 0, 0, 120);
    width: 12px;
    height: 12px;
    margin: -4px 0;
    border-radius: 6px;
}}

QSlider::groove:vertical {{
    width: 4px;
    background: rgba(255, 255, 255, 18);
    border: none;
    border-radius: 2px;
}}

QSlider::add-page:vertical {{
    background: {Obsidian.TEXT_SECONDARY};
    border-radius: 2px;
}}

QSlider::handle:vertical {{
    background: {Obsidian.TEXT_BRIGHT};
    border: 1px solid rgba(0, 0, 0, 120);
    height: 12px;
    width: 12px;
    margin: 0 -4px;
    border-radius: 6px;
}}

QScrollBar:vertical {{
    background: transparent;
    width: 6px;
    margin: 2px 0;
}}

QScrollBar::handle:vertical {{
    background: rgba(255, 255, 255, 36);
    min-height: 28px;
    border-radius: 3px;
}}

QScrollBar::handle:vertical:hover {{
    background: rgba(255, 255, 255, 72);
}}

QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical,
QScrollBar::add-line:horizontal, QScrollBar::sub-line:horizontal {{
    height: 0px;
    width: 0px;
}}

QScrollBar:horizontal {{
    background: transparent;
    height: 6px;
    margin: 0 2px;
}}

QScrollBar::handle:horizontal {{
    background: rgba(255, 255, 255, 36);
    min-width: 28px;
    border-radius: 3px;
}}

QScrollBar::handle:horizontal:hover {{
    background: rgba(255, 255, 255, 72);
}}

QMenu {{
    background-color: rgba(20, 20, 20, 245);
    border: 1px solid rgba(255, 255, 255, 30);
    border-radius: 9px;
    padding: 5px;
}}

QMenu::item {{
    padding: 6px 20px 6px 12px;
    border-radius: 5px;
    font-size: 11px;
}}

QMenu::item:selected {{
    background-color: rgba(255, 255, 255, 28);
    color: {Obsidian.TEXT_BRIGHT};
}}

QMenu::separator {{
    height: 1px;
    background: rgba(255, 255, 255, 16);
    margin: 4px 8px;
}}
"""
