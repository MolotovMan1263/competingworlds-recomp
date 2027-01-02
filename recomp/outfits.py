# SPDX-License-Identifier: GPL-3.0-or-later
"""Outfits that only later versions of the game have, made from your own Steam copy for the GameCube version.

An outfit is a model with its skeleton and pictures. Steam's are in another format, so this writes new GameCube files. What
the Steam version keeps elsewhere, such as the shadow and the swords, comes from an outfit of the same character on the disc.
The new files go into the same file as the story scenes, see extras.py. They take the place of someone's normal clothes.
"""
import collections
import functools
import hashlib
import math
import re
import struct
from pathlib import Path

from .extras import ExtraError, unpack_room

PEOPLE = "lloyd", "collet", "genius", "refill", "shihna", "zelosz", "presea", "regal", "kratos"  # as the discs call them
SETS = 9, 20  # Steam's numbers of the two sets: the one of the PS2 version, and one with characters of other Tales games
# For each character, in the field and in battle, for both sets: the model, its points, its pictures by their number, and a hash of all.
_MODELS = """
cecf88d0 ceca803b 0:d0d54500 1:8f3e8485 2:649940bc 4:77bb6498 d3d0a1b652ae7caf
6d4114f0 6d41cc5b 0:8e92031c 1:93eb3b86 2:4b9be2a7 4:2285bd4c ad27231bdcabecd0
6ae0942f 6ae1b40a 0:71181495 1:1a647074 2:d956565e 8:f39716d9 2779e7a7df06b331
6d66fb5b 6d6b8c7c 0:fc2978a6 1:bd2dcb00 2:29c89b63 8:dc39b54b e5da9975ec41d66a
6acb35a5 6ac86894 0:5a3e23d9 1:7b91ff7f 2:e4fa25b1 3:f36fc82e cbab12c7582b8b3e
55436a6a 55424d53 0:79ce8ce3 1:bf1c24fd 2:a0bf7298 3:2c562509 2369bd99db704667
9b12a2b7 9b13086b 1:85368abe 2:9eed9f0f 3:acea100c 0:7b8e24a5 4:e51516ff d6d0a4c4c62a80aa
9802506c 981c27c1 1:6747740e 2:e0450e97 3:51eee6f9 0:07ae26ef 4:b050a8f2 ba4a4230afa7ed09
6601ad3d 66069978 0:08a813ae 1:e4744544 2:2f90ac78 337f75827002e241
1bdd1567 1bc88aec 0:9342788c 1:db1f02b7 2:e9fd54a0 e22cc425ddafcb32
8b594510 8b581d1b 0:72f7dfc8 1:f38e1582 2:67bf036e 8698f17dee2d6192
a72d3215 a72c8c7e 0:669ed3b8 1:1f8276b8 2:ab761cd2 2fe6eca77be162bd
5a063cdd 5a075939 0:e676b7d2 1:564dc982 2:c2421651 9fa7bad42a009710
03cbd663 03cbeb37 0:e676b7d2 1:564dc982 2:c2421651 d40922bf6dddfd31
6b401bf2 6b4136db 0:90239a10 1:6312a756 2:59760d4d 056377a6fa7b99ad
99126a09 99124cfe 0:b545ef02 1:78697662 2:d5ea4960 f5a1333e109c9519
0286c104 028365cb 0:261131f8 1:fb07464b 2:29e37858 914351307f67da07
644283d3 644f87f4 0:7fbcd51e 1:ddcbfceb 2:db3d2225 d67b71899ffec817
0cc48f5f 0cfdd642 0:a0f0413c 3:a20a8d92 2:6c452e13 1:30216dd7 7a9c1981c166a2c9
514a82af 514ae093 0:b0afbe08 3:f9236ae2 2:78a5a699 1:2162506a e8dc4558c7d683a3
306174dc 30619644 0:e37b590f 1:ba04556d 3:e6745813 4:02ed7e3b 13d7fd5ffd7fea38
32c952d1 32b06bf8 0:56a5f03d 1:b61c2c3c 2:18c22169 4:3b3cbf49 867dad9a2fe1e383
ef34976c ef34b694 4:e5feb2ca 3:c2a11966 0:f5a74fc6 1:616de4c2 35840ba941afa55d
d3b0b0c8 d3b11705 4:12ef3f6d 3:d971ee7d 0:82cd0fa5 1:3188473c 8e8d7db3d47aed09
0e1788b7 0e132f6c 0:92420046 1:4b89cc13 3:d9c7f678 b1de8f36d9718fe2
52576046 52507f5f 0:fbd35273 1:a9ee8497 3:90ce0ab7 d023d4d6fd1c31e4
d3d2be2b d3d2d8fc 2:c8255a7a 0:b5abf5e7 1:f6bb17d5 3:6bc2e14f 02b3215ef80b3fa5
ecb2ec7c ecb5de7f 2:2c408d41 0:43f06aa5 1:b470e37c 3:0743cfe3 92bda986e3d265cb
ca09386e ca451a73 0:3b9bc903 1:8548731c 2:141a2bd0 1c3e750969aadfdc
1842d916 1845b113 0:6ea7058b 1:c6861146 2:5f0106a0 d56b084c10880c6a
15edb1d3 15ed401a 0:c3cd461f 1:d9bd4af7 2:4e5802ea f7ca6bb678e80019
50f14821 50f19e8a 0:917faed4 1:6a6a5036 2:09975837 4333c225572da8d3
327d0a45 326c3cda 0:46315071 1:8ebb2824 2:e34e3ac6 4:5db86f74 2a71dd6d7fc590ff
8c1b3dbe 8c1edd33 0:102ed0eb 1:90077ae0 2:44c78dd6 4:9891624b 0fa9735a08b05b04
66f5ccbc 66f4229b 1:92060e55 0:9b39eaa1 2:9b5f5a85 3:62f05cb2 4:9c4b37cd 7b27fb974abc355d
f1bb78e0 f1ba9f74 1:405bf1e0 0:98a14b2d 2:4bb2c179 3:0386c113 4:7ab33d9b 8b5cf779aef07b79
"""
WITH_SECOND_BATTLE_FILE = "collet", "zelosz", "presea", "kratos"  # the game takes number 3 instead at some points of the story
EYES, MOUTH, BODY, GLASS = range(4)
SIZES = {BODY: (256, 256), MOUTH: (64, 256), EYES: (64, 512), GLASS: (32, 128)}  # that the game expects
CMPR, RGB5A3 = 14, 5
UV_STEP, POINT_STEP, NORMAL_STEP = 4096, 128, 16384
OUTLINE = 1.0  # how far the black outline is outside of the model
NONE = 0xFFFF


def _unpack(form, data, at=0):
    return struct.unpack_from(form, data, at)


def _text(data, at):
    return data[at:data.index(b"\0", at)]


def _pad(data, size=32):
    return data + bytes(-len(data) % size)


def models():
    """(character, set, in battle): (the model, its points, {number: picture}, hash)"""
    found = {}
    for i, line in enumerate(_MODELS.strip().splitlines()):
        model, points, *pictures, check = line.split()
        pictures = {int(number): int(name, 16) for number, name in (one.split(":") for one in pictures)}
        found[PEOPLE[i // 4], SETS[i // 2 % 2], bool(i % 2)] = int(model, 16), int(points, 16), pictures, check
    return found


# ---------------------------------------------------------------- Steam's format

class Model:
    """A model of the Steam version. Its numbers are little endian."""

    def __init__(self, data, points, pictures):
        self.data, self.points = data, points
        self.places = [0x10 + 4 * i + place for i, place in enumerate(_unpack("<13I", data, 0x10))]
        self.meshes = list(self._read_meshes(pictures))
        self.bones = list(self._read_bones())

    def _linked(self, at):
        return at + _unpack("<I", self.data, at)[0]

    def _read_bones(self):
        data, at = self.data, self.places[1]
        ids, parents, names, matrices = (self._linked(at + place) for place in (0x18, 0x20, 0x30, 0x40))
        for i in range(_unpack("<I", data, at + 0x14)[0]):
            yield {"id": _unpack("<i", data, ids + 4 * i)[0], "parent": _unpack("<i", data, parents + 4 * i)[0],
                   "name": _text(data, self._linked(names + 4 * i)).decode(), "matrix": _unpack("<16f", data, matrices + 64 * i)}

    def _read_meshes(self, pictures):
        data, at = self.data, self.places[7]
        palette = _unpack(f"<{_unpack('<I', data, at + 0x24)[0]}I", data, self._linked(at + 0x20))
        first = self._linked(at + 0x18)
        for i in range(_unpack("<I", data, at + 0x1C)[0]):
            head = first + 28 * i
            fields = _unpack("<7I", data, head)
            picture = self._picture(fields[2] >> 16)
            if fields[6] < 0x20 or picture is None:  # nothing in it
                continue
            place = head + 20 + fields[5]
            count, indexes, uv_at, index_at, *weighted = _unpack("<HH6I", data, place)
            place += 28
            points = []
            for weights, number in enumerate(weighted):  # points with one bone, then those with two, three and four
                for _ in range(number):
                    shares = _unpack(f"<{weights}f", data, place + 28)
                    shares += 1 - sum(shares),
                    main = max(range(len(shares)), key=lambda k: shares[k])
                    points.append((_unpack("<3f", data, place), _unpack("<3f", data, place + 12), palette[data[place + 24 + main]]))
                    place += 28 + 4 * weights
            uvs = [_unpack("<2f", self.points, uv_at + 12 * k + 4) for k in range(count)]
            strip = _unpack(f"<{indexes}H", self.points, index_at)
            faces = []
            for k, (a, b, c) in enumerate(zip(strip, strip[1:], strip[2:])):
                if a != b and b != c and a != c:
                    faces.append((b, a, c) if k % 2 else (a, b, c))
            yield {"picture": pictures[picture], "points": points, "uvs": uvs, "faces": faces}

    def _picture(self, material):
        """The number of its picture"""
        data, at = self.data, self.places[8] + 0x18
        tables = [self._linked(at + 8 * i) for i in range(7)]
        fields = _unpack("<10I", data, tables[0] + 40 * material)
        if not fields[2] & 0xFFFF:
            return None
        name = tables[6] + 8 * _unpack("<3H", data, tables[1] + 6 * (fields[3] & 0xFFFF))[1]
        return int(_text(data, self._linked(name))[-3:])


class Picture:
    def __init__(self, data):
        self.data = data[4:]
        self.height, self.width = _unpack("<2I", self.data, 12)
        self.kind = self.data[84:88]
        self.block = 8 if self.kind == b"DXT1" else 16

    @property
    def role(self):
        size = self.width, self.height
        if size == (32, 128) or (size == (64, 256) and self.kind == b"DXT5"):
            return GLASS
        return {(256, 1024): MOUTH, (128, 1024): EYES, (256, 256): BODY}.get(size)

    def smaller(self, width, height):
        """The smaller version of this size, which is stored too"""
        at, now = 128, (self.width, self.height)
        while now != (width, height):
            at += now[0] * now[1] * self.block // 16
            now = now[0] // 2, now[1] // 2
            if now[0] < width:
                raise ExtraError("A picture of an outfit has the wrong size.")
        return self.data[at:at + width * height * self.block // 16]


def _rgb(color):
    return (color >> 11) * 255 // 31, (color >> 5 & 63) * 255 // 63, (color & 31) * 255 // 31


def _cmpr(data, block, width, height):
    """GameCube's own version of these blocks, in groups of four. Transparency is lost."""
    reverse = [int.from_bytes(bytes([sum((byte >> 2 * k & 3) << 6 - 2 * k for k in range(4))])) for byte in range(256)]
    swap = [sum((1, 0, 3, 2)[byte >> 2 * k & 3] << 2 * k for k in range(4)) for byte in range(256)]
    out, across = [], width // 4
    for y in range(0, height // 4, 2):
        for x in range(0, across, 2):
            for down, right in ((0, 0), (0, 1), (1, 0), (1, 1)):
                at = ((y + down) * across + x + right) * block + block - 8
                one, two = _unpack("<2H", data, at)
                steps = data[at + 4:at + 8]
                if block == 16 and one < two:  # here this order would mean other steps between the colors
                    one, two, steps = two, one, bytes(swap[byte] for byte in steps)
                elif block == 16 and one == two:
                    steps = bytes(4)
                out.append(struct.pack(">2H", one, two) + bytes(reverse[byte] for byte in steps))
    return b"".join(out)


def _rgb5a3(data, width, height):
    """For pictures that are partly transparent"""
    pixels = [0] * (width * height)
    for block in range(width * height // 16):
        left, top, at = block % (width // 4) * 4, block // (width // 4) * 4, 16 * block
        a, b, bits = data[at], data[at + 1], int.from_bytes(data[at + 2:at + 8], "little")
        alphas = [a, b, *([((7 - i) * a + i * b) // 7 for i in range(1, 7)] if a > b else [((5 - i) * a + i * b) // 5 for i in range(1, 5)] + [0, 255])]
        one, two, steps = _unpack("<2HI", data, at + 8)
        one, two = _rgb(one), _rgb(two)
        colors = [one, two, [(2 * i + j) // 3 for i, j in zip(one, two)], [(i + 2 * j) // 3 for i, j in zip(one, two)]]
        for i in range(16):
            (red, green, blue), alpha = colors[steps >> 2 * i & 3], alphas[bits >> 3 * i & 7]
            pixels[(top + i // 4) * width + left + i % 4] = (
                0x8000 | red >> 3 << 10 | green >> 3 << 5 | blue >> 3 if alpha >= 0xE0 else alpha >> 5 << 12 | red >> 4 << 8 | green >> 4 << 4 | blue >> 4)
    tiles = (pixels[(y + row) * width + x:(y + row) * width + x + 4] for y in range(0, height, 4) for x in range(0, width, 4) for row in range(4))
    return b"".join(struct.pack(">4H", *four) for four in tiles)


# ---------------------------------------------------------------- the GameCube's format

def _skeleton(data, at):
    """Each bone's name, and its entry: the place of its position, four links, the object on it, its number, and two switches"""
    count, size, names = _unpack(">H", data, at + 6)[0], *_unpack(">2I", data, at + 24)
    return [(name.decode(), _unpack(">5I2H2B", data, at + 0x20 + 28 * i))
            for i, name in enumerate(data[at + names:at + names + size].split(b"\0")[:count])]


class Outfit:
    """An outfit from the disc: the model and then its outline, each a geometry and a skeleton"""

    def __init__(self, name, data, whole=None):
        self.name, self.data, self.whole = name, data, whole
        self.pictures = 0x20 + _unpack(">I", data, 0x20)[0]
        self.skeleton = 0x20 + _unpack(">I", data, 0x24)[0]
        self.outline = _unpack(">I", data, 8)[0]
        self.outline_skeleton = self.outline + _unpack(">I", data, self.outline + 4)[0]
        self.bones = _skeleton(data, self.skeleton)
        self.roles = data[0x2C:0x30]  # the picture with the eyes and so on, counted from 1


def _short(name):
    """Without the numbers that say how much a bone swings"""
    return re.split(r"_(?:POW|DT|BB)(?=-?X?\d)", name.upper())[0]


def _nice(name):
    """Writes a name of the Steam version, which is in capitals, like the discs do"""
    name = re.sub(r"_(POW|DT|BB)((?:X2D)?\d+)E(\d+)", lambda m: "_" + m[1].capitalize() + m[2].replace("X2D", "-") + "e" + m[3], name)
    start, *rest = re.split(r"(_Pow.*)", name, maxsplit=1)

    def write(word):
        if re.fullmatch(r"AB|ROOT|FP|NR|L|R|\d*", word) or word.startswith("Pow"):
            return word
        return word.capitalize() if word in ("BONE", "DUMMY") else word.lower()
    return "_".join(map(write, start.split("_"))) + "".join(rest)


def _in_order(bones, outfits):
    """Branch by branch, with the branches in the discs' order"""
    place = {}
    for outfit in outfits:
        for i, (name, _) in enumerate(outfit.bones):
            place.setdefault(_short(name), i)
    children = collections.defaultdict(list)
    for bone in bones:
        children[bone["parent"]].append(bone)
    done = []

    def add(bone):
        done.append(bone)
        last, order = -1, []
        for child in children[bone["id"]]:
            last = place.get(_short(child["name"]), last + .01)
            order.append((last, len(order), child))
        for *_, child in sorted(order, key=lambda one: one[:2]):
            add(child)
    add(bones[0])
    if len(done) != len(bones):
        raise ExtraError("The skeleton of an outfit is incomplete.")
    return done


def _mirrored(matrix):
    """The axes and the place. The GameCube's z goes the other way."""
    sign = 1, 1, -1
    return [[matrix[4 * row + i] * sign[row] * sign[i] for i in range(3)] for row in range(3)], [matrix[12], matrix[13], -matrix[14]]


def _relative(child, parent):
    (turn, place), (base, origin) = child, parent
    way = [place[i] - origin[i] for i in range(3)]
    return ([[sum(turn[row][k] * base[i][k] for k in range(3)) for i in range(3)] for row in range(3)],
            [sum(way[k] * base[i][k] for k in range(3)) for i in range(3)])


def _quaternion(axes):
    m = [[axes[i][row] for i in range(3)] for row in range(3)]
    trace = m[0][0] + m[1][1] + m[2][2]
    if trace > 0:
        s = math.sqrt(trace + 1) * 2
        q = (m[2][1] - m[1][2]) / s, (m[0][2] - m[2][0]) / s, (m[1][0] - m[0][1]) / s, s / 4
    else:
        i = max(range(3), key=lambda k: m[k][k])
        j, k = (i + 1) % 3, (i + 2) % 3
        s = math.sqrt(max(0, 1 + m[i][i] - m[j][j] - m[k][k])) * 2
        v = [0, 0, 0]
        v[i], v[j], v[k] = s / 4, (m[j][i] + m[i][j]) / s, (m[k][i] + m[i][k]) / s
        q = *v, (m[k][j] - m[j][k]) / s
    return q if q[3] >= 0 else tuple(-x for x in q)


def _pack_skeleton(bones, names, old, name):
    """old is the skeleton from the disc, which says what hangs on the bones."""
    number = {bone["id"]: i for i, bone in enumerate(bones)}
    parents = [number.get(bone["parent"]) for bone in bones]
    children = collections.defaultdict(list)
    for i, parent in enumerate(parents):
        children[parent].append(i)
    old, matrices = dict(old), [_mirrored(bone["matrix"]) for bone in bones]
    first = 0x20 + 28 * len(bones)
    entries, positions = b"", b""
    for i, parent in enumerate(parents):
        family, at = children[parent], 0
        own = family.index(i)
        hanging, inherits, order = (old[names[i]][5], *old[names[i]][7:9]) if names[i] in old else (NONE, 1, 0)
        if parent is not None:
            turn, way = _relative(matrices[i], matrices[parent])
            turn = _quaternion(turn)
            turned = max(map(abs, turn[:3])) > 1e-6
            at = first + len(positions)
            positions += struct.pack(">B3x12f", 12 if turned else 8, 1, 1, 1, *(turn if turned else (0, 0, 0, 1)), *way, 0, 0)
        links = (family[own - 1] if own else None, family[own + 1] if own + 1 < len(family) else None, parent, children[i][0] if children[i] else None)
        entries += struct.pack(">5I2H2B2x", at, *(0x20 + 28 * link if link is not None else 0 for link in links), hanging, i, inherits, order)
    all_names = b"".join(name.encode() + b"\0" for name in names)
    geometry_name = first + len(positions)
    label = name[:6] + b".gpl\0"
    names_at = geometry_name + len(label) + 7 & ~7
    head = struct.pack(">I2H6I", 8092000, 0, len(bones), 12, 0x20, geometry_name, 0, len(all_names), names_at)
    return _pad((head + entries + positions + label).ljust(names_at, b"\0") + all_names)


def _strips(faces):
    """Joins triangles to strips, which take less room"""
    edges = collections.defaultdict(list)
    for i, (a, b, c) in enumerate(faces):
        edges[a, b].append((i, c))
        edges[b, c].append((i, a))
        edges[c, a].append((i, b))
    used, strips = [False] * len(faces), []
    for i, face in enumerate(faces):
        if used[i]:
            continue
        best, best_faces = (), ()
        for turn in range(3):
            strip, taken = [*face[turn:], *face[:turn]], [i]
            while True:
                edge = (strip[-1], strip[-2]) if len(strip) % 2 else (strip[-2], strip[-1])
                fits = next(((k, point) for k, point in edges.get(edge, ()) if not used[k] and k not in taken), None)
                if not fits:
                    break
                taken.append(fits[0])
                strip.append(fits[1])
            if len(strip) > len(best):
                best, best_faces = strip, taken
        for k in best_faces:
            used[k] = True
        strips.append(best)
    return strips


def _groups(faces, bones):
    """The GameCube knows 10 bones at a time. Groups triangles so that each group needs no more."""
    left, groups = collections.defaultdict(list), []
    for face in faces:
        left[frozenset(bones[point] for point in face)].append(face)
    while left:
        start = max(left, key=lambda s: (len(s), len(left[s])))
        needed, group = set(start), list(left.pop(start))
        while left:
            best = min(left, key=lambda s: (len(s - needed), -len(s & needed), -len(left[s])))
            if len(needed | best) > 10:
                fitting = [s for s in left if len(needed | s) <= 10]
                if not fitting:
                    break
                best = min(fitting, key=lambda s: len(s - needed))
            needed |= best
            group += left.pop(best)
        groups.append((sorted(needed), group))
    return groups


def _fixed(numbers, shift):
    return [max(-32768, min(32767, round(number * (1 << shift)))) for number in numbers]


def _pack_geometry(name, faces, bones, points, normals, uvs, others, base):
    """faces: {picture: triangles of (point, normal, uv)}. others: the other objects, ready. base: where this is going to be,
    because the graphics chip only reads from places that are a multiple of 32."""
    objects = 20 + 8 * (1 + len(others))
    out = bytearray(0x18) + struct.pack(">IH2B", 0x20, len(points), 0x37, 3)
    for point in points:
        out += struct.pack(">3h", *_fixed(point, 7))
    out = bytearray(_pad(out, 4))
    color_at = len(out)
    out += struct.pack(">IH2B", color_at + 8, 1, 0, 3) + b"\xFF\xFF\xFF\0"
    uv_at = 0
    if uvs:
        shift, largest = 14, max(abs(number) for uv in uvs for number in uv)
        while largest * (1 << shift) > 32767:
            shift -= 1
        uv_at = len(out)
        out += struct.pack(">IH2B2I", uv_at + 16, len(uvs), 0x30 | shift, 2, 0, 0)
        for uv in uvs:
            out += struct.pack(">2h", *_fixed(uv, shift))
    normal_at = len(out)
    out += struct.pack(">IH2Bf", normal_at + 12, len(normals), 0x3E, 3, 25.0)
    for normal in normals:
        out += struct.pack(">3h", *_fixed(normal, 14))
    out = bytearray(_pad(out, 4))

    # What the graphics chip gets: 1 is a picture, 2 and 3 are the kinds of numbers that follow, 4 is a bone. One can have triangles.
    steps = []
    for picture, triangles in faces.items():
        numbers = {}
        triangles = [tuple(numbers.setdefault(corner, len(numbers)) for corner in triangle) for triangle in triangles]
        corners = list(numbers)
        for i, (needed, group) in enumerate(_groups(triangles, [bones[corner[0]] for corner in corners])):
            if i == 0 and picture is not None:
                steps.append([1, 0x11110000 | picture, b""])
            if not any(kind == 2 for kind, *_ in steps):
                steps += [3, 1 if uvs else 5, b""], [2, 0xC3D if uvs else 0x3D, b""]
            steps += [[4, bone << 16 | slot, b""] for slot, bone in enumerate(needed)]
            slots = {bone: 3 * slot for slot, bone in enumerate(needed)}

            def write(kind, numbers):
                data = struct.pack(">BH", kind, len(numbers))
                for number in numbers:
                    point, normal, uv = corners[number]
                    data += struct.pack(">B3H" if uvs else ">B2H", slots[bones[point]], point, normal, *([uv] if uvs else []))
                return data
            strips = _strips(group)
            single = [number for strip in strips if len(strip) == 3 for number in strip]
            steps[-1][2] = _pad(b"".join(write(0x98, strip) for strip in strips if len(strip) > 3) + (write(0x90, single) if single else b""))
    steps_at = len(out)
    drawn = steps_at + 12 + 16 * len(steps)
    drawn += -(base + objects + drawn) % 32
    table, data = b"", b""
    for kind, setting, triangles in steps:
        table += struct.pack(">B3x3I", kind, setting, drawn + len(data) if triangles else 0, len(triangles))
        data += triangles
    out += struct.pack(">2I2H", drawn, steps_at + 12, len(steps), 0) + table
    out[:0x18] = struct.pack(">5I2BH", 0x18, color_at, uv_at, normal_at, steps_at, bool(uvs), 0xFF, 0)
    out = bytes(out).ljust(drawn, b"\0") + data
    places = [(objects, name)]
    for label, raw, border in others:
        out += bytes((border - base - objects - len(out)) % 32)
        places.append((objects + len(out), label))
        out += raw
    table, names = b"", b""
    for at, label in places:
        table += struct.pack(">2I", at, objects + len(out) + len(names))
        names += label + b"\0"
    pictures_name = objects + len(out) + len(names)
    whole = bytearray(struct.pack(">5I", 6012001, 0, 0, len(places), 20) + table + out + names + name[:6] + b".tpl\0")
    if uvs:
        struct.pack_into(">I", whole, objects + uv_at + 8, pictures_name - objects)
    return _pad(bytes(whole))


def _other_objects(data, at, picture=None):
    """All but the first object, such as the shadow: name, data, and the remainder of its place. picture gives their pictures new numbers."""
    count, table = _unpack(">2I", data, at + 12)
    entries = [_unpack(">2I", data, at + table + 8 * i) for i in range(count)]
    borders = sorted({start for start, _ in entries} | {min(name for _, name in entries)})
    found = []
    for start, name in entries[1:]:
        raw = bytearray(data[at + start:at + borders[borders.index(start) + 1]])
        _, steps, number = _unpack(">2IH", raw, _unpack(">I", raw, 16)[0])
        for step in range(steps, steps + 16 * number, 16):
            if picture and raw[step] == 1 and raw[step + 5] == 0x11:
                struct.pack_into(">I", raw, step + 4, 0x11110000 | picture(_unpack(">H", raw, step + 6)[0]))
        found.append((_text(data, at + name), bytes(raw), (at + start) % 32))
    return found


def _pack_pictures(pictures):
    heads = 12 + 8 * len(pictures)
    first = heads + 36 * len(pictures) + 31 & ~31
    table, head, data = b"", b"", b""
    for i, (width, height, kind, pixels) in enumerate(pictures):
        table += struct.pack(">2I", heads + 36 * i, 0)
        head += struct.pack(">2H6If4B", height, width, kind, first + len(data), 1, 1, 1, 1, 0, 0, 0, 0, 0)
        data += _pad(pixels)
    return _pad(struct.pack(">3I", 0x20AF30, len(pictures), 12) + table + head) + data


# ---------------------------------------------------------------- an outfit

def convert(who, number, model, get_picture, outfits, best):
    """Writes the model as a GameCube outfit. outfits: this character's from the disc. best: the number of the best pattern."""
    bones = [bone for bone in model.bones if bone["name"].upper() != "TLEX_IMPORTROOT" and "OBJ000" not in bone["name"].upper()]
    own = {_short(bone["name"]) for bone in model.bones}
    pattern = next((outfit for outfit in sorted(outfits, key=lambda outfit: best not in outfit.name) if all(entry[5] == NONE or _short(name) in own for name, entry in outfit.bones)), None)
    bones.sort(key=lambda bone: bone["name"].upper() != "D_KAGE")
    if not pattern or bones[0]["name"].upper() != "D_KAGE":
        raise ExtraError("An outfit doesn't fit to the one on the disc.")
    known = {bone["id"] for bone in bones}
    bones = [{**bone, "parent": None if bone is bones[0] else bone["parent"] if bone["parent"] in known else bones[0]["id"]} for bone in bones]
    bones = _in_order(bones, outfits)
    written = {}
    for outfit in outfits:
        for name, _ in outfit.bones:
            written[name.upper()] = name
            written.setdefault(_short(name), name)
    names = [written.get(bone["name"].upper()) or written.get(_short(bone["name"])) or _nice(bone["name"]) for bone in bones]

    order = list(dict.fromkeys(mesh["picture"] for mesh in model.meshes))
    roles, pictures = {}, []
    for place, name in enumerate(order):
        picture = get_picture(name)
        roles.setdefault(picture.role, place)
        width, height = SIZES.get(picture.role, (picture.width, picture.height))
        pixels = picture.smaller(width, height)
        if picture.role == GLASS and picture.kind == b"DXT5":
            pictures.append((width, height, RGB5A3, _rgb5a3(pixels, width, height)))
        else:
            pictures.append((width, height, CMPR, _cmpr(pixels, picture.block, width, height)))
    added = {}

    def moved(old):
        """The new number for a picture that one of the other objects uses. What the new outfit doesn't have comes along."""
        for role, place in enumerate(pattern.roles):
            if place == old + 1 and role in roles:
                return roles[role]
        if old not in added:
            head = pattern.pictures + _unpack(">I", pattern.data, pattern.pictures + 12 + 8 * old)[0]
            height, width, kind, at = _unpack(">2H2I", pattern.data, head)
            at += pattern.pictures
            added[old] = len(pictures)
            pictures.append((width, height, kind, pattern.data[at:at + width * height * (1 if kind == CMPR else 4) // 2]))
        return added[old]
    others = _other_objects(pattern.data, 0x40, moved)

    bone_number = {bone["id"]: i for i, bone in enumerate(bones)}
    points, normals, uvs, around, faces = {}, {}, {}, {}, {}
    for mesh in model.meshes:
        corners = []
        for (place, normal, bone), uv in zip(mesh["points"], mesh["uvs"]):
            x, y, z = place
            point = points.setdefault((round(x * POINT_STEP), round(y * POINT_STEP), round(-z * POINT_STEP), bone_number[bone]), len(points))
            x, y, z = normal
            normal = round(x * NORMAL_STEP), round(y * NORMAL_STEP), round(-z * NORMAL_STEP)
            around.setdefault(point, {})[normal] = True
            uv = tuple(round(number * UV_STEP) for number in uv)
            corners.append((point, normals.setdefault(normal, len(normals)), uvs.setdefault(uv, len(uvs))))
        faces.setdefault(order.index(mesh["picture"]), []).extend(tuple(corners[i] for i in face) for face in mesh["faces"])
    on_bones = [bone for *_, bone in points]
    points = [(x / POINT_STEP, y / POINT_STEP, z / POINT_STEP) for x, y, z, _ in points]
    normals = [tuple(number / NORMAL_STEP for number in normal) for normal in normals]
    name = f"{who[:3]}{number:03}_skin".encode()
    geometry = _pack_geometry(name, faces, on_bones, points, normals, [(u / UV_STEP, v / UV_STEP) for u, v in uvs], others, 0x40)
    wider = []
    for i, point in enumerate(points):
        way = [sum(normal[axis] for normal in around[i]) for axis in range(3)]
        length = math.sqrt(sum(part * part for part in way)) or 1
        wider.append(tuple(part + step / length * OUTLINE for part, step in zip(point, way)))
    drawn = [triangle for some in faces.values() for triangle in some]
    outline = _pack_geometry(name, {None: drawn}, on_bones, wider, normals, None, _other_objects(pattern.data, pattern.outline + 0x20), 0)

    skeleton = _pack_skeleton(bones, names, pattern.bones, name)
    outline_skeleton = _pack_skeleton(bones, names, _skeleton(pattern.data, pattern.outline_skeleton), name)
    pictures = _pack_pictures(pictures)
    first = struct.pack(">3I", 0x20 + len(geometry), 0x20 + len(geometry) + len(pictures), len(skeleton))
    first += bytes(roles[role] + 1 if role in roles else 0 for role in range(4)) + bytes(16) + geometry + pictures + skeleton
    second = struct.pack(">8I", 0, 0x20 + len(outline), len(outline_skeleton), 0, 0, 0, 0, 0) + outline + outline_skeleton
    return pattern, struct.pack(">3I", 2, 0x20, 0x20 + len(first)) + b"\xFE" * 20 + first + second


def _with_animations(whole, outfit):
    """In battle, the animations are in the same file, behind the model. whole is such a file, which gets another model."""
    first, outline, animations = _unpack(">3I", whole, 4)
    body = outfit[0x20:]
    longer = len(body) - (animations - first)
    head = bytearray(whole[:first])
    for at in range(4, first, 4):
        place = _unpack(">I", head, at)[0]
        if at == 8:
            place = first + _unpack(">I", outfit, 8)[0] - 0x20
        elif animations <= place != 0xFEFEFEFE:
            place += longer
        struct.pack_into(">I", head, at, place)
    return bytes(head) + body + whole[animations:]


def _find(folder, name):
    """A file of the disc. The discs mix capitals and small letters."""
    return next((path for path in folder.iterdir() if path.name.lower() == name), None)


def _patterns(files, who, battle):
    """What the disc has for this character"""
    found = []
    if battle:
        for path in sorted((_find(files, "btl") or files).iterdir(), key=lambda path: path.name):
            if re.fullmatch(rf"btl{who}(\d{{3}})?\.cab", path.name.lower()):
                whole = unpack_room(path)
                first, outline, animations = _unpack(">3I", whole, 4)
                found.append(Outfit(path.name, struct.pack(">3I", 2, 0x20, 0x20 + outline - first) + b"\xFE" * 20 + whole[first:animations], whole))
    else:
        for path in sorted(files.glob(f"{who}[0-9][0-9][0-9].bin")):
            if path.stat().st_size > 1000:  # some are empty
                found.append(Outfit(path.name, path.read_bytes()))
    return found


def targets():
    """All files to make: (path in the scenes file, path on the disc, character, set, in battle, number of the pattern)"""
    for i, number in enumerate(SETS, 1):
        for who in PEOPLE:
            yield f"{i}/{who}000.bin", f"{who}000.bin", who, number, False, "001"
            yield f"{i}/btl/btl{who}.cab", f"btl/btl{who}.cab", who, number, True, "001"
            if who in WITH_SECOND_BATTLE_FILE:
                yield f"{i}/btl/btl{who}003.cab", f"btl/btl{who}003.cab", who, number, True, "003"


def make(steam, files):
    """Yields (path, size of the file that it takes the place of, data, whether it still has to be packed)."""
    files, found = Path(files), models()
    patterns = functools.cache(lambda *which: _patterns(files, *which))
    for path, original, who, number, battle, best in targets():
        name, points, pictures, check = found[who, number, battle]
        data = {one: steam.read(one) for one in (name, points, *pictures.values())}
        if hashlib.sha1(b"".join(data.values())).hexdigest()[:16] != check:
            raise ExtraError("This Steam version is different. Its outfits can't be used.")
        folder, _, last = original.rpartition("/")
        file = _find(_find(files, folder) if folder else files, last)
        if not file:
            raise ExtraError("The files of disc 1 are incomplete.")
        seen = {picture: Picture(data[picture]) for picture in pictures.values()}
        pattern, outfit = convert(who, number, Model(data[name], data[points], pictures), seen.get, patterns(who, battle), best)
        yield path, file.stat().st_size, _with_animations(pattern.whole, outfit) if battle else outfit, battle
