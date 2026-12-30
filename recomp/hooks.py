# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds our code changes (16:9, 60 fps overworld, fast unpacking, cheats) into the generated C. Run after dolrecomp, before building the module.

Contains no game code: only addresses and our own C. The widescreen values come from gamemasterplc's "16:9 Widescreen" Gecko code in Dolphin's GQSEAF.ini. Each change only
acts while the runtime (Core/Symphonia.cpp) has widescreen on, which shows as more than 640 at 0x8035D88C: the width of the picture in the game's units, 853.33 for 16:9.
"""
import glob
import os
import shutil


def wide(code):
    """Runs code while widescreen is on. w is the width, s and m the scales of a projection that shows all of it: m is a tiny bit less, so that the picture isn't centred."""
    return ("{ union { u32 u; f32 f; } w, s, m; w.u = mem_read32(ctx, 0x8035D88Cu); if (w.f > 640.5f && w.f < 2000.0f) "
            "{ s.f = 2.0f * (1.0f / w.f); m.u = s.u - 0x999Au; (void)m; " + code + " } }")


def width(value):
    return wide(f"ctx->fpr[4] = ctx->ps1[4] = {value};")


def right(scale, move):  # a projection in the game's memory that keeps its picture at the right edge
    return wide(f"s.f = (f32)(1.0 - 1280.0 / w.f); mem_write32(ctx, ctx->gpr[1] + {scale}u, m.u); mem_write32(ctx, ctx->gpr[1] + {move}u, s.u);")


def frame():  # GXSetScissor counts in 640ths of the whole picture
    return wide("ctx->gpr[3] = (u32)(s32)(((s32)ctx->gpr[3] + w.f - 640.0f) * 640.0f / w.f); ctx->gpr[5] = (u32)(ctx->gpr[5] * 640.0f / w.f + 1.5f);")


def closer():
    return wide("if (ctx->gpr[4] == 0 && mem_read16(ctx, 0x8035A762u) == 0x81u && w.f > 682.7f) ctx->fpr[0] = ctx->ps1[0] = (f64)(f32)(ctx->fpr[0] * (1.25 * w.f / 853.33331298828125));")


def further(register):  # to the left, by what the picture is wider than 16:9
    return wide(f"if (w.f > 854.0f) ctx->gpr[{register}] -= (u32)((w.f - 853.0f) * 0.5f);")


SMOOTH = "mem_read32(ctx, 0x800017FCu) == 0x36304650u"  # 60 fps overworld, set by Core/Symphonia.cpp


def cheat(bit):  # Core/Symphonia.h, enum Cheat
    return f"(mem_read32(ctx, 0x800017F8u) & {bit:#x}u)"


SITES = {
    0x800A0690: width("640.0"),
    0x80010360: width("(f64)w.f"),
    0x8002732C: width("(f64)w.f"),
    0x8000FCD8: wide("w.u -= 0x55u; ctx->fpr[4] = ctx->ps1[4] = (f64)w.f;"),  # not centred
    # GXSetProjection, orthographic: centre screens laid out for a width of 640
    0x8011717C: wide("if (mem_read32(ctx, ctx->gpr[3]) == s.u) ctx->fpr[0] = ctx->ps1[0] = (f64)(f32)(-640.0 / w.f);"),
    # overworld map: its own shape, kept at the right edge
    0x80C2949C: right(512, 524),
    0x80C2A440: right(128, 140),
    # the map repeats itself to all sides, and this is the frame that hides the repeats
    0x80C29A50: frame(),
    0x80C2A604: frame(),
    # title screen: move closer, because its scenery ends just outside the original picture
    0x80117158: closer(),
    0x80117160: closer(),
    # overworld at 60 fps: leave out the extra wait for the screen (found by To-Recomp/tos-recomp) ...
    0x80C01184: f"if ({SMOOTH}) goto label_80C01190;",
    # ... and count the skit timer every other frame, so that it keeps its 30 counts a second
    0x80029A78: f"if ({SMOOTH} && ctx->gpr[13] && (mem_read32(ctx, 0x8035A628u) & 1u)) goto label_80029A80;",
    # cheats: pass enemies in dungeons unnoticed
    0x80011BD4: f"if ({cheat(16)}) goto label_80011BDC;",
    0x80011C48: f"if ({cheat(16)}) goto label_80011C50;",
    # no depth blur on field maps: leave both functions right after they start
    0x80023C10: f"if ({cheat(256)}) goto label_80023FF4;",
    0x8003EFA4: f"if ({cheat(256)}) goto label_8003F35C;",
    # unpack .cab data with recomp/symphonia_lzx.c instead of the recompiled decoder (about 794 files)
    0x8015ABC4: "{ extern void symphonia_lzx_init(CPUState*); symphonia_lzx_init(ctx); }",
    0x8015ACA4: "{ extern int symphonia_lzx_frame(CPUState*); if (symphonia_lzx_frame(ctx)) goto label_8015ACAC; }",
    0x80C2B620: wide("if (mem_read32(ctx, ctx->gpr[1] + 100u) >= 0x80C2B000u) mem_write32(ctx, ctx->gpr[3], m.u);"),
    # the list of orders in battle waits at the left, just outside a 16:9 picture
    0x8126B8C4: further(5),
    0x812710E4: further(5),
    0x8126B9E4: further(0),
    0x8126BA54: further(0),
}
MARK = "/* widescreen */ "


def apply(generated):
    shutil.copy(os.path.join(os.path.dirname(os.path.abspath(__file__)), "symphonia_lzx.c"), generated + "/chunks/")
    chunks = glob.glob(generated + "/chunks/*.c")
    left = dict(SITES)
    changed = 0
    for path in chunks:
        text = open(path, encoding="utf-8", newline="").read()
        old = text
        for site, code in SITES.items():
            start = text.find(f"\nlabel_{site:08X}:")
            if start < 0:
                continue
            end = text.index(f"\nlabel_{site + 4:08X}:", start)
            body = "\n".join(x for x in text[start:end].split("\n") if MARK not in x).rstrip("\n")
            text = text[:start] + body + "\n    " + MARK + code + "\n" + text[end:]
            left.pop(site)
        if text != old:
            open(path, "w", encoding="utf-8", newline="").write(text)
            changed += 1
    if left:
        raise RuntimeError("not found: " + ", ".join(hex(x) for x in left))
    return changed
