# SPDX-License-Identifier: GPL-3.0-or-later
"""Three artes that only later versions of the game have complete, made from your own Steam copy for the GameCube version.

The GameCube discs have their names and the movements they use. What is missing is the record that says when to play which
movement, when it hits, how hard, and with which sounds and effects. Later versions have the same kind of record with the
bytes of each number the other way round. The runtime puts them into the game's memory, see Core/SymphoniaLaterArtes.h.
"""
import hashlib
import struct
from dataclasses import dataclass

from .extras import ExtraError

NAME = "artes"
STEAM, SHA1 = 0x69C00EBE, "be9630da351841e419219270f1d1ddf5034155f6"  # the file with everything that battles always need
EFFECTS, RECORDS = 3, 8  # its parts


@dataclass
class Arte:
    action: int      # the record's number on GameCube
    steam: int       # and in the Steam version
    voice: int       # its line, which the discs have without any sound
    effect: int      # the number of an effect that the GameCube version never uses
    steam_effect: int
    steps: tuple = ()  # the effect, if that of the Steam version needs something new


# The order is that of the runtime: Final Justice, Dragon Strike and Heaven Rising.
ARTES = [Arte(0x1E, 0x95, 0x8058, 0x29, 0x8D),
         Arte(0x84, 0x84, 0x8376, 0x20, 0x94, ((18, 0xFF, 2, 8), (0, 0x3D, 0, 0), (18, 0xFF, 3, 3), (0, 0x01, 0, 0xD0F4),
                                               (20, 0x5D, 0, 0xCD0C), (34, 0x5D, 0, 0xCD8C), (40, 0xFE, 0, 0))),
         Arte(0x86, 0x86, 0x8378, 0x24, 0x92)]
# The same things under the numbers of the Steam version: sounds, and the settings of parts of an effect
SOUNDS = {0: 0, 28: 28, 1: 60, 263: 72, 286: 114, 290: 137, 313: 116, 314: 60, 315: 64, 316: 63, 317: 61}
SETTINGS = {0: 0, 3: 3, 8: 8, 0xFF04: 0xCE74, 0xFD9C: 0xCD0C, 0xFE1C: 0xCD8C, 0x10184: 0xD0F4, 0xFCC4: 0xCC34, 0xFCD4: 0xCC44,
            0x10910: 0xD880, 0x1092C: 0xD89C}
VOICE, SOUND, PAIR = 27, 28, 13  # commands with more than one number behind them
LAST_STEP = 0xFE
# The parts of a record: movements of the fighter, hits, animations, and then commands
LAYOUTS = ("H6BI2BHI8B", "H6B2f16B", "H6Bf")


def _places(data, at):
    count = struct.unpack_from("<I", data, at)[0]
    return [at + place if place else 0 for place in struct.unpack_from(f"<{count}I", data, at + 4)]


def _commands(data, voice):
    old, new, at = struct.unpack(f"<{len(data) // 2}h", data[:len(data) // 2 * 2]), [], 0
    while old[at] >= 0:
        frame, command = old[at:at + 2]
        new += frame, command
        at += 2
        if command == VOICE:
            new += voice - 0x10000, 2
            at += 4
        elif command == SOUND:
            new += SOUNDS[old[at]], old[at + 1]
            at += 2
        else:
            count = 2 if command == PAIR else 1
            new += old[at:at + count]
            at += count
    new.append(-1)
    return struct.pack(f">{len(new)}h", *new)


def _record(data, arte):
    """The head and the four variants, of which only the first is used, and then the parts"""
    starts = struct.unpack_from("<4I", data)
    ends = [*starts[1:], len(data)]
    parts = []
    for layout, start, end in zip(LAYOUTS, starts, ends):
        size = struct.calcsize("<" + layout)
        parts.append(b"".join(struct.pack(">" + layout, *struct.unpack_from("<" + layout, data, at)) for at in range(start, end - size + 1, size)))
    parts.append(_commands(data[starts[3]:], arte.voice))
    places, at = [], starts[0]
    for part in parts:
        places.append(at)
        at += len(part)
    head = struct.pack(">4I", *places)
    for i in range(4):
        variant = list(struct.unpack_from("<4hI4I", data, 16 + 28 * i))
        if variant[4] == arte.steam_effect:
            variant[4] = arte.effect
        elif variant[4] != 0xFFFFFFFF:
            raise ExtraError("This Steam version is different. Its artes can't be used.")
        head += struct.pack(">4hI4I", *variant)
    record = head.ljust(starts[0], b"\0") + b"".join(parts)
    return record + bytes(-len(record) % 32)


def _steps(data, number):
    """Each step has a frame, what appears, how many, and its settings."""
    sequences, _, _, numbers = struct.unpack_from("<4I", data, 12)
    at, steps = sequences + struct.unpack_from("<H", data, numbers + 2 * number)[0], []
    while not steps or steps[-1][1] != LAST_STEP:
        frame, thing, count, settings = struct.unpack_from("<H2BI", data, at)
        steps.append((frame, thing, count, SETTINGS[settings]))
        at += 8
    return steps


def make(steam):
    data = steam.read(STEAM)
    if hashlib.sha1(data).hexdigest() != SHA1:
        raise ExtraError("This Steam version is different. Its artes can't be used.")
    parts = _places(data, 0)
    effects, records = data[parts[EFFECTS]:], _places(data, parts[RECORDS])
    result = b""
    for arte in ARTES:
        start = records[arte.steam]
        end = min(place for place in [*records, parts[RECORDS + 1]] if place > start)
        record = _record(data[start:end], arte)
        steps = b"".join(struct.pack(">H2BH", *step) for step in arte.steps or _steps(effects, arte.steam_effect))
        steps += bytes(-len(steps) % 4)
        result += struct.pack(">4I", arte.action, arte.effect, len(record), len(steps)) + record + steps
    return result
