# SPDX-License-Identifier: GPL-3.0-or-later
"""A window for everything on PC: choose your discs, build the game, change settings, play.

    python launcher.py            (or double-click "Competing Worlds.cmd")
"""
import argparse
import os
import re
import subprocess
import sys
import threading
import tkinter as tk
import webbrowser
from dataclasses import dataclass
from pathlib import Path
from tkinter import filedialog
from typing import Callable

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from recomp import KIT, VERSION, default_work, glyphs, hdpack, look, read_state, saves, settings, write_state  # noqa: E402
from recomp.disc import Disc, DiscError  # noqa: E402
from recomp.gamepad import Gamepad  # noqa: E402

NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
PYTHON = str(Path(sys.executable).with_name("python.exe")) if sys.executable.lower().endswith("pythonw.exe") else sys.executable
# What build.py says when a step starts, what to show for it, and its part of the whole
STEPS = [("Downloading", "Downloading the source code", 0.0, 0.12), ("Adding our", "Adding our changes", 0.12, 0.13),
         ("Extracting", "Reading disc 1", 0.13, 0.18), ("Building the PC", "Building the runtime", 0.18, 0.55),
         ("Recompiling", "Translating the game's code", 0.55, 0.58), ("Compiling", "Compiling the game's code", 0.58, 0.97)]
if KIT:  # only the game's code is left to build
    STEPS = [("Extracting", "Reading disc 1", 0.0, 0.06), ("Recompiling", "Translating the game's code", 0.06, 0.09),
             ("Compiling", "Compiling the game's code", 0.09, 0.97)]
KEYS = {"Up": "UP", "Down": "DOWN", "Left": "LEFT", "Right": "RIGHT", "Return": "RETURN", "BackSpace": "BACK", "Tab": "TAB",
        "Shift_L": "LSHIFT", "Shift_R": "RSHIFT", "Control_L": "LCONTROL", "Control_R": "RCONTROL", "comma": "COMMA",
        "period": "PERIOD", "slash": "SLASH", "semicolon": "SEMICOLON", "minus": "MINUS", "equal": "EQUALS",
        "bracketleft": "LBRACKET", "bracketright": "RBRACKET", "apostrophe": "APOSTROPHE", "backslash": "BACKSLASH",
        "Insert": "INSERT", "Delete": "DELETE", "Home": "HOME", "End": "END", "Prior": "PRIOR", "Next": "NEXT"}
PAD_COMMANDS = {"Button A": "act", "Button B": "back", "Pad N": "up", "Pad S": "down", "Pad W": "left", "Pad E": "right",
                "Left Y+": "up", "Left Y-": "down", "Left X-": "left", "Left X+": "right"}
KEY_COMMANDS = {"Return": "act", "space": "act", "Escape": "back", "BackSpace": "back"}
PREFETCH_GB = 15  # a PC with 16 GB reports a bit less
WAIT = 5000  # milliseconds to press something for a new button


@dataclass
class Row:
    label: str
    value: str = ""
    act: Callable | None = None
    hint: str = ""
    ink: str = "teal"
    pad: str = ""  # a gamepad button to show in the middle


class Work:
    """The build or the game, running next to the launcher. on_line and on_end are called from another thread."""

    def __init__(self, command, log, on_line, on_end):
        self.stopped = False
        self.tail = []
        self.process = subprocess.Popen(command, cwd=HERE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                        encoding="utf-8", errors="replace", creationflags=NO_WINDOW,
                                        env={**os.environ, "PYTHONIOENCODING": "utf-8", "PYTHONUNBUFFERED": "1"})
        threading.Thread(target=self._read, args=(log, on_line, on_end), daemon=True).start()

    def _read(self, log, on_line, on_end):
        log.parent.mkdir(parents=True, exist_ok=True)
        with open(log, "w", encoding="utf-8") as file:
            for line in self.process.stdout:
                file.write(line)
                file.flush()
                if line.strip():
                    self.tail = [*self.tail[-30:], line.strip()]
                    on_line(line.strip())
        on_end(self, self.process.wait())

    def stop(self):
        self.stopped = True
        if os.name == "nt":  # also ends the compilers it started
            subprocess.run(["taskkill", "/PID", str(self.process.pid), "/T", "/F"], capture_output=True, creationflags=NO_WINDOW)
        else:
            self.process.terminate()


class Launcher:
    def __init__(self, root, args):
        self.root, self.args = root, args
        self.work = Path(args.work).resolve()
        self.art = self.work / "launcher-art"
        self.settings = settings.Settings(self.work / "user", HERE / "config")
        self.state_file = self.work / "state.json"
        self.discs = {n: self.state().get(f"disc{n}") for n in (1, 2)}
        self.problems = {}
        self.page, self.at, self.message = "home", 0, ""
        self.build = self.game = None
        self.step, self.share, self.span, self.shown = "", 0.0, (0.0, 0.0), None
        self.slot, self.gone = 1, False  # the save slot that is open; whether a missing disc 2 was pointed out
        self.timer = None
        self.waiting = None  # the controls row that waits for a new button
        self.pad, self.held, self.pad_shown = Gamepad(), set(), None
        self.pad.start(self.runtime)
        self.pack, self.looking = None, False  # number of textures in the chosen pack, once counted
        self.later = []  # results from other threads, handled in tick()
        self.closed = False
        root.title("Competing Worlds")
        root.resizable(False, False)
        self.canvas = tk.Canvas(root, width=look.WIDTH, height=look.HEIGHT, highlightthickness=0, bg="#0b1030")
        self.canvas.pack()
        self.look = look.Look(self.canvas, self.art, self.settings.graphics_switch("HiresTextures"))
        root.iconphoto(True, self.look.icon)
        self.spots = []
        root.bind("<Key>", self.key)
        self.canvas.bind("<Motion>", self.hover)
        self.canvas.bind("<Button-1>", self.click)
        self.canvas.bind("<Button-3>", lambda event: self.back())
        root.protocol("WM_DELETE_WINDOW", self.close)
        if self.built and not self.look.disc:
            threading.Thread(target=self.make_art, daemon=True).start()
        self.draw()
        self.tick()

    # What is there

    def state(self):
        return read_state(self.state_file)

    @property
    def runtime(self):
        return (KIT / "runtime" if KIT else self.work / "pc") / "moderngekko-run.exe"

    @property
    def built(self):
        if not (self.work / "pcgame/gGQSEAF_recomp.dll").exists():
            return False
        if KIT:  # a new version can need the game's code to be built again
            made = self.work / "pcgame/version.txt"
            return made.exists() and made.read_text() == (KIT / "tools/module/version.txt").read_text()
        return (self.work / "pc/moderngekko-run.exe").exists()

    def disc_value(self, number):
        path = self.discs[number]
        if number in self.problems:
            return self.problems[number], "red"
        if path:
            return (Path(path).name, "teal") if Path(path).exists() else ("The file is gone", "red")
        return ("Already read", "teal") if number == 1 and self.built else ("Not chosen", "red")

    # Pages: each returns its title and rows

    def rows(self):
        return getattr(self, f"page_{self.page}")()

    def page_home(self):
        if self.game:
            first = Row("Playing", hint="The game is running.")
        elif self.built:
            first = Row("Play", act=self.play, hint="Start the game.")
        else:
            first = Row("Set up", act=lambda: self.go("discs"), hint="Choose your discs and build the game.")
        return "", [first,
                    Row("Discs", act=lambda: self.go("discs"), hint="Your disc files, and building the game."),
                    Row("Display", act=lambda: self.go("display"), hint="Resolution, widescreen and frame rate."),
                    Row("Controls", act=lambda: self.go("controls"), hint="Gamepad and keyboard buttons."),
                    Row("Bonuses", act=lambda: self.go("bonuses"), hint="Grade Shop bonuses from the start."),
                    Row("Cheats", act=lambda: self.go("cheats"), hint="All off unless you turn them on."),
                    Row("Saves", act=lambda: self.go("saves"), hint="Import, export, and older versions."),
                    Row("Quit", act=self.close)]

    def page_discs(self):
        rows = []
        for n in (1, 2):
            text, ink = self.disc_value(n)
            rows.append(Row(f"Disc {n}", text, lambda n=n: self.choose(n), "Choose the ISO of your USA disc. It is only read, never changed.", ink))
        if self.build:
            rows.append(Row("Stop", f"{self.share:.0%}", self.build.stop, "Finished parts are kept, so you can go on later."))
        elif self.built:
            rows.append(Row("Build again", "Ready to play", self.start_build, "Only needed after an update. Finished parts are kept."))
        else:
            rows.append(Row("Build the game", act=self.start_build, hint="Done once. " + ("It takes 10 minutes or more, and 2 GB on this drive." if KIT else
                                                        "It takes a long time and about 10 GB on this drive.")))
        return "Discs", rows

    def page_display(self):
        s = self.settings

        def resolution():
            options = [r for r, _ in settings.RESOLUTIONS]
            place = options.index(s.resolution) if s.resolution in options else -1
            s.set_video("resolution", options[(place + 1) % len(options)])

        def switch(label, name, default, hint):
            on = s.switch(name, default)
            return Row(label, "On" if on else "Off", lambda: s.set_switch(name, not on), hint)
        return "Display", [
            Row("Resolution", dict(settings.RESOLUTIONS).get(s.resolution, s.resolution), resolution,
                "How finely the game is drawn. Lower it if the game runs slowly."),
            Row("Full screen", "On" if s.fullscreen else "Off", lambda: s.set_video("fullscreen", "false" if s.fullscreen else "true"),
                "Starts the game in full screen. F11 or Alt+Enter changes it while you play."),
            switch("Widescreen", "SymphoniaWidescreen", True, "Shows more of the world on a 16:9 screen."),
            switch("60 fps overworld", "SymphoniaWorld60fps", False, "The original draws the overworld at 30."),
            switch("Background blur", "SymphoniaBlur", True, "The original blurs distant scenery in towns and dungeons."),
            switch("Skip the intro", "SymphoniaSkipIntro", True, "Goes straight to the title screen."),
            Row("In-game buttons", "Same as Symbols" if self.game_buttons else "Original", self.switch_buttons,
                "The buttons in the game's own prompts. Symbols is on the Controls page."),
            Row("HD textures", "On" if s.graphics_switch("HiresTextures") else "Off", self.open_textures,
                "Use a texture pack that you downloaded.")]

    def page_textures(self):
        s, folder = self.settings, hdpack.target(self.work / "user")
        own = None if folder else hdpack.by_hand(self.work / "user")
        on, first = s.graphics_switch("HiresTextures"), s.graphics_switch("CacheHiresTextures")
        there = bool(own) or bool(folder and folder.is_dir())
        hint = "Choose the unpacked folder of a pack made for Dolphin. It stays where it is."
        if self.looking:
            value, ink = "Looking...", "gold"
        elif there:
            value, ink = f"{self.pack:,} textures" if self.pack else "Chosen", "teal"
            hint = f"In use from {folder or own}"
        else:
            value, ink = ("The folder is gone", "red") if folder else ("Not chosen", "red")
        enough = hdpack.memory() >= PREFETCH_GB
        return "HD textures", [
            Row("Texture pack", value, None if self.looking else self.choose_pack, hint, ink),
            Row("HD textures", "On" if on else "Off", (lambda: self.set_textures(not on)) if there or on else None,
                "Off shows the original textures again. The pack is kept."),
            Row("Load all first", "On" if first else "Off" if enough else "Needs 16 GB of memory",
                (lambda: s.set_graphics_switch("CacheHiresTextures", not first)) if enough or first else None,
                "Stops flickering in skits. The game starts later and uses much more memory."),
            Row("Find a pack", act=lambda: webbrowser.open(hdpack.PACKS), hint="Opens a web page with a pack for this game. It isn't ours.")]

    def page_controls(self):
        rows = []
        for i, (label, inputs) in enumerate(settings.CONTROLS):
            pad, key = self.settings.control(inputs)
            if self.waiting == i:
                rows.append(Row(label, "Press...", lambda: None, "Press the new gamepad button or key. Esc keeps the old one.", "gold"))
            else:
                rows.append(Row(label, key.replace("RETURN", "Enter").capitalize(), lambda i=i: self.wait_for(i), "Select, then press a gamepad button or a key. "
                                "Each control can have one of each.", pad=pad))
        chosen = self.state().get("symbols")
        rows.append(Row("Symbols", glyphs.KINDS.get(chosen, "Automatic"), self.next_symbols,
                        "Whose button symbols to show, here and in the game. Display can turn them off in the game."))
        rows.append(Row("Reset all", act=self.settings.reset_controls, hint="Goes back to the original buttons."))
        return "Controls", rows

    @property
    def symbols(self):
        chosen = self.state().get("symbols")
        return chosen if chosen in glyphs.KINDS else self.pad.kind

    @property
    def game_buttons(self):
        """Whether the game's prompts show the symbols too. Choosing a set is enough to turn it on."""
        state = self.state()
        return state.get("game_buttons", state.get("symbols") in glyphs.KINDS)

    def switch_buttons(self):
        write_state(self.state_file, {**self.state(), "game_buttons": not self.game_buttons})

    def next_symbols(self):
        kinds = [None, *glyphs.KINDS]
        chosen = self.state().get("symbols")
        place = kinds.index(chosen) if chosen in kinds else 0
        write_state(self.state_file, {**self.state(), "symbols": kinds[(place + 1) % len(kinds)]})

    def page_saves(self):
        found = saves.slots(self.work / "user")
        rows = []
        for n in range(1, min(max(6, *found) if found else 6, 10) + 1):
            rows.append(Row(f"Slot {n}", str(found[n]) if n in found else "Empty", lambda n=n: self.open_slot(n),
                            "Import, export, or go back to an older version." if n in found else "Import a save into this slot.",
                            "teal" if n in found else "grey"))
        return "Saves", [*rows, Row("Open the folder", act=self.open_saves, hint="Your saves are .gci files, the format Dolphin uses.")]

    def page_slot(self):
        user = self.work / "user"
        now = saves.slots(user).get(self.slot)
        rows = [Row("Import", act=self.import_save, hint="Choose a .gci file." + (" The save that is here now is kept below." if now else "")),
                Row("Export", act=self.export_save if now else None, hint="Saves a copy as a .gci file, for Dolphin on any device.")]
        for old in saves.backups(user, self.slot)[:8]:
            rows.append(Row(f"{old.replaced:%b} {old.replaced.day}, {old.replaced:%H:%M}", str(old), lambda old=old: self.restore(old),
                            "Go back to this version, replaced at that time. The current save is kept too."))
        return f"Slot {self.slot}: {now or 'Empty'}", rows

    def page_bonuses(self):
        s = self.settings
        now = s.number("SymphoniaBonuses", -1)
        off = now < 0

        def put(value):
            return lambda: s.set_number("SymphoniaBonuses", value)

        def bit(label, value, hint):
            return Row(label, "-" if off else "On" if now & value else "Off", None if off else put(now ^ value), hint)
        place = next((i for i, (v, _) in enumerate(settings.EXP) if v == max(now, 0) & settings.EXP_MASK), 0)
        following = settings.EXP[(place + 1) % len(settings.EXP)][0]
        return "Bonuses", [
            Row("Bonuses", "From the save" if off else "Set here", put(0 if off else -1),
                "Set here: used in every game you load, and kept when you save. Use a spare slot to try them."),
            Row("EXP", "-" if off else settings.EXP[place][1], None if off else put((now & ~settings.EXP_MASK) | following), "Experience from battles."),
            bit("Extra Grade", settings.GRADE, "Doubles the Grade you gain or lose."),
            bit("Hold 30 items", settings.ITEMS, "Raises the limit from 20 of each item."),
            bit("More tension", settings.TENSION, "Tension builds up faster in battle."),
            bit("Combo EXP", settings.COMBO, "Normal EXP drops to 1, but long combos pay far more.")]

    def page_cheats(self):
        s = self.settings
        now = s.number("SymphoniaCheats", 0)

        def bit(label, value, hint):
            return Row(label, "On" if now & value else "Off", lambda: s.set_number("SymphoniaCheats", now ^ value), hint)
        mask = settings.FEW | settings.MANY
        place = next((i for i, (v, _) in enumerate(settings.ENEMIES) if v == now & mask), 0)
        following = settings.ENEMIES[(place + 1) % len(settings.ENEMIES)][0]
        return "Cheats", [
            bit("Infinite HP", settings.CHEAT_HP, "One huge hit can still knock someone out."),
            bit("Infinite TP", settings.CHEAT_TP, "Artes are free."),
            bit("Full Unison gauge", settings.UNISON, "Unison Attack is always ready."),
            bit("Save anywhere", settings.SAVE_ANYWHERE, "Use a spare slot: saving in an odd place could get you stuck."),
            Row("Enemies", settings.ENEMIES[place][1], lambda: s.set_number("SymphoniaCheats", (now & ~mask) | following),
                "How often you meet enemies, like Holy and Dark Bottles.")]

    # Doing things

    def go(self, page):
        self.page, self.at, self.message, self.waiting, self.gone = page, 0, "", None, False
        self.draw()

    def back(self):
        if self.waiting is not None:
            self.waiting = None
            self.draw()
        elif self.page != "home":
            self.go({"textures": "display", "slot": "saves"}.get(self.page, "home"))

    def act(self):
        row = self.rows()[1][self.at]
        if not row.act:
            return
        self.message = ""
        if self.game and self.page in ("display", "textures", "controls", "bonuses", "cheats", "slot"):
            self.message = "Close the game first. It would overwrite your changes."
        else:
            row.act()
        self.draw()

    def choose(self, number):
        if self.build:
            self.message = "Stop the build first."
            return
        path = filedialog.askopenfilename(parent=self.root, title=f"Choose disc {number}",
                                          filetypes=[("GameCube disc", "*.iso *.gcm"), ("All files", "*")])
        if path:
            self.take_disc(number, path)

    def take_disc(self, number, path):
        self.problems.pop(number, None)
        try:
            disc = Disc(path)
            if disc.number != number:
                raise DiscError(f"This is disc {disc.number}.")
            disc.dol()
        except (DiscError, OSError) as problem:
            self.problems[number] = "Can't be used"
            self.message = str(problem).replace(f"{path}: ", "").replace(path, "This file")
            return
        self.discs[number] = str(Path(path).resolve())
        self.work.mkdir(parents=True, exist_ok=True)
        write_state(self.state_file, {**self.state(), f"disc{number}": self.discs[number]})

    def open_textures(self):
        self.go("textures")
        folder = hdpack.target(self.work / "user") or hdpack.by_hand(self.work / "user")
        if folder and self.pack is None:
            self.look_through(folder, new=False)

    def set_textures(self, on):
        self.settings.set_graphics_switch("HiresTextures", on)
        self.new_look()

    def choose_pack(self):
        path = filedialog.askdirectory(parent=self.root, title="Choose the folder of the texture pack", mustexist=True)
        if path:
            self.look_through(path)

    def look_through(self, path, new=True):
        """Counts the textures, which can take a while on a slow drive, and uses the pack if it is new."""
        if self.looking:
            return
        self.looking = True

        def finish(result, problem):
            self.looking = False
            if problem and new:
                self.message = problem
            if not result:
                return
            folder, count, fits = result
            try:
                if new:
                    hdpack.use(self.work / "user", folder)
                    self.settings.set_graphics_switch("HiresTextures", True)
                    self.message = "Ready. It is used the next time you play." if fits else \
                        "Ready, but this pack may be for another game or region."
                self.pack = count
                if self.look.disc and (new or not (self.art / look.HD).exists()):
                    threading.Thread(target=self.make_hd, daemon=True).start()
            except (hdpack.PackError, OSError) as reason:
                self.message = str(reason)

        def run():
            result, problem = None, ""
            try:
                result = hdpack.inspect(path)
            except (hdpack.PackError, OSError) as reason:
                problem = str(reason)
            self.later.append(lambda: finish(result, problem))
        threading.Thread(target=run, daemon=True).start()

    def start_build(self):
        if self.game:
            self.message = "Close the game first."
            return
        if not self.discs[1] and not (self.work / "game/disc1/sys/main.dol").exists():
            self.message = "Choose disc 1 first."
            return
        command = [PYTHON, str(HERE / "build.py"), "pc", "--work", str(self.work), *self.args.extra]
        for n in (1, 2):
            if self.discs[n]:
                command += [f"--disc{n}", self.discs[n]]
        self.step, self.share, self.span = "Starting", 0.0, (0.0, 0.0)
        if not KIT:
            self.pad.stop()  # the runtime can't be replaced while it runs
        self.build = Work(command, self.work / "launcher-build.log", self.build_line, self.build_end)

    def build_line(self, line):
        for start, name, low, high in STEPS:
            if line.startswith(f"== {start}"):
                self.step, self.share, self.span = name, low, (low, high)
        if part := re.match(r"\[(\d+)/(\d+)\]", line):
            low, high = self.span
            self.share = low + (high - low) * int(part[1]) / int(part[2])

    def build_end(self, build, code):
        if not code and not build.stopped:
            self.step, self.share = "Making the menu art", 0.98
            self.make_art()

        def finish():
            self.build = None
            self.pad.start(self.runtime)
            if build.stopped:
                self.message = "Stopped. Finished parts are kept."
            elif code:
                reason = next((line for line in reversed(build.tail) if not line.startswith(("[", "ninja:"))), "")
                self.message = f"{reason[:120]} Details: {self.work / 'launcher-build.log'}"
            else:
                self.message = "Done. Press Play on the first screen."
        self.later.append(finish)

    def make_art(self):
        """Runs outside the window's thread. The game works without the art, so a problem here is only noted."""
        try:
            look.make(self.work / "game/disc1", self.art)
            self.later.append(self.new_look)
            self.make_hd()
        except Exception as problem:
            (self.work / "launcher-art.log").write_text(repr(problem))

    def make_hd(self):
        """The launcher's lettering in the font of the chosen pack. Also outside the window's thread."""
        folder = hdpack.target(self.work / "user") or hdpack.by_hand(self.work / "user")
        if folder and folder.is_dir():
            try:
                look.make_hd(self.work / "game/disc1", self.art, folder)
            except Exception as problem:
                (self.work / "launcher-art.log").write_text(repr(problem))
            self.later.append(self.new_look)

    def new_look(self):
        self.look = look.Look(self.canvas, self.art, self.settings.graphics_switch("HiresTextures"))
        self.root.iconphoto(True, self.look.icon)

    def play(self):
        if self.build:
            self.message = "Wait until the build is done, or stop it."
            return
        if self.discs[2] and not Path(self.discs[2]).exists() and not self.gone:
            self.gone = True
            self.message = "The file of disc 2 is gone. Choose it under Discs, or press Play again."
            return
        self.gone, self.message = False, ""
        self.settings.use_pad(self.pad.device)
        shown = glyphs.for_game(self.symbols, lambda inputs: self.settings.control(inputs)[0]) if self.game_buttons else ""
        if shown or self.settings.core.get("Core", "SymphoniaButtons"):
            self.settings.core.set("Core", "SymphoniaButtons", shown)
        self.pad.stop()  # the game reads the gamepad now
        command = [PYTHON, str(HERE / "build.py"), "play", "--work", str(self.work), *self.args.play]
        self.game = Work(command, self.work / "launcher-play.log", lambda line: None, self.game_end)
        if not self.discs[2]:
            self.message = "Without disc 2 the game stops where it asks for it."

    def game_end(self, game, code):
        def finish():
            self.game = None
            self.pad.start(self.runtime)
            self.settings.load()  # the game writes its settings when it closes
            self.message = f"The game ended with a problem. Details: {self.work / 'launcher-play.log'}" if code else ""
        self.later.append(finish)

    def open_saves(self):
        folder = self.work / "user/GC/USA/Card A"
        folder.mkdir(parents=True, exist_ok=True)
        if os.name == "nt":
            os.startfile(folder)
        else:
            subprocess.Popen(["xdg-open", folder])

    def open_slot(self, slot):
        self.slot = slot
        self.go("slot")

    def attempt(self, what, done):
        """Does something with saves, and says how it went."""
        try:
            what()
            self.message = done
        except saves.SaveError as problem:
            self.message = str(problem)
        except OSError as problem:
            self.message = f"That didn't work: {problem.strerror or problem}."

    def import_save(self):
        path = filedialog.askopenfilename(parent=self.root, title=f"Choose a save for slot {self.slot}",
                                          filetypes=[("GameCube save", "*.gci"), ("All files", "*")])
        if path:
            self.attempt(lambda: saves.put(self.work / "user", self.slot, saves.load(path)), f"Imported into slot {self.slot}.")

    def export_save(self):
        now = saves.slots(self.work / "user")[self.slot]
        path = filedialog.asksaveasfilename(parent=self.root, title="Save a copy", initialfile=now.path.name, defaultextension=".gci",
                                            filetypes=[("GameCube save", "*.gci")])
        if path:
            self.attempt(lambda: Path(path).write_bytes(now.path.read_bytes()), "Exported.")

    def restore(self, old):
        self.attempt(lambda: saves.put(self.work / "user", self.slot, old.path.read_bytes()), f"Slot {self.slot} is back at {old}.")
        self.at = 0

    def wait_for(self, index):
        if self.timer:
            self.root.after_cancel(self.timer)
        self.waiting, self.held = index, self.pad.pressed()

        def give_up():
            self.timer = None
            if self.waiting == index:
                self.back()
        self.timer = self.root.after(WAIT, give_up)

    def assign(self, **what):
        self.settings.set_control(settings.CONTROLS[self.waiting][1], **what)
        self.waiting = None
        self.draw()

    def close(self):
        if self.build:
            self.build.stop()
        self.pad.stop()
        self.closed = True
        self.root.destroy()

    # Input

    def key(self, event):
        if self.waiting is None:
            return self.command(KEY_COMMANDS.get(event.keysym, event.keysym.lower()))
        name = KEYS.get(event.keysym) or (event.keysym.upper() if re.fullmatch(r"[A-Za-z0-9]|F\d+", event.keysym) else None)
        if event.keysym == "space":
            self.message = "Space is fast forward."
        if event.keysym in ("Escape", "space"):
            self.back()
        elif name:
            self.assign(key=name)

    def command(self, what):
        count = len(self.rows()[1])
        half = (count + 1) // 2
        if what == "act":
            self.act()
        elif what == "back":
            self.back()
        elif what in ("up", "down"):
            self.at, self.message = (self.at + (1 if what == "down" else -1)) % count, ""
            self.draw()
        elif what in ("left", "right") and self.columns == 2:
            self.at, self.message = min(self.at + (half if self.at < half else -half), count - 1), ""
            self.draw()

    def tick(self):
        jobs, self.later = self.later, []
        for job in jobs:
            job()
        if self.root.focus_get() is not None and not self.game:
            held = self.pad.pressed()
            new, self.held = held - self.held, held
            if new and self.waiting is not None:
                self.assign(pad=min(new))
            elif command := next((PAD_COMMANDS[name] for name in new if name in PAD_COMMANDS), None):
                self.command(command)
        if self.closed:
            return
        progress = (self.step, round(self.share, 2)) if self.build else None
        pad = self.pad.device, self.pad.kind
        if jobs or progress != self.shown or pad != self.pad_shown:
            self.shown, self.pad_shown = progress, pad
            self.draw()
        self.root.after(33, self.tick)

    def spot(self, event):
        return next((i for i, (x0, y0, x1, y1) in enumerate(self.spots) if x0 <= event.x < x1 and y0 <= event.y < y1), None)

    def hover(self, event):
        i = self.spot(event)
        if i is not None and i != self.at and self.waiting is None:
            self.at, self.message = i, ""
            self.draw()

    def click(self, event):
        i = self.spot(event)
        if i is not None and self.waiting is None:
            self.at = i
            self.act()
        elif self.page != "home" and event.y < 90:
            self.back()

    # Drawing

    @property
    def columns(self):
        return 2 if self.page in ("home", "controls") else 1

    def draw(self):
        if self.closed:
            return
        self.canvas.delete("all")
        title, rows = self.rows()
        self.at = min(self.at, len(rows) - 1)
        per_column = (len(rows) + 1) // 2 if self.columns == 2 else len(rows)
        home = self.page == "home"
        if home:
            self.look.home()
            left, top, right, bottom = 40, 416, 580, 696  # with room for a hint of two lines below the entries
        else:
            self.look.sky()
            self.look.text(50, 50, title, size="title")
            if self.page == "controls" and self.pad.device:
                self.look.text(1240, 50, self.look.shortened(self.pad.name, 700), "gold", right=True)
            left, top, right, bottom = 40, 96, 1240, 604
        self.look.window(left, top, right, bottom)
        wide = (right - left) / self.columns
        symbols = self.symbols
        self.spots = []
        for i, row in enumerate(rows):
            x, y = left + 46 + i // per_column * wide, top + 32 + i % per_column * 44
            self.spots.append((x - 40, y - 22, x + wide - 50, y + 22))
            if i == self.at:
                self.look.cursor(x, y, wide * 0.4)
            self.look.text(x, y, row.label, "white" if row.act else "grey")
            ends = self.look.button(x + wide * 0.44, y, row.pad, symbols) if row.pad else 0
            if row.value:
                end = wide - (62 if row.pad else 80)
                start = ends - x if row.pad else self.look.width(row.label)
                room = end - start - (12 if row.pad else 30)
                self.look.text(x + end, y, self.look.shortened(row.value, room), row.ink, right=True)
        hint, ink = (self.message, "gold") if self.message else (rows[self.at].hint, "teal" if home else "white")
        if home:
            self.look.text(1240, 680, f"v{VERSION}", right=True)
            self.look.text(left + 46, bottom - 50, hint, ink, room=right - left - 70)
            return
        if self.page == "discs":
            if self.look.poster:
                self.canvas.create_image(right - 34, bottom - 20, image=self.look.poster, anchor="se")
            if self.build:
                self.look.text(left + 46, 300, f"{self.step}...", "gold")
                self.look.bar(left + 46, 340, right - 300, self.share)
        self.look.window(left, 618, right, 702)
        self.look.text(left + 30, 660, hint, ink, room=right - left - 60)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter,
                                epilog="Other options are passed on to build.py when it builds the game.")
    p.add_argument("--work", default=default_work(), help="work folder, as in build.py")
    p.add_argument("--play", nargs=argparse.REMAINDER, default=[], help="options for the game, last on the line")
    args, args.extra = p.parse_known_args()
    root = tk.Tk()
    Launcher(root, args)
    root.mainloop()


if __name__ == "__main__":
    main()
