"""Bakes the noise the Mind World's northern lights are drawn from (client/render/SpiritSky, shaders/post/spirit_sky).

Run from the repo root: python tools/visionary/aurora_noise.py
Writes textures/environment/spirit_sky_noise.png, 256x256, seamless both ways: red where the curtains hang (their folds
are the lines where it crosses one half), green what bends and gathers them, blue the rays along them.
"""
import os

import numpy as np
from PIL import Image

OUT = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above", "textures", "environment")
SIZE = 256
rng = np.random.default_rng(41)


def lattice(cells):
    """Gradient noise repeating every [cells] cells across the picture."""
    angle = rng.random((cells, cells)) * 2 * np.pi
    gx, gy = np.cos(angle), np.sin(angle)
    y, x = np.mgrid[0:SIZE, 0:SIZE] * cells / SIZE
    xi, yi = x.astype(int), y.astype(int)
    fx, fy = x - xi, y - yi

    def corner(dx, dy):
        cx, cy = (xi + dx) % cells, (yi + dy) % cells
        return gx[cy, cx] * (fx - dx) + gy[cy, cx] * (fy - dy)

    u, v = (t * t * t * (t * (t * 6 - 15) + 10) for t in (fx, fy))
    top = corner(0, 0) * (1 - u) + corner(1, 0) * u
    low = corner(0, 1) * (1 - u) + corner(1, 1) * u
    return top * (1 - v) + low * v


def layered(cells, octaves, gain):
    total = sum(lattice(cells * 2 ** k) * gain ** k for k in range(octaves))
    # Evened out: every value as common as any other, so a threshold means the same share of the sky everywhere.
    rank = total.ravel().argsort().argsort().reshape(total.shape)
    return rank / rank.max()


os.makedirs(OUT, exist_ok=True)
channels = [layered(5, 3, 0.35), layered(4, 3, 0.5), layered(24, 2, 0.5)]
picture = np.stack([*channels, np.ones((SIZE, SIZE))], axis=-1)
Image.fromarray((picture * 255).round().astype(np.uint8), "RGBA").save(os.path.join(OUT, "spirit_sky_noise.png"))
