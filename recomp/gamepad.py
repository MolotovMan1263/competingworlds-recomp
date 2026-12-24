# SPDX-License-Identifier: GPL-3.0-or-later
"""Reads gamepads on Windows, with the names the runtime uses for their inputs: Xbox-style ones here, all others, such as
PlayStation and Switch controllers, through the runtime, which knows them. The one that was used last counts.
"""
import ctypes
import subprocess
import threading
import time

BUTTONS = {0x1000: "Button A", 0x2000: "Button B", 0x4000: "Button X", 0x8000: "Button Y", 0x0001: "Pad N", 0x0002: "Pad S",
           0x0004: "Pad W", 0x0008: "Pad E", 0x0010: "Start", 0x0020: "Back", 0x0100: "Shoulder L", 0x0200: "Shoulder R",
           0x0040: "Thumb L", 0x0080: "Thumb R"}


class State(ctypes.Structure):
    _fields_ = [("packet", ctypes.c_uint32), ("buttons", ctypes.c_uint16), ("lt", ctypes.c_uint8), ("rt", ctypes.c_uint8),
                ("lx", ctypes.c_int16), ("ly", ctypes.c_int16), ("rx", ctypes.c_int16), ("ry", ctypes.c_int16)]


class Gamepad:
    def __init__(self):
        self.device, self.kind = "", "xbox"  # the runtime's name for the one in use, or empty
        self.others = {}  # {device: (kind, held)}
        self.process = None
        self.missing = {}  # when to look again for an Xbox controller that wasn't there, because looking is slow
        try:
            self.read = ctypes.WinDLL("xinput1_4").XInputGetState
        except (AttributeError, OSError):  # not Windows
            self.read = None

    @property
    def name(self):
        return "Xbox controller" if self.device.startswith("XInput/") else self.device.split("/", 2)[-1]

    def start(self, runtime):
        """Also looks for other than Xbox controllers from now on. Not while the game runs or the runtime is being built."""
        if self.process or not self.read or not runtime.exists():
            return
        try:
            self.process = subprocess.Popen([str(runtime), "--gamepads"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                            text=True, encoding="utf-8", errors="replace", creationflags=subprocess.CREATE_NO_WINDOW)
        except OSError:
            return
        threading.Thread(target=self._listen, args=(self.process,), daemon=True).start()

    def _listen(self, process):
        for line in process.stdout:
            what, *pads = line.rstrip("\r\n").split("\t")
            if what == "pads" and process is self.process:
                found = {}
                for pad in pads:
                    device, kind, held = pad.rsplit("|", 2)
                    found[device] = kind, {name for name in held.split(",") if name}
                self.others = found

    def stop(self):
        process, self.process, self.others = self.process, None, {}
        if process:
            try:
                process.stdin.close()  # it ends by itself then
                process.wait(1)
            except (OSError, subprocess.TimeoutExpired):
                process.kill()

    def _xbox(self, number):
        state = State()
        if not self.read or time.monotonic() < self.missing.get(number, 0):
            return None
        if self.read(number, ctypes.byref(state)):
            self.missing[number] = time.monotonic() + 2
            return None
        held = {name for bit, name in BUTTONS.items() if state.buttons & bit}
        held |= {f"Trigger {side}" for side, value in (("L", state.lt), ("R", state.rt)) if value > 120}
        for name, value in (("Left X", state.lx), ("Left Y", state.ly), ("Right X", state.rx), ("Right Y", state.ry)):
            if abs(value) > 20000:
                held.add(name + ("+" if value > 0 else "-"))
        return held

    def pressed(self):
        """The names of everything that is held now."""
        pads = {f"XInput/{n}/Gamepad": ("xbox", held) for n in range(4) if (held := self._xbox(n)) is not None}
        pads |= self.others
        if not pads.get(self.device, ("", set()))[1]:  # nothing held on the current one: another one can take over
            self.device = next((device for device, (_, held) in pads.items() if held),
                               self.device if self.device in pads else next(iter(pads), ""))
        kind, held = pads.get(self.device, (self.kind, set()))
        self.kind = kind
        return set(held)
