# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds the game for PC and Android from your own disc images.

    python build.py check                          is everything installed?
    python build.py pc      --disc1 A.iso --disc2 B.iso
    python build.py play                           start the PC version
    python build.py android --disc1 A.iso          build the Android app, with your game in it
    python build.py app                            build an Android app without any game data. It builds the
                                                   game on the device, from the discs its owner chooses
    python build.py windows                        build the Windows download, also without any game data

Everything goes into a work folder outside this repository (--work, C:\\tw by default). It will hold
code and pictures made from your disc: keep it, and any app built from it, to yourself.
"""
import argparse
import glob
import hashlib
import os
import shutil
import subprocess
import sys
import tarfile
import time
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from recomp import (KIT, VERSION, VERSION_CODE, assets, bundle, default_work, hdpack, hooks, leaks, link, module,  # noqa: E402
                    read_state, settings, toolkit, write_state)
from recomp.disc import Disc, DiscError  # noqa: E402

GAME = "GQSEAF"
UPSTREAM = "https://github.com/ExpansionPak/ModernGekko.git"
COMMIT = "a2e4e2b026a68d4848f20ebf16f0e0ddeb573957"  # its submodules pin everything else
LLVM = "20.1.8"  # the compiler inside the app that builds on the device
LLVM_SHA256 = "6898f963c8e938981e6c4a302e83ec5beb4630147c7311183cf61069af16333d"
UNUSED = ["Externals/Qt", "Externals/mGBA/mgba", "Externals/FFmpeg-bin", "Externals/gtest"]
REPOS = {"moderngekko": "", "dolphin": "vendor/dolphin"}  # patch name: folder in the ModernGekko checkout


class Stop(Exception):
    pass


def say(text):
    print(f"== {text}", flush=True)


def run(command, cwd=None, env=None, quiet=False, hidden=False):
    """hidden is for CompetingWorlds.exe, which has no console: without it a console program opens one of its own, and what
    it prints doesn't reach the launcher's log."""
    options = {"stdout": sys.stdout, "stderr": sys.stderr, "creationflags": subprocess.CREATE_NO_WINDOW} if hidden else {}
    if quiet:
        options["stdout"] = subprocess.PIPE
    result = subprocess.run([str(c) for c in command], cwd=cwd, env=env, text=True, encoding="utf-8", errors="replace", **options)
    if result.returncode:
        raise Stop(f"failed ({result.returncode}): {' '.join(str(c) for c in command[:6])} ...")
    return result.stdout


class Tools:
    """Finds the compilers. Nothing is installed or changed."""

    def __init__(self, args):
        self.args = args
        self._env = None

    @property
    def env(self):
        """The environment of a Visual Studio x64 prompt."""
        if self._env is None:
            finder = Path(os.environ.get("ProgramFiles(x86)", "C:/Program Files (x86)"),
                          "Microsoft Visual Studio/Installer/vswhere.exe")
            root = finder.exists() and run([finder, "-latest", "-products", "*", "-requires",
                                            "Microsoft.VisualStudio.Component.VC.Tools.x86.x64",
                                            "-property", "installationPath"], quiet=True).strip()
            if not root:
                raise Stop("Visual Studio Build Tools with 'Desktop development with C++' not found.")
            text = subprocess.run(f'"{root}\\VC\\Auxiliary\\Build\\vcvars64.bat" >nul && set', shell=True, text=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, errors="replace").stdout
            env = dict(line.split("=", 1) for line in text.splitlines() if "=" in line[1:])
            env = {k.upper(): v for k, v in env.items()}
            extra = Path(root, "Common7/IDE/CommonExtensions/Microsoft/CMake")
            env["PATH"] = f"{extra / 'CMake/bin'};{extra / 'Ninja'};{env['PATH']}"
            self.root = Path(root)
            self._env = env
        return self._env

    def find(self, name):
        path = shutil.which(name, path=self.env["PATH"])
        if not path:
            raise Stop(f"{name} not found.")
        return path

    def cmake(self, *arguments):
        run([self.find("cmake"), *arguments], env=self.env)

    @property
    def sdk(self):
        for place in (self.args.sdk, os.environ.get("ANDROID_HOME"),
                      Path(os.environ.get("LOCALAPPDATA", ""), "Android/Sdk")):
            if place and Path(place, "platforms").exists():
                return Path(place)
        raise Stop("Android SDK not found. Install Android Studio, or pass --sdk.")

    @property
    def ndk(self):
        places = [self.args.ndk, os.environ.get("ANDROID_NDK_HOME")]
        try:
            places += sorted((self.sdk / "ndk").glob("*"), key=lambda p: [int(x) for x in p.name.split(".") if x.isdigit()],
                             reverse=True)
        except Stop:
            pass
        for place in places:
            if place and Path(place, "build/cmake/android.toolchain.cmake").exists():
                return Path(place)
        raise Stop("Android NDK not found. Install it in Android Studio's SDK Manager, or pass --ndk.")

    @property
    def java(self):
        for place in (self.args.java, os.environ.get("JAVA_HOME"), "C:/Program Files/Android/Android Studio/jbr"):
            if place and Path(place, "bin/java.exe").exists():
                return Path(place)
        raise Stop("Java 17 or newer not found. Android Studio includes it, or pass --java.")

    @property
    def clang(self):
        """Clang makes the game code about twice as fast as Microsoft's compiler."""
        self.env
        places = [self.args.clang, shutil.which("clang"), "C:/Program Files/LLVM/bin/clang.exe",
                  self.root / "VC/Tools/Llvm/x64/bin/clang.exe"]
        try:
            places.append(self.ndk / "toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe")
        except Stop:
            pass
        for place in places:
            if place and Path(place).exists():
                return Path(place)
        raise Stop("Clang not found. Install LLVM from releases.llvm.org, or pass --clang.")


class Build:
    def __init__(self, args):
        self.args = args
        self.tools = Tools(args)
        self.work = Path(args.work).resolve()
        if self.work.is_relative_to(HERE):
            raise Stop("The work folder must be outside this repository, so that game data can't be committed.")
        self.source = self.work / "src"
        self.dolphin = self.source / "vendor/dolphin"
        self.android = self.dolphin / "Source/Android"
        self.runtime = KIT / "runtime" if KIT else self.work / "pc"
        self.game = self.work / "game/disc1"
        self.generated = self.work / "rel/out/generated"
        self.state_file = self.work / "state.json"

    # Steps that are done are remembered, with what they were made from.
    def done(self, step, key="1"):
        return read_state(self.state_file).get(step) == key

    def mark(self, step, key="1"):
        write_state(self.state_file, {**read_state(self.state_file), step: key})

    def disc(self, number):
        path = getattr(self.args, f"disc{number}")
        if not path:
            raise Stop(f"--disc{number} is needed for this step.")
        disc = Disc(path)
        if disc.number != number:
            raise Stop(f"{path} is disc {disc.number}, not disc {number}.")
        return disc

    @property
    def changes(self):
        """Stands for the upstream version and everything we change in it."""
        files = sorted(p for folder in ("patches", "overlay") for p in (HERE / folder).rglob("*") if p.is_file())
        parts = [f"{p.relative_to(HERE).as_posix()} {hashlib.sha256(p.read_bytes()).hexdigest()}" for p in files]
        return hashlib.sha256("\n".join([COMMIT, *parts]).encode()).hexdigest()

    def fetch(self):
        """Gets the pinned upstream source and adds our changes. Does it again when those have changed."""
        key = self.changes
        if self.done("fetch", key):
            return
        self.work.mkdir(parents=True, exist_ok=True)
        git = ["git", "-c", "core.longpaths=true", "-c", "core.autocrlf=false"]
        before = read_state(self.state_file)
        if not (self.source / ".git").exists():
            before = {}
            run(["git", "init", "-q", self.source])
            for name, value in {"core.longpaths": "true", "core.autocrlf": "false"}.items():
                run(["git", "-C", self.source, "config", name, value])
        if before.get("fetch"):
            self.set_aside()
            for name in before.get("overlay", []):  # some may be gone from the new version
                (self.dolphin / name).unlink(missing_ok=True)
        if before.get("fetch") and run(["git", "-C", self.source, "rev-parse", "HEAD"], quiet=True).strip() == COMMIT:
            for folder in REPOS.values():
                run([*git, "-C", self.source / folder, "checkout", "-q", "-f", "HEAD"])
        else:
            say("Downloading the upstream source")
            run([*git, "-C", self.source, "fetch", "-q", "--depth", "1", UPSTREAM, COMMIT])
            run([*git, "-C", self.source, "checkout", "-q", "-f", COMMIT])
            run([*git, "-C", self.source, "submodule", "update", "--init", "--depth", "1", "-f"])
            skip = [x for name in UNUSED for x in ("-c", f"submodule.{name}.update=none")]
            run([*git, *skip, "-C", self.dolphin, "submodule", "update", "--init", "--recursive", "--depth", "1", "--jobs", "8", "-f"])
        say("Adding our changes")
        for name, folder in REPOS.items():
            run(["git", "-C", self.source / folder, "config", "core.autocrlf", "false"])
            run([*git, "-C", self.source / folder, "apply", "--whitespace=nowarn", HERE / f"patches/{name}.patch"])
        shutil.copytree(HERE / "overlay", self.dolphin, dirs_exist_ok=True)
        self.mark_fetched(key)

    def mark_fetched(self, key):
        self.mark("overlay", [p.relative_to(HERE / "overlay").as_posix() for p in sorted((HERE / "overlay").rglob("*")) if p.is_file()])
        self.mark("fetch", key)

    def set_aside(self):
        """Keeps a copy of the changed source files before they are replaced: someone may have worked on them."""
        folder = self.work / f"replaced/{time.strftime('%Y%m%d-%H%M%S')}"
        files = {self.dolphin / p.relative_to(HERE / "overlay") for p in (HERE / "overlay").rglob("*")}
        files |= {self.dolphin / name for name in read_state(self.state_file).get("overlay", [])}
        for name in REPOS.values():
            changed = run(["git", "-C", self.source / name, "diff", "HEAD", "--ignore-submodules", "--name-only", "-z"], quiet=True)
            files |= {self.source / name / x for x in changed.split("\0") if x}
        for path in sorted(files):
            if path.is_file():
                to = folder / path.relative_to(self.source)
                to.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(path, to)
        say(f"The source in the work folder is from another version. A copy of the changed files in it is in {folder}")

    def save_changes(self):
        """For developers: writes changes made in the work folder back to patches/ and overlay/."""
        for name, folder in REPOS.items():
            text = run(["git", "-C", self.source / folder, "-c", "core.autocrlf=false", "diff", "HEAD", "--ignore-submodules",
                        "--diff-filter=M"], quiet=True)
            (HERE / f"patches/{name}.patch").write_text(text, encoding="utf-8", newline="\n")
        for path in (HERE / "overlay").rglob("*"):
            if path.is_file():
                shutil.copyfile(self.dolphin / path.relative_to(HERE / "overlay"), path)
        self.mark_fetched(self.changes)
        say("Saved. New files have to be added to overlay/ by hand.")

    def extract(self):
        if self.done("extract"):
            return
        say("Extracting disc 1")
        disc = self.disc(1)
        disc.dol()
        disc.extract(self.game)
        self.mark("extract")

    def assets(self):
        pictures, places = assets.build(self.game, self.android / "app/src/main/assets/symphonia", self.args.disc_art)
        say(f"Made {pictures} pictures and {places} map places from your disc")

    def runtime_pc(self):
        say("Building the PC runtime")
        if not (self.runtime / "build.ninja").exists():
            self.tools.cmake("-S", self.source, "-B", self.runtime, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release",
                             "-DMODERNGEKKO_DEFAULT_WINDOW_TITLE=Competing Worlds")
        self.tools.cmake("--build", self.runtime, "--target", "moderngekko-run", "dolrecomp")

    def recompile(self):
        """Translates the game's code to C and adds our hooks."""
        key = hashlib.sha256(b"".join((HERE / "recomp" / n).read_bytes() for n in ("hooks.py", "link.py", "symphonia_lzx.c"))).hexdigest()
        if self.done("recompile", key):
            return
        def tool():
            if KIT:
                return KIT / "tools/dolrecomp.exe"
            return next((p for p in (self.runtime / "dolrecomp.exe", *self.runtime.rglob("dolrecomp.exe")) if p.exists()), None)
        if not tool():
            say("Building the recompiler")
            if not (self.runtime / "build.ninja").exists():
                self.tools.cmake("-S", self.source, "-B", self.runtime, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release")
            self.tools.cmake("--build", self.runtime, "--target", "dolrecomp")
        if not tool():
            raise Stop("The recompiler was built, but dolrecomp.exe is missing.")
        say("Recompiling the game's code")
        folder = self.work / "rel"
        shutil.rmtree(folder, ignore_errors=True)
        folder.mkdir(parents=True)
        link.build(self.game, folder / "full.dol")
        run([tool(), f"-j{self.args.jobs}", "--cpu", "gekko", "--gamecube", "full.dol", "out"], cwd=folder, hidden=bool(KIT))
        shutil.copyfile(folder / "full.dol", self.generated / "main.dol")
        say(f"Changed {hooks.apply(str(self.generated))} files for our features")
        self.mark("recompile", key)

    def module(self, folder, *options):
        core = self.dolphin / "Source/Core/Core/PowerPC/StaticRecomp"
        if not (folder / "build.ninja").exists():
            self.tools.cmake("-S", self.dolphin / "module-template", "-B", folder, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release",
                             f"-DGAME_ID={GAME}", f"-DGENERATED_DIR={self.generated.as_posix()}",
                             f"-DGXRUNTIME_DIR={(self.dolphin / 'GXRuntime').as_posix()}",
                             f"-DCHASSIS_ABI_DIR={core.as_posix()}", f"-DPython3_EXECUTABLE={Path(sys.executable).as_posix()}", *options)
        self.tools.cmake("--build", folder)

    def pc_kit(self):
        """In the Windows download: only the game's code is left to build."""
        self.work.mkdir(parents=True, exist_ok=True)
        self.extract()
        self.recompile()
        say("Compiling the game's code for PC (the longest step)")
        llvm, tools = KIT / "tools/llvm.exe", KIT / "tools/module"
        module.build(tools, [llvm, "clang"], [llvm, "lld-link"], self.generated, self.work / "pcgame", self.args.jobs, self.args.cpu or module.cpu())
        shutil.copyfile(tools / "version.txt", self.work / "pcgame/version.txt")
        if self.args.disc2:
            self.mark("disc2", str(Path(self.disc(2).path).resolve()))
        say("Done")

    def pc(self):
        if KIT:
            return self.pc_kit()
        # Look for everything first, not after the longest steps.
        if not shutil.which("git"):
            raise Stop("Git not found. Install it from git-scm.com.")
        self.tools.find("cmake"), self.tools.find("ninja"), self.tools.clang
        self.fetch()
        self.extract()
        self.runtime_pc()
        self.recompile()
        say("Compiling the game's code for PC (the longest step)")
        self.module(self.work / "pcgame", f"-DCMAKE_C_COMPILER={self.tools.clang.as_posix()}",
                    "-DCMAKE_C_COMPILER_TARGET=x86_64-pc-windows-msvc", "-DCMAKE_LINKER_TYPE=MSVC",
                    f"-DCMAKE_C_FLAGS=-march={self.args.cpu or module.cpu()} -mllvm -enable-gvn-memdep=false",
                    "-DRECOMPCORE_MODULE_ENABLE_IPO=OFF")
        if self.args.disc2:
            self.mark("disc2", str(Path(self.disc(2).path).resolve()))
        say("Done. Start it with: python build.py play")

    @property
    def ndk_options(self):
        return [f"-DCMAKE_TOOLCHAIN_FILE={(self.tools.ndk / 'build/cmake/android.toolchain.cmake').as_posix()}",
                "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-29"]

    # libc++ is named explicitly for NDK paths with a space, where clang++ runs under its short name.
    CXX = ["-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
           "-DCMAKE_CXX_STANDARD_LIBRARIES=-lc++_static -lc++abi -latomic -lm"]

    def android_app(self):
        """The app with the game's code already in it."""
        self.tools.ndk, self.tools.sdk, self.tools.java
        self.fetch()
        self.extract()
        self.recompile()
        self.clean_app()
        self.assets()
        say("Compiling the game's code for Android (the longest step)")
        self.module(self.work / "armgame", *self.ndk_options,
                    "-DCMAKE_C_FLAGS=-march=armv8.2-a -mtune=cortex-x3 -fno-stack-protector",
                    "-DRECOMPCORE_MODULE_ENABLE_IPO=ON", "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384")
        self.package({f"libg{GAME}_recomp.so": self.work / f"armgame/g{GAME}_recomp.so"}, "")
        say("It contains code from your disc. Keep it to yourself.")

    def device_app(self):
        """The app that builds the game on the device. Needs no disc and contains nothing from one."""
        self.tools.ndk, self.tools.sdk, self.tools.java
        self.fetch()
        compiler = self.compiler()
        say("Building the recompiler for Android")
        folder = self.work / "armtool"
        if not (folder / "build.ninja").exists():
            self.tools.cmake("-S", self.dolphin / "DolRecomp", "-B", folder, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release", *self.ndk_options)
        self.tools.cmake("--build", folder, "--target", "dolrecomp")
        self.clean_app()
        self.licences(self.android / "app/src/main/assets/licences",
                      {"Android-NDK.txt": self.tools.ndk / "NOTICE", "Android-NDK-toolchain.txt": self.tools.ndk / "NOTICE.toolchain"})
        count = toolkit.build(self.dolphin, self.llvm_source, self.tools.ndk, self.android / "app/src/main/assets")
        say(f"Packed {count} files for building on the device")
        self.package({"libdolrecomp.so": next(p for p in folder.rglob("dolrecomp") if p.is_file()), "libllvm.so": compiler}, "-OnDevice")

    def windows_app(self):
        """The Windows download. Needs no disc and contains nothing from one."""
        self.tools.env
        self.fetch()
        compiler = self.windows_compiler()
        self.runtime_pc()
        folder = self.work / "wintool"
        self.tools.cmake("-S", self.dolphin / "DolRecomp", "-B", folder, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release",
                         "-DCMAKE_POLICY_DEFAULT_CMP0091=NEW", "-DCMAKE_MSVC_RUNTIME_LIBRARY=MultiThreaded")
        self.tools.cmake("--build", folder, "--target", "dolrecomp")
        say("Packing the Windows version")
        bundle.icon(folder / "start.ico")
        (folder / "start.rc").write_text('1 ICON "start.ico"\n', newline="\n")
        python = Path(sys.base_prefix)
        run([self.tools.find("rc"), "/nologo", "start.rc"], cwd=folder, env=self.tools.env)
        run([self.tools.find("cl"), "/nologo", "/O2", "/MT", "/utf-8", f"/I{python / 'include'}", HERE / "windows/start.c", "start.res",
             "/Fe:CompetingWorlds.exe", "/link", "/SUBSYSTEM:WINDOWS", f"/LIBPATH:{python / 'libs'}", "user32.lib", "/MANIFEST:EMBED",
             f"/MANIFESTINPUT:{HERE / 'windows/start.manifest'}"], cwd=folder, env=self.tools.env)
        name = f"CompetingWorlds-{VERSION}-windows"
        out = self.work / name
        bundle.build(self, folder / "CompetingWorlds.exe", compiler, next(folder.rglob("dolrecomp.exe")), out)
        self.licences(out / "licences", {"Python.txt": python / "LICENSE.txt"})
        made, done = self.work / f"{name}.unchecked", self.work / f"{name}.zip"
        done.unlink(missing_ok=True)
        bundle.pack(out, made)
        self.check_public(made)
        made.replace(done)
        say(f"Done: {self.work / name}.zip")

    def licences(self, out, more):
        """Puts the licences of everything inside the app into it."""
        out.mkdir(parents=True, exist_ok=True)
        files = {"LICENSE.txt": HERE / "LICENSE", "CREDITS.md": HERE / "CREDITS.md", "Dolphin.txt": self.dolphin / "COPYING",
                 "Dolphin-libraries.md": self.dolphin / "Externals/licenses.md", "LLVM.txt": self.llvm_source / "llvm/LICENSE.TXT", **more}
        files |= {f"Dolphin-{p.name}": p for p in (self.dolphin / "LICENSES").glob("*.txt")}
        for name, path in files.items():
            shutil.copyfile(path, out / name)

    def signing(self):
        """Gradle's settings for a release, from the file given with --key. Not on the command line, where others could see them."""
        lines = [x.split("=", 1) for x in Path(self.args.key).read_text(encoding="utf-8").splitlines() if "=" in x and not x.startswith("#")]
        key = {name.strip(): value.strip() for name, value in lines}
        missing = [x for x in ("keystore", "storepass", "keyalias", "keypass") if not key.get(x)]
        if missing or not Path(key["keystore"]).exists():
            raise Stop(f"{self.args.key} needs keystore (an existing file), storepass, keyalias and keypass.")
        return {f"ORG_GRADLE_PROJECT_{name}": value for name, value in key.items()}

    @property
    def llvm_source(self):
        return self.work / f"llvm/llvm-project-{LLVM}.src"

    def llvm_options(self, target):
        """Gets LLVM's source, and returns CMake's options for a small compiler for one kind of processor."""
        source = self.llvm_source
        if not (source / "llvm/CMakeLists.txt").exists():
            source.parent.mkdir(parents=True, exist_ok=True)
            archive = source.parent / "src.tar.xz"
            if not archive.exists():
                say(f"Downloading LLVM {LLVM} (147 MB)")
                part = archive.with_suffix(".part")
                urllib.request.urlretrieve(f"https://github.com/llvm/llvm-project/releases/download/llvmorg-{LLVM}/llvm-project-{LLVM}.src.tar.xz", part)
                part.replace(archive)
            with open(archive, "rb") as f:
                if hashlib.file_digest(f, "sha256").hexdigest() != LLVM_SHA256:
                    raise Stop(f"{archive} is damaged. Delete it and try again.")
            say("Unpacking LLVM")
            wanted = ("llvm", "clang", "lld", "cmake", "third-party", "libunwind")
            with tarfile.open(archive) as tar:
                tar.extractall(source.parent, filter="data", members=(
                    m for m in tar if len(p := m.name.split("/")) < 2 or (p[1] in wanted and "test" not in p and "unittests" not in p)))
        # LLVM gives the finished program 35 other names. On Windows those are full copies of 1.5 GB each.
        rules = source / "llvm/cmake/modules/AddLLVM.cmake"
        text = rules.read_text(encoding="utf-8")
        rules.write_text(text.replace("set(LLVM_LINK_OR_COPY copy)", "set(LLVM_LINK_OR_COPY create_hardlink)"), encoding="utf-8", newline="\n")
        off = ["LLVM_INCLUDE_TESTS", "LLVM_INCLUDE_BENCHMARKS", "LLVM_INCLUDE_EXAMPLES", "LLVM_INCLUDE_DOCS", "CLANG_INCLUDE_TESTS",
               "LLVM_ENABLE_ZLIB", "LLVM_ENABLE_ZSTD", "LLVM_ENABLE_LIBXML2", "LLVM_ENABLE_LIBEDIT", "LLVM_ENABLE_BINDINGS",
               "LLVM_ENABLE_PLUGINS", "CLANG_ENABLE_STATIC_ANALYZER", "CLANG_ENABLE_ARCMT", "CLANG_PLUGIN_SUPPORT"]
        return ["-S", source / "llvm", "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release", "-DLLVM_ENABLE_PROJECTS=clang;lld",
                f"-DLLVM_TARGETS_TO_BUILD={target}", *[f"-D{x}=OFF" for x in off]]

    def windows_compiler(self):
        """Clang and lld in one program that needs nothing else installed."""
        folder = self.work / "llvm/win"
        program = folder / "bin/llvm.exe"
        if not program.exists():
            options = self.llvm_options("X86")
            say("Building the compiler for Windows (long, but only once)")
            if not (folder / "build.ninja").exists():
                self.tools.cmake(*options, "-B", folder, "-DCMAKE_MSVC_RUNTIME_LIBRARY=MultiThreaded",
                                 "-DLLVM_ENABLE_DIA_SDK=OFF", "-DLLVM_BUILD_LLVM_C_DYLIB=OFF", "-DLLVM_TOOL_LLVM_DRIVER_BUILD=ON")
            self.tools.cmake("--build", folder, "--target", "llvm-driver")
        if not program.exists():
            raise Stop("The compiler was built, but the program is missing.")
        return program

    def compiler(self):
        """Clang and lld in one program that runs on Android."""
        program = self.work / "llvm/arm/bin/llvm"
        if program.exists():
            return program
        common = self.llvm_options("AArch64")
        say("Building the compiler for Android (long, but only once)")
        host, arm = self.work / "llvm/host", self.work / "llvm/arm"
        if not (host / "build.ninja").exists():
            self.tools.cmake(*common, "-B", host)
        self.tools.cmake("--build", host, "--target", "llvm-min-tblgen", "llvm-tblgen", "clang-tblgen")
        if not (arm / "build.ninja").exists():
            self.tools.cmake(*common, "-B", arm, *self.ndk_options, *self.CXX, f"-DLLVM_NATIVE_TOOL_DIR={(host / 'bin').as_posix()}",
                             "-DLLVM_HOST_TRIPLE=aarch64-unknown-linux-android29", "-DLLVM_DEFAULT_TARGET_TRIPLE=aarch64-unknown-linux-android29",
                             "-DLLVM_TOOL_LLVM_DRIVER_BUILD=ON")
        self.tools.cmake("--build", arm, "--target", "llvm-driver")
        if not program.exists():
            raise Stop("The compiler was built, but the program is missing.")
        return program

    def clean_app(self):
        """Removes what an earlier build put into the app, so that game data can't get into the wrong one."""
        app = self.android / "app/src/main"
        for folder in (app / "jniLibs", app / "assets/symphonia", app / "assets/licences"):
            if folder.exists():
                shutil.rmtree(folder)  # stops the build if something can't be deleted
        for name in ("toolkit.zip", "toolkit.txt"):
            (app / "assets" / name).unlink(missing_ok=True)

    def check_public(self, archive):
        """The last look at a download before it gets its name."""
        say("Looking for game data in it")
        user = self.work / "user"
        private = [self.game, self.android / "app/src/main/assets/symphonia", self.work / "pcgame", user / "GC", user / "StateSaves"]
        found = leaks.find(archive, [p for p in private if p.exists()])
        if found:
            raise Stop(f"{archive} contains {len(found)} files that must not be in a download: {', '.join(found[:5])}")

    def package(self, programs, suffix):
        say("Building the Android runtime")
        native = self.work / "arm"
        if not (native / "build.ninja").exists():
            self.tools.cmake("-S", self.dolphin, "-B", native, "-G", "Ninja", "-DCMAKE_BUILD_TYPE=Release", *self.ndk_options, *self.CXX,
                             *[f"-D{x}=OFF" for x in ("ENABLE_TESTS", "ENABLE_ANALYTICS", "ENABLE_AUTOUPDATE",
                                                      "USE_RETRO_ACHIEVEMENTS", "USE_MGBA", "ENCODE_FRAMEDUMPS")])
        self.tools.cmake("--build", native, "--target", "main")
        libs = self.android / "app/src/main/jniLibs/arm64-v8a"
        libs.mkdir(parents=True, exist_ok=True)
        strip = self.tools.ndk / "toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe"
        programs |= {f.name: f for f in [*native.rglob("libmain.so"), *(native / "Externals/libadrenotools").rglob("*.so")]}
        for name, path in programs.items():
            run([strip, "--strip-unneeded", "-o", libs / name, path])
        say("Packaging the app")
        version = [f"-PrecompVersion={VERSION}", f"-PrecompVersionCode={VERSION_CODE}"]
        if self.args.key and suffix:
            self.gradle(":app:assembleRelease", *version, extra=self.signing())
            out, made = self.work / f"CompetingWorlds-{VERSION}.apk", "release/app-release.apk"
            shutil.copyfile(HERE / "recompa.json", self.work / "recompa.json")  # goes into the release next to the app
        else:
            self.gradle(":app:assembleDebug", *version)
            out, made = self.work / f"CompetingWorlds{suffix}.apk", "debug/app-debug.apk"
        made = self.android / "app/build/outputs/apk" / made
        if suffix:
            out.unlink(missing_ok=True)  # don't leave an older one behind if this one isn't fit
            self.check_public(made)
        shutil.copyfile(made, out)
        say(f"Done: {out}")

    def gradle(self, *tasks, extra=None):
        env = dict(os.environ, JAVA_HOME=str(self.tools.java), ANDROID_HOME=str(self.tools.sdk),
                   RECOMP_WORK=str(self.work), **(extra or {}))
        run([self.android / "gradlew.bat", "-p", self.android, "--console=plain", *tasks], env=env, cwd=self.android)

    def test(self):
        """Runs the launcher's tests. Pictures of its screens go to the temporary folder."""
        self.fetch()
        if self.done("extract") and (self.work / "pcgame/module_tables.inc").exists():
            # After a PC build, also check that the app's own build steps give the same results.
            compare = self.work / "compare"
            assets.build(self.game, compare, menus=True)
            (compare / "hooks.txt").write_text(toolkit.hook_lines(), encoding="utf-8", newline="\n")
        self.gradle(":app:testDebugUnitTest", f"-PrecompVersion={VERSION}")

    def play(self):
        user = self.work / "user"
        settings.prepare(user, HERE / "config")
        state = read_state(self.state_file)
        program, module = self.runtime / "moderngekko-run.exe", self.work / f"pcgame/g{GAME}_recomp.dll"
        if not program.exists() or not module.exists():
            raise Stop("Build the PC version first: python build.py pc --disc1 ... --disc2 ...")
        command = [program, "--game", self.game, "--module", module, "--user-dir", user]
        disc2 = self.args.disc2 or state.get("disc2")
        if disc2 and Path(disc2).exists():
            command += ["--disc", Path(disc2).resolve()]
        else:
            say("No disc 2: the game will stop where it asks for it.")
        run([*command, *self.args.extra], cwd=self.runtime, hidden=bool(KIT))

    def check(self):
        def look(what, get):
            try:
                print(f"  ok       {what}: {get()}")
                return True
            except Stop as problem:
                print(f"  MISSING  {what}: {problem}")
                return False
        print("For both:")
        good = look("Git", lambda: shutil.which("git") or self.tools.find("git"))
        good &= look("Visual Studio C++", lambda: self.tools.env and self.tools.root)
        good &= look("CMake", lambda: self.tools.find("cmake"))
        good &= look("Ninja", lambda: self.tools.find("ninja"))
        print("For PC:")
        look("Clang", lambda: self.tools.clang)
        print("For Android:")
        for name in ("sdk", "ndk", "java"):
            look(name.upper(), lambda: getattr(self.tools, name))
        for number in (1, 2):
            if getattr(self.args, f"disc{number}"):
                self.disc(number).dol()
                print(f"  ok       disc {number}")
        free = shutil.disk_usage(self.work.anchor).free // 2**30
        print(f"  {'ok      ' if free >= 10 else 'LOW     '} {free} GB free on {self.work.anchor} (about 10 GB needed for both)")
        if not good:
            raise Stop("Something is missing, see above.")


def most_jobs():
    """Three quarters of the processor's threads, unless there is too little memory: compiling one file can take 430 MB."""
    return max(1, min((os.cpu_count() or 4) * 3 // 4, int((hdpack.memory() - 4) / 0.5)))


def main():
    steps = {"check": Build.check, "fetch": Build.fetch, "extract": Build.extract, "pc": Build.pc, "play": Build.play,
             "android": Build.android_app, "app": Build.device_app, "windows": Build.windows_app, "test": Build.test, "save-changes": Build.save_changes}
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("step", choices=steps)
    p.add_argument("--disc1", help="your disc 1 ISO (USA)")
    p.add_argument("--disc2", help="your disc 2 ISO (USA)")
    p.add_argument("--work", default=default_work(), help="work folder. Keep it short: Windows limits path lengths")
    p.add_argument("--disc-art", action="store_true", help="Android: use the menu art from your disc in the launcher")
    p.add_argument("--key", help="app: make a release, signed with the key that this properties file describes")
    p.add_argument("--cpu", help="PC: oldest processor to support, x86-64-v2 or x86-64-v3. By default what fits this PC")
    p.add_argument("--jobs", type=int, default=most_jobs())
    for name in ("clang", "sdk", "ndk", "java"):
        p.add_argument(f"--{name}", help=f"where to find the {name}, if it isn't found by itself")
    args, args.extra = p.parse_known_args()
    if args.extra and args.step != "play":
        p.error(f"unknown option {args.extra[0]}")
    try:
        steps[args.step](Build(args))
    except (Stop, DiscError, module.CompileError, OSError) as problem:
        sys.exit(f"\n{problem}")


if __name__ == "__main__":
    main()
