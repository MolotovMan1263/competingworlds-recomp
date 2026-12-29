# SPDX-License-Identifier: GPL-3.0-or-later
"""Checks and extracts your own disc images. Only reads the ISO."""
import hashlib
import os
import struct

GAME_ID = b"GQSEAF"
DOL_SHA1 = "01a4ad21219e5635cbca144ea5de0c3dd284dc39"


class DiscError(Exception):
    pass


def check_japanese(path):
    """Checks that this is a Japanese disc and returns its number, 1 or 2. The runtime reads compressed ones too."""
    with open(path, "rb") as file:
        kind = file.read(4)
        # Where the first bytes of the disc are in each kind of file
        file.seek({b"CISO": 0x8000, b"RVZ\x01": 0x58, b"WIA\x01": 0x58}.get(kind, 0))
        found, number = file.read(6), file.read(1)
    if kind == b"\x01\xc0\x0b\xb1":
        raise DiscError("GCZ files don't work here. Convert it to ISO or RVZ in Dolphin first.")
    if found == GAME_ID:
        raise DiscError("This is your USA disc. The voices are on the Japanese one.")
    if found != b"GTOJAF":
        raise DiscError("This isn't a disc of the Japanese GameCube version.")
    return number[0] + 1 if number else 1


class Disc:
    def __init__(self, path):
        self.path = path
        self.size = os.path.getsize(path)
        self.file = open(path, "rb")
        self.boot = self.read(0, 0x440)
        if self.boot[:4] in (b"RVZ\x01", b"WIA\x01", b"CISO") or self.boot[:4] == b"\x01\xc0\x0b\xb1":
            raise DiscError(f"{path} is compressed. Convert it to ISO in Dolphin first (right-click, Convert File).")
        if struct.unpack_from(">I", self.boot, 0x1C)[0] != 0xC2339F3D:
            raise DiscError(f"{path} is not a GameCube disc image.")
        if self.boot[:6] != GAME_ID or self.boot[7] != 0:
            found = self.boot[:6].decode("ascii", "replace")
            raise DiscError(f"{path} is {found} revision {self.boot[7]}. Only the USA version (GQSEAF, revision 0) works.")
        self.number = self.boot[6] + 1
        self.dol_at, self.fst_at, self.fst_size = struct.unpack_from(">III", self.boot, 0x420)

    def read(self, at, count):
        self.file.seek(at)
        data = self.file.read(count)
        if len(data) != count:
            raise DiscError(f"{self.path} is cut short ({self.size:,} bytes).")
        return data

    def dol(self):
        head = struct.unpack(">54I", self.read(self.dol_at, 0xD8))
        data = self.read(self.dol_at, max(a + b for a, b in zip(head[:18], head[36:54])))
        if hashlib.sha1(data).hexdigest() != DOL_SHA1:
            raise DiscError(f"{self.path}: the game's program has been changed. An unmodified disc is needed.")
        return data

    def files(self):
        """(offset, size, path) of every file."""
        fst = self.read(self.fst_at, self.fst_size)
        count = struct.unpack_from(">I", fst, 8)[0]
        stack = [(count, "")]
        for i in range(1, count):
            while i >= stack[-1][0]:
                stack.pop()
            word, at, size = struct.unpack_from(">III", fst, i * 12)
            start = count * 12 + (word & 0xFFFFFF)
            path = stack[-1][1] + fst[start:fst.index(b"\0", start)].decode("shift_jis", "replace")
            if word >> 24:
                stack.append((size, path + "/"))
            else:
                yield at, size, path

    def extract(self, out):
        """Writes sys/ and files/ the way the runtime expects them."""
        root = os.path.realpath(out)

        def save(name, at, size):
            path = os.path.realpath(os.path.join(root, *name.split("/")))
            if os.path.commonpath([root, path]) != root:
                raise DiscError(f"unsafe path on the disc: {name!r}")
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "wb") as f:
                while size:
                    part = self.read(at, min(size, 1 << 22))
                    f.write(part)
                    at += len(part)
                    size -= len(part)

        dol = self.dol()
        for at, size, name in self.files():
            save("files/" + name, at, size)
        save("sys/boot.bin", 0, 0x440)
        save("sys/bi2.bin", 0x440, 0x2000)
        a, b = struct.unpack(">II", self.read(0x2454, 8))
        save("sys/apploader.img", 0x2440, 0x20 + a + b)
        save("sys/fst.bin", self.fst_at, self.fst_size)
        save("sys/main.dol", self.dol_at, len(dol))
