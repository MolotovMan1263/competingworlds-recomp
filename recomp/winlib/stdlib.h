// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "stddefs.h"
void* malloc(size_t);
void* calloc(size_t, size_t);
void* realloc(void*, size_t);
void free(void*);
__declspec(noreturn) void abort(void);
#define _byteswap_ushort __builtin_bswap16
#define _byteswap_ulong __builtin_bswap32
#define _byteswap_uint64 __builtin_bswap64
