"""Builds the Mental Dragon that looms behind a Visionary's Awe (plan §6.6, docs/pathways/visionary-rework-plan.md).

Run from the repo root: python tools/visionary/mind_dragon.py
Writes mod/src/client/resources/assets/mysteries_above/bbmodel/visionary_mental_dragon.bbmodel and two textures:
textures/entity/visionary_mental_dragon.png (grey-white scales) and visionary_mental_dragon_signs.png (the glowing signs
alone, drawn over the scales and pulsing on their own).

The dragon rears up: tail on the ground behind, body upright, neck bent forward over whoever stands in front of it, the
wings spread wide. Blockbench units, y up, front towards -z (north), as vanilla's own models face.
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

# name, from, to  — grouped into bones below.
BODY = [
    ("torso", (-5, 6, -3), (5, 26, 5)),
    ("chest", (-4, 8, -4), (4, 22, -3)),
    ("crest_1", (-0.5, 10, 5), (0.5, 14, 7)),
    ("crest_2", (-0.5, 16, 5), (0.5, 20, 7.5)),
    ("crest_3", (-0.5, 22, 5), (0.5, 26, 7)),
    ("leg_l", (2, 0, -2), (5, 8, 3)),
    ("leg_r", (-5, 0, -2), (-2, 8, 3)),
    ("arm_l", (5, 15, -6), (7, 22, -1)),
    ("arm_r", (-7, 15, -6), (-5, 22, -1)),
]
TAIL = [
    ("tail_1", (-2, 0, 4), (2, 4, 12)),
    ("tail_2", (-1.5, 0, 12), (1.5, 3, 20)),
    ("tail_3", (-1, 0, 20), (1, 2, 27)),
    ("tail_tip", (-0.5, 0, 27), (0.5, 1, 31)),
]
NECK = [
    ("neck_1", (-2.5, 25, -4), (2.5, 31, 1)),
    ("neck_2", (-2, 30, -9), (2, 35, -3)),
    ("crest_4", (-0.5, 31, -1), (0.5, 34, 1)),
]
HEAD = [
    ("skull", (-3.5, 33, -17), (3.5, 39, -8)),
    ("snout", (-2.5, 33, -23), (2.5, 37, -17)),
    ("jaw", (-2.5, 31, -22), (2.5, 33, -10)),
    ("horn_l", (2.5, 38, -11), (3.5, 44, -9)),
    ("horn_r", (-3.5, 38, -11), (-2.5, 44, -9)),
    ("brow_l", (3.5, 36, -15), (4.5, 38, -11)),
    ("brow_r", (-4.5, 36, -15), (-3.5, 38, -11)),
]
WING_L = [
    ("bone_l", (5, 23, 1), (27, 25, 3)),
    ("finger_l1", (25, 9, 1.5), (27, 23, 2.5)),
    ("finger_l2", (16, 11, 1.5), (17, 23, 2.5)),
    ("membrane_l", (5, 9, 1.75), (25, 23, 2.25)),
]
WING_R = [
    ("bone_r", (-27, 23, 1), (-5, 25, 3)),
    ("finger_r1", (-27, 9, 1.5), (-25, 23, 2.5)),
    ("finger_r2", (-17, 11, 1.5), (-16, 23, 2.5)),
    ("membrane_r", (-25, 9, 1.75), (-5, 23, 2.25)),
]

# bone name, pivot, rest rotation, cubes, children
SKELETON = ("dragon", (0, 0, 0), (0, 0, 0), BODY, [
    ("tail", (0, 2, 4), (0, 0, 0), TAIL, []),
    ("wing_l", (5, 24, 2), (0, -25, 18), WING_L, []),
    ("wing_r", (-5, 24, 2), (0, 25, -18), WING_R, []),
    ("neck", (0, 26, 0), (0, 0, 0), NECK, [
        ("head", (0, 34, -7), (18, 0, 0), HEAD, []),
    ]),
])


class Packer:
    """Shelf-packs each cube's box-UV net into the sheet."""

    def __init__(self):
        self.x = 0
        self.y = 0
        self.shelf = 0
        self.rects = []

    def place(self, w, h):
        if self.x + w > SIZE:
            self.x, self.y, self.shelf = 0, self.y + self.shelf, 0
        at = (self.x, self.y)
        self.x += w
        self.shelf = max(self.shelf, h)
        assert self.y + h <= SIZE, "the dragon no longer fits its sheet"
        self.rects.append((at[0], at[1], w, h))
        return at


def faces(origin_uv, size):
    u, v = origin_uv
    w, h, d = size
    return {
        "north": [u + d, v + d, u + d + w, v + d + h],
        "east": [u, v + d, u + d, v + d + h],
        "south": [u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h],
        "west": [u + d + w, v + d, u + 2 * d + w, v + d + h],
        "up": [u + d, v, u + d + w, v + d],
        "down": [u + d + w, v, u + d + 2 * w, v + d],
    }


def build():
    packer = Packer()
    elements = []

    def bone(node):
        name, pivot, rotation, cubes, children = node
        kids = []
        for cube_name, frm, to in cubes:
            size = [max(1, math.ceil(to[i] - frm[i])) for i in range(3)]
            w, h, d = size
            at = packer.place(2 * d + 2 * w, d + h)
            uid = str(uuid.UUID(int=IDS.getrandbits(128)))
            elements.append({
                "name": cube_name, "box_uv": False, "rescale": False, "from": list(frm), "to": list(to),
                "origin": list(pivot), "rotation": [0, 0, 0], "type": "cube", "uuid": uid,
                "faces": {k: {"uv": uv, "texture": 0} for k, uv in faces(at, size).items()},
            })
            kids.append(uid)
        kids += [bone(child) for child in children]
        return {"name": name, "origin": list(pivot), "rotation": list(rotation), "uuid": str(uuid.UUID(int=IDS.getrandbits(128))),
                "export": True, "visibility": True, "children": kids}

    outliner = [bone(SKELETON)]
    model = {
        "meta": {"format_version": "4.10", "model_format": "free", "box_uv": False},
        "name": "visionary_mental_dragon",
        "resolution": {"width": SIZE, "height": SIZE},
        "elements": elements,
        "outliner": outliner,
        "textures": [],
        "animations": [],
    }
    return model, packer.rects


def paint(rects):
    """Grey-white scales, a darker rim at every cube's edge, and pale signs scattered over the body."""
    rng = random.Random(7)
    scales = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    signs = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    for (x0, y0, w, h) in rects:
        for y in range(y0, y0 + h):
            for x in range(x0, x0 + w):
                # Overlapping rows of scales, each a little lighter at its crown.
                row = (y // 2) % 2
                crown = ((x + row) % 3 == 0)
                shade = 214 + (16 if crown else 0) - rng.randint(0, 14)
                edge = x in (x0, x0 + w - 1) or y in (y0, y0 + h - 1)
                if edge:
                    shade -= 34
                scales.putpixel((x, y), (shade, shade + 2, min(255, shade + 8), 255))
        # Signs: short strokes and dots of the pathway's pale blue, a few per cube face.
        for _ in range(max(1, (w * h) // 40)):
            sx, sy = x0 + rng.randrange(w), y0 + rng.randrange(h)
            for dx, dy in rng.choice([[(0, 0), (1, 0), (2, 0)], [(0, 0), (0, 1), (0, 2)], [(0, 0), (1, 1)], [(0, 0)],
                                      [(0, 0), (1, 0), (1, 1), (1, 2)]]):
                px, py = sx + dx, sy + dy
                if x0 <= px < x0 + w and y0 <= py < y0 + h:
                    signs.putpixel((px, py), (190, 216, 255, 255))
    return scales, signs


def main():
    model, rects = build()
    scales, signs = paint(rects)
    with open(os.path.join(ROOT, "bbmodel", "visionary_mental_dragon.bbmodel"), "w", encoding="utf-8") as out:
        json.dump(model, out, indent=1)
    scales.save(os.path.join(ROOT, "textures", "entity", "visionary_mental_dragon.png"))
    signs.save(os.path.join(ROOT, "textures", "entity", "visionary_mental_dragon_signs.png"))
    print(f"cubes: {len(model['elements'])}")


if __name__ == "__main__":
    main()
