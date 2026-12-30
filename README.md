# Competing Worlds

An unofficial way to play **your own copy** of *Tales of Symphonia* (GameCube, USA) as a recompiled
program on Windows and Android. It translates the game's code from your disc to C, compiles that for your
device, and runs it on a runtime based on Dolphin.

**This repository contains no part of the game.** No code, pictures, sound or text from it. You need both
of your own discs as ISO files. Please don't ask for ISOs, or for builds with the game in them.

Not affiliated with or endorsed by Bandai Namco or Nintendo. All names belong to their owners.

> **Status: 1.0.** A player has reported finishing the whole game on a PC. [What has been tested](#what-has-been-tested) lists what
> has been tried and on which devices.

## What it adds

- 16:9 widescreen, optional 60 fps overworld (30 in the original), higher resolution
- Ultra-widescreen (experimental): **Picture** set to "Whole window" on PC or "Whole screen" on Android fills any shape up to
  32:9. In some places the game's scenery ends beside the original picture, and the sides stay black. Movies stay 4:3
- 120 fps (beta) on Android devices with a 120 Hz screen and a Qualcomm chip that supports it: the graphics chip predicts a
  picture between every two. Off by default, in the pause menu under Display. Tested on an Odin 2 Portal
  and an AYN Thor
- Much shorter loading times, automatic change to disc 2. The game keeps running while slow storage, such as an SD card, is busy
- A launcher for PC with disc setup, display settings, button mapping, bonuses and cheats
- An Android launcher with its own art: saves with export and import, button mapping, save backups
- Optional Grade Shop bonuses from the start, cheats, fast forward, intro skip
- Quick save and quick load, anywhere in the game
- A save editor: weapons and the power of the Fell Arms, armor and accessories, items, Gald, Grade, affection, cooking, levels, techs, titles, mystic artes and EX Skills
- A second set of four artes for every character: hold LB (L1 on Android) and the artes button uses them. Hold it in the game's Tech
  menu to choose them
- Press Start to skip any movie, including the narration of a new game
- Use an HD texture pack that you downloaded
- Hear the Japanese voices in story scenes, battles and skits, which are silent in the USA version, if you also have the Japanese discs
- On dual-screen Android devices: a live map, party and enemy HP on the lower screen

On PC the settings are in the launcher, and you change them before you play. On Android they are also in the pause menu.

## Download

Both downloads are under [Releases](../../releases). Neither contains anything from the game.

**Windows:** unpack the zip and start `CompetingWorlds.exe`. Choose both discs (`.iso`, USA version) under **Discs**, select
**Build the game**, then press **Play**. The build is done once and took 4 minutes on a fast PC. Nothing else has to be
installed. It needs 64-bit Windows 10 or 11, a graphics card with Vulkan or OpenGL and 2 GB of free space. Windows may warn about an
unknown publisher, because the program isn't signed. Settings and saves are in `%LOCALAPPDATA%\CompetingWorlds`.

**Android:** install the APK and choose the folder with your two discs (ISO or RVZ, USA
version). The app builds the game from them once, on the device. That took 7 and a half minutes on an
AYN Thor. Keep the app open and the device on its charger. It needs a 64-bit ARM device with
Android 10 or newer.

## What you need to build it yourself

Windows 10 or 11 (64-bit), about 10 GB of free space, and:

| | |
|---|---|
| **Your discs** | Both as `.iso`, USA version (`GQSEAF`, revision 0). Dolphin converts RVZ to ISO |
| **[Git](https://git-scm.com)** and **[Python](https://www.python.org) 3.12+** | |
| **[Visual Studio Build Tools](https://visualstudio.microsoft.com/downloads/)** | With "Desktop development with C++" |
| **[LLVM](https://releases.llvm.org)** (for PC) | Clang makes the game about twice as fast as Microsoft's compiler |
| **[Android Studio](https://developer.android.com/studio)** (for Android) | In its SDK Manager, also install SDK platform 36 and the NDK (tested with 27.2) |

The script looks in the usual places. If a tool is somewhere else, add `--clang`, `--sdk`, `--ndk` or `--java`
with its path. This command shows what is still missing:

    python build.py check

## Build for PC

Double-click `Competing Worlds.cmd`. Choose both discs under **Discs**, select **Build the game**, and wait. After that
the first screen has **Play**. The launcher works with a mouse, a keyboard or a gamepad, and uses your
disc's own art once the game is built.

The same from the command line:

    python build.py pc --disc1 "D:\my disc 1.iso" --disc2 "D:\my disc 2.iso"
    python build.py play

The processor needs AVX2 (Intel from 2013, AMD from 2015). For an older one, add `--cpu x86-64-v2`.
Xbox, PlayStation and Switch Pro controllers can be used, and **Controls** shows the buttons with their own symbols. Under **Symbols** there you can choose PlayStation, Xbox or Nintendo ones for any controller, on Android too. The game's own prompts then show them as well, and follow your button mapping. To keep the original buttons in the game, use **In-game buttons** under **Display**, or **Buttons in the game** under **Advanced** on Android. The game takes
the gamepad that was last used in the launcher, so switch it on before you press Play. On the keyboard: arrows to move, X = A, Z = B, C = X, S = Y, Enter = Start.
F11 or Alt+Enter switches full screen, and Esc leaves it. Close the window to end the game.

**Quick save:** F5 saves right where you are, in battles too, and F9 goes back there. On Android, hold the left stick down for a
second to save and the right stick to go back, or use the pause menu. If you gave those buttons a job in the game, only the pause
menu does it. A new quick save replaces the one before, and loading it also puts the right disc in. It is no substitute for saving
in the game: a new version of the launcher may not be able to read it.

**Saves** imports and exports `.gci` files, the format Dolphin uses, and can go back to the last versions of each slot.
Choose a slot and then **Edit** to change weapons, the power of the Fell Arms, armor, accessories, items, Gald, Grade, affection, cooking, levels, techs, titles, mystic artes and EX Skills. Close the game first. The save as it was becomes an older version of the slot.
Items of the story and story progress can't be edited, because that could break a save.

**Levels** sets anyone's level from 1 to 250. HP, TP and the other stats change by an average level-up for each level, and the techs that
come with those levels are learned. **Techs** teaches or takes away single techs. Techs that the story gives are left out of **Learn
all**, but can be switched on one by one.

**Titles** unlocks titles and chooses who wears which. Three of them change the costume (one for Kratos), and most of the others add
something at each level-up while they are worn. Some scenes give titles, and may play differently if someone already has theirs.

**EX Skills** puts an EX Gem Max into all four slots of a character, so that every skill can be chosen in the game's **EX Skill** menu, from
the start of the game. The skills chosen before stay. It can also fill the bag with EX Gems.

**Mystic artes**, under **Techs**, puts the hidden artes of Lloyd, Colette, Genis and Raine into the game's **Tech** menu. Set the character to Manual or
Semi-auto there and choose a button. They work without the usual conditions, but cost 66 to 150 TP, and characters that the computer
plays may use them too: **Auto ON/OFF** in the Tech menu decides that. Colette's has no name in the game (`-????-`) and also harms your
party.
 Settings and saves are in `C:\tw\user`. Leave the disc 2 ISO where it is, the game reads it from there.

## Japanese voices

The USA version still plays a voice file for every line of a skit, but the files are silent. With a disc of the Japanese
GameCube version (`GTOJAF`, disc 1 or 2, as ISO, CISO or RVZ), the game plays the voices from there. Choose it under
**Discs > Japanese disc** on PC. On Android, put it into the folder with your other discs. **Discs > Japanese voices** (Android:
**Voices**) then switches between off, skits, skits and battles, and all of those with story scenes. Battles include the party's attack cries, which the
game loads only when it starts, so a quick save keeps the ones it was made with. Movies stay in English.

One Japanese disc is enough for skits and battles. Each has the story scenes of its own half, so you need both to hear all of them.
On PC, the launcher finds the second one by itself if it is in the same folder. In 15 places, the Japanese line says at once what
the English version splits into two text boxes, so the second one is silent.
The disc is only read. Leave it where it is while you play.

## HD textures

The game can use texture packs made for Dolphin, as PNG or DDS files. Download one yourself, unpack it, and choose its
folder under **Display > HD textures** on PC, or **Resolution > HD textures** on Android. The pack stays where it is and is never changed. This project doesn't include or
host any packs. If the pack has the game's menu font, the launcher uses it too, and on
Android also its portraits, world maps and buttons, on the lower screen as well.

If skits flicker on PC, turn on **Load all first**. It needs 16 GB of memory.

On Android, most packs need a graphics chip that supports BC7 textures. The AYN Thor's does. Unpack the pack on a PC and
copy its folder to the device: PandaVenom's v0.96 takes 9.4 GB unpacked. So far it was tried briefly on an AYN Thor.

## Windows: the download that needs no other tools

    python build.py windows

This makes `C:\tw\CompetingWorlds-<version>-windows.zip`, with the launcher, the runtime and a small compiler in it. It
needs no disc and has nothing from the game in it. The first run also downloads LLVM (147 MB) and builds that compiler,
which takes a long time and several GB. The GPL asks for the source code here too, as for the app below.

## Android: the app that builds the game on your device

    python build.py app

This makes `C:\tw\CompetingWorlds-OnDevice.apk`. It needs no disc and has nothing from the game in it. On the first
start you choose the folder with your discs (ISO or RVZ). The app then translates and compiles the game's code on
the device, once, and you can play. An interrupted build goes on where it stopped.

The launcher starts out with its own plain art. After the build it uses the title picture, logo, menu font and
portraits from your disc. **Advanced > Launcher art** switches between the two.

For 64-bit ARM devices with Android 10 or newer and a processor from about 2018 on (ARMv8.2), with about 700 MB of
free storage for the build. 8 GB of memory or more is best.

The first run of this command also downloads LLVM (147 MB) and builds a compiler that runs on Android, which takes
a long time and several GB. If you pass the app on, the GPL asks you to offer its source code too: this repository
at the version you built.

For a release, raise `VERSION` in `recomp/__init__.py` and add `--key key.properties`, a file outside this repository with
`keystore`, `storepass`, `keyalias` and `keypass`. The result is `C:\tw\CompetingWorlds-<version>.apk`.
Attach `recompa.json` from the same folder to the release too: the [Recompa](https://recompa.app) catalog reads it.

The app is the same for every device. If the device has a second screen of its own, the map and party appear there.
With any other second display, such as a TV, that is off until you turn on **Lower screen** in the pause menu.

## Android: build everything on the PC

This makes an app that is ready to play, but only for yourself, because your game is in it.

    python build.py android --disc1 "D:\my disc 1.iso"

Install the resulting `C:\tw\CompetingWorlds.apk`, copy both ISOs to
the device, then choose their folder under **Discs** in the app.

The launcher draws its own art. The world map is made from your disc. If you prefer the look of the game's
menus, add `--disc-art` to take the title picture, font and menu art from your disc as well.

## Keep what you build to yourself

The work folder (`C:\tw`) and the finished app contain code and pictures from the game. Don't upload or
share them. The work folder can't be inside this repository, and `.gitignore` blocks the usual file types.

## What has been tested

- **The whole game:** a player has reported a playthrough from start to finish on a PC, with versions before 1.0.
  No full playthrough on Android has been reported yet.
- **PC launcher:** building from an empty folder, stopping and going on, settings reaching the game. On one PC.
- **Windows download:** builds the whole game from both discs with only its own files, and runs it as fast as the version built
  with Visual Studio. On one PC, which also has developer tools installed.
- **HD textures:** PandaVenom's pack (v0.96, 7,030 textures) in a story scene, a town, a battle and on the overworld, on one PC.
  It cost little or no speed there. On an AYN Thor, a town and the overworld ran at full speed without stutter.
- **Japanese voices:** two skits, a few battles and the first story scene, with quick saves made in the middle of them, on one PC. Skits,
  battles and that story scene also in short sessions on an AYN Thor. The files the game gets for the 7,058 lines in story scenes were compared with the discs. Scenes on
  disc 2, and scenes that go on without a button press, have not been played with them.
- **PC:** story scenes, towns, the overworld, battles, saving and the change to disc 2, in short sessions.
- **Android:** it builds, and the launcher passes its tests on a PC. It has been played on an AYN Odin 2 Portal and an AYN Thor (8 Gen 2).
- **Stutter:** on an Odin 2 Portal with the discs on an SD card, a log showed no stops for new shaders any more, which Android now
  builds in the background. The change for slow storage was measured on a PC with a slowed-down disc: entering a place went from
  nine short stops to none caused by the disc. On the Odin it was only judged by eye.
- **Second set of artes:** Lloyd in battle, choosing them in the Tech menu, and saving, on one PC (where a test program held the button)
  and with L1 on an AYN Odin 2 Portal. Loading them again was checked on the PC. Not with several players yet.
- **Building on the device:** the app's steps, with the same compiler version, build the whole game on a PC (9 minutes).
  With 0.5.1 it took about 15 minutes on an Odin 2 Portal and under 20 on an AYN Thor. With 0.6.0 it took
  7 and a half minutes on the Thor. The app writes the time into `build-time.txt` in its folder.
- **Ultra-widescreen:** 21:9 and 32:9 on a PC, in a window: overworld, towns, battles, menus, a skit and the opening movie. Not on
  an ultrawide monitor or a phone yet.
- **Not tested:** other regions (they won't work), Linux and macOS (the build script is for Windows).

## How it works

1. `recomp/disc.py` checks your ISO and extracts it.
2. `recomp/link.py` adds the game's field and battle modules to its main program.
3. [DolRecomp](https://github.com/ExpansionPak/DolRecomp) translates the PowerPC code to C.
4. `recomp/hooks.py` adds our own C at about 25 addresses, for widescreen, 60 fps, faster loading and cheats.
5. Clang compiles it, and [ModernGekko](https://github.com/ExpansionPak/ModernGekko) runs it.
6. `recomp/assets.py` makes the maps, and the optional menu art, for the Android app.

The on-device app does the same. `recomp/toolkit.py` packs what it needs, and its own versions of steps 1, 2, 4 and 6
are in `overlay/.../dolphinemu/recomp`. After a PC build, `build.py test` checks that both give the same results.

`launcher.py` runs `build.py` and edits the runtime's settings files. Its drawing is in `recomp/look.py`.

`patches/` changes upstream files and `overlay/` adds new ones. To work on them, edit the source in
`C:\tw\src`, then run `python build.py save-changes`. When `patches/` or `overlay/` changed by other means, such as an update of
this repository, the next build brings `C:\tw\src` up to date, and first copies what it had to `C:\tw\replaced`. `python build.py test` runs the launcher's tests.

## Licence

GPL-3.0-or-later, see [LICENSE](LICENSE). Files with another SPDX line keep that licence. [CREDITS.md](CREDITS.md)
lists the work this is built on.
