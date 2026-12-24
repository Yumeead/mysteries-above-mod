"""Builds Reinette Tinekerr, the headless lady on the spire of the Spirit World's castle (Door plan 4.3): a black gothic
gown, a high collar round nothing, four fair-haired heads with red eyes held up by their hair.

After Blockbench's own guide to Minecraft's style (blockbench.net/wiki/guides/minecraft-style-guide): few elements, slants
made by turning one element and never by steps, ragged edges cut by transparent pixels, one texture pixel to one unit of
the model, short ramps that shift in hue, light from above and before.

Run from the repo root: python tools/door/spirit_lady.py
Writes bbmodel/spirit_lady.bbmodel (opens in Blockbench) and textures/entity/spirit_lady.png. Bones are moved by
client/render/SpiritLady.kt, by the names given here.
"""
import base64
import io
import json
import math
import os
import uuid

import numpy as np
from PIL import Image

ASSETS = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above")
W, H = 256, 128
rng = np.random.default_rng(1349)
sheet = np.zeros((H, W, 4), np.uint8)
elements, bones, cache = [], {}, {}

# Ramps, dark to light; the shadows lean to blue, the lights away from it.
CLOTH = [(11, 8, 19), (19, 14, 30), (29, 22, 44), (42, 33, 60), (60, 49, 81), (84, 70, 106)]
VIOLET = [(43, 22, 72), (72, 38, 108), (108, 60, 146), (150, 96, 182), (194, 146, 212)]
GOLD = [(104, 62, 34), (164, 110, 46), (216, 168, 74), (248, 222, 138)]
HAIR = [(110, 66, 34), (156, 102, 42), (200, 148, 60), (234, 194, 98), (252, 230, 158)]
SKIN = [(140, 118, 144), (180, 162, 178), (212, 200, 206), (234, 226, 226), (248, 244, 240)]
CLEAR = (0, 0, 0, 0)


# ── the sheet ────────────────────────────────────────────────────────────

shelf = [0, 0, 0]


def place(art):
    """Finds the picture a place on the sheet, a pixel apart from its neighbours; the same picture is laid once."""
    key = (art.shape, art.tobytes())
    if key not in cache:
        h, w = art.shape[:2]
        if shelf[0] + w > W:
            shelf[0], shelf[1], shelf[2] = 0, shelf[1] + shelf[2] + 1, 0
        x, y = shelf[0], shelf[1]
        assert y + h <= H, "the sheet is full"
        sheet[y:y + h, x:x + w] = art
        shelf[0], shelf[2] = x + w + 1, max(shelf[2], h)
        cache[key] = [x, y, x + w, y + h]
    return cache[key]


def paint(w, h, ramp, tone):
    """tone(x, y) — a step of the ramp, a colour, or None for nothing there."""
    art = np.zeros((h, w, 4), np.uint8)
    for y in range(h):
        for x in range(w):
            t = tone(x, y)
            if t is None:
                continue
            art[y, x] = (*(ramp[int(np.clip(t, 0, len(ramp) - 1))] if isinstance(t, (int, float, np.integer, np.floating)) else t), 255)
    return art


# ── the model ────────────────────────────────────────────────────────────

def ident():
    return str(uuid.UUID(bytes=rng.bytes(16), version=4))


def bone(name, origin, rotation=(0, 0, 0), parent=None):
    b = {"name": name, "origin": list(origin), "rotation": list(rotation), "color": 0, "uuid": ident(), "export": True, "mirror_uv": False,
         "isOpen": True, "locked": False, "visibility": True, "autouv": 0, "children": []}
    bones[name] = b
    if parent:
        bones[parent]["children"].append(b)
    return name


def box(owner, name, at, size, faces, grow=0.0):
    """[faces]: a picture for each side that has one, as it is seen from outside; [grow] puffs the box up without its pixels."""
    e = {"name": name, "box_uv": False, "rescale": False, "locked": False, "render_order": "default", "allow_mirror_modeling": True,
         "from": [a - grow for a in at], "to": [a + s + grow for a, s in zip(at, size)], "autouv": 0, "color": 0, "visibility": True,
         "origin": list(bones[owner]["origin"]), "faces": {}, "type": "cube", "uuid": ident()}
    across = {"north": (0, 1), "south": (0, 1), "east": (2, 1), "west": (2, 1), "up": (0, 2), "down": (0, 2)}
    for side in ("north", "east", "south", "west", "up", "down"):
        art = faces.get(side)
        if art is None:
            e["faces"][side] = {"uv": [0, 0, 0, 0], "texture": None}
            continue
        want = tuple(int(size[i]) for i in across[side])
        assert (art.shape[1], art.shape[0]) == want, f"{name}/{side}: {art.shape[1]}x{art.shape[0]} on {want}: pixels of two sizes"
        e["faces"][side] = {"uv": place(art), "texture": 0}
    elements.append(e)
    bones[owner]["children"].append(e["uuid"])


def solid(size, ramp, tone):
    """A box in one stuff: tone(side, x, y, w, h) — a step before the side's own light is counted in."""
    w, h, d = size
    light = {"north": 0, "south": -1, "east": 0, "west": 0, "up": 1, "down": -2}
    dims = {"north": (w, h), "south": (w, h), "east": (d, h), "west": (d, h), "up": (w, d), "down": (w, d)}

    def one(side):
        a, b = dims[side]

        def t(x, y):
            v = tone(side, x, y, a, b)
            return v + light[side] if isinstance(v, (int, float, np.integer)) else v
        return paint(a, b, ramp, t)
    return {s: one(s) for s in dims}


# ── the gown ─────────────────────────────────────────────────────────────

WAIST = 28
LEAN = 16.0
LENGTH = 29


def skirt(top, lean, length, folds, seed, back=False, hem=5):
    """A panel hung from the waist: wider at the foot, falling in folds that spread as they fall, its hem a lace cut out of it."""
    spread = math.sin(math.radians(lean))
    w = 2 * math.ceil(top + length * spread)

    def tone(x, y):
        half = top + (y + 0.6) * spread
        off = x + 0.5 - w / 2
        if abs(off) > half + 0.45:
            return None
        u = off / half
        # The lace: a row of points, an eyelet in each.
        k = (x + (w // 2) % 4) % 4
        up = length - 1 - y
        if up == 0:
            return None if k in (0, 3) else VIOLET[2]
        if up == 1:
            return VIOLET[1] if k in (0, 3) else VIOLET[3]
        if up == 2:
            return VIOLET[2]
        if up == hem:
            return VIOLET[1] if k % 2 else VIOLET[0]
        # Folds: a lit ridge, a slope, a deep crease; each wanders by a pixel on its way down.
        wander = 0.05 * math.sin(y * 0.33 + seed)
        p = ((u + wander) * folds / 2 + 0.5 + seed * 0.37) % 1.0
        v = 3 if p < 0.2 else 2 if p < 0.55 else 1 if p < 0.8 else 0
        # The light dies towards the foot, and just under the waist the stuff is gathered dark.
        if y < 3:
            v -= 1
        if p < 0.2 and 5 < y < length * 0.55:
            v += 1
        if up < 9 and v > 1:
            v -= 1
        return v - (1 if back else 0)
    return paint(w, length, CLOTH, tone)


def lining(art):
    """The other side of a panel: the same cut in dark violet."""
    out = art[:, ::-1].copy()
    on = out[..., 3] > 0
    for y in range(out.shape[0]):
        out[y, on[y], :3] = VIOLET[0] if y > out.shape[0] - 7 else CLOTH[1] if y % 7 else CLOTH[0]
    return out


def hang(name, foot, yaw, lean, art, parent="lady"):
    """Hinges a panel along its upper edge at [foot], facing [yaw], and leans it outwards."""
    h, w = art.shape[:2]
    x, y, z = foot
    bone(name, foot, (lean, yaw, 0), parent)
    box(name, name, (x - w / 2, y - h, z), (w, h, 1), {"north": art, "south": lining(art)})


bone("lady", (0, 0, 0))
# Dark within, so nobody looks through her.
box("lady", "within", (-5, 1, -4), (10, WAIST - 1, 8), solid((10, WAIST - 1, 8), CLOTH, lambda *a: 0))

for name, foot, yaw, top, folds, seed in (("skirt_front", (0, WAIST, -4), 0, 5, 7, 1), ("skirt_back", (0, WAIST, 4), 180, 5, 7, 4),
                                          ("skirt_right", (-5, WAIST, 0), 90, 4, 6, 2), ("skirt_left", (5, WAIST, 0), -90, 4, 6, 2)):
    hang(name, foot, yaw, LEAN, skirt(top, LEAN, LENGTH, folds, seed, back=yaw == 180))
# A fold over each corner: it rounds the bell and hides where the panels meet.
corner = math.degrees(math.atan(math.sqrt(2) * math.tan(math.radians(LEAN))))
long = round(LENGTH * math.cos(math.radians(LEAN)) / math.cos(math.radians(corner)))
for name, sx, sz, yaw in (("fold_fr", -1, -1, 45), ("fold_fl", 1, -1, -45), ("fold_br", -1, 1, 135), ("fold_bl", 1, 1, -135)):
    hang(name, (sx * 4.6, WAIST, sz * 3.6), yaw, corner - 1.0, skirt(2, 8, long, 3, 0.4 if sz < 0 else 1.7, back=sz > 0))


def frill(top, lean, length):
    spread = math.sin(math.radians(lean))
    w = 2 * math.ceil(top + length * spread)

    def tone(x, y):
        half = top + (y + 0.6) * spread
        if abs(x + 0.5 - w / 2) > half + 0.45:
            return None
        k = x % 4
        # Gothic points: each fold of it ends in one.
        ends = length - (0 if k in (1, 2) else 1 if k == 0 else 2)
        if y >= ends:
            return None
        if y == ends - 1:
            return VIOLET[3] if k in (1, 2) else VIOLET[2]
        if y == ends - 2:
            return VIOLET[1]
        return (4 if k == 1 else 3 if k == 2 else 1) - (1 if y < 1 else 0)
    return paint(w, length, CLOTH, tone)


for name, foot, yaw, top in (("frill_front", (0, WAIST + 1, -4), 0, 5), ("frill_back", (0, WAIST + 1, 4), 180, 5),
                             ("frill_right", (-5, WAIST + 1, 0), 90, 4), ("frill_left", (5, WAIST + 1, 0), -90, 4)):
    hang(name, foot, yaw, 40, frill(top, 40, 9))

# ── the body ─────────────────────────────────────────────────────────────

bone("torso", (0, WAIST, 0), parent="lady")


def corset(side, x, y, w, h):
    if y == h - 1:
        return VIOLET[2] if x % 2 else VIOLET[1]
    if side in ("up", "down"):
        return 1
    if side == "north":
        off = min(x, w - 1 - x)
        middle = w // 2 - 1
        if off == middle:  # the lacing down the front
            return VIOLET[3] if y % 2 == 0 else 0
        if off == middle - 1:
            return VIOLET[2] if y % 2 == 1 else 3
        return 1 if off == middle - 2 else 3
    return 3 if x % 3 == 1 else 1


box("torso", "waist", (-4, WAIST, -3), (8, 6, 6), solid((8, 6, 6), CLOTH, corset))


def bust(side, x, y, w, h):
    if side in ("up", "down"):
        return 2
    off = min(x, w - 1 - x)
    if side == "north":
        if y == 0:
            return VIOLET[3] if x % 2 else VIOLET[2]
        if off == w // 2 - 1:
            return GOLD[2] if y == 1 else GOLD[1] if y == 2 else 0 if y % 2 else VIOLET[2]
        if y == h - 1:
            return 1
        return 4 if y in (1, 2) and off in (2, 3) else 3 if y < 4 else 2
    return 3 if y < 2 else 2 if y < h - 2 else 1


box("torso", "bust", (-5, WAIST + 6, -4), (10, 6, 7), solid((10, 6, 7), CLOTH, bust))


def yoke(side, x, y, w, h):
    if side == "up":
        return 3 if y > 0 else 4
    if y == h - 1 and side != "down":
        return VIOLET[1]
    return 4 if y == 0 else 2


SHOULDER = WAIST + 15
box("torso", "yoke", (-6, WAIST + 12, -3), (12, 3, 6), solid((12, 3, 6), CLOTH, yoke))
# The neck, and what it ends in.
box("torso", "neck", (-2, SHOULDER, -2), (4, 3, 4), {
    **solid((4, 3, 4), SKIN, lambda side, x, y, w, h: GOLD[2] if y == 2 and side == "north" and x in (1, 2) else CLOTH[1] if y == 2 else 3 if y == 1 else 2),
    "up": paint(4, 4, SKIN, lambda x, y: (150, 30, 48) if x in (1, 2) and y in (1, 2) and not (x == 1 and y == 1) else (92, 10, 30) if x in (1, 2) and y in (1, 2) else (112, 48, 74)),
})


def collar(w, h, ribs):
    """Stands open like a fan, a point over every rib; violet within, black without."""
    def shape(x, y):
        off = abs(x + 0.5 - w / 2)
        low = h - 1 - y
        if off > w / 2 - 2.2 + low * 0.45:
            return False
        return y >= round(off * off * 0.055) + (0 if x % ribs == ribs // 2 else 1)

    def inner(x, y):
        if not shape(x, y):
            return None
        if not shape(x, y - 1) or y == 0:
            return VIOLET[4]
        return VIOLET[3] if x % ribs == ribs // 2 else VIOLET[1] if y > h - 4 else VIOLET[2]

    def outer(x, y):
        if not shape(x, y):
            return None
        if not shape(x, y - 1) or y == 0:
            return VIOLET[3]
        return 4 if x % ribs == ribs // 2 else 2 if y < h - 3 else 1
    return paint(w, h, CLOTH, inner), paint(w, h, CLOTH, outer)


def stand(name, foot, yaw, lean, w, h, ribs):
    """A sheet standing up from [foot], leaning out; its inside is turned to the neck."""
    x, y, z = foot
    inner, outer = collar(w, h, ribs)
    bone(name, foot, (-lean, yaw, 0), "torso")
    box(name, name, (x - w / 2, y, z - 0.5), (w, h, 1), {"north": outer, "south": inner})


stand("collar_back", (0, SHOULDER - 1, 2.5), 180, 20, 15, 12, 3)
stand("collar_right", (-4.5, SHOULDER - 1, 0.5), 90, 26, 9, 9, 3)
stand("collar_left", (4.5, SHOULDER - 1, 0.5), -90, 26, 9, 9, 3)

# ── the arms ─────────────────────────────────────────────────────────────


def puff(side, x, y, w, h):
    if side in ("up", "down"):
        return 3 if (x + y) % 3 else 2
    if y == h - 1:
        return VIOLET[2]
    k = x % 3
    return (4 if k == 0 else 3 if k == 1 else 1) - (1 if y > h - 3 else 0) + (1 if y == 1 and k == 0 else 0)


def sleeve(side, x, y, w, h):
    if side in ("up", "down"):
        return 1
    return 3 if x == 1 else 2 if x < 3 else 1


def cuff(side, x, y, w, h):
    if side == "up":
        return 2
    if side == "down":
        return VIOLET[0]
    if y == h - 1:
        return VIOLET[3] if x % 2 else None
    if y == h - 2:
        return VIOLET[2]
    return 3 if x % 3 == 0 else 2


def turn(v, rot):
    """What a bone's rotation does to an offset: about x, then y, then z."""
    x, y, z = v
    a, b, c = (math.radians(r) for r in rot)
    y, z = y * math.cos(a) - z * math.sin(a), y * math.sin(a) + z * math.cos(a)
    x, z = x * math.cos(b) + z * math.sin(b), -x * math.sin(b) + z * math.cos(b)
    x, y = x * math.cos(c) - y * math.sin(c), x * math.sin(c) + y * math.cos(c)
    return x, y, z


def head(n, hand, off, drop, look):
    """Hung by its hair: `hang_n` swings from the hand, `head_n` turns by itself, `lids_n` is seen only as it blinks."""
    hx, hy, hz = hand
    cx, cy, cz = hx + off[0], hy - drop - 8, hz + off[1]
    bone(f"hang_{n}", hand, parent="torso")
    # The hair she holds it by: one lock, leaning from the fist to the crown.
    dx, dy, dz = cx - hx, cy + 8 - hy, cz - hz
    reach = math.sqrt(dx * dx + dy * dy + dz * dz)
    pitch = math.degrees(math.asin(-dz / reach))
    bone(f"lock_{n}", hand, (-pitch, 0, math.degrees(math.atan2(dx, -dy))), f"hang_{n}")
    size = (2, math.ceil(reach) + 1, 2)
    box(f"lock_{n}", "lock", (hx - 1, hy - size[1] + 0.5, hz - 1), size, solid(size, HAIR, lambda s, x, y, w, h: 3 if (y // 2 + x) % 2 else 2))

    bone(f"head_{n}", (cx, cy + 8, cz), look, f"hang_{n}")
    mouth = [((3, 6), (4, 6)), ((2, 5), (3, 6), (4, 6), (5, 5)), ((3, 6), (4, 6), (3, 7), (4, 7)), ((3, 6), (4, 6), (2, 7), (5, 7))][n]

    def face(x, y):
        if y == 4 and x in (1, 6):
            return 136, 8, 30
        if y == 4 and x in (2, 5):
            return 238, 34, 44
        if y == 3 and x in (1, 2, 5, 6):
            return 74, 40, 62
        if (x, y) in mouth:
            return (64, 10, 30) if n == 2 and y == 7 else (158, 34, 58)
        if y == 5 and x in (1, 6):
            return 2
        return 2 if x in (0, 7) or y == 7 else 4 if y == 5 and x in (3, 4) else 3

    def skull(side, x, y, w, h):
        if side == "down":
            return SKIN[1]
        if side in ("east", "west"):  # an ear's shadow, a jaw
            front = x if side == "west" else 7 - x
            return SKIN[2 if y < 6 else 1] if front < 4 and y > 2 else 2
        return 2 if (x * 3 + y) % 4 else 1

    faces = solid((8, 8, 8), HAIR, skull)
    faces["north"] = paint(8, 8, SKIN, face)
    box(f"head_{n}", "head", (cx - 4, cy, cz - 4), (8, 8, 8), faces)

    def strand(x, y):
        """Runs of one tone two or three pixels long, not a scatter."""
        return [2, 3, 3, 4, 3, 2, 3, 2][x % 8] - (1 if (y + x * 3) % 9 < 2 else 0)

    def hair(side, x, y, w, h):
        if side == "down":
            return None
        if side == "north":  # parted in the middle, falling down either cheek
            edge = min(x, 7 - x)
            return strand(x, y) if y <= (6 if edge == 0 else 2 if edge == 1 else 1 if edge == 2 else 0) else None
        if side in ("east", "west"):
            front = x if side == "west" else 7 - x
            return strand(x, y) if front > 1 or y < 7 - (x % 2) else None
        if side == "up":
            return 3 if x in (3, 4) else 2 + (x % 2)
        return strand(x, y) + 1
    box(f"head_{n}", "hair", (cx - 4, cy, cz - 4), (8, 8, 8), solid((8, 8, 8), HAIR, hair), grow=0.5)

    def loose(w, h, seed):
        ends = [h - v for v in ([4, 1, 0, 2, 5, 3, 0, 2] if seed else [2, 0, 3, 1, 0, 4, 1, 3])]
        art = paint(w, h, HAIR, lambda x, y: None if y >= ends[x % 8] else strand(x + seed, y) - (1 if y > ends[x % 8] - 3 else 0))
        return {"north": art[:, ::-1], "south": art}
    # What of it hangs loose: a sheet behind, a narrower one by either cheek.
    bone(f"loose_{n}", (cx, cy + 5, cz + 4), (-4, 0, 0), f"head_{n}")
    box(f"loose_{n}", "loose", (cx - 4, cy - 7, cz + 3.6), (8, 12, 1), loose(8, 12, n % 2))
    for sx in (-1, 1):
        art = loose(4, 9, n % 2)["south"]
        box(f"head_{n}", "tress", (cx + sx * 4.6 - 0.5, cy - 6, cz - 0.5), (1, 9, 4), {"west": art, "east": art[:, ::-1]})

    bone(f"lids_{n}", (cx, cy + 4, cz), parent=f"head_{n}")
    shut = {(1, 3): 2, (2, 3): 2, (5, 3): 2, (6, 3): 2, (1, 4): (92, 56, 78), (2, 4): (92, 56, 78), (5, 4): (92, 56, 78), (6, 4): (92, 56, 78)}
    box(f"lids_{n}", "lids", (cx - 4, cy, cz - 4.1), (8, 8, 1), {"north": paint(8, 8, SKIN, lambda x, y: shut.get((x, y)))})


for side, s in (("right", -1), ("left", 1)):
    root = (s * 6, SHOULDER - 2, 0)
    upper = (6, 0, s * 58)
    bone(f"arm_{side}", root, upper, "torso")
    x = root[0] - 3
    box(f"arm_{side}", "puff", (x, root[1] - 5, -3), (6, 7, 6), solid((6, 7, 6), CLOTH, puff), grow=0.25)
    box(f"arm_{side}", "sleeve", (root[0] - 2, root[1] - 12, -2), (4, 8, 4), solid((4, 8, 4), CLOTH, sleeve))
    ex, ey, ez = turn((0, -11, 0), upper)
    elbow = (root[0] + ex, root[1] + ey, root[2] + ez)
    lower = (38, 0, s * 12)
    bone(f"forearm_{side}", elbow, lower, "torso")
    ax, ay, az = elbow
    box(f"forearm_{side}", "forearm", (ax - 2, ay - 6, az - 2), (4, 8, 4), solid((4, 8, 4), CLOTH, sleeve), grow=-0.05)
    box(f"forearm_{side}", "cuff", (ax - 3, ay - 8, az - 3), (6, 4, 6), solid((6, 4, 6), CLOTH, cuff))
    box(f"forearm_{side}", "hand", (ax - 1.5, ay - 11, az - 1.5), (3, 4, 3), solid((3, 4, 3), SKIN, lambda sd, x, y, w, h: 3 if x < 2 else 2))
    gx, gy, gz = turn((0, -10, 0), lower)
    hand = (ax + gx, ay + gy, az + gz)
    first = 0 if s < 0 else 2
    head(first, hand, (s * -3.4, -3.0), 6, (0, s * 10, s * 4))
    head(first + 1, hand, (s * 4.6, 2.4), 4, (0, s * -14, s * -5))

# ── out ──────────────────────────────────────────────────────────────────

image = Image.fromarray(sheet)
image.save(os.path.join(ASSETS, "textures", "entity", "spirit_lady.png"), optimize=True)
png = io.BytesIO()
image.save(png, "PNG", optimize=True)
model = {
    "meta": {"format_version": "4.10", "model_format": "free", "box_uv": False}, "name": "spirit_lady", "model_identifier": "spirit_lady",
    "visible_box": [4, 4, 2], "resolution": {"width": W, "height": H}, "elements": elements, "outliner": [bones["lady"]],
    "textures": [{"path": "", "name": "spirit_lady.png", "folder": "", "namespace": "", "id": "0", "width": W, "height": H, "uv_width": W, "uv_height": H,
                  "particle": False, "render_mode": "default", "render_sides": "auto", "visible": True, "internal": True, "saved": False, "uuid": ident(),
                  "source": "data:image/png;base64," + base64.b64encode(png.getvalue()).decode()}],
    "animations": [],
}
with open(os.path.join(ASSETS, "bbmodel", "spirit_lady.bbmodel"), "w", encoding="utf-8", newline="\n") as f:
    json.dump(model, f, separators=(",", ":"))
print(f"{len(elements)} elements, {len(bones)} bones, the sheet used down to {shelf[1] + shelf[2]} of {H}")
