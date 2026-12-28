"""The colours a candle burns with in a rite: vanilla's flame has four, and each palette here is what they are swapped for,
the way vanilla made its soul fire. Writes the palettes and the atlas that applies them.

    python tools/whitetower/flames.py

The colours are those of `Candles.flame`; `CandleFlameAssetsTest` fails if one of them has no palette.
"""
import json
import os
from PIL import Image

ASSETS = os.path.join(os.path.dirname(__file__), "../../mod/src/client/resources/assets")
# particle/flame: the tip, the edge, the body, the heart.
KEY = (0xFF0000, 0xFF6A00, 0xFFD800, 0xFFF5C6)
DYES = (0xF9FFFE, 0xF9801D, 0xC74EBD, 0x3AB3DA, 0xFED83D, 0x80C71F, 0xF38BAA, 0x8C97A6, 0x9D9D97, 0x169C9C, 0x8932B8, 0x3C44AA, 0xC07A3A, 0x5E7C16, 0xB02E26)
# What gives no light: the violet of deep night, and the flame of a listener nobody took leave of.
DARK = {0x4A2C8C: (0x2A1458, 0x45248C, 0x7446D2, 0xD6BEFF), 0x120A1C: (0x07040C, 0x120A1C, 0x2A1740, 0x6B3F9E)}


def rgb(c):
    return (c >> 16 & 255, c >> 8 & 255, c & 255)


def mix(a, b, t):
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def palette(c):
    if c in DARK:
        return [rgb(x) for x in DARK[c]]
    # A dye is the colour of cloth; a flame of it is as bright as that hue goes.
    base = rgb(c)
    base = tuple(min(255, round(x * max(1.0, 236 / max(base)))) for x in base)
    return [mix(base, (0, 0, 0), 0.42), mix(base, (0, 0, 0), 0.2), mix(base, (255, 255, 255), 0.22), mix(base, (255, 255, 255), 0.86)]


def save(name, colours):
    img = Image.new("RGBA", (4, 1))
    for x, c in enumerate(colours):
        img.putpixel((x, 0), c + (255,))
    path = os.path.join(ASSETS, "mysteries_above/textures/palettes/flame", name + ".png")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path)


if __name__ == "__main__":
    save("key", [rgb(c) for c in KEY])
    names = ["%06x" % c for c in (*DYES, *DARK)]
    for name in names:
        save(name, palette(int(name, 16)))
    atlas = {"sources": [{
        "type": "minecraft:paletted_permutations",
        "textures": ["minecraft:particle/flame"],
        "palette_key": "mysteries_above:palettes/flame/key",
        "permutations": {name: "mysteries_above:palettes/flame/" + name for name in names},
    }]}
    path = os.path.join(ASSETS, "minecraft/atlases/particles.json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf8", newline="\n") as out:
        json.dump(atlas, out, indent=2)
        out.write("\n")
