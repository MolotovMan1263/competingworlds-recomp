# SPDX-License-Identifier: GPL-3.0-or-later
"""Looks through a finished download for anything that came from a disc or a save."""
import hashlib
import io
import re
import zipfile

# Discs, saves and the game's own kinds of files, what recompiling it makes, and the pictures of the private Android app.
GAME_FILES = re.compile(r"\.(iso|gcm|rvz|ciso|gcz|wbfs|dol|rel|gci|raw|sav|tpl|thp|dsp|adx|afs|bmd|cab|fst)$|(^|/)g?GQSE\w*_recomp|(^|/)libgGQSE"
                        r"|chunk_\d+_|assets/symphonia/|(^|/)(boot|bi2|fst|apploader)\.bin$|(^|/)StateSaves/", re.IGNORECASE)
SMALLEST = 64  # shorter files could be the same by accident


def contents(archive, inside=""):
    """Every file in it, also those in archives inside it."""
    with zipfile.ZipFile(archive) as z:
        for info in z.infolist():
            if info.is_dir():
                continue
            data = z.read(info)
            yield inside + info.filename, data
            if info.filename.lower().endswith((".zip", ".jar", ".apk")):
                yield from contents(io.BytesIO(data), f"{inside}{info.filename}/")


def find(archive, private=()):
    """Names of files that have no place in a download. private are folders whose files must not be in it either."""
    known = {}
    for folder in private:
        for path in folder.rglob("*"):
            if path.is_file() and path.stat().st_size >= SMALLEST:
                known.setdefault(path.stat().st_size, []).append(path)
    made = {}

    def digest(path):
        if path not in made:
            with open(path, "rb") as f:
                made[path] = hashlib.file_digest(f, "sha256").digest()
        return made[path]

    return [name for name, data in contents(archive)
            if GAME_FILES.search(name) or any(digest(path) == hashlib.sha256(data).digest() for path in known.get(len(data), ()))]
