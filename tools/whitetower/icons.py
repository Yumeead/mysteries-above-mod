"""The White Tower's icons redrawn on 28.12.2026: Reading, Agility, Analysis and Imitation.

    python tools/whitetower/icons.py

Agility and Analysis begin as a picture on nothing in the folder `icons` beside this, are brought down to the grid of the
set, and are gone over by hand where the small size loses what matters. Reading is drawn here from nothing. The hand of
Imitation is the painted one of death_cadaveric_resilience, cut out of its outline and given other colours.
The frame is taken from an icon of the same set.
"""
import math, os
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "../../mod/src/client/resources/assets/mysteries_above/textures/gui/sprites/ability")
SOURCE = os.path.join(HERE, "icons")
FIELD = (12, 16, 38)
WHITE, PALE, MAIN, DEEP, NIGHT = (240, 242, 255), (180, 191, 244), (118, 134, 225), (70, 80, 160), (38, 44, 92)
# Where the crack in the hand of Imitation is, from the top of the picture to its foot.
CRACK = [19, 19, 18, 18, 17, 17, 17, 16, 16, 15, 15, 16, 15, 14, 14, 15, 14, 13, 12, 12, 13, 12, 11, 10, 10, 9, 8, 8]
BRASS, BRASS_LIT, BRASS_DARK = (206, 152, 66), (255, 216, 130), (134, 90, 40)
EMBER, HOT = (238, 150, 72), (255, 224, 138)


def small(name, box=28):
    """The picture within [box] pixels, in the middle of the framed field."""
    im = Image.open(os.path.join(SOURCE, f"{name}.png")).convert("RGBA")
    im = im.crop(im.getbbox())
    k = box / max(im.size)
    im = im.convert("RGBa").resize((round(im.width * k), round(im.height * k)), Image.BOX).convert("RGBA")
    im.putalpha(im.getchannel("A").point(lambda a: 255 if a > 110 else 0))
    out = Image.new("RGBA", (32, 32), FIELD + (255,))
    out.alpha_composite(im, ((32 - im.width) // 2, (32 - im.height) // 2))
    return framed(out.convert("RGB"))


def framed(im):
    frame = Image.open(os.path.join(OUT, "whitetower_deduction.png")).convert("RGB")
    for i in range(32):
        for at in ((i, 0), (0, i), (i, 31), (31, i)):
            im.putpixel(at, frame.getpixel(at))
    return im


def mix(a, b, t):
    return tuple(round(p + (q - p) * t) for p, q in zip(a, b))


def reading():
    """An old book lying open: thick pages bent to the spine, lines, a picture in periwinkle, brass on the corners, a ribbon."""
    im = Image.new("RGB", (32, 32), FIELD)
    px = im.putpixel
    cover, cover_lit, cover_dark = (58, 52, 128), (92, 90, 184), (30, 28, 72)
    paper = [(122, 98, 78), (170, 144, 112), (208, 186, 148), (234, 218, 184), (250, 242, 220)]
    ink, brass, brass_lit, brass_dark = (150, 126, 104), (214, 164, 74), (255, 226, 150), BRASS_DARK

    def bend(t):
        """How much lower the page is [t] of the way from the spine to its edge."""
        return 2.4 * (1 - t) ** 4 + 1.4 * t ** 2

    top, tall = 5, 16
    for side in (-1, 1):
        for k in range(14):
            x = 15 - k if side < 0 else 16 + k
            t = k / 12
            y0 = round(top + bend(min(t, 1)))
            # The boards stick out from under the pages all round.
            for y in range(y0 - 1 if k > 2 else y0, top + tall + 6):
                px((x, y), cover)
            px((x, top + tall + 6), cover_dark)
            px((x, top + tall + 5), cover_lit if k > 1 else cover_dark)
            if k > 12:
                continue
            for y in range(y0, y0 + tall):
                # Dark in the fold, brightest where the page swells, dimmer to the edge; the right page is in more shadow.
                lit = 4 if 2 < k < 8 else 3 if k in (2, 8, 9, 10) else 2 if k in (1, 11) else 1 if k == 12 else 0
                if side > 0 and k > 5:
                    lit -= 1
                if y == y0 and k > 1:
                    lit = min(lit + 1, 4)
                px((x, y), paper[max(lit, 0)])
            # The thickness of the leaves beneath.
            for i, c in enumerate((1, 3, 1)):
                px((x, y0 + tall + i), paper[c if k > 0 else 0])
    # Lines on the left leaf, bent as it is; under a picture on the right one.
    for row, (a, b) in enumerate(((3, 10), (3, 9), (3, 10), (3, 7), (3, 10), (3, 8))):
        for k in range(a, b + 1):
            px((15 - k, round(top + bend(k / 12)) + 2 + row * 2), ink)
    for row, (a, b) in enumerate(((5, 10), (5, 9), (5, 10))):
        for k in range(a, b + 1):
            px((16 + k, round(top + bend(k / 12)) + 9 + row * 2), ink)
    gem = ("..W..", ".WPM.", "WPMMD", "PPMMD", ".PMD.", "..D..")
    tone = {"W": WHITE, "P": PALE, "M": MAIN, "D": DEEP}
    for v, line in enumerate(gem):
        for u, c in enumerate(line):
            if c != ".":
                px((21 + u, top + 2 + v), tone[c])
    # Brass on the four corners.
    for sx, x in ((1, 2), (-1, 29)):
        for y, sy in ((top + 1, 1), (top + tall + 6, -1)):
            for i in range(4):
                for j in range(4 - i):
                    if im.getpixel((x + sx * i, y + sy * j)) != FIELD and i + j < 4 and (i < 2 or j < 2):
                        px((x + sx * i, y + sy * j), brass_lit if i + j == 1 and sy > 0 else brass_dark if i + j == 3 else brass)
    # The fold itself, and the ribbon that hangs out of it, its end cut to a swallow's tail.
    for y in range(top + 3, top + tall + 5):
        px((15, y), (164, 136, 104))
        px((16, y), (112, 88, 72))
    for y in range(top + tall + 2, 31):
        px((17, y), PALE if y in (top + tall + 2, top + tall + 5) else MAIN)
        px((18, y), DEEP if y > top + tall + 2 else MAIN)
        px((19, y), DEEP)
    px((18, 30), FIELD)
    return framed(im)


def agility():
    """A boot in mid-stride, and the wind behind it."""
    return small("agility")


def analysis():
    """Somebody's power peeled ribbon by ribbon down to its hot core. A ball of thread is too like wool: the orb is drawn anew."""
    im = small("analysis")
    cx, cy, r = 10.5, 9.8, 8.3
    for y in range(1, 20):
        for x in range(1, 21):
            dx, dy = (x - cx) / r, (y - cy) / r
            d = math.hypot(dx, dy)
            hand = im.getpixel((x, y))[0] > im.getpixel((x, y))[2] + 20
            if hand:
                continue
            im.putpixel((x, y), FIELD)
            if d > 1:
                continue
            # The ribbons run aslant, bent as they are on something round.
            across = (dy * 0.86 + dx * 0.5) + 0.34 * (dx * 0.86 - dy * 0.5) ** 2
            band = (across * 2.1 + 0.35) % 1
            if band < 0.4:
                c = HOT if d < 0.34 else EMBER if d < 0.6 else (150, 80, 70) if d < 0.72 else NIGHT
            else:
                lit = -dx * 0.5 - dy * 0.7 + (0.25 if band < 0.6 else 0)
                c = WHITE if lit > 0.72 else PALE if lit > 0.3 else MAIN if lit > -0.35 else DEEP
            im.putpixel((x, y), c)
    # The end of one hangs loose beneath, and the fingers have it.
    loose = [(5, 18), (5, 19), (5, 20), (6, 21), (7, 22), (8, 23), (9, 23), (10, 23), (11, 23), (12, 22), (13, 21), (14, 20), (15, 19), (15, 18), (16, 17)]
    for i, (x, y) in enumerate(loose):
        for at, c in (((x, y + 1), MAIN), ((x + 1, y), PALE), ((x, y), WHITE if i > 3 else PALE)):
            if im.getpixel(at)[0] <= im.getpixel(at)[2] + 20:
                im.putpixel(at, c)
    return im


def imitation():
    """One hand, and past a burning crack it is already somebody else's: the same fingers, made of spirit light."""
    skin = [(58, 24, 26), (132, 62, 44), (202, 118, 76), (240, 172, 116), (255, 226, 178)]
    spirit = [(24, 26, 88), (58, 70, 174), (104, 124, 232), (170, 186, 255), (242, 246, 255)]
    hand = Image.open(os.path.join(SOURCE, "hand.png")).convert("RGBA")
    wide = 28
    small = hand.convert("RGBa").resize((wide, round(hand.height * wide / hand.width)), Image.BOX).convert("RGBA")
    here = {(x, y): sum(c * k for c, k in zip(small.getpixel((x, y)), (0.3, 0.55, 0.15))) for y in range(small.height) for x in range(wide) if small.getpixel((x, y))[3] > 120}
    order = sorted(here.values())
    low, high = order[len(order) // 40], order[-len(order) // 40]
    im = Image.new("RGB", (32, 32), FIELD)
    left, top = 2, 31 - small.height
    for (x, y), grey in here.items():
        # The crack comes down between the first finger and the middle one and runs across the palm to the wrist.
        side = x - CRACK[min(y * len(CRACK) // small.height, len(CRACK) - 1)]
        tone = max(0, min(3.999, (grey - low) / (high - low) * 4))
        ramp = skin if side < 0 else spirit
        colour = mix(ramp[int(tone)], ramp[int(tone) + 1], tone % 1)
        if side == 0:
            colour = HOT
        elif side == -1:
            colour = mix(colour, EMBER, 0.6)
        if 0 < x + left < 31 and 0 < y + top < 31:
            im.putpixel((x + left, y + top), colour)
    return framed(im)


if __name__ == "__main__":
    for draw in (reading, agility, analysis, imitation):
        draw().save(os.path.join(OUT, f"whitetower_{draw.__name__}.png"))
