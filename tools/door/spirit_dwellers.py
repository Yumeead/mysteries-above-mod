"""Draws the skin of the Spirit World's dwellers (Door plan 4.3): the Eye and the jellyfish. The lady has a generator of her own.

Run from the repo root: python tools/door/spirit_dwellers.py
Writes textures/entity/spirit_dwellers.png, one 512x512 sheet; the rectangles are those of SpiritBodies.Skin.
How see-through a thing is, is the renderer's business: everything here is opaque.
"""
import math
import os

import numpy as np
from PIL import Image

OUT = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above", "textures", "entity", "spirit_dwellers.png")
rng = np.random.default_rng(546)
sheet = np.zeros((512, 512, 4), np.uint8)


def noise(w, h, cell_x, cell_y):
    """Smooth value noise 0..1 that meets itself across the width."""
    gx, gy = max(1, w // cell_x), max(1, h // cell_y) + 1
    grid = rng.random((gy + 1, gx))
    y, x = np.mgrid[0:h, 0:w]
    fx, fy = x / cell_x, y / cell_y
    ix, iy = fx.astype(int) % gx, fy.astype(int)
    tx, ty = fx % 1, fy % 1
    tx, ty = tx * tx * (3 - 2 * tx), ty * ty * (3 - 2 * ty)
    nx = (ix + 1) % gx
    return (grid[iy, ix] * (1 - tx) + grid[iy, nx] * tx) * (1 - ty) + (grid[iy + 1, ix] * (1 - tx) + grid[iy + 1, nx] * tx) * ty


def mix(a, b, t):
    t = np.clip(t, 0, 1)[..., None]
    return np.asarray(a, float) * (1 - t) + np.asarray(b, float) * t


def lay(x, y, rgb, steps=14):
    """Onto the sheet, in a few steps of tone: it is Minecraft."""
    h, w = rgb.shape[:2]
    q = 255 / steps / 1.3
    sheet[y:y + h, x:x + w, :3] = np.clip(np.round(rgb / q) * q, 0, 255)
    sheet[y:y + h, x:x + w, 3] = 255


def coords(w, h):
    y, x = np.mgrid[0:h, 0:w]
    return (x + 0.5) / w, (y + 0.5) / h


# The eye, polar: across it goes round the axis, down it runs from the middle of the pupil to the back of the ball.
W, H = 192, 128
u, v = coords(W, H)
fibre = noise(W, H, 4, 64) * 0.6 + noise(W, H, 2, 16) * 0.4
sclera = mix((226, 224, 236), (176, 170, 206), noise(W, H, 16, 16) * 0.7 + (v - 0.4) * 0.6)
for _ in range(26):
    at, down = rng.random() * W, H - 1.0
    way = rng.normal() * 0.5
    end = H * (0.42 + 0.2 * rng.random())
    while down > end:
        thin = (down - end) / (H - end)
        for o in range(2 if thin > 0.55 else 1):
            sclera[int(down), int(at + o) % W] = (168, 40, 66) if thin > 0.3 else (196, 96, 120)
        way = np.clip(way + rng.normal() * 0.35, -1.2, 1.2)
        at += way
        down -= 1
iris = mix((92, 44, 150), (232, 176, 74), (0.33 - v) / 0.16 * 0.9 + (fibre - 0.5) * 1.1)
iris = mix(iris, (30, 12, 60), (v - 0.30) / 0.05)
iris = iris * (0.72 + 0.5 * fibre)[..., None]
eye = np.where((v < 0.36)[..., None], iris, sclera)
eye = np.where((v < 0.16 + 0.004 * np.sin(u * 2 * np.pi * 9))[..., None], np.array((8, 4, 18.0)), eye)
lay(0, 0, eye, 20)

# Nerves and tentacles: strands running down them, a ring now and then.
u, v = coords(64, 128)
cord = mix((150, 110, 190), (214, 196, 246), noise(64, 128, 4, 64)) * (0.86 + 0.14 * np.cos(v * 2 * np.pi * 16))[..., None]
lay(192, 0, cord)

# The bell: canals from the crown to the rim, and freckles that glow.
u, v = coords(128, 128)
canal = np.exp(-((np.abs(((u * 16) % 1) - 0.5)) / 0.10) ** 2)
bell = mix((110, 122, 214), (206, 196, 255), canal * (0.3 + 0.7 * v) + noise(128, 128, 16, 16) * 0.35)
bell = mix(bell, (255, 206, 246), np.exp(-((v - 0.95) / 0.05) ** 2))
for _ in range(90):
    x, y = rng.integers(0, 128), rng.integers(20, 122)
    bell[y:y + 2, x:x + 2] = (244, 232, 255)
lay(0, 128, bell)

Image.fromarray(sheet).save(OUT, optimize=True)
print("wrote", OUT)
