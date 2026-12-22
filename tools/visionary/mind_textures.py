"""Draws the Visionary kit's textures (phase 1 of docs/pathways/visionary-rework-plan.md).

Run from the repo root: python tools/visionary/mind_textures.py
Writes into mod/src/client/resources/assets/mysteries_above/textures/.
"""
import colorsys
import math
import os

from PIL import Image

ROOT = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above", "textures")

def film(t):
    """The oily film: a hue at t (0 to 1) round the rainbow, pale."""
    r, g, b = colorsys.hsv_to_rgb(t % 1.0, 0.45, 1.0)
    return int(r * 255), int(g * 255), int(b * 255)


def bubble(img, ox, oy):
    """A thought bubble: a round outline, a pale film inside."""
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - 7.5, y - 7.5)
            if d <= 6.2:
                img.putpixel((ox + x, oy + y), (255, 255, 255, 46))
            if 6.2 < d <= 7.4:
                img.putpixel((ox + x, oy + y), (255, 255, 255, 255))
            elif 7.4 < d <= 8.0:
                img.putpixel((ox + x, oy + y), (255, 255, 255, 90))


def ring(img, ox, oy):
    """A double ring with an oily film running round it: a ripple of thought. Colours baked, drawn untinted."""
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - 7.5, y - 7.5)
            a = (math.atan2(y - 7.5, x - 7.5) / (2 * math.pi)) % 1.0
            if 6.4 < d <= 7.6:
                img.putpixel((ox + x, oy + y), film(a) + (255,))
            elif 4.2 < d <= 5.2:
                img.putpixel((ox + x, oy + y), film(a + 0.5) + (170,))


def signs():
    """The sheet of MindSigns: the seed of a cue, the ring of a ripple."""
    img = Image.new("RGBA", (32, 16), (0, 0, 0, 0))
    bubble(img, 0, 0)
    ring(img, 16, 0)
    img.save(os.path.join(ROOT, "effect", "mind_signs.png"))


def mote():
    """The thought mote: spirit_mote's diamond, its rim an oily film, its core white."""
    img = Image.new("RGBA", (8, 8), (0, 0, 0, 0))
    shape = ["...++...", "..####..", ".#****#.", "+#****#+", "+#****#+", ".#****#.", "..####..", "...++..."]
    rim = 0
    for y, row in enumerate(shape):
        for x, c in enumerate(row):
            if c == "*":
                img.putpixel((x, y), (255, 255, 255, 255))
            elif c == "#":
                img.putpixel((x, y), film((math.atan2(y - 3.5, x - 3.5) / (2 * math.pi)) % 1.0) + (200,))
                rim += 1
            elif c == "+":
                img.putpixel((x, y), (255, 255, 255, 90))
    img.save(os.path.join(ROOT, "particle", "mind_mote.png"))


def eyes(name, rim, core):
    """Four pixels in Steve's eyes (row 12, x 9-10 and 13-14), the outer one the rim: as the other eye textures."""
    img = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
    for x, c in ((9, rim), (10, core), (13, core), (14, rim)):
        img.putpixel((x, 12), c + (255,))
    img.save(os.path.join(ROOT, "entity", name + ".png"))


def veil():
    """The HUD double's veil round a focus: clear inside, grey by the edge, square corners fully grey."""
    img = Image.new("RGBA", (128, 128), (0, 0, 0, 0))
    for y in range(128):
        for x in range(128):
            d = math.hypot(x - 63.5, y - 63.5) / 64.0
            t = min(max((d - 0.62) / 0.38, 0.0), 1.0)
            a = t * t * (3 - 2 * t)
            img.putpixel((x, y), (112, 117, 125, int(a * 255)))
    img.save(os.path.join(ROOT, "gui", "mind_veil.png"))


def vignette():
    """The HUD double's vignette: black, clear in the middle, darkest in the corners."""
    img = Image.new("RGBA", (128, 128), (0, 0, 0, 0))
    for y in range(128):
        for x in range(128):
            d = math.hypot(x - 63.5, y - 63.5) / 90.0
            t = min(max((d - 0.38) / 0.62, 0.0), 1.0)
            img.putpixel((x, y), (0, 0, 0, int(t * t * 255)))
    img.save(os.path.join(ROOT, "gui", "mind_vignette.png"))


if __name__ == "__main__":
    signs()
    mote()
    eyes("visionary_eyes", (143, 181, 241), (226, 206, 255))
    eyes("glassy_eyes", (118, 132, 156), (196, 206, 222))
    veil()
    vignette()
