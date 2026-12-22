"""Paints the skin of the Mental Dragon of a Visionary's Awe (plan §6.6, docs/pathways/visionary-rework-plan.md).

Run from the repo root: python tools/visionary/mind_dragon.py
Writes three textures of one layout into textures/entity/:
  visionary_mental_dragon.png        the hide: scales, belly, head, horn, membrane
  visionary_mental_dragon_signs.png  what glows: the signs on the hide, the eyes, the eyes' halo
  visionary_mental_dragon_mask.png   when each pixel appears as the dragon forms (alpha, 1..255): a whole scale at a
                                     time on the hide, in blots elsewhere

There is no model file: the body is one unbroken mesh built every frame by client/render/DragonBody. Its regions there
(DragonBody.Skin) and here (REGIONS) are the same rectangles. In a region the horizontal runs round the part, from the
middle of the belly (left) to the ridge of the back (right), both flanks alike; the vertical runs along it.
"""
import math
import os
import random

import numpy as np
from PIL import Image

OUT = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above", "textures", "entity")
SIZE = 512
rng = random.Random(7)
noise_rng = np.random.default_rng(3)

# (x, y, width, height)
REGIONS = {
    "body": (0, 0, 128, 512),     # head end at the top, tail tip at the bottom
    "head": (128, 0, 128, 128),   # neck at the top, snout at the bottom
    "leg": (128, 128, 128, 128),
    "horn": (128, 256, 64, 64),
    "claw": (192, 256, 32, 32),
    "tooth": (224, 256, 32, 32),
    "arm": (128, 320, 128, 128),
    "membrane": (256, 0, 256, 256),
    "jaw": (256, 256, 128, 128),
    "eye": (384, 256, 32, 32),
    "halo": (416, 256, 64, 64),
}

hide = np.zeros((SIZE, SIZE, 4), np.float64)
signs = np.zeros((SIZE, SIZE, 4), np.float64)
mask = np.zeros((SIZE, SIZE), np.float64)


def smooth(w, h, cell):
    """Smooth noise 0..1, [cell] pixels a wave."""
    gw, gh = w // cell + 3, h // cell + 3
    g = noise_rng.random((gh, gw))
    y, x = np.mgrid[0:h, 0:w] / cell
    yi, xi = y.astype(int), x.astype(int)
    fy, fx = y - yi, x - xi
    fy, fx = fy * fy * (3 - 2 * fy), fx * fx * (3 - 2 * fx)
    top = g[yi, xi] * (1 - fx) + g[yi, xi + 1] * fx
    low = g[yi + 1, xi] * (1 - fx) + g[yi + 1, xi + 1] * fx
    return top * (1 - fy) + low * fy


def mix(a, b, t):
    return tuple(a[i] + (b[i] - a[i]) * t for i in range(3))


IVORY = (236, 232, 222)
PALE = (224, 229, 238)
STEEL = (186, 194, 211)
DEEP = (134, 143, 170)
CREASE = (52, 58, 78)


def put(name, x, y, rgb, a=255):
    rx, ry, rw, rh = REGIONS[name]
    if 0 <= x < rw and 0 <= y < rh:
        hide[ry + y, rx + x] = (*rgb, a)


def scale_shape(name, cx, cy, w, h, tone, threshold):
    """One overlapping scale: its tip towards the tail, lit along the middle, dark in the crease round its tip."""
    rx, ry, rw, rh = REGIONS[name]
    for y in range(int(cy), int(cy + h) + 1):
        t = (y - cy) / h  # 0 at the root, 1 at the tip
        half = w / 2 * math.sqrt(max(0.0, 1 - max(0.0, t - 0.35) ** 2 / 0.43))
        for x in range(int(cx - half), int(cx + half) + 1):
            if not (0 <= x < rw and 0 <= y < rh):
                continue
            d = abs(x + 0.5 - cx) / max(half, 0.5)
            edge = max(d, t)
            if edge > 0.93:
                rgb = mix(CREASE, tone, 0.22)
            else:
                light = 0.74 + 0.30 * t - 0.16 * d * d + (0.09 if 0.72 < edge <= 0.93 and x < cx else 0)
                rgb = tuple(c * light for c in tone)
            hide[ry + y, rx + x] = (*rgb, 255)
            mask[ry + y, rx + x] = threshold


def scales(name, u0, u1, w, h, tone_at, y0=0, y1=None):
    """Rows of scales from the tail end up, so that each row lies over the roots of the one behind it."""
    _, _, rw, rh = REGIONS[name]
    y1 = rh if y1 is None else y1
    row, y = 0, y1
    while y > y0 - 2 * h:
        x = u0 * rw + (w / 2 if row % 2 else 0)
        while x <= u1 * rw + w / 2:
            tone = tone_at(x / rw, y / rh)
            k = 0.94 + 0.12 * rng.random()
            scale_shape(name, x, y, w * 1.12, h * 1.75, tuple(c * k for c in tone), 0.05 + 0.9 * rng.random())
            x += w
        y -= h
        row += 1


def blots(name, cell=5):
    x, y, w, h = REGIONS[name]
    n = smooth(w, h, cell)
    n = (n - n.min()) / (n.max() - n.min())
    mask[y:y + h, x:x + w] = 0.05 + 0.9 * n


for region in REGIONS:
    blots(region)

# ── the body: belly plates, flank scales, broad plates down the back ─────────
flank_patch = smooth(128, 512, 22)


def flank(u, v):
    patch = flank_patch[min(511, max(0, int(v * 512))), min(127, max(0, int(u * 128)))]
    t = min(1.0, max(0.0, (u - 0.25) / 0.6))
    tone = mix(PALE, STEEL, t ** 1.5)
    return mix(tone, DEEP, 0.55 * t * max(0.0, patch - 0.45) * 2)


scales("body", 0.24, 0.84, 9, 7, flank)
scales("body", 0.86, 1.0, 14, 12, lambda u, v: mix(STEEL, DEEP, 0.35 + 0.4 * (flank_patch[min(511, max(0, int(v * 512))), 120] - 0.5)))


def belly(name, share, step, x_scale=1.0):
    """Broad ivory plates across the middle of the belly, each lying over the next."""
    rx, ry, rw, rh = REGIONS[name]
    for y in range(rh):
        t = (y % step) / step
        plate_mask = 0.05 + 0.9 * random.Random(y // step * 31 + 5).random()
        for x in range(int(share * rw)):
            u = x / (share * rw)
            bow = (y + int(3 * u * u)) % step / step
            tone = mix(IVORY, PALE, u)
            k = 0.97 - 0.30 * bow ** 2 - 0.10 * u * u
            rgb = tuple(c * k for c in tone)
            if (y + int(3 * u * u)) % step == step - 1:
                rgb = mix(CREASE, tone, 0.3)
            if u > 0.95:
                rgb = mix(CREASE, tone, 0.35)
            hide[ry + y, rx + x] = (*rgb, 255)
            mask[ry + y, rx + x] = plate_mask


belly("body", 0.23, 9)

# ── the legs ─────────────────────────────────────────────────────────────────
scales("leg", 0.0, 1.0, 9, 7, lambda u, v: mix(mix(PALE, STEEL, 0.25 + 0.55 * u), DEEP, 0.35 * v))

# ── the head: small scales, heavier plates over the crown, the palate under it ─
scales("head", 0.0, 1.0, 7, 5.5, lambda u, v: mix(mix(PALE, STEEL, min(1, 1.1 * max(0, u - 0.25))), IVORY, 0.35 * v))
scales("head", 0.80, 1.0, 11, 9, lambda u, v: mix(STEEL, DEEP, 0.55 - 0.4 * v))
hx, hy, hw, hh = REGIONS["head"]
for y in range(hh):
    v = y / hh
    for x in range(hw):
        u = x / hw
        if u < 0.24 and v > 0.30:  # the palate, ridged across
            k = 0.75 + 0.25 * ((y // 3) % 2)
            hide[hy + y, hx + x] = (58 * k, 50 * k, 74 * k, 255)
        elif 0.24 <= u < 0.29 and v > 0.30:  # the lip
            hide[hy + y, hx + x] = (*mix(CREASE, STEEL, 0.4), 255)
        # The nostril: a dark slit near the tip.
        if 0.60 < u < 0.74 and 0.86 < v < 0.93 and (u - 0.67) ** 2 / 0.0045 + (v - 0.895) ** 2 / 0.0011 < 1:
            hide[hy + y, hx + x] = (26, 26, 38, 255)
        # Shadow round the eye.
        d = math.hypot((u - 0.66) / 0.17, (v - 0.56) / 0.12)
        if d < 1:
            hide[hy + y, hx + x, :3] *= 0.16 + 0.84 * d * d

# ── the lower jaw: chin plates below, tongue and dark flesh above ─────────────
scales("jaw", 0.0, 0.62, 8, 6, lambda u, v: mix(IVORY, PALE, u))
jx, jy, jw, jh = REGIONS["jaw"]
for y in range(jh):
    for x in range(int(0.60 * jw), jw):
        u = x / jw
        if u < 0.66:
            rgb = mix(CREASE, STEEL, 0.4)
        elif u < 0.84:
            rgb = (52, 44, 66)
        else:  # the tongue, a groove down its middle
            k = 1.0 - 0.35 * (u > 0.97) - 0.12 * ((y // 4) % 2)
            rgb = (96 * k, 74 * k, 104 * k)
        hide[jy + y, jx + x] = (*rgb, 255)

# ── horn, claw, tooth: base at the top, point at the bottom ───────────────────
for name, base, tip, rings in (("horn", (92, 96, 112), (232, 230, 222), 5), ("claw", (150, 154, 166), (34, 36, 48), 0),
                               ("tooth", (238, 232, 214), (255, 255, 250), 0)):
    x0, y0, w, h = REGIONS[name]
    grain = smooth(w, h, 4)
    for y in range(h):
        for x in range(w):
            rgb = mix(base, tip, (y / h) ** 1.2)
            k = 0.92 + 0.14 * grain[y, x]
            if rings and y % rings == 0 and y < h * 0.8:
                k *= 0.72
            hide[y0 + y, x0 + x] = (*[c * k for c in rgb], 255)

# ── the wing: scaled arm, veined membrane ────────────────────────────────────
scales("arm", 0.0, 1.0, 10, 7, lambda u, v: mix(STEEL, DEEP, 0.15 + 0.35 * u))
mx, my, mw, mh = REGIONS["membrane"]
cloth, fine = smooth(mw, mh, 34), smooth(mw, mh, 6)
for y in range(mh):
    v = y / mh  # along the finger, from the wrist to the trailing edge
    for x in range(mw):
        u = x / mw  # across, from one finger to the next
        rgb = mix((226, 230, 240), (170, 178, 204), 0.25 + 0.75 * v)
        k = 0.90 + 0.18 * (cloth[y, x] - 0.5) + 0.08 * (fine[y, x] - 0.5)
        k -= 0.20 * max(0.0, 1 - min(u, 1 - u) / 0.10)  # darker where it is drawn over the bone
        hide[my + y, mx + x] = (*[c * k for c in rgb], 255)


def vein(x, y, dx, dy, length, width):
    """A vein wandering down the membrane, forking as it goes."""
    for step in range(int(length)):
        for ox in range(-int(width), int(width) + 1):
            px, py = int(x) + ox, int(y)
            if 0 <= px < mw and 0 <= py < mh:
                hide[my + py, mx + px, :3] = hide[my + py, mx + px, :3] * 0.80 + np.array((84, 92, 122)) * 0.20
        x, y = x + dx, y + dy
        dx = max(-0.7, min(0.7, dx + rng.uniform(-0.10, 0.10)))
        if step > 14 and rng.random() < 0.035 and length - step > 20:
            vein(x, y, dx + rng.choice((-0.5, 0.5)), dy, (length - step) * 0.6, max(0, width - 1))


for start in (20, 62, 104, 150, 196, 238):
    vein(start, 0, rng.uniform(-0.2, 0.2), 1.0, mh, 1)

# ── the signs: strokes of the pathway's pale blue, cut into the hide ─────────
# Nothing that reads as a letter: eyes, spirals, crescents, thorns.
GLYPHS = [
    ["..#..", ".#.#.", "#.#.#", ".#.#.", "..#.."],
    ["..#..", "..#..", "##.##", "..#..", "..#.."],
    [".###.", "#...#", "#.#.#", "#..##", ".#..."],
    ["#.#.#", ".###.", "..#..", ".#.#.", "..#.."],
    ["..##.", ".#...", "#..#.", ".#...", "..##."],
    ["#....", ".##..", "..#..", "..##.", "....#"],
    ["#...#", ".#.#.", ".....", ".#.#.", "#...#"],
]
BLUE = (178, 212, 255)


def glyph(name, u, y, size=2):
    x0, y0, w, h = REGIONS[name]
    art = rng.choice(GLYPHS)
    for row, line in enumerate(art):
        for col, c in enumerate(line):
            if c != "#":
                continue
            for a in range(size):
                for b in range(size):
                    px, py = x0 + int(u * w) + (col - 2) * size + a, y0 + int(y) + row * size + b
                    if x0 <= px < x0 + w and y0 <= py < y0 + h:
                        signs[py, px] = (*BLUE, 255)


for n, y in enumerate(range(14, 330, 19)):  # one chain down each flank, thinning out on the tail
    glyph("body", 0.60 + (0.10 if n % 2 else -0.06), y, 2 if 60 < y < 280 else 1)
for y in (20, 58, 92):
    glyph("leg", 0.55, y)
glyph("head", 0.80, 18, 1)
for y in (24, 64, 100):
    glyph("arm", 0.5, y, 2)

# ── the eye (a slit pupil in pale fire) and the halo it burns in the mist with ──
ex, ey, ew, eh = REGIONS["eye"]
for y in range(eh):
    for x in range(ew):
        u, v = (x + 0.5) / ew * 2 - 1, (y + 0.5) / eh * 2 - 1
        r = math.hypot(u, v)
        rgb = mix((236, 250, 255), (44, 160, 240), min(1, r * 1.3))
        if abs(u) < 0.13 * math.sqrt(1 - v * v):
            rgb = (8, 10, 24)
        if abs(v) + u * u > 0.78:  # the lids: the eye is cut to this very shape
            rgb = (14, 15, 26)
        signs[ey + y, ex + x] = (*rgb, 255)
        hide[ey + y, ex + x] = (*rgb, 255)
        mask[ey + y, ex + x] = 0.01
gx, gy, gw, gh = REGIONS["halo"]
for y in range(gh):
    for x in range(gw):
        qx, qy = (x // 4 * 4 + 2) / gw * 2 - 1, (y // 4 * 4 + 2) / gh * 2 - 1
        r = math.hypot(qx, qy * 1.5)
        signs[gy + y, gx + x] = (190, 218, 255, 215 * max(0.0, 1 - r) ** 2.0)


def save(name, data):
    Image.fromarray(np.clip(data, 0, 255).astype(np.uint8), "RGBA").save(os.path.join(OUT, name))


save("visionary_mental_dragon.png", hide)
save("visionary_mental_dragon_signs.png", signs)
veil = np.zeros((SIZE, SIZE, 4))
veil[..., :3] = 255
veil[..., 3] = np.clip(mask, 1 / 255, 0.99) * 255
save("visionary_mental_dragon_mask.png", veil)
