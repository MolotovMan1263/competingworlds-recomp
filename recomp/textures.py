# SPDX-License-Identifier: GPL-3.0-or-later
"""Decodes the GameCube texture formats the menus use, and writes PNG files. No dependencies."""
import struct
import zlib

BLOCKS = {0: (8, 8, 32), 1: (8, 4, 32), 2: (8, 4, 32), 3: (4, 4, 32), 4: (4, 4, 32), 5: (4, 4, 32),
          8: (8, 8, 32), 9: (8, 4, 32), 14: (8, 8, 32)}


def rgb565(v):
    return ((v >> 11) * 255 // 31, ((v >> 5) & 63) * 255 // 63, (v & 31) * 255 // 31, 255)


def rgb5a3(v):
    if v & 0x8000:
        return tuple(((v >> s) & 31) * 255 // 31 for s in (10, 5, 0)) + (255,)
    return tuple(((v >> s) & 15) * 17 for s in (8, 4, 0)) + ((v >> 12) * 255 // 7,)


def ia8(v):
    return (v & 255,) * 3 + (v >> 8,)


PALETTES = {0: ia8, 1: rgb565, 2: rgb5a3}


def size(w, h, fmt):
    bw, bh, n = BLOCKS[fmt]
    return -(-w // bw) * -(-h // bh) * n


def decode(data, w, h, fmt, palette=None):
    """Returns RGBA bytes."""
    bw, bh, n = BLOCKS[fmt]
    out = bytearray(w * h * 4)

    def put(x, y, c):
        if x < w and y < h:
            out[(y * w + x) * 4:(y * w + x) * 4 + 4] = bytes(c)

    p = 0
    for by in range(0, h, bh):
        for bx in range(0, w, bw):
            b = data[p:p + n]
            p += n
            if fmt == 14:  # CMPR: four small DXT1 blocks
                for k in range(4):
                    c0, c1, bits = struct.unpack_from(">HHI", b, k * 8)
                    a, d = rgb565(c0), rgb565(c1)
                    if c0 > c1:
                        mix = [a, d, tuple((5 * i + 3 * j) >> 3 for i, j in zip(a, d)),
                               tuple((3 * i + 5 * j) >> 3 for i, j in zip(a, d))]
                    else:
                        half = tuple((i + j) // 2 for i, j in zip(a, d))
                        mix = [a, d, half, half[:3] + (0,)]
                    for i in range(16):
                        put(bx + (k & 1) * 4 + i % 4, by + (k >> 1) * 4 + i // 4, mix[bits >> (30 - 2 * i) & 3])
                continue
            for i in range(bw * bh):
                if fmt in (0, 8):
                    v = b[i // 2] >> (0 if i & 1 else 4) & 15
                    c = palette[v] if fmt == 8 else (v * 17,) * 4
                elif fmt in (1, 9):
                    c = palette[b[i]] if fmt == 9 else (b[i],) * 4
                elif fmt == 2:
                    c = ((b[i] & 15) * 17,) * 3 + ((b[i] >> 4) * 17,)
                else:
                    c = {3: ia8, 4: rgb565, 5: rgb5a3}[fmt](struct.unpack_from(">H", b, i * 2)[0])
                put(bx + i % bw, by + i // bw, c)
    return bytes(out)


def tpl(data, start, index):
    """Picture [index] of the TPL at [start]: (width, height, RGBA)."""
    magic, count, table = struct.unpack_from(">III", data, start)
    if magic != 0x0020AF30 or index >= count:
        raise ValueError(f"no picture {index} at {start:#x}")
    image, pal = struct.unpack_from(">II", data, start + table + 8 * index)
    h, w, fmt, at = struct.unpack_from(">HHII", data, start + image)
    colours = None
    if pal:
        n, _, pfmt, pat = struct.unpack_from(">HHII", data, start + pal)
        colours = [PALETTES[pfmt](v) for v in struct.unpack_from(f">{n}H", data, start + pat)]
        colours += [(0, 0, 0, 0)] * (256 - n)
    return w, h, decode(data[start + at:start + at + size(w, h, fmt)], w, h, fmt, colours)


def png(path, w, h, rgba):
    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))
    raw = b"".join(b"\0" + rgba[y * w * 4:(y + 1) * w * 4] for y in range(h))
    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) +
                chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))
