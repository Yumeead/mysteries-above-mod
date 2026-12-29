"""The core of an aura (three ways to stir, eight frames each) and the dark place in one (four frames).

    python tools/soul/aura.py

Whole pixels, a few tones: the client tints them. core.png is 8x3 cells of 16, blot.png 4x1.
"""
import math, random
from pathlib import Path
from PIL import Image

OUT = Path(__file__).resolve().parents[2] / "mod/src/client/resources/assets/mysteries_above/textures/effect/soul"
N = 16


def tone(v):
    """0..1 to one of four steps of white, each with its own strength."""
    for edge, grey, alpha in ((0.82, 255, 255), (0.58, 232, 240), (0.36, 200, 185), (0.18, 160, 105)):
        if v >= edge:
            return grey, grey, grey, alpha
    return 0, 0, 0, 0


def cell(sheet, col, row, value):
    for y in range(N):
        for x in range(N):
            dx, dy = (x + 0.5 - N / 2) / (N / 2), (y + 0.5 - N / 2) / (N / 2)
            sheet.putpixel((col * N + x, row * N + y), tone(value(dx, dy)))


def spiral(turn, arms, tight, rough=0.0):
    def value(dx, dy):
        r = math.hypot(dx, dy)
        a = math.atan2(dy, dx)
        edge = 1 - rough * (0.5 + 0.5 * math.sin(a * 5 + turn * 2))
        if r > edge:
            return 0
        arm = 0.5 + 0.5 * math.cos(arms * a + tight * r - arms * turn)
        return max(0.95 * math.exp(-(r / 0.26) ** 2), arm * (1 - r / edge) ** 0.55 * 0.95)
    return value


def lake(k):
    """Still water seen aslant: two rings going out so slowly that it seems not to move, and a glint."""
    def value(dx, dy):
        r = math.hypot(dx, dy * 1.7)
        if r > 1:
            return 0
        ring = 0.5 + 0.5 * math.cos((r * 2 - k / 8) * 2 * math.pi)
        glint = 0.9 if abs(dy + 0.08) < 0.09 and abs(dx) < 0.42 else 0
        return max(glint, 0.3 + 0.42 * ring * (1 - r))
    return value


core = Image.new("RGBA", (N * 8, N * 3))
for k in range(8):
    # A turn of half a circle brings two arms back to where they were.
    cell(core, k, 0, spiral(math.pi * k / 8, 2, 5.0))
    cell(core, k, 1, spiral(2 * math.pi / 3 * k / 8, 3, 7.5, rough=0.28))
    cell(core, k, 2, lake(k))

blot = Image.new("RGBA", (N * 4, N))
rng = random.Random(5)
grain = [[rng.random() for _ in range(N)] for _ in range(N)]
for k in range(4):
    for y in range(N):
        for x in range(N):
            dx, dy = (x + 0.5 - N / 2) / (N / 2), (y + 0.5 - N / 2) / (N / 2)
            a = math.atan2(dy, dx)
            edge = 0.8 + 0.12 * math.sin(3 * a + k * math.pi / 2) + 0.1 * math.sin(5 * a - k * math.pi / 2 + 1)
            left = edge - math.hypot(dx, dy) + 0.16 * (grain[y][(x + k * 3) % N] - 0.5)
            alpha = 235 if left > 0.24 else 165 if left > 0.1 else 85 if left > 0 else 0
            blot.putpixel((k * N + x, y), (255, 255, 255, alpha) if alpha else (0, 0, 0, 0))

OUT.mkdir(parents=True, exist_ok=True)
core.save(OUT / "core.png")
blot.save(OUT / "blot.png")
