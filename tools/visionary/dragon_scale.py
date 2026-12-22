"""Draws the Dragon Scale patches (phase 4 of docs/pathways/visionary-rework-plan.md, §6.13).

Run from the repo root: python tools/visionary/dragon_scale.py
Writes into mod/src/client/resources/assets/mysteries_above/textures/entity/.

Each texture is a player skin layout (64x64, base layer only) drawn over the body as it is: a patch of grey-white
scale spreading from where a blow struck. One per side the blow came from (front, back, left, right) and per stage of
the spread (0 small .. 3 full), plus one texture of the glyphs alone per side, drawn emissive. Each texel is placed
on the body in 3D (pixels, x to the body's right, y up from the feet, z forward), so the patch runs over the edges of
the boxes as it would over skin.
"""
import math
import os

from PIL import Image

OUT = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above", "textures", "entity")

# (u, v) of the box in the skin, its size (w, h, d), and its min corner on the body.
BOXES = [
    ((0, 0), (8, 8, 8), (-4, 24, -4)),    # head
    ((16, 16), (8, 12, 4), (-4, 12, -2)),  # body
    ((40, 16), (4, 12, 4), (4, 12, -2)),   # right arm
    ((32, 48), (4, 12, 4), (-8, 12, -2)),  # left arm
    ((0, 16), (4, 12, 4), (0, 0, -2)),     # right leg
    ((16, 48), (4, 12, 4), (-4, 0, -2)),   # left leg
]

# Where each side's blow lands, on the body's surface.
HITS = {"front": (0, 18, 3), "back": (0, 18, -3), "left": (-7, 18, 0), "right": (7, 18, 0)}
RADII = [2.5, 4.5, 6.5, 8.5]

SCALE_LIGHT = (222, 225, 229)
SCALE_MID = (188, 193, 200)
SCALE_EDGE = (132, 139, 150)
GLYPH = (176, 214, 255)


def texels():
    """Every base-layer texel of the skin with its place on the body."""
    for (u, v), (w, h, d), (x0, y0, z0) in BOXES:
        x1, y1, z1 = x0 + w, y0 + h, z0 + d
        for i in range(d):  # right side
            for j in range(h):
                yield u + i, v + d + j, (x1, y1 - j - 0.5, z0 + i + 0.5)
        for i in range(w):  # front
            for j in range(h):
                yield u + d + i, v + d + j, (x1 - i - 0.5, y1 - j - 0.5, z1)
        for i in range(d):  # left side
            for j in range(h):
                yield u + d + w + i, v + d + j, (x0, y1 - j - 0.5, z1 - i - 0.5)
        for i in range(w):  # back
            for j in range(h):
                yield u + 2 * d + w + i, v + d + j, (x0 + i + 0.5, y1 - j - 0.5, z0)
        for i in range(w):  # top and bottom
            for j in range(d):
                yield u + d + i, v + j, (x1 - i - 0.5, y1, z0 + j + 0.5)
                yield u + d + w + i, v + j, (x1 - i - 0.5, y0, z1 - j - 0.5)


def jitter(x, y):
    """A ragged edge, the same on every stage: a patch grows, it does not reshuffle."""
    h = math.sin(x * 12.9898 + y * 78.233) * 43758.5453
    return (h - math.floor(h)) * 2.0 - 1.0


def scale_colour(x, y):
    """Overlapping scales, two pixels wide and two high, each row shifted by one: a light face, a dark lower rim."""
    row = y // 2
    col = (x + row) // 2
    if y % 2 == 1:
        return SCALE_EDGE if (x + row) % 2 == 0 else SCALE_MID
    return SCALE_LIGHT if (col + row) % 3 else SCALE_MID


def is_glyph(x, y):
    """Sparse strokes of the dragon's glyphs: short lines, never a lone dot."""
    h = jitter(x // 3 + 5, y // 3 + 11)
    if h < 0.55:
        return False
    return (x % 3 == 1) or (y % 3 == 1 and h > 0.8)


def draw():
    os.makedirs(OUT, exist_ok=True)
    places = list(texels())
    for side, hit in HITS.items():
        glyphs = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
        for stage, radius in enumerate(RADII):
            image = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
            for x, y, at in places:
                reach = math.dist(at, hit) + jitter(x, y) * 1.5
                if reach > radius:
                    continue
                image.putpixel((x, y), scale_colour(x, y) + (235,))
                if stage == len(RADII) - 1 and is_glyph(x, y):
                    glyphs.putpixel((x, y), GLYPH + (255,))
            image.save(os.path.join(OUT, f"dragon_scale_{side}_{stage}.png"))
        glyphs.save(os.path.join(OUT, f"dragon_scale_glyphs_{side}.png"))


if __name__ == "__main__":
    draw()
