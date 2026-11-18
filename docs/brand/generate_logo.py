"""
Single source of truth for the Sylph logo.

The crimson Y (and the curl / sparkles) are read from SylphLogoPaths.kt. The wind
serpent — a tapered, shaded ribbon with a dragon head, horns, mane and whiskers — is
designed here, because a tapered body cannot be expressed as one SVG stroke.

Outputs (run from the repo root:  python docs/brand/generate_logo.py ):
  docs/brand/sylph-logo.svg            round badge logo
  docs/brand/sylph-icon-square.svg     full-bleed square (Play Store / marketing)
  core/designsystem/.../logo/SylphSerpentGeometry.kt   data for the animated Compose logo
  core/designsystem/src/main/res/drawable/sylph_*.xml  splash icon, monochrome icon, badge
  app/src/main/res/drawable/ic_launcher_{foreground,background}.xml
"""
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LOGO_KT_DIR = ROOT / "core/designsystem/src/main/kotlin/com/msy/sylph/core/designsystem/logo"
PATHS_KT = LOGO_KT_DIR / "SylphLogoPaths.kt"
GEOMETRY_KT = LOGO_KT_DIR / "SylphSerpentGeometry.kt"
DS_DRAWABLE = ROOT / "core/designsystem/src/main/res/drawable"
APP_DRAWABLE = ROOT / "app/src/main/res/drawable"
BRAND = ROOT / "docs/brand"

P = dict(re.findall(r'const val (\w+) = "([^"]+)"', PATHS_KT.read_text(encoding="utf-8")))

# ----------------------------------------------------------------------------------------
# Brand colours (keep in sync with LogoColors.Brand)
# ----------------------------------------------------------------------------------------
C = dict(
    badge_inner="#232C3D", badge_outer="#141824",
    y_top="#F0456A", y_bottom="#B3173A", y_shade="#8E0F30",
    s_head="#5FF0DC", s_mid="#2FB7C8", s_tail="#2F6FD8",
    eye="#E9FFFB", sparkle="#A8FFF3",
)

# ----------------------------------------------------------------------------------------
# Geometry helpers
# ----------------------------------------------------------------------------------------

def cubic(p0, p1, p2, p3, t):
    u = 1 - t
    return (
        u**3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t**3 * p3[0],
        u**3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t**3 * p3[1],
    )


def sample_chain(segments, n):
    """Evenly spaced (by arc length) points + unit tangents along a chain of cubics."""
    dense = []
    for seg in segments:
        for i in range(400):
            dense.append(cubic(*seg, i / 400))
    dense.append(segments[-1][3])
    acc = [0.0]
    for a, b in zip(dense, dense[1:]):
        acc.append(acc[-1] + math.dist(a, b))
    total = acc[-1]
    pts, j = [], 0
    for k in range(n):
        target = total * k / (n - 1)
        while j < len(acc) - 2 and acc[j + 1] < target:
            j += 1
        span = acc[j + 1] - acc[j] or 1
        f = (target - acc[j]) / span
        a, b = dense[j], dense[j + 1]
        pts.append((a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f))
    tangents = []
    for k in range(n):
        a = pts[max(k - 1, 0)]
        b = pts[min(k + 1, n - 1)]
        d = math.dist(a, b) or 1
        tangents.append(((b[0] - a[0]) / d, (b[1] - a[1]) / d))
    return pts, tangents, total


def smoothstep(e0, e1, x):
    t = min(max((x - e0) / (e1 - e0), 0.0), 1.0)
    return t * t * (3 - 2 * t)


def ribbon(segments, width_fn, n, offset_fn=lambda s, w: 0.0):
    """Left/right outline of a variable-width ribbon around a centreline."""
    pts, tans, _ = sample_chain(segments, n)
    left, right, centre, half = [], [], [], []
    for k, ((x, y), (tx, ty)) in enumerate(zip(pts, tans)):
        s = k / (n - 1)
        w = width_fn(s)
        nx, ny = -ty, tx
        off = offset_fn(s, w)
        cx, cy = x + nx * off, y + ny * off
        left.append((cx + nx * w / 2, cy + ny * w / 2))
        right.append((cx - nx * w / 2, cy - ny * w / 2))
        centre.append((cx, cy))
        half.append(w / 2)
    return left, right, centre, half


def fmt(v):
    s = f"{v:.1f}"
    return s[:-2] if s.endswith(".0") else s


def polygon_d(left, right):
    pts = left + right[::-1]
    return "M" + " L".join(f"{fmt(x)},{fmt(y)}" for x, y in pts) + " Z"


def taper(segments, w0, n=40, w1=0.0, power=1.0):
    l, r, _, _ = ribbon(segments, lambda s: max(w0 + (w1 - w0) * s**power, 0.15), n)
    return polygon_d(l, r)


class Frame:
    """Local head frame: x forward (snout), y toward the jaw."""

    def __init__(self, origin, angle_deg, sx=1.0, sy=1.0):
        self.o = origin
        self.sx, self.sy = sx, sy
        a = math.radians(angle_deg)
        self.c, self.s = math.cos(a), math.sin(a)

    def pt(self, x, y):
        x, y = x * self.sx, y * self.sy
        return (self.o[0] + x * self.c - y * self.s, self.o[1] + x * self.s + y * self.c)

    def path(self, d):
        """Transforms an absolute M/L/C/Z path written in local coordinates."""
        out = []
        for cmd, args in re.findall(r"([MLCZ])([^MLCZ]*)", d):
            nums = [float(v) for v in re.findall(r"-?\d+(?:\.\d+)?", args)]
            pts = [self.pt(nums[i], nums[i + 1]) for i in range(0, len(nums), 2)]
            out.append(cmd + " ".join(f"{fmt(x)},{fmt(y)}" for x, y in pts))
        return " ".join(out)

    def seg(self, *local_pts):
        return tuple(self.pt(*p) for p in local_pts)


# ----------------------------------------------------------------------------------------
# The wind serpent
# ----------------------------------------------------------------------------------------
# Centreline, head (neck) -> tail tip. It arcs over the Y's arms, dives behind the stem
# (the Y_WEAVE overlay hides it there), sweeps round the foot of the stem and ends in a
# spiralling gust.
BODY = [
    ((346, 212), (320, 212), (292, 180), (248, 184)),
    ((248, 184), (206, 188), (178, 222), (186, 262)),
    ((186, 262), (194, 306), (300, 318), (318, 368)),
    ((318, 368), (336, 420), (270, 452), (206, 440)),
    ((206, 440), (160, 431), (120, 404), (116, 368)),
    ((116, 368), (113, 338), (138, 322), (155, 335)),
    ((155, 335), (167, 345), (160, 362), (146, 359)),
]
SAMPLES = 180


def body_width(s):
    if s <= 0.42:
        return 24 + 16 * smoothstep(0.0, 0.28, s)
    u = min((s - 0.42) / 0.58, 1.0)
    return max(40 * (1 - u) ** 1.35, 0.6)


def glint_width(s):
    """Thin sheen along the lit flank of the body."""
    return body_width(s) * 0.26 * smoothstep(0.02, 0.10, s) * (1 - smoothstep(0.62, 0.80, s))


BODY_L, BODY_R, BODY_C, BODY_H = ribbon(BODY, body_width, SAMPLES)
GLINT_L, GLINT_R, _, _ = ribbon(BODY, glint_width, SAMPLES, offset_fn=lambda s, w: body_width(s) * 0.22)

# Head frame: anchored on the neck, looking along the reversed start tangent, tilted up.
_neck = BODY[0][0]
_dir = (BODY[0][0][0] - BODY[0][1][0], BODY[0][0][1] - BODY[0][1][1])
HEAD_FRAME = Frame(_neck, math.degrees(math.atan2(_dir[1], _dir[0])) - 8, sx=1.08, sy=1.22)
F = HEAD_FRAME

HEAD = F.path(
    "M-24,-10 C0,-12 20,-25 36,-25 C46,-25 52,-19 62,-16 C74,-13 86,-11 96,-6 "
    "C102,-3 103,3 97,5 C88,8 76,9 66,11 C58,13 50,17 42,19 C28,21 6,17 -24,10 Z"
)
# Underside of the jaw, a shade darker for volume.
JAW = F.path("M97,5 C88,8 76,9 66,11 C58,13 50,17 42,19 C28,21 6,17 -24,10 C10,12 40,11 60,8 C76,7 88,6 97,5 Z")
MOUTH = F.path("M98,3 C86,6 72,8 54,10")
EYE = F.path("M33,-11 C38,-18 49,-18 55,-12 C49,-7 40,-6 33,-11 Z")
PUPIL = F.path("M45,-16 C47.5,-14 47.5,-9 45,-7 C42.5,-9 42.5,-14 45,-16 Z")
BROW = taper([F.seg((30, -22), (40, -27), (52, -24), (60, -18))], 4.0, 20, 0.6)
NOSTRIL = F.path("M86,-8 C89,-9 91,-7 90,-5 C88,-4 86,-5 86,-8 Z")
HORN_1 = taper([F.seg((28, -20), (18, -42), (0, -54), (-26, -58))], 10, 40, 0.4, 0.8)
HORN_2 = taper([F.seg((42, -22), (38, -46), (26, -60), (6, -70))], 8, 40, 0.4, 0.8)
MANE_1 = taper([F.seg((4, -20), (-10, -44), (-40, -56), (-76, -50))], 8, 40, 0.3, 0.9)
MANE_2 = taper([F.seg((12, -16), (-2, -34), (-28, -42), (-58, -36))], 6, 40, 0.3, 0.9)
WHISKER_1 = taper([F.seg((92, 6), (80, 30), (52, 44), (20, 40))], 4.5, 40)
WHISKER_2 = taper([F.seg((88, -9), (98, -30), (120, -40), (142, -34))], 3.5, 40)

MOUTH_WIDTH = 2.4
LAYERS_BACK = ["MANE_1", "MANE_2", "HORN_1", "HORN_2"]  # drawn behind the head

PARTS = dict(
    HEAD=HEAD, JAW=JAW, MOUTH=MOUTH, EYE=EYE, PUPIL=PUPIL, BROW=BROW, NOSTRIL=NOSTRIL,
    HORN_1=HORN_1, HORN_2=HORN_2, MANE_1=MANE_1, MANE_2=MANE_2,
    WHISKER_1=WHISKER_1, WHISKER_2=WHISKER_2,
)
BODY_D = polygon_d(BODY_L, BODY_R)


# --- Weave: where the body's middle crosses the Y stem, redraw that part of the Y on top.
# The overlay is (lower Y) ∩ (body ribbon widened by a margin), so every edge of it lies
# outside the serpent and no seam is visible.
def clip(subject, clip_poly):
    """Sutherland–Hodgman; clip_poly must be convex and clockwise in screen space."""
    def inside(p, a, b):
        return (b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0]) >= 0

    def cross_pt(p, q, a, b):
        x1, y1, x2, y2, x3, y3, x4, y4 = *p, *q, *a, *b
        den = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
        t = ((x1 - x3) * (y3 - y4) - (y1 - y3) * (x3 - x4)) / den
        return (x1 + t * (x2 - x1), y1 + t * (y2 - y1))

    out = subject
    for i in range(len(clip_poly)):
        a, b = clip_poly[i], clip_poly[(i + 1) % len(clip_poly)]
        inp, out = out, []
        for j in range(len(inp)):
            p, q = inp[j], inp[(j + 1) % len(inp)]
            if inside(q, a, b):
                if not inside(p, a, b):
                    out.append(cross_pt(p, q, a, b))
                out.append(q)
            elif inside(p, a, b):
                out.append(cross_pt(p, q, a, b))
    return out


def in_convex(p, poly):
    return len(clip([p, (p[0] + 0.01, p[1]), (p[0], p[1] + 0.01)], poly)) > 0


# Lower part of the Y (below the crotch) is convex; same for the shaded half.
Y_LOWER = [(185.1, 237), (326.9, 237), (282, 318), (282, 420), (230, 404), (230, 318)]
Y_SHADE_LOWER = [(200.1, 237), (256, 237), (256, 412), (230, 404), (230, 318)]

_wide_l, _wide_r, _, _ = ribbon(BODY, lambda s: body_width(s) + 14, SAMPLES)
_inside = [k for k, c in enumerate(BODY_C) if in_convex(c, Y_LOWER) and 0.3 < k / SAMPLES < 0.6]
_k0, _k1 = max(min(_inside) - 12, 0), min(max(_inside) + 12, SAMPLES - 1)
_band = _wide_l[_k0:_k1 + 1] + _wide_r[_k0:_k1 + 1][::-1]


def poly_d(pts):
    return "M" + " L".join(f"{fmt(x)},{fmt(y)}" for x, y in pts) + " Z"


WEAVE_D = poly_d(clip(_band, Y_LOWER))
WEAVE_SHADE_D = poly_d(clip(_band, Y_SHADE_LOWER))
GLINT_D = polygon_d(GLINT_L, GLINT_R)

SPARKLES = [(150, 190, 10), (420, 330, 8), (392, 410, 6), (300, 152, 6), (146, 300, 5)]
SPARKLE_D = " ".join(
    f"M{x},{y - r} Q{x},{y} {x + r},{y} Q{x},{y} {x},{y + r} Q{x},{y} {x - r},{y} Q{x},{y} {x},{y - r} Z"
    for x, y, r in SPARKLES
)

# ----------------------------------------------------------------------------------------
# SVG
# ----------------------------------------------------------------------------------------

def svg_mark():
    return f"""
  <!-- Y -->
  <path fill="url(#y)" d="{P['Y_BODY']}"/>
  <path fill="{C['y_shade']}" fill-opacity="0.55" d="{P['Y_SHADE']}"/>

  <!-- serpent: mane + horns behind, then body, sheen -->
  <g fill="url(#serpent)">
    <path fill-opacity="0.95" d="{MANE_1}"/>
    <path fill-opacity="0.7" d="{MANE_2}"/>
  </g>
  <path fill="{C['s_mid']}" d="{HORN_1}"/>
  <path fill="{C['s_head']}" d="{HORN_2}"/>
  <path fill="url(#serpent)" d="{BODY_D}"/>
  <path fill="{C['sparkle']}" fill-opacity="0.45" d="{GLINT_D}"/>

  <!-- weave: the Y stem passes in front of the serpent's middle crossing -->
  <path fill="url(#y)" d="{WEAVE_D}"/>
  <path fill="{C['y_shade']}" fill-opacity="0.55" d="{WEAVE_SHADE_D}"/>

  <!-- head -->
  <path fill="url(#serpent)" d="{HEAD}"/>
  <path fill="{C['s_mid']}" fill-opacity="0.55" d="{JAW}"/>
  <path fill="none" stroke="{C['s_tail']}" stroke-opacity="0.45" stroke-width="{MOUTH_WIDTH}" stroke-linecap="round" d="{MOUTH}"/>
  <path fill="{C['s_mid']}" d="{BROW}"/>
  <path fill="{C['s_mid']}" d="{NOSTRIL}"/>
  <path fill="{C['eye']}" d="{EYE}"/>
  <path fill="{C['s_tail']}" d="{PUPIL}"/>
  <path fill="{C['s_head']}" fill-opacity="0.85" d="{WHISKER_1}"/>
  <path fill="{C['s_head']}" fill-opacity="0.7" d="{WHISKER_2}"/>

  <!-- wind curl + sparkles -->
  <path fill="none" stroke="{C['s_head']}" stroke-opacity="0.6" stroke-width="6" stroke-linecap="round" d="{P['CURL']}"/>
  <path fill="{C['sparkle']}" d="{SPARKLE_D}"/>
"""


def svg_defs(badge_r="60%", badge_cy="42%"):
    return f"""  <defs>
    <radialGradient id="badge" cx="50%" cy="{badge_cy}" r="{badge_r}">
      <stop offset="0" stop-color="{C['badge_inner']}"/>
      <stop offset="1" stop-color="{C['badge_outer']}"/>
    </radialGradient>
    <linearGradient id="y" x1="116" y1="112" x2="282" y2="420" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="{C['y_top']}"/>
      <stop offset="1" stop-color="{C['y_bottom']}"/>
    </linearGradient>
    <linearGradient id="serpent" x1="432" y1="190" x2="120" y2="440" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="{C['s_head']}"/>
      <stop offset="0.55" stop-color="{C['s_mid']}"/>
      <stop offset="1" stop-color="{C['s_tail']}"/>
    </linearGradient>
  </defs>"""


SVG_HEAD = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" width="512" height="512">\n' \
           '  <!-- GENERATED by docs/brand/generate_logo.py. Edit the script, not this file. -->\n'

MARK_CX, MARK_CY = 286.0, 280.0  # optical centre of the mark, for launcher placement


def write(path: Path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")
    print("wrote", path.relative_to(ROOT))


def write_svgs():
    write(BRAND / "sylph-logo.svg",
          SVG_HEAD + svg_defs() + '\n  <circle cx="256" cy="256" r="248" fill="url(#badge)"/>' + svg_mark() + "</svg>\n")
    k = 512 / 108 * 0.145
    write(BRAND / "sylph-icon-square.svg",
          SVG_HEAD + svg_defs("70%", "41%") + '\n  <rect width="512" height="512" fill="url(#badge)"/>\n'
          + f'  <g transform="translate({256 - MARK_CX * k:.2f} {256 - MARK_CY * k:.2f}) scale({k:.4f})">'
          + svg_mark() + "  </g>\n</svg>\n")


# ----------------------------------------------------------------------------------------
# Kotlin geometry for the animated Compose logo
# ----------------------------------------------------------------------------------------

def floats(points):
    vals = ", ".join(f"{fmt(v)}f" for xy in points for v in xy)
    return f"floatArrayOf({vals})"


def write_kotlin():
    consts = "\n".join(f'    const val {k} = "{v}"' for k, v in [
        *PARTS.items(), ("WEAVE", WEAVE_D), ("WEAVE_SHADE", WEAVE_SHADE_D), ("SPARKLES", SPARKLE_D),
    ])
    write(GEOMETRY_KT, f"""// GENERATED by docs/brand/generate_logo.py. Do not edit by hand.
@file:Suppress("ktlint", "MaxLineLength")

package com.msy.sylph.core.designsystem.logo

/** Wind-serpent geometry in the 512×512 logo viewport. */
internal object SylphSerpentGeometry {{
    /** Number of samples along the body, head (index 0) to tail tip. */
    const val SAMPLES = {SAMPLES}
    const val MOUTH_WIDTH = {MOUTH_WIDTH}f

    /** Interleaved x,y outline points of the tapered body. */
    val bodyLeft = {floats(BODY_L)}
    val bodyRight = {floats(BODY_R)}
    val bodyCenter = {floats(BODY_C)}
    val bodyHalfWidth = floatArrayOf({", ".join(f"{fmt(h)}f" for h in BODY_H)})

    /** Sheen along the lit flank. */
    val glintLeft = {floats(GLINT_L)}
    val glintRight = {floats(GLINT_R)}

{consts}
}}
""")


# ----------------------------------------------------------------------------------------
# Android vector drawables
# ----------------------------------------------------------------------------------------
VD_HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!-- GENERATED by docs/brand/generate_logo.py. Do not edit by hand. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="{size}dp" android:height="{size}dp"
    android:viewportWidth="{vp}" android:viewportHeight="{vp}">
"""


def argb(hex_rgb):
    return "#FF" + hex_rgb.lstrip("#")


def vd_gradient(attrs, stops):
    items = "".join(f'\n                <item android:offset="{o}" android:color="{argb(c)}"/>' for o, c in stops)
    return ('\n        <aapt:attr name="android:{attr}">'
            f"\n            <gradient {attrs}>{items}\n            </gradient>\n        </aapt:attr>")


Y_GRAD = vd_gradient('android:type="linear" android:startX="116" android:startY="112" android:endX="282" android:endY="420"',
                     [(0, C["y_top"]), (1, C["y_bottom"])])
S_GRAD = vd_gradient('android:type="linear" android:startX="432" android:startY="190" android:endX="120" android:endY="440"',
                     [(0, C["s_head"]), (0.55, C["s_mid"]), (1, C["s_tail"])])


def badge_grad(cx, cy, r):
    return vd_gradient(f'android:type="radial" android:centerX="{cx}" android:centerY="{cy}" android:gradientRadius="{r}"',
                       [(0, C["badge_inner"]), (1, C["badge_outer"])])


def vfill(d, color=None, grad=None, alpha=None):
    a = f' android:fillAlpha="{alpha}"' if alpha is not None else ""
    if grad:
        return f'    <path android:pathData="{d}"{a}>{grad.replace("{attr}", "fillColor")}\n    </path>\n'
    return f'    <path android:pathData="{d}" android:fillColor="{color}"{a}/>\n'


def vstroke(d, width, color, alpha=None):
    a = f' android:strokeAlpha="{alpha}"' if alpha is not None else ""
    return (f'    <path android:pathData="{d}" android:strokeWidth="{width}" android:strokeColor="{color}" '
            f'android:strokeLineCap="round" android:strokeLineJoin="round"{a}/>\n')


def vd_mark(color=True):
    """color=False: single-colour silhouette for the monochrome (themed) launcher icon."""
    if not color:
        w = "#FFFFFFFF"
        out = vfill(P["Y_BODY"], w, alpha=0.5)
        for k in ("MANE_1", "MANE_2", "HORN_1", "HORN_2"):
            out += vfill(PARTS[k], w)
        out += vfill(BODY_D, w) + vfill(WEAVE_D, w, alpha=0.5) + vfill(HEAD, w)
        out += vfill(WHISKER_1, w) + vfill(WHISKER_2, w)
        return out
    out = vfill(P["Y_BODY"], grad=Y_GRAD) + vfill(P["Y_SHADE"], argb(C["y_shade"]), alpha=0.55)
    out += vfill(MANE_1, grad=S_GRAD, alpha=0.95) + vfill(MANE_2, grad=S_GRAD, alpha=0.7)
    out += vfill(HORN_1, argb(C["s_mid"])) + vfill(HORN_2, argb(C["s_head"]))
    out += vfill(BODY_D, grad=S_GRAD) + vfill(GLINT_D, argb(C["sparkle"]), alpha=0.45)
    out += vfill(WEAVE_D, grad=Y_GRAD) + vfill(WEAVE_SHADE_D, argb(C["y_shade"]), alpha=0.55)
    out += vfill(HEAD, grad=S_GRAD) + vfill(JAW, argb(C["s_mid"]), alpha=0.55)
    out += vstroke(MOUTH, MOUTH_WIDTH, argb(C["s_tail"]), alpha=0.45)
    out += vfill(BROW, argb(C["s_mid"])) + vfill(NOSTRIL, argb(C["s_mid"]))
    out += vfill(EYE, argb(C["eye"])) + vfill(PUPIL, argb(C["s_tail"]))
    out += vfill(WHISKER_1, argb(C["s_head"]), alpha=0.85) + vfill(WHISKER_2, argb(C["s_head"]), alpha=0.7)
    out += vstroke(P["CURL"], 6, argb(C["s_head"]), alpha=0.6) + vfill(SPARKLE_D, argb(C["sparkle"]))
    return out


def vd_group(scale, body, cx=256.0, cy=256.0):
    tx, ty = round(54 - cx * scale, 3), round(54 - cy * scale, 3)
    inner = "".join("    " + line + "\n" for line in body.rstrip("\n").split("\n"))
    return (f'    <group android:scaleX="{scale}" android:scaleY="{scale}" '
            f'android:translateX="{tx}" android:translateY="{ty}">\n{inner}    </group>\n')


def write_vd(path, size, vp, body):
    write(path, VD_HEADER.format(size=size, vp=vp) + body + "</vector>\n")


def write_drawables():
    # System splash: Android 12 keeps icon content inside a 72/108 circle.
    write_vd(DS_DRAWABLE / "sylph_splash_icon.xml", 108, 108, vd_group(0.155, vd_mark(), MARK_CX, MARK_CY))
    write_vd(DS_DRAWABLE / "sylph_logo_monochrome.xml", 108, 108, vd_group(0.145, vd_mark(False), MARK_CX, MARK_CY))
    write_vd(DS_DRAWABLE / "sylph_logo_badge.xml", 512, 512,
             vfill("M256,8 a248,248 0 1,0 0.01,0 Z", grad=badge_grad(256, 215, 307)) + vd_mark())
    write_vd(APP_DRAWABLE / "ic_launcher_foreground.xml", 108, 108, vd_group(0.145, vd_mark(), MARK_CX, MARK_CY))
    write_vd(APP_DRAWABLE / "ic_launcher_background.xml", 108, 108,
             vfill("M0,0h108v108h-108z", grad=badge_grad(54, 44, 76)))


if __name__ == "__main__":
    write_svgs()
    if "--svg-only" in sys.argv:
        sys.exit(0)
    write_kotlin()
    write_drawables()
