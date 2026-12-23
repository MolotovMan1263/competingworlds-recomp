// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#define HUGE_VAL __builtin_huge_val()
#define INFINITY __builtin_inff()
#define NAN __builtin_nanf("")
#define isnan(x) __builtin_isnan(x)
#define isinf(x) __builtin_isinf(x)
#define isfinite(x) __builtin_isfinite(x)
#define isnormal(x) __builtin_isnormal(x)
#define signbit(x) __builtin_signbit(x)
double fabs(double), sqrt(double), floor(double), ceil(double), trunc(double), rint(double), nearbyint(double), round(double);
double fma(double, double, double), fmod(double, double), ldexp(double, int), frexp(double, int*), copysign(double, double);
float sqrtf(float), floorf(float), ceilf(float), truncf(float), rintf(float), nearbyintf(float), roundf(float);
float fmaf(float, float, float), fmodf(float, float), copysignf(float, float);
static __inline float fabsf(float x) { return __builtin_fabsf(x); }
static __inline float ldexpf(float x, int n) { return (float)ldexp(x, n); }
