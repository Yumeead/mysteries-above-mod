"""Builds the Mental Dragon that looms behind a Visionary's Awe (plan §6.6, docs/pathways/visionary-rework-plan.md).

Run from the repo root: python tools/visionary/mind_dragon.py
Writes mod/src/client/resources/assets/mysteries_above/bbmodel/visionary_mental_dragon.bbmodel and two textures:
textures/entity/visionary_mental_dragon.png (grey-white scales, bone, membrane) and visionary_mental_dragon_signs.png
(the glowing signs and the eyes alone, drawn over the scales and pulsing on their own).

The dragon is built STRAIGHT and is bent by the renderer (client/render/MindDragon): the body is two chains of bones
from the pelvis, forward (chest, neck, head) and back (tail), every segment a bone nested in the one before it, so one
turned segment carries the rest. Each segment is a core ringed with scale plates, a lighter belly and a spike on the
spine. The wings are an arm and a hand with four fingers fanning back from the wrist, the membrane between them filled
row by row in cubes with a scalloped trailing edge.

Blockbench units, y up, front towards -z (north), as vanilla's own models face. Every face samples a tile of the
material it is made of (an atlas, not a box-UV net per cube): four hundred cubes would not fit one net each.
"""
import json
import math
import os
import random
import uuid

from PIL import Image

ROOT = os.path.join("mod", "src", "client", "resources", "assets", "mysteries_above")
SIZE = 128
IDS = random.Random(11)  # stable ids: a regenerated model diffs only where it changed
OFFSETS = random.Random(5)

# Material tiles in the atlas: (x, y, width, height).
TILES = {
    "membrane": (0, 0, 64, 32),
    "bone": (64, 0, 64, 32),
    "scale": (0, 32, 32, 32),
    "plate": (32, 32, 32, 32),
    "belly": (64, 32, 32, 32),
    "spike": (96, 32, 32, 32),
    "horn": (0, 64, 32, 32),
    "tooth": (32, 64, 16, 16),
    "claw": (48, 64, 16, 16),
    "eye": (32, 80, 16, 16),
    "dark": (48, 80, 16, 16),
    "crest": (64, 64, 32, 32),
}


class Bone:
    def __init__(self, name, origin, parent=None):
        self.name = name
        self.origin = origin
        self.cubes = []  # (name, from, to, material, rotation, pivot)
        self.children = []
        if parent is not None:
            parent.children.append(self)

    def cube(self, material, frm, to, rotation=None, pivot=None, name=None):
        lo = [min(frm[i], to[i]) for i in range(3)]
        hi = [max(frm[i], to[i]) for i in range(3)]
        self.cubes.append((name or material, lo, hi, material, rotation, pivot))


# ── the body ────────────────────────────────────────────────────────────────

# (length, half-width, half-height) per segment, from the pelvis forward: chest, then neck.
FRONT = [(8, 7.5, 8.0), (8, 8.0, 8.5), (7, 7.0, 7.5),
         (4.5, 5.0, 5.2), (4.5, 4.5, 4.7), (4.5, 4.1, 4.3), (4.5, 3.8, 4.0), (4, 3.6, 3.8), (4, 3.4, 3.6), (4, 3.3, 3.4)]
# From the pelvis back: the tail, thinning to a whip.
TAIL = [(7, 6.5, 7.0), (6.5, 5.4, 5.8), (6, 4.4, 4.8), (5, 3.5, 3.8), (5, 3.0, 3.3), (4.5, 2.6, 2.9), (4, 2.2, 2.5),
        (4, 1.9, 2.1), (3.5, 1.6, 1.8), (3.5, 1.3, 1.5), (3, 1.1, 1.3), (3, 0.9, 1.1), (3, 0.8, 0.9), (3, 0.7, 0.8)]


def segment(bone, start, length, w, h, direction, spike=True):
    """One ring of the body from z=start, [length] along [direction] (-1 forward, +1 back)."""
    end = start + direction * length
    # The core runs on past the joint into the next ring: bent at the joint, a core that stopped there would open a wedge
    # of sky on the outside of the bend (the neck and tail bend up to ~0.35 rad; tan(0.35) ≈ 0.37).
    overlap = 0.4 * max(w, h)
    bone.cube("scale", (-w, -h, start), (w, h, end + direction * overlap), name="core")
    # Scale plates ringing the back and the flanks, every 2.5: the ribbed look of a dragon's hide.
    z = start
    while abs(z - start) < length - 0.5:
        bone.cube("plate", (-w - 0.6, -h + 1.2, z), (w + 0.6, h + 0.6, z + direction * 1.3))
        z += direction * 2.5
    # The belly: lighter, in bands.
    z = start
    while abs(z - start) < length - 0.3:
        bone.cube("belly", (-w + 1.0, -h - 0.7, z), (w - 1.0, -h + 0.4, z + direction * 1.6))
        z += direction * 2.0
    if spike and h > 1.2:
        mid = start + direction * length * 0.45
        tall = max(1.2, h * 0.55)
        bone.cube("spike", (-0.7, h + 0.6, mid), (0.7, h + 0.6 + tall, mid + direction * 1.6))
        back = -direction * 0.8  # the tip leans towards the tail
        bone.cube("spike", (-0.4, h + 0.6 + tall, mid + back), (0.4, h + 0.6 + tall * 1.8, mid + back + direction * 0.9))
    return end


def head(parent, z):
    """The head at the neck's end, z forward of it; the jaw a bone of its own, hinged at the back."""
    bone = Bone("head", (0, 0, z), parent)
    bone.cube("scale", (-4, -2.5, z), (4, 3, z - 8), name="skull")
    bone.cube("plate", (-4.6, 2, z - 3), (-3.2, 3.6, z - 8.5), name="brow")
    bone.cube("plate", (3.2, 2, z - 3), (4.6, 3.6, z - 8.5), name="brow")
    bone.cube("scale", (-3, -2, z - 8), (3, 1.6, z - 15.5), name="snout")
    bone.cube("crest", (-1.2, 1.6, z - 7.5), (1.2, 2.5, z - 14.5), name="ridge")
    bone.cube("dark", (-2.4, 1.0, z - 14.6), (-1.2, 1.7, z - 15.6), name="nostril")
    bone.cube("dark", (1.2, 1.0, z - 14.6), (2.4, 1.7, z - 15.6), name="nostril")
    bone.cube("eye", (-4.2, 0.6, z - 6.2), (-3.8, 1.8, z - 8.2), name="eye")
    bone.cube("eye", (3.8, 0.6, z - 6.2), (4.2, 1.8, z - 8.2), name="eye")
    # Upper teeth along the snout's lower edge.
    t = z - 8.6
    while t > z - 15.2:
        for side in (-1, 1):
            bone.cube("tooth", (side * 2.4 - 0.35, -3.1, t), (side * 2.4 + 0.35, -2.0, t - 0.7))
        t -= 1.5
    # Two great horns swept back and up from the back of the skull, and a smaller pair below them.
    for side in (-1, 1):
        x, y, zz, s = side * 2.8, 2.6, z - 1.0, 1.7
        for step in range(7):
            bone.cube("horn", (x - s / 2, y, zz), (x + s / 2, y + s, zz + 2.2))
            x += side * 0.35
            y += 1.25
            zz += 1.9
            s = max(0.5, s - 0.2)
        x, y, zz, s = side * 3.9, -0.6, z - 2.0, 1.1
        for step in range(4):
            bone.cube("horn", (x - s / 2, y, zz), (x + s / 2, y + s, zz + 2.0))
            x += side * 0.7
            y -= 0.15
            zz += 1.8
            s = max(0.4, s - 0.2)
        # A fan of thin frill spikes behind the jaw.
        for k, (dy, reach) in enumerate([(-1.5, 4.0), (-2.6, 3.4), (-3.5, 2.8)]):
            bone.cube("crest", (side * 4.0 - 0.25, dy, z - 1.0), (side * (4.0 + reach * 0.5) + 0.25, dy + 0.6, z + reach))
    jaw = Bone("jaw", (0, -2.5, z - 1.5), bone)
    jaw.cube("scale", (-2.8, -4.4, z - 1.5), (2.8, -2.5, z - 14.5), name="jaw")
    jaw.cube("belly", (-2.0, -4.9, z - 2.5), (2.0, -4.4, z - 13.5), name="throat")
    t = z - 9.2
    while t > z - 14.2:
        for side in (-1, 1):
            jaw.cube("tooth", (side * 2.1 - 0.3, -2.5, t), (side * 2.1 + 0.3, -1.6, t - 0.6))
        t -= 1.6
    jaw.cube("spike", (-0.5, -5.6, z - 11), (0.5, -4.4, z - 12.2), name="chin")


def limb(parent, side, name, root, lengths, widths, claws, toes_forward):
    """A leg hanging down from [root]: upper, lower, and a foot of claws, each a bone so it can swing."""
    x, y, z = root
    upper = Bone(f"{name}_{'l' if side > 0 else 'r'}", (x, y, z), parent)
    w0, w1, w2 = widths
    upper.cube("scale", (x - w0, y, z - w0), (x + w0, y - lengths[0], z + w0))
    upper.cube("plate", (x - w0 - 0.5, y - 1, z - w0 - 0.5), (x + w0 + 0.5, y - lengths[0] * 0.55, z + w0 + 0.5))
    y1 = y - lengths[0]
    lower = Bone(upper.name + "_lower", (x, y1, z), upper)
    lower.cube("scale", (x - w1, y1, z - w1), (x + w1, y1 - lengths[1], z + w1))
    y2 = y1 - lengths[1]
    foot = Bone(upper.name + "_foot", (x, y2, z), lower)
    foot.cube("scale", (x - w2, y2, z - w2), (x + w2, y2 - 1.6, z + w2 * 0.6))
    for k in range(claws):
        cx = x + (k - (claws - 1) / 2) * w2 * 0.8
        fz = -1 if toes_forward else 1
        foot.cube("scale", (cx - 0.5, y2 - 1.6, z - fz * 0.2), (cx + 0.5, y2 - 2.6, z - fz * 2.4 * 1))
        foot.cube("claw", (cx - 0.35, y2 - 2.2, z - fz * 2.4), (cx + 0.35, y2 - 3.6, z - fz * 3.2))


# ── the wings ───────────────────────────────────────────────────────────────

ARM = 28
FINGERS = [(8, 44), (33, 47), (58, 41), (84, 33)]  # degrees back from the span, length


def fill(bone, polygon, y, thickness=0.4, cell=1.0):
    """Fills [polygon] (x, z pairs) row by row with thin cubes at height [y]: the membrane."""
    zs = [p[1] for p in polygon]
    z = math.floor(min(zs))
    while z < max(zs):
        mid = z + cell / 2
        xs = []
        for i in range(len(polygon)):
            (x1, z1), (x2, z2) = polygon[i], polygon[(i + 1) % len(polygon)]
            if (z1 <= mid < z2) or (z2 <= mid < z1):
                xs.append(x1 + (mid - z1) * (x2 - x1) / (z2 - z1))
        xs.sort()
        for a, b in zip(xs[::2], xs[1::2]):
            a, b = round(a), round(b)
            if b - a >= 1:
                bone.cube("membrane", (a, y - thickness / 2, z), (b, y + thickness / 2, z + cell))
        z += cell


def scallop(a, b, steps=6, depth=0.18):
    """The trailing edge between two finger tips, bowed in towards the wrist."""
    points = []
    for i in range(1, steps):
        s = i / steps
        x = a[0] + (b[0] - a[0]) * s
        z = a[1] + (b[1] - a[1]) * s
        k = 1 - depth * math.sin(math.pi * s)
        points.append((x * k, z * k))
    return points


def wing(parent, side, shoulder):
    sx, sy, sz = shoulder
    tag = "l" if side > 0 else "r"
    arm = Bone(f"wing_{tag}", shoulder, parent)
    wx = sx + side * ARM
    arm.cube("bone", (sx, sy - 1.3, sz - 1.3), (wx, sy + 1.3, sz + 1.3), name="arm")
    arm.cube("plate", (sx + side * 2, sy - 1.6, sz - 1.6), (sx + side * 9, sy + 1.6, sz + 1.6), name="shoulder")
    arm.cube("bone", (wx - 1.6, sy - 1.6, sz - 1.6), (wx + 1.6, sy + 1.6, sz + 1.6), name="wrist")
    hand = Bone(f"wing_{tag}_hand", (wx, sy, sz), arm)
    tips = []
    for k, (degrees, length) in enumerate(FINGERS):
        a = math.radians(degrees)
        hand.cube("bone", (wx, sy - 0.6, sz - 0.6), (wx + side * length, sy + 0.6, sz + 0.6),
                  rotation=[0, -side * degrees, 0], pivot=[wx, sy, sz], name=f"finger_{k}")
        tip = (side * length * math.cos(a), length * math.sin(a))
        tips.append(tip)
        # A claw at each tip.
        hand.cube("claw", (wx + tip[0] - 0.5, sy - 0.5, sz + tip[1] - 0.5), (wx + tip[0] + 0.5, sy + 0.5, sz + tip[1] + 0.5))
    # The thumb: a hooked claw pointing forward from the wrist.
    hand.cube("claw", (wx - 0.5, sy + 0.8, sz - 1.0), (wx + 0.5, sy + 2.2, sz - 3.4), name="thumb")
    # The hand's membrane: a fan from the wrist through the tips, its edge bowed between them.
    outline = [(0.0, 0.0), tips[0]]
    for a, b in zip(tips, tips[1:]):
        outline += scallop(a, b) + [b]
    fill(hand, [(wx + x, sz + z) for x, z in outline], sy)
    # The arm's membrane: shoulder, wrist, the last finger's tip, down to the flank at the hip.
    last = (wx + tips[-1][0], sz + tips[-1][1])
    flank = (sx - side * 1.0, sz + 26.0)
    inner = [(sx, sz), (wx, sz), last] + scallop((last[0] - sx, last[1] - sz), (flank[0] - sx, flank[1] - sz), depth=0.12)
    inner = inner[:3] + [(sx + x, sz + z) for x, z in inner[3:]] + [flank]
    fill(arm, inner, sy - 0.4)


def build_skeleton():
    root = Bone("dragon", (0, 0, 0))
    # Forward: chest, then neck; the head at the end.
    parent, z = root, 0.0
    chest_starts = []
    for i, (length, w, h) in enumerate(FRONT):
        bone = Bone(f"f{i}", (0, 0, z), parent)
        chest_starts.append(z)
        z = segment(bone, z, length, w, h, -1)
        parent = bone
    head(parent, z)
    # Back: the tail, with a spade of flat plates at its tip.
    parent, z = root, 0.0
    for i, (length, w, h) in enumerate(TAIL):
        bone = Bone(f"t{i}", (0, 0, z), parent)
        z = segment(bone, z, length, w, h, +1, spike=i < len(TAIL) - 2)
        parent = bone
    parent.cube("crest", (-0.3, -2.5, z - 1), (0.3, 2.5, z + 3), name="spade")
    parent.cube("crest", (-0.3, -1.6, z + 3), (0.3, 1.6, z + 4.5), name="spade")
    # Wings from the top of the second chest ring; forelegs under it; hind legs from the pelvis.
    shoulder_bone = root.children[0].children[0]  # f1
    wing(shoulder_bone, +1, (7.5, 7.0, chest_starts[1] - 1.5))
    wing(shoulder_bone, -1, (-7.5, 7.0, chest_starts[1] - 1.5))
    for side in (-1, 1):
        limb(shoulder_bone, side, "arm", (side * 6.0, -6.5, chest_starts[1] - 3.5), (7, 7), (1.8, 1.4, 1.6), 3, True)
        limb(root, side, "leg", (side * 6.2, -4.0, 1.0), (9, 9), (2.8, 1.9, 2.2), 3, True)
    return root


# ── the file ────────────────────────────────────────────────────────────────

def face_uv(material, a, b):
    tx, ty, tw, th = TILES[material]
    w, h = min(max(1, math.ceil(a)), tw), min(max(1, math.ceil(b)), th)
    ox = OFFSETS.randrange(0, tw - w + 1)
    oy = OFFSETS.randrange(0, th - h + 1)
    return [tx + ox, ty + oy, tx + ox + w, ty + oy + h]


def build():
    elements = []

    def emit(bone):
        kids = []
        for name, lo, hi, material, rotation, pivot in bone.cubes:
            dx, dy, dz = (hi[i] - lo[i] for i in range(3))
            uid = str(uuid.UUID(int=IDS.getrandbits(128)))
            faces = {
                "north": face_uv(material, dx, dy), "south": face_uv(material, dx, dy),
                "east": face_uv(material, dz, dy), "west": face_uv(material, dz, dy),
                "up": face_uv(material, dx, dz), "down": face_uv(material, dx, dz),
            }
            elements.append({
                "name": name, "box_uv": False, "rescale": False, "from": lo, "to": hi,
                "origin": list(pivot or bone.origin), "rotation": list(rotation or [0, 0, 0]), "type": "cube", "uuid": uid,
                "faces": {k: {"uv": uv, "texture": 0} for k, uv in faces.items()},
            })
            kids.append(uid)
        kids += [emit(child) for child in bone.children]
        return {"name": bone.name, "origin": list(bone.origin), "rotation": [0, 0, 0],
                "uuid": str(uuid.UUID(int=IDS.getrandbits(128))), "export": True, "visibility": True, "children": kids}

    outliner = [emit(build_skeleton())]
    return {
        "meta": {"format_version": "4.10", "model_format": "free", "box_uv": False},
        "name": "visionary_mental_dragon",
        "resolution": {"width": SIZE, "height": SIZE},
        "elements": elements,
        "outliner": outliner,
        "textures": [],
        "animations": [],
    }


# ── the textures ────────────────────────────────────────────────────────────

def paint():
    rng = random.Random(7)
    scales = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    signs = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))

    def grey(v, a=255, blue=8):
        v = max(0, min(255, int(v)))
        return (v, min(255, v + 2), min(255, v + blue), a)

    def tile(material, colour):
        tx, ty, tw, th = TILES[material]
        for y in range(th):
            for x in range(tw):
                scales.putpixel((tx + x, ty + y), colour(x, y))

    # Scales: staggered rows two pixels high, a light crown and a darker rim to each.
    tile("scale", lambda x, y: grey(222 + (12 if (x + (y // 2) % 2) % 3 == 0 else 0) - (26 if y % 2 else 0) - rng.randint(0, 8)))
    # Plates: wide ribs, bright on top, a dark lip underneath.
    tile("plate", lambda x, y: grey([236, 222, 210, 196, 168][y % 5] - rng.randint(0, 6)))
    # The belly: warmer and lighter, banded.
    tile("belly", lambda x, y: (lambda v: (v + 4, v + 3, v, 255))(240 - (22 if y % 3 == 2 else 0) - rng.randint(0, 5)))
    tile("spike", lambda x, y: grey(200 - y * 2.2 - rng.randint(0, 6), blue=4))
    tile("horn", lambda x, y: grey(190 - (y % 4) * 9 - rng.randint(0, 6), blue=2))
    tile("crest", lambda x, y: grey(206 - (x % 3) * 12 - rng.randint(0, 5)))
    tile("bone", lambda x, y: grey(200 - (16 if x % 7 == 0 else 0) - rng.randint(0, 6)))
    tile("tooth", lambda x, y: (246, 244, 236, 255))
    tile("claw", lambda x, y: grey(96 - y * 2))
    tile("eye", lambda x, y: (176, 214, 255, 255))
    tile("dark", lambda x, y: grey(58))
    # The membrane: pale, see-through, with darker veins running out from the bones.
    tile("membrane", lambda x, y: grey(176, 235, blue=12) if (x + 2 * y) % 9 == 0 else grey(206 - rng.randint(0, 6), 190, blue=14))

    # The signs: short strokes of the pathway's pale blue on the hide, and the eyes, which burn.
    for material in ("scale", "plate", "crest", "horn"):
        tx, ty, tw, th = TILES[material]
        for _ in range(tw * th // 60):
            sx, sy = tx + rng.randrange(tw), ty + rng.randrange(th)
            for dx, dy in rng.choice([[(0, 0), (1, 0), (2, 0)], [(0, 0), (0, 1), (0, 2)], [(0, 0), (1, 1), (2, 2)],
                                      [(0, 0), (1, 0), (1, 1), (1, 2)], [(0, 0), (1, 0), (0, 1)]]):
                px, py = sx + dx, sy + dy
                if tx <= px < tx + tw and ty <= py < ty + th:
                    signs.putpixel((px, py), (190, 216, 255, 255))
    tx, ty, tw, th = TILES["eye"]
    for y in range(th):
        for x in range(tw):
            signs.putpixel((tx + x, ty + y), (220, 238, 255, 255))
    return scales, signs


def main():
    model = build()
    scales, signs = paint()
    with open(os.path.join(ROOT, "bbmodel", "visionary_mental_dragon.bbmodel"), "w", encoding="utf-8") as out:
        json.dump(model, out, indent=1)
    scales.save(os.path.join(ROOT, "textures", "entity", "visionary_mental_dragon.png"))
    signs.save(os.path.join(ROOT, "textures", "entity", "visionary_mental_dragon_signs.png"))
    print(f"cubes: {len(model['elements'])}")


if __name__ == "__main__":
    main()
