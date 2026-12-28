# SPDX-License-Identifier: GPL-3.0-or-later
"""The game's saves on PC: what is in each slot, importing and exporting .gci files, and going back to older versions.
Only for use while the game isn't running. The offsets are those of the app's SaveReader and SaveTransfer.
"""
import os
import re
import struct
import time
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path

from . import weapons
from .weapons import HEADER

BLOCK, MOST_BLOCKS = 0x2000, 2043
SUMMARY_END = 0x20D8 + 9 * 0x1C
OLDER = re.compile(r"(.+)_(\d{8}-\d{6})\.gci", re.I)


class SaveError(Exception):
    pass


@dataclass
class Save:
    path: Path
    slot: int
    minutes: int
    leader: str
    level: int
    replaced: datetime | None = None  # for older versions

    def __str__(self):
        return f"{self.leader} Lv {self.level}, {self.minutes // 60}:{self.minutes % 60:02d}"


def card(user):
    return Path(user, "GC/USA/Card A")


def older(user):
    return Path(user, "GC/Backups")


def parse(data, path=None):
    """The save in a .gci file, or a SaveError that says in plain words why it can't be used."""
    if data[:6] == b"GCSAVE" or data[:12] == b"DATELGC_SAVE":
        raise SaveError("Save it as a .gci file first. This is a different format.")
    if data[:4] in (b"GQSP", b"GQSJ"):
        raise SaveError("This save is from another region. The game here is the USA version.")
    if data[:6] != b"GQSEAF":
        raise SaveError("This isn't a Tales of Symphonia save (.gci).")
    blocks = struct.unpack_from(">H", data, 0x38)[0] if len(data) >= HEADER else 0
    if not blocks or len(data) != HEADER + blocks * BLOCK or len(data) < HEADER + SUMMARY_END:
        raise SaveError("This save file is incomplete.")
    comment = HEADER + struct.unpack_from(">I", data, 0x3C)[0]
    name = re.match(rb"TOS_(\d{3})", data[8:40])
    if not name or not re.search(rb"No\.\s*\d+\s+Lv", data[comment:comment + 0x40]):
        raise SaveError("This save file is damaged.")
    first = data[HEADER + 0x205C]
    at = HEADER + 0x20D8 + (first - 1) * 0x1C
    known = 1 <= first <= 9
    leader = data[at:at + 12].split(b"\0")[0].decode("ascii", "replace") if known else "?"
    return Save(path, int(name[1]) + 1, struct.unpack_from(">I", data, HEADER + 0x2050)[0] // 3600, leader, data[at + 13] if known else 0)


def _all(folder):
    for path in sorted(folder.glob("*.gci")) if folder.is_dir() else []:
        try:
            yield parse(path.read_bytes(), path)
        except (SaveError, OSError):
            pass  # another game's save, or one that the game couldn't use either


def slots(user):
    """{slot: Save}"""
    return {save.slot: save for save in _all(card(user))}


def backups(user, slot):
    """Older versions of a slot, newest first."""
    found = []
    for save in _all(older(user)):
        match = OLDER.fullmatch(save.path.name)
        if match and save.slot == slot:
            save.replaced = datetime.strptime(match[2], "%Y%m%d-%H%M%S")
            found.append(save)
    return sorted(found, key=lambda save: save.replaced, reverse=True)


def _write(path, data):
    """Next to it first, so that an interrupted copy can't leave half a save."""
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".new")
    part.write_bytes(data)
    os.replace(part, path)


def _place(user, slot):
    """The file that a slot's save belongs in. A slot can be in a file of any name, so one with this slot's usual name
    may hold another slot, or something that can't be read. That one has to stay."""
    now = slots(user).get(slot)
    if now:
        return now.path
    path = card(user) / f"AF-GQSE-TOS_{slot - 1:03d}.gci"
    while path.exists():
        path = path.with_name(f"{path.stem}0.gci")  # as the game's memory card does it
    return path


def put(user, slot, data, keep=True):
    """Puts a save into a slot. The one that is there now becomes an older version, unless keep is False."""
    parse(data)
    if not weapons.usable(data):
        raise SaveError("This save file is damaged. The game couldn't load it.")
    data = data[:8] + f"TOS_{slot - 1:03d}".encode().ljust(32, b"\0") + data[40:]
    target = _place(user, slot)
    if keep and target.exists():
        kept = older(user) / f"{target.stem}_{time.strftime('%Y%m%d-%H%M%S')}.gci"
        if not kept.exists():  # twice within a second: the first one is the older save, so keep that
            _write(kept, target.read_bytes())
    _write(target, data)


def load(path):
    """Reads a file that the player chose."""
    if os.path.getsize(path) > HEADER + MOST_BLOCKS * BLOCK:
        raise SaveError("This is a whole memory card or another file. Export the save as .gci in Dolphin first.")
    return Path(path).read_bytes()
