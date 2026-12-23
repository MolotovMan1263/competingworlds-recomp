# SPDX-License-Identifier: GPL-3.0-or-later
"""Makes the Windows download: a folder with CompetingWorlds.exe and everything it needs to build the game's code on the
player's PC. Contains no game data. The Python in it is a copy of the one that runs this script.
"""
import compileall
import py_compile
import shutil
import struct
import sys
import tempfile
import zipfile
from pathlib import Path

from . import hooks, module, textures

HERE = Path(__file__).resolve().parents[1]
UNUSED = {"test", "idlelib", "ensurepip", "turtledemo", "site-packages", "__pycache__", "lib2to3", "pydoc_data", "venv", "unittest"}
EXTENSIONS = ["_bz2", "_ctypes", "_hashlib", "_lzma", "_socket", "_ssl", "_tkinter", "select", "unicodedata", "_zstd"]
LIBRARIES = ["libcrypto-3", "libffi-8", "libssl-3", "libtommath", "tcl90", "tcl9tk90", "zlib1"]


def icon(path, size=64):
    """The same two worlds as in the launcher."""
    rgba = bytearray(size * size * 4)
    for cx, cy, r, ink in ((25, 38, 22, (127, 208, 192)), (47, 19, 14, (240, 185, 138))):
        for y in range(size):
            for x in range(size):
                cover = min(1.0, max(0.0, r + 0.5 - ((x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2) ** 0.5))
                at = (y * size + x) * 4
                if cover:
                    rgba[at:at + 4] = bytes(round(old + (new - old) * cover) for old, new in zip(rgba[at:at + 3], ink)) + bytes([max(rgba[at + 3], round(255 * cover))])
    with tempfile.TemporaryDirectory() as folder:
        textures.png(f"{folder}/icon.png", size, size, bytes(rgba))
        data = Path(folder, "icon.png").read_bytes()
    path.write_bytes(struct.pack("<HHHBBBBHHII", 0, 1, 1, size, size, 0, 0, 1, 32, len(data), 22) + data)


def python(out):
    base = Path(sys.base_prefix)
    major = f"python{sys.version_info.major}{sys.version_info.minor}.dll"
    shutil.copyfile(base / major, out / major)
    home = out / "app/python"
    shutil.copytree(base / "Lib", home / "Lib", ignore=lambda folder, names: [n for n in names if n in UNUSED])
    (home / "DLLs").mkdir()
    for path in (base / "DLLs").iterdir():
        if path.stem in EXTENSIONS + LIBRARIES:
            shutil.copyfile(path, home / "DLLs" / path.name)
    for path in (base / "tcl").iterdir():  # the scripts of Tcl/Tk, not what is for building with it
        if path.suffix == ".zip":
            (home / "tcl").mkdir(exist_ok=True)
            shutil.copyfile(path, home / "tcl" / path.name)
        elif path.is_dir() and path.name.startswith(("tcl", "tk")):
            shutil.copytree(path, home / "tcl" / path.name, ignore=shutil.ignore_patterns("demos", "msgs"))
    # Compiled ahead, so that it starts quickly and writes nothing here. The names in it don't show this PC's folders.
    compileall.compile_dir(home / "Lib", quiet=2, stripdir=str(home), prependdir="python", workers=0,
                           invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH)


def version(tools):
    """Changes when the game's code has to be built again, and only then."""
    files = [p for p in (tools / "module").rglob("*") if p.is_file() and p.name != "version.txt"]
    return module.digest(files, repr(hooks.SITES), (HERE / "recomp/link.py").read_text(), (HERE / "recomp/symphonia_lzx.c").read_text())[:16]


def build(build, starter, compiler, recompiler, out):
    """build is build.py's Build, for its folders. starter is the finished CompetingWorlds.exe."""
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    shutil.copyfile(starter, out / "CompetingWorlds.exe")
    (out / "tools").mkdir()
    shutil.copyfile(compiler, out / "tools/llvm.exe")
    shutil.copyfile(recompiler, out / "tools/dolrecomp.exe")
    module.pack(build.dolphin, build.llvm_source, out / "tools/module")
    (out / "tools/module/version.txt").write_text(version(out / "tools"), newline="\n")
    python(out)
    for name in ("build.py", "launcher.py"):
        shutil.copyfile(HERE / name, out / "app" / name)
    for name in ("recomp", "config"):
        shutil.copytree(HERE / name, out / "app" / name, ignore=shutil.ignore_patterns("__pycache__"))
    (out / "runtime").mkdir()
    shutil.copyfile(build.runtime / "moderngekko-run.exe", out / "runtime/moderngekko-run.exe")
    shutil.copytree(build.runtime / "Sys", out / "runtime/Sys")
    redist = max((build.tools.root / "VC/Redist/MSVC").glob("*/x64/Microsoft.VC*.CRT"))
    for name in ("msvcp140", "msvcp140_atomic_wait", "vcruntime140", "vcruntime140_1"):
        shutil.copyfile(redist / f"{name}.dll", out / f"runtime/{name}.dll")
    shutil.copyfile(redist / "vcruntime140.dll", out / "vcruntime140.dll")
    shutil.copyfile(redist / "vcruntime140_1.dll", out / "vcruntime140_1.dll")
    shutil.copyfile(HERE / "windows/README.txt", out / "README.txt")


def pack(folder, file):
    part = file.with_suffix(".part")
    with zipfile.ZipFile(part, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for path in sorted(folder.rglob("*")):
            if path.is_file():
                z.write(path, f"{file.stem}/{path.relative_to(folder).as_posix()}")
    part.replace(file)
