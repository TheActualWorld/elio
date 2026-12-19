"""macOS-inspired fluid animations, frosted glass shell, ambient glow, and custom widgets."""

from __future__ import annotations

import math
from typing import Callable

from PIL import Image, ImageEnhance, ImageFilter
from PySide6.QtCore import (
    QEasingCurve,
    QElapsedTimer,
    QParallelAnimationGroup,
    QPointF,
    QPropertyAnimation,
    QRectF,
    Qt,
    QTimer,
    QVariantAnimation,
    Signal,
)
from PySide6.QtGui import (
    QColor,
    QImage,
    QLinearGradient,
    QMouseEvent,
    QPainter,
    QPainterPath,
    QPen,
    QPixmap,
    QRadialGradient,
)
from PySide6.QtWidgets import (
    QAbstractItemView,
    QFrame,
    QGraphicsOpacityEffect,
    QHBoxLayout,
    QPushButton,
    QWidget,
)

from theme import Obsidian, mono_font, qcolor


def fade_in_widget(widget: QWidget, duration_ms: int = 200) -> None:
    """Smoothly fade in a widget with macOS OutCubic easing, cleaning up the effect after."""
    old_anim = getattr(widget, "_fade_anim", None)
    if old_anim is not None:
        old_anim.stop()

    effect = QGraphicsOpacityEffect(widget)
    effect.setOpacity(0.0)
    widget.setGraphicsEffect(effect)

    anim = QPropertyAnimation(effect, b"opacity", widget)
    anim.setDuration(duration_ms)
    anim.setStartValue(0.0)
    anim.setEndValue(1.0)
    anim.setEasingCurve(QEasingCurve.Type.OutCubic)

    def _cleanup() -> None:
        if widget.graphicsEffect() is effect:
            widget.setGraphicsEffect(None)

    anim.finished.connect(_cleanup)
    widget._fade_anim = anim  # type: ignore[attr-defined]
    anim.start()


def animate_pane_visibility(
    pane: QWidget,
    show: bool,
    remembered_width: int = 280,
    duration_ms: int = 230,
    on_done: Callable[[], None] | None = None,
) -> None:
    """Glide a sidebar pane open or closed like a macOS inspector/sidebar."""
    old_group = getattr(pane, "_pane_anim", None)
    if old_group is not None:
        old_group.stop()

    if show:
        if pane.isVisible() and pane.width() > 20:
            if on_done:
                on_done()
            return
        target_w = max(180, getattr(pane, "_last_expanded_width", remembered_width))
        pane.setMinimumWidth(0)
        pane.setMaximumWidth(0)
        pane.setVisible(True)
        start_w, end_w = 0, target_w
    else:
        if not pane.isVisible():
            if on_done:
                on_done()
            return
        cur_w = max(180, pane.width())
        pane._last_expanded_width = cur_w  # type: ignore[attr-defined]
        pane.setMinimumWidth(0)
        start_w, end_w = cur_w, 0

    anim_max = QPropertyAnimation(pane, b"maximumWidth", pane)
    anim_max.setDuration(duration_ms)
    anim_max.setStartValue(start_w)
    anim_max.setEndValue(end_w)
    anim_max.setEasingCurve(QEasingCurve.Type.OutCubic)

    group = QParallelAnimationGroup(pane)
    group.addAnimation(anim_max)

    def _finish() -> None:
        if show:
            pane.setMaximumWidth(16777215)
            pane.setMinimumWidth(140)
        else:
            pane.setVisible(False)
            pane.setMaximumWidth(16777215)
            pane.setMinimumWidth(140)
        if on_done:
            on_done()

    group.finished.connect(_finish)
    pane._pane_anim = group  # type: ignore[attr-defined]
    group.start()


def smooth_scroll_to(view: QAbstractItemView, target_val: int, duration_ms: int = 260) -> None:
    """Smoothly animate a list or table vertical scrollbar to target_val."""
    sb = view.verticalScrollBar()
    clamped = max(sb.minimum(), min(sb.maximum(), target_val))
    if sb.value() == clamped:
        return

    old_anim = getattr(sb, "_smooth_anim", None)
    if old_anim is not None:
        old_anim.stop()

    anim = QPropertyAnimation(sb, b"value", sb)
    anim.setDuration(duration_ms)
    anim.setStartValue(sb.value())
    anim.setEndValue(clamped)
    anim.setEasingCurve(QEasingCurve.Type.OutCubic)
    sb._smooth_anim = anim  # type: ignore[attr-defined]
    anim.start()


def make_ambient_glow_pixmap(src: QPixmap, size: int = 256) -> QPixmap:
    """Generate a heavily blurred, subtly desaturated obsidian ambient backdrop from album art."""
    if src.isNull():
        return QPixmap()
    img = src.toImage().convertToFormat(QImage.Format.Format_RGBA8888)
    w, h = img.width(), img.height()
    if w <= 0 or h <= 0:
        return QPixmap()
    raw = bytes(img.constBits())
    pil = Image.frombytes("RGBA", (w, h), raw, "raw", "RGBA")
    pil = pil.resize((96, 96), Image.Resampling.BILINEAR)
    pil = pil.filter(ImageFilter.GaussianBlur(radius=20))
    pil = ImageEnhance.Color(pil).enhance(0.75)
    pil = ImageEnhance.Brightness(pil).enhance(0.72)
    pil = pil.resize((size, size), Image.Resampling.BICUBIC)
    out_bytes = pil.tobytes("raw", "RGBA")
    qimg = QImage(out_bytes, size, size, size * 4, QImage.Format.Format_RGBA8888).copy()
    return QPixmap.fromImage(qimg)


class ShellGlassFrame(QWidget):
    """Root window surface supporting Hyprland frosted glass + awww-style circular ambient color transitions."""

    # Matches user's awww setup: --transition-type center --transition-duration 1 --transition-bezier .54,0,.34,.99
    GLOW_DURATION_MS: int = 1000
    GLOW_BEZIER: tuple[float, float, float, float] = (0.54, 0.0, 0.34, 0.99)
    GLOW_ORIGIN: tuple[float, float] = (0.5, 0.5)
    GLOW_BUFFER_MAX_DIM: int = 640

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self._frosted: bool = True
        self._ambient_enabled: bool = True
        self._frameless: bool = True
        self._prev_img: QImage | None = None
        self._curr_img: QImage | None = None
        self._curr_key: int | None = None
        self._glow_progress: float = 1.0
        self._glow_origin: tuple[float, float] = self.GLOW_ORIGIN
        self._buf_img: QImage | None = None
        self._layer_img: QImage | None = None
        self._edge_margin = 6
        self.setMouseTracking(True)

        self._glow_curve = QEasingCurve(QEasingCurve.Type.BezierSpline)
        x1, y1, x2, y2 = self.GLOW_BEZIER
        self._glow_curve.addCubicBezierSegment(
            QPointF(x1, y1),
            QPointF(x2, y2),
            QPointF(1.0, 1.0),
        )

        self._glow_elapsed = QElapsedTimer()
        self._glow_timer = QTimer(self)
        self._glow_timer.setTimerType(Qt.TimerType.PreciseTimer)
        self._glow_timer.timeout.connect(self._on_glow_tick)

    def set_frosted(self, enabled: bool) -> None:
        self._frosted = enabled
        self.update()

    def set_frameless(self, enabled: bool) -> None:
        self._frameless = enabled
        self.update()

    def set_ambient_enabled(self, enabled: bool) -> None:
        self._ambient_enabled = enabled
        if not enabled:
            self._glow_timer.stop()
            self._prev_img = None
            self._buf_img = None
            self._layer_img = None
            self._glow_progress = 1.0
        self.update()

    def _frame_interval_ms(self) -> int:
        scr = self.screen()
        hz = float(scr.refreshRate()) if scr is not None else 60.0
        if hz < 30.0 or hz > 360.0:
            hz = 60.0
        hz = min(hz, 144.0)
        return max(6, int(round(1000.0 / hz)))

    def set_ambient_pixmap(
        self,
        glow_pix: QPixmap | None,
        origin: tuple[float, float] | None = None,
    ) -> None:
        valid = glow_pix is not None and not glow_pix.isNull()
        new_key = int(glow_pix.cacheKey()) if valid else None
        if new_key == self._curr_key:
            return

        new_img = (
            glow_pix.toImage().convertToFormat(QImage.Format.Format_ARGB32_Premultiplied)
            if valid
            else None
        )

        if not self._ambient_enabled or self.width() <= 1 or self.height() <= 1:
            self._glow_timer.stop()
            self._prev_img = None
            self._curr_img = new_img
            self._curr_key = new_key
            self._glow_progress = 1.0
            self._buf_img = None
            self._layer_img = None
            self.update()
            return

        # If interrupted mid-transition, freeze the live composite so the new circle expands over it cleanly
        if self._glow_progress < 1.0:
            snap = self._render_circle_composite()
            self._prev_img = snap.copy() if snap is not None else self._curr_img
        else:
            self._prev_img = self._curr_img

        self._curr_img = new_img
        self._curr_key = new_key
        self._glow_origin = origin if origin is not None else self.GLOW_ORIGIN
        self._glow_progress = 0.0
        self._glow_elapsed.restart()
        self._glow_timer.start(self._frame_interval_ms())
        self.update()

    def _on_glow_tick(self) -> None:
        raw_t = self._glow_elapsed.elapsed() / float(self.GLOW_DURATION_MS)
        if raw_t >= 1.0:
            self._glow_timer.stop()
            self._prev_img = None
            self._buf_img = None
            self._layer_img = None
            self._glow_progress = 1.0
        else:
            self._glow_progress = self._glow_curve.valueForProgress(max(0.0, raw_t))
        self.update()

    def _ensure_buffers(self) -> tuple[QImage, QImage] | None:
        w, h = self.width(), self.height()
        if w <= 0 or h <= 0:
            return None
        scale = min(1.0, float(self.GLOW_BUFFER_MAX_DIM) / float(max(w, h)))
        bw = max(1, int(round(w * scale)))
        bh = max(1, int(round(h * scale)))
        if self._buf_img is None or self._buf_img.width() != bw or self._buf_img.height() != bh:
            self._buf_img = QImage(bw, bh, QImage.Format.Format_ARGB32_Premultiplied)
            self._layer_img = QImage(bw, bh, QImage.Format.Format_ARGB32_Premultiplied)
        assert self._layer_img is not None
        return self._buf_img, self._layer_img

    def _render_circle_composite(self) -> QImage | None:
        pair = self._ensure_buffers()
        if pair is None:
            return None
        buf, layer = pair
        bw, bh = float(buf.width()), float(buf.height())
        ox, oy = self._glow_origin
        cx, cy = bw * ox, bh * oy
        max_r = math.hypot(max(cx, bw - cx), max(cy, bh - cy))
        feather = max(12.0, max_r * 0.055)
        half_f = feather * 0.5

        prog = max(0.0, min(1.0, self._glow_progress))
        r_center = prog * (max_r + feather) - half_f
        r_outer = max(0.0, r_center + half_f)
        r_inner = max(0.0, r_center - half_f)

        grad = QRadialGradient(cx, cy, max(r_outer, 0.001))
        if r_outer <= 0.001:
            grad.setColorAt(0.0, QColor(255, 255, 255, 0))
            grad.setColorAt(1.0, QColor(255, 255, 255, 0))
        elif r_inner <= 0.0:
            ca = int(round(255.0 * min(1.0, r_outer / feather)))
            grad.setColorAt(0.0, QColor(255, 255, 255, ca))
            grad.setColorAt(1.0, QColor(255, 255, 255, 0))
        else:
            grad.setColorAt(0.0, QColor(255, 255, 255, 255))
            grad.setColorAt(min(0.999, r_inner / r_outer), QColor(255, 255, 255, 255))
            grad.setColorAt(1.0, QColor(255, 255, 255, 0))

        rect = buf.rect()
        bp = QPainter(buf)
        bp.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, True)
        bp.setCompositionMode(QPainter.CompositionMode.CompositionMode_Source)
        if self._prev_img is not None:
            bp.drawImage(rect, self._prev_img)
            bp.setCompositionMode(QPainter.CompositionMode.CompositionMode_DestinationOut)
            bp.fillRect(rect, grad)
        else:
            bp.fillRect(rect, Qt.GlobalColor.transparent)

        if self._curr_img is not None and r_outer > 0.001:
            lp = QPainter(layer)
            lp.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, True)
            lp.setCompositionMode(QPainter.CompositionMode.CompositionMode_Source)
            lp.fillRect(rect, grad)
            lp.setCompositionMode(QPainter.CompositionMode.CompositionMode_SourceIn)
            lp.drawImage(rect, self._curr_img)
            lp.end()

            bp.setCompositionMode(QPainter.CompositionMode.CompositionMode_Plus)
            bp.drawImage(0, 0, layer)

        bp.end()
        return buf

    def _edges_at(self, pos: QPointF) -> Qt.Edge:
        edges = Qt.Edge(0)
        if not self._frameless:
            return edges
        m = self._edge_margin
        if pos.x() <= m:
            edges |= Qt.Edge.LeftEdge
        elif pos.x() >= self.width() - m:
            edges |= Qt.Edge.RightEdge
        if pos.y() <= m:
            edges |= Qt.Edge.TopEdge
        elif pos.y() >= self.height() - m:
            edges |= Qt.Edge.BottomEdge
        return edges

    def mousePressEvent(self, ev: QMouseEvent) -> None:
        if self._frameless and ev.button() == Qt.MouseButton.LeftButton:
            edges = self._edges_at(ev.position())
            if edges != Qt.Edge(0):
                win = self.window().windowHandle()
                if win is not None and win.startSystemResize(edges):
                    ev.accept()
                    return
        super().mousePressEvent(ev)

    def mouseMoveEvent(self, ev: QMouseEvent) -> None:
        if self._frameless:
            edges = self._edges_at(ev.position())
            if edges in (Qt.Edge.LeftEdge | Qt.Edge.TopEdge, Qt.Edge.RightEdge | Qt.Edge.BottomEdge):
                self.setCursor(Qt.CursorShape.SizeFDiagCursor)
            elif edges in (Qt.Edge.RightEdge | Qt.Edge.TopEdge, Qt.Edge.LeftEdge | Qt.Edge.BottomEdge):
                self.setCursor(Qt.CursorShape.SizeBDiagCursor)
            elif edges & (Qt.Edge.LeftEdge | Qt.Edge.RightEdge):
                self.setCursor(Qt.CursorShape.SizeHorCursor)
            elif edges & (Qt.Edge.TopEdge | Qt.Edge.BottomEdge):
                self.setCursor(Qt.CursorShape.SizeVerCursor)
            else:
                self.unsetCursor()
        super().mouseMoveEvent(ev)

    def paintEvent(self, _ev) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, True)

        w, h = float(self.width()), float(self.height())
        radius = 12.0 if self._frameless else 0.0
        rect = QRectF(0.5, 0.5, w - 1.0, h - 1.0)
        clip = QPainterPath()
        clip.addRoundedRect(rect, radius, radius)
        p.setClipPath(clip)

        base_col = QColor(6, 6, 6, 132) if self._frosted else qcolor(Obsidian.BG_BASE)
        p.fillRect(self.rect(), base_col)

        if self._ambient_enabled:
            if self._glow_progress < 1.0 and (self._prev_img is not None or self._curr_img is not None):
                comp = self._render_circle_composite()
                if comp is not None:
                    p.setOpacity(0.45)
                    p.drawImage(self.rect(), comp)
            elif self._curr_img is not None:
                p.setOpacity(0.45)
                p.drawImage(self.rect(), self._curr_img)
            p.setOpacity(1.0)

            # Soft radial obsidian vignette so lists & tables stay razor-sharp
            vig = QRadialGradient(w * 0.25, h * 0.22, max(w, h) * 0.90)
            vig.setColorAt(0.0, QColor(0, 0, 0, 12))
            vig.setColorAt(0.55, QColor(5, 5, 5, 88))
            vig.setColorAt(1.0, QColor(4, 4, 4, 155 if self._frosted else 235))
            p.fillRect(self.rect(), vig)

            # Subtle vertical sheen at top edge
            top_grad = QLinearGradient(0, 0, 0, 120)
            top_grad.setColorAt(0.0, QColor(255, 255, 255, 10))
            top_grad.setColorAt(1.0, QColor(255, 255, 255, 0))
            p.fillRect(QRectF(0, 0, w, 120), top_grad)

        p.setClipping(False)
        if self._frameless:
            p.setPen(QPen(QColor(255, 255, 255, 24), 1.0))
            p.drawRoundedRect(rect, radius, radius)
        p.end()


class MacTrafficLights(QWidget):
    """Minimal macOS traffic-light dots (monochrome by default, color-tinted on hover)."""

    closeClicked = Signal()
    minimizeClicked = Signal()
    maximizeClicked = Signal()

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self._group_hover = False
        lay = QHBoxLayout(self)
        lay.setContentsMargins(0, 0, 4, 0)
        lay.setSpacing(7)

        self._dots: list[tuple[QPushButton, QColor, str]] = []
        specs = [
            (QColor("#ff5f57"), "×", "Close", self.closeClicked.emit),
            (QColor("#febc2e"), "−", "Minimize", self.minimizeClicked.emit),
            (QColor("#28c840"), "+", "Maximize / Restore", self.maximizeClicked.emit),
        ]
        for col, glyph, tip, slot in specs:
            btn = QPushButton("")
            btn.setFixedSize(12, 12)
            btn.setToolTip(tip)
            btn.setCursor(Qt.CursorShape.PointingHandCursor)
            btn.clicked.connect(slot)
            lay.addWidget(btn)
            self._dots.append((btn, col, glyph))
        self._apply_styles()

    def enterEvent(self, ev) -> None:
        self._group_hover = True
        self._apply_styles()
        super().enterEvent(ev)

    def leaveEvent(self, ev) -> None:
        self._group_hover = False
        self._apply_styles()
        super().leaveEvent(ev)

    def _apply_styles(self) -> None:
        for btn, col, glyph in self._dots:
            if self._group_hover:
                btn.setText(glyph)
                btn.setStyleSheet(
                    f"QPushButton {{ background-color: {col.name()}; color: rgba(0, 0, 0, 190); "
                    f"border: none; border-radius: 6px; font-size: 9px; font-weight: bold; padding: 0px; }}"
                    f"QPushButton:hover {{ background-color: {col.lighter(115).name()}; }}"
                )
            else:
                btn.setText("")
                btn.setStyleSheet(
                    "QPushButton { background-color: rgba(255, 255, 255, 38); border: 1px solid rgba(255, 255, 255, 25); "
                    "border-radius: 6px; padding: 0px; }"
                )


class DraggerTopBar(QFrame):
    """Top bar that supports native Wayland window drag and double-click maximize."""

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self._frameless = True

    def set_frameless(self, enabled: bool) -> None:
        self._frameless = enabled

    def mousePressEvent(self, ev: QMouseEvent) -> None:
        if self._frameless and ev.button() == Qt.MouseButton.LeftButton:
            child = self.childAt(ev.position().toPoint())
            if not isinstance(child, QPushButton):
                win = self.window().windowHandle()
                if win is not None and win.startSystemMove():
                    ev.accept()
                    return
        super().mousePressEvent(ev)

    def mouseDoubleClickEvent(self, ev: QMouseEvent) -> None:
        if self._frameless and ev.button() == Qt.MouseButton.LeftButton:
            child = self.childAt(ev.position().toPoint())
            if not isinstance(child, QPushButton):
                w = self.window()
                w.showNormal() if w.isMaximized() else w.showMaximized()
                ev.accept()
                return
        super().mouseDoubleClickEvent(ev)


class RoundedArtWidget(QWidget):
    """macOS-style squircle album art with smooth cross-fade and subtle glass border."""

    def __init__(self, size: int = 64, radius: int = 10, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setFixedSize(size, size)
        self._radius = radius
        self._prev_pix: QPixmap | None = None
        self._curr_pix: QPixmap | None = None
        self._fade: float = 1.0
        self._playing: bool = False
        self._scale: float = 1.0

        self._fade_anim = QVariantAnimation(self)
        self._fade_anim.setDuration(280)
        self._fade_anim.setEasingCurve(QEasingCurve.Type.OutCubic)
        self._fade_anim.valueChanged.connect(self._on_fade_step)
        self._fade_anim.finished.connect(self._on_fade_done)

        self._scale_anim = QVariantAnimation(self)
        self._scale_anim.setDuration(260)
        self._scale_anim.setEasingCurve(QEasingCurve.Type.OutBack)
        self._scale_anim.valueChanged.connect(self._on_scale_step)

    def _on_fade_step(self, val: object) -> None:
        self._fade = float(val)
        self.update()

    def _on_fade_done(self) -> None:
        self._prev_pix = None
        self._fade = 1.0
        self.update()

    def _on_scale_step(self, val: object) -> None:
        self._scale = float(val)
        self.update()

    def set_playing(self, playing: bool) -> None:
        if self._playing == playing:
            return
        self._playing = playing
        self._scale_anim.stop()
        self._scale_anim.setStartValue(self._scale)
        self._scale_anim.setEndValue(1.03 if playing else 0.98)
        self._scale_anim.start()

    def clear_art(self) -> None:
        if self._curr_pix is None and self._prev_pix is None:
            return
        self._prev_pix = self._curr_pix
        self._curr_pix = None
        self._start_fade()

    def set_art(self, pix: QPixmap) -> None:
        if pix.isNull():
            self.clear_art()
            return
        dpr = self.devicePixelRatioF()
        target = int(round(self.width() * dpr))
        scaled = pix.scaled(
            target,
            target,
            Qt.AspectRatioMode.KeepAspectRatioByExpanding,
            Qt.TransformationMode.SmoothTransformation,
        )
        scaled.setDevicePixelRatio(dpr)
        self._prev_pix = self._curr_pix
        self._curr_pix = scaled
        self._start_fade()

    def _start_fade(self) -> None:
        self._fade_anim.stop()
        self._fade = 0.0
        self._fade_anim.setStartValue(0.0)
        self._fade_anim.setEndValue(1.0)
        self._fade_anim.start()

    def paintEvent(self, _ev) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, True)

        w = float(self.width())
        h = float(self.height())
        rect = QRectF(0.5, 0.5, w - 1.0, h - 1.0)

        clip = QPainterPath()
        clip.addRoundedRect(rect, self._radius, self._radius)
        p.setClipPath(clip)

        p.fillRect(self.rect(), qcolor(Obsidian.BG_CARD))

        if abs(self._scale - 1.0) > 0.001:
            p.save()
            p.translate(w / 2.0, h / 2.0)
            p.scale(self._scale, self._scale)
            p.translate(-w / 2.0, -h / 2.0)

        if self._prev_pix is not None and self._fade < 1.0:
            p.setOpacity(1.0 - self._fade)
            self._draw_centered_pix(p, self._prev_pix, w, h)

        if self._curr_pix is not None:
            p.setOpacity(self._fade)
            self._draw_centered_pix(p, self._curr_pix, w, h)
        elif self._prev_pix is None or self._fade >= 0.5:
            p.setOpacity(self._fade if self._prev_pix is not None else 1.0)
            p.setFont(mono_font(max(22, int(w * 0.28))))
            p.setPen(qcolor(Obsidian.TEXT_BRIGHT if self._playing else Obsidian.TEXT_SECONDARY))
            p.drawText(self.rect(), Qt.AlignmentFlag.AlignCenter, "󰝚")

        if abs(self._scale - 1.0) > 0.001:
            p.restore()

        p.setClipping(False)
        p.setOpacity(1.0)
        border_col = QColor(255, 255, 255, 44 if self._playing else 22)
        p.setPen(QPen(border_col, 1.0))
        p.drawRoundedRect(rect, self._radius, self._radius)
        p.end()

    @staticmethod
    def _draw_centered_pix(p: QPainter, pix: QPixmap, w: float, h: float) -> None:
        pw = pix.width() / pix.devicePixelRatioF()
        ph = pix.height() / pix.devicePixelRatioF()
        x = (w - pw) / 2.0
        y = (h - ph) / 2.0
        p.drawPixmap(int(round(x)), int(round(y)), pix)


class SpringPlayButton(QPushButton):
    """Circular macOS-inspired Play/Pause pill with spring hover & press scale."""

    def __init__(self, text: str = "󰐊", parent: QWidget | None = None) -> None:
        super().__init__(text, parent)
        self.setObjectName("PlayBtn")
        self.setFixedSize(40, 40)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self._scale = 1.0
        self._hovered = False

        self._anim = QVariantAnimation(self)
        self._anim.setDuration(170)
        self._anim.setEasingCurve(QEasingCurve.Type.OutBack)
        self._anim.valueChanged.connect(self._on_val)

    def _on_val(self, val: object) -> None:
        self._scale = float(val)
        self.update()

    def _animate_to(self, target: float, easing: QEasingCurve.Type = QEasingCurve.Type.OutBack) -> None:
        self._anim.stop()
        self._anim.setEasingCurve(easing)
        self._anim.setStartValue(self._scale)
        self._anim.setEndValue(target)
        self._anim.start()

    def enterEvent(self, ev) -> None:
        self._hovered = True
        self._animate_to(1.07)
        super().enterEvent(ev)

    def leaveEvent(self, ev) -> None:
        self._hovered = False
        self._animate_to(1.0, QEasingCurve.Type.OutCubic)
        super().leaveEvent(ev)

    def mousePressEvent(self, ev) -> None:
        if ev.button() == Qt.MouseButton.LeftButton:
            self._animate_to(0.91, QEasingCurve.Type.OutCubic)
        super().mousePressEvent(ev)

    def mouseReleaseEvent(self, ev) -> None:
        self._animate_to(1.07 if self._hovered else 1.0)
        super().mouseReleaseEvent(ev)

    def paintEvent(self, _ev) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        w = float(self.width())
        h = float(self.height())
        r = (min(w, h) / 2.0 - 2.0) * self._scale

        cx, cy = w / 2.0, h / 2.0
        bg = QColor("#ffffff") if not self._hovered else QColor("#ebebeb")
        p.setPen(Qt.PenStyle.NoPen)
        p.setBrush(bg)
        p.drawEllipse(QRectF(cx - r, cy - r, r * 2.0, r * 2.0))

        p.setPen(QColor("#000000"))
        p.setFont(mono_font(14, bold=True))
        p.drawText(self.rect(), Qt.AlignmentFlag.AlignCenter, self.text())
        p.end()
