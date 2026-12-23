"""Builds the castle of the Spirit World (Door plan 4.3): black, gothic, overgrown with vines, on a rock hanging in the
sea of colour, with the headless lady on its spire.

Run from the repo root: python tools/door/spirit_castle.py
Writes data/mysteries_above/structure/spirit_castle.nbt, an ordinary structure template.
"""
import gzip
import math
import os
import random
import struct

OUT = os.path.join("mod", "src", "main", "resources", "data", "mysteries_above", "structure", "spirit_castle.nbt")
DATA_VERSION = 4903  # 26.2
rng = random.Random(546)

SIDE = 45
MID = SIDE // 2
GROUND = 20  # the courtyard's height over the bottom of the rock
cells = {}


def put(x, y, z, name, **props):
    cells[(x + MID, y + GROUND, z + MID)] = (name, tuple(sorted(props.items())))


def at(x, y, z):
    return cells.get((x + MID, y + GROUND, z + MID))


def clear(x, y, z):
    cells.pop((x + MID, y + GROUND, z + MID), None)


def pick(*weighted):
    names, weights = zip(*weighted)
    return "minecraft:" + rng.choices(names, weights)[0]


def wall():
    return pick(("polished_blackstone_bricks", 66), ("cracked_polished_blackstone_bricks", 12), ("blackstone", 9), ("deepslate_bricks", 8), ("polished_blackstone", 5))


def roof():
    return pick(("deepslate_tiles", 78), ("cracked_deepslate_tiles", 14), ("polished_deepslate", 8))


def rock():
    return pick(("blackstone", 55), ("basalt", 15), ("deepslate", 20), ("tuff", 10))


TRIM = "minecraft:polished_deepslate"
LIGHT = "minecraft:sea_lantern"
GLASS = "minecraft:purple_stained_glass"


def disc(r):
    n = math.ceil(r)
    return [(x, z) for x in range(-n, n + 1) for z in range(-n, n + 1) if x * x + z * z <= r * r]


# ── the rock it stands on ───────────────────────────────────────────────────

def rim(angle):
    return 20.2 + 1.1 * math.sin(angle * 5 + 1) + 0.8 * math.sin(angle * 9 + 2)


for x in range(-MID, MID + 1):
    for z in range(-MID, MID + 1):
        out = math.hypot(x, z) / rim(math.atan2(z, x))
        if out >= 1:
            continue
        teeth = 0.5 + 0.25 * math.sin(x * 0.7) + 0.25 * math.sin(z * 0.8 + 1) * math.sin(x * 0.35)
        depth = int(2 + (1 - out * out) * (8 + 9 * teeth))
        for y in range(-depth, 0):
            put(x, y, z, rock())
        put(x, -1, z, pick(("polished_blackstone_bricks", 4), ("blackstone", 4), ("gravel", 1), ("coarse_dirt", 1)))


# ── parts ───────────────────────────────────────────────────────────────────

def spire(cx, cz, y, r, height, tip=True):
    """A steep round roof with a flared eave and a finial."""
    for x, z in disc(r + 0.9):
        put(cx + x, y, cz + z, TRIM)
    for i in range(1, height):
        k = 1 - i / height
        for x, z in disc(max(0.3, (r + 0.4) * k ** 1.15)):
            put(cx + x, y + i, cz + z, roof())
    if tip:
        put(cx, y + height, cz, "minecraft:polished_blackstone_wall", up="true", north="none", south="none", east="none", west="none", waterlogged="false")
        put(cx, y + height + 1, cz, "minecraft:lightning_rod", facing="up", powered="false", waterlogged="false")


def slit(cx, y, cz, dx, dz, tall):
    """A narrow lit window in a round wall."""
    for i in range(tall):
        put(cx + dx, y + i, cz + dz, GLASS)
        put(cx + dx - (dx > 0) + (dx < 0), y + i, cz + dz - (dz > 0) + (dz < 0), LIGHT)


def tower(cx, cz, y0, y1, r, height, windows=()):
    ring, inner = disc(r), set(disc(r - 1.1))
    for y in range(y0, y1):
        for x, z in ring:
            if (x, z) not in inner:
                put(cx + x, y, cz + z, wall())
        if (y - y0) % 9 == 8:
            for x, z in disc(r + 0.6):
                if (x, z) not in inner:
                    put(cx + x, y, cz + z, TRIM)
    for wy, tall in windows:
        for dx, dz in ((int(r), 0), (-int(r), 0), (0, int(r)), (0, -int(r))):
            slit(cx, wy, cz, dx, dz, tall)
    spire(cx, cz, y1, r, height)


def lancet(x, y, z, axis, half, tall):
    """A tall pointed window: glass flush with the wall, light behind it, a stone mullion and a hood."""
    sx, sz = (1, 0) if axis == "x" else (0, 1)
    nx, nz = (0, 1 if z > 0 else -1) if axis == "x" else (1 if x > 0 else -1, 0)
    for i in range(-half - 1, half + 2):
        top = tall - round(abs(i) ** 1.35)
        for j in range(tall + 2):
            px, pz = x + sx * i, z + sz * i
            if abs(i) <= half and j < top:
                put(px, y + j, pz, TRIM if (i == 0 and half > 1 and j < tall - 3) or j == tall // 2 else GLASS)
                put(px - nx, y + j, pz - nz, LIGHT)
            elif j <= top + 1:
                put(px + nx, y + j, pz + nz, TRIM)


# ── the curtain wall, its towers and its gate ───────────────────────────────

W = 13
for a in range(-W, W + 1):
    for side in (-W, W):
        for x, z, ox, oz in ((a, side, 0, -1 if side > 0 else 1), (side, a, -1 if side > 0 else 1, 0)):
            for y in range(0, 9):
                put(x, y, z, wall())
                if y < 7:
                    put(x + ox, y, z + oz, wall())
            if a % 3 != 0:
                put(x, 9, z, wall())
            if a % 6 == 3:
                put(x - ox, 6, z - oz, TRIM)
                put(x - ox, 5, z - oz, TRIM)
for x in range(-2, 3):
    for y in range(0, 7 - round(abs(x) ** 1.35)):
        for z in (-W, -W + 1):
            clear(x, y, z)
for x in (-4, 4):
    tower(x, -W, 0, 13, 1.6, 8)
for x in (-W, W):
    for z in (-W, W):
        tower(x, z, 0, 21, 3.3, 14, windows=((8, 3), (16, 3)))

# ── the keep ────────────────────────────────────────────────────────────────

K = 7
TOP = 25
for y in range(0, TOP):
    for a in range(-K, K + 1):
        for x, z in ((a, K), (a, -K), (K, a), (-K, a)):
            put(x, y, z, TRIM if y in (0, 12, TOP - 1) else wall())
for x in range(-K, K + 1):
    for z in range(-K, K + 1):
        put(x, TOP, z, TRIM)
for axis, spots in (("x", ((-3, -K), (3, -K), (-3, K), (3, K))), ("z", ((-K, -3), (-K, 3), (K, -3), (K, 3)))):
    for x, z in spots:
        lancet(x, 14, z, axis, 1, 9)
        if not (axis == "x" and z < 0):
            lancet(x, 3, z, axis, 1, 7)
# The great door and the rose over it.
for x in range(-2, 3):
    for y in range(0, 8 - round(abs(x) ** 1.35)):
        clear(x, y, -K)
    put(x, 8 - round(abs(x) ** 1.35), -K - 1, TRIM)
# Buttresses that step in as they rise, each under a pinnacle.
for sx, sz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
    for a in (-K, 0, K):
        if sz == -1 and a == 0:
            continue
        for y in range(0, 19):
            for o in range(1, 3 if y < 10 else 2):
                put(sx * (K + o) + sz * a, y, sz * (K + o) + sx * a, wall())
        px, pz = sx * (K + 1) + sz * a, sz * (K + 1) + sx * a
        put(px, 19, pz, TRIM)
        for y in range(20, 23):
            put(px, y, pz, "minecraft:polished_blackstone_brick_wall", up="true", north="none", south="none", east="none", west="none", waterlogged="false")
# A steep roof on the keep, and a turret at each of its corners.
for i in range(0, 9):
    n = K - i * 0.72
    for x in range(-K, K + 1):
        for z in range(-K, K + 1):
            if max(abs(x), abs(z)) <= n:
                put(x, TOP + 1 + i, z, roof())
for x in (-K, K):
    for z in (-K, K):
        tower(x, z, 15, 30, 1.9, 11, windows=((24, 3),))

# ── the great spire, with a place to stand at the top of it ─────────────────

tower(0, 0, TOP, 47, 3.6, 17, windows=((36, 6),))
SUMMIT = 47 + 13
for y in range(SUMMIT, SUMMIT + 8):
    for x in range(-2, 3):
        for z in range(-2, 3):
            clear(x, y, z)
for x, z in disc(1.5):
    put(x, SUMMIT - 1, z, TRIM)
put(0, SUMMIT - 1, 0, "minecraft:chiseled_polished_blackstone")

# ── the vines ───────────────────────────────────────────────────────────────

SIDES = {"north": (0, -1), "south": (0, 1), "west": (-1, 0), "east": (1, 0)}


def vine(x, y, z):
    held = {side: "true" if (n := at(x + dx, y, z + dz)) and "vine" not in n[0] and "lightning" not in n[0] else "false" for side, (dx, dz) in SIDES.items()}
    return held if "true" in held.values() else None


walls = [(x - MID, y - GROUND, z - MID) for x, y, z in list(cells)]
for x, y, z in walls:
    # They climb the lower walls thickly and the towers thinly, and hang off the rock.
    chance = 0.05 if y < 0 else 0.055 if y < 14 else 0.03 if y < 32 else 0.012
    for dx, dz in SIDES.values():
        if at(x + dx, y, z + dz) or rng.random() > chance or math.hypot(x, z) < 6.5 and y < 14:
            continue
        for i in range(rng.randint(3, 11)):
            spot = (x + dx, y - i, z + dz)
            if at(*spot):
                break
            held = vine(*spot)
            if held is None:
                # Past the wall's foot it goes on hanging from itself.
                if i == 0:
                    break
                held = last
            last = held
            put(*spot, "minecraft:vine", up="false", **held)

# ── writing it down ─────────────────────────────────────────────────────────


def s(text):
    raw = text.encode()
    return struct.pack(">H", len(raw)) + raw


def tag(kind, name, body):
    return bytes([kind]) + s(name) + body


def ints(name, *values):
    return tag(9, name, bytes([3]) + struct.pack(">i", len(values)) + b"".join(struct.pack(">i", v) for v in values))


def doubles(name, *values):
    return tag(9, name, bytes([6]) + struct.pack(">i", len(values)) + b"".join(struct.pack(">d", v) for v in values))


low = min(y for _, y, _ in cells)
cells = {(x, y - low, z): v for (x, y, z), v in cells.items() if 0 <= x < SIDE and 0 <= z < SIDE}
high = max(y for _, y, _ in cells) + 8
palette = {}
blocks = b""
for (x, y, z), state in sorted(cells.items()):
    index = palette.setdefault(state, len(palette))
    blocks += ints("pos", x, y, z) + tag(3, "state", struct.pack(">i", index)) + b"\0"
states = b""
for name, props in palette:
    states += tag(8, "Name", s(name))
    if props:
        states += tag(10, "Properties", b"".join(tag(8, k, s(v)) for k, v in props) + b"\0")
    states += b"\0"
summit = SUMMIT + GROUND - low
lady = (
    doubles("pos", MID + 0.5, summit, MID + 0.5) + ints("blockPos", MID, summit, MID)
    + tag(10, "nbt", tag(8, "id", s("mysteries_above:spirit_dweller")) + tag(8, "Kind", s("LADY")) + b"\0") + b"\0"
)
root = (
    tag(3, "DataVersion", struct.pack(">i", DATA_VERSION)) + ints("size", SIDE, high, SIDE)
    + tag(9, "palette", bytes([10]) + struct.pack(">i", len(palette)) + states)
    + tag(9, "blocks", bytes([10]) + struct.pack(">i", len(cells)) + blocks)
    + tag(9, "entities", bytes([10]) + struct.pack(">i", 1) + lady)
)
with open(OUT, "wb") as f:
    f.write(gzip.compress(bytes([10]) + s("") + root + b"\0", mtime=0))
print(f"{len(cells)} blocks, {len(palette)} states, {SIDE}x{high}x{SIDE}, the courtyard at {GROUND - low}, the lady at {summit}")
