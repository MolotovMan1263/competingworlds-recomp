# SPDX-License-Identifier: GPL-3.0-or-later
"""Build a DOL for the recompiler that also contains the field and battle .rel code.

Symphonia always loads each module into the same slot, so its code can be linked there ahead of time
and recompiled like normal executable text.  The runtime hashes every chunk before running it, so if a
module ever loads elsewhere, the fallback JIT is used instead.
"""
import struct

# module id: (file, load address, bss address), observed in a running game
SLOTS = {2: ("US_r_Top2field.rel", 0x80C00020, 0x80C6EC20),
         1: ("US_r_Top2Btl.rel", 0x81200020, 0x812BFD20)}


def link(path, mid, base, bss):
    d = bytearray(open(path, "rb").read())
    u = lambda o: struct.unpack_from(">I", d, o)[0]
    assert u(0) == mid, f"{path}: module id {u(0)}"
    n, info = u(0x0C), u(0x10)
    addr, code = {0: 0}, []
    for i in range(n):
        off, size = u(info + i * 8), u(info + i * 8 + 4)
        if not size:
            continue
        addr[i] = base + (off & ~1) if off & ~1 else bss
        if off & 1:
            code.append((off & ~1, size))
    img = bytearray(d)
    count = 0
    for k in range(0, u(0x2C), 8):
        src, p = u(u(0x28) + k), u(u(0x28) + k + 4)
        assert src in (0, mid), f"unexpected import from module {src}"
        sec, pos = 0, 0
        while True:
            skip, typ, s, add = struct.unpack_from(">HBBI", d, p)
            p += 8
            pos += skip
            if typ == 203:  # end
                break
            if typ == 202:  # switch section
                sec, pos = s, 0
                continue
            if typ in (0, 201):
                continue
            t = (add if src == 0 else addr[s] + add) & 0xFFFFFFFF
            o = (addr[sec] - base) + pos
            pc = addr[sec] + pos
            count += 1
            if typ == 1:
                struct.pack_into(">I", img, o, t)
            elif typ in (3, 4):
                struct.pack_into(">H", img, o, t & 0xFFFF)
            elif typ == 5:
                struct.pack_into(">H", img, o, t >> 16)
            elif typ == 6:
                struct.pack_into(">H", img, o, ((t + 0x8000) >> 16) & 0xFFFF)
            elif typ in (2, 10):
                v = t if typ == 2 else (t - pc)
                assert typ == 2 or -0x2000000 <= t - pc < 0x2000000
                w = struct.unpack_from(">I", img, o)[0]
                struct.pack_into(">I", img, o, (w & ~0x03FFFFFC) | (v & 0x03FFFFFC))
            elif typ in (7, 8, 9, 11, 12, 13):
                v = t if typ < 10 else (t - pc)
                w = struct.unpack_from(">I", img, o)[0]
                struct.pack_into(">I", img, o, (w & ~0xFFFC) | (v & 0xFFFC))
            else:
                raise SystemExit(f"unhandled relocation type {typ}")
    assert len(code) == 1
    off, size = code[0]
    return base + off, bytes(img[off:off + size]), count


def build(game, out):
    dol = bytearray(open(f"{game}/sys/main.dol", "rb").read())
    hdr = lambda o: struct.unpack_from(">I", dol, o)[0]
    slot = next(i for i in range(7) if not hdr(0x90 + i * 4))
    for mid, (name, base, bss) in SLOTS.items():
        at, text, count = link(f"{game}/files/{name}", mid, base, bss)
        print(f"{name}: text 0x{at:08X}-0x{at + len(text):08X}, {count} relocations")
        while len(dol) % 32:
            dol.append(0)
        assert slot < 7
        struct.pack_into(">I", dol, slot * 4, len(dol))
        struct.pack_into(">I", dol, 0x48 + slot * 4, at)
        struct.pack_into(">I", dol, 0x90 + slot * 4, len(text))
        dol += text
        slot += 1
    open(out, "wb").write(dol)
    print("wrote", out, len(dol))
