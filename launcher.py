# SPDX-License-Identifier: GPL-3.0-or-later
"""A window for everything on PC: choose your discs, build the game, change settings, play.

    python launcher.py            (or double-click "Competing Worlds.cmd")
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import threading
import tkinter as tk
import webbrowser
from dataclasses import dataclass
from pathlib import Path
from tkinter import filedialog, simpledialog
from typing import Callable

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from recomp import KIT, VERSION, default_work, extras, glyphs, hdpack, items, look, read_state, saves, settings, weapons, write_state  # noqa: E402
from recomp.disc import Disc, DiscError, check_japanese  # noqa: E402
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
OUTFITS = "Normal", "PS2 version", "Other Tales", "PS2, after its scene"  # the setting's values
FROM_SCENE, NO_SCENE = 3, 3  # the last of these, and the place of Raine, whose scene isn't there
LONGEST = 12  # entries in a column, before a list gets pages
# Where Back leads from pages that aren't opened from the home screen.
BACK = {"textures": "display", "extras": "discs", "outfits": "extras", "slot": "saves", "edit": "slot", "weapons": "edit", "weapon": "weapons", "power": "weapon", "gear": "edit",
        "worn": "gear", "piece": "worn", "items": "edit", "kind": "items", "affection": "edit", "cooking": "edit", "titles": "edit", "title": "titles", "levels": "edit",
        "techs": "edit", "tech": "techs", "mystic": "techs",
        "ex": "edit"}
EDITS = {"number", *BACK} - {"textures", "extras", "outfits", "slot"}  # pages that need the save in the open slot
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


@dataclass
class Number:
    """A number in a save, for the page that sets one."""
    title: str
    read: Callable
    write: Callable
    steps: tuple
    most: int
    came: str = "edit"  # the page to go back to
    least: int = 0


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
        file = None
        try:
            log.parent.mkdir(parents=True, exist_ok=True)
            file = open(log, "w", encoding="utf-8")
        except OSError:
            pass  # the launcher still has to know when it ends
        for line in self.process.stdout:
            try:
                if file:
                    file.write(line)
                    file.flush()
            except OSError:  # such as a full disk
                file = None
            if line.strip():
                self.tail = [*self.tail[-30:], line.strip()]
                on_line(line.strip())
        try:
            if file:
                file.close()
        except OSError:
            pass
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
        self.who, self.kept = 0, False  # on the pages that edit a save: the character, and whether this visit already kept the old one
        self.place, self.kind, self.number = 0, "", None  # there too: the gear slot, the kind of item, and the number being set
        self.timer = None
        self.waiting = None  # the controls row that waits for a new button
        self.pad, self.held, self.pad_shown = Gamepad(), set(), None
        self.pad.start(self.runtime)
        self.pack, self.looking = None, False  # number of textures in the chosen pack, once counted
        self.reading = False  # the scenes from Steam
        self.later = []  # results from other threads, handled in tick()
        self.closed = False
        root.title("Competing Worlds")
        root.resizable(False, False)
        self.canvas = tk.Canvas(root, width=look.WIDTH, height=look.HEIGHT, highlightthickness=0, bg="#0b1030")
        self.canvas.pack()
        self.look = look.Look(self.canvas, self.art, self.settings.graphics_switch("HiresTextures"))
        root.iconphoto(True, self.look.icon)
        self.spots, self.first = [], 0
        root.bind("<Key>", self.key)
        root.bind("<MouseWheel>", self.wheel)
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
        try:
            return getattr(self, f"page_{self.page}")()
        except (saves.SaveError, OSError) as problem:
            if self.page not in EDITS:
                raise
            # The save was removed or replaced while it was open here.
            self.page, self.at, self.message = "saves", 0, str(problem)
            return self.page_saves()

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
            rows.append(Row("Build the game", act=self.start_build, hint="Done once. " + ("It takes 4 minutes or more, and 2 GB on this drive." if KIT else
                                                        "It takes a long time and about 10 GB on this drive.")))
        discs = self.japanese_discs
        gone = bool(discs) and not self.japanese_found
        name = Path(discs[0]).name if len(discs) == 1 else "Disc 1 and 2"
        rows.append(Row("Japanese voices", self.VOICES[self.voices], self.switch_voices,
                        "In skits, which are silent in this version, also in battles, or also in story scenes. Movies stay English."))
        rows.append(Row("Japanese disc", "The file is gone" if gone else name if discs else "Not chosen", self.choose_japanese,
                        "Of the Japanese GameCube version. One is enough for skits and battles. Each has the story scenes of its half.", "red" if gone else "teal"))
        rows.append(Row("Steam extras", "On" if self.extra_scenes or any(self.outfits) else "Off", lambda: self.go("extras"),
                        "Experimental: story scenes and outfits of later versions, from your own Steam copy."))
        return "Discs", rows

    @property
    def extras_file(self):
        return self.work / "user" / extras.NAME

    @property
    def extra_scenes(self):
        return self.settings.switch("SymphoniaExtraStories", False)

    def page_extras(self):
        made, whole = extras.usable(self.extras_file), extras.complete(self.extras_file)
        worn = sum(map(bool, self.outfits))
        return "Steam extras", [
            Row("Extra scenes", "On" if self.extra_scenes else "Off", None if self.reading else self.switch_extras,
                "About 40 extra scenes, most of them late in the game. Saves work with and without them."),
            Row("Outfits", f"{worn} chosen" if worn else "Normal", None if self.reading else self.open_outfits,
                "Two more outfits for everyone." if whole else "Two more outfits for everyone. This reads the Steam version first."),
            Row("Steam version", "Reading..." if self.reading else "Ready" if whole else "Read it again" if made else "Not read yet",
                None if self.reading else self.choose_steam,
                "Reads everything again. Nothing in Steam's folder is changed." if whole else
                "Tales of Symphonia has to be installed in Steam. Its files are only read."),
            Row("For a handheld", "Save a copy" if made else "-", self.save_extras if made and not self.reading else None,
                "Saves the file with the scenes, outfits and techs. Copy it over and choose it there, under Discs. It is for you only.")]

    @property
    def outfits(self):
        """What everyone wears, as places in OUTFITS. The setting has two bits for each."""
        chosen = self.settings.number("SymphoniaOutfits", 0)
        return [chosen >> 2 * who & 3 for who in range(len(items.PEOPLE))]

    def wear(self, who, outfit):
        """who is None for everyone."""
        now = self.outfits
        for one in range(len(now)) if who is None else [who]:
            now[one] = 0 if outfit == FROM_SCENE and one == NO_SCENE else outfit
        self.settings.set_number("SymphoniaOutfits", sum(one << 2 * place for place, one in enumerate(now)))

    def open_outfits(self):
        if extras.complete(self.extras_file):
            self.go("outfits")
        elif self.game:
            self.message = "Close the game first."
        else:
            self.choose_steam(lambda: self.go("outfits") if self.page == "extras" else None)

    def page_outfits(self):
        now = self.outfits
        hints = ("The normal clothes, or those of the title, as always.", "From the PlayStation 2 version.",
                 "Based on characters from other Tales games.", "From the PlayStation 2 version, once the extra scene that belongs to it was seen.")

        def row(name, who, outfit):
            order = [one for one in (0, 1, FROM_SCENE, 2) if who != NO_SCENE or one != FROM_SCENE]
            following = order[(order.index(outfit) + 1) % len(order)] if outfit in order else 0
            return Row(name, OUTFITS[outfit] if outfit is not None else "Mixed", lambda: self.wear(who, following),
                       hints[outfit] if outfit is not None else "Sets the same for all nine.", "gold" if outfit else "teal")
        others = {outfit for who, outfit in enumerate(now) if who != NO_SCENE}
        shared = others.pop() if len(others) == 1 else None
        if shared is not None and now[NO_SCENE] != (0 if shared == FROM_SCENE else shared):
            shared = None
        return "Outfits", [row("Everyone", None, shared), *(row(person, who, now[who]) for who, person in enumerate(items.PEOPLE))]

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
            Row("Graphics", "OpenGL" if s.opengl else "Vulkan", lambda: s.set_video("backend", "Vulkan" if s.opengl else "OpenGL"),
                "Try OpenGL if the game doesn't start or shows errors with Vulkan."),
            Row("Full screen", "On" if s.fullscreen else "Off", lambda: s.set_video("fullscreen", "false" if s.fullscreen else "true"),
                "Starts the game in full screen. F11 or Alt+Enter changes it while you play."),
            Row("Picture", settings.SHAPES[s.shape], lambda: s.set_shape((s.shape + 1) % len(settings.SHAPES)),
                "Whole window also fills wider screens, such as 21:9. That part is experimental." if s.shape == 2 else
                "4:3 is the original. 16:9 shows more of the world."),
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
                rows.append(Row(label, key.replace("RETURN", "Enter").capitalize(), lambda i=i: self.wait_for(i),
                                "Hold it in battle or in the Tech menu for four more artes." if label == settings.SECOND_ARTES else
                                "Select, then press a gamepad button or a key. Each control can have one of each.", pad=pad))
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
        if now:
            fine = weapons.usable(now.path.read_bytes())
            rows.append(Row("Edit", act=(lambda: self.go("edit")) if fine else None,
                            hint="Change weapons, gear, items, money and more." if fine else "This save is damaged."))
        for old in saves.backups(user, self.slot)[:7]:
            rows.append(Row(f"{old.replaced:%b} {old.replaced.day}, {old.replaced:%H:%M}", str(old), lambda old=old: self.restore(old),
                            "Go back to this version, replaced at that time. The current save is kept too."))
        return f"Slot {self.slot}: {now or 'Empty'}", rows

    def page_edit(self):
        data = self.save_data()
        cooks = sum(items.mastered(data, who) == items.RECIPES for who in range(9))
        owned = sum(self.owned(data, who) for who in range(9))
        return f"Edit slot {self.slot}", [
            Row("Weapons", act=lambda: self.go("weapons"), hint="Give anyone any weapon they can use, and set the power of the Fell Arms."),
            Row("Gear", act=lambda: self.go("gear"), hint="Armor, head, arms and two accessories for each character."),
            Row("Items", act=lambda: self.go("items"), hint="Gels, food, EX Gems and more. Items of the story aren't listed, because they could break it."),
            Row("Gald", f"{items.gald(data):,}", lambda: self.open_number(Number(
                "Gald", lambda now: items.gald(now), items.set_gald, (0, 1000, 10_000, 100_000, 1_000_000, 10_000_000, items.MOST_GALD), items.MOST_GALD)),
                "The money you carry."),
            Row("Grade", f"{items.grade(data) / 100:,.2f}", lambda: self.open_number(Number(
                "Grade", lambda now: items.grade(now) // 100, lambda old, value: items.set_grade(old, value * 100),
                (0, 100, 500, 1000, 2500, 5000, items.MOST_GRADE // 100), items.MOST_GRADE // 100)),
                "For the Grade Shop, which opens after you finish the game."),
            Row("Affection", act=lambda: self.go("affection"), hint="How much each of the others likes Lloyd. It changes some scenes."),
            Row("Cooking", f"{cooks} of 9 are masters", lambda: self.go("cooking"), "Master every recipe. You still have to find the recipes in the game."),
            Row("Titles", f"{owned} of {sum(map(len, items.TITLES))}", lambda: self.go("titles"),
                "Unlock titles and choose who wears which. Some change the costume, and most add something at each level-up."),
            Row("Levels", self.levels(data), lambda: self.go("levels"), "Raise or lower anyone's level, with the stats and techs that come with it."),
            Row("Techs", f"{sum(self.known(data, who) for who in range(9))} of {sum(map(len, items.TECHS))}", lambda: self.go("techs"),
                "Learn or forget any tech. The hidden mystic artes are here too."),
            Row("EX Skills", f"{sum(items.ex_open(data, who) for who in range(9))} of 9 have all", lambda: self.go("ex"),
                "Lets everyone use all of their EX Skills, and fills the bag with EX Gems.")]

    def page_gear(self):
        data = self.save_data()

        def worn(who):
            names = [items.name(items.worn(data, who, place)) for place in range(len(items.SLOTS)) if items.worn(data, who, place)]
            return ", ".join(names) or "Nothing"
        return f"Gear in slot {self.slot}", [
            Row(person, worn(who), lambda who=who: self.open_gear(who), "Choose what this character wears.") for who, person in enumerate(items.PEOPLE)]

    def page_worn(self):
        data = self.save_data()
        rows = []
        for place, (title, _) in enumerate(items.SLOTS):
            item = items.worn(data, self.who, place)
            piece = next((gear for gear in items.choices(self.who, place) if gear.item == item), None)
            rows.append(Row(title, items.name(item), lambda place=place: self.open_place(place), items.about(piece) if piece else "Choose something to wear."))
        return f"{items.PEOPLE[self.who]}'s gear", rows

    def page_piece(self):
        now = items.worn(self.save_data(), self.who, self.place)
        person, (title, _) = items.PEOPLE[self.who], items.SLOTS[self.place]

        def put(item):
            return lambda: self.change(lambda data: items.wear(data, self.who, self.place, item), f"{person}, {title.lower()}: {items.name(item)}.")
        rows = [Row("Nothing", act=put(0), hint="Takes it off and puts it in the bag.", ink="gold" if not now else "teal")]
        for gear in items.choices(self.who, self.place):
            rows.append(Row(gear.name, "Worn" if gear.item == now else "", put(gear.item),
                            (items.about(gear) or "Has a special effect, but doesn't change stats") + ". The old one goes to the bag.", "gold"))
        return f"{person}, {title.lower()}", rows

    def page_items(self):
        data = self.save_data()
        return f"Items in slot {self.slot}", [
            Row(kind, f"{sum(items.count(data, item) > 0 for item, _ in things)} of {len(things)} kinds", lambda kind=kind: self.open_kind(kind),
                f"You can carry {items.limit(data)} of each.") for kind, things in items.BAG.items()]

    def page_kind(self):
        data = self.save_data()
        things, most = items.BAG[self.kind], items.limit(data)
        rows = [Row("All of these", f"{most} each", lambda: self.change(lambda now: items.set_count(now, [item for item, _ in things], most), f"You now have {most} of each."),
                    f"Fills up everything on this list to {most}.", "gold")]
        for item, name in things:
            held = items.count(data, item)
            rows.append(Row(name, str(held), lambda item=item, name=name: self.open_number(Number(
                name, lambda now: items.count(now, item), lambda old, value: items.set_count(old, [item], value),
                sorted({0, 1, 5, 10, 15, most}), most, "kind")), "Choose how many you have.", "teal" if held else "grey"))
        return self.kind, rows

    def page_affection(self):
        data = self.save_data()
        return f"Affection in slot {self.slot}", [
            Row(person, f"{items.affection(data, who):,}", lambda who=who, person=person: self.open_number(Number(
                f"{person}'s affection", lambda now: items.affection(now, who), lambda old, value: items.set_affection(old, who, value),
                (0, 100, 250, 500, 750, 1000, 1500, 2000), items.MOST_AFFECTION, "affection")),
                "Who likes Lloyd most changes some scenes later in the story.") for who, person in enumerate(items.PEOPLE) if who]

    def page_cooking(self):
        data = self.save_data()

        def master(people, text):
            return lambda: self.change(lambda now: items.master(now, people), text)
        return f"Cooking in slot {self.slot}", [
            Row("Everyone", act=master(range(9), "Everyone has mastered every recipe."), hint="Masters every recipe for all nine characters."),
            *(Row(person, f"{items.mastered(data, who)} of {items.RECIPES}", master([who], f"{person} has mastered every recipe."),
                  "Mastered recipes. Choose to master all of them.") for who, person in enumerate(items.PEOPLE))]

    @staticmethod
    def owned(data, who):
        return sum(items.owns(data, who, number) for number in items.TITLES[who])

    def page_titles(self):
        data = self.save_data()

        def worn(who):
            return items.TITLES[who].get(items.title(data, who), ("None",))[0]
        return f"Titles in slot {self.slot}", [
            Row("Unlock all", act=lambda: self.change(lambda now: items.unlock_titles(now, range(9)), "Everyone has all of their titles."),
                hint="Gives everyone all of their titles. They keep wearing the ones they wear."),
            *(Row(person, worn(who), lambda who=who: self.open_titles(who), f"Has {self.owned(data, who)} of {len(items.TITLES[who])} titles.")
              for who, person in enumerate(items.PEOPLE))]

    def page_title(self):
        data, who = self.save_data(), self.who
        person, now = items.PEOPLE[who], items.title(data, who)
        return f"{person}'s title", [
            Row(title, "Worn" if number == now else "Unlocked" if items.owns(data, who, number) else "",
                lambda number=number, title=title: self.change(lambda old: items.set_title(old, who, number), f"{person} wears {title}."),
                f"{items.about_title(who, number)}.", "gold" if number == now else "teal") for number, (title, _) in items.TITLES[who].items()]

    @staticmethod
    def levels(data):
        every = [items.level(data, who) for who in range(9)]
        return f"{min(every)}" if min(every) == max(every) else f"{min(every)} to {max(every)}"

    @staticmethod
    def known(data, who):
        return sum(items.knows(data, who, place) for place in items.TECHS[who])

    def page_levels(self):
        data = self.save_data()

        def change(title, people):
            def read(now):
                every = {items.level(now, who) for who in people}
                return every.pop() if len(every) == 1 else 0
            return lambda: self.open_number(Number(title, read, lambda now, value: items.set_level(now, people, value),
                                                   (1, 10, 25, 50, 75, 100, 150, 200, items.MOST_LEVEL), items.MOST_LEVEL, "levels", 1))
        return f"Levels in slot {self.slot}", [
            Row("Everyone", self.levels(data), change("Everyone's level", range(9)), "Sets the same level for all nine."),
            *(Row(person, str(items.level(data, who)), change(f"{person}'s level", [who]),
                  f"Has {items._get(data, 'I', items._member(who) + items._HAS_EXP):,} EXP. Stats change by an average level-up, without titles.")
              for who, person in enumerate(items.PEOPLE))]

    def page_techs(self):
        data = self.save_data()
        return f"Techs in slot {self.slot}", [
            Row("Everyone", act=lambda: self.change(lambda now: items.teach_all(now, range(9)), "Everyone knows all techs that take a level."),
                hint="Teaches everyone all of their techs, except for the ones from the story or from the Steam extras."),
            *(Row(person, f"{self.known(data, who)} of {len(items.TECHS[who])}", lambda who=who: self.open_techs(who), "Choose which techs this character knows.")
              for who, person in enumerate(items.PEOPLE)),
            Row("Mystic artes", f"{sum(items.mystic(data, who) for who in items.MYSTIC)} of {len(items.MYSTIC)} on", lambda: self.go("mystic"),
                "Puts the hidden artes into the game's Tech menu, where you can choose a button for them.")]

    def page_tech(self):
        data, who, made = self.save_data(), self.who, extras.complete(self.extras_file)
        person = items.PEOPLE[who]
        rows = [Row("Learn all", act=lambda: self.change(lambda now: items.teach_all(now, [who]), f"{person} knows all techs that take a level."),
                    hint="All except for the ones from the story or from the Steam extras.")]
        for place, tech in items.TECHS[who].items():
            on = items.knows(data, who, place)
            kind = {"T": "Technical type. ", "S": "Strike type. "}.get(tech.kind, "")
            when = ("Only later versions teach it. " if tech.kind == "+" else
                    "Ready: it comes from your Steam version." if tech.kind == "P" and made else
                    "First select Discs > Steam extras > Steam version. Without that, it acts like a similar tech." if tech.kind == "P" else f"Normally from level {tech.level}." if tech.level else
                    "Normally comes with the story.")
            rows.append(Row(tech.name, "Learned" if on else "", lambda place=place, on=on, tech=tech: self.change(
                lambda now: items.set_tech(now, who, place, not on), f"{person} {'forgot' if on else 'learned'} {tech.name}."),
                kind + when + (" Forgetting it also takes it off its buttons." if on else ""), "gold" if on else "teal"))
        return f"{person}'s techs", rows

    def page_mystic(self):
        data = self.save_data()
        rows = []
        for who, (arte, *_) in items.MYSTIC.items():
            person, on = items.PEOPLE[who], items.mystic(data, who)
            done = f"{person}: {arte} is off." if on else f"{person}: choose a button for {arte} in the game's Tech menu."
            rows.append(Row(f"{person}: {arte}", "On" if on else "Off", lambda who=who, on=on, done=done: self.change(lambda now: items.set_mystic(now, who, not on), done),
                            "Turning it off also takes it off its buttons." if on else "On: it is in the Tech menu and works without the usual conditions, but costs its TP." + (" It also harms your party." if who == 1 else "")))
        return f"Mystic artes in slot {self.slot}", rows

    def page_ex(self):
        data = self.save_data()
        most, held = items.limit(data), sum(items.count(data, gem) for gem in items.EX_GEMS)

        def unlock(people, text):
            return lambda: self.change(lambda now: items.open_ex(now, people), text)
        return f"EX Skills in slot {self.slot}", [
            Row("Everyone", act=unlock(range(9), "Choose the skills in the game's EX Skill menu."),
                hint="Puts an EX Gem Max into every slot. Then all skills can be chosen in the game's EX Skill menu."),
            *(Row(person, "All skills" if items.ex_open(data, who) else "", unlock([who], f"{person}: choose the skills in the game's EX Skill menu."),
                  "All four slots get an EX Gem Max. The skills chosen now stay.") for who, person in enumerate(items.PEOPLE)),
            Row("EX Gems in the bag", str(held), lambda: self.change(lambda now: items.set_count(now, items.EX_GEMS, most), f"You now have {most} of each EX Gem."),
                f"Gives you {most} of each kind. Not needed when the slots already have an EX Gem Max.", "gold")]

    def page_number(self):
        number = self.number
        now = number.read(self.save_data())

        def put(value):
            return lambda: self.change(lambda data: number.write(data, value), f"{number.title}: {value:,}.")
        rows = [Row(f"{value:,}", "Now" if value == now else "", put(value), f"Any number up to {number.most:,} works.", "gold") for value in number.steps]
        title = f"{number.title}: {now:,}" if now >= number.least else number.title
        return title, [*rows, Row("Type a number", act=self.type_number, hint=f"From {number.least} to {number.most:,}.")]

    def page_weapons(self):
        data = self.save_data()
        rows = []
        for who, person in enumerate(weapons.PEOPLE):
            item = weapons.weapon(data, who)
            power = f"   {weapons.power(data, who):,}" if item in weapons.FELL_ARMS else ""
            rows.append(Row(person, weapons.name(item) + power, lambda who=who: self.open_person(who), "Choose a weapon, or set the power of a Fell Arm."))
        awake = weapons.awake(data)
        rows.append(Row("Fell Arm power", "On" if awake else "After Abyssion's quest", lambda: self.change(lambda now: weapons.set_awake(now, not awake), ""),
                        "Finishing the quest turns this on. Off: Fell Arms add no attack." if awake
                        else "On: the power counts right away. Turn it off again before you do the quest."))
        return f"Weapons in slot {self.slot}", rows

    def page_weapon(self):
        data = self.save_data()
        now, power = weapons.weapon(data, self.who), weapons.power(data, self.who)
        person = weapons.PEOPLE[self.who]
        rows = []
        for item in weapons.KINDS[self.who]:
            fell = item in weapons.FELL_ARMS
            name = weapons.name(item)
            rows.append(Row(name, f"Fell Arm   {power:,}" if fell else str(weapons.attack(item)),
                            lambda item=item, name=name: self.change(lambda data: weapons.equip(data, self.who, item), f"{person} now has this weapon: {name}."),
                            f"{person} has this one now." if item == now else
                            "A Fell Arm. Its attack is its power." if fell else "The number is its attack. The old weapon goes to the bag.",
                            "gold" if item == now else "teal"))
        rows.append(Row("Power", f"{power:,}", lambda: self.go("power"), "For Fell Arms: normally 1 for each enemy this character defeats."))
        return f"{person}: {weapons.name(now)}", rows

    def page_power(self):
        now = weapons.power(self.save_data(), self.who)
        person = weapons.PEOPLE[self.who]

        def put(value):
            return lambda: self.change(lambda data: weapons.set_power(data, self.who, value), f"{person}'s Fell Arms now have {value:,} power.")
        rows = [Row(f"{value:,}", "Now" if value == now else "", put(value), "Attack that a Fell Arm adds. The game counts up to 5,000.", "gold")
                for value in (0, 100, 250, 500, 1000, 1500, 2000, 3000, weapons.MOST_POWER)]
        return f"{person}'s Fell Arm power: {now:,}", [*rows, Row("Type a number", act=self.type_power, hint="Any number from 0 to 5,000.")]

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
            bit("Faster Unison gauge", settings.FAST_UNISON, "Fills after 150 hits instead of 200, like in later versions."),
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
            left = self.page
            self.go(self.number.came if left == "number" else BACK.get(left, "home"))
            kinds = list(items.BAG)
            self.at = {"weapon": self.who, "power": len(weapons.KINDS[self.who]), "worn": self.who, "piece": self.place,
                       "kind": kinds.index(self.kind) if self.kind in kinds else 0, "edit": 2,
                       "gear": 1, "items": 2, "affection": 5, "cooking": 6, "titles": 7, "title": self.who + 1,
                       "levels": 8, "techs": 9, "tech": self.who + 1, "mystic": 10, "ex": 10, "extras": 5, "outfits": 1}.get(left, 0)
            if left == "number":
                self.at = self.came_from
            self.draw()

    def lost(self):
        """Whether the save that is open here is gone. If so, this press only shows the list of saves."""
        page = self.page
        self.rows()
        if page != self.page:
            self.draw()
        return page != self.page

    def act(self):
        if self.lost():
            return
        row = self.rows()[1][self.at]
        if not row.act:
            return
        self.message = ""
        if self.game and (self.page in ("display", "textures", "controls", "bonuses", "cheats", "slot", "number") or BACK.get(self.page, "home") != "home"):
            self.message = "Close the game first. It would overwrite your changes."
        else:
            self.attempt(row.act, None)
        self.draw()

    @property
    def japanese_discs(self):
        chosen = [self.settings.core.get("Core", key) for key in ("SymphoniaJapaneseDisc", "SymphoniaJapaneseDisc2")]
        return [disc for disc in chosen if disc]

    @property
    def japanese_found(self):
        """The chosen discs that are still there, by number."""
        found = {}
        for disc in self.japanese_discs:
            try:
                found.setdefault(check_japanese(disc), disc)
            except (DiscError, OSError):
                pass
        return found

    def set_japanese(self, found):
        """Remembers these discs, and looks for a missing one next to the other."""
        for folder in {Path(disc).parent for disc in found.values()} if len(found) == 1 else ():
            for file in sorted(folder.iterdir()):
                if file.suffix.lower() in (".iso", ".gcm", ".ciso", ".rvz", ".wia"):
                    try:
                        found.setdefault(check_japanese(file), str(file))
                    except (DiscError, OSError):
                        pass
        discs = [found[number] for number in sorted(found)] + [""]
        self.settings.core.set("Core", "SymphoniaJapaneseDisc", discs[0])
        self.settings.core.set("Core", "SymphoniaJapaneseDisc2", discs[1])
        return found

    VOICES = ["Off", "Skits", "Skits and battles", "Skits, battles, story"]
    VOICE_KEYS = ["SymphoniaJapaneseSkits", "SymphoniaJapaneseBattles", "SymphoniaJapaneseScenes"]

    @property
    def voices(self):
        where = 0
        while where < len(self.VOICE_KEYS) and self.settings.switch(self.VOICE_KEYS[where], False):
            where += 1
        return where

    def set_voices(self, where):
        for i, key in enumerate(self.VOICE_KEYS):
            self.settings.set_switch(key, where > i)
        self.message = ""
        if where == len(self.VOICE_KEYS):
            found = self.set_japanese(self.japanese_found)
            if len(found) == 1:
                missing = 3 - next(iter(found))
                self.message = f"Story scenes on disc {missing} stay English until you also choose Japanese disc {missing}."

    def switch_voices(self):
        if self.game:
            self.message = "Close the game first. It would overwrite your changes."
        elif self.japanese_found:
            self.set_voices((self.voices + 1) % len(self.VOICES))
        elif self.voices:
            self.set_voices(0)
        else:
            self.choose_japanese()

    def choose_japanese(self):
        if self.game:
            self.message = "Close the game first. It would overwrite your changes."
            return
        path = filedialog.askopenfilename(parent=self.root, title="Choose a disc of the Japanese version",
                                          filetypes=[("GameCube disc", "*.iso *.gcm *.ciso *.rvz *.wia"), ("All files", "*")])
        if path:
            self.take_japanese(path)

    def take_japanese(self, path):
        try:
            number = check_japanese(path)
        except (DiscError, OSError) as problem:
            self.message = str(problem)
            return
        self.set_japanese(self.japanese_found | {number: str(Path(path).resolve())})
        self.set_voices(max(self.voices, 1))
        self.message = self.message or "Ready. You hear the voices the next time you play."

    def switch_extras(self):
        if self.game:
            self.message = "Close the game first. It would overwrite your changes."
        elif self.extra_scenes or extras.usable(self.extras_file):
            self.settings.set_switch("SymphoniaExtraStories", not self.extra_scenes)
            self.message = ""
        else:
            self.choose_steam(lambda: self.settings.set_switch("SymphoniaExtraStories", True))

    def choose_steam(self, then=None):
        """Makes the file with the scenes, outfits and artes, and then does what it was made for. Steam's folder is found by itself if it is in one of Steam's libraries."""
        if self.game or self.build:
            self.message = "Close the game first." if self.game else "Wait until the build is done, or stop it."
            return
        if not (self.work / "game/disc1/files").is_dir():
            self.message = "Build the game first."
            return
        folder = extras.find_steam()
        if not folder:
            folder = filedialog.askdirectory(parent=self.root, title="Choose Steam's folder of Tales of Symphonia", mustexist=True)
        if folder:
            self.take_steam(folder, then)

    def take_steam(self, folder, then=None):
        if not extras.is_steam(folder):
            self.message = "This isn't the folder of Tales of Symphonia from Steam."
            return
        if self.reading:
            return
        self.reading, self.message = True, "Reading the scenes, outfits and techs. This takes less than a minute."

        def finish(problem):
            self.reading = False
            if then and not problem:
                then()
            self.message = problem or "Ready. What you turn on is there the next time you play."

        def run():
            problem = ""
            try:
                extras.make(folder, self.work / "game/disc1/files", self.extras_file)
            except (extras.ExtraError, OSError) as reason:
                problem = str(reason)
            self.later.append(lambda: finish(problem))
        threading.Thread(target=run, daemon=True).start()

    def save_extras(self):
        path = filedialog.asksaveasfilename(parent=self.root, title="Save the Steam extras for a handheld", initialfile=extras.NAME,
                                            defaultextension=".dat", filetypes=[("Extra story scenes", "*.dat")])
        if path and Path(path).resolve() != self.extras_file.resolve():
            shutil.copyfile(self.extras_file, path)
            self.message = "Saved. Choose it in the app on your handheld, under Discs."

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
        if self.reading:
            self.message = "Wait until the scenes are read."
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
            if any("native=0 " in line for line in game.tail):  # closed before it ran anything, which isn't an error to the runtime
                other = "Vulkan" if self.settings.opengl else "OpenGL"
                self.message = f"The game couldn't start. Under Display, set Graphics to {other} and try again."
            else:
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
        self.slot, self.kept = slot, False
        self.go("slot")

    def attempt(self, what, done):
        """Does something with saves, and says how it went."""
        try:
            what()
            if done is not None:
                self.message = done
        except (saves.SaveError, ValueError) as problem:
            self.message = str(problem)
        except OSError as problem:
            self.message = f"That didn't work: {problem.strerror or problem}."

    def save_data(self):
        now = saves.slots(self.work / "user").get(self.slot)
        if not now:
            raise saves.SaveError(f"There is no save in slot {self.slot} anymore.")
        return now.path.read_bytes()

    def change(self, what, done):
        """Changes the open save. Only the first change of a visit makes an older version, so that a dozen don't push out the rest."""
        def write():
            old = self.save_data()
            new = what(old)
            if new != old:
                saves.put(self.work / "user", self.slot, new, keep=not self.kept)
                self.kept = True
        self.attempt(write, done)

    def open_person(self, who):
        self.who = who
        self.go("weapon")
        self.at = max(weapons.weapon(self.save_data(), who) - weapons.KINDS[who][0], 0)

    def open_gear(self, who):
        self.who = who
        self.go("worn")

    def open_techs(self, who):
        self.who = who
        self.go("tech")

    def open_titles(self, who):
        self.who = who
        self.go("title")
        now = items.title(self.save_data(), who)
        self.at = next((i for i, number in enumerate(items.TITLES[who]) if number == now), 0)
        self.draw()

    def open_place(self, place):
        self.place = place
        self.go("piece")
        now = items.worn(self.save_data(), self.who, place)
        self.at = next((i for i, gear in enumerate(items.choices(self.who, place), 1) if gear.item == now), 0)

    def open_kind(self, kind):
        self.kind = kind
        self.go("kind")

    def open_number(self, number):
        self.number, self.came_from = number, self.at
        self.go("number")

    def type_number(self):
        number = self.number
        value = simpledialog.askinteger(number.title, f"From {number.least} to {number.most:,}:", parent=self.root, minvalue=number.least, maxvalue=number.most,
                                        initialvalue=max(number.least, number.read(self.save_data())))
        if value is not None:
            self.change(lambda data: number.write(data, value), f"{number.title}: {value:,}.")

    def type_power(self):
        value = simpledialog.askinteger("Fell Arm power", "Power, from 0 to 5,000:", parent=self.root, minvalue=0, maxvalue=weapons.MOST_POWER,
                                        initialvalue=weapons.power(self.save_data(), self.who))
        if value is not None:
            self.change(lambda data: weapons.set_power(data, self.who, value), f"{weapons.PEOPLE[self.who]}'s Fell Arms now have {value:,} power.")

    def import_save(self):
        path = filedialog.askopenfilename(parent=self.root, title=f"Choose a save for slot {self.slot}",
                                          filetypes=[("GameCube save", "*.gci"), ("All files", "*")])
        if path:
            self.attempt(lambda: saves.put(self.work / "user", self.slot, saves.load(path)), f"Imported into slot {self.slot}.")
            self.kept = False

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
            self.message = "F5 quick saves, F9 goes back there, Space is fast forward."
        if event.keysym in ("Escape", "space"):
            self.back()
        elif name:
            self.assign(key=name)

    def command(self, what):
        if self.lost():
            return
        count = len(self.rows()[1])
        paged = count > self.columns * LONGEST
        side = LONGEST if paged else -(-count // self.columns)
        if what == "act":
            self.act()
        elif what == "back":
            self.back()
        elif what in ("up", "down"):
            self.at, self.message = (self.at + (1 if what == "down" else -1)) % count, ""
            self.draw()
        elif what in ("left", "right") and paged:
            place = self.at + (side if what == "right" else -side)
            self.at, self.message = place if 0 <= place < count else count - 1 if place >= count and self.at // side < (count - 1) // side else self.at, ""
            self.draw()
        elif what in ("left", "right") and self.columns > 1:
            column = (self.at // side + (1 if what == "right" else -1)) % self.columns
            self.at, self.message = min(column * side + self.at % side, count - 1), ""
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
        return next((self.first + i for i, (x0, y0, x1, y1) in enumerate(self.spots) if x0 <= event.x < x1 and y0 <= event.y < y1), None)

    def hover(self, event):
        i = self.spot(event)
        if i is not None and i != self.at and self.waiting is None:
            self.at, self.message = i, ""
            self.draw()

    def wheel(self, event):
        """Turns the page of a long list."""
        whole, count = self.columns * LONGEST, len(self.rows()[1])
        place = self.first + (-whole if event.delta > 0 else whole)
        if self.waiting is None and count > whole and 0 <= place < count:
            self.at, self.message = place, ""
            self.draw()

    def click(self, event):
        i = self.spot(event)
        if i is not None and self.waiting is None:
            self.at = i
            self.act()
        elif self.page != "home" and event.y < 90:
            whole, count = self.columns * LONGEST, len(self.rows()[1])
            if count > whole and event.x > 1000:
                self.at = self.first + whole if self.first + whole < count else 0
                self.draw()
            else:
                self.back()

    # Drawing

    @property
    def columns(self):
        return {"home": 2, "controls": 2, "weapon": 2, "piece": 2, "kind": 2}.get(self.page, 1)

    def draw(self):
        if self.closed:
            return
        self.canvas.delete("all")
        title, rows = self.rows()
        self.at = min(self.at, len(rows) - 1)
        whole = self.columns * LONGEST
        pages = -(-len(rows) // whole)
        self.first = self.at // whole * whole  # of the entries on this page of a long list
        per_column = LONGEST if pages > 1 else -(-len(rows) // self.columns)
        pitch = min(44, 500 // per_column)
        home = self.page == "home"
        if home:
            self.look.home()
            left, top, right, bottom = 40, 416, 580, 696  # with room for a hint of two lines below the entries
        else:
            self.look.sky()
            self.look.text(50, 50, title, size="title")
            if self.page == "controls" and self.pad.device:
                self.look.text(1240, 50, self.look.shortened(self.pad.name, 700), "gold", right=True)
            if pages > 1:
                self.look.text(1240, 50, f"Page {self.first // whole + 1} of {pages}", "gold", right=True)
            left, top, right, bottom = 40, 96, 1240, 604
        self.look.window(left, top, right, bottom)
        wide = (right - left) / self.columns
        symbols = self.symbols
        self.spots = []
        for i, row in enumerate(rows[self.first:self.first + whole]):
            x, y = left + 46 + i // per_column * wide, top + 32 + i % per_column * pitch
            self.spots.append((x - 40, y - pitch // 2, x + wide - 50, y + pitch // 2))
            if self.first + i == self.at:
                self.look.cursor(x, y, wide * 0.4)
            self.look.text(x, y, row.label, "white" if row.act else "grey")
            ends = self.look.button(x + wide * 0.44, y, row.pad, symbols) if row.pad else 0
            if row.value:
                end = wide - (62 if row.pad else 80)
                poster = self.look.poster if self.page == "discs" else None
                if poster and y + 24 > bottom - 20 - poster.height():
                    end -= poster.width() + 20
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
                self.look.text(left + 46, 400, f"{self.step}...", "gold")
                self.look.bar(left + 46, 440, right - 300, self.share)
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
