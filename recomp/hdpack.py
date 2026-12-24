# SPDX-License-Identifier: GPL-3.0-or-later
"""HD texture packs made for Dolphin. The pack stays where it is: the runtime's texture folder only links to it."""
import os
import re
import struct
from pathlib import Path

GAME, SHORT = "GQSEAF", "GQS"  # the folder names packs use for this game
NAME = re.compile(r"tex1_\d+x\d+(?:_m)?_([0-9a-f]{16}|\$).*\.(?:png|dds)", re.I)
OLD_NAME = re.compile(r"GQS\w{0,3}_[0-9a-f]{8}_\d+.*\.(?:png|dds)", re.I)
ARCHIVE = re.compile(r".*\.(?:7z|zip|rar)", re.I)
MOST_FILES = 300_000  # more than any pack: someone chose a whole drive
PACKS = "https://emulationking.com/nintendo/gamecube/games/talesofsymphonia/texturepacks/pandavenom/"


class PackError(Exception):
    pass


def link(user):
    return Path(user, "Load/Textures", GAME)


def is_link(path):
    return os.path.islink(path) or os.path.isjunction(path)


def target(user):
    """The folder of the chosen pack, or None. The folder may be gone."""
    place = link(user)
    return Path(os.readlink(place).removeprefix("\\\\?\\")) if is_link(place) else None


def by_hand(user):
    """A pack that was copied into the runtime's folder without the launcher, or None."""
    return next((p for p in (link(user), link(user).with_name(SHORT)) if p.is_dir() and not is_link(p) and any(p.iterdir())), None)


def inspect(folder):
    """(the folder to use, number of textures, whether any is known to be from this game)"""
    folder = Path(folder)
    for name in (GAME, SHORT):  # chosen one level too high
        if (folder / name).is_dir():
            folder = folder / name
            break
    known = set(Path(__file__).with_suffix(".txt").read_text().split())
    count = seen = 0
    fits = old = archive = False
    for _, _, files in os.walk(folder):
        for file in files:
            if match := NAME.fullmatch(file):
                count += 1
                fits = fits or match[1].lower() in known
            else:
                old = old or bool(OLD_NAME.fullmatch(file))
                archive = archive or bool(ARCHIVE.fullmatch(file))
        seen += len(files)
        if seen > MOST_FILES:
            raise PackError("There are too many files in there. Choose the pack's own folder.")
    if not count:
        raise PackError("This pack is in an old format that no longer works." if old else
                        "Unpack the downloaded file first, then choose its folder." if archive else
                        "There are no textures for Dolphin in this folder.")
    return folder, count, fits


def font(folder):
    """The menu font's letters in the pack: {letter: 48 x 48 pixels as RGBA}. Empty if it has none that can be read."""
    names = dict(reversed(line.split()) for line in Path(__file__).with_name("hdfont.txt").read_text().splitlines())
    letters = {}
    for place, _, files in os.walk(folder):
        for file in files:
            match = NAME.fullmatch(file)
            letter = match and file.lower().startswith("tex1_24x24_") and names.get(match[1].lower())
            if letter and file.lower().endswith(".dds"):
                data = Path(place, file).read_bytes()
                # Plain 32-bit pixels, which is how packs keep small pictures
                if len(data) >= 128 + 48 * 48 * 4 and struct.unpack_from("<2I", data, 12) == (48, 48) and \
                        data[84:88] == bytes(4) and struct.unpack_from("<4I", data, 88) == (32, 0xFF0000, 0xFF00, 0xFF):
                    pixels = bytearray(data[128:128 + 48 * 48 * 4])
                    pixels[0::4], pixels[2::4] = pixels[2::4], pixels[0::4]
                    letters[letter] = bytes(pixels)
    return letters


def use(user, folder):
    place, folder = link(user), Path(folder).resolve()
    if place.is_dir() and not is_link(place) and any(place.iterdir()):
        raise PackError(f"There is a pack in {place} already. Move it away first.")
    if folder in place.resolve().parents:  # the link would lead back to itself
        raise PackError("Choose the pack's own folder.")
    place.parent.mkdir(parents=True, exist_ok=True)
    remove(user)
    try:
        if os.name == "nt":  # a junction needs no special rights, unlike a symbolic link
            import _winapi
            _winapi.CreateJunction(str(folder), str(place))
        else:
            place.symlink_to(folder, target_is_directory=True)
        os.listdir(place)
    except OSError:
        remove(user)
        raise PackError("This folder can't be used. The pack has to be on a drive of this PC.") from None


def remove(user):
    """Removes the link, or an empty folder in its place. Never the pack."""
    place = link(user)
    if os.path.islink(place):
        os.unlink(place)
    elif os.path.isjunction(place) or place.is_dir():
        os.rmdir(place)  # fails if there is anything in a real folder


def memory():
    """GB of memory in this PC"""
    if os.name != "nt":
        return os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES") / 2**30
    import ctypes

    class Status(ctypes.Structure):
        _fields_ = [("length", ctypes.c_ulong), ("load", ctypes.c_ulong), *[(n, ctypes.c_ulonglong) for n in "abcdefg"]]
    status = Status(length=ctypes.sizeof(Status))
    ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status))
    return status.a / 2**30
