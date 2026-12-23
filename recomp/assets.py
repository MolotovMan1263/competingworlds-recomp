# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds the app's game-derived pictures from your own disc.

The launcher draws its own art, so only the world maps and the list of places are needed. With
menus=True the launcher also gets the game's menu art, for people who like that look.
The results are the game's artwork: never commit or share them, or an app that contains them.
"""
import os
import struct

from . import textures

MAPS = 0x24B2A0  # everything here is an offset into main.dol unless it starts with 0x80
PLACES = (0x8026AE80, 0x8026B650)
WINDOW, PAD, FACES, CURSOR, FLAG, DIGITS = 0x231260, 0x236380, 0x23A3E0, 0x233E80, 0x246780, 0x2671C0
MENUS = {"corner_tl": (WINDOW, 5), "corner_tr": (WINDOW, 6), "corner_bl": (WINDOW, 7), "corner_br": (WINDOW, 8),
         "emblem": (WINDOW, 12), "cursor": (CURSOR, 13), "flag": (FLAG, 13), "digits": (DIGITS, 0)}
MENUS.update({f"face_{i + 1}": (FACES, i) for i in range(9)})
for letter, first in dict(a=5, b=7, x=9, y=11, l=13, r=15, z=22).items():
    MENUS[f"pad_{letter}"] = (PAD, first)
    MENUS[f"pad_{letter}_down"] = (PAD, first + 1)
TITLE = {"logo": 2, "title": 14}  # from title.tpl
FONT = "u_f_fontb0.dat"  # the handwritten one of the menus
# Shift-JIS codes of the characters the launcher uses. The rest of ASCII is left to Android's font.
LETTERS = {**{chr(48 + i): 0x824F + i for i in range(10)}, **{chr(65 + i): 0x8260 + i for i in range(26)},
           **{chr(97 + i): 0x8281 + i for i in range(26)}, ",": 0x8143, ".": 0x8144, ":": 0x8146, ";": 0x8147, "?": 0x8148,
           "!": 0x8149, "/": 0x815E, "'": 0x8166, '"': 0x8168, "(": 0x8169, ")": 0x816A, "[": 0x816D, "]": 0x816E, "+": 0x817B,
           "-": 0x817C, "=": 0x8181, "<": 0x8183, ">": 0x8184, "%": 0x8193, "#": 0x8194, "&": 0x8195, "*": 0x8196, "@": 0x8197}
SHADES = (bytes(4), bytes((17, 17, 17, 219)), bytes((99, 99, 99, 255)), bytes((214, 214, 214, 255)))
NAMES = ["places.txt", "map_0.png", "map_1.png", "font.png", "logo.png", "title.png"] + [n + ".png" for n in MENUS]


def font(data):
    """The letters in ASCII order from the space on: 16 in a row, in cells of 26 pixels.

    The game's sheet has 16 characters of 24 x 24 pixels in a row, 2 bits for each pixel, in Shift-JIS order.
    """
    width, height = 416, 156
    out = bytearray(width * height * 4)
    for letter, code in LETTERS.items():
        index = ((code >> 8) - 0x81) * 192 + (code & 255) - 0x40
        cell = ord(letter) - 32
        for y in range(24):
            for x in range(24):
                sx, sy = index % 16 * 24 + x, index // 16 * 24 + y
                shade = data[sy * 96 + sx // 4] >> (6 - 2 * (sx & 3)) & 3
                at = ((cell // 16 * 26 + 1 + y) * width + cell % 16 * 26 + 1 + x) * 4
                out[at:at + 4] = SHADES[shade]
    return width, height, bytes(out)


def build(game, out, menus=False):
    """[game] is the folder of an extracted disc 1."""
    dol = open(os.path.join(game, "sys/main.dol"), "rb").read()
    os.makedirs(out, exist_ok=True)
    for name in NAMES:  # leave nothing behind from an earlier build with other options
        if os.path.exists(os.path.join(out, name)):
            os.remove(os.path.join(out, name))
    wanted = {"map_0": (MAPS, 0), "map_1": (MAPS, 1)}
    if menus:
        wanted.update(MENUS)
    for name, (at, index) in wanted.items():
        textures.png(os.path.join(out, name + ".png"), *textures.tpl(dol, at, index))

    count = len(wanted)
    if menus:
        title = open(os.path.join(game, "files/title.tpl"), "rb").read()
        for name, index in TITLE.items():
            textures.png(os.path.join(out, name + ".png"), *textures.tpl(title, 0, index))
        textures.png(os.path.join(out, "font.png"), *font(open(os.path.join(game, "files", FONT), "rb").read()))
        count += len(TITLE) + 1

    head = struct.unpack(">54I", dol[:216])

    def at(address, size):
        for i in range(18):
            if head[18 + i] <= address < head[18 + i] + head[36 + i]:
                o = head[i] + address - head[18 + i]
                return dol[o:o + size]
        raise ValueError(hex(address))

    lines = []  # world, number, x, y (76800 x 57600), name
    for world, table in enumerate(PLACES):
        for i in range(1, 128):
            x, y, _, _, flags, kind, name = struct.unpack(">iiIHBBI", at(table + 20 * i, 20))
            if x == -1 or y == -1:
                break
            if kind not in (0, 0xFE) and flags & 0x80:
                text = at(name, 40).split(b"\0")[0].decode("ascii", "replace")
                lines.append(f"{world}\t{i}\t{x}\t{y}\t{text}")
    with open(os.path.join(out, "places.txt"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")
    return count, len(lines)
