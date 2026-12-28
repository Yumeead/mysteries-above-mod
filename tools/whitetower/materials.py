"""The White Tower's own matter: plaster, matte brass and the mask a body comes and goes by.

    python tools/whitetower/materials.py

Writes 16-colour-ish pixel textures; everything the pathway builds is made of these two.
"""
import os, random
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "../../mod/src/client/resources/assets/mysteries_above/textures/effect/tower")
os.makedirs(OUT, exist_ok=True)


def noise(side, cell, seed):
    """Smooth-ish value noise that tiles, stepped to whole pixels."""
    r = random.Random(seed)
    n = side // cell
    g = [[r.random() for _ in range(n)] for _ in range(n)]
    def at(x, y):
        fx, fy = x / cell, y / cell
        x0, y0 = int(fx) % n, int(fy) % n
        tx, ty = fx % 1, fy % 1
        a = g[y0][x0] * (1 - tx) + g[y0][(x0 + 1) % n] * tx
        b = g[(y0 + 1) % n][x0] * (1 - tx) + g[(y0 + 1) % n][(x0 + 1) % n] * tx
        return a * (1 - ty) + b * ty
    return at


def ramp(colors, t):
    return colors[max(0, min(len(colors) - 1, int(t * len(colors))))]


def plaster(side=64):
    colors = [(214, 200, 173), (225, 213, 188), (234, 224, 201), (241, 233, 213), (247, 240, 223), (252, 247, 234)]
    big, small, r = noise(side, 16, 1), noise(side, 4, 2), random.Random(3)
    img = Image.new("RGBA", (side, side))
    for y in range(side):
        for x in range(side):
            t = 0.25 + 0.45 * big(x, y) + 0.3 * small(x, y) + (r.random() - 0.5) * 0.16
            img.putpixel((x, y), ramp(colors, t) + (255,))
    # Pits left by air in the cast.
    for _ in range(side * side // 90):
        img.putpixel((r.randrange(side), r.randrange(side)), (196, 180, 150, 255))
    return img


def brass(side=16):
    colors = [(104, 78, 40), (124, 94, 48), (143, 110, 58), (160, 126, 70), (176, 142, 84)]
    band, r = noise(side, 4, 7), random.Random(8)
    img = Image.new("RGBA", (side, side))
    for y in range(side):
        for x in range(side):
            # Brushed along x: the grain runs in rows.
            t = 0.2 + 0.5 * band(0, y) + 0.2 * band(x, y) + (r.random() - 0.5) * 0.2
            img.putpixel((x, y), ramp(colors, t) + (255,))
    return img


def shards(side=64):
    """The mask of coming and going: whole chips a few pixels across, each with a moment of its own in the alpha."""
    r = random.Random(11)
    seeds = [(r.uniform(0, side), r.uniform(0, side), r.random()) for _ in range(side * side // 14)]
    img = Image.new("RGBA", (side, side))
    for y in range(side):
        for x in range(side):
            def far(s):
                dx, dy = abs(s[0] - x), abs(s[1] - y)
                dx, dy = min(dx, side - dx), min(dy, side - dy)
                return dx * dx + dy * dy
            s = min(seeds, key=far)
            img.putpixel((x, y), (255, 255, 255, int(8 + s[2] * 236)))
    return img


def grain(side=16):
    """Nearly white: whatever burns or glows is coloured by its corners."""
    r = random.Random(21)
    img = Image.new("RGBA", (side, side))
    for y in range(side):
        for x in range(side):
            v = r.choice((226, 238, 246, 255))
            img.putpixel((x, y), (v, v, v, 255))
    return img


def frost(side=16):
    """Ice with no blue in it: the ray of Evans is dim and colourless. Slanting cracks over a pale ground."""
    colors = [(158, 166, 168), (184, 191, 192), (205, 210, 210), (222, 226, 225), (238, 240, 238)]
    n, r = noise(side, 4, 31), random.Random(32)
    img = Image.new("RGBA", (side, side))
    for y in range(side):
        for x in range(side):
            t = 0.3 + 0.55 * n(x, y) + (0.25 if (x + y) % 7 == 0 else 0) - (0.2 if (x - y) % 11 == 0 else 0) + (r.random() - 0.5) * 0.1
            img.putpixel((x, y), ramp(colors, t) + (255,))
    return img


if __name__ == "__main__":
    for name, img in (("plaster", plaster()), ("brass", brass()), ("shards", shards()), ("grain", grain()), ("frost", frost())):
        img.save(os.path.join(OUT, name + ".png"))
        print(name, img.size)
