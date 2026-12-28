# SPDX-License-Identifier: GPL-3.0-or-later
"""Weapons in a save: who holds what, and how strong the Fell Arms are.
Works on the bytes of a .gci file and never touches the disk. The app's SaveWeapons.kt does the same.
"""
import re
import struct

HEADER = 0x40  # of a .gci file, before the save itself

PEOPLE = "Lloyd", "Colette", "Genis", "Raine", "Sheena", "Zelos", "Presea", "Regal", "Kratos"

# In the order of the game's own item numbers.
FIRST = 135
# After each name: slash, thrust, defense, accuracy, evasion, intelligence and luck, as far as they aren't 0.
_TABLE = """
Wooden Blade 70 60|Rapier 130 155|Mumei 115 100|Knight's Saber 100 90|Masamune 190 165|Osafune 220 200|Sinclaire 235 265|Nimble Rapier 265 295|
Ogre Sword 320 300|Kotetsu 350 320|Shiden 410 380|Saint Rapier 410 440|Dragon Tooth 440 470|Defenser 500 495 15|Elemental Brand 530 510|
Muramasa 590 560|Wasier Rapier 600 630 15|Angel's Tear 750 730|Ninja Sword 860 820|Material Blade 820 820|Kusanagi Blade 930 850|
Valkyrie Saber 850 930|Paper Fan 850 750 0 30 0 0 30|Nebilim 0 0 0 0 -20 0 -20|Chakram 68|Flying Disk 100|Duel Ring 130|Slicer Ring 160|
Mystic Ring 235|Stinger Ring 280|Ray Thrust 320|Mythril Ring 350|Shuriken 410|Solar Spinner 590|Lunar Ring 500|Toroid 670|Stardust 750|
Angel's Halo 850|Tambourine 740 0 0 -20 0 0 50|Evil Eye|Nova 60 0 0 0 0 1|Fine Star 80 0 0 0 0 2|Duel Star 120 0 0 0 0 3|
Falling Star 188 0 0 0 0 4|Cool Orbit 250 0 0 0 0 5|Thunderbolt 304 0 0 0 0 6|Shining Star 356 0 0 0 0 7|Shadow Dancer 416 0 0 0 0 8|
Cor Leonis 464 0 0 0 0 9|Northern Lights 504 0 0 0 0 10|Southern Cross 550 0 0 0 0 11|Final Player 650 0 0 0 0 12|One World 680 0 0 0 0 14|
Phantasmagoria 600 0 20 50 10|Disaster 0 0 0 -30 100 -30 -50|Rod 80 0 0 0 0 1|Battle Staff 115 0 0 0 0 2|Gem Rod 140 0 0 0 0 2|
Earth Rod 192 0 0 0 0 3|Ruby Wand 212 0 0 0 0 4|Rune Staff 472 0 0 0 0 10|Gale Staff 268 0 0 0 0 5|Phoenix Rod 316 0 0 0 0 6|
Holy Staff 436 0 0 0 0 9|Thunder Scepter 336 0 0 0 0 7|Ancient Rod 364 0 0 0 0 8|Hanuman's Staff 524 0 0 0 0 11|Crystal Rod 640 0 0 0 0 12|
Deck Brush 550 0 0 50 20 0 30|Heart of Chaos 0 0 0 -30 0 50 -30|Spell Card 135|Card of Water 175|Card of Earth 240|Card of Fire 270|
Card of Lightning 350|Card of Wind 380|Card of Ice 430|Vajra 520|Yaksa 590|Asura 650|Acalanatha 720|Divine Judgment 810|
Money Bag 760 0 0 10 10 0 50|Gates of Hell 0 0 -40 -20 60 10 10|Stiletto 130 130 0 10|Earth Dagger 250 250 0 10|Hydra Dagger 220 220 0 10|
Assault Dagger 410 410 0 15|Flame Dagger 530 530 0 15|Gladius 620 620 0 20|Crystal Dagger 750 750 0 30|Toy Dagger 700 750 0 30 80 0 -50|Fafnir|
Long Sword 85 85|Steel Sword 160 160|Silver Sword 265 265|Aqua Brand 350 350|Sand Saber 440 440|Lightning Sword 470 470|Ice Coffin 500 500|
Ether Sword 590 590|Flamberge 650 650|Laser Blade 710 710|Excalibur 800 800|Last Fencer 920 920|Baseball Bat 750 750 -30 40 0 0 -20|
Soul Eater 0 0 -50 -30 -30 -50 -30|Francesca 330|Battle Ax 360|Great Ax 390|Crescent Ax 450|Tomahawk Lance 490|Halberd 560|Bardiche 520|
Mythril Ax 590|War Hammer 630 0 0 -5|Battle Pick 700|Strike Ax 780|Ogre Ax 830 0 0 0 -20 0 -20|Bahamut's Tear 920|Gaia Cleaver 999|
Pow Hammer DX 900 0 0 30 0 0 20|Diablos 0 0 0 -20 -20 0 -20|Leather Greaves 400 0 5|Iron Greaves 440 0 8|Power Greaves 460 0 5|Venom 480 0 8|
Bear Claw 535 0 8|Ghost Shell 500 0 10 0 0 0 -10|Mythril Greaves 570 0 10|Aqua Greaves 590 0 10|Crystal Shell 610 0 12|Flare Greaves 670 0 12|
Dragon Fang 710 0 15|Diamond Shell 800 0 15|Kaiser Greaves 880 0 16|Dynast 920 0 18|Glory Arts 850 0 0 30 30 0 30|Apocalypse 0 0 -20 -20
""".replace("\n", "").split("|")
_ROWS = [re.fullmatch(r"(.+?)((?: -?\d+)*)", row) for row in _TABLE]
NAMES = [row[1] for row in _ROWS]
_STATS = [([int(n) for n in row[2].split()] + [0] * 7)[:7] for row in _ROWS]
_STATS_AT = 0x3C, 0x3E, 0x40, 0x44, 0x46, 0x48, 0x42  # in a member
_ZELOS = range(219, 242)  # Kratos uses the same ones
KINDS = range(135, 159), range(159, 175), range(175, 190), range(190, 205), range(205, 219), _ZELOS, range(242, 258), range(258, 274), _ZELOS
FELL_ARMS = 158, 174, 189, 204, 218, 227, 241, 257, 273
MOST_POWER = 5000  # the game stops counting there

_SUMMED, _WORDS, _SUMMARY_WORDS = HEADER + 0x2040, 2677, 102
_SAVE = HEADER + 0x2200
_MEMBERS, _MEMBER_SIZE, _WEAPON = 0x2B8, 0x118, 0x4A
_ITEMS, _ITEM_LIMIT = 0xEAD, 7712
_KILLS = 7806
_FLAGS, _AWAKE = 3229, 1018  # set when the quest for the Fell Arms is done


def name(item):
    return NAMES[item - FIRST] if 0 <= item - FIRST < len(NAMES) else "None" if not item else "?"


def _sums(data):
    words = list(struct.unpack_from(f">{_WORDS}I", data, _SUMMED))
    words[:2] = 0, 0
    return sum(words) & 0xFFFFFFFF, sum(words[:_SUMMARY_WORDS]) & 0xFFFFFFFF


def usable(data):
    """False for a save whose checksums are wrong. The game refuses those as well."""
    return len(data) >= _SUMMED + _WORDS * 4 and _sums(data) == struct.unpack_from(">2I", data, _SUMMED)


def _weapon_at(who):
    return _SAVE + _MEMBERS + who * _MEMBER_SIZE + _WEAPON


def weapon(data, who):
    return struct.unpack_from(">H", data, _weapon_at(who))[0]


def power(data, who):
    return struct.unpack_from(">H", data, _SAVE + _KILLS + who * 2)[0]


def awake(data):
    return bool(data[_SAVE + _FLAGS + _AWAKE // 8] >> _AWAKE % 8 & 1)


def attack(item):
    """The better of slash and thrust."""
    return max(_STATS[item - FIRST][:2]) if FIRST <= item < FIRST + len(NAMES) else 0


def stats(item):
    return _STATS[item - FIRST] if FIRST <= item < FIRST + len(NAMES) else [0] * 7


def owned(data, item):
    return data[_SAVE + _ITEMS + item]


def _changed(data, change):
    if not usable(data):
        raise ValueError("This save is damaged.")
    data = bytearray(data)
    change(data)
    struct.pack_into(">2I", data, _SUMMED, *_sums(data))
    return bytes(data)


def equip(data, who, item):
    """The old weapon goes to the bag. The new one comes out of it, or out of nowhere."""
    if item not in KINDS[who]:
        raise ValueError(f"{PEOPLE[who]} can't use {name(item)}")
    old = weapon(data, who)
    if old == item:
        return data

    def change(new):
        if new[_SAVE + _ITEMS + item]:
            new[_SAVE + _ITEMS + item] -= 1
        if FIRST <= old < FIRST + len(NAMES) and new[_SAVE + _ITEMS + old] < (new[_SAVE + _ITEM_LIMIT] or 20):
            new[_SAVE + _ITEMS + old] += 1
        struct.pack_into(">H", new, _weapon_at(who), item)
        # The game keeps the finished stats, and only works them out again when you change something in its menu.
        from . import items
        items.refresh(new, who)
    return _changed(data, change)


def set_power(data, who, value):
    return _changed(data, lambda new: struct.pack_into(">H", new, _SAVE + _KILLS + who * 2, max(0, min(value, MOST_POWER))))


def set_awake(data, on):
    def change(new):
        at, bit = _SAVE + _FLAGS + _AWAKE // 8, 1 << _AWAKE % 8
        new[at] = new[at] | bit if on else new[at] & ~bit
    return _changed(data, change)
