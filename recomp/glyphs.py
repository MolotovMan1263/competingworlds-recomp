# SPDX-License-Identifier: GPL-3.0-or-later
"""The gamepad's buttons, by the runtime's names for them: as pictures for the launcher, and as a setting for the game."""
import struct
import zlib

from . import pixels, settings

KINDS = {"playstation": "PlayStation", "xbox": "Xbox", "nintendo": "Nintendo"}
WAYS = {"Up": ("Y+", "Pad N"), "Down": ("Y-", "Pad S"), "Left": ("X-", "Pad W"), "Right": ("X+", "Pad E")}
# SDL goes by the place of a button, XInput by the letter that an Xbox controller has there.
NAMES = {"Button S": "S", "Button E": "E", "Button W": "W", "Button N": "N", "Button A": "S", "Button B": "E", "Button X": "W", "Button Y": "N",
         "Shoulder L": "L1", "Shoulder R": "R1", "Trigger L": "L2", "Trigger R": "R2", "Thumb L": "L3", "Thumb R": "R3",
         "Start": "START", "Back": "BACK"}
for way, (stick, pad) in WAYS.items():
    NAMES.update({f"Left {stick}": f"LS_{way.lower()}", f"Right {stick}": f"RS_{way.lower()}", pad: f"DPAD_{way.lower()}"})
DARK, EDGE = (24, 27, 46), (150, 156, 188)


def _png(rows):
    """rows of (r, g, b), or None where it is see-through"""
    def part(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    lines = b"".join(b"\0" + b"".join(bytes((*ink, 255)) if ink else bytes(4) for ink in row) for row in rows)
    return b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", len(rows[0]), len(rows), 8, 6, 0, 0, 0)) + \
        part(b"IDAT", zlib.compress(lines)) + part(b"IEND", b"")


def draw(name, kind, measure):
    """(PNG, width, text on it, the text's colour) for an input. measure gives a text's width."""
    if name in NAMES:
        return _png(pixels.draw(kind if kind in KINDS else "xbox", NAMES[name])), pixels.SIZE, "", ""
    wide = max(pixels.SIZE, measure(name) + 16)
    rows = [[EDGE if x in (0, wide - 1) or y in (0, 23) else DARK for x in range(wide)] for y in range(24)]
    for y in (0, 23):
        rows[y][0] = rows[y][-1] = None
    return _png(rows), wide, name, "#f0ece0"


def for_game(kind, control):
    """The runtime's SymphoniaButtons setting. control gives the gamepad's input for a control's inputs."""
    names = [NAMES.get(control(inputs), "-") for label, inputs in settings.CONTROLS if label != settings.SECOND_ARTES]
    found = names[:8]
    for first in (8, 12, 16):  # the stick, the C-stick and the D-pad: only if all four directions are on the same one
        parts = [name.partition("_") for name in names[first:first + 4]]
        same = len({place for place, _, _ in parts}) == 1 and [way for _, _, way in parts] == ["up", "down", "left", "right"]
        found.append(parts[0][0] if same else "-")
    return " ".join([kind if kind in KINDS else "xbox", *found])
