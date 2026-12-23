# SPDX-License-Identifier: GPL-3.0-or-later
"""Reads the first Xbox-style gamepad on Windows, with the names the runtime uses for its inputs."""
import ctypes

BUTTONS = {0x1000: "Button A", 0x2000: "Button B", 0x4000: "Button X", 0x8000: "Button Y", 0x0001: "Pad N", 0x0002: "Pad S",
           0x0004: "Pad W", 0x0008: "Pad E", 0x0010: "Start", 0x0020: "Back", 0x0100: "Shoulder L", 0x0200: "Shoulder R",
           0x0040: "Thumb L", 0x0080: "Thumb R"}


class State(ctypes.Structure):
    _fields_ = [("packet", ctypes.c_uint32), ("buttons", ctypes.c_uint16), ("lt", ctypes.c_uint8), ("rt", ctypes.c_uint8),
                ("lx", ctypes.c_int16), ("ly", ctypes.c_int16), ("rx", ctypes.c_int16), ("ry", ctypes.c_int16)]


class Gamepad:
    def __init__(self):
        try:
            self.read = ctypes.WinDLL("xinput1_4").XInputGetState
        except (AttributeError, OSError):  # not Windows
            self.read = None

    def pressed(self):
        """The names of everything that is held now."""
        state = State()
        if not self.read or self.read(0, ctypes.byref(state)):
            return set()
        held = {name for bit, name in BUTTONS.items() if state.buttons & bit}
        held |= {f"Trigger {side}" for side, value in (("L", state.lt), ("R", state.rt)) if value > 120}
        for name, value in (("Left X", state.lx), ("Left Y", state.ly), ("Right X", state.rx), ("Right Y", state.ry)):
            if abs(value) > 20000:
                held.add(name + ("+" if value > 0 else "-"))
        return held
