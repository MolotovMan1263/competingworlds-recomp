// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "stddefs.h"
#include <stdarg.h>
typedef struct _iobuf FILE;
FILE* __acrt_iob_func(unsigned);
int __stdio_common_vfprintf(unsigned long long, FILE*, const char*, void*, va_list);
#define stdin __acrt_iob_func(0)
#define stdout __acrt_iob_func(1)
#define stderr __acrt_iob_func(2)
static __inline int fprintf(FILE* file, const char* format, ...)
{
    va_list list;
    va_start(list, format);
    int result = __stdio_common_vfprintf(0, file, format, 0, list);
    va_end(list);
    return result;
}
