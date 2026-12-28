"""Textures of the rites: the film of a wall of spirituality and a charm (a slip of silver, its sign dyed by the realm).

    python tools/whitetower/rites.py
"""
import os
import random
from PIL import Image
from materials import noise

ASSETS = os.path.join(os.path.dirname(__file__), "../../mod/src/client/resources/assets/mysteries_above/textures")


def film(side=64):
    """White, all of it in the alpha: slow folds, stepped, and a few threads of light running up. Tiles both ways."""
    fold, fine, r = noise(side, 16, 21), noise(side, 8, 22), random.Random(23)
    img = Image.new("RGBA", (side, side))
    for y in range(side):
        for x in range(side):
            t = 0.65 * fold(x, y) + 0.35 * fine(x, y)
            a = [70, 96, 122, 150, 186][min(4, int(t * 5))]
            img.putpixel((x, y), (255, 255, 255, a))
    for _ in range(9):
        x, y = r.randrange(side), r.randrange(side)
        for _ in range(r.randrange(8, 26)):
            img.putpixel((x % side, y % side), (255, 255, 255, 236))
            y += 1
            if r.random() < 0.22:
                x += r.choice((-1, 1))
    return img


PLATE = """
................
.......oo.......
......oslo......
.....oslsmo.....
.....os..mo.....
.....osllmo.....
....osllllmo....
....osl##lmo....
....os#ll#mo....
....os####mo....
....os#ll#mo....
....osl##lmo....
.....osllmo.....
......osmo......
.......oo.......
................
"""
INK = {"o": (52, 54, 66), "s": (214, 220, 230), "l": (178, 186, 200), "m": (120, 128, 146)}


def charm():
    base, tint = Image.new("RGBA", (16, 16)), Image.new("RGBA", (16, 16))
    for y, row in enumerate(PLATE.strip().split("\n")):
        for x, c in enumerate(row):
            if c in INK:
                base.putpixel((x, y), INK[c] + (255,))
            elif c == "#":
                base.putpixel((x, y), (60, 60, 70, 255))
                tint.putpixel((x, y), (255, 255, 255, 255) if (x + y) % 3 else (205, 205, 205, 255))
    return base, tint


Image.new("RGBA", (16, 16), (255, 255, 255, 255)).save(os.path.join(ASSETS, "effect/tower/white.png"))
film().save(os.path.join(ASSETS, "effect/tower/film.png"))
base, tint = charm()
base.save(os.path.join(ASSETS, "item/charm.png"))
tint.save(os.path.join(ASSETS, "item/charm_tint.png"))
