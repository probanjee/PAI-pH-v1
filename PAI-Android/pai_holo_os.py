#!/usr/bin/env python3
"""
P.A.I. Holo OS (Android Concept) — Interactive Holographic Phone Visualization.

A standalone Python script using PyQt6 (pure software QPainter + NumPy; optional
Pillow for GIF export and OpenCV for MP4 export) that renders and animates an
Android-only holographic mobile OS shell:

  • Sleek obsidian titanium Android phone frame with live status bar & gesture pill
  • Central dynamic 3D gyroscopic P.A.I. reactor orb with volumetric glow, tilted
    orbital rings, radial micro-ticks, reactive waveform arcs & depth-cued particles
  • Circular 3D rotating app icon carousel orbiting around the central orb with
    inertia drag/swipe, wheel scroll, snap easing & hover/selection reticles
  • Sleek semi-transparent glassmorphic windows that emerge from the selected app
    with minimalist holographic data visualizations, interactive controls, and
    an image viewer (loading P.A.I. artwork from ../PAI/image/ when available,
    plus crisp procedural holographic visuals)

Interactive Controls:
  • Hold & drag P.A.I. orb     — reveal 4 buttons inside orb (drag to select; tap does nothing)
  • Drag / swipe carousel      — spin the circular carousel with inertia
  • Mouse wheel / ← →          — rotate to previous / next app icon
  • Click any icon / Enter     — open the app's holographic glass window
  • 1–7 keys                   — jump directly to & open apps 1–7
  • Click × / Esc / Home bar   — dismiss the active window
  • Space                      — toggle carousel auto-rotation
  • T                          — cycle OS accent theme

CLI Export Modes:
  python pai_holo_os.py                          # launch interactive phone window
  python pai_holo_os.py --app pulse              # launch with an app window open
  python pai_holo_os.py --preview out.png        # 3-panel showcase PNG
  python pai_holo_os.py --single out.png --app optics
  python pai_holo_os.py --single out.png --orb-menu --orb-hover top
  python pai_holo_os.py --gif out.gif            # smooth animated demo GIF
  python pai_holo_os.py --mp4 out.mp4            # smooth animated demo MP4
"""

from __future__ import annotations

import argparse
import datetime as _dt
import math
import os
import random
import sys
import time
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
from PyQt6.QtCore import QLineF, QPointF, QRectF, Qt, QTimer
from PyQt6.QtGui import (
    QBrush,
    QColor,
    QFont,
    QFontDatabase,
    QFontMetricsF,
    QImage,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QRadialGradient,
)
from PyQt6.QtWidgets import QApplication, QWidget

# ── Logical Android viewport geometry (9 : 19.5 ratio) ───────────────────────
SCREEN_W = 390.0
SCREEN_H = 844.0
BEZEL = 14.0
FRAME_W = SCREEN_W + BEZEL * 2
FRAME_H = SCREEN_H + BEZEL * 2
SCREEN_R = 44.0
FRAME_R = 56.0
MARGIN_X = 28.0
MARGIN_Y = 22.0
CANVAS_W = FRAME_W + MARGIN_X * 2
CANVAS_H = FRAME_H + MARGIN_Y * 2

RGB = tuple[int, int, int]

THEMES: list[tuple[str, RGB]] = [
    ("CYAN", (0, 212, 255)),
    ("EMERALD", (56, 245, 178)),
    ("AMBER", (255, 189, 97)),
    ("VIOLET", (158, 130, 255)),
]


@dataclass(frozen=True)
class OrbAction:
    id: str
    label_open: str
    label_home: str
    angle_deg: float     # screen coords: -90 up, 0 right, 90 down, 180 left
    accent: RGB
    glyph_id: str


ORB_ACTIONS: list[OrbAction] = [
    OrbAction("voice", "VOICE", "VOICE", -90.0, (90, 232, 255), "voice"),
    OrbAction("pulse", "PULSE", "PULSE", 0.0, (58, 245, 178), "pulse"),
    OrbAction("home", "HOME", "ORBIT", 90.0, (255, 189, 97), "home"),
    OrbAction("comms", "COMMS", "COMMS", 180.0, (255, 164, 90), "comms"),
]

ORB_HOLD_SEC = 0.14
ORB_OPEN_DRAG_PX = 10.0
ORB_SELECT_MIN_PX = 22.0


@dataclass(frozen=True)
class HoloApp:
    id: str
    code: str
    label: str
    subtitle: str
    accent: RGB
    orb_state: str
    tag: str


APPS: list[HoloApp] = [
    HoloApp("pulse", "01", "PULSE", "System Telemetry", (58, 245, 178), "MONITOR", "ANDROID SOC"),
    HoloApp("optics", "02", "OPTICS", "Holo Gallery", (158, 130, 255), "RENDER", "MEDIA CORE"),
    HoloApp("comms", "03", "COMMS", "Calls & Relay", (255, 164, 90), "LINKED", "VOICE BRIDGE"),
    HoloApp("radar", "04", "RADAR", "Spatial & Net", (0, 212, 255), "SCANNING", "5G MESH"),
    HoloApp("vault", "05", "VAULT", "Notes & Tasks", (255, 189, 97), "SYNCED", "LOCAL STORE"),
    HoloApp("voice", "06", "VOICE", "Audio Core", (90, 232, 255), "LISTENING", "STT / TTS"),
    HoloApp("os", "07", "SHELL", "Android OS", (255, 110, 156), "ACTIVE", "PAI-OS 1.0"),
]


# ── Color & easing helpers ───────────────────────────────────────────────────
def _clamp(v: float, lo: float = 0.0, hi: float = 1.0) -> float:
    return lo if v < lo else hi if v > hi else v


def _lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def _mix_rgb(a: RGB, b: RGB, t: float) -> RGB:
    t = _clamp(t)
    return (
        int(a[0] + (b[0] - a[0]) * t),
        int(a[1] + (b[1] - a[1]) * t),
        int(a[2] + (b[2] - a[2]) * t),
    )


def _rgba(rgb: RGB, alpha: float) -> QColor:
    return QColor(rgb[0], rgb[1], rgb[2], int(_clamp(alpha) * 255))


def _ease_out_cubic(t: float) -> float:
    t = _clamp(t)
    return 1.0 - (1.0 - t) ** 3


def _ease_out_back(t: float, s: float = 1.15) -> float:
    t = _clamp(t)
    u = t - 1.0
    return 1.0 + u * u * ((s + 1.0) * u + s)


def _ease_in_out_cubic(t: float) -> float:
    t = _clamp(t)
    return 4.0 * t * t * t if t < 0.5 else 1.0 - (-2.0 * t + 2.0) ** 3 / 2.0


def _pick_font(candidates: list[str], fallback: str) -> str:
    installed = set(QFontDatabase.families())
    for name in candidates:
        if name in installed:
            return name
    return fallback


def _ensure_system_fonts() -> None:
    """In headless Qt offscreen mode on Windows, system fonts are not preloaded."""
    if QFontDatabase.families():
        return
    font_dirs = [Path(os.environ.get("WINDIR", r"C:\Windows")) / "Fonts",
                 Path("/usr/share/fonts")]
    wanted = [
        "bahnschrift.ttf",
        "segoeui.ttf", "segoeuib.ttf", "segoeuisl.ttf",
        "consola.ttf", "consolab.ttf",
        "arial.ttf", "arialbd.ttf",
        "DejaVuSans.ttf", "DejaVuSansMono.ttf",
    ]
    for d in font_dirs:
        if not d.is_dir():
            continue
        for fname in wanted:
            fp = d / fname
            if fp.is_file():
                QFontDatabase.addApplicationFont(str(fp))
        if not QFontDatabase.families():
            for fp in list(d.rglob("*.ttf"))[:20]:
                QFontDatabase.addApplicationFont(str(fp))


class _Fonts:
    def __init__(self) -> None:
        _ensure_system_fonts()
        self.sans = _pick_font(
            ["Segoe UI", "Segoe UI Variable Display", "Bahnschrift", "Inter", "DejaVu Sans", "Arial"],
            "Sans Serif",
        )
        self.mono = _pick_font(
            ["Consolas", "Cascadia Mono", "SF Mono", "DejaVu Sans Mono", "Courier New"],
            self.sans,
        )
        self.disp = _pick_font(
            ["Bahnschrift", "Segoe UI", "DejaVu Sans", "Arial"],
            self.sans,
        )

    def make(self, family: str, size: float, weight: QFont.Weight = QFont.Weight.Normal,
             letter_spacing: float = 0.0) -> QFont:
        f = QFont(family)
        f.setPixelSize(max(1, int(round(size))))
        f.setWeight(weight)
        if letter_spacing:
            f.setLetterSpacing(QFont.SpacingType.AbsoluteSpacing, letter_spacing)
        f.setHintingPreference(QFont.HintingPreference.PreferNoHinting)
        return f


def _draw_tracked_text(p: QPainter, x: float, y: float, text: str, font: QFont, color: QColor,
                       align: str = "left") -> None:
    p.save()
    p.setFont(font)
    p.setPen(color)
    fm = QFontMetricsF(font)
    w = fm.horizontalAdvance(text)
    if align == "center":
        x -= w * 0.5
    elif align == "right":
        x -= w
    p.drawText(QPointF(x, y), text)
    p.restore()


# ── Simulation & UI state ────────────────────────────────────────────────────
@dataclass
class HoloState:
    t: float = 0.0
    carousel_angle: float = 0.0       # radians; index 0 sits at front (pi/2)
    carousel_vel: float = 0.0         # angular velocity (rad/s) for drag inertia
    carousel_target: float | None = None
    auto_orbit: bool = True
    dragging: bool = False

    selected_idx: int = -1            # -1 means Home (orb centered, full carousel)
    focus_idx: int = 0                # front-most carousel slot
    hover_idx: int = -1

    open_progress: float = 0.0        # 0 = home, 1 = glass window fully emerged
    open_target: float = 0.0
    window_switch_anim: float = 1.0   # fades content inside window when switching apps
    last_app_idx: int = 0
    orb_pulse: float = 0.0            # brief energy pulse on tap / selection

    theme_idx: int = 0
    glow_level: float = 1.0           # 0.6..1.3 adjustable inside SHELL app
    orb_color: RGB = (0, 212, 255)

    # Interactive per-app states
    gallery_idx: int = 0
    notes_done: list[bool] = field(default_factory=lambda: [True, False, False, False])
    voice_boost: bool = False
    ai_call_armed: bool = False
    radar_ping_t: float = -10.0

    # P.A.I. orb hold-and-drag 4-button radial menu (orb is NOT a tap trigger)
    orb_pressing: bool = False
    orb_press_start_t: float = 0.0
    orb_drag_pt: QPointF = field(default_factory=QPointF)
    orb_drag_dist: float = 0.0
    orb_menu_open: float = 0.0        # 0 = hidden inside orb, 1 = 4 buttons expanded
    orb_menu_target: float = 0.0
    orb_menu_hover: int = -1          # -1 cancel deadzone, 0..3 cardinal sector
    orb_hint_timer: float = 0.0       # shows brief "HOLD + DRAG" cue after plain tap
    orb_show_drag_bead: bool = False  # True during pointer drag or scripted demo

    # Dynamic hit regions populated on every render pass (logical screen coords)
    icon_hits: list[tuple[int, float, float, float]] = field(default_factory=list)
    close_hit: QRectF = field(default_factory=QRectF)
    window_rect: QRectF = field(default_factory=QRectF)
    orb_hit: tuple[float, float, float] = (195.0, 396.0, 88.0)
    home_bar_hit: QRectF = field(default_factory=QRectF)
    control_hits: list[tuple[str, QRectF]] = field(default_factory=list)

    @property
    def current_app(self) -> HoloApp | None:
        if 0 <= self.selected_idx < len(APPS):
            return APPS[self.selected_idx]
        return None

    @property
    def active_accent(self) -> RGB:
        if self.open_target > 0.5 and 0 <= self.selected_idx < len(APPS):
            return APPS[self.selected_idx].accent
        return THEMES[self.theme_idx][1]

    def snap_angle_for(self, idx: int) -> float:
        step = 2.0 * math.pi / len(APPS)
        desired = -idx * step
        # Choose nearest equivalent angle modulo 2*pi
        diff = (desired - self.carousel_angle + math.pi) % (2.0 * math.pi) - math.pi
        return self.carousel_angle + diff

    def focus_nearest(self) -> int:
        step = 2.0 * math.pi / len(APPS)
        best_i = 0
        best_sin = -2.0
        for i in range(len(APPS)):
            ang = math.pi * 0.5 + i * step + self.carousel_angle
            s = math.sin(ang)
            if s > best_sin:
                best_sin = s
                best_i = i
        return best_i

    def open_app(self, idx: int) -> None:
        idx = idx % len(APPS)
        if self.selected_idx != idx:
            self.window_switch_anim = 0.0 if self.open_progress > 0.3 else 1.0
        self.selected_idx = idx
        self.last_app_idx = idx
        self.focus_idx = idx
        self.carousel_target = self.snap_angle_for(idx)
        self.carousel_vel = 0.0
        self.open_target = 1.0
        self.orb_pulse = 1.0

    def close_app(self) -> None:
        self.open_target = 0.0
        self.orb_pulse = 0.55

    def rotate_step(self, delta: int) -> None:
        cur = self.focus_nearest()
        nxt = (cur + delta) % len(APPS)
        self.carousel_target = self.snap_angle_for(nxt)
        self.carousel_vel = 0.0
        self.focus_idx = nxt
        if self.open_target > 0.5:
            self.open_app(nxt)

    def advance(self, dt: float) -> None:
        dt = max(0.0, min(0.05, dt))
        self.t += dt

        # Orb energy pulse & tap-hint decay
        self.orb_pulse = max(0.0, self.orb_pulse - dt * 1.9)
        self.orb_hint_timer = max(0.0, self.orb_hint_timer - dt)

        # Activate 4-button orb radial menu after brief press-and-hold
        if self.orb_pressing and self.orb_menu_target < 0.5:
            if (self.t - self.orb_press_start_t) >= ORB_HOLD_SEC:
                self.orb_menu_target = 1.0
                self.orb_pulse = max(self.orb_pulse, 0.55)

        # Smooth spring easing for the 4-button orb menu expansion/collapse
        m_rate = 11.5 if self.orb_menu_target > self.orb_menu_open else 10.5
        diff_m = self.orb_menu_target - self.orb_menu_open
        self.orb_menu_open += diff_m * (1.0 - math.exp(-m_rate * dt))
        if abs(diff_m) < 0.002:
            self.orb_menu_open = self.orb_menu_target

        # Open / close easing (smooth spring-like arrival)
        rate = 4.6 if self.open_target > self.open_progress else 5.8
        diff_o = self.open_target - self.open_progress
        self.open_progress += diff_o * (1.0 - math.exp(-rate * dt))
        if abs(diff_o) < 0.002:
            self.open_progress = self.open_target
            if self.open_progress == 0.0 and self.open_target == 0.0:
                self.selected_idx = -1

        # Window tab content transition
        if self.window_switch_anim < 1.0:
            self.window_switch_anim = min(1.0, self.window_switch_anim + dt * 4.5)

        # Carousel kinematics
        if not self.dragging:
            if self.carousel_target is not None:
                diff = self.carousel_target - self.carousel_angle
                self.carousel_angle += diff * (1.0 - math.exp(-9.5 * dt))
                if abs(diff) < 0.003:
                    self.carousel_angle = self.carousel_target
                    self.carousel_target = None
            elif abs(self.carousel_vel) > 0.005:
                self.carousel_angle += self.carousel_vel * dt
                self.carousel_vel *= math.exp(-4.2 * dt)
                if abs(self.carousel_vel) < 0.06:
                    self.carousel_vel = 0.0
                    nearest = self.focus_nearest()
                    self.carousel_target = self.snap_angle_for(nearest)
            elif self.auto_orbit and self.open_target < 0.5 and self.hover_idx < 0:
                self.carousel_angle += 0.24 * dt

        self.focus_idx = self.focus_nearest()

        # Smooth RGB interpolation for orb energy color
        if self.orb_menu_open > 0.25 and 0 <= self.orb_menu_hover < len(ORB_ACTIONS):
            target_rgb = ORB_ACTIONS[self.orb_menu_hover].accent
        else:
            target_rgb = self.active_accent
        k = 1.0 - math.exp(-6.0 * dt)
        self.orb_color = (
            int(round(_lerp(self.orb_color[0], target_rgb[0], k))),
            int(round(_lerp(self.orb_color[1], target_rgb[1], k))),
            int(round(_lerp(self.orb_color[2], target_rgb[2], k))),
        )

    def update_orb_drag(self, pt: QPointF) -> None:
        ox, oy, _ = self.orb_hit
        dx = pt.x() - ox
        dy = pt.y() - oy
        dist = math.hypot(dx, dy)
        self.orb_drag_pt = pt
        self.orb_drag_dist = max(self.orb_drag_dist, dist)
        self.orb_show_drag_bead = True
        if dist >= ORB_OPEN_DRAG_PX:
            self.orb_menu_target = 1.0
        if dist < ORB_SELECT_MIN_PX:
            self.orb_menu_hover = -1
        elif abs(dx) >= abs(dy):
            self.orb_menu_hover = 1 if dx > 0.0 else 3  # RIGHT / LEFT
        else:
            self.orb_menu_hover = 2 if dy > 0.0 else 0  # DOWN / UP


# ── Gallery assets (real P.A.I. imagery if available + procedural slides) ────
@dataclass
class GallerySlide:
    title: str
    meta: str
    kind: str                  # "image" or "procedural"
    image: QImage | None = None
    proc_id: str = ""
    accent: RGB = (158, 130, 255)


def _load_gallery_slides() -> list[GallerySlide]:
    slides: list[GallerySlide] = []
    img_dir = Path(__file__).resolve().parent.parent / "PAI" / "image"
    candidates = [
        ("PAI_Orb_States.png", "CORE // ORB STATES", "MATRIX · 6 MODES", (0, 212, 255)),
        ("PAI Listening mode.png", "NEURAL // LISTENING", "CAPTURE · 16 kHz", (58, 245, 178)),
        ("PAI Thinking mode.png", "NEURAL // THINKING", "SYNTH · ACTIVE", (255, 189, 97)),
        ("future update.png", "SPEC // NEXT BUILD", "ROADMAP · v2.0", (158, 130, 255)),
    ]
    for fname, title, meta, acc in candidates:
        p = img_dir / fname
        if p.is_file():
            qi = QImage(str(p))
            if not qi.isNull():
                # Pre-scale smoothly so 60fps rendering stays snappy
                scaled = qi.scaled(
                    640, 420,
                    Qt.AspectRatioMode.KeepAspectRatioByExpanding,
                    Qt.TransformationMode.SmoothTransformation,
                )
                slides.append(GallerySlide(title, meta, "image", scaled, "", acc))
    # Always include crisp procedural holographic blueprints as well
    slides.append(GallerySlide("BLUEPRINT // GYRO", "MESH · 3-AXIS RING", "procedural", None, "gyro", (0, 212, 255)))
    slides.append(GallerySlide("TERRAIN // ORBIT", "LIDAR · TOPOLOGY", "procedural", None, "terrain", (158, 130, 255)))
    return slides


# ── Unified holographic phone renderer ───────────────────────────────────────
class HoloPhoneRenderer:
    """Renders the entire Android holographic OS phone visualization."""

    def __init__(self) -> None:
        self.fonts = _Fonts()
        self.slides = _load_gallery_slides()
        rng = random.Random(42)
        # 3D ambient particle cloud around the central reactor orb
        self.orb_particles: list[tuple[float, float, float, float, float, float]] = [
            (
                rng.uniform(0.0, math.tau),    # azimuth
                rng.uniform(-0.85, 0.85),      # elevation
                rng.uniform(0.95, 1.48),       # radius ratio
                rng.uniform(0.22, 0.72),       # angular speed
                rng.uniform(0.8, 2.2),         # point size
                rng.uniform(0.35, 0.95),       # brightness
            )
            for _ in range(44)
        ]
        # Background drifting holographic micro-motes
        self.bg_motes: list[tuple[float, float, float, float]] = [
            (
                rng.uniform(0.0, SCREEN_W),
                rng.uniform(0.0, SCREEN_H),
                rng.uniform(4.0, 14.0),        # vertical drift px/s
                rng.uniform(0.15, 0.55),       # alpha
            )
            for _ in range(38)
        ]
        # Precomputed note labels (Android-only local vault)
        self.notes = [
            ("Deploy PAI-OS v1 APK", "09:15 · LOCAL"),
            ("Tune gyro carousel damping", "14:40 · DEV"),
            ("Verify Vapi voice webhook", "16:20 · COMMS"),
            ("Benchmark 60fps Canvas", "19:05 · ANDROID"),
        ]
        self.comms_log = [
            ("PROSENJIT", "Voice note · Ready", "2m", (58, 245, 178)),
            ("PAI RELAY", "AI call queued · Vapi", "14m", (255, 164, 90)),
            ("LAB NODE", "APK build signed", "1h", (0, 212, 255)),
        ]
        self.radar_blips = [
            (0.42, 0.62, "5G-IN", (0, 212, 255)),
            (1.95, 0.44, "BT-AUDIO", (58, 245, 178)),
            (3.75, 0.72, "WIFI-6E", (158, 130, 255)),
            (5.12, 0.52, "PC-SYNC", (255, 189, 97)),
        ]

    # ── Top-level entry ──────────────────────────────────────────────────────
    def render_canvas(self, p: QPainter, state: HoloState, dst_w: float, dst_h: float,
                      studio_bg: bool = True) -> tuple[float, float, float]:
        """Draw the studio backdrop + centered Android phone frame.
        Returns (scale, screen_origin_x, screen_origin_y) for pointer hit-testing.
        """
        p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
        p.setRenderHint(QPainter.RenderHint.TextAntialiasing, True)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, True)

        if studio_bg:
            self._draw_studio_backdrop(p, dst_w, dst_h, state)

        scale = min(dst_w / CANVAS_W, dst_h / CANVAS_H)
        fw = FRAME_W * scale
        fh = FRAME_H * scale
        fx = (dst_w - fw) * 0.5
        fy = (dst_h - fh) * 0.5
        sx = fx + BEZEL * scale
        sy = fy + BEZEL * scale

        p.save()
        p.translate(fx, fy)
        p.scale(scale, scale)
        self._draw_phone_hardware_frame(p, state)
        p.translate(BEZEL, BEZEL)
        self._render_screen(p, state)
        p.restore()
        return scale, sx, sy

    def _draw_studio_backdrop(self, p: QPainter, w: float, h: float, state: HoloState) -> None:
        bg = QLinearGradient(0, 0, w, h)
        bg.setColorAt(0.0, QColor(3, 6, 13))
        bg.setColorAt(0.5, QColor(5, 11, 22))
        bg.setColorAt(1.0, QColor(2, 4, 9))
        p.fillRect(QRectF(0, 0, w, h), bg)

        # Ambient colored halo bleeding softly behind the phone chassis
        glow_r = min(w, h) * 0.58
        rg = QRadialGradient(QPointF(w * 0.5, h * 0.48), glow_r)
        rg.setColorAt(0.0, _rgba(state.orb_color, 0.14 * state.glow_level))
        rg.setColorAt(0.45, _rgba(state.orb_color, 0.045 * state.glow_level))
        rg.setColorAt(1.0, QColor(0, 0, 0, 0))
        p.fillRect(QRectF(0, 0, w, h), rg)

        # Delicate background grid lines
        p.save()
        p.setPen(QPen(_rgba((100, 175, 220), 0.04), 1.0))
        step = max(32.0, min(w, h) / 18.0)
        x = (w * 0.5) % step
        while x < w:
            p.drawLine(QLineF(x, 0, x, h))
            x += step
        y = (h * 0.5) % step
        while y < h:
            p.drawLine(QLineF(0, y, w, y))
            y += step
        p.restore()

    def _draw_phone_hardware_frame(self, p: QPainter, state: HoloState) -> None:
        accent = state.orb_color

        # Grounded drop shadow
        p.save()
        for expand, alpha in [(22.0, 0.16), (12.0, 0.24), (5.0, 0.36)]:
            p.setBrush(QColor(0, 0, 0, int(alpha * 255)))
            p.setPen(Qt.PenStyle.NoPen)
            p.drawRoundedRect(
                QRectF(-expand * 0.4, expand * 0.45, FRAME_W + expand * 0.8, FRAME_H + expand * 0.8),
                FRAME_R + expand * 0.5,
                FRAME_R + expand * 0.5,
            )

        # Side hardware buttons (Android volume rocker + power button)
        p.setBrush(QColor(34, 46, 64))
        p.setPen(QPen(_rgba(accent, 0.28), 0.8))
        p.drawRoundedRect(QRectF(FRAME_W - 1.5, 200, 4.5, 62), 2.0, 2.0)   # power
        p.drawRoundedRect(QRectF(-3.0, 186, 4.5, 52), 2.0, 2.0)            # vol+
        p.drawRoundedRect(QRectF(-3.0, 248, 4.5, 52), 2.0, 2.0)            # vol-

        # Metallic obsidian titanium outer body
        body_grad = QLinearGradient(0, 0, FRAME_W, FRAME_H)
        body_grad.setColorAt(0.0, QColor(36, 48, 66))
        body_grad.setColorAt(0.28, QColor(14, 20, 30))
        body_grad.setColorAt(0.7, QColor(10, 14, 22))
        body_grad.setColorAt(1.0, QColor(30, 44, 62))
        p.setBrush(body_grad)
        p.setPen(QPen(_rgba(_mix_rgb(accent, (210, 236, 255), 0.5), 0.52), 1.4))
        p.drawRoundedRect(QRectF(0, 0, FRAME_W, FRAME_H), FRAME_R, FRAME_R)

        # Inner dark screen bezel lip
        p.setBrush(QColor(3, 5, 10))
        p.setPen(QPen(_rgba(accent, 0.22), 1.0))
        p.drawRoundedRect(QRectF(6, 6, FRAME_W - 12, FRAME_H - 12), FRAME_R - 5, FRAME_R - 5)

        # Subtle holographic rim highlight left & right
        rim_g = QLinearGradient(0, 120, 0, FRAME_H - 120)
        rim_g.setColorAt(0.0, QColor(0, 0, 0, 0))
        rim_g.setColorAt(0.32, _rgba(accent, 0.42 * state.glow_level))
        rim_g.setColorAt(0.68, _rgba(accent, 0.18 * state.glow_level))
        rim_g.setColorAt(1.0, QColor(0, 0, 0, 0))
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.setPen(QPen(QBrush(rim_g), 1.2))
        p.drawRoundedRect(QRectF(1.0, 1.0, FRAME_W - 2.0, FRAME_H - 2.0), FRAME_R - 1, FRAME_R - 1)
        p.restore()

    # ── Inside the Android screen (0..390, 0..844) ───────────────────────────
    def _render_screen(self, p: QPainter, state: HoloState) -> None:
        state.icon_hits.clear()
        state.control_hits.clear()
        state.close_hit = QRectF()
        state.window_rect = QRectF()

        clip = QPainterPath()
        clip.addRoundedRect(QRectF(0, 0, SCREEN_W, SCREEN_H), SCREEN_R, SCREEN_R)

        p.save()
        p.setClipPath(clip)

        self._draw_screen_backdrop(p, state)

        # Morph parameters between Home (0) and App Window Open (1)
        open_p = _ease_in_out_cubic(state.open_progress)
        menu_p = _ease_out_cubic(state.orb_menu_open)
        orb_cx = SCREEN_W * 0.5
        orb_cy = _lerp(398.0, 146.0, open_p)
        base_orb_r = _lerp(88.0, 46.0, open_p)
        # Gently swell the orb while the 4-button drag menu is active so wedges are spacious
        orb_r = _lerp(base_orb_r, _lerp(106.0, 88.0, open_p), menu_p)
        state.orb_hit = (orb_cx, orb_cy, base_orb_r + 10.0)

        car_cx = SCREEN_W * 0.5
        car_cy = _lerp(414.0, 224.0, open_p)
        car_rx = _lerp(144.0, 142.0, open_p)
        car_ry = _lerp(132.0, 24.0, open_p)
        icon_base_r = _lerp(24.0, 14.5, open_p)

        # Precompute 3D orbital carousel slots sorted back-to-front
        n = len(APPS)
        step = math.tau / n
        slots: list[tuple[float, int, float, float, float]] = []
        for i in range(n):
            ang = math.pi * 0.5 + i * step + state.carousel_angle
            depth = math.sin(ang)          # -1 back, +1 front
            x = car_cx + math.cos(ang) * car_rx
            y = car_cy + depth * car_ry
            slots.append((depth, i, x, y, ang))
        slots.sort(key=lambda item: item[0])

        # 1. Orbital track ellipse (dashed holographic guide ring)
        self._draw_carousel_track(p, car_cx, car_cy, car_rx, car_ry, state, open_p)

        # 2. Rear carousel icons (behind the orb)
        for depth, i, x, y, _ang in slots:
            if depth < 0.0:
                self._draw_carousel_icon(p, state, i, x, y, depth, icon_base_r, open_p)

        # 3. Projection beam from orb → emerging window (behind orb foreground rim)
        if state.open_progress > 0.01:
            self._draw_emergence_tether(p, state, orb_cx, orb_cy, base_orb_r, slots)

        # 4. Central orb (drawn BELOW front icons normally, ABOVE all icons when 4-button menu is open)
        if state.orb_menu_open <= 0.04:
            self._draw_reactor_orb(p, state, orb_cx, orb_cy, orb_r, open_p)

        # 5. Front carousel icons (in front of the orb)
        for depth, i, x, y, _ang in slots:
            if depth >= 0.0:
                self._draw_carousel_icon(p, state, i, x, y, depth, icon_base_r, open_p)

        # 6. Home-mode floating HUD labels (fade out cleanly as window emerges)
        home_alpha = _clamp(1.0 - open_p * 1.45)
        if home_alpha > 0.01:
            self._draw_home_overlays(p, state, home_alpha)

        # 7. Sleek semi-transparent emerging app window
        if state.open_progress > 0.01:
            self._draw_emerging_window(p, state, orb_cx, orb_cy, slots)

        # 7b. Expanded 4-button drag-to-select P.A.I. orb renders cleanly above carousel/window edge
        if state.orb_menu_open > 0.04:
            self._draw_reactor_orb(p, state, orb_cx, orb_cy, orb_r, open_p)

        # Brief micro-cue when user tries a plain quick tap on the orb
        if state.orb_hint_timer > 0.01 and state.orb_menu_open < 0.2:
            self._draw_orb_hold_hint(p, state, orb_cx, orb_cy + base_orb_r + 22.0)

        # 8. Android status bar, punch-hole camera, bottom gesture pill & scanlines
        self._draw_status_bar(p, state)
        self._draw_gesture_nav(p, state, open_p)
        self._draw_subtle_screen_polish(p, state)

        p.restore()

    def _draw_screen_backdrop(self, p: QPainter, state: HoloState) -> None:
        accent = state.orb_color
        # Deep obsidian canvas with subtle atmospheric wash
        g = QLinearGradient(0, 0, 0, SCREEN_H)
        g.setColorAt(0.0, QColor(2, 6, 14))
        g.setColorAt(0.45, QColor(4, 12, 24))
        g.setColorAt(1.0, QColor(2, 4, 10))
        p.fillRect(QRectF(0, 0, SCREEN_W, SCREEN_H), g)

        # Subtle radial polar coordinate rings centered behind orb area
        open_p = _ease_in_out_cubic(state.open_progress)
        cx, cy = SCREEN_W * 0.5, _lerp(398.0, 146.0, open_p)
        glow = QRadialGradient(QPointF(cx, cy), _lerp(240.0, 190.0, open_p))
        glow.setColorAt(0.0, _rgba(accent, 0.24 * state.glow_level))
        glow.setColorAt(0.35, _rgba(accent, 0.09 * state.glow_level))
        glow.setColorAt(1.0, QColor(0, 0, 0, 0))
        p.fillRect(QRectF(0, 0, SCREEN_W, SCREEN_H), glow)

        # Faint architectural polar hairlines
        p.save()
        p.setPen(QPen(_rgba(accent, 0.07), 0.7))
        for rr in (122.0, 178.0, 242.0):
            p.drawEllipse(QPointF(cx, cy), rr, rr)
        p.setPen(QPen(_rgba(accent, 0.045), 0.6))
        p.drawLine(QLineF(cx, 54, cx, SCREEN_H - 54))
        p.drawLine(QLineF(18, cy, SCREEN_W - 18, cy))

        # Drifting ambient holographic motes
        p.setPen(Qt.PenStyle.NoPen)
        for mx, my, speed, alpha in self.bg_motes:
            yy = (my - state.t * speed) % SCREEN_H
            twinkle = 0.55 + 0.45 * math.sin(state.t * 1.8 + mx)
            p.setBrush(_rgba(_mix_rgb(accent, (220, 245, 255), 0.5), alpha * twinkle * 0.55))
            p.drawEllipse(QPointF(mx, yy), 1.05, 1.05)

        # Subtle HUD corner framing ticks
        p.setPen(QPen(_rgba(accent, 0.26), 1.0))
        bx, by, bl = 18.0, 62.0, 14.0
        for (px, py, sx, sy) in [
            (bx, by, 1, 1),
            (SCREEN_W - bx, by, -1, 1),
            (bx, SCREEN_H - 52.0, 1, -1),
            (SCREEN_W - bx, SCREEN_H - 52.0, -1, -1),
        ]:
            p.drawLine(QLineF(px, py, px + bl * sx, py))
            p.drawLine(QLineF(px, py, px, py + bl * sy))
        p.restore()

    # ── Circular rotating carousel ───────────────────────────────────────────
    def _draw_carousel_track(self, p: QPainter, cx: float, cy: float, rx: float, ry: float,
                             state: HoloState, open_p: float) -> None:
        accent = state.orb_color
        p.save()
        # Outer thin orbital guide ellipse
        pen = QPen(_rgba(accent, _lerp(0.26, 0.32, open_p)), 0.9, Qt.PenStyle.CustomDashLine)
        pen.setDashPattern([4.0, 6.0])
        pen.setDashOffset(-state.t * 10.0)
        p.setPen(pen)
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.drawEllipse(QPointF(cx, cy), rx, ry)

        # Subtle inner shadow track
        p.setPen(QPen(_rgba(accent, 0.08), 0.7))
        p.drawEllipse(QPointF(cx, cy), rx * 0.94, ry * 0.94)

        # Front focal bracket tick marking active front slot
        fy = cy + ry
        by_tick = fy + _lerp(52.0, 20.0, open_p)
        p.setPen(QPen(_rgba(_mix_rgb(accent, (255, 255, 255), 0.45), _lerp(0.75, 0.65, open_p)), 1.3))
        p.drawLine(QLineF(cx - 28, by_tick, cx - 10, by_tick))
        p.drawLine(QLineF(cx + 10, by_tick, cx + 28, by_tick))
        p.restore()

    def _draw_carousel_icon(self, p: QPainter, state: HoloState, idx: int,
                            x: float, y: float, depth: float, base_r: float, open_p: float) -> None:
        app = APPS[idx]
        d_norm = (depth + 1.0) * 0.5         # 0 far back → 1 front center
        is_selected = state.open_target > 0.5 and idx == state.selected_idx
        is_focused = (idx == state.focus_idx and open_p < 0.5) or is_selected
        is_hovered = idx == state.hover_idx

        scale = _lerp(0.72, 1.14, d_norm)
        if is_focused:
            scale *= 1.08
        elif is_hovered:
            scale *= 1.06
        r = base_r * scale

        alpha = _lerp(0.42, 0.98, d_norm)
        if open_p > 0.5 and not is_selected:
            alpha *= 0.68
        if is_selected or is_hovered:
            alpha = 1.0

        # Record exact hit circle for pointer selection
        state.icon_hits.append((idx, x, y, max(r + 8.0, 22.0)))

        acc = app.accent
        p.save()
        p.translate(x, y)

        # Additive aura behind focused / front icons
        if is_focused or is_hovered or d_norm > 0.72:
            p.setCompositionMode(QPainter.CompositionMode.CompositionMode_Plus)
            aura_a = (0.40 if is_focused else 0.18 if is_hovered else 0.12) * state.glow_level
            rg = QRadialGradient(QPointF(0, 0), r * 2.0)
            rg.setColorAt(0.0, _rgba(acc, aura_a))
            rg.setColorAt(0.55, _rgba(acc, aura_a * 0.25))
            rg.setColorAt(1.0, QColor(0, 0, 0, 0))
            p.fillRect(QRectF(-r * 2.0, -r * 2.0, r * 4.0, r * 4.0), rg)
            p.setCompositionMode(QPainter.CompositionMode.CompositionMode_SourceOver)

        # Hexagonal / chamfered circular glass medallion
        bg = QRadialGradient(QPointF(-r * 0.25, -r * 0.3), r * 1.4)
        bg.setColorAt(0.0, _rgba(_mix_rgb(acc, (22, 42, 68), 0.74), 0.92 * alpha))
        bg.setColorAt(1.0, _rgba((5, 11, 22), 0.88 * alpha))
        p.setBrush(bg)
        border_col = _mix_rgb(acc, (255, 255, 255), 0.38 if is_focused else 0.1)
        p.setPen(QPen(_rgba(border_col, alpha * (0.95 if is_focused else 0.62)), 1.5 if is_focused else 1.0))
        p.drawEllipse(QPointF(0, 0), r, r)

        # Rotating precision reticle arc around the active/focused icon
        if is_focused:
            p.save()
            p.rotate(state.t * 48.0)
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(_rgba(acc, 0.9), 1.3))
            rr = r + 4.5
            rect = QRectF(-rr, -rr, rr * 2.0, rr * 2.0)
            for start in (0, 120, 240):
                p.drawArc(rect, start * 16, 62 * 16)
            p.restore()
        elif is_hovered:
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(_rgba(acc, 0.55), 0.9))
            p.drawEllipse(QPointF(0, 0), r + 3.5, r + 3.5)

        # Crisp vector glyph inside medallion
        glyph_col = _rgba(_mix_rgb(acc, (240, 252, 255), 0.48 if is_focused else 0.28), alpha)
        self._draw_app_glyph(p, app.id, r * 0.48, glyph_col)

        # Compact micro-label right beneath icons on Home screen
        if open_p < 0.45 and d_norm > 0.32:
            la = _clamp((d_norm - 0.32) / 0.55) * (1.0 - open_p * 2.2) * (1.0 if is_focused else 0.78)
            f = self.fonts.make(self.fonts.mono, 8.6 if is_focused else 7.6,
                                QFont.Weight.DemiBold if is_focused else QFont.Weight.Normal, 0.9)
            _draw_tracked_text(p, 0.0, r + 13.0, app.label, f,
                               _rgba(_mix_rgb(acc, (238, 250, 255), 0.55 if is_focused else 0.3), la),
                               "center")
        p.restore()

    def _draw_app_glyph(self, p: QPainter, app_id: str, s: float, col: QColor) -> None:
        p.save()
        p.setPen(QPen(col, max(1.15, s * 0.14), Qt.PenStyle.SolidLine,
                      Qt.PenCapStyle.RoundCap, Qt.PenJoinStyle.RoundJoin))
        p.setBrush(Qt.BrushStyle.NoBrush)

        if app_id == "pulse":
            path = QPainterPath(QPointF(-s * 1.05, s * 0.05))
            path.lineTo(-s * 0.48, s * 0.05)
            path.lineTo(-s * 0.22, -s * 0.78)
            path.lineTo(s * 0.18, s * 0.72)
            path.lineTo(s * 0.45, -s * 0.22)
            path.lineTo(s * 0.65, s * 0.05)
            path.lineTo(s * 1.05, s * 0.05)
            p.drawPath(path)
        elif app_id == "optics":
            p.drawRoundedRect(QRectF(-s * 0.95, -s * 0.72, s * 1.9, s * 1.44), s * 0.24, s * 0.24)
            p.drawEllipse(QPointF(-s * 0.35, -s * 0.22), s * 0.2, s * 0.2)
            mtn = QPainterPath(QPointF(-s * 0.82, s * 0.52))
            mtn.lineTo(-s * 0.22, s * 0.0)
            mtn.lineTo(s * 0.14, s * 0.34)
            mtn.lineTo(s * 0.45, -s * 0.08)
            mtn.lineTo(s * 0.82, s * 0.52)
            p.drawPath(mtn)
        elif app_id == "comms":
            p.drawEllipse(QPointF(0, 0), s * 0.38, s * 0.38)
            for rr in (0.72, 1.02):
                rect = QRectF(-s * rr, -s * rr, s * rr * 2.0, s * rr * 2.0)
                p.drawArc(rect, -42 * 16, 84 * 16)
                p.drawArc(rect, 138 * 16, 84 * 16)
        elif app_id == "radar":
            p.drawEllipse(QPointF(0, 0), s * 0.95, s * 0.95)
            p.drawEllipse(QPointF(0, 0), s * 0.48, s * 0.48)
            p.drawLine(QLineF(0, 0, s * 0.68, -s * 0.68))
            p.setBrush(col)
            p.setPen(Qt.PenStyle.NoPen)
            p.drawEllipse(QPointF(s * 0.38, -s * 0.22), s * 0.14, s * 0.14)
        elif app_id == "vault":
            p.drawRoundedRect(QRectF(-s * 0.72, -s * 0.9, s * 1.44, s * 1.8), s * 0.2, s * 0.2)
            p.drawLine(QLineF(-s * 0.42, -s * 0.36, s * 0.42, -s * 0.36))
            p.drawLine(QLineF(-s * 0.42, 0.0, s * 0.42, 0.0))
            p.drawLine(QLineF(-s * 0.42, s * 0.36, s * 0.16, s * 0.36))
        elif app_id == "voice":
            heights = (0.35, 0.72, 1.0, 0.65, 0.4)
            for k, h in enumerate(heights):
                xx = (k - 2) * s * 0.42
                p.drawLine(QLineF(xx, -s * h * 0.85, xx, s * h * 0.85))
        elif app_id == "os":
            hex_path = QPainterPath()
            for k in range(6):
                a = math.radians(k * 60 - 90)
                pt = QPointF(math.cos(a) * s * 0.95, math.sin(a) * s * 0.95)
                if k == 0:
                    hex_path.moveTo(pt)
                else:
                    hex_path.lineTo(pt)
            hex_path.closeSubpath()
            p.drawPath(hex_path)
            p.drawEllipse(QPointF(0, 0), s * 0.34, s * 0.34)
        elif app_id == "home":
            roof = QPainterPath(QPointF(-s * 0.92, s * 0.02))
            roof.lineTo(0.0, -s * 0.86)
            roof.lineTo(s * 0.92, s * 0.02)
            p.drawPath(roof)
            p.drawLine(QLineF(-s * 0.64, -s * 0.04, -s * 0.64, s * 0.82))
            p.drawLine(QLineF(s * 0.64, -s * 0.04, s * 0.64, s * 0.82))
            p.drawLine(QLineF(-s * 0.64, s * 0.82, s * 0.64, s * 0.82))
        elif app_id == "orbit":
            p.drawEllipse(QPointF(0, 0), s * 0.88, s * 0.44)
            p.setBrush(col)
            p.setPen(Qt.PenStyle.NoPen)
            p.drawEllipse(QPointF(0, 0), s * 0.22, s * 0.22)
            p.drawEllipse(QPointF(s * 0.72, -s * 0.22), s * 0.16, s * 0.16)
        p.restore()

    # ── Central dynamic 3D gyroscopic P.A.I. reactor orb ─────────────────────
    def _draw_reactor_orb(self, p: QPainter, state: HoloState, cx: float, cy: float,
                          r: float, open_p: float) -> None:
        t = state.t
        acc = state.orb_color
        hot = _mix_rgb(acc, (255, 255, 255), 0.5)
        core = _mix_rgb(acc, (255, 255, 255), 0.88)
        ice = _mix_rgb((214, 236, 248), acc, 0.18)

        # Breathing + tap energy pulse
        breath = 1.0 + 0.024 * math.sin(t * 2.4) + 0.075 * state.orb_pulse
        R = r * breath

        # Periodic subtle 3D gyroscopic tilt (straightens front-facing when 4-button menu opens)
        phase = (t % 16.0) / 16.0
        menu_p = _ease_out_cubic(state.orb_menu_open)
        tilt = math.pow(max(0.0, math.sin((phase - 0.16) * math.tau)), 2.2) * (0.55 if open_p > 0.5 else 0.95) * (1.0 - menu_p)

        p.save()
        p.translate(cx, cy)

        # Subtle dark inner core disc so P.A.I. typography stays razor-sharp against glow
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_SourceOver)
        core_void = QRadialGradient(QPointF(0, 0), R * 0.44)
        core_void.setColorAt(0.0, QColor(2, 6, 14, 215))
        core_void.setColorAt(0.72, QColor(2, 6, 14, 150))
        core_void.setColorAt(1.0, QColor(2, 6, 14, 0))
        p.fillRect(QRectF(-R * 0.46, -R * 0.46, R * 0.92, R * 0.92), core_void)

        # Soft additive bloom sheath (controlled so core never clips to solid white)
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_Plus)
        bloom = QRadialGradient(QPointF(0, 0), R * 1.55)
        bloom_peak = min(0.28, (0.16 + 0.10 * state.orb_pulse) * state.glow_level)
        bloom.setColorAt(0.0, _rgba(acc, bloom_peak * 0.45))
        bloom.setColorAt(0.32, _rgba(acc, bloom_peak))
        bloom.setColorAt(0.60, _rgba(acc, bloom_peak * 0.35))
        bloom.setColorAt(1.0, QColor(0, 0, 0, 0))
        p.fillRect(QRectF(-R * 1.6, -R * 1.6, R * 3.2, R * 3.2), bloom)

        # Back hemisphere of orbiting 3D particle cloud
        self._draw_orb_particles(p, state, R, front=False)

        # Main tilted gyroscopic assembly (always unfilled rings — particle cloud sets a brush!)
        p.save()
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.rotate(-18.0 * tilt)
        sx = R * (1.0 - 0.26 * tilt)
        sy = R
        p.scale(sx, sy)

        # Rear separated parallax dial
        p.save()
        p.translate(0.24 * tilt, -0.09 * tilt)
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.setPen(QPen(_rgba((86, 134, 158), 0.55), 0.010))
        p.drawEllipse(QPointF(0, 0), 1.09, 1.09)
        for i in range(90):
            a = math.radians(i * 4.0)
            ca, sa = math.cos(a), math.sin(a)
            p.setPen(QPen(_rgba(acc if i % 9 == 0 else (150, 198, 218),
                                0.72 if i % 9 == 0 else 0.28), 0.012 if i % 9 == 0 else 0.006))
            p.drawLine(QLineF(ca * 0.94, sa * 0.94, ca * (1.01 if i % 9 == 0 else 0.975),
                              sa * (1.01 if i % 9 == 0 else 0.975)))
        p.setPen(QPen(_rgba(acc, 0.85), 0.024))
        p.drawArc(QRectF(-1.03, -1.03, 2.06, 2.06), int((t * 36.0) * 16), 44 * 16)
        p.drawArc(QRectF(-1.03, -1.03, 2.06, 2.06), int((t * 36.0 + 180.0) * 16), 24 * 16)
        p.restore()

        # Subtle diagonal axis laser when tilted
        if tilt > 0.12:
            p.setPen(QPen(_rgba(acc, 0.35 * tilt), 0.014))
            p.drawLine(QLineF(-1.28, 0.34, 1.28, -0.34))

        # Calibrated outer dial ring + counter-rotating ticks
        p.setPen(QPen(_rgba(ice, 0.45), 0.010))
        p.drawEllipse(QPointF(0, 0), 0.88, 0.88)
        p.drawEllipse(QPointF(0, 0), 0.82, 0.82)
        p.save()
        p.rotate(t * 14.0)
        for i in range(72):
            a = math.radians(i * 5.0)
            ca, sa = math.cos(a), math.sin(a)
            major = (i % 6 == 0)
            p.setPen(QPen(_rgba(acc if major else ice, 0.85 if major else 0.32),
                          0.016 if major else 0.007))
            p.drawLine(QLineF(ca * 0.835, sa * 0.835, ca * (0.875 if major else 0.86),
                              sa * (0.875 if major else 0.86)))
        p.restore()

        # Asymmetric sharp ice-white technical arcs & 4 diagonal '//' brackets
        p.save()
        p.rotate(-t * 9.0)
        p.setPen(QPen(_rgba(ice, 0.88), 0.022))
        arc_r = QRectF(-0.74, -0.74, 1.48, 1.48)
        for st_deg, sw_deg in ((10, 62), (118, 42), (196, 68), (294, 40)):
            p.drawArc(arc_r, st_deg * 16, sw_deg * 16)
        p.setPen(QPen(_rgba(core, 0.78), 0.024))
        for k in range(4):
            p.save()
            p.rotate(45.0 + k * 90.0)
            p.drawLine(QLineF(0.77, -0.055, 0.87, -0.055))
            p.drawLine(QLineF(0.77, 0.025, 0.87, 0.025))
            p.restore()
        p.restore()

        # Inner glowing dual energy rings (layered optical bloom)
        p.save()
        p.rotate(-t * 28.0)
        for w, al, c_rgb in [(0.068, 0.16, acc), (0.032, 0.36, hot), (0.015, 0.92, core)]:
            p.setPen(QPen(_rgba(c_rgb, al * min(1.15, state.glow_level)), w))
            p.drawEllipse(QPointF(0, 0), 0.54, 0.54)
            p.drawEllipse(QPointF(0, 0), 0.46, 0.46)

        # Reactive harmonic energy wave arcs around the core ring
        wave_amp = 0.03 + 0.025 * (1.5 if state.voice_boost else 1.0)
        wp = QPainterPath()
        segs = 84
        for i in range(segs + 1):
            ang = i * math.tau / segs
            mod = math.sin(ang * 6.0 + t * 5.2) * 0.5 + math.cos(ang * 3.0 - t * 3.4) * 0.5
            rr = 0.625 + mod * wave_amp
            pt = QPointF(math.cos(ang) * rr, math.sin(ang) * rr)
            if i == 0:
                wp.moveTo(pt)
            else:
                wp.lineTo(pt)
        p.setPen(QPen(_rgba(acc, 0.62), 0.011))
        p.drawPath(wp)

        # Inner radial micro-comb
        for i in range(48):
            a = math.radians(i * 7.5)
            ca, sa = math.cos(a), math.sin(a)
            p.setPen(QPen(_rgba(hot if i % 4 == 0 else ice, 0.72 if i % 4 == 0 else 0.30),
                          0.010 if i % 4 == 0 else 0.006))
            p.drawLine(QLineF(ca * 0.56, sa * 0.56, ca * (0.615 if i % 4 == 0 else 0.585),
                              sa * (0.615 if i % 4 == 0 else 0.585)))

        # Crisp orbiting outer core arcs
        p.setPen(QPen(_rgba(acc, 0.85), 0.016))
        cr = QRectF(-0.68, -0.68, 1.36, 1.36)
        for st_deg, sw_deg in ((0, 95), (140, 82), (262, 58)):
            p.drawArc(cr, st_deg * 16, sw_deg * 16)
        p.restore()

        # Hairline center reticle crosshair
        p.setPen(QPen(_rgba(ice, 0.52), 0.008))
        p.drawEllipse(QPointF(0, 0), 0.35, 0.35)
        for a, b in [(-0.42, -0.30), (0.30, 0.42)]:
            p.drawLine(QLineF(a, 0.0, b, 0.0))
            p.drawLine(QLineF(0.0, a, 0.0, b))

        p.restore()

        # Switch back to crisp source-over for 4-button radial menu & center label
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_SourceOver)

        # Fade normal P.A.I. label out smoothly as the 4 internal buttons emerge
        idle_txt_a = _clamp(1.0 - menu_p * 2.2)
        if idle_txt_a > 0.02:
            f_brand = self.fonts.make(self.fonts.disp, max(11.0, R * 0.23), QFont.Weight.Bold, R * 0.025)
            _draw_tracked_text(p, 0.0, R * 0.07, "P.A.I.", f_brand, _rgba((240, 252, 255), 0.96 * idle_txt_a), "center")
            if R > 52.0:
                app = state.current_app
                sub = app.orb_state if (app and state.open_target > 0.5) else "CORE 01"
                f_sub = self.fonts.make(self.fonts.mono, max(7.0, R * 0.088), QFont.Weight.Medium, 1.2)
                _draw_tracked_text(p, 0.0, R * 0.25, sub, f_sub, _rgba(hot, 0.90 * idle_txt_a), "center")

        if menu_p > 0.02:
            self._draw_orb_radial_menu(p, state, R, menu_p, open_p)

        # Front hemisphere orbiting particles
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_Plus)
        self._draw_orb_particles(p, state, R, front=True)
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_SourceOver)
        p.restore()

    def _draw_orb_radial_menu(self, p: QPainter, state: HoloState, R: float,
                              menu_p: float, open_p: float) -> None:
        """Draws 4 sleek drag-to-select quadrant buttons INSIDE the P.A.I. orb."""
        alpha = _clamp(menu_p)
        acc = state.orb_color
        win_open = open_p > 0.5 or state.open_target > 0.5

        p.save()
        # Translucent dark obsidian chamber inside the orb so the 4 buttons pop cleanly
        chamber_r = R * 0.93 * _lerp(0.55, 1.0, menu_p)
        bg = QRadialGradient(QPointF(0, 0), chamber_r)
        bg.setColorAt(0.0, QColor(3, 9, 18, int(232 * alpha)))
        bg.setColorAt(0.84, QColor(5, 14, 28, int(218 * alpha)))
        bg.setColorAt(1.0, QColor(5, 14, 28, int(175 * alpha)))
        p.setBrush(bg)
        p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), 0.25), 0.65 * alpha), 1.2))
        p.drawEllipse(QPointF(0, 0), chamber_r, chamber_r)

        r_in = R * 0.34 * _lerp(0.45, 1.0, menu_p)
        r_out_base = R * 0.89 * _lerp(0.45, 1.0, menu_p)
        span_deg = 78.0 * _lerp(0.6, 1.0, menu_p)
        half_deg = span_deg * 0.5

        # Draw each of the 4 arc-sector buttons (UP, RIGHT, DOWN, LEFT)
        for i, act in enumerate(ORB_ACTIONS):
            is_hov = (i == state.orb_menu_hover)
            r_out = r_out_base + (R * 0.045 if is_hov else 0.0)
            a_screen = act.angle_deg
            qt_start = -a_screen - half_deg

            sector = QPainterPath()
            outer_rect = QRectF(-r_out, -r_out, r_out * 2.0, r_out * 2.0)
            inner_rect = QRectF(-r_in, -r_in, r_in * 2.0, r_in * 2.0)
            sector.arcMoveTo(outer_rect, qt_start)
            sector.arcTo(outer_rect, qt_start, span_deg)
            sector.arcTo(inner_rect, qt_start + span_deg, -span_deg)
            sector.closeSubpath()

            sec_acc = act.accent
            if is_hov:
                p.setBrush(_rgba(sec_acc, 0.42 * alpha))
                p.setPen(QPen(_rgba(_mix_rgb(sec_acc, (255, 255, 255), 0.55), 0.98 * alpha), 1.9))
            else:
                p.setBrush(_rgba(_mix_rgb(sec_acc, (14, 28, 46), 0.72), 0.56 * alpha))
                p.setPen(QPen(_rgba(sec_acc, 0.44 * alpha), 0.95))
            p.drawPath(sector)

            # Outer bright accent arc cap when hovered
            if is_hov:
                p.save()
                p.setBrush(Qt.BrushStyle.NoBrush)
                p.setPen(QPen(_rgba(_mix_rgb(sec_acc, (255, 255, 255), 0.65), 0.95 * alpha), 2.8,
                              Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
                glow_r = r_out + 4.0
                p.drawArc(QRectF(-glow_r, -glow_r, glow_r * 2.0, glow_r * 2.0),
                          int((qt_start + 5.0) * 16), int((span_deg - 10.0) * 16))
                p.restore()

            # Icon glyph + micro-label centered cleanly inside the radial sector
            mid_r = (r_in + r_out) * 0.52
            rad = math.radians(a_screen)
            cx = math.cos(rad) * mid_r
            cy = math.sin(rad) * mid_r
            glyph_id = act.glyph_id if (act.id != "home" or win_open) else "orbit"
            lbl = act.label_open if win_open else act.label_home

            g_col = _rgba(_mix_rgb(sec_acc, (250, 253, 255), 0.78 if is_hov else 0.36), alpha)
            p.save()
            p.translate(cx, cy - R * 0.048)
            self._draw_app_glyph(p, glyph_id, max(6.2, R * 0.088), g_col)
            p.restore()

            f_btn = self.fonts.make(self.fonts.mono, max(6.8, R * 0.076),
                                    QFont.Weight.Bold if is_hov else QFont.Weight.Medium, 0.9)
            _draw_tracked_text(p, cx, cy + R * 0.115, lbl, f_btn,
                               _rgba((246, 252, 255) if is_hov else _mix_rgb(sec_acc, (232, 246, 255), 0.55), alpha),
                               "center")

        # Drag direction laser bead riding cleanly along outer rim (never covers button glyph/text)
        if state.orb_show_drag_bead and menu_p > 0.3:
            ox, oy, _ = state.orb_hit
            dx = state.orb_drag_pt.x() - ox
            dy = state.orb_drag_pt.y() - oy
            dist = math.hypot(dx, dy)
            if dist > 2.0:
                ux, uy = dx / dist, dy / dist
                bead_r = min(dist, r_out_base * 0.99) if state.orb_menu_hover < 0 else (r_out_base + R * 0.045)
                bx, by = ux * bead_r, uy * bead_r
                bead_col = ORB_ACTIONS[state.orb_menu_hover].accent if state.orb_menu_hover >= 0 else acc
                p.setPen(QPen(_rgba(bead_col, 0.42 * alpha), 1.2, Qt.PenStyle.DotLine))
                start_r = min(bead_r, r_in * 0.94)
                p.drawLine(QLineF(ux * start_r, uy * start_r, bx, by))
                p.setBrush(_rgba(bead_col, 0.30 * alpha))
                p.setPen(QPen(_rgba(_mix_rgb(bead_col, (255, 255, 255), 0.65), 0.98 * alpha), 1.5))
                p.drawEllipse(QPointF(bx, by), 5.6, 5.6)
                p.setBrush(QColor(248, 253, 255, int(248 * alpha)))
                p.setPen(Qt.PenStyle.NoPen)
                p.drawEllipse(QPointF(bx, by), 2.3, 2.3)

        # Center neutral cancel hub showing hovered command or DRAG cue
        hub_r = r_in * 0.88
        hov_col = ORB_ACTIONS[state.orb_menu_hover].accent if state.orb_menu_hover >= 0 else acc
        p.setBrush(QColor(4, 12, 24, int(240 * alpha)))
        p.setPen(QPen(_rgba(hov_col, 0.82 * alpha), 1.3))
        p.drawEllipse(QPointF(0, 0), hub_r, hub_r)
        if state.orb_menu_hover >= 0:
            act = ORB_ACTIONS[state.orb_menu_hover]
            main_txt = act.label_open if win_open else act.label_home
            sub_txt = "RELEASE"
        else:
            main_txt = "DRAG"
            sub_txt = "4-WAY"
        f_hub = self.fonts.make(self.fonts.disp, max(8.5, R * 0.112), QFont.Weight.Bold, 1.3)
        _draw_tracked_text(p, 0.0, R * 0.02, main_txt, f_hub, _rgba((244, 252, 255), alpha), "center")
        f_hs = self.fonts.make(self.fonts.mono, max(6.0, R * 0.062), QFont.Weight.Medium, 0.8)
        _draw_tracked_text(p, 0.0, R * 0.135, sub_txt, f_hs, _rgba(hov_col, 0.90 * alpha), "center")
        p.restore()

    def _draw_orb_hold_hint(self, p: QPainter, state: HoloState, cx: float, cy: float) -> None:
        a = _clamp(state.orb_hint_timer / 0.55)
        acc = state.orb_color
        pill = QRectF(cx - 106.0, cy - 13.0, 212.0, 26.0)
        p.save()
        p.setBrush(_rgba((6, 16, 30), 0.90 * a))
        p.setPen(QPen(_rgba(acc, 0.72 * a), 1.0))
        p.drawRoundedRect(pill, 13.0, 13.0)
        _draw_tracked_text(p, cx, cy + 3.5, "HOLD & DRAG ORB  ·  4 BUTTONS",
                           self.fonts.make(self.fonts.mono, 8.2, QFont.Weight.DemiBold, 1.1),
                           _rgba((235, 249, 255), 0.95 * a), "center")
        p.restore()

    def _draw_orb_particles(self, p: QPainter, state: HoloState, R: float, front: bool) -> None:
        acc = state.orb_color
        hot = _mix_rgb(acc, (255, 255, 255), 0.55)
        p.setPen(Qt.PenStyle.NoPen)
        for az, el, rr, spd, sz, br in self.orb_particles:
            ang = az + state.t * spd
            z = math.sin(ang) * math.cos(el)
            if (z >= 0.0) != front:
                continue
            x = math.cos(ang) * math.cos(el) * rr * R
            y = math.sin(el) * rr * R * 0.72 + math.sin(ang * 2.0 + state.t) * R * 0.04
            persp = 0.7 + 0.3 * ((z + 1.0) * 0.5)
            p.setBrush(_rgba(hot if br > 0.72 else acc, br * persp * 0.65 * state.glow_level))
            pr = sz * persp * (R / 86.0)
            p.drawEllipse(QPointF(x, y), pr, pr)

    # ── Home state minimalist HUD labels ─────────────────────────────────────
    def _draw_home_overlays(self, p: QPainter, state: HoloState, alpha: float) -> None:
        acc = state.orb_color
        hot = _mix_rgb(acc, (255, 255, 255), 0.45)

        # Top holographic OS brand badge
        f_title = self.fonts.make(self.fonts.disp, 17.0, QFont.Weight.DemiBold, 3.8)
        _draw_tracked_text(p, SCREEN_W * 0.5, 96.0, "P.A.I. OS", f_title, _rgba((235, 248, 255), 0.94 * alpha), "center")
        f_sub = self.fonts.make(self.fonts.mono, 9.2, QFont.Weight.Normal, 2.2)
        _draw_tracked_text(p, SCREEN_W * 0.5, 114.0, "ANDROID EDITION  ·  v1.0", f_sub, _rgba(hot, 0.78 * alpha), "center")

        # Subtle status dot pill above the orb
        p.save()
        pill = QRectF(SCREEN_W * 0.5 - 66, 134, 132, 22)
        p.setBrush(_rgba((8, 20, 36), 0.62 * alpha))
        p.setPen(QPen(_rgba(acc, 0.42 * alpha), 0.8))
        p.drawRoundedRect(pill, 11, 11)
        pulse_a = (0.65 + 0.35 * math.sin(state.t * 4.0)) * alpha
        p.setBrush(_rgba(acc, pulse_a))
        p.setPen(Qt.PenStyle.NoPen)
        p.drawEllipse(QPointF(pill.left() + 14, pill.center().y()), 3.0, 3.0)
        f_pill = self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Medium, 1.4)
        _draw_tracked_text(p, pill.center().x() + 6, pill.center().y() + 3.0,
                           "ORBIT  ACTIVE" if state.auto_orbit else "ORBIT  PAUSED",
                           f_pill, _rgba((225, 244, 255), 0.88 * alpha), "center")
        p.restore()

        # Focused app readout card beneath the rotating carousel
        focused = APPS[state.focus_idx]
        f_acc = focused.accent
        card = QRectF(32, 622, SCREEN_W - 64, 88)
        p.save()
        p.setBrush(_rgba((7, 16, 30), 0.68 * alpha))
        p.setPen(QPen(_rgba(f_acc, 0.48 * alpha), 1.0))
        p.drawRoundedRect(card, 18, 18)

        # Tiny glowing corner accents
        p.setPen(QPen(_rgba(f_acc, 0.92 * alpha), 1.5))
        p.drawLine(QLineF(card.left() + 18, card.top(), card.left() + 48, card.top()))
        p.drawLine(QLineF(card.right() - 48, card.bottom(), card.right() - 18, card.bottom()))

        f_code = self.fonts.make(self.fonts.mono, 8.8, QFont.Weight.Medium, 2.0)
        _draw_tracked_text(p, SCREEN_W * 0.5, card.top() + 24,
                           f"SLOT {focused.code}  //  {focused.tag}", f_code, _rgba(f_acc, 0.92 * alpha), "center")
        f_name = self.fonts.make(self.fonts.disp, 19.0, QFont.Weight.Bold, 3.2)
        _draw_tracked_text(p, SCREEN_W * 0.5, card.top() + 49,
                           focused.label, f_name, _rgba((242, 251, 255), 0.96 * alpha), "center")
        f_desc = self.fonts.make(self.fonts.sans, 11.0, QFont.Weight.Normal, 0.4)
        _draw_tracked_text(p, SCREEN_W * 0.5, card.top() + 69,
                           f"{focused.subtitle}  ·  Tap icon to launch",
                           f_desc, _rgba((166, 196, 222), 0.82 * alpha), "center")
        p.restore()

        # Minimal gesture hints
        f_hint = self.fonts.make(self.fonts.mono, 8.1, QFont.Weight.Normal, 1.1)
        _draw_tracked_text(p, SCREEN_W * 0.5, 744.0,
                           "HOLD & DRAG ORB  ·  SWIPE CAROUSEL",
                           f_hint, _rgba((142, 180, 210), 0.64 * alpha), "center")

        # Subtle mini page-indicator dots
        dot_y = 768.0
        for i, a in enumerate(APPS):
            dx = SCREEN_W * 0.5 + (i - (len(APPS) - 1) * 0.5) * 14.0
            active = i == state.focus_idx
            p.setPen(Qt.PenStyle.NoPen)
            p.setBrush(_rgba(a.accent if active else (140, 178, 206), (0.95 if active else 0.30) * alpha))
            if active:
                p.drawRoundedRect(QRectF(dx - 8.0, dot_y - 2.2, 16.0, 4.4), 2.2, 2.2)
            else:
                p.drawEllipse(QPointF(dx, dot_y), 2.2, 2.2)

    # ── Holographic tether beam connecting orb/icon to emerging window ───────
    def _draw_emergence_tether(self, p: QPainter, state: HoloState,
                               orb_cx: float, orb_cy: float, orb_r: float,
                               slots: list[tuple[float, int, float, float, float]]) -> None:
        app = APPS[state.last_app_idx]
        acc = app.accent
        t_p = _ease_out_cubic(state.open_progress)
        top_y = _lerp(orb_cy + orb_r + 18.0, 294.0, t_p)

        # Find current coordinates of selected icon
        ix, iy = orb_cx, 248.0
        for _, i, x, y, _ in slots:
            if i == state.last_app_idx:
                ix, iy = x, y
                break

        p.save()
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_Plus)
        # Soft translucent cone of light projecting down into the glass window
        cone = QPainterPath()
        cone.moveTo(orb_cx - 26, orb_cy + orb_r * 0.65)
        cone.lineTo(orb_cx + 26, orb_cy + orb_r * 0.65)
        cone.lineTo(SCREEN_W - 32, top_y + 20)
        cone.lineTo(32, top_y + 20)
        cone.closeSubpath()
        cg = QLinearGradient(0, orb_cy + orb_r * 0.6, 0, top_y + 20)
        cg.setColorAt(0.0, _rgba(acc, 0.22 * t_p * state.glow_level))
        cg.setColorAt(1.0, _rgba(acc, 0.015 * t_p))
        p.fillPath(cone, cg)

        # Precision vector tether rays from active icon to panel header corners
        p.setPen(QPen(_rgba(acc, 0.42 * t_p), 0.9, Qt.PenStyle.DotLine))
        p.drawLine(QLineF(ix, iy + 14.0, 44.0, top_y))
        p.drawLine(QLineF(ix, iy + 14.0, SCREEN_W - 44.0, top_y))
        p.restore()

    # ── Sleek semi-transparent glassmorphic app window ───────────────────────
    def _draw_emerging_window(self, p: QPainter, state: HoloState,
                              orb_cx: float, orb_cy: float,
                              slots: list[tuple[float, int, float, float, float]]) -> None:
        app = APPS[state.last_app_idx]
        acc = app.accent
        raw_p = state.open_progress
        alpha = _ease_out_cubic(min(1.0, raw_p * 1.25))
        scale_p = _ease_out_back(raw_p, 0.95)
        scale = _lerp(0.28, 1.0, scale_p)

        target = QRectF(20.0, 294.0, SCREEN_W - 40.0, 476.0)
        state.window_rect = target

        # Origin subtly pulled toward selected icon during emergence
        ix, iy = orb_cx, 250.0
        for _, i, x, y, _ in slots:
            if i == state.last_app_idx:
                ix, iy = x, y
                break
        anchor_x = _lerp(ix, target.center().x(), _ease_out_cubic(raw_p))
        anchor_y = _lerp(iy + 24.0, target.center().y(), _ease_out_cubic(raw_p))

        p.save()
        p.translate(anchor_x, anchor_y)
        p.scale(scale, scale)
        p.translate(-target.center().x(), -target.center().y())
        p.setOpacity(alpha)

        # Ambient translucent outer glow
        for expand, ga in ((10.0, 0.08), (4.0, 0.16)):
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(_rgba(acc, ga * state.glow_level), expand))
            p.drawRoundedRect(target.adjusted(-1, -1, 1, 1), 26, 26)

        # Sleek semi-transparent dark glass fill
        glass = QLinearGradient(target.left(), target.top(), target.right(), target.bottom())
        glass.setColorAt(0.0, QColor(11, 24, 44, 212))
        glass.setColorAt(0.45, QColor(6, 15, 30, 198))
        glass.setColorAt(1.0, QColor(8, 18, 34, 218))
        p.setBrush(glass)
        border = QLinearGradient(target.left(), target.top(), target.right(), target.bottom())
        border.setColorAt(0.0, _rgba(_mix_rgb(acc, (255, 255, 255), 0.45), 0.85))
        border.setColorAt(0.5, _rgba(acc, 0.28))
        border.setColorAt(1.0, _rgba(acc, 0.72))
        p.setPen(QPen(QBrush(border), 1.3))
        p.drawRoundedRect(target, 26, 26)

        # Clip interior contents cleanly to rounded glass panel
        clip = QPainterPath()
        clip.addRoundedRect(target, 26, 26)
        p.save()
        p.setClipPath(clip)

        # Subtle diagonal specular glass sheen at top-left
        sheen = QLinearGradient(target.left(), target.top(), target.center().x(), target.top() + 140)
        sheen.setColorAt(0.0, QColor(255, 255, 255, 20))
        sheen.setColorAt(1.0, QColor(255, 255, 255, 0))
        p.fillRect(QRectF(target.left(), target.top(), target.width(), 150), sheen)

        # Micro technical grid inside the glass window (very restrained)
        p.setPen(QPen(_rgba(acc, 0.045), 0.6))
        gx = target.left() + 28
        while gx < target.right():
            p.drawLine(QLineF(gx, target.top() + 62, gx, target.bottom()))
            gx += 28
        gy = target.top() + 90
        while gy < target.bottom():
            p.drawLine(QLineF(target.left(), gy, target.right(), gy))
            gy += 28

        # Header bar
        hdr_y = target.top() + 34.0
        p.save()
        p.translate(target.left() + 32.0, hdr_y)
        p.setBrush(_rgba(acc, 0.16))
        p.setPen(QPen(_rgba(acc, 0.68), 1.0))
        p.drawEllipse(QPointF(0, 0), 15.0, 15.0)
        self._draw_app_glyph(p, app.id, 7.6, _rgba(_mix_rgb(acc, (255, 255, 255), 0.55), 0.96))
        p.restore()

        f_ht = self.fonts.make(self.fonts.disp, 15.5, QFont.Weight.Bold, 2.4)
        _draw_tracked_text(p, target.left() + 58.0, hdr_y - 1.0, app.label, f_ht, QColor(240, 250, 255))
        f_hs = self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Normal, 1.3)
        _draw_tracked_text(p, target.left() + 58.0, hdr_y + 13.0,
                           f"{app.subtitle.upper()}  ·  {app.orb_state}", f_hs, _rgba(acc, 0.85))

        # Close button [×]
        cb = QRectF(target.right() - 46.0, hdr_y - 15.0, 30.0, 30.0)
        state.close_hit = cb
        p.setBrush(_rgba((18, 34, 56), 0.72))
        p.setPen(QPen(_rgba(acc, 0.45), 1.0))
        p.drawEllipse(cb)
        p.setPen(QPen(_rgba((230, 246, 255), 0.9), 1.5, Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
        cc = cb.center()
        p.drawLine(QLineF(cc.x() - 4.8, cc.y() - 4.8, cc.x() + 4.8, cc.y() + 4.8))
        p.drawLine(QLineF(cc.x() + 4.8, cc.y() - 4.8, cc.x() - 4.8, cc.y() + 4.8))

        # Thin illuminated header divider
        div = QLinearGradient(target.left() + 18, 0, target.right() - 18, 0)
        div.setColorAt(0.0, _rgba(acc, 0.05))
        div.setColorAt(0.5, _rgba(acc, 0.58))
        div.setColorAt(1.0, _rgba(acc, 0.05))
        p.setPen(QPen(QBrush(div), 1.0))
        p.drawLine(QLineF(target.left() + 18, target.top() + 62, target.right() - 18, target.top() + 62))

        # Body content area with smooth switch crossfade
        body = QRectF(target.left() + 20, target.top() + 74, target.width() - 40, target.height() - 94)
        p.save()
        p.setOpacity(alpha * _ease_out_cubic(state.window_switch_anim))
        self._draw_app_content(p, state, app, body)
        p.restore()
        p.restore()

        # Crisp glowing corner arcs aligned flush with the rounded glass border
        p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), 0.42), 0.94), 1.9,
                      Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
        d = 52.0
        p.drawArc(QRectF(target.left(), target.top(), d, d), 90 * 16, 90 * 16)
        p.drawArc(QRectF(target.right() - d, target.top(), d, d), 0, 90 * 16)
        p.drawArc(QRectF(target.left(), target.bottom() - d, d, d), 180 * 16, 90 * 16)
        p.drawArc(QRectF(target.right() - d, target.bottom() - d, d, d), 270 * 16, 90 * 16)
        p.restore()

    def _draw_app_content(self, p: QPainter, state: HoloState, app: HoloApp, body: QRectF) -> None:
        if app.id == "pulse":
            self._view_pulse(p, state, app.accent, body)
        elif app.id == "optics":
            self._view_optics(p, state, app.accent, body)
        elif app.id == "comms":
            self._view_comms(p, state, app.accent, body)
        elif app.id == "radar":
            self._view_radar(p, state, app.accent, body)
        elif app.id == "vault":
            self._view_vault(p, state, app.accent, body)
        elif app.id == "voice":
            self._view_voice(p, state, app.accent, body)
        elif app.id == "os":
            self._view_os(p, state, app.accent, body)

    # ── Reusable minimalist glass card & ring gauge ──────────────────────────
    def _mini_card(self, p: QPainter, rect: QRectF, acc: RGB, fill_a: float = 0.42) -> None:
        p.setBrush(_rgba((10, 24, 42), fill_a))
        p.setPen(QPen(_rgba(acc, 0.26), 0.9))
        p.drawRoundedRect(rect, 14, 14)

    def _draw_ring_gauge(self, p: QPainter, cx: float, cy: float, r: float,
                         pct: float, label: str, value: str, acc: RGB) -> None:
        p.save()
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.setPen(QPen(_rgba(acc, 0.16), 5.0, Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
        p.drawEllipse(QPointF(cx, cy), r, r)
        p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), 0.22), 0.94), 5.0,
                      Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
        rect = QRectF(cx - r, cy - r, r * 2, r * 2)
        p.drawArc(rect, 90 * 16, int(-pct * 360.0 * 16))
        f_val = self.fonts.make(self.fonts.disp, 15.0, QFont.Weight.Bold)
        _draw_tracked_text(p, cx, cy + 3.0, value, f_val, QColor(240, 251, 255), "center")
        f_lbl = self.fonts.make(self.fonts.mono, 7.8, QFont.Weight.Normal, 1.3)
        _draw_tracked_text(p, cx, cy + 16.0, label, f_lbl, _rgba(acc, 0.85), "center")
        p.restore()

    def _draw_button_pill(self, p: QPainter, rect: QRectF, text: str, acc: RGB,
                          active: bool = False) -> None:
        p.save()
        p.setBrush(_rgba(acc, 0.26 if active else 0.10))
        p.setPen(QPen(_rgba(acc, 0.88 if active else 0.44), 1.1 if active else 0.9))
        p.drawRoundedRect(rect, rect.height() * 0.5, rect.height() * 0.5)
        f = self.fonts.make(self.fonts.mono, 9.2, QFont.Weight.DemiBold if active else QFont.Weight.Medium, 1.3)
        _draw_tracked_text(p, rect.center().x(), rect.center().y() + 3.2, text, f,
                           QColor(242, 252, 255) if active else _rgba(_mix_rgb(acc, (230, 248, 255), 0.6), 0.94),
                           "center")
        p.restore()

    # ── 1. PULSE (Android Telemetry) ─────────────────────────────────────────
    def _view_pulse(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        t = state.t
        cpu = 0.34 + 0.18 * math.sin(t * 1.3) + 0.08 * math.sin(t * 3.7)
        mem = 0.58 + 0.04 * math.sin(t * 0.7 + 1.0)
        bat = 0.86

        # Three minimalist circular gauges
        gw = b.width() / 3.0
        gy = b.top() + 50.0
        self._draw_ring_gauge(p, b.left() + gw * 0.5, gy, 36.0, cpu, "CPU", f"{int(cpu * 100)}%", acc)
        self._draw_ring_gauge(p, b.left() + gw * 1.5, gy, 36.0, mem, "RAM", f"{int(mem * 100)}%", (0, 212, 255))
        self._draw_ring_gauge(p, b.left() + gw * 2.5, gy, 36.0, bat, "CELL", "86%", (255, 189, 97))

        # Real-time sparkline graph card
        chart = QRectF(b.left(), b.top() + 108, b.width(), 142)
        self._mini_card(p, chart, acc)
        f_ch = self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Medium, 1.5)
        _draw_tracked_text(p, chart.left() + 14, chart.top() + 20, "NEURAL LOAD  //  60 HZ", f_ch, _rgba(acc, 0.9))
        _draw_tracked_text(p, chart.right() - 14, chart.top() + 20, f"{35.8 + 1.6 * math.sin(t * 0.9):.1f}°C",
                           f_ch, QColor(232, 248, 255), "right")

        plot = chart.adjusted(14, 34, -14, -16)
        p.save()
        p.setPen(QPen(_rgba(acc, 0.14), 0.7))
        for k in range(3):
            yy = plot.top() + plot.height() * k / 2.0
            p.drawLine(QLineF(plot.left(), yy, plot.right(), yy))

        pts: list[QPointF] = []
        n = 56
        for i in range(n):
            u = i / (n - 1)
            val = (
                0.50
                + 0.22 * math.sin(u * 8.5 - t * 2.6)
                + 0.11 * math.cos(u * 17.0 - t * 4.1)
                + 0.07 * math.sin(u * 4.0 + t * 1.1)
            )
            pts.append(QPointF(plot.left() + u * plot.width(), plot.bottom() - _clamp(val, 0.08, 0.94) * plot.height()))

        line_path = QPainterPath(pts[0])
        fill_path = QPainterPath(QPointF(pts[0].x(), plot.bottom()))
        fill_path.lineTo(pts[0])
        for pt in pts[1:]:
            line_path.lineTo(pt)
            fill_path.lineTo(pt)
        fill_path.lineTo(pts[-1].x(), plot.bottom())
        fill_path.closeSubpath()

        fg = QLinearGradient(0, plot.top(), 0, plot.bottom())
        fg.setColorAt(0.0, _rgba(acc, 0.34))
        fg.setColorAt(1.0, _rgba(acc, 0.0))
        p.fillPath(fill_path, fg)
        p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), 0.28), 0.96), 1.8))
        p.drawPath(line_path)
        last = pts[-1]
        p.setBrush(QColor(240, 255, 250))
        p.setPen(QPen(_rgba(acc, 0.8), 3.0))
        p.drawEllipse(last, 3.4, 3.4)
        p.restore()

        # Compact Android hardware metrics rows
        metrics = [
            ("SOC ENGINE", "SNAPDRAGON · NPU ONLINE", acc),
            ("RENDER PATH", "60 FPS  ·  16.4 MS", (0, 212, 255)),
            ("STORAGE", "92 GB / 256 GB FREE", (158, 130, 255)),
        ]
        y = chart.bottom() + 14.0
        for k, v, col in metrics:
            row = QRectF(b.left(), y, b.width(), 34.0)
            self._mini_card(p, row, col, 0.34)
            _draw_tracked_text(p, row.left() + 14, row.center().y() + 3.2, k,
                               self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Medium, 1.3), _rgba(col, 0.92))
            _draw_tracked_text(p, row.right() - 14, row.center().y() + 3.2, v,
                               self.fonts.make(self.fonts.sans, 10.6, QFont.Weight.Medium),
                               QColor(232, 246, 255), "right")
            y += 42.0

    # ── 2. OPTICS (Minimalist Holo Image Viewer) ─────────────────────────────
    def _draw_image_cover(self, p: QPainter, target: QRectF, img: QImage) -> None:
        """Draw image centered & cropped cleanly to preserve aspect ratio."""
        iw, ih = float(img.width()), float(img.height())
        if iw <= 0 or ih <= 0:
            return
        tr = target.width() / max(1.0, target.height())
        ir = iw / ih
        if ir > tr:
            sw = ih * tr
            src = QRectF((iw - sw) * 0.5, 0.0, sw, ih)
        else:
            sh = iw / tr
            src = QRectF(0.0, (ih - sh) * 0.5, iw, sh)
        p.drawImage(target, img, src)

    def _view_optics(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        slide = self.slides[state.gallery_idx % len(self.slides)]
        s_acc = slide.accent

        # Main image viewport card
        frame = QRectF(b.left(), b.top() + 2, b.width(), 242)
        self._mini_card(p, frame, s_acc, 0.5)
        inner = frame.adjusted(8, 8, -8, -8)

        p.save()
        clip = QPainterPath()
        clip.addRoundedRect(inner, 10, 10)
        p.setClipPath(clip)

        if slide.kind == "image" and slide.image is not None:
            self._draw_image_cover(p, inner, slide.image)
            # Subtle holographic tint veil so it blends seamlessly with the glass window
            veil = QLinearGradient(0, inner.top(), 0, inner.bottom())
            veil.setColorAt(0.0, _rgba(s_acc, 0.12))
            veil.setColorAt(0.60, QColor(2, 8, 18, 28))
            veil.setColorAt(1.0, QColor(2, 8, 18, 178))
            p.fillRect(inner, veil)
        else:
            self._draw_procedural_slide(p, inner, slide.proc_id, state.t, s_acc)

        # Animated subtle horizontal scan highlight bar
        scan_y = inner.top() + ((state.t * 44.0) % inner.height())
        sg = QLinearGradient(0, scan_y - 16, 0, scan_y + 2)
        sg.setColorAt(0.0, QColor(0, 0, 0, 0))
        sg.setColorAt(1.0, _rgba(s_acc, 0.24))
        p.fillRect(QRectF(inner.left(), scan_y - 16, inner.width(), 18), sg)

        # Minimal image overlay caption
        f_cap = self.fonts.make(self.fonts.disp, 12.2, QFont.Weight.DemiBold, 1.4)
        _draw_tracked_text(p, inner.left() + 12, inner.bottom() - 24, slide.title, f_cap, QColor(242, 250, 255))
        f_meta = self.fonts.make(self.fonts.mono, 8.2, QFont.Weight.Normal, 1.3)
        _draw_tracked_text(p, inner.left() + 12, inner.bottom() - 10, slide.meta, f_meta, _rgba(s_acc, 0.92))
        p.restore()

        # Subtle corner markers inside frame
        p.setPen(QPen(_rgba(s_acc, 0.72), 1.2))
        for (px, py, sx, sy) in [
            (inner.left() + 6, inner.top() + 6, 1, 1),
            (inner.right() - 6, inner.top() + 6, -1, 1),
        ]:
            p.drawLine(QLineF(px, py, px + 10 * sx, py))
            p.drawLine(QLineF(px, py, px, py + 10 * sy))

        # Thumbnail selector strip
        strip_y = frame.bottom() + 16.0
        n_s = len(self.slides)
        gap = 8.0
        tw = (b.width() - gap * (n_s - 1)) / n_s
        for i, sl in enumerate(self.slides):
            tr = QRectF(b.left() + i * (tw + gap), strip_y, tw, 44.0)
            active = i == (state.gallery_idx % n_s)
            p.save()
            tclip = QPainterPath()
            tclip.addRoundedRect(tr, 8, 8)
            p.setClipPath(tclip)
            if sl.kind == "image" and sl.image is not None:
                self._draw_image_cover(p, tr, sl.image)
            else:
                p.fillRect(tr, QColor(8, 18, 34))
                self._draw_procedural_slide(p, tr, sl.proc_id, state.t * 0.5, sl.accent)
            if not active:
                p.fillRect(tr, QColor(3, 8, 16, 132))
            p.restore()
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(_rgba(sl.accent if active else (140, 175, 200), 0.96 if active else 0.35),
                          1.5 if active else 0.8))
            p.drawRoundedRect(tr, 8, 8)
            state.control_hits.append((f"gallery:{i}", tr))

        # Prev / index / Next pills
        ctrl_y = strip_y + 58.0
        prev_r = QRectF(b.left(), ctrl_y, 88, 34)
        next_r = QRectF(b.right() - 88, ctrl_y, 88, 34)
        self._draw_button_pill(p, prev_r, "◀  PREV", acc)
        self._draw_button_pill(p, next_r, "NEXT  ▶", acc)
        state.control_hits.append(("gallery_prev", prev_r))
        state.control_hits.append(("gallery_next", next_r))
        _draw_tracked_text(p, b.center().x(), ctrl_y + 21.0,
                           f"{(state.gallery_idx % n_s) + 1:02d} / {n_s:02d}",
                           self.fonts.make(self.fonts.mono, 11.0, QFont.Weight.DemiBold, 1.8),
                           QColor(232, 246, 255), "center")

        # Minimal image telemetry footer
        _draw_tracked_text(p, b.center().x(), b.bottom() - 8.0,
                           "LOCAL ASSET STREAM  ·  ENCRYPTED CACHE",
                           self.fonts.make(self.fonts.mono, 8.0, QFont.Weight.Normal, 1.2),
                           _rgba((165, 198, 222), 0.65), "center")

    def _draw_procedural_slide(self, p: QPainter, r: QRectF, proc_id: str, t: float, acc: RGB) -> None:
        g = QLinearGradient(r.left(), r.top(), r.right(), r.bottom())
        g.setColorAt(0.0, QColor(5, 12, 26))
        g.setColorAt(1.0, QColor(12, 18, 38))
        p.fillRect(r, g)
        cx, cy = r.center().x(), r.center().y()
        p.save()
        if proc_id == "gyro":
            rad = min(r.width(), r.height()) * 0.36
            p.setBrush(Qt.BrushStyle.NoBrush)
            for k in range(3):
                p.save()
                p.translate(cx, cy)
                p.rotate(k * 58.0 + t * (22.0 + k * 9.0))
                p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), k * 0.15), 0.78), 1.4))
                p.drawEllipse(QPointF(0, 0), rad, rad * (0.36 + 0.18 * math.sin(t + k)))
                p.restore()
            p.setBrush(_rgba(acc, 0.85))
            p.setPen(Qt.PenStyle.NoPen)
            p.drawEllipse(QPointF(cx, cy), rad * 0.14, rad * 0.14)
        else:
            # Isometric wireframe lidar terrain
            rows, cols = 8, 14
            for rr in range(rows):
                path = QPainterPath()
                for cc in range(cols):
                    u = cc / (cols - 1)
                    v = rr / (rows - 1)
                    elev = math.sin(u * 6.0 + t * 1.4) * math.cos(v * 5.0 - t * 0.8) * 14.0
                    px = r.left() + 18 + u * (r.width() - 36)
                    py = r.top() + r.height() * 0.34 + v * r.height() * 0.48 - elev
                    if cc == 0:
                        path.moveTo(px, py)
                    else:
                        path.lineTo(px, py)
                p.setPen(QPen(_rgba(acc, 0.25 + 0.55 * (rr / rows)), 1.0))
                p.drawPath(path)
        p.restore()

    # ── 3. COMMS (Calls & AI Voice Relay) ────────────────────────────────────
    def _view_comms(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        # Active link waveform card
        hero = QRectF(b.left(), b.top() + 2, b.width(), 126)
        self._mini_card(p, hero, acc)
        _draw_tracked_text(p, hero.left() + 16, hero.top() + 22,
                           "AI CALL BRIDGE  //  VAPI READY",
                           self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Medium, 1.4), _rgba(acc, 0.92))
        bars = 28
        bw = (hero.width() - 36) / bars
        cy = hero.top() + 68.0
        for i in range(bars):
            env = math.sin(i / (bars - 1) * math.pi)
            amp = (0.35 + 0.65 * abs(math.sin(state.t * 4.2 + i * 0.52))) * env
            if state.ai_call_armed:
                amp = min(1.0, amp * 1.35)
            h = 6.0 + amp * 34.0
            xx = hero.left() + 18 + i * bw + bw * 0.25
            p.setBrush(_rgba(_mix_rgb(acc, (255, 240, 210), amp * 0.35), 0.88))
            p.setPen(Qt.PenStyle.NoPen)
            p.drawRoundedRect(QRectF(xx, cy - h * 0.5, bw * 0.5, h), 2.0, 2.0)

        status_txt = "REQUEST ARMED · REVIEW ON DESKTOP" if state.ai_call_armed else "STANDBY · NO ACTIVE CALL"
        _draw_tracked_text(p, hero.center().x(), hero.bottom() - 12, status_txt,
                           self.fonts.make(self.fonts.mono, 8.2, QFont.Weight.Normal, 1.1),
                           _rgba((230, 242, 255), 0.78), "center")

        # Recent activity rows
        y = hero.bottom() + 16.0
        for name, sub, ago, col in self.comms_log:
            row = QRectF(b.left(), y, b.width(), 52)
            self._mini_card(p, row, col, 0.34)
            p.setBrush(_rgba(col, 0.22))
            p.setPen(QPen(_rgba(col, 0.72), 1.0))
            p.drawEllipse(QPointF(row.left() + 26, row.center().y()), 13, 13)
            _draw_tracked_text(p, row.left() + 26, row.center().y() + 4.0, name[0],
                               self.fonts.make(self.fonts.disp, 11.0, QFont.Weight.Bold), QColor(242, 250, 255), "center")
            _draw_tracked_text(p, row.left() + 48, row.center().y() - 3.0, name,
                               self.fonts.make(self.fonts.sans, 11.5, QFont.Weight.DemiBold), QColor(238, 248, 255))
            _draw_tracked_text(p, row.left() + 48, row.center().y() + 12.0, sub,
                               self.fonts.make(self.fonts.mono, 8.2, QFont.Weight.Normal, 0.6), _rgba((165, 198, 222), 0.8))
            _draw_tracked_text(p, row.right() - 14, row.center().y() + 3.0, ago,
                               self.fonts.make(self.fonts.mono, 8.5, QFont.Weight.Normal), _rgba(col, 0.85), "right")
            y += 62.0

        # Toggle button matching Android preview's "Prepare AI call" flow
        btn = QRectF(b.left(), b.bottom() - 40, b.width(), 36)
        self._draw_button_pill(p, btn,
                               "CANCEL PREPARED REQUEST" if state.ai_call_armed else "PREPARE AI CALL REQUEST",
                               acc, active=state.ai_call_armed)
        state.control_hits.append(("toggle_call", btn))

    # ── 4. RADAR (Spatial Scope & Mesh Links) ────────────────────────────────
    def _view_radar(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        scope_r = 104.0
        cx, cy = b.center().x(), b.top() + 116.0

        p.save()
        # Rings & crosshairs
        p.setBrush(_rgba((4, 16, 30), 0.6))
        p.setPen(QPen(_rgba(acc, 0.50), 1.2))
        p.drawEllipse(QPointF(cx, cy), scope_r, scope_r)
        p.setBrush(Qt.BrushStyle.NoBrush)
        for f in (0.33, 0.66):
            p.setPen(QPen(_rgba(acc, 0.20), 0.8))
            p.drawEllipse(QPointF(cx, cy), scope_r * f, scope_r * f)
        p.drawLine(QLineF(cx - scope_r, cy, cx + scope_r, cy))
        p.drawLine(QLineF(cx, cy - scope_r, cx, cy + scope_r))

        # Rotating sweep wedge
        sweep = (state.t * 1.45) % math.tau
        sweep_deg = math.degrees(sweep)
        for k in range(20):
            a_col = _rgba(acc, 0.045 * (20 - k) / 20.0)
            p.setBrush(a_col)
            p.setPen(Qt.PenStyle.NoPen)
            p.drawPie(QRectF(cx - scope_r, cy - scope_r, scope_r * 2, scope_r * 2),
                      int((-sweep_deg + k * 2.2) * 16), 3 * 16)
        p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), 0.4), 0.94), 1.6))
        p.drawLine(QLineF(cx, cy, cx + math.cos(sweep) * scope_r, cy + math.sin(sweep) * scope_r))

        # Expanding ping ripple
        ping_age = state.t - state.radar_ping_t
        if 0.0 <= ping_age < 1.6:
            pr = scope_r * (ping_age / 1.6)
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(_rgba(acc, 0.85 * (1.0 - ping_age / 1.6)), 2.0))
            p.drawEllipse(QPointF(cx, cy), pr, pr)

        # Nodes
        for ang, dist, label, col in self.radar_blips:
            bx = cx + math.cos(ang) * scope_r * dist
            by = cy + math.sin(ang) * scope_r * dist
            diff = (sweep - ang) % math.tau
            glow = max(0.55, 1.0 - diff / 3.0)
            p.setBrush(_rgba(col, glow))
            p.setPen(Qt.PenStyle.NoPen)
            p.drawEllipse(QPointF(bx, by), 3.8, 3.8)
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(_rgba(col, glow * 0.55), 1.0))
            p.drawEllipse(QPointF(bx, by), 8.2, 8.2)
            ly = by + 16.0 if label == "BT-AUDIO" else by - 6.0
            lx = bx - 4.0 if label == "BT-AUDIO" else bx + 9.0
            align = "center" if label == "BT-AUDIO" else "left"
            _draw_tracked_text(p, lx, ly, label,
                               self.fonts.make(self.fonts.mono, 7.8, QFont.Weight.DemiBold, 0.8),
                               _rgba(_mix_rgb(col, (240, 250, 255), 0.3), glow), align)
        p.restore()

        # Stats row + ping action
        row_y = cy + scope_r + 22.0
        cw = (b.width() - 10) * 0.5
        for idx, (lbl, val, col) in enumerate([
            ("LATENCY", "14 MS", acc),
            ("LINK BAND", "5G · SA", (58, 245, 178)),
        ]):
            cr = QRectF(b.left() + idx * (cw + 10), row_y, cw, 58)
            self._mini_card(p, cr, col, 0.36)
            _draw_tracked_text(p, cr.center().x(), cr.top() + 20, lbl,
                               self.fonts.make(self.fonts.mono, 8.0, QFont.Weight.Medium, 1.4), _rgba(col, 0.9), "center")
            _draw_tracked_text(p, cr.center().x(), cr.top() + 43, val,
                               self.fonts.make(self.fonts.disp, 17.0, QFont.Weight.Bold), QColor(240, 250, 255), "center")

        btn = QRectF(b.left(), b.bottom() - 40, b.width(), 36)
        self._draw_button_pill(p, btn, "SEND RADAR PING", acc, active=ping_age < 0.8)
        state.control_hits.append(("radar_ping", btn))

    # ── 5. VAULT (Notes & Tasks) ─────────────────────────────────────────────
    def _view_vault(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        done = sum(1 for x in state.notes_done if x)
        total = len(self.notes)
        pct = done / max(1, total)

        # Progress header card
        hdr = QRectF(b.left(), b.top() + 2, b.width(), 68)
        self._mini_card(p, hdr, acc)
        _draw_tracked_text(p, hdr.left() + 16, hdr.top() + 26, "LOCAL ENCRYPTED NOTES",
                           self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Medium, 1.5), _rgba(acc, 0.92))
        _draw_tracked_text(p, hdr.left() + 16, hdr.top() + 49, f"{done} of {total} completed",
                           self.fonts.make(self.fonts.sans, 13.0, QFont.Weight.DemiBold), QColor(240, 250, 255))
        bar = QRectF(hdr.right() - 108, hdr.center().y() - 4, 92, 8)
        p.setBrush(_rgba(acc, 0.16))
        p.setPen(Qt.PenStyle.NoPen)
        p.drawRoundedRect(bar, 4, 4)
        p.setBrush(_rgba(acc, 0.92))
        p.drawRoundedRect(QRectF(bar.left(), bar.top(), max(6.0, bar.width() * pct), bar.height()), 4, 4)

        y = hdr.bottom() + 14.0
        for i, (txt, meta) in enumerate(self.notes):
            checked = state.notes_done[i]
            row = QRectF(b.left(), y, b.width(), 58)
            self._mini_card(p, row, acc if not checked else (58, 245, 178), 0.36)
            cb = QRectF(row.left() + 14, row.center().y() - 11, 22, 22)
            p.setBrush(_rgba((58, 245, 178), 0.25) if checked else QColor(0, 0, 0, 0))
            p.setPen(QPen(_rgba((58, 245, 178) if checked else acc, 0.85), 1.3))
            p.drawRoundedRect(cb, 6, 6)
            if checked:
                ck = QPainterPath(QPointF(cb.left() + 5, cb.center().y() + 1))
                ck.lineTo(cb.left() + 9, cb.bottom() - 6)
                ck.lineTo(cb.right() - 5, cb.top() + 6)
                p.setPen(QPen(QColor(232, 255, 245), 1.8, Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
                p.drawPath(ck)
            _draw_tracked_text(p, row.left() + 48, row.center().y() - 3, txt,
                               self.fonts.make(self.fonts.sans, 12.0, QFont.Weight.Medium),
                               _rgba((172, 200, 220), 0.56) if checked else QColor(238, 248, 255))
            _draw_tracked_text(p, row.left() + 48, row.center().y() + 13, meta,
                               self.fonts.make(self.fonts.mono, 8.0, QFont.Weight.Normal, 1.0),
                               _rgba(acc, 0.72))
            state.control_hits.append((f"note:{i}", row))
            y += 68.0

        _draw_tracked_text(p, b.center().x(), b.bottom() - 8,
                           "TAP ANY ITEM TO TOGGLE  ·  OFFLINE STORAGE",
                           self.fonts.make(self.fonts.mono, 7.9, QFont.Weight.Normal, 1.1),
                           _rgba((158, 192, 218), 0.65), "center")

    # ── 6. VOICE (Concentric Audio Core) ─────────────────────────────────────
    def _view_voice(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        cx, cy = b.center().x(), b.top() + 134.0
        base_r = 66.0
        bars = 64
        boost = 1.45 if state.voice_boost else 1.0

        p.save()
        # Subtle inner rings
        p.setBrush(QColor(0, 0, 0, 0))
        p.setPen(QPen(_rgba(acc, 0.25), 1.0))
        p.drawEllipse(QPointF(cx, cy), base_r - 8, base_r - 8)
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_Plus)
        for i in range(bars):
            ang = i * math.tau / bars
            wave = (
                0.42
                + 0.28 * math.sin(ang * 5.0 + state.t * 4.4)
                + 0.18 * math.cos(ang * 9.0 - state.t * 5.8)
                + 0.12 * math.sin(ang * 14.0 + state.t * 3.1)
            )
            wave = _clamp(wave, 0.08, 1.0)
            ln = (6.0 + wave * 32.0) * boost
            ca, sa = math.cos(ang), math.sin(ang)
            p.setPen(QPen(_rgba(_mix_rgb(acc, (255, 255, 255), wave * 0.4), 0.78), 2.1,
                          Qt.PenStyle.SolidLine, Qt.PenCapStyle.RoundCap))
            p.drawLine(QLineF(cx + ca * base_r, cy + sa * base_r,
                              cx + ca * (base_r + ln), cy + sa * (base_r + ln)))
        p.setCompositionMode(QPainter.CompositionMode.CompositionMode_SourceOver)
        _draw_tracked_text(p, cx, cy + 4.0, "BOOST" if state.voice_boost else "LIVE",
                           self.fonts.make(self.fonts.disp, 16.0, QFont.Weight.Bold, 2.8), QColor(240, 252, 255), "center")
        _draw_tracked_text(p, cx, cy + 20.0, "ANDROID STT",
                           self.fonts.make(self.fonts.mono, 7.8, QFont.Weight.Normal, 1.3), _rgba(acc, 0.88), "center")
        p.restore()

        chips = QRectF(b.left(), b.bottom() - 94, b.width(), 44)
        self._mini_card(p, chips, acc, 0.36)
        _draw_tracked_text(p, chips.left() + 14, chips.center().y() + 3.0, "MODE",
                           self.fonts.make(self.fonts.mono, 8.4, QFont.Weight.Medium, 1.4), _rgba(acc, 0.85))
        _draw_tracked_text(p, chips.right() - 14, chips.center().y() + 3.0,
                           "LOCAL SPEECH · TTS READY",
                           self.fonts.make(self.fonts.sans, 10.6, QFont.Weight.Medium), QColor(236, 248, 255), "right")

        btn = QRectF(b.left(), b.bottom() - 40, b.width(), 36)
        self._draw_button_pill(p, btn,
                               "DISABLE WAVE BOOST" if state.voice_boost else "AMPLIFY LISTENING RING",
                               acc, active=state.voice_boost)
        state.control_hits.append(("toggle_voice", btn))

    # ── 7. SHELL (Android-only OS Settings) ──────────────────────────────────
    def _view_os(self, p: QPainter, state: HoloState, acc: RGB, b: QRectF) -> None:
        info = QRectF(b.left(), b.top() + 2, b.width(), 82)
        self._mini_card(p, info, acc)
        _draw_tracked_text(p, info.left() + 16, info.top() + 26, "PAI-OS  //  ANDROID ONLY",
                           self.fonts.make(self.fonts.mono, 8.8, QFont.Weight.DemiBold, 1.6), _rgba(acc, 0.94))
        _draw_tracked_text(p, info.left() + 16, info.top() + 48, "Holographic Launcher Shell",
                           self.fonts.make(self.fonts.sans, 14.0, QFont.Weight.Bold), QColor(242, 251, 255))
        _draw_tracked_text(p, info.left() + 16, info.top() + 66, "API 35 · Standalone Mobile Build · Isolated from Desktop",
                           self.fonts.make(self.fonts.mono, 7.8, QFont.Weight.Normal, 0.5), _rgba((165, 198, 222), 0.78))

        # Accent theme swatches
        _draw_tracked_text(p, b.left() + 2, info.bottom() + 28, "ORB ACCENT THEME",
                           self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.Medium, 1.5), _rgba(acc, 0.9))
        sw_y = info.bottom() + 40
        sw_w = (b.width() - 24) / len(THEMES)
        for i, (name, rgb) in enumerate(THEMES):
            sr = QRectF(b.left() + i * (sw_w + 8), sw_y, sw_w, 46)
            active = i == state.theme_idx
            self._mini_card(p, sr, rgb, 0.55 if active else 0.28)
            p.setBrush(_rgba(rgb, 0.96))
            p.setPen(QPen(QColor(255, 255, 255, 180 if active else 40), 1.4 if active else 0.6))
            p.drawEllipse(QPointF(sr.center().x(), sr.top() + 16), 7.5, 7.5)
            _draw_tracked_text(p, sr.center().x(), sr.bottom() - 8, name,
                               self.fonts.make(self.fonts.mono, 7.6, QFont.Weight.Medium, 0.8),
                               QColor(240, 250, 255) if active else _rgba((190, 212, 232), 0.7), "center")
            state.control_hits.append((f"theme:{i}", sr))

        # Toggle buttons: Auto-orbit & Glow intensity
        t1 = QRectF(b.left(), sw_y + 66, b.width(), 40)
        self._draw_button_pill(p, t1,
                               f"CAROUSEL AUTO-ORBIT:  {'ON' if state.auto_orbit else 'OFF'}",
                               acc, active=state.auto_orbit)
        state.control_hits.append(("toggle_orbit", t1))

        t2 = QRectF(b.left(), t1.bottom() + 12, b.width(), 40)
        g_lbl = "MAX" if state.glow_level > 1.1 else "STD" if state.glow_level > 0.8 else "LOW"
        self._draw_button_pill(p, t2, f"HOLO GLOW INTENSITY:  {g_lbl}", acc, active=state.glow_level > 0.9)
        state.control_hits.append(("cycle_glow", t2))

        # Hardware compatibility badge
        ft = QRectF(b.left(), b.bottom() - 56, b.width(), 50)
        self._mini_card(p, ft, (0, 212, 255), 0.28)
        _draw_tracked_text(p, ft.center().x(), ft.center().y() - 3,
                           "DESKTOP P.A.I. NOT REQUIRED",
                           self.fonts.make(self.fonts.mono, 8.6, QFont.Weight.DemiBold, 1.3), QColor(225, 245, 255), "center")
        _draw_tracked_text(p, ft.center().x(), ft.center().y() + 12,
                           "Android-native gesture & Canvas shell architecture",
                           self.fonts.make(self.fonts.sans, 9.8, QFont.Weight.Normal), _rgba((165, 198, 222), 0.8), "center")

    # ── Android status bar, punch-hole camera & navigation gesture pill ──────
    def _draw_status_bar(self, p: QPainter, state: HoloState) -> None:
        acc = state.orb_color
        now = _dt.datetime.now()
        t_str = now.strftime("%H:%M")

        p.save()
        # Time (left)
        _draw_tracked_text(p, 30.0, 31.0, t_str,
                           self.fonts.make(self.fonts.sans, 13.0, QFont.Weight.DemiBold, 0.4),
                           QColor(232, 246, 255))

        # Android centered punch-hole selfie camera
        cam_cx, cam_cy = SCREEN_W * 0.5, 26.0
        p.setBrush(QColor(2, 3, 6))
        p.setPen(QPen(_rgba(acc, 0.35), 1.0))
        p.drawEllipse(QPointF(cam_cx, cam_cy), 8.2, 8.2)
        p.setBrush(QColor(18, 42, 68))
        p.setPen(Qt.PenStyle.NoPen)
        p.drawEllipse(QPointF(cam_cx, cam_cy), 3.4, 3.4)
        p.setBrush(_rgba(acc, 0.72))
        p.drawEllipse(QPointF(cam_cx - 1.0, cam_cy - 1.0), 1.2, 1.2)

        # Right-side Android indicators: 5G, signal bars, battery pill
        _draw_tracked_text(p, SCREEN_W - 86.0, 30.0, "5G",
                           self.fonts.make(self.fonts.mono, 9.2, QFont.Weight.Bold, 0.6), _rgba(acc, 0.94))
        bx = SCREEN_W - 64.0
        p.setPen(Qt.PenStyle.NoPen)
        for k in range(4):
            h = 3.5 + k * 2.2
            p.setBrush(QColor(225, 244, 255) if k < 3 else _rgba((160, 190, 215), 0.35))
            p.drawRoundedRect(QRectF(bx + k * 4.2, 30.0 - h, 2.8, h), 1.0, 1.0)
        bat = QRectF(SCREEN_W - 42.0, 20.5, 21.0, 10.5)
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.setPen(QPen(QColor(225, 244, 255, 200), 1.0))
        p.drawRoundedRect(bat, 2.5, 2.5)
        p.setBrush(_rgba((58, 245, 178), 0.94))
        p.setPen(Qt.PenStyle.NoPen)
        p.drawRoundedRect(bat.adjusted(2.0, 2.0, -4.5, -2.0), 1.2, 1.2)
        p.setBrush(QColor(225, 244, 255, 200))
        p.drawRoundedRect(QRectF(bat.right() + 1.0, bat.center().y() - 2.4, 2.0, 4.8), 1.0, 1.0)
        p.restore()

    def _draw_gesture_nav(self, p: QPainter, state: HoloState, open_p: float) -> None:
        acc = state.orb_color
        if open_p > 0.35:
            _draw_tracked_text(p, SCREEN_W * 0.5, 800.0, "TAP BAR OR ESC TO RETURN HOME",
                               self.fonts.make(self.fonts.mono, 7.8, QFont.Weight.Normal, 1.2),
                               _rgba((160, 194, 220), 0.65 * open_p), "center")
        pill = QRectF(SCREEN_W * 0.5 - 64.0, 818.0, 128.0, 4.8)
        state.home_bar_hit = QRectF(SCREEN_W * 0.5 - 90.0, 796.0, 180.0, 40.0)
        p.setBrush(_rgba(_mix_rgb(acc, (235, 248, 255), 0.72), 0.78))
        p.setPen(Qt.PenStyle.NoPen)
        p.drawRoundedRect(pill, 2.4, 2.4)

    def _draw_subtle_screen_polish(self, p: QPainter, state: HoloState) -> None:
        # Very light scanline film texture for holographic authenticity
        p.save()
        p.setPen(QPen(QColor(120, 220, 255, 5), 1.0))
        y = 0.0
        while y < SCREEN_H:
            p.drawLine(QLineF(0, y, SCREEN_W, y))
            y += 4.0

        # Curved glass display reflection top-left edge
        refl = QLinearGradient(0, 0, SCREEN_W * 0.55, SCREEN_H * 0.4)
        refl.setColorAt(0.0, QColor(255, 255, 255, 13))
        refl.setColorAt(0.45, QColor(255, 255, 255, 3))
        refl.setColorAt(1.0, QColor(255, 255, 255, 0))
        p.fillRect(QRectF(0, 0, SCREEN_W * 0.65, SCREEN_H * 0.48), refl)
        p.restore()


# ── Interactive PyQt6 live window ────────────────────────────────────────────
class HoloPhoneWindow(QWidget):
    def __init__(self, initial_app: str | None = None, compact: bool = False) -> None:
        super().__init__()
        self.renderer = HoloPhoneRenderer()
        self.state = HoloState()
        self.compact = compact

        self._last_tick = time.perf_counter()
        self._last_xform = (1.0, 0.0, 0.0)
        self._press_pos = QPointF()
        self._last_drag_x = 0.0
        self._drag_dist = 0.0
        self._drag_time = 0.0

        self.setWindowTitle("P.A.I. OS // Android Holographic Interface")
        self.setMouseTracking(True)
        self.setFocusPolicy(Qt.FocusPolicy.StrongFocus)
        w = 490 if compact else 720
        h = 900 if compact else 900
        self.resize(w, h)
        self.setMinimumSize(360, 660)

        if initial_app:
            idx = _find_app_index(initial_app)
            if idx >= 0:
                self.state.open_app(idx)
                self.state.open_progress = 1.0
                self.state.carousel_angle = self.state.snap_angle_for(idx)
                self.state.carousel_target = None

        self._timer = QTimer(self)
        self._timer.setInterval(16)
        self._timer.timeout.connect(self._on_tick)
        self._timer.start()

    def _on_tick(self) -> None:
        now = time.perf_counter()
        dt = now - self._last_tick
        self._last_tick = now
        self.state.advance(dt)
        self.update()

    def _to_screen_coords(self, pos: QPointF) -> QPointF:
        scale, sx, sy = self._last_xform
        if scale <= 0:
            return QPointF(-1, -1)
        return QPointF((pos.x() - sx) / scale, (pos.y() - sy) / scale)

    def paintEvent(self, _event) -> None:
        p = QPainter(self)
        self._last_xform = self.renderer.render_canvas(p, self.state, float(self.width()), float(self.height()))
        if not self.compact and self.width() >= 640:
            self._draw_side_legend(p)
        p.end()

    def _draw_side_legend(self, p: QPainter) -> None:
        acc = self.state.orb_color
        scale, sx, _sy = self._last_xform
        # Only draw when there's comfortable room beside the phone frame
        left_room = sx - BEZEL * scale
        if left_room < 96:
            return
        tx = 24.0
        ty = self.height() * 0.5 - 88.0
        f_k = self.renderer.fonts.make(self.renderer.fonts.mono, 9.0, QFont.Weight.DemiBold, 1.5)
        f_v = self.renderer.fonts.make(self.renderer.fonts.sans, 11.0, QFont.Weight.Normal)
        _draw_tracked_text(p, tx, ty, "PAI-OS // ANDROID", f_k, _rgba(acc, 0.90))
        lines = [
            "Hold+Drag orb  4-button menu",
            "Drag  Spin carousel",
            "Wheel / ←→  Switch app",
            "Click / 1–7  Open window",
            "Esc / Bar  Home orb",
            "Space  Auto-orbit",
            "T  Accent theme",
        ]
        for i, line in enumerate(lines):
            _draw_tracked_text(p, tx, ty + 28 + i * 22, line, f_v, _rgba((186, 214, 236), 0.72))

    # ── Pointer & keyboard interaction ───────────────────────────────────────
    def mousePressEvent(self, event) -> None:
        if event.button() != Qt.MouseButton.LeftButton:
            return
        pt = self._to_screen_coords(event.position())
        self._press_pos = pt
        self._last_drag_x = pt.x()
        self._drag_dist = 0.0
        self._drag_time = time.perf_counter()

        # Check P.A.I. orb first — hold & drag radial button (NOT a plain tap!)
        ox, oy, orad = self.state.orb_hit
        if math.hypot(pt.x() - ox, pt.y() - oy) <= orad:
            self.state.orb_pressing = True
            self.state.orb_press_start_t = self.state.t
            self.state.orb_drag_pt = pt
            self.state.orb_drag_dist = 0.0
            self.state.orb_menu_hover = -1
            self.state.orb_show_drag_bead = False
            self.state.orb_hint_timer = 0.0
            self.state.dragging = False
            return

        self.state.dragging = True
        self.state.carousel_target = None
        self.state.carousel_vel = 0.0

    def mouseMoveEvent(self, event) -> None:
        pt = self._to_screen_coords(event.position())
        if self.state.orb_pressing:
            self.state.update_orb_drag(pt)
            return

        if self.state.dragging:
            dx = pt.x() - self._last_drag_x
            self._last_drag_x = pt.x()
            self._drag_dist += abs(dx)
            now = time.perf_counter()
            dt = max(0.008, now - self._drag_time)
            self._drag_time = now
            d_ang = dx * 0.0115
            self.state.carousel_angle += d_ang
            self.state.carousel_vel = d_ang / dt
            return

        # Hover feedback on carousel icons
        hovered = -1
        for idx, ix, iy, r in reversed(self.state.icon_hits):
            if math.hypot(pt.x() - ix, pt.y() - iy) <= r:
                hovered = idx
                break
        self.state.hover_idx = hovered

    def mouseReleaseEvent(self, event) -> None:
        if event.button() != Qt.MouseButton.LeftButton:
            return

        # Resolve P.A.I. orb hold-and-drag button release
        if self.state.orb_pressing:
            st = self.state
            selected = st.orb_menu_hover
            menu_was_active = st.orb_menu_open > 0.25 or st.orb_menu_target > 0.5
            was_dragged = st.orb_drag_dist >= ORB_SELECT_MIN_PX
            st.orb_pressing = False
            st.orb_show_drag_bead = False
            st.orb_menu_target = 0.0
            st.orb_menu_hover = -1
            if menu_was_active and was_dragged and 0 <= selected < len(ORB_ACTIONS):
                self._trigger_orb_action(ORB_ACTIONS[selected].id)
            elif not was_dragged:
                # Plain quick tap does NOT trigger anything — show hold & drag hint
                st.orb_pulse = 0.42
                st.orb_hint_timer = 2.2
            return

        was_drag = self._drag_dist > 10.0
        self.state.dragging = False
        if was_drag:
            if abs(self.state.carousel_vel) < 0.25:
                nearest = self.state.focus_nearest()
                self.state.carousel_target = self.state.snap_angle_for(nearest)
            return

        pt = self._to_screen_coords(event.position())
        self._handle_tap(pt)

    def _trigger_orb_action(self, action_id: str) -> None:
        st = self.state
        st.orb_pulse = 1.0
        if action_id == "voice":
            st.voice_boost = True
            st.open_app(_find_app_index("voice"))
        elif action_id == "pulse":
            st.open_app(_find_app_index("pulse"))
        elif action_id == "comms":
            st.open_app(_find_app_index("comms"))
        elif action_id == "home":
            if st.open_target > 0.5 or st.open_progress > 0.2:
                st.close_app()
            else:
                st.auto_orbit = not st.auto_orbit

    def _handle_tap(self, pt: QPointF) -> None:
        st = self.state
        if st.open_progress > 0.5:
            if st.close_hit.contains(pt) or st.home_bar_hit.contains(pt):
                st.close_app()
                return
            for cid, rect in st.control_hits:
                if rect.contains(pt):
                    self._trigger_control(cid)
                    return

        # Carousel icon tap (front-to-back)
        for idx, ix, iy, r in reversed(st.icon_hits):
            if math.hypot(pt.x() - ix, pt.y() - iy) <= r:
                if st.open_target > 0.5 and st.selected_idx == idx:
                    st.close_app()
                else:
                    st.open_app(idx)
                return

        # Central orb is hold-and-drag only (tap intentionally does nothing)
        ox, oy, orad = st.orb_hit
        if math.hypot(pt.x() - ox, pt.y() - oy) <= orad:
            st.orb_hint_timer = 2.2
            return

        # Tap outside glass window dismisses it
        if st.open_progress > 0.5 and not st.window_rect.contains(pt):
            st.close_app()

    def _trigger_control(self, cid: str) -> None:
        st = self.state
        if cid == "gallery_prev":
            st.gallery_idx = (st.gallery_idx - 1) % len(self.renderer.slides)
        elif cid == "gallery_next":
            st.gallery_idx = (st.gallery_idx + 1) % len(self.renderer.slides)
        elif cid.startswith("gallery:"):
            st.gallery_idx = int(cid.split(":")[1])
        elif cid.startswith("note:"):
            i = int(cid.split(":")[1])
            st.notes_done[i] = not st.notes_done[i]
        elif cid == "toggle_call":
            st.ai_call_armed = not st.ai_call_armed
            st.orb_pulse = 0.85
        elif cid == "radar_ping":
            st.radar_ping_t = st.t
            st.orb_pulse = 0.75
        elif cid == "toggle_voice":
            st.voice_boost = not st.voice_boost
            st.orb_pulse = 0.9
        elif cid.startswith("theme:"):
            st.theme_idx = int(cid.split(":")[1])
            st.orb_pulse = 0.8
        elif cid == "toggle_orbit":
            st.auto_orbit = not st.auto_orbit
        elif cid == "cycle_glow":
            st.glow_level = 0.7 if st.glow_level > 1.1 else 1.25 if st.glow_level > 0.9 else 1.0

    def wheelEvent(self, event) -> None:
        dy = event.angleDelta().y()
        if dy != 0:
            self.state.rotate_step(-1 if dy > 0 else 1)

    def keyPressEvent(self, event) -> None:
        key = event.key()
        if key == Qt.Key.Key_Left:
            self.state.rotate_step(-1)
        elif key == Qt.Key.Key_Right:
            self.state.rotate_step(1)
        elif key in (Qt.Key.Key_Return, Qt.Key.Key_Enter):
            self.state.open_app(self.state.focus_idx)
        elif key == Qt.Key.Key_Escape:
            self.state.close_app()
        elif key == Qt.Key.Key_Space:
            self.state.auto_orbit = not self.state.auto_orbit
        elif key == Qt.Key.Key_T:
            self.state.theme_idx = (self.state.theme_idx + 1) % len(THEMES)
            self.state.orb_pulse = 0.85
        elif Qt.Key.Key_1 <= key <= Qt.Key.Key_7:
            self.state.open_app(key - Qt.Key.Key_1)


# ── Headless offscreen rendering & exporters ─────────────────────────────────
def _find_app_index(name: str) -> int:
    key = name.strip().lower()
    for i, a in enumerate(APPS):
        if a.id == key or a.label.lower() == key or a.code == key:
            return i
    return -1


def _render_to_qimage(renderer: HoloPhoneRenderer, state: HoloState,
                      w: int, h: int, studio_bg: bool = True) -> QImage:
    img = QImage(w, h, QImage.Format.Format_ARGB32_Premultiplied)
    img.fill(QColor(2, 5, 11))
    p = QPainter(img)
    renderer.render_canvas(p, state, float(w), float(h), studio_bg=studio_bg)
    p.end()
    return img


def _qimage_to_rgb_array(img: QImage) -> np.ndarray:
    conv = img.convertToFormat(QImage.Format.Format_RGBA8888)
    ptr = conv.bits()
    ptr.setsize(conv.sizeInBytes())
    arr = np.frombuffer(ptr, dtype=np.uint8).reshape((conv.height(), conv.width(), 4))
    return arr[:, :, :3].copy()


_ORB_DIR_MAP = {"up": 0, "top": 0, "voice": 0, "right": 1, "pulse": 1,
                 "down": 2, "bottom": 2, "home": 2, "orbit": 2, "left": 3, "comms": 3}


def _apply_demo_orb_menu(state: HoloState, hover_name: str | None) -> None:
    open_p = _ease_in_out_cubic(state.open_progress)
    ox, oy = SCREEN_W * 0.5, _lerp(398.0, 146.0, open_p)
    state.orb_hit = (ox, oy, _lerp(88.0, 46.0, open_p) + 10.0)
    state.orb_menu_open = 1.0
    state.orb_menu_target = 1.0
    state.orb_pulse = 0.0
    if hover_name and hover_name.lower() in _ORB_DIR_MAP:
        idx = _ORB_DIR_MAP[hover_name.lower()]
        state.orb_menu_hover = idx
        ang = math.radians(ORB_ACTIONS[idx].angle_deg)
        dist = _lerp(72.0, 56.0, open_p)
        state.orb_drag_pt = QPointF(ox + math.cos(ang) * dist, oy + math.sin(ang) * dist)
        state.orb_show_drag_bead = True
        state.orb_color = ORB_ACTIONS[idx].accent
    else:
        state.orb_menu_hover = -1
        state.orb_show_drag_bead = False


def export_single_png(out_path: Path, app_name: str | None, scale: float = 1.4,
                      orb_menu: bool = False, orb_hover: str | None = None) -> None:
    renderer = HoloPhoneRenderer()
    state = HoloState(t=2.4)
    if app_name and app_name.lower() != "home":
        idx = _find_app_index(app_name)
        if idx < 0:
            raise SystemExit(f"Unknown app '{app_name}'. Choose: home, " + ", ".join(a.id for a in APPS))
        state.open_app(idx)
        state.open_progress = 1.0
        state.window_switch_anim = 1.0
        state.orb_pulse = 0.0
        state.carousel_angle = state.snap_angle_for(idx)
        state.carousel_target = None
        state.orb_color = APPS[idx].accent
        state.radar_ping_t = 1.85
    if orb_menu:
        _apply_demo_orb_menu(state, orb_hover)
    w = int(round(CANVAS_W * scale))
    h = int(round(CANVAS_H * scale))
    img = _render_to_qimage(renderer, state, w, h)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(str(out_path))
    print(f"Saved {out_path} ({w}x{h})")


def export_showcase_png(out_path: Path) -> None:
    """Renders a crisp 3-panel showcase PNG: Orb 4-Button Menu, Pulse Data, Optics Gallery."""
    renderer = HoloPhoneRenderer()
    pw, ph = 420, 810
    gap = 28
    pad_x, pad_top, pad_bot = 36, 98, 42
    total_w = pad_x * 2 + pw * 3 + gap * 2
    total_h = pad_top + ph + pad_bot

    sheet = QImage(total_w, total_h, QImage.Format.Format_ARGB32_Premultiplied)
    p = QPainter(sheet)
    p.setRenderHint(QPainter.RenderHint.Antialiasing, True)
    p.setRenderHint(QPainter.RenderHint.TextAntialiasing, True)

    bg = QLinearGradient(0, 0, total_w, total_h)
    bg.setColorAt(0.0, QColor(3, 6, 13))
    bg.setColorAt(0.5, QColor(5, 12, 24))
    bg.setColorAt(1.0, QColor(2, 4, 10))
    p.fillRect(QRectF(0, 0, total_w, total_h), bg)

    # Top header banner
    f_hdr = renderer.fonts.make(renderer.fonts.disp, 26.0, QFont.Weight.Bold, 4.5)
    _draw_tracked_text(p, total_w * 0.5, 48.0, "P.A.I. OS  //  ANDROID HOLOGRAPHIC CONCEPT",
                       f_hdr, QColor(232, 248, 255), "center")
    f_sub = renderer.fonts.make(renderer.fonts.mono, 11.5, QFont.Weight.Normal, 2.2)
    _draw_tracked_text(p, total_w * 0.5, 72.0,
                       "HOLD & DRAG 4-BUTTON ORB  ·  3D ROTATING CAROUSEL  ·  GLASSMORPHIC WINDOWS",
                       f_sub, QColor(101, 232, 255, 210), "center")

    panels = [
        ("01  /  ORB 4-BUTTON DRAG MENU", "orb_menu", 2.35),
        ("02  /  PULSE TELEMETRY WINDOW", "pulse", 3.10),
        ("03  /  OPTICS GALLERY WINDOW", "optics", 3.85),
    ]
    for i, (caption, app_id, t_val) in enumerate(panels):
        st = HoloState(t=t_val, auto_orbit=False)
        if app_id == "orb_menu":
            st.carousel_angle = 0.08
            st.focus_idx = st.focus_nearest()
            _apply_demo_orb_menu(st, "pulse")
        elif app_id:
            idx = _find_app_index(app_id)
            st.open_app(idx)
            st.open_progress = 1.0
            st.window_switch_anim = 1.0
            st.orb_pulse = 0.0
            st.carousel_angle = st.snap_angle_for(idx)
            st.carousel_target = None
            st.orb_color = APPS[idx].accent
        else:
            st.carousel_angle = 0.08
            st.focus_idx = st.focus_nearest()
            st.orb_color = THEMES[0][1]

        x = pad_x + i * (pw + gap)
        p.save()
        p.translate(x, pad_top)
        renderer.render_canvas(p, st, float(pw), float(ph - 30), studio_bg=False)
        _draw_tracked_text(p, pw * 0.5, ph - 4.0, caption,
                           renderer.fonts.make(renderer.fonts.mono, 10.5, QFont.Weight.Medium, 1.8),
                           _rgba(st.orb_color, 0.9), "center")
        p.restore()

    p.end()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(str(out_path))
    print(f"Saved showcase {out_path} ({total_w}x{total_h})")


def _simulate_demo_timeline(state: HoloState, t: float) -> None:
    """Choreography: carousel spin → hold & drag orb 4-button menu → PULSE → OPTICS → home."""
    if t < 1.8:
        # Smooth carousel rotation on Home
        if state.open_target != 0.0:
            state.close_app()
        state.orb_pressing = False
        state.orb_show_drag_bead = False
        state.orb_menu_target = 0.0
        state.orb_menu_hover = -1
        state.auto_orbit = False
        state.carousel_target = None
        state.carousel_vel = 0.0
        state.carousel_angle = (t / 1.8) * (math.tau * 1.6 / len(APPS))
    elif t < 3.6:
        # Hold & drag inside the P.A.I. orb, sweeping Voice → Pulse
        state.orb_menu_target = 1.0
        state.orb_show_drag_bead = True
        u = _clamp((t - 2.15) / 0.9)
        ang = math.radians(_lerp(-90.0, 0.0, _ease_in_out_cubic(u)))
        dist = 70.0 * _ease_out_cubic(_clamp((t - 1.85) / 0.4))
        ox, oy = SCREEN_W * 0.5, 398.0
        state.orb_hit = (ox, oy, 98.0)
        state.update_orb_drag(QPointF(ox + math.cos(ang) * dist, oy + math.sin(ang) * dist))
    elif t < 6.0:
        # Release onto PULSE — sleek semi-transparent telemetry window emerges
        state.orb_show_drag_bead = False
        state.orb_menu_target = 0.0
        state.orb_menu_hover = -1
        if state.selected_idx != 0 or state.open_target < 0.5:
            state.open_app(0)
    elif t < 8.1:
        # Switch directly to OPTICS image viewer window
        if state.selected_idx != 1 or state.open_target < 0.5:
            state.open_app(1)
        state.gallery_idx = 0 if t < 7.0 else 4
    else:
        # Return gracefully to home orb & carousel
        if state.open_target > 0.5:
            state.close_app()
        state.carousel_target = state.snap_angle_for(0)


def export_gif(out_path: Path, duration: float = 9.0, fps: int = 18, scale: float = 0.85) -> None:
    from PIL import Image

    renderer = HoloPhoneRenderer()
    state = HoloState(auto_orbit=False)
    w = int(round(CANVAS_W * scale))
    h = int(round(CANVAS_H * scale))
    total_frames = max(1, int(round(duration * fps)))
    dt = 1.0 / fps
    frames: list[Image.Image] = []

    for fi in range(total_frames):
        _simulate_demo_timeline(state, fi * dt)
        state.advance(dt)
        arr = _qimage_to_rgb_array(_render_to_qimage(renderer, state, w, h))
        frames.append(Image.fromarray(arr, mode="RGB").quantize(colors=192, method=Image.Quantize.FASTOCTREE))

    out_path.parent.mkdir(parents=True, exist_ok=True)
    frames[0].save(
        str(out_path),
        save_all=True,
        append_images=frames[1:],
        duration=int(round(1000.0 / fps)),
        loop=0,
        optimize=True,
    )
    print(f"Saved GIF {out_path} ({w}x{h}, {total_frames} frames @ {fps} fps)")


def export_mp4(out_path: Path, duration: float = 9.0, fps: int = 30, scale: float = 1.2) -> None:
    import cv2

    renderer = HoloPhoneRenderer()
    state = HoloState(auto_orbit=False)
    w = int(round(CANVAS_W * scale)) // 2 * 2
    h = int(round(CANVAS_H * scale)) // 2 * 2
    total_frames = max(1, int(round(duration * fps)))
    dt = 1.0 / fps

    out_path.parent.mkdir(parents=True, exist_ok=True)
    fourcc = cv2.VideoWriter_fourcc(*"mp4v")
    writer = cv2.VideoWriter(str(out_path), fourcc, float(fps), (w, h))
    if not writer.isOpened():
        raise SystemExit(f"Failed to open MP4 VideoWriter for {out_path}")
    for fi in range(total_frames):
        _simulate_demo_timeline(state, fi * dt)
        state.advance(dt)
        rgb = _qimage_to_rgb_array(_render_to_qimage(renderer, state, w, h))
        writer.write(cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR))
    writer.release()
    print(f"Saved MP4 {out_path} ({w}x{h}, {total_frames} frames @ {fps} fps)")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="P.A.I. OS (Android) holographic phone visualizer")
    parser.add_argument("--app", help="Open specific app window (pulse, optics, comms, radar, vault, voice, os)")
    parser.add_argument("--orb-menu", action="store_true", help="Show expanded 4-button orb drag menu in --single export")
    parser.add_argument("--orb-hover", help="Highlight orb direction in --single --orb-menu (top, right, bottom, left)")
    parser.add_argument("--compact", action="store_true", help="Hide side keyboard-legend overlay")
    parser.add_argument("--preview", help="Export 3-panel showcase PNG headlessly")
    parser.add_argument("--single", help="Export a single phone frame PNG headlessly")
    parser.add_argument("--gif", help="Export animated demo GIF headlessly")
    parser.add_argument("--mp4", help="Export animated demo MP4 headlessly")
    parser.add_argument("--fps", type=int, default=0, help="Override export FPS (default: 18 GIF / 30 MP4)")
    parser.add_argument("--duration", type=float, default=9.6, help="Demo export duration in seconds")
    parser.add_argument("--scale", type=float, default=0.0, help="Override export resolution scale")
    args = parser.parse_args(argv)

    headless = bool(args.preview or args.single or args.gif or args.mp4)
    if headless and "QT_QPA_PLATFORM" not in os.environ:
        os.environ["QT_QPA_PLATFORM"] = "offscreen"

    app = QApplication(sys.argv if argv is None else [sys.argv[0], *argv])
    _ensure_system_fonts()

    if headless:
        if args.preview:
            export_showcase_png(Path(args.preview))
        if args.single:
            export_single_png(Path(args.single), args.app, args.scale or 1.4,
                              orb_menu=args.orb_menu, orb_hover=args.orb_hover)
        if args.gif:
            export_gif(Path(args.gif), args.duration, args.fps or 18, args.scale or 0.85)
        if args.mp4:
            export_mp4(Path(args.mp4), args.duration, args.fps or 30, args.scale or 1.2)
        return 0

    win = HoloPhoneWindow(initial_app=args.app, compact=args.compact)
    win.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())
