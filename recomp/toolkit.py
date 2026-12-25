# SPDX-License-Identifier: GPL-3.0-or-later
"""Packs what the app needs to build the game's code on the device: C sources and headers, the C library's
link stubs, our changes and the compiler options. Contains no game data.
"""
import hashlib
import io
import subprocess
import zipfile
from pathlib import Path

from . import hooks

HEADERS = ["math.h", "stdatomic.h", "stdbool.h", "stddef.h", "stdint.h", "stdio.h", "stdlib.h", "string.h"]
SOURCES = ["cpu", "cpu_exception", "cpu_interpreter", "cpu_interpreter_table", "cpu_interpreter_float", "cpu_interpreter_integer"]
# Versions of the toolkit whose game is just as good, so that an update of the app doesn't cost a new build. Empty this when
# a change to hooks.py, symphonia_lzx.c or the runtime needs one.
EARLIER = ["d74fd9cb10dcc177"]  # 0.1.0 to 0.5.1, which only took longer to build
# Paths are relative to the app's work folder. Keep these in step with module-template/CMakeLists.txt. More than half of the
# compiler's time went into one search for repeated reads from memory, which finds next to nothing in this code: hence -mllvm.
COMPILE = """--target=aarch64-linux-android29
-march=armv8.2-a
-mtune=cortex-x3
-O2
-mllvm
-enable-gvn-memdep=false
-DNDEBUG
-std=gnu11
-fPIC
-fvisibility=hidden
-ffp-contract=off
-fno-fast-math
-fno-stack-protector
-w
-nostdinc
-isystem
toolkit/include/clang
-isystem
toolkit/include/sys
-Itoolkit/include/gx
-Itoolkit/include/abi
-Iout/generated
-Iout/generated/chunks
-DMODULE_GAME_ID="GQSEAF"
-DDOLRECOMP_CPU_HEADER="core/cpu.h"
"""
LINK = """-EL
-m
aarch64linux
-shared
-z
now
-z
relro
-z
defs
-z
max-page-size=16384
--fix-cortex-a53-843419
--hash-style=gnu
--eh-frame-hdr
--version-script=toolkit/module.exports
-soname
gGQSEAF_recomp.so
-o
gGQSEAF_recomp.so
toolkit/lib/crtbegin_so.o
@objects.rsp
toolkit/lib/libclang_rt.builtins.a
toolkit/lib/libm.so
toolkit/lib/libc.so
toolkit/lib/crtend_so.o
"""


def system_headers(ndk):
    """The C library headers that the game code reaches, by the name it includes them with."""
    llvm = ndk / "toolchains/llvm/prebuilt/windows-x86_64"
    root = (llvm / "sysroot/usr/include").resolve()
    text = "".join(f"#include <{h}>\n" for h in HEADERS)
    listed = subprocess.run([str(llvm / "bin/clang.exe"), "--target=aarch64-linux-android29", "-M", "-xc", "-"], input=text,
                            text=True, stdout=subprocess.PIPE, check=True).stdout
    for name in listed.replace("\\\n", "\n").replace("\\ ", "\0").split():
        path = Path(name.replace("\0", " "))
        if not path.exists() or not path.resolve().is_relative_to(root):
            continue
        short = path.resolve().relative_to(root).as_posix()
        yield short.removeprefix("aarch64-linux-android/"), path


def hook_lines():
    return "".join(f"{site:08X}\t{code}\n" for site, code in hooks.SITES.items())


def build(dolphin, llvm_source, ndk, out, earlier=EARLIER):
    files = {"compile.txt": COMPILE.encode(), "link.txt": LINK.encode(),
             "hooks.txt": hook_lines().encode()}
    for name in SOURCES:
        files[f"src/{name}.c"] = dolphin / f"GXRuntime/src/core/{name}.c"
    files["src/module_export.c"] = dolphin / "module-template/module_export.c"
    files["src/symphonia_lzx.c"] = Path(__file__).with_name("symphonia_lzx.c")
    files["module.exports"] = dolphin / "module-template/module.exports"
    files["include/abi/StaticRecompABI.h"] = dolphin / "Source/Core/Core/PowerPC/StaticRecomp/StaticRecompABI.h"
    for folder in ("include", "src/core"):
        for path in (dolphin / "GXRuntime" / folder).rglob("*.h"):
            files[("include/gx/" if folder == "include" else "src/") + path.relative_to(dolphin / "GXRuntime" / folder).as_posix()] = path
    for path in (llvm_source / "clang/lib/Headers").glob("*.h"):
        if path.name.startswith(("std", "__std", "float", "limits", "arm_acle")):
            files[f"include/clang/{path.name}"] = path
    for name, path in system_headers(ndk):
        files[f"include/sys/{name}"] = path
    llvm = ndk / "toolchains/llvm/prebuilt/windows-x86_64"
    for name in ("crtbegin_so.o", "crtend_so.o", "libc.so", "libm.so"):
        files[f"lib/{name}"] = llvm / "sysroot/usr/lib/aarch64-linux-android/29" / name
    files["lib/libclang_rt.builtins.a"] = next(llvm.glob("lib/clang/*/lib/linux/libclang_rt.builtins-aarch64-android.a"))

    packed = io.BytesIO()
    with zipfile.ZipFile(packed, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            data = files[name] if isinstance(files[name], bytes) else files[name].read_bytes()
            z.writestr(zipfile.ZipInfo(name, (2000, 1, 1, 0, 0, 0)), data, zipfile.ZIP_DEFLATED)
    out.mkdir(parents=True, exist_ok=True)
    (out / "toolkit.zip").write_bytes(packed.getvalue())
    # The app rebuilds the game when this changes, unless it has one from an earlier version in the list.
    version = hashlib.sha256(packed.getvalue()).hexdigest()[:16]
    (out / "toolkit.txt").write_text("\n".join([version, *earlier]), newline="\n")
    return len(files)
