# Credits

| Work | Used for | Licence |
|---|---|---|
| [ModernGekko](https://github.com/ExpansionPak/ModernGekko) and [RecompCore](https://github.com/ExpansionPak/RecompCore) | The runtime | GPL-3.0; RecompCore as Dolphin |
| [DolRecomp](https://github.com/ExpansionPak/DolRecomp) | Translating PowerPC code to C | GPL-3.0 |
| [Dolphin](https://github.com/dolphin-emu/dolphin) | Graphics, sound, input and the Android app | GPL-2.0-or-later, some parts differ |
| [tos-recomp](https://github.com/To-Recomp/tos-recomp) | `recomp/symphonia_lzx.c` is a C port of its `src/lzx.cpp`. It also showed where the overworld's extra wait is | MIT, by that file's header |
| [LLVM, Clang and LLD](https://llvm.org) | The compiler inside the on-device app | Apache-2.0 with LLVM exceptions |
| [Android's C library](https://android.googlesource.com/platform/bionic) (from the NDK) | A few headers and link files inside the on-device app | BSD and Apache-2.0 |
| gamemasterplc's "16:9 Widescreen" code, from Dolphin's `GQSEAF.ini` | The values for widescreen | |
| Codejunkies, goemon_guy, gamemasterpc and other code authors named in `GQSEAF.ini` | Addresses for several cheats | |

`build.py` downloads the first three and LLVM from their own repositories, at fixed versions. They aren't included here.

## MIT licence, for recomp/symphonia_lzx.c

Copyright (c) the tos-recomp contributors

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
