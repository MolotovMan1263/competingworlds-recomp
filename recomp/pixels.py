# SPDX-License-Identifier: GPL-3.0-or-later
"""Buttons of modern gamepads as 24 x 24 pixel art, drawn from scratch in the style of the game's prompts.

draw(kind, name, down) gives one. Run "python -m recomp.pixels" after a change here: it writes the copies for the
runtime and the Android app into overlay/.
"""
from functools import lru_cache
from pathlib import Path

SIZE = 24
KINDS = ("playstation", "xbox", "nintendo")
FACES, BUTTONS = ("S", "E", "W", "N"), ("L1", "R1", "L2", "R2", "L3", "R3", "START", "BACK")
WAYS = {"": (0, 0), "_up": (0, -1), "_down": (0, 1), "_left": (-1, 0), "_right": (1, 0)}
INK, WHITE = (24, 22, 26), (236, 234, 230)
DARKS = [(44, 46, 58), (60, 63, 78), (80, 84, 102), (108, 113, 134)]
GREYS = [(104, 104, 112), (140, 140, 146), (166, 166, 170), (204, 204, 208)]
DARK_SIDE, GREY_SIDE, DARK_RIM, GREY_RIM = (32, 33, 42), (84, 84, 96), (158, 164, 186), (232, 232, 236)

FONT = {name: rows.split() for name, rows in {
    "L": "##.... ##.... ##.... ##.... ##.... ##.... ##.... ###### ######",
    "R": "#####. ###### ##..## ##..## #####. ####.. ##.##. ##..## ##..##",
    "Z": "###### ###### ....## ...##. ..##.. .##... ##.... ###### ######",
    "T": "###### ###### ..##.. ..##.. ..##.. ..##.. ..##.. ..##.. ..##..",
    "B": "#####. ###### ##..## ##..## #####. ##..## ##..## ###### #####.",
    "S": ".##### ###### ##.... ##.... .####. ....## ....## ###### #####.",
    "1": "..## .### #### ..## ..## ..## ..## ..## ..##",
    "2": ".####. ###### ##..## ....## ...##. ..##.. .##... ###### ######",
    "3": "#####. ###### ....## ....## .####. ....## ....## ###### #####."}.items()}
SIGNS = {name: rows.split() for name, rows in {
    "cross": "##......## ###....### .###..###. ..######.. ...####... ...####... ..######.. .###..###. ###....### ##......##",
    "circle": "...####... .########. .###..###. ###....### ##......## ##......## ###....### .###..###. .########. ...####...",
    "square": "########## ########## ##......## ##......## ##......## ##......## ##......## ##......## ########## ##########",
    "triangle": ".....##..... .....##..... ....####.... ....####.... ...##..##... ...##..##... ..##....##.. ..##....##.. .##########. ############",
    "A": "...##... ...##... ..####.. ..####.. .##..##. .##..##. .######. ######## ##....## ##....##",
    "B": "######.. #######. ##...##. ##...##. ######.. #######. ##....## ##....## ######## #######.",
    "X": "##....## ##....## .##..##. ..####.. ...##... ...##... ..####.. .##..##. ##....## ##....##",
    "Y": "##....## ##....## .##..##. .##..##. ..####.. ...##... ...##... ...##... ...##... ...##...",
    "menu": "###### ...... ...... ###### ...... ...... ######",
    "create": "#..#..# #..#..# #..#..# #..#..# ....... .......",
    "view": "#####.. #...#.. #.##### #.#...# ###...# ..#...# ..#####",
    "+": "..##.. ..##.. ###### ###### ..##.. ..##..",
    "-": "...... ...... ###### ###### ...... ......"}.items()}
BLUE, RED, PINK, TEAL = ((124, 170, 255), (70, 104, 190)), ((255, 104, 104), (180, 52, 60)), ((244, 146, 208), (176, 84, 146)), ((82, 222, 176), (36, 146, 116))
GREEN, GOLD, PLAIN = ((132, 220, 104), (66, 146, 52)), ((250, 212, 84), (182, 140, 34)), (WHITE, (164, 164, 172))
FACE = {"playstation": {"S": ("cross", BLUE), "E": ("circle", RED), "W": ("square", PINK), "N": ("triangle", TEAL)},
        "xbox": {"S": ("A", GREEN), "E": ("B", RED), "W": ("X", BLUE), "N": ("Y", GOLD)},
        "nintendo": {"S": ("B", PLAIN), "E": ("A", PLAIN), "W": ("Y", PLAIN), "N": ("X", PLAIN)}}
WORDS = {"playstation": ("L1", "R1", "L2", "R2", "L3", "R3", "menu", "create"), "xbox": ("LB", "RB", "LT", "RT", "L3", "R3", "menu", "view"),
         "nintendo": ("L", "R", "ZL", "ZR", "LS", "RS", "+", "-")}
ARM = (".######.", ".######.", ".######.", ".######.", "..####..", "...##...")


def _new():
    return [[None] * SIZE for _ in range(SIZE)]


def _outlined(picture):
    out = [row[:] for row in picture]
    for y in range(SIZE):
        for x in range(SIZE):
            if picture[y][x] is None and any(0 <= x + a < SIZE and 0 <= y + b < SIZE and picture[y + b][x + a]
                                             for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                out[y][x] = INK
    return out


def _shade(t, x, y, ramp):
    """A colour between the ends of the ramp, with a checkered change from one to the next."""
    place = max(0, min(1, t)) * (len(ramp) - 1)
    i, rest = int(place), place - int(place)
    return ramp[min(len(ramp) - 1, i + (rest > 0.66 or (rest > 0.33 and (x + y) % 2 == 0)))]


def _stamp(picture, rows, left, top, ink, low=None):
    for y, row in enumerate(rows):
        for x, on in enumerate(row):
            if on == "#":
                last = y + 1 == len(rows) or rows[y + 1][x] != "#"
                picture[top + y][left + x] = low if low and last else ink


def _write(picture, word, top, ink=INK):
    left = SIZE // 2 - (sum(len(FONT[c][0]) + 1 for c in word) - 1) // 2
    for c in word:
        _stamp(picture, FONT[c], left, top, ink)
        left += len(FONT[c][0]) + 1


def _raised(inside, top, bottom, depth, ramp, rim, side):
    """inside(x, y) is the face on top, which gets a side of some depth below it."""
    picture = _new()
    for y in range(1, 23):
        for x in range(1, 23):
            if inside(x, y):
                lit = not inside(x, y + 1) and abs(x - 11.5) < 8
                picture[y][x] = rim if lit else _shade((y - top) / (bottom - top), x, y, ramp)
            elif any(inside(x, y - d) for d in range(1, depth + 1)):
                picture[y][x] = side
    return picture


def _oval(cx, cy, rx, ry):
    return lambda x, y: ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1


def _face(sign, inks, down):
    cy = 12.5 if down else 10.5
    picture = _raised(_oval(11.5, cy, 10.8, 9.6), cy - 9.5, cy + 9.5, 1 if down else 3, DARKS, DARK_RIM, DARK_SIDE)
    rows = SIGNS[sign]
    _stamp(picture, rows, 12 - len(rows[0]) // 2, int(cy + 0.5) - 5 - (sign == "triangle"), *inks)
    return picture


def _trigger(word, down):
    top = 6 if down else 2

    def inside(x, y):
        return top <= y <= 21 and (abs(x - 11.5) / 10.9) ** 2.6 + (max(0, top + 10 - y) / 10.5) ** 2.2 <= 1
    picture = _new()
    for y in range(SIZE):
        for x in range(1, 23):
            if inside(x, y):
                edge = not inside(x, y - 1) or not inside(x - 1, y - 1)
                picture[y][x] = GREYS[3] if edge else GREYS[0] if x >= 20 else _shade(1 - (x - 3) / 26 - (y - top) / 60, x, y, GREYS[1:3])
    _write(picture, word, 11 if down else 10)
    return picture


def _bumper(word, down):
    top = 8 if down else 5

    def inside(x, y):
        corner = x in (1, 22) and y in (top, top + 1, top + 11, top + 12) or x in (2, 21) and y in (top, top + 12)
        return top <= y <= top + 12 and 1 <= x <= 22 and not corner
    picture = _raised(inside, top + 13, top - 2, 1 if down else 3, GREYS[1:], GREY_RIM, GREY_SIDE)
    _write(picture, word, top + 2)
    return picture


def _small(sign, down):
    top = 7 if down else 4

    def inside(x, y):
        return top <= y <= top + 13 and 6 <= x <= 17 and not (x in (6, 17) and y in (top, top + 13))
    picture = _raised(inside, top, top + 13, 1 if down else 3, DARKS, DARK_RIM, DARK_SIDE)
    rows = SIGNS[sign]
    _stamp(picture, rows, 12 - (len(rows[0]) + 1) // 2, top + 6 - len(rows) // 2, WHITE)
    return picture


def _stick(letter, dx, dy):
    cx, cy = 11.5 + dx * 3.5, 11.5 + dy * 3.5
    base, cap, middle = _oval(11.5, 11.5, 10.9, 10.9), _oval(cx, cy, 7.6, 7.6), _oval(cx, cy, 6.2, 6.2)
    picture = _new()
    for y in range(1, 23):
        for x in range(1, 23):
            if middle(x, y):
                picture[y][x] = _shade((y - cy + 7.5) / 15, x, y, GREYS[1:3])
            elif cap(x, y):
                picture[y][x] = GREYS[3] if x + y < cx + cy else GREYS[0]
            elif base(x, y):
                near = any(cap(x + a, y + b) for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))
                picture[y][x] = INK if near else _shade((x + y) / 46, x, y, DARKS[:3])
    _stamp(picture, FONT[letter], int(cx - 2), int(cy - 4), INK)
    return picture


def _pad(lit):
    picture = _new()
    for way in ("_up", "_down", "_left", "_right"):
        for along, row in enumerate(ARM):
            for across, on in enumerate(row):
                if on == "#":
                    far, near = 21 - along, along + 2
                    x, y = {"_up": (8 + across, near), "_down": (8 + across, far), "_left": (near, 8 + across), "_right": (far, 8 + across)}[way]
                    top = not (along == 0 if way == "_up" else way == "_down" and along == 5 or way in ("_left", "_right") and across == 1)
                    ink = _shade(y / 23, x, y, DARKS[1:3]) if top else DARKS[3]
                    picture[y][x] = (GREYS[3] if along > 1 or (x + y) % 2 else (244, 244, 246)) if way == lit else ink
    return picture


@lru_cache(None)
def draw(kind, name, down=False):
    """24 rows of 24 colours (r, g, b), or None where it is see-through. The name is one of names()."""
    for start, letter in (("LS", "L"), ("RS", "R")):
        if name.partition("_")[0] == start:
            return _outlined(_stick(letter, *WAYS[name[2:]]))
    if name.startswith("DPAD"):
        return _outlined(_pad(name[4:]))
    if name in FACES:
        return _outlined(_face(*FACE[kind][name], down))
    word = WORDS[kind][BUTTONS.index(name)]
    return _outlined((_trigger if name in ("L2", "R2") else _bumper if name in BUTTONS[:6] else _small)(word, down))


def every():
    """(name, picture) of all of them. The names are "xbox S", or "xbox S down" for a pressed one."""
    for name in (part + way for part in ("LS", "RS", "DPAD") for way in WAYS):
        yield name, draw("", name)
    for kind in KINDS:
        for name in FACES + BUTTONS:
            yield f"{kind} {name}", draw(kind, name)
            yield f"{kind} {name} down", draw(kind, name, True)


def main():
    pictures = list(every())
    inks = sorted({ink for _, picture in pictures for row in picture for ink in row if ink})
    signs = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    letters = {None: ".", **dict(zip(inks, signs, strict=False))}
    assert len(inks) <= len(signs)
    lines = [(name, "".join(letters[ink] for row in picture for ink in row)) for name, picture in pictures]
    source = Path(__file__).resolve().parent.parent / "overlay/Source"
    palette = [f"{r:02X}{g:02X}{b:02X}" for r, g, b in inks]
    app = source / "Android/app/src/main/assets/buttons.txt"
    app.write_text("\n".join([" ".join(palette), *(f"{name}\t{text}" for name, text in lines)]) + "\n", encoding="ascii", newline="\n")
    code = ["// SPDX-License-Identifier: GPL-3.0-or-later", "// Written by recomp/pixels.py. Change the drawings there.", "#pragma once", "",
            "#include <string_view>", "", '#include "Common/CommonTypes.h"', "", "namespace SymphoniaButtons", "{",
            f'// Each picture has {SIZE} rows of {SIZE} letters: "." is see-through and the others are colors, from A to Z, a to z and 0 to 9.',
            "constexpr u32 COLORS[] = {" + ", ".join("0x" + p for p in palette) + "};",
            "struct Picture", "{", "  std::string_view name;", "  std::string_view pixels;", "};", "constexpr Picture PICTURES[] = {",
            *(f'    {{"{name}", "{text}"}},' for name, text in lines), "};", "}  // namespace SymphoniaButtons"]
    (source / "Core/VideoCommon/SymphoniaButtonArt.h").write_text("\n".join(code) + "\n", encoding="ascii", newline="\n")
    print(len(lines), "pictures,", len(inks), "colours")


if __name__ == "__main__":
    main()
