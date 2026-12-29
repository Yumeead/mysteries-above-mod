"""The Tyrant's icons that changed their meaning, redrawn on 29.12.2026: Navigation, Wind Control, Wind Underfoot, Distant Voice.

    python tools/tyrant/icons.py

Each is put together out of the large paintings of the same set (docs/ability-icons/tyrant/source), brought down to the grid of
the set, and gone over by hand where the small size loses what matters. The frame is taken from an icon of the same set.
"""
import os
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "../../mod/src/client/resources/assets/mysteries_above/textures/gui/sprites/ability")
SOURCE = os.path.join(HERE, "../../docs/ability-icons/tyrant/source")
FIELD = (5, 9, 27)
PALE, LIT, MAIN, DEEP, NIGHT = (196, 230, 255), (116, 178, 255), (62, 116, 232), (34, 62, 158), (18, 32, 88)
GOLD, EMBER = (255, 226, 130), (232, 142, 58)


def paint(name):
    return Image.open(os.path.join(SOURCE, f"tyrant_{name}.png")).convert("RGB").resize((1000, 1000), Image.LANCZOS)


def piece(name, box, wide, keep=lambda r, g, b: max(r, g, b) > 62, within=lambda x, y: True):
    """A part of a painting, [wide] pixels of the icon across, without the dark behind it; [within]: what of the part, 0 to 1 each way."""
    im = paint(name).crop(box)
    mask = Image.new("L", im.size)
    for y in range(im.height):
        for x in range(im.width):
            if within(x / im.width, y / im.height) and keep(*im.getpixel((x, y))):
                mask.putpixel((x, y), 255)
    im.putalpha(mask)
    size = (wide, round(im.height * wide / im.width))
    im = im.convert("RGBa").resize(size, Image.BOX).convert("RGBA")
    im.putalpha(im.getchannel("A").point(lambda a: 255 if a > 120 else 0))
    return im


def field():
    return Image.new("RGBA", (32, 32), FIELD + (255,))


def framed(im):
    im = im.convert("RGB")
    frame = Image.open(os.path.join(OUT, "tyrant_wrath.png")).convert("RGB")
    for i in range(32):
        for at in ((i, 0), (0, i), (i, 31), (31, i)):
            im.putpixel(at, frame.getpixel(at))
    return im


def dot(im, x, y, colour):
    if 0 < x < 31 and 0 < y < 31:
        im.putpixel((round(x), round(y)), colour + (255,))


def stream(im, points, colours):
    """A lock of wind along [points]: thin at both ends, light above and dark below."""
    for i in range(len(points) - 1):
        (x0, y0), (x1, y1) = points[i], points[i + 1]
        n = max(1, int(max(abs(x1 - x0), abs(y1 - y0)) * 2))
        for k in range(n):
            q = (i + k / n) / (len(points) - 1)
            x, y = x0 + (x1 - x0) * k / n, y0 + (y1 - y0) * k / n
            for row, colour in enumerate(colours):
                if row == 0 or 0.1 * row < q < 1 - 0.13 * row:
                    dot(im, x, y + row, colour)


def navigation():
    """A compass lets out a wind, and the grass all leans the way it leads."""
    im = field()
    stream(im, [(13, 3), (20, 3), (29, 2)], [MAIN, DEEP])
    stream(im, [(17, 7), (22, 8), (30, 6)], [PALE, LIT, MAIN])
    stream(im, [(18, 13), (24, 14), (30, 12)], [PALE, LIT, MAIN, DEEP])
    stream(im, [(17, 19), (23, 20), (30, 18)], [LIT, MAIN, DEEP])
    im.alpha_composite(piece("sea_memory", (75, 230, 835, 890), 21, lambda r, g, b: True, lambda x, y: ((x - 0.5) * 0.95 + (y - 0.5) * 0.36) ** 2 / 0.245 + ((y - 0.5) * 0.93 - (x - 0.5) * 0.36) ** 2 / 0.185 < 1), (1, 2))
    # The needle has to be read first: it is drawn over, gold to the front and dark behind.
    for i in range(7):
        dot(im, 11 + i, 11 - round(i * 0.8), (255, 236, 160) if i > 1 else GOLD)
        if i < 5:
            dot(im, 11 + i, 12 - round(i * 0.8), GOLD)
            dot(im, 10 - i, 12 + round(i * 0.7), EMBER if i < 3 else (150, 84, 40))
    # Tufts of grass, every blade bent to the right.
    ground, dark, green, tip = (18, 58, 70), (28, 96, 92), (52, 150, 118), (150, 224, 160)
    for x in range(1, 31):
        for y in range(29 if x % 7 else 28, 31):
            dot(im, x, y, ground)
    for x, tall, tone in ((0, 7, green), (3, 5, dark), (7, 6, green), (11, 5, dark), (14, 7, green), (18, 6, dark), (21, 8, green), (25, 5, dark)):
        for i in range(tall):
            bend = (i / tall) ** 2 * 6
            for w in range(2 if i < tall * 0.6 else 1):
                dot(im, x + bend + w, 29 - i, tip if i == tall - 1 else tone)
    for x, y in ((24, 10), (27, 16), (21, 17)):
        dot(im, x, y, tip)
        dot(im, x + 1, y, green)
    return im


def wind_control():
    """An open hand, and the blades of wind that leave it."""
    im = field()
    im.alpha_composite(piece("windblades", (300, 160, 960, 960), 20), (11, 2))
    im.alpha_composite(piece("wind_imbued_hands", (25, 25, 700, 860), 23, lambda r, g, b: max(r, g, b) > 70, lambda x, y: x < 0.72 - max(0.0, y - 0.45) * 0.5), (1, 2))
    return im


def wind_flight():
    """A foot in a boot that has left the ground, and the whirl of wind it treads on."""
    im = field()
    im.alpha_composite(piece("wind_sprint", (300, 330, 940, 850), 29, lambda r, g, b: r > 26 and r > b * 1.1 or max(r, g, b) > 50 and not (b > r > g and r < 90)), (1, 1))
    for x in range(1, 31):
        for y in range(23, 31):
            im.putpixel((x, y), FIELD + (255,))
    # The dark leather between the straps has gone with the night behind it.
    brown = lambda x, y: im.getpixel((x, y))[0] > 60 and im.getpixel((x, y))[0] > im.getpixel((x, y))[2]
    gaps = [(x, y) for x in range(12, 24) for y in range(14, 22) if im.getpixel((x, y))[:3] == FIELD and sum(brown(x + i, y + j) for i, j in ((1, 0), (-1, 0), (0, 1), (0, -1))) > 1]
    for x, y in gaps:
        dot(im, x, y, (84, 48, 48))
    im.alpha_composite(piece("stance", (70, 690, 890, 850), 29, lambda r, g, b: b > 80 and b > r * 1.35 or min(r, g, b) > 150, lambda x, y: y < 1 - max(0.0, x - 0.6) * 1.3), (2, 24))
    return im


def distant_voice():
    """A house far off with a light in its window; the wind carries what is said there to the ear."""
    im = field()
    im.alpha_composite(piece("eavesdrop", (150, 80, 985, 920), 28, lambda r, g, b: max(r, g, b) > 62 and (b > 110 or r > g * 1.25)), (3, 2))
    for x in range(1, 13):
        for y in range(1, 31):
            im.putpixel((x, y), FIELD + (255,))
    hill, hill_lit, wall, roof = (44, 38, 92), (92, 78, 160), (66, 62, 116), (124, 96, 176)
    for x in range(1, 15):
        top = round(22 + ((x - 5) / 4.4) ** 2 * 0.9)
        for y in range(top, 31):
            dot(im, x, y, hill_lit if y == top else hill)
    for x in range(3, 8):
        for y in range(18, 22):
            dot(im, x, y, wall)
    for row, (a, b) in enumerate(((5, 5), (4, 6), (3, 7), (2, 8))):
        for x in range(a, b + 1):
            dot(im, x, 14 + row, roof)
    for x, y, c in ((4, 19, GOLD), (5, 19, GOLD), (4, 20, EMBER), (5, 20, EMBER)):
        dot(im, x, y, c)
    stream(im, [(7, 18), (10, 15), (13, 14), (17, 16), (21, 16)], [PALE, LIT, MAIN])
    stream(im, [(3, 9), (7, 7), (12, 8), (16, 6)], [MAIN, DEEP])
    stream(im, [(9, 24), (13, 22), (17, 23)], [MAIN, DEEP])
    for x, y in ((2, 4), (9, 3), (12, 11)):
        dot(im, x, y, PALE)
    for y in range(1, 31):
        im.putpixel((30, y), FIELD + (255,))
    return im


if __name__ == "__main__":
    for name, draw in {"sea_memory": navigation, "wind_control": wind_control, "wind_flight": wind_flight, "eavesdrop": distant_voice}.items():
        framed(draw()).save(os.path.join(OUT, f"tyrant_{name}.png"))
