# SPDX-License-Identifier: GPL-3.0-or-later
"""Reads and changes the PC version's settings files, which belong to the runtime. Everything else in them is kept."""
import re
import shutil
from pathlib import Path

SHAPES = "4:3", "16:9", "Whole window"
RESOLUTIONS = [("640x528", "Original"), ("1280x720", "2x (720p)"), ("1920x1080", "3x (1080p)"),
               ("2560x1440", "4x (1440p)"), ("3840x2160", "6x (4K)")]

# Values from Core/Symphonia.h
TENSION, COMBO, HALF, DOUBLE, TEN, GRADE, ITEMS = 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x10000
EXP = [(0, "Normal"), (DOUBLE, "2x"), (TEN | HALF, "5x"), (TEN, "10x"), (HALF, "Half")]
EXP_MASK = HALF | DOUBLE | TEN
CHEAT_HP, CHEAT_TP, FAST_UNISON, FEW, MANY, SAVE_ANYWHERE, UNISON = 0x01, 0x02, 0x04, 0x10, 0x20, 0x40, 0x80
ENEMIES = [(0, "Normal"), (FEW, "Fewer"), (MANY, "More")]

SECOND_ARTES = "2nd artes"  # not on a real pad: see Core/SymphoniaArtes.h
# Name in the launcher, and the inputs of the emulated controller it sets
CONTROLS = [("A", ["Buttons/A"]), ("B", ["Buttons/B"]), ("X", ["Buttons/X"]), ("Y", ["Buttons/Y"]), ("Z", ["Buttons/Z"]),
            (SECOND_ARTES, ["Buttons/Artes"]),
            ("L", ["Triggers/L", "Triggers/L-Analog"]), ("R", ["Triggers/R", "Triggers/R-Analog"]), ("Start", ["Buttons/Start"]),
            *[(f"Stick {d.lower()}", [f"Main Stick/{d}"]) for d in ("Up", "Down", "Left", "Right")],
            *[(f"C-stick {d.lower()}", [f"C-Stick/{d}"]) for d in ("Up", "Down", "Left", "Right")],
            *[(f"D-pad {d.lower()}", [f"D-Pad/{d}"]) for d in ("Up", "Down", "Left", "Right")]]
KEYBOARD = "DInput/0/Keyboard Mouse:"


class Ini:
    def __init__(self, path):
        self.path = Path(path)
        self.lines = self.path.read_text(encoding="utf-8-sig").splitlines() if self.path.exists() else []

    def _find(self, section, key):
        """(line of the key or None, line after the section's last one or None)"""
        inside, end = False, None
        for i, line in enumerate(self.lines):
            if line.strip().startswith("["):
                inside = line.strip() == f"[{section}]"
            elif inside and line.split("=")[0].strip() == key:
                return i, None
            if inside and line.strip():
                end = i + 1
        return None, end

    def get(self, section, key, default=""):
        at, _ = self._find(section, key)
        return default if at is None else self.lines[at].split("=", 1)[1].strip()

    def set(self, section, key, value, space=" "):
        at, end = self._find(section, key)
        line = f"{key}{space}={space}{value}"
        if at is not None:
            self.lines[at] = line
        elif end is not None:
            self.lines.insert(end, line)
        else:
            self.lines += [f"[{section}]", line]
        self.path.parent.mkdir(parents=True, exist_ok=True)
        part = self.path.with_suffix(".part")
        part.write_text("\n".join(self.lines) + "\n", encoding="utf-8", newline="\n")
        part.replace(self.path)


def prepare(user, defaults):
    """Copies the default settings for the files that don't exist yet."""
    for file in Path(defaults).glob("*.ini"):
        target = Path(user, "Config", file.name)
        if not target.exists():
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(file, target)


class Settings:
    def __init__(self, user, defaults):
        self.user, self.defaults = Path(user), Path(defaults)
        prepare(user, defaults)
        self.load()
        self._add_second_artes()

    def load(self):
        self.core = Ini(self.user / "Config/Dolphin.ini")
        self.pad = Ini(self.user / "Config/GCPadNew.ini")
        self.video = Ini(self.user / "config.ini")
        self.graphics = Ini(self.user / "Config/GFX.ini")

    def _add_second_artes(self):
        """Settings from before 1.1.0 don't have this button. It gets its usual inputs, unless they have another job."""
        name = "Buttons/Artes"
        if not self.pad.get("GCPad1", name):
            usual = Ini(self.defaults / "GCPadNew.ini").get("GCPad1", name).split("|")
            free = [i for i in usual if not any(i in line for line in self.pad.lines)]
            if free:
                self.pad.set("GCPad1", name, "|".join(free))

    def switch(self, name, default):
        return self.core.get("Core", name, str(default)).lower() == "true"

    def set_switch(self, name, on):
        self.core.set("Core", name, str(bool(on)))

    @property
    def shape(self):  # place in SHAPES
        return 0 if not self.switch("SymphoniaWidescreen", True) else 2 if self.switch("SymphoniaFitScreen", False) else 1

    def set_shape(self, shape):
        self.set_switch("SymphoniaWidescreen", shape != 0)
        self.set_switch("SymphoniaFitScreen", shape == 2)

    def number(self, name, default):
        try:
            return int(self.core.get("Core", name, str(default)), 0)
        except ValueError:
            return default

    def set_number(self, name, value):
        self.core.set("Core", name, value)

    def set_video(self, key, value):
        # The runtime doesn't accept the file without a resolution.
        if not self.video.get("Video", "resolution"):
            self.video.set("Video", "resolution", self.resolution, "")
        self.video.set("Video", key, value, "")

    def graphics_switch(self, name):
        return self.graphics.get("Settings", name, "False").lower() == "true"

    def set_graphics_switch(self, name, on):
        self.graphics.set("Settings", name, str(bool(on)))

    @property
    def resolution(self):
        return self.video.get("Video", "resolution", "1920x1080")

    @property
    def opengl(self):
        """Whether the game is drawn with OpenGL instead of Vulkan, which is the runtime's default."""
        return self.video.get("Video", "backend").lower() in ("opengl", "ogl")

    @property
    def fullscreen(self):
        return self.video.get("Video", "fullscreen", "false") == "true"

    def control(self, inputs):
        """What triggers an input on the gamepad and on the keyboard."""
        parts = re.findall(r"`([^`]+)`", self.pad.get("GCPad1", inputs[0]))
        pad = [p for p in parts if not p.startswith(KEYBOARD)]
        keys = [p[len(KEYBOARD):] for p in parts if p.startswith(KEYBOARD)]
        return (pad or [""])[0], (keys or [""])[0]

    def set_control(self, inputs, pad=None, key=None):
        old_pad, old_key = self.control(inputs)
        pad, key = pad or old_pad, key or old_key
        text = "|".join([f"`{pad}`"] * bool(pad) + [f"`{KEYBOARD}{key}`"] * bool(key))
        for name in inputs:
            self.pad.set("GCPad1", name, text)

    def use_pad(self, device):
        """Sets which gamepad plays. One that was set by hand to something else stays."""
        now = self.pad.get("GCPad1", "Device")
        if device and device != now and now.startswith(("XInput/", "SDL/")):
            self.pad.set("GCPad1", "Device", device)

    def reset_controls(self):
        shutil.copyfile(self.defaults / "GCPadNew.ini", self.pad.path)
        self.load()
