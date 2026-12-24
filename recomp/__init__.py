# SPDX-License-Identifier: GPL-3.0-or-later
"""Where things are. In the Windows download, this code is in app/, next to the tools and the finished runtime."""
import json
import os
from pathlib import Path

KIT = Path(__file__).resolve().parents[2]
if not (KIT / "tools/module/version.txt").exists():
    KIT = None


def read_state(file):
    """What was done and chosen before. A damaged file only means starting over with that."""
    try:
        state = json.loads(Path(file).read_text())
        return state if isinstance(state, dict) else {}
    except (OSError, ValueError):
        return {}


def write_state(file, state):
    part = Path(file).with_suffix(".part")
    part.write_text(json.dumps(state, indent=1))
    part.replace(file)


def default_work():
    if KIT:  # stays the same when a new version is unpacked somewhere else
        return str(Path(os.environ["LOCALAPPDATA"], "CompetingWorlds"))
    return "C:/tw" if os.name == "nt" else str(Path.home() / "competingworlds")

VERSION, VERSION_CODE = "0.4.0", 5  # shown in the launchers; raise both for each release
