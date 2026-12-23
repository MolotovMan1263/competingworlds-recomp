// SPDX-License-Identifier: GPL-3.0-or-later
// The module has nothing to set up when it loads.
int _fltused = 1;
int __stdcall start(void* module, unsigned long reason, void* reserved) { return 1; }
