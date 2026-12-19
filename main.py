"""Entry point for Elio (Obsidian Standalone)."""

from __future__ import annotations

import os
import sys
from pathlib import Path

from PySide6.QtWidgets import QApplication

from main_window import AimpMainWindow
from theme import Obsidian, STYLESHEET, mono_font


def main() -> int:
    if "QT_QPA_PLATFORM" not in os.environ and os.environ.get("WAYLAND_DISPLAY"):
        os.environ["QT_QPA_PLATFORM"] = "wayland;xcb"

    app = QApplication(sys.argv)
    app.setApplicationName("Elio")
    app.setDesktopFileName("elio")
    app.setFont(mono_font(10))
    app.setStyleSheet(STYLESHEET)

    # Ensure crisp dark palette fallback
    pal = app.palette()
    from PySide6.QtGui import QPalette
    from theme import qcolor
    pal.setColor(QPalette.ColorRole.Window, qcolor(Obsidian.BG_SURFACE))
    pal.setColor(QPalette.ColorRole.WindowText, qcolor(Obsidian.TEXT_PRIMARY))
    pal.setColor(QPalette.ColorRole.Base, qcolor(Obsidian.BG_CARD))
    pal.setColor(QPalette.ColorRole.AlternateBase, qcolor(Obsidian.BG_OVERLAY))
    pal.setColor(QPalette.ColorRole.Text, qcolor(Obsidian.TEXT_PRIMARY))
    pal.setColor(QPalette.ColorRole.Button, qcolor(Obsidian.ITEM_BG))
    pal.setColor(QPalette.ColorRole.ButtonText, qcolor(Obsidian.TEXT_PRIMARY))
    pal.setColor(QPalette.ColorRole.Highlight, qcolor(Obsidian.ITEM_ACTIVE))
    pal.setColor(QPalette.ColorRole.HighlightedText, qcolor(Obsidian.TEXT_BRIGHT))
    app.setPalette(pal)

    win = AimpMainWindow()
    win.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())
