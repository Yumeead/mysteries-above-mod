"""The Reader's own textures: a treatise (ivory boards, an eye of brass, a spine dyed by the pathway) and the brass rim in
the eyes of whoever reads.

    python tools/whitetower/reader.py
"""
import os
from PIL import Image

ASSETS = os.path.join(os.path.dirname(__file__), "../../mod/src/client/resources/assets/mysteries_above/textures")

INK = {
    ".": None,
    "o": (58, 42, 30), "i": (241, 233, 213), "j": (225, 213, 188), "k": (196, 180, 150), "l": (252, 247, 234),
    "b": (160, 126, 70), "c": (124, 94, 48), "d": (196, 164, 102), "e": (34, 26, 20), "p": (232, 226, 210), "q": (188, 176, 150),
    # The dyed parts, in greys: the dye gives the hue.
    "1": (250, 250, 250), "2": (200, 200, 200), "3": (140, 140, 140),
}

# A closed book lying as vanilla's do: the spine to the left, the leaves along the bottom.
BOOK = """
................
.....oooooooo...
....o##lllllio..
...o##liiiiiibo.
...o##iibbbiijo.
..o##iibeedbijo.
..o##ibdeeebiko.
.o##iiibbbbijo..
.o##iijiiijjko..
.o##bijjjjjko...
o##kjjkkkkkbo...
o##oooooooooo...
o#ppppppppqo....
.o#qqqqqqqo.....
..ooooooooo.....
................
""".strip().split("\n")


def book():
    base, dyed = Image.new("RGBA", (16, 16)), Image.new("RGBA", (16, 16))
    for y, row in enumerate(BOOK):
        x0 = row.find("#")
        for x, c in enumerate(row):
            if c == "#":
                dyed.putpixel((x, y), (INK["1"] if x == x0 and y < 9 else INK["3"] if y > 10 else INK["2"]) + (255,))
            elif INK[c]:
                base.putpixel((x, y), INK[c] + (255,))
    # Two bands of brass across the spine.
    for y in (4, 9):
        x0 = BOOK[y].find("#")
        for x in (x0, x0 + 1):
            dyed.putpixel((x, y), (0, 0, 0, 0))
            base.putpixel((x, y), INK["d" if x == x0 else "b"] + (255,))
    return base, dyed


def eyes():
    """Four pixels of the skin's face, as every eye of the mod: the rim is brass, the pupil is only dark."""
    img = Image.new("RGBA", (64, 64))
    for x, rgb in ((9, (184, 146, 82)), (10, (46, 34, 22)), (13, (46, 34, 22)), (14, (184, 146, 82))):
        img.putpixel((x, 12), rgb + (255,))
    return img


base, dyed = book()
base.save(os.path.join(ASSETS, "item/treatise.png"))
dyed.save(os.path.join(ASSETS, "item/treatise_tint.png"))
eyes().save(os.path.join(ASSETS, "entity/tower_eyes.png"))
