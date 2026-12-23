// SPDX-License-Identifier: MIT
//
// Native unpacker for the game's .cab data (Microsoft Cabinet LZX), in place of the recompiled one at 0x8015AF34.
// C port of src/lzx.cpp from https://github.com/To-Recomp/tos-recomp (MIT, per that file's header).
// recomp/hooks.py copies this next to the generated code and hooks it in.
#include "../generated.h"

#include <string.h>

enum { FAST_BITS = 10, NUM_CHARS = 256, PRETREE = 20, NUM_LENGTHS = 249, FRAME = 32768, MAX_IN = FRAME + 6144, MAX_SYMS = 256 + 8 * 34 };

typedef struct { u16 fast[1 << FAST_BITS]; u16 sorted[MAX_SYMS]; u16 count[17]; } Tree;
typedef struct { const u8* in; u32 len, pos, buf; int left; } Bits;

static struct {
    u8 window[1 << 16];
    u32 mask, wpos, r0, r1, r2, slots, type, remaining, length, intel_size, intel_pos, frames;
    int header_read, intel, intel_started;
    u8 main_len[MAX_SYMS], length_len[NUM_LENGTHS], aligned_len[8];
    Tree main, lengths, aligned;
    u32 base[52];
    u8 extra[52];
} z;

static int ready;    // set by init, cleared when the game's own decoder has to take over
static u8 input[MAX_IN + 8], output[FRAME];

static void need(Bits* b, int n) {
    while (b->left < n) {
        u32 w = 0;
        if (b->pos < b->len) w = b->in[b->pos] | (b->pos + 1 < b->len ? (u32)b->in[b->pos + 1] << 8 : 0u);
        b->pos += 2;
        b->buf |= w << (16 - b->left);
        b->left += 16;
    }
}
static u32 bits(Bits* b, int n) {
    if (!n) return 0;
    need(b, n);
    const u32 v = b->buf >> (32 - n);
    b->buf <<= n;
    b->left -= n;
    return v;
}
static u32 bit_position(const Bits* b) { return b->pos * 8 - (u32)b->left; }

static int build(Tree* t, const u8* len, u32 n) {
    memset(t->count, 0, sizeof t->count);
    for (u32 i = 0; i < n; ++i) {
        if (len[i] > 16) return 0;
        ++t->count[len[i]];
    }
    t->count[0] = 0;
    int left = 1;
    for (int l = 1; l <= 16; ++l) {
        left = (left << 1) - t->count[l];
        if (left < 0) return 0;
    }
    u16 at[18] = {0};
    for (int l = 1; l <= 16; ++l) at[l + 1] = (u16)(at[l] + t->count[l]);
    memset(t->sorted, 0, sizeof t->sorted);
    for (u32 i = 0; i < n; ++i)
        if (len[i]) t->sorted[at[len[i]]++] = (u16)i;
    memset(t->fast, 0, sizeof t->fast);
    u32 code = 0, index = 0;
    for (u32 l = 1; l <= FAST_BITS; ++l) {
        for (u32 k = 0; k < t->count[l]; ++k, ++index, ++code) {
            const u32 first = code << (FAST_BITS - l), span = 1u << (FAST_BITS - l);
            for (u32 j = 0; j < span; ++j) t->fast[first + j] = (u16)((t->sorted[index] << 5) | l);
        }
        code <<= 1;
    }
    return 1;
}

static int symbol(Bits* b, const Tree* t) {
    need(b, 16);
    const u16 e = t->fast[b->buf >> (32 - FAST_BITS)];
    if (e) {
        b->buf <<= e & 31;
        b->left -= e & 31;
        return e >> 5;
    }
    int code = 0, first = 0, index = 0;
    for (int l = 1; l <= 16; ++l) {
        code |= (int)((b->buf >> (32 - l)) & 1);
        const int count = t->count[l];
        if (code - count < first) {
            b->buf <<= l;
            b->left -= l;
            return t->sorted[index + (code - first)];
        }
        index += count;
        first = (first + count) << 1;
        code <<= 1;
    }
    return -1;
}

static int read_lengths(Bits* b, u8* len, u32 x, u32 last) {
    static Tree pre;
    u8 pre_len[PRETREE];
    for (int i = 0; i < PRETREE; ++i) pre_len[i] = (u8)bits(b, 4);
    if (!build(&pre, pre_len, PRETREE)) return 0;
    while (x < last) {
        const int s = symbol(b, &pre);
        if (s < 0) return 0;
        u32 run = 1;
        int v = 0;
        if (s == 17) run = bits(b, 4) + 4;
        else if (s == 18) run = bits(b, 5) + 20;
        else {
            int d = s;
            if (s == 19) {
                run = bits(b, 1) + 4;
                d = symbol(b, &pre);
                if (d < 0 || d > 16) return 0;
            }
            v = len[x] - d;
            if (v < 0) v += 17;
        }
        if (run > last - x) return 0;
        memset(len + x, v, run);
        x += run;
    }
    return 1;
}

static int start(u32 window_bits) {
    if (window_bits != 15 && window_bits != 16) return 0;  // the game always uses 15
    memset(&z, 0, sizeof z);
    z.mask = (1u << window_bits) - 1;
    z.slots = window_bits * 2;
    z.r0 = z.r1 = z.r2 = 1;
    for (u32 i = 0, j = 0; i < 52; i += 2) {
        z.extra[i] = z.extra[i + 1] = (u8)j;
        if (i && j < 17) ++j;
    }
    for (u32 i = 0, base = 0; i < 52; ++i) {
        z.base[i] = base;
        base += 1u << z.extra[i];
    }
    return 1;
}

static u32 le32(const u8* p) { return p[0] | (u32)p[1] << 8 | (u32)p[2] << 16 | (u32)p[3] << 24; }

static int decode(const u8* in, u32 in_len, u8* out, u32 out_len) {
    Bits b = {in, in_len, 0, 0, 0};
    if (!z.header_read) {
        z.intel = (int)bits(&b, 1);
        if (z.intel) {
            const u32 hi = bits(&b, 16);
            z.intel_size = hi << 16 | bits(&b, 16);
        }
        z.header_read = 1;
    }
    for (u32 done = 0; done < out_len;) {
        if (!z.remaining) {
            if (z.type == 3 && (z.length & 1)) {
                b.pos += 1;
                b.buf = 0;
                b.left = 0;
            }
            z.type = bits(&b, 3);
            const u32 hi = bits(&b, 16);
            z.remaining = z.length = hi << 8 | bits(&b, 8);
            if (z.type < 1 || z.type > 3 || !z.length) return 0;
            if (z.type == 2) {
                for (int i = 0; i < 8; ++i) z.aligned_len[i] = (u8)bits(&b, 3);
                if (!build(&z.aligned, z.aligned_len, 8)) return 0;
            }
            if (z.type != 3) {
                const u32 n = NUM_CHARS + z.slots * 8;
                if (!read_lengths(&b, z.main_len, 0, NUM_CHARS) || !read_lengths(&b, z.main_len, NUM_CHARS, n) || !build(&z.main, z.main_len, n)) return 0;
                if (z.main_len[0xE8]) z.intel_started = 1;
                if (!read_lengths(&b, z.length_len, 0, NUM_LENGTHS) || !build(&z.lengths, z.length_len, NUM_LENGTHS)) return 0;
            } else {
                z.intel_started = 1;
                b.pos = (bit_position(&b) / 16 + 1) * 2;
                b.buf = 0;
                b.left = 0;
                if (b.pos + 12 > in_len) return 0;
                z.r0 = le32(in + b.pos), z.r1 = le32(in + b.pos + 4), z.r2 = le32(in + b.pos + 8);
                b.pos += 12;
            }
        }
        u32 run = z.remaining < out_len - done ? z.remaining : out_len - done;
        z.remaining -= run;
        if (z.type == 3) {
            if (b.pos + run > in_len) return 0;
            for (; run; --run) {
                z.window[z.wpos] = out[done++] = in[b.pos++];
                z.wpos = (z.wpos + 1) & z.mask;
            }
        }
        while (run) {
            int s = symbol(&b, &z.main);
            if (s < 0) return 0;
            if (s < NUM_CHARS) {
                z.window[z.wpos] = out[done++] = (u8)s;
                z.wpos = (z.wpos + 1) & z.mask;
                --run;
                continue;
            }
            s -= NUM_CHARS;
            u32 length = (u32)s & 7;
            const u32 slot = (u32)s >> 3;
            if (length == 7) {
                const int more = symbol(&b, &z.lengths);
                if (more < 0) return 0;
                length += (u32)more;
            }
            length += 2;
            u32 offset;
            if (slot == 0) offset = z.r0;
            else if (slot == 1) offset = z.r1, z.r1 = z.r0, z.r0 = offset;
            else if (slot == 2) offset = z.r2, z.r2 = z.r0, z.r0 = offset;
            else {
                const u32 extra = z.extra[slot];
                u32 v;
                if (z.type == 2 && extra >= 3) {
                    v = bits(&b, (int)extra - 3) << 3;
                    const int a = symbol(&b, &z.aligned);
                    if (a < 0) return 0;
                    v += (u32)a;
                } else {
                    v = bits(&b, (int)extra);
                }
                offset = z.base[slot] - 2 + v;
                z.r2 = z.r1, z.r1 = z.r0, z.r0 = offset;
            }
            if (length > run || !offset || offset > z.mask + 1) return 0;
            run -= length;
            for (u32 src = (z.wpos - offset) & z.mask; length; --length) {
                z.window[z.wpos] = out[done++] = z.window[src];
                src = (src + 1) & z.mask;
                z.wpos = (z.wpos + 1) & z.mask;
            }
        }
        if (bit_position(&b) > in_len * 8 && z.type != 3) return 0;
    }
    if (z.intel && z.intel_started && z.intel_size && z.frames < 32768 && out_len > 10) {
        s32 pos = (s32)z.intel_pos;
        const s32 size = (s32)z.intel_size;
        for (u8 *d = out, *end = out + out_len - 10; d < end;) {
            if (*d++ != 0xE8) {
                ++pos;
                continue;
            }
            const s32 target = (s32)le32(d);
            if (target >= -pos && target < size) {
                const s32 rel = target >= 0 ? target - pos : target + size;
                d[0] = (u8)rel, d[1] = (u8)(rel >> 8), d[2] = (u8)(rel >> 16), d[3] = (u8)(rel >> 24);
            }
            d += 4;
            pos += 5;
        }
    }
    z.intel_pos += out_len;
    ++z.frames;
    return 1;
}

#ifdef SYMPHONIA_LZX_STANDALONE
int lzx_start(u32 window_bits) { return start(window_bits); }
int lzx_decode(const u8* in, u32 in_len, u8* out, u32 out_len) { return decode(in, in_len, out, out_len); }
#else
static u8* ram(CPUState* ctx, u32 address, u32 size) {
    return address >= 0x80000000u && address < 0x81800000u && size <= 0x81800000u - address ? get_ram_ptr(ctx, address, size, NULL) : NULL;
}

// lzx_init(window, window_bits): called as the game sets up its own decoder, once per cabinet
void symphonia_lzx_init(CPUState* ctx) { ready = start(ctx->gpr[4]); }

// lzx_decode_frame(out, out_size, in, in_size). Returns 0 to let the game's own decoder do it.
int symphonia_lzx_frame(CPUState* ctx) {
    const u32 out_len = ctx->gpr[4], in_len = ctx->gpr[6];
    u8* out = ram(ctx, ctx->gpr[3], out_len);
    const u8* in = ram(ctx, ctx->gpr[5], in_len);
    if (!ready || g_mem_write_journal || !out || !in || out_len > FRAME || in_len > MAX_IN) return ready = 0;
    memcpy(input, in, in_len);  // the two may overlap
    if (!decode(input, in_len, output, out_len)) return ready = 0;
    memcpy(out, output, out_len);
    ctx->downcount -= (s32)(out_len * 4);  // a nominal cost, far below the original's
    ctx->gpr[3] = 0;
    return 1;
}
#endif
