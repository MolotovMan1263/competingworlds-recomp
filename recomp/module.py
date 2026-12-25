# SPDX-License-Identifier: GPL-3.0-or-later
"""Compiles the game's code for Windows with only the bundled clang and lld. Finished parts are kept, so it can be stopped
and continued. The options are those of module-template/CMakeLists.txt.
"""
import ctypes
import hashlib
import os
import shutil
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

SOURCES = ["cpu", "cpu_exception", "cpu_interpreter", "cpu_interpreter_table", "cpu_interpreter_float", "cpu_interpreter_integer"]
# See toolkit.py about -mllvm.
OPTIONS = ["--target=x86_64-pc-windows-msvc", "-O2", "-mllvm", "-enable-gvn-memdep=false", "-DNDEBUG", "-std=gnu11",
           "-ffp-contract=off", "-fno-fast-math", "-fno-stack-protector", "-w", "-nostdinc",
           '-DMODULE_GAME_ID="GQSEAF"', '-DDOLRECOMP_CPU_HEADER="core/cpu.h"']
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
LOW_PRIORITY = getattr(subprocess, "BELOW_NORMAL_PRIORITY_CLASS", 0)  # so that the PC stays usable


class CompileError(Exception):
    pass


def pack(dolphin, llvm_source, out):
    """Copies what compiling the game's code needs. Nothing in it comes from a disc."""
    out = Path(out)
    shutil.rmtree(out, ignore_errors=True)
    shutil.copytree(Path(__file__).with_name("winlib"), out / "winlib")
    (out / "clang").mkdir()
    for path in (llvm_source / "clang/lib/Headers").glob("*.h"):
        shutil.copyfile(path, out / "clang" / path.name)
    shutil.copytree(dolphin / "GXRuntime/include", out / "gx")
    (out / "src").mkdir()
    for path in (dolphin / "GXRuntime/src/core").iterdir():
        if path.stem in SOURCES or path.suffix == ".h":
            shutil.copyfile(path, out / "src" / path.name)
    for path in (dolphin / "module-template/module_export.c", dolphin / "module-template/gen_module_tables.py",
                 dolphin / "Source/Core/Core/PowerPC/StaticRecomp/StaticRecompABI.h"):
        shutil.copyfile(path, out / "src" / path.name)


def digest(paths, *more):
    total = hashlib.sha256(repr(more).encode())
    for path in sorted(paths):
        total.update(path.name.encode() + b"\0" + path.read_bytes())
    return total.hexdigest()


def cpu():
    """x86-64-v3 needs AVX2, which processors have had since about 2013."""
    avx2 = os.name != "nt" or ctypes.windll.kernel32.IsProcessorFeaturePresent(40)
    return "x86-64-v3" if avx2 else "x86-64-v2"


def call(command, cwd):
    result = subprocess.run([str(c) for c in command], cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                            encoding="utf-8", errors="replace", creationflags=NO_WINDOW | LOW_PRIORITY)
    if result.returncode:
        raise CompileError(f"{result.stdout.strip()[-1500:]}\nfailed ({result.returncode}): {Path(str(command[-1])).name}")


def build(kit, clang, lld, generated, out, jobs, march):
    """clang and lld are the start of a command, as lists."""
    kit, generated, out = Path(kit).resolve(), Path(generated).resolve(), Path(out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    dll = out / "gGQSEAF_recomp.dll"
    options = [*OPTIONS, f"-march={march}", "-isystem", kit / "clang", "-isystem", kit / "winlib", "-I", kit / "gx", "-I", kit / "src",
               "-I", generated, "-I", generated / "chunks", "-I", out]
    # Everything that all parts depend on; when it changes, all are made again.
    shared = digest([*(p for p in kit.rglob("*") if p.is_file()), *generated.glob("*.h"), *(generated / "chunks").glob("*.h"),
                     generated / "generated_smc.txt", generated / "main.dol"], OPTIONS, march)
    tables = out / "module_tables.inc"
    subprocess.run([sys.executable, str(kit / "src/gen_module_tables.py"), *(str(generated / n) for n in ("generated.h", "generated_smc.txt", "main.dol")),
                    str(tables)], check=True, creationflags=NO_WINDOW)
    sources = [*(generated / "chunks").glob("*.c"), *(kit / "src").glob("*.c"), kit / "winlib/start.c"]
    sources.sort(key=lambda p: -p.stat().st_size)  # the longest first, so that no core waits at the end
    objects, wanted = out / "objects", []
    objects.mkdir(exist_ok=True)
    for source in sources:
        name = objects / f"{source.stem}-{digest([source], shared)[:16]}.obj"
        wanted.append(name)
    for old in objects.iterdir():
        if old not in wanted:
            old.unlink()
    todo = [(s, o) for s, o in zip(sources, wanted) if not o.exists()]
    count, done = len(sources) + 1, len(sources) - len(todo)
    if done:
        print(f"[{done}/{count}] already compiled", flush=True)

    again = []

    def compile_one(pair, last=False):
        source, target = pair
        if len(again) > 12 and not last:  # not a passing problem
            return None
        part = target.with_suffix(".part")
        try:
            call([*clang, "-c", *options, "-o", part, source], out)
        except CompileError:
            if last:
                raise
            again.append(pair)  # perhaps for lack of memory: once more later, one at a time
            return None
        part.replace(target)
        return source.name
    pool = ThreadPoolExecutor(max(1, jobs))
    try:
        for name in pool.map(compile_one, todo):
            if name:
                done += 1
                print(f"[{done}/{count}] {name}", flush=True)
    finally:
        pool.shutdown(cancel_futures=True)
    for pair in [p for p in todo if not p[1].exists()]:
        name = compile_one(pair, last=True)
        done += 1
        print(f"[{done}/{count}] {name}", flush=True)

    libraries = []
    for name in ("ucrtbase", "ntdll"):
        libraries.append(out / f"{name}.lib")
        call([*lld, "/lib", "/machine:x64", f"/def:{kit / 'winlib' / name}.def", f"/out:{libraries[-1]}"], out)
    listing = out / "objects.rsp"
    listing.write_text("".join(f'"{o.as_posix()}"\n' for o in wanted), encoding="utf-8")
    part = out / "module.part"
    call([*lld, "/nologo", "/dll", "/machine:x64", "/entry:start", "/nodefaultlib", "/opt:ref", "/opt:icf", f"/out:{part}",
          f"/implib:{out / 'module.lib'}", f"@{listing}", *libraries], out)
    part.replace(dll)
    print(f"[{count}/{count}] {dll.name}", flush=True)
    return dll
