# SPDX-License-Identifier: GPL-3.0-or-later
"""Where things are. In the Windows download, this code is in app/, next to the tools and the finished runtime."""
import os
from pathlib import Path

KIT = Path(__file__).resolve().parents[2]
if not (KIT / "tools/module/version.txt").exists():
    KIT = None


def default_work():
    if KIT:  # stays the same when a new version is unpacked somewhere else
        return str(Path(os.environ["LOCALAPPDATA"], "CompetingWorlds"))
    return "C:/tw" if os.name == "nt" else str(Path.home() / "competingworlds")

VERSION, VERSION_CODE = "0.3.0", 3  # shown in the launchers; raise both for each release
