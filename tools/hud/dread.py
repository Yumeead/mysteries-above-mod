"""The edges of the screen while a deed threatens the mind: dried blood, and the vessels of an eye strained too far.

    python tools/hud/dread.py

`dread.png` is the dark at the edges. `dread_veins.png` is no picture but a map of the vessels, for `core/dread_veins.fsh` to
draw them moving; what its channels mean is written at [chart]. Both are smooth, and their .mcmeta asks for smooth scaling:
this is the eye itself, not a thing in the world of blocks.
"""
import math, os, random
import numpy as np
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "../../mod/src/client/resources/assets/mysteries_above/textures/gui")
W, H = 160, 90
# How far from a vessel's middle the map reaches, and the thickest vessel there may be; the shader knows both.
REACH, WIDEST = 16.0, 6.0
SHADE, FINE = 3, 6  # Pixels to a unit of the 160x90 everything is measured in: for the shade, and for the vessels.


def shade():
    """Smooth from the edge inwards, and a little uneven, as a shadow in an eye is; no steps and no dither."""
    w, h = W * SHADE, H * SHADE
    x, y = np.meshgrid((np.arange(w) + 0.5) / SHADE, (np.arange(h) + 0.5) / SHADE)
    round_ = np.arctan2((y - H / 2) / H, (x - W / 2) / W)
    reach = 1 + 0.07 * np.sin(round_ * 3 + 1) + 0.05 * np.sin(round_ * 5 + 4) + 0.03 * np.sin(round_ * 9)
    dx = np.clip(1 - np.minimum(x, W - x) / (46 * reach), 0, 1)
    dy = np.clip(1 - np.minimum(y, H - y) / (30 * reach), 0, 1)
    deep = np.clip(np.hypot(dx, dy), 0, 1)
    t = deep * deep * (3 - 2 * deep) * deep ** 0.4
    # Half a level of noise before rounding: a slow gradient of whole levels shows as bands.
    grain = np.random.default_rng(3).random((h, w)) - 0.5
    channels = [138 - 72 * t, 10 - 4 * t, 18 - 6 * t, np.clip(215 * t + grain * (t > 0.004), 0, 255)]
    return Image.fromarray(np.stack([np.round(c) for c in channels], -1).astype("uint8"), "RGBA")


shade().save(os.path.join(OUT, "dread.png"))
for name in ("dread", "dread_veins"):
    with open(os.path.join(OUT, name + ".png.mcmeta"), "w", newline="\n") as out:
        out.write('{\n  "texture": {\n    "blur": true,\n    "clamp": true\n  }\n}\n')

# Vessels: each starts at the edge, wanders inwards and forks. A point: where, how thick, how far along, and when in the
# growth it appears, 0 to 1.
r = random.Random(7)
points = []


def grow(x, y, turn, length, since, thick):
    for i in range(length):
        along = i / length
        for part in range(FINE * 2):
            k = part / (FINE * 2)
            points.append((x + math.cos(turn) * k, y + math.sin(turn) * k, thick * (1 - along) ** 0.7 + 0.12, along, since + (i + k) / 46))
        x += math.cos(turn)
        y += math.sin(turn)
        turn += r.uniform(-0.42, 0.42)
        if i > 4 and r.random() < 0.13 and length > 9:
            grow(x, y, turn + r.choice((-1, 1)) * r.uniform(0.5, 1.0), int((length - i) * 0.75), since + i / 46, thick * (1 - along) ** 0.7 * 0.65)


for i in range(26):
    round_ = (i + r.uniform(0.1, 0.9)) / 26 * 2 * (W + H)
    if round_ < W: x, y = round_, 0
    elif round_ < W + H: x, y = W, round_ - W
    elif round_ < 2 * W + H: x, y = 2 * W + H - round_, H
    else: x, y = 0, 2 * (W + H) - round_
    grow(x, y, math.atan2(H / 2 - y, (W / 2 - x) * 0.8) + r.uniform(-0.4, 0.4), r.randint(14, 32), r.uniform(0, 0.25), 0.62 if i % 3 == 0 else 0.4)


def chart():
    """For every pixel, the vessel nearest to it: red, when in the growth that point of it appears; green, how near its middle
    is, 1 on it and 0 at [REACH]; blue, its radius there, of [WIDEST]; alpha, 1 at the root and less to the tip."""
    w, h = W * FINE, H * FINE
    best = np.full((h, w), 1e9)
    out = np.zeros((h, w, 4))
    far = int(REACH) + 1
    for x, y, thick, along, at in points:
        radius, cx, cy = thick * FINE, x * FINE, y * FINE
        x0, x1, y0, y1 = max(0, int(cx) - far), min(w, int(cx) + far + 1), max(0, int(cy) - far), min(h, int(cy) + far + 1)
        if x0 >= x1 or y0 >= y1: continue
        gx, gy = np.meshgrid(np.arange(x0, x1) + 0.5 - cx, np.arange(y0, y1) + 0.5 - cy)
        off, box = np.hypot(gx, gy), (slice(y0, y1), slice(x0, x1))
        near = (off - radius < best[box]) & (off < REACH)
        best[box] = np.where(near, off - radius, best[box])
        out[box][near] = np.stack([np.full_like(off, min(at, 1)), 1 - off / REACH, np.full_like(off, radius / WIDEST), np.full_like(off, 1 - 0.8 * along)], -1)[near]
    return Image.fromarray(np.round(out * 255).astype("uint8"), "RGBA")


chart().save(os.path.join(OUT, "dread_veins.png"))
