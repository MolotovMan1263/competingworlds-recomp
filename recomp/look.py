# SPDX-License-Identifier: GPL-3.0-or-later
"""The launcher's pictures and lettering. Uses art from the owner's disc once the game is built, plain art before."""
import random
import shutil
import subprocess
import tempfile
import tkinter as tk
import tkinter.font
from pathlib import Path

from . import assets, glyphs, hdpack, textures

WIDTH, HEIGHT = 1280, 720
INK = {"white": (240, 236, 224), "gold": (240, 176, 100), "teal": (110, 226, 206), "grey": (130, 134, 160), "red": (240, 120, 110)}
SIZES = {"text": 1.3, "title": 2.2}
CELL = 26
HD = "hd"  # the folder for lettering from a texture pack
POSTER = (0x38280, 5, 401, 319, 109, 153)  # texture list and number in the map, then the part of it
PLAIN_FONT = "Segoe UI Semibold"


def color(rgb):
    return "#%02x%02x%02x" % tuple(rgb)


def scaled(w, h, rgba, factor, ink):
    """Enlarges the letters smoothly and colours them."""
    W, H = round(w * factor), round(h * factor)
    out = bytearray(W * H * 4)
    for y in range(H):
        fy = min(max((y + 0.5) / factor - 0.5, 0), h - 1.001)
        y0, ty = int(fy), fy - int(fy)
        for x in range(W):
            fx = min(max((x + 0.5) / factor - 0.5, 0), w - 1.001)
            x0, tx = int(fx), fx - int(fx)
            alpha = light = 0.0
            at = (y0 * w + x0) * 4
            for step, share in ((0, (1 - tx) * (1 - ty)), (4, tx * (1 - ty)), (w * 4, (1 - tx) * ty), (w * 4 + 4, tx * ty)):
                a = rgba[at + step + 3] * share
                alpha += a
                light += rgba[at + step] * a
            if alpha > 1:
                light = min(1.0, light / alpha / 214)
                q = (y * W + x) * 4
                out[q:q + 4] = bytes((int(ink[0] * light), int(ink[1] * light), int(ink[2] * light), int(alpha)))
    return W, H, bytes(out)


def backdrop(w, h, rgba):
    """The part of the title picture between its black bars, enlarged to the window."""
    wide = w * 94 // 100
    tall = wide * HEIGHT / WIDTH
    out = bytearray(WIDTH * HEIGHT * 4)
    columns = []
    for x in range(WIDTH):
        fx = (w - wide) / 2 + x * wide / WIDTH
        columns.append((int(fx) * 4, fx - int(fx)))
    for y in range(HEIGHT):
        fy = (h - tall) / 2 + y * tall / HEIGHT
        ty = fy - int(fy)
        upper, lower = (rgba[(int(fy) + i) * w * 4:(int(fy) + i + 1) * w * 4] for i in (0, 1))
        line = [a + (b - a) * ty for a, b in zip(upper, lower)]
        q = y * WIDTH * 4
        for at, tx in columns:
            out[q] = int(line[at] + (line[at + 4] - line[at]) * tx)
            out[q + 1] = int(line[at + 1] + (line[at + 5] - line[at + 1]) * tx)
            out[q + 2] = int(line[at + 2] + (line[at + 6] - line[at + 2]) * tx)
            out[q + 3] = 255
            q += 4
    return WIDTH, HEIGHT, bytes(out)


def poster(game):
    """The wanted poster in the desert town. That map is packed, so this needs Windows' expand, or cabextract."""
    packed = Path(game).resolve() / "files/MAP/tri_t00.bin"
    with tempfile.TemporaryDirectory() as place:
        expand = shutil.which("expand", path=r"C:\Windows\System32")
        command = [expand, "-F:*", str(packed), place] if expand else ["cabextract", "-q", "-d", place, str(packed)]
        subprocess.run(command, check=True, capture_output=True, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        data = next(Path(place).iterdir()).read_bytes()
    w, _, rgba = textures.tpl(data, POSTER[0], POSTER[1])
    x, y, wide, tall = POSTER[2:]
    return wide, tall, b"".join(rgba[((y + i) * w + x) * 4:((y + i) * w + x + wide) * 4] for i in range(tall))


def enlarged(w, h, rgba, factor):
    """Smoothly enlarges a picture without see-through parts."""
    W, H = w * factor, h * factor
    out = bytearray()
    for y in range(H):
        fy = min(max((y + 0.5) / factor - 0.5, 0), h - 1.001)
        y0, ty = int(fy), fy - int(fy)
        for x in range(W):
            fx = min(max((x + 0.5) / factor - 0.5, 0), w - 1.001)
            x0, tx = int(fx), fx - int(fx)
            at = (y0 * w + x0) * 4
            for c in (at, at + 1, at + 2):
                top = rgba[c] + (rgba[c + 4] - rgba[c]) * tx
                low = rgba[c + w * 4] + (rgba[c + w * 4 + 4] - rgba[c + w * 4]) * tx
                out.append(int(top + (low - top) * ty))
            out.append(255)
    return W, H, bytes(out)


def make(game, folder):
    """Makes the launcher's art from the extracted disc. Takes some seconds, once."""
    folder = Path(folder)
    assets.build(str(game), str(folder), menus=True)
    title = (Path(game) / "files/title.tpl").read_bytes()
    textures.png(str(folder / "backdrop.png"), *backdrop(*textures.tpl(title, 0, assets.TITLE["title"])))
    try:
        picture = poster(game)
        textures.png(str(folder / "wanted.png"), *enlarged(*picture, 2))
        w, _, rgba = picture  # the window's icon is the face
        textures.png(str(folder / "icon.png"), 96, 96, b"".join(rgba[((26 + i) * w + 7) * 4:((26 + i) * w + 103) * 4] for i in range(96)))
    except (OSError, subprocess.SubprocessError):
        pass  # it's only a joke
    lettering(folder, *assets.font((Path(game) / "files" / assets.FONT).read_bytes()))


def make_hd(game, folder, pack):
    """Makes the lettering again from the font in a texture pack. Characters that the pack lacks stay as on the disc."""
    folder = Path(folder) / HD
    shutil.rmtree(folder, ignore_errors=True)
    letters = hdpack.font(pack)
    if not letters:
        return
    w, h, rgba = assets.font((Path(game) / "files" / assets.FONT).read_bytes())
    rows = []
    for y in range(h):
        row = b"".join(rgba[at:at + 4] * 2 for at in range(y * w * 4, (y + 1) * w * 4, 4))
        rows += [row, row]
    sheet = bytearray(b"".join(rows))
    for letter, pixels in letters.items():
        cell = ord(letter) - 32
        for y in range(48):
            at = ((cell // 16 * CELL * 2 + 2 + y) * w * 2 + cell % 16 * CELL * 2 + 2) * 4
            sheet[at:at + 192] = pixels[y * 192:(y + 1) * 192]
    folder.mkdir(parents=True)
    lettering(folder, w * 2, h * 2, bytes(sheet), 2)


def lettering(folder, w, h, rgba, scale=1):
    for size, factor in SIZES.items():
        for name, ink in INK.items():
            if size == "text" or name == "white":
                textures.png(str(folder / f"letters_{size}_{name}.png"), *scaled(w, h, rgba, factor / scale, ink))
    edges, wide = [], CELL * scale
    for cell in range(96):
        left, top = cell % 16 * wide, cell // 16 * wide
        used = [x for x in range(wide) if any(rgba[((top + y) * w + left + x) * 4 + 3] > 96 for y in range(wide))]
        edges.append(f"{used[0] / scale:g} {(used[-1] - used[0] + 1) / scale:g}" if used else "0 0")
    (folder / "letters.txt").write_text("\n".join(edges), newline="\n")  # last, as the sign that all is there


class Look:
    def __init__(self, canvas, folder, hd=False):
        self.canvas = canvas
        self.folder = Path(folder)
        self.glyphs = {}
        self.pictures = {}
        letters = self.folder / "letters.txt"
        self.disc = letters.exists()
        self.lettering = ""
        if hd and self.disc and (self.folder / HD / "letters.txt").exists():
            self.lettering, letters = f"{HD}/", self.folder / HD / "letters.txt"
        self.edges = [tuple(map(float, line.split())) for line in letters.read_text().splitlines()] if self.disc else []
        self.plain = {size: tkinter.font.Font(root=canvas, family=PLAIN_FONT, size=points) for size, points in (("text", 14), ("title", 28), ("button", 10))}

    def picture(self, name):
        if name not in self.pictures:
            self.pictures[name] = tk.PhotoImage(master=self.canvas, file=self.folder / f"{name}.png")
        return self.pictures[name]

    def _glyph(self, char, size, ink):
        key = char, size, ink
        if key not in self.glyphs:
            cell, f = ord(char) - 32, SIZES[size]
            start, wide = self.edges[cell]
            sheet = self.picture(f"{self.lettering}letters_{size}_{ink}")
            x, y = (cell % 16 * CELL + start) * f, cell // 16 * CELL * f
            image = tk.PhotoImage(master=self.canvas)
            self.canvas.tk.call(image, "copy", sheet, "-from", int(x), int(y), int(x + wide * f + 1), int(y + CELL * f), "-to", 0, 0)
            self.glyphs[key] = image
        return self.glyphs[key]

    def _has(self, char):
        return 32 < ord(char) < 128 and self.edges[ord(char) - 32][1] > 0

    def width(self, text, size="text"):
        if not self.disc:
            return self.plain[size].measure(text)
        f = SIZES[size]
        return sum((self.edges[ord(c) - 32][1] + 0.5) * f if self._has(c) else 8 * f if c == " " else 12 * f for c in text)

    def text(self, x, y, text, ink="white", size="text", right=False, room=None):
        """y is the middle of the line. With room, long text is wrapped to two lines."""
        if room and self.width(text, size) > room:
            lines = self.wrapped(text, room, size)
            for i, line in enumerate(lines):
                self.text(x, y + (i - (len(lines) - 1) / 2) * 32, line, ink, size)
            return
        if not self.disc:
            self.canvas.create_text(x, y, text=text, fill=color(INK[ink]), anchor="e" if right else "w", font=self.plain[size])
            return
        at = x - self.width(text, size) if right else x
        for char in text:
            if self._has(char):
                self.canvas.create_image(round(at), y, image=self._glyph(char, size, ink), anchor="w")
            elif char != " ":
                self.canvas.create_text(at, y, text=char, fill=color(INK[ink]), anchor="w", font=(PLAIN_FONT, 14))
            at += self.width(char, size)

    def button(self, x, y, name, kind):
        """A gamepad button, by the runtime's name for it. Returns where it ends."""
        key = f"button {kind} {name}"
        if key not in self.pictures:
            png, wide, text, ink = glyphs.draw(name, kind, self.plain["button"].measure)
            self.pictures[key] = tk.PhotoImage(master=self.canvas, data=png), wide, text, ink
        image, wide, text, ink = self.pictures[key]
        self.canvas.create_image(x, y, image=image, anchor="w")
        if text:
            self.canvas.create_text(x + wide / 2, y, text=text, fill=ink, font=self.plain["button"])
        return x + wide

    def shortened(self, text, room, size="text"):
        """Leaves out the middle of text that is too long, so that both ends of a file name stay."""
        short, keep = text, len(text)
        while keep > 2 and self.width(short, size) > room:
            keep -= 1
            short = f"{text[:(keep + 1) // 2]}...{text[len(text) - keep // 2:]}"
        return short

    def wrapped(self, text, room, size="text", most=2):
        lines, words = [""], text.split(" ")
        for i, word in enumerate(words):
            longer = f"{lines[-1]} {word}".strip()
            if not lines[-1] or self.width(longer, size) <= room:
                lines[-1] = longer
            elif len(lines) < most:
                lines.append(word)
            else:
                lines[-1] = " ".join([lines[-1], *words[i:]])
                break
        return [self.shortened(line, room, size) for line in lines]

    @property
    def poster(self):
        return self.picture("wanted") if self.disc and (self.folder / "wanted.png").exists() else None

    @property
    def icon(self):
        if self.disc and (self.folder / "icon.png").exists():
            return self.picture("icon")
        image = tk.PhotoImage(master=self.canvas, width=64, height=64)  # two worlds
        for x, y, r, ink in ((25, 38, 22, "#7fd0c0"), (47, 19, 14, "#f0b98a")):
            for i in range(-r, r + 1):
                half = int((r * r - i * i) ** 0.5)
                if half:
                    image.put(ink, to=(x - half, y + i, x + half, y + i + 1))
        self.pictures["plain icon"] = image
        return image

    def sky(self):
        for i in range(24):
            shade = [round(a + (b - a) * i / 23) for a, b in ((11, 34), (16, 40), (48, 86))]
            self.canvas.create_rectangle(0, i * 30, WIDTH, i * 30 + 31, fill=color(shade), outline="")
        stars = random.Random(7)
        for _ in range(170):
            x, y, r, light = stars.randrange(WIDTH), stars.randrange(HEIGHT), stars.choice((0.6, 0.8, 1.3)), stars.randrange(70, 200)
            self.canvas.create_oval(x - r, y - r, x + r, y + r, fill=color((light, light, light)), outline="")

    def home(self):
        if self.disc:
            self.canvas.create_image(WIDTH // 2, HEIGHT // 2, image=self.picture("backdrop"))
            self.canvas.create_image(40, 40, image=self.picture("logo"), anchor="nw")
            return
        self.sky()
        for x, y, r, light, dark in ((810, 420, 200, (127, 208, 192), (20, 80, 79)), (1100, 320, 145, (240, 185, 138), (106, 47, 74))):
            for i in range(40):
                t = i / 39
                s, off = r * (1 - t * 0.95), r * 0.35 * t
                self.canvas.create_oval(x - s - off, y - s - off, x + s - off, y + s - off, outline="",
                                        fill=color(round(d + (l - d) * t) for l, d in zip(light, dark)))
        self.canvas.create_text(70, 120, text="Competing Worlds", fill="#fbf0d8", anchor="w", font=("Georgia", 54, "bold"))
        self.canvas.create_text(74, 190, text="An unofficial recompilation. Bring your own discs.", fill="#f0b064", anchor="w",
                                font=("Segoe UI", 16))

    def window(self, x0, y0, x1, y1):
        self.canvas.create_rectangle(x0, y0, x1, y1, fill="#1a2150", outline="#14183a", width=5)
        self.canvas.create_rectangle(x0, y0, x1, y1, outline="#cdbf96", width=2)
        if self.disc:
            for name, x, y, anchor in (("tl", x0, y0, "nw"), ("tr", x1, y0, "ne"), ("bl", x0, y1, "sw"), ("br", x1, y1, "se")):
                dx, dy = (-3 if "w" in anchor else 3), (-3 if "n" in anchor else 3)
                self.canvas.create_image(x + dx, y + dy, image=self.picture(f"corner_{name}"), anchor=anchor)

    def cursor(self, x, y, width):
        end = x + width
        self.canvas.create_polygon(x, y - 8, end - 50, y - 8, end, y, end - 50, y + 8, x, y + 8, fill="#3d52a0", outline="")
        if self.disc:
            self.canvas.create_image(x - 6, y, image=self.picture("cursor"), anchor="e")
        else:
            self.canvas.create_polygon(x - 28, y - 9, x - 8, y, x - 28, y + 9, x - 22, y, fill="#f0b064", outline="")

    def bar(self, x0, y, x1, share):
        self.canvas.create_rectangle(x0, y - 7, x1, y + 7, fill="#0c1030", outline="#cdbf96")
        for i in range(round((x1 - x0) * share / 8)):
            left = x0 + i * 8 + 1
            self.canvas.create_rectangle(left, y - 6, min(left + 8, x1), y + 6, outline="",
                                         fill=color((235, round(60 + 160 * i * 8 / (x1 - x0)), 40)))
