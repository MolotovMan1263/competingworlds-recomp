# SPDX-License-Identifier: GPL-3.0-or-later
"""The rest of a save: gear, the bag, money, Grade, affection, cooking, titles and mystic artes. weapons.py has the weapons.
Works on the bytes of a .gci file and never touches the disk. The app's SaveItems.kt does the same.
"""
import re
import struct

from . import weapons
from .weapons import PEOPLE, _changed

# The game's own item number, who can wear it (one bit each, Lloyd's is 1, and Kratos shares Zelos's), and the name.
# Then slash, thrust, defense, accuracy, evasion, intelligence, luck, and how far it leans towards Strike (above 0)
# or Technical artes, as far as they aren't 0.
_GEAR = {
    "Armor": """
274 21 Soft Leather 0 0 10|275 21 Chain Mail 0 0 15|276 21 Ring Mail 0 0 20|277 21 Iron Mail 0 0 25|278 21 Splint Mail 0 0 30|
279 21 Breastplate 0 0 34|280 21 Battlesuit 0 0 38|281 21 Silver Mail 0 0 42|282 21 Mythril Armor 0 0 46|283 21 Rune Mail 0 0 50 0 0 10|
284 20 Brunnhilde 0 0 50|285 21 Reflect 0 0 56|286 21 Rare Plate 0 0 60|287 20 Dragon Mail 0 0 65|288 20 Golden Armor 0 0 70|
289 1 Star Mail 0 0 65|290 1 Mumbane 0 0 70|291 42 Leather Guard 0 0 9|292 42 Fine Guard 0 0 13|293 42 Iron Guard 0 0 20|
294 42 Elven Protector 0 0 30 0 20|295 42 Lunar Guard 0 0 23 0 0 0 20|296 42 Rune Guard 0 0 48 0 0 10|297 40 Star Guard 0 0 62|
298 40 Prism Guard 0 0 66|299 2 Mana Protector 0 0 62|300 2 Elemental Guard 0 0 66|301 84 Cloak 0 0 8|302 84 White Cloak 0 0 11|
303 84 Amber Cloak 0 0 21|304 84 Silk Cloak 0 0 33 0 0 0 5|305 84 Rune Cloak 0 0 48 0 0 10|306 84 Holy Cloak 0 0 45|
307 84 Mythril Mesh 0 0 42|308 4 Star Cloak 0 0 60|309 80 Phoenix Cloak 0 0 54|310 80 Mortality Cloak 0 0 60|311 18 Robe 0 0 10|
312 18 Feather Robe 0 0 14|313 18 Misty Robe 0 0 23 0 20|314 18 Witch's Robe 0 0 29|315 18 Silk Robe 0 0 36 0 0 0 5|
316 18 Rune Robe 0 0 44 0 0 10|317 8 Holy Robe 0 0 49|318 8 Spirit Robe 0 0 60|319 10 Shaman Dress 0 0 54|320 10 Kannazuki 0 0 60|
460 21 Hard Leather 0 0 13|461 21 Lamellar Leather 0 0 22|462 42 Silver Guard 0 0 40|463 42 Rare Guard 0 0 56|
464 4 Mage Cloak 0 0 17 0 0 3|465 4 Druid Cloak 0 0 28|466 4 Warlock Garb 0 0 54|467 80 Battle Cloak 0 0 39 10 10|
468 18 White Robe 0 0 20|469 10 Yayoi 0 0 21|470 10 Minazuki 0 0 40|471 10 Nagazuki 0 0 49|485 42 Mythril Guard 0 0 46|
486 42 Solar Guard 0 0 50|487 4 Elder Cloak 0 0 39|488 8 Moon Robe 0 0 21|489 8 Ancient Robe 0 0 40|490 8 Heavenly Robe 0 0 54
""",
    "Head": """
321 21 Leather Helm 0 0 4|322 21 Iron Helm 0 0 6|323 21 Armet Helm 0 0 10|324 21 Cross Helm 0 0 14|325 21 Duel Helm 0 0 17|
326 21 Rune Helm 0 0 20 0 0 10|327 20 Sigurd 0 0 24|328 21 Rare Helm 0 0 24|329 21 Star Helm 0 0 26|330 21 Golden Helm 0 0 30|
332 5a Ribbon 0 0 4|333 5a Blue Ribbon 0 0 10|334 5a Striped Ribbon 0 0 14|335 5a Tartan Ribbon 0 0 17|336 5a Pretty Ribbon 0 0 20|
337 5a Hairpin 0 0 24|338 5a Maid's Hairband 0 0 26|339 5a Magical Ribbon 0 0 28|340 a5 Beret 0 0 3 0 0 1|341 a5 Cleric's Hat 0 0 8 0 0 2|
342 a5 Straw Hat 0 0 10 0 0 3|343 a5 Pointed Hat 0 0 13 0 0 4|344 a5 Rune Hat 0 0 15 0 0 10|345 a5 Headband 0 0 18 10 10 5|
346 a5 Star Cap 0 0 20 0 0 10|347 a5 Aifread's Hat 0 0 21 0 0 12|348 5a Circlet 0 0 3 0 0 1|349 5a Silver Circlet 0 0 9 0 0 2|
350 5a Gold Circlet 0 0 5 0 0 4|351 5a Mythril Circlet 0 0 11 0 0 8|352 5a Rune Circlet 0 0 13 0 0 10|353 5a Holy Circlet 0 18 12 0 0 9|
354 5a Star Circlet 0 0 20 0 0 14|355 5a Elemental Circlet 0 0 25 0 0 15
""",
    "Arms": """
356 20 Lid Shield 0 0 5|357 20 Wooden Shield 0 0 8|358 20 Omega Shield 0 0 15|359 20 Mythril Shield 0 0 28|
360 20 Rune Shield 0 0 30 0 0 10|361 20 Red Shield 0 0 21|362 20 Rare Shield 0 0 33|363 20 Arredoval 0 0 30|364 20 Star Shield 0 0 35|
365 20 Beam Shield 0 0 25|366 20 Blue Shield 0 0 30 0 30|367 61 Leather Glove 0 0 3|368 61 Iron Gauntlet 0 0 6|
369 61 Claw Gauntlet 50 50 10|370 61 Mythril Gauntlet 0 0 13|371 61 Rune Gauntlet 0 0 15 0 0 10|372 5a Penguinist Gloves 0 0 3|
373 61 Rare Gauntlet 0 0 18|374 61 Star Gauntlet 0 0 20|375 61 Hyper Gauntlet 0 0 21 10|376 9e Bracelet 0 0 2|377 9e Iron Bracelet 0 0 4|
378 9e Mythril Bracelet 0 0 10|379 9e Lapis Bracelet 0 0 7 0 0 0 5|380 9e Star Bracelet 0 0 13|381 9e Angel Bracelet 0 0 8 0 0 0 3|
382 9e Draupnir 0 0 12|383 9e Shield Ring 0 0 14|384 5a Gloves 0 0 1|385 5a Kitchen Mittens 0 0 3|386 5a Pretty Mittens 0 0 5|
387 5a Bridal Gloves 0 0 6 0 0 0 10|388 5a Silk Gloves 0 0 8|389 5a Cute Mittens 0 0 9|390 5a Lovely Mittens 0 0 10|
391 5a Katz Mittens 0 0 11
""",
    "Accessory": """
392 ff Poison Charm|393 ff Drain Charm|394 ff Stone Charm|395 ff Paralysis Charm|396 ff Stun Charm|397 ff Amulet|398 ff Talisman|
399 ff Blue Talisman|400 ff Manji Seal 0 0 0 15|401 ff Stun Bracelet|402 ff Heal Bracelet|403 ff Spirit Bangle|404 ff Yasakani Jewel|
405 ff Yata Mirror|406 ff Emerald Ring|407 ff Faerie Ring|408 ff Protect Ring|409 ff Force Ring|410 ff Resist Ring|411 ff Reflect Ring|
412 ff Holy Ring|413 ff Spirit Ring|414 ff Revive Ring|415 ff Attack Ring|416 ff Defense Ring|417 ff Magic Ring|418 ff Warrior Symbol|
419 ff Guardian Symbol|420 ff Rabbit's Foot 0 0 0 0 0 0 30|421 ff Holy Symbol|422 ff Spirit Symbol|423 ff Dark Seal|424 ff Demon's Seal|
425 ff Extreme Symbol 200 200 0 0 -99|426 ff Mystic Symbol|427 ff Krona Symbol|428 ff Attack Symbol|429 ff Cape 0 0 1 0 1|
430 ff Leather Cape 0 0 3 0 3|431 ff Thief's Cape 0 0 6 0 10|432 ff Elven Cape 0 0 7 0 15 5|433 ff Aqua Cape 0 0 8 0 5|
434 ff Flare Cape 0 0 8 0 5|435 ff Thunder Cape 0 0 8 0 5|436 ff Rune Cape 0 0 14 0 7 10|437 ff Boots 0 0 2|438 ff Leather Boots 0 0 4|
439 ff Elven Boots 0 0 9|440 ff Water Spider 0 0 10|441 ff Heavy Boots 0 0 15|442 ff Rune Boots 0 0 15 0 0 10|443 ff Persian Boots|
444 ff Jet Boots 0 0 15|445 ff Aquamarine 0 0 0 0 0 0 0 -1|446 ff Amethyst 0 0 0 0 0 0 0 1|447 ff Opal 0 0 0 0 0 0 0 -1|
448 ff Garnet 0 0 0 0 0 0 0 1|449 ff Sapphire 0 0 20 0 0 0 0 -1|450 ff Diamond 20 20 20 20 20 20 20|451 ff Topaz 0 0 0 0 0 0 0 -1|
452 ff Ruby 0 0 0 0 0 0 0 1|453 ff Sardonyx 0 0 0 0 0 0 0 1|454 ff Black Onyx 0 0 5|455 ff Moonstone 0 0 0 0 0 5|
456 ff Magic Mist 0 0 0 0 10|457 ff Reverse Doll|458 ff Sephira|459 ff Blue Sephira|476 ff Strike Ring 0 0 0 0 0 0 0 2|
477 ff Technical Ring 0 0 0 0 0 0 0 -2|481 1 Snow Hare 0 0 5 10 10 0 10|520 ff Turquoise
""",
}

# What the bag can hold besides gear. Items of the story are left out on purpose.
_BAG = {
    "Healing": """
1 Apple Gel|2 Lemon Gel|3 Orange Gel|4 Pineapple Gel|5 Melange Gel|6 Miracle Gel|7 Elixir|8 Energy Tablets|9 Spirit Bottle
""",
    "Battle and travel": """
10 Panacea Bottle|11 Life Bottle|12 Miracle Bottle|13 Anti-Magic Bottle|14 Flare Bottle|15 Flanoir Potion|16 Guard Bottle|
17 Acuity Bottle|18 Syrup Bottle|19 Palma Potion|20 Shell Bottle|21 Mizuho Potion|22 Rune Bottle|23 Holy Bottle|24 Dark Bottle|
37 Magic Lens|38 All-Divide|39 Hourglass
""",
    "Herbs": """
25 Savory|26 Sage|27 Lavender|28 Bellebane|29 Rosemary|30 Saffron|31 Red Savory|32 Red Sage|33 Red Lavender|34 Red Bellebane|
35 Red Rosemary|36 Red Saffron
""",
    "EX Gems": """
40 EX Gem Lv1|41 EX Gem Lv2|42 EX Gem Lv3|43 EX Gem Lv4|491 Memory Gem|496 EX Gem Max
""",
    "Quartz": """
44 Aqua Quartz|45 Green Quartz|46 Red Quartz|47 Yellow Quartz|48 Blue Quartz|49 Purple Quartz|50 Black Quartz|51 White Quartz
""",
    "Materials": """
75 Metal Sphere|76 Magical Cloth|77 Mythril|78 Beast Fang|79 Brass|80 Beast Hide|81 White Silver|82 Black Silver|83 Mystic Herb|
84 Mermaid's Tear|515 Pellets|516 Fine Pellets|517 Super Pellets|518 Rare Pellets
""",
    "Food": """
85 Pork|86 Beef|87 Chicken|88 Juicy Meat|89 Beef Strips|90 Snapper|91 Tuna|92 Cod|93 Squid|94 Shrimp|95 Octopus|96 Tomato|97 Bell Pepper|
98 Cucumber|99 Cabbage|100 Lettuce|101 Mushroom|102 Potato|103 Onion|104 Radish|105 Carrot|106 Strawberry|107 Banana|108 Grapes|109 Apple|
110 Lemon|111 Peach|112 Pear|113 Melon|114 Pineapple|115 Kirima|116 Amango|117 Rice|118 Barley Rice|119 Pasta|120 Panyan|121 Bread|
122 Roll|123 Purple Satay|124 White Satay|125 Red Satay|126 Black Satay|127 Egg|128 Cheese|129 Milk|130 Seaweed|131 Kelp|132 Tofu|
133 Konjac|134 Miso
""",
}


# Each character's titles in the game's order, so that the first is number 1. The empty ones were never used.
# The numbers are what a level-up adds while the title is worn: HP and TP, and then in tenths strength, defense,
# intelligence, evasion and accuracy, as far as they aren't 0.
_TITLES = """
Swordsman|Drifting Swordsman 1 0 2 2|Eternal Swordsman 7 0 7 6 0 0 6|Gourmet King 0 0 0 5 4 5|Nobleman|Arrgh, Me Hearties|Beach Boy|
Gentle Idealist 0 1 0 4 4|Peeping Tom 0 0 0 0 5 5|Midlife Crisis 0 1 0 0 6|||Sword of Swords 4 3 4 4 4 4 4|
Tactical Leader 0 3 0 0 5 5 5|Grand Swordsman 4 0 4 3|Master Swordsman 5 0 5 4 0 0 4|Holy Sword 0 0 0 10 0 10|
Combo Newbie 0 0 3 0 0 0 2|Comboist 0 1 4 0 0 0 4|Combo Expert 6 2 6 0 0 0 2|Combo Master 0 5 0 0 0 0 10|Tetra Slash 2 0 2|
Brave Soul 5 0 5 4 0 5|Lone General 0 0 0 2 0 3|Boorish General 0 1 0 0 3|Gung Ho 6 2 0 5|Eternal Apprentice 3 0 2 2 0 4 3|
Berserker 10 0 10 0 0 0 6
#
Fledgling Chosen|Spiritua Reborn 4 0 5 0 0 3|Klutz 1 0 1 0 0 0 2|Charismatic Chef 0 0 0 5 4 5|Fair Lady|Maid|Mermaid|
Ill-fated Girl 3 0 0 3|Dog Lover 0 0 0 0 4 4 4|Ironing Board 5 0 0 4|Turbo Waitress 0 0 0 2 2|Super Girl 4 3 4 4 4 4 4|
Chosen 0 2 0 0 3 0 2|Tiny Angel 0 0 4 0 4 0 3|Angelic Maiden 10 0 0 10|Little Pickpocket 6 0 6 6|Oblivious 3|
Single-minded 0 1 0 0 0 0 2|Self-control 0 0 0 1 1|Don't Run! 0 1 0 0 0 1|Friendship First 3 3 3 3 3 3 3
#
Magic User|Honor Roll 0 0 0 0 1 0 1|Friend 0 0 4 3|Little Chef 0 0 0 5 4 5|Easter Sunday|Katz Katz Katz|Beach Comber|
Brotherly Love 1 0 0 1|Item Collector 10 0 10|Figurine Collector 0 0 10 10|Strategist 2 0 3|Ultimate Kid 4 3 4 4 4 4 4|
Mana Master 0 3 0 0 5 2 2|Sorcerer 2 1 0 0 0 0 1|Warlock 3 2 0 0 1 0 2|Experimental 1 0 1 0 0 0 3|Study Harder! 0 0 0 0 0 2 2|
Dependent 0 0 0 1 1|Magic Cycle 0 1 0 0 2|I Hate Gels! 3 1 3 3 3 3 3
#
Teacher|Archeological Mania 0 1 0 0 2|Grand Healer 0 1 2 2|Passable Chef? 0 0 0 5 4 5|Glamorous Beauty|Maiden|No, Not the Sun!|
Sisterly Love 0 0 1 0 0 0 1|Monster Collector 0 3 0 0 10|Gladiator Queen 4 3 4 4 4 4 4|Researcher 2 0 0 0 3|Professor 4 0 8 0 4 2|
Wisewoman 10 0 0 0 10|Item Keeper 0 0 0 3 0 3|Crimson Rose 0 0 0 0 4 4|Never Say Never 5 0 0 4|Survivor 2 1 2 2 2 2 2
#
Mysterious Assassin|Summoner 0 1 0 0 3|Elemental Summoner 0 2 0 0 4 0 3|Master Summoner 0 3 0 0 5 0 4|You Look Great!|Successor|
Queen of the Beach|Master Cook 0 0 0 5 4 5|Treasure Hunter 0 0 5 5 10|WOW!|Rose of Battle 4 3 4 4 4 4 4|Acrobat 2 0 3 2|
Ultimate Summoner 10 0 0 10|Chicken 0 1 0 0 2 3|Indecisive 1 0 0 2|Party Comboist 0 0 2 0 0 0 2|Combo Conductor 1 0 3 0 0 0 3
#
Magic Swordsman|Princess Guard 0 0 4 3|Gigolo 2 1 2 2 2 2 2|Gourmet Prince 0 0 0 5 4 5|Narcissist|Masked Swordsman|Pickup Artist|
Idiot Chosen 0 0 3 0 0 3|Grand Champion 4 3 4 4 4 4 4|Gleaming Knight 3 2 2 0 1|Elegant Swordsman 10 0 0 10|Tetra Slash 2 0 2|
Casanova 0 0 0 2 2 2|Gilgamesh 8 1 8 8|Commander-in-Chief 0 1 0 0 3|Loudmouth 0 0 0 0 3 2 2
#
Taciturn Girl|Mature Kid 7 2 0 0 0 0 3|Empty Soul 4 3 4 4 4 4 4|Master Chef 0 0 0 5 4 5|Little Madam|Dream Traveler|First-timer at Sea|
Paw Mania 0 1 0 0 5|Deadly Flower 3 2 3 3 3 3 3|Axman 2 1 0 3|Bursting Girl 10 0 10|Fragile Shield 2 0 0 3|Lone Girl 0 0 0 2 2 2|
Associate 0 0 0 3 3|Hunter 0 0 3 0 0 0 2
#
Convict|El Presidente 0 0 5 5 4|Eternal Sinner 0 2 0 0 0 5 5|True Chef 0 0 0 5 4 5|Dandy|God of The Kitchen|Swimmer|
Paw Dandy 0 1 0 0 5|King of the Coliseum 4 2 4 4 4 4 4|Battle Artist 5 0 5 0 0 0 4|Perfect Battler 10 0 10|Testosterone 0 0 0 0 4 4|
Potion King 0 0 3 3 0 0 3|Way of the Jungle 4 0 0 3 0 3|Pratfall King 2 0 0 4 0 4
#
Mercenary|Traitor 0 2 0 2 2|Dad 0 0 0 0 3 3 3|Gourmet Master 0 0 0 5 4 5|Judgment|Conqueror 4 3 4 4 4 4 4|Magic Swordsman 2 1 0 0 1|
Battle God 3 0 2 0 1|War God 10 0 0 0 10 0 5|Tetra Slash 2 0 2
"""


class Gear:
    def __init__(self, row):
        number, mask, self.name, numbers = re.fullmatch(r"(\d+) ([0-9a-f]+) (.+?)((?: -?\d+)*)", row).groups()
        self.item, self.mask = int(number), int(mask, 16)
        self.stats = [*map(int, numbers.split()), *[0] * 8][:8]

    def fits(self, who):
        return bool(self.mask >> (5 if who == 8 else who) & 1)


def _rows(text):
    return text.replace("\n", "").split("|")


GEAR = {kind: [Gear(row) for row in _rows(text)] for kind, text in _GEAR.items()}
BAG = {kind: [(int(number), name) for number, name in (row.split(" ", 1) for row in _rows(text))] for kind, text in _BAG.items()}
SLOTS = ("Armor", "Armor"), ("Head", "Head"), ("Arms", "Arms"), ("Accessory 1", "Accessory"), ("Accessory 2", "Accessory")
_ALL = {gear.item: gear for kind in GEAR.values() for gear in kind}

# Accessories that add a percentage of the character's own stat.
_ATTACK, _DEFENSE, _HP, _TP = range(4)
_PERCENT = {398: (_DEFENSE, 5), 399: (_DEFENSE, 15), 418: (_ATTACK, 10), 419: (_DEFENSE, 10), 454: (_HP, 30), 455: (_TP, 30)}
# Where a character's own value is, what a share of it adds to, and what 100% would be.
_SHARES = ((0x2A, (0x3A, 0x3C, 0x3E), 1000), (0x2C, (0x40,), 1000), (0x26, (0x36,), 100), (0x28, (0x38,), 100),
           (0x2E, (0x42,), 1000), (0x30, (0x44,), 1000), (0x32, (0x46,), 1000), (0x34, (0x48,), 1000))
# Strong, Tough, Sharp-eyed, Dodge, Vitality, Spirit, Lucky and Magical: which of the above, and the percentage.
_EX_SKILLS = {1: (0, 5), 2: (1, 5), 4: (5, 10), 5: (6, 5), 7: (2, 5), 10: (3, 5), 19: (4, 10), 23: (7, 5)}
# Characters with a mystic arte: its name, its number, and its place in the game's list of this character's artes.
MYSTIC = {0: ("Falcon's Crest", 228, 34), 1: ("-????-", 251, 30), 2: ("Indignation Judgment", 248, 36), 3: ("Sacred Light", 222, 25)}
# For each character: the number of a title, and then its name and numbers.
TITLES = [{i: (row[1], [int(n) for n in row[2].split()]) for i, text in enumerate(_rows(one), 1) if (row := re.fullmatch(r"(.+?)((?: \d+)*)", text))}
          for one in _TITLES.split("#")]
COSTUMES = [{5: 1, 6: 2, 7: 4}] * 8 + [{5: 1}]  # titles that change the costume, and to which one
_TITLE_STATS = "max HP", "max TP", "strength", "defense", "intelligence", "evasion", "accuracy"
PERCENT_TEXT = {_ATTACK: "attack", _DEFENSE: "defense", _HP: "max HP", _TP: "max TP"}

MOST_GALD, MOST_GRADE, MOST_AFFECTION, MASTERED, RECIPES = 99_999_999, 999_999, 9999, 8, 24
_SAVE, _GRADE, _AFFECTION, _COOKING, _BALANCE = weapons._SAVE, 7976, 0x5A, 0xF4, 0x24
_LEARNED, _BUTTONS = 0x68, range(0xD8, 0xE4, 2)
_TITLE, _COSTUME, _OWNED = 0x0E, 0x11, 0x20
_FLAGS, _VARIABLES = 3229, 8128  # of the story: one bit each, and four bytes each
_SHOWN = 0x40 + 0x2040  # what the Load screen shows: +0x14 Gald, +0x98 a line for each character


def _member(who):
    return _SAVE + weapons._MEMBERS + who * weapons._MEMBER_SIZE


def _get(data, form, at):
    return struct.unpack_from(">" + form, data, at)[0]


def name(item):
    return _ALL[item].name if item in _ALL else "Nothing" if not item else "?"


def choices(who, slot):
    return [gear for gear in GEAR[SLOTS[slot][1]] if gear.fits(who)]


def worn(data, who, slot):
    return _get(data, "H", _member(who) + 0x4C + slot * 2)


def about(gear):
    """What it does to the stats, in a few words."""
    names = "slash", "thrust", "defense", "accuracy", "evasion", "intelligence", "luck"
    parts = [f"{value:+} {what}" for what, value in zip(names, gear.stats) if value]
    if gear.item in _PERCENT:
        which, share = _PERCENT[gear.item]
        parts.append(f"+{share}% {PERCENT_TEXT[which]}")
    return ", ".join(parts)


def refresh(new, who):
    """Works out the finished stats from scratch, in the same order and with the same limits as the game."""
    at = _member(who)
    own = {place: _get(new, "h", at + place) for place in range(0x26, 0x36, 2)}
    own[0x26], own[0x28] = min(own[0x26], 9999), min(own[0x28], 999)
    attack, defense, luck, accuracy, evasion, intelligence = (int(own[place] / 10) for place in range(0x2A, 0x36, 2))
    stats = {0x36: own[0x26], 0x38: own[0x28], 0x3A: attack, 0x3C: attack, 0x3E: attack, 0x40: defense,
             0x42: luck, 0x44: accuracy, 0x46: evasion, 0x48: intelligence}

    def add(place, value):
        most = 9999 if place == 0x36 else 3000 if 0x3A <= place <= 0x40 else 999
        stats[place] = min(stats[place] + value, most)

    def add_share(source, places, whole, share):
        for place in places:
            add(place, (own[source] * share + whole // 2) // whole)

    for slot in range(6):
        item = _get(new, "H", at + 0x4A + slot * 2)
        for place, value in zip(weapons._STATS_AT, _ALL[item].stats if item in _ALL else weapons.stats(item)):
            add(place, value)
        if item in _PERCENT:
            which, share = _PERCENT[item]
            add_share(*_SHARES[which], share)
    for skill in new[at + 0xEE:at + 0xF2]:
        if skill in _EX_SKILLS:
            which, share = _EX_SKILLS[skill]
            add_share(*_SHARES[which], share)
    for place, value in {0x26: own[0x26], 0x28: own[0x28], **stats}.items():
        struct.pack_into(">h", new, at + place, value)
    for now, most in (0x12, 0x36), (0x14, 0x38):
        struct.pack_into(">h", new, at + now, min(_get(new, "h", at + now), stats[most]))
    # The Load screen has its own copy of HP and TP.
    shown = _SHOWN + 0x98 + who * 0x1C
    if new[shown:shown + 13] == new[at:at + 13]:
        struct.pack_into(">4h", new, shown + 0xE, *(_get(new, "h", at + place) for place in (0x12, 0x36, 0x14, 0x38)))


def wear(data, who, slot, item):
    """The old piece goes to the bag. The new one comes out of it, or out of nowhere. 0 takes it off."""
    if item and not any(gear.item == item for gear in choices(who, slot)):
        raise ValueError(f"{PEOPLE[who]} can't wear {name(item)}")
    old = worn(data, who, slot)
    if old == item:
        return data

    def change(new):
        bag = _SAVE + weapons._ITEMS
        if item and new[bag + item]:
            new[bag + item] -= 1
        if old in _ALL and new[bag + old] < limit(new):
            new[bag + old] += 1
        at = _member(who)
        struct.pack_into(">H", new, at + 0x4C + slot * 2, item)
        lean = [_ALL[one].stats[7] if one in _ALL else 0 for one in (old, item)]
        new[at + _BALANCE] = (new[at + _BALANCE] - lean[0] + lean[1]) & 0xFF
        refresh(new, who)
    return _changed(data, change)


def limit(data):
    """How many of each item fit in the bag: 20, or 30 with a bonus from the Grade Shop."""
    return data[_SAVE + weapons._ITEM_LIMIT] or 20


def count(data, item):
    return data[_SAVE + weapons._ITEMS + item]


def set_count(data, items, value):
    def change(new):
        for item in items:
            new[_SAVE + weapons._ITEMS + item] = max(0, min(value, limit(new)))
    return _changed(data, change)


def gald(data):
    return _get(data, "I", _SAVE)


def set_gald(data, value):
    def change(new):
        for at in _SAVE, _SHOWN + 0x14:
            struct.pack_into(">I", new, at, max(0, min(value, MOST_GALD)))
    return _changed(data, change)


def grade(data):
    """In hundredths."""
    return _get(data, "i", _SAVE + _GRADE)


def set_grade(data, value):
    return _changed(data, lambda new: struct.pack_into(">i", new, _SAVE + _GRADE, max(0, min(value, MOST_GRADE))))


def affection(data, who):
    """How much this character likes Lloyd. Lloyd himself has none."""
    return _get(data, "h", _member(who) + _AFFECTION)


def set_affection(data, who, value):
    if who not in range(1, 9):
        raise ValueError("Lloyd has no affection")
    return _changed(data, lambda new: struct.pack_into(">h", new, _member(who) + _AFFECTION, max(0, min(value, MOST_AFFECTION))))


def mystic(data, who):
    """Whether this character's mystic arte is in the game's list of artes, where the player can put it on a button."""
    return bool(_get(data, "Q", _member(who) + _LEARNED) >> MYSTIC[who][2] & 1)


def set_mystic(data, who, on):
    """The game has these artes in its lists, but never turns them on itself. Off does what its Forget does."""
    arte, place = MYSTIC[who][1:]

    def change(new):
        at = _member(who)
        for mask in range(_LEARNED, _LEARNED + 24, 8):  # learned, seen in the menu, and allowed for the computer
            bits = _get(new, "Q", at + mask)
            struct.pack_into(">Q", new, at + mask, bits | 1 << place if on else bits & ~(1 << place))
        # Others can have it on a shortcut.
        for button in [_member(other) + button for other in range(len(PEOPLE)) for button in _BUTTONS if not on]:
            if _get(new, "H", button) == arte:
                struct.pack_into(">H", new, button, 0)
    return _changed(data, change)


def title(data, who):
    """The number of the title that this character wears."""
    return _get(data, "H", _member(who) + _TITLE) & 0xFF


def owns(data, who, number):
    return bool(_get(data, "I", _member(who) + _OWNED) >> number & 1)


def about_title(who, number):
    """What a title does, in a few words."""
    if number in COSTUMES[who]:
        return "Changes the costume"
    adds = [f"+{value if i < 2 else value / 10:g} {stat}" for i, (value, stat) in enumerate(zip(TITLES[who][number][1], _TITLE_STATS)) if value]
    return ", ".join(adds) + " at each level-up" if adds else "No bonus"


def _unlock(new, who, numbers):
    at = _member(who) + _OWNED
    struct.pack_into(">I", new, at, _get(new, "I", at) | sum(1 << number for number in numbers))


def unlock_titles(data, people):
    """Gives these characters all of their titles. They keep wearing the one they wear."""
    def change(new):
        for who in people:
            _unlock(new, who, TITLES[who])
    return _changed(data, change)


def set_title(data, who, number):
    """Unlocks a title and puts it on, with the costume that the game would choose for it."""
    if number not in TITLES[who]:
        raise ValueError(f"{PEOPLE[who]} has no title {number}.")

    def change(new):
        _unlock(new, who, [number])
        if title(new, who) == number:
            return
        if number in COSTUMES[who]:
            costume = COSTUMES[who][number]
        else:
            # The story changes what Colette and Presea normally wear.
            changed = who == 1 and _get(new, "I", _SAVE + _VARIABLES + 3 * 4) != 0 or who == 6 and not new[_SAVE + _FLAGS + 28 // 8] >> 28 % 8 & 1
            costume = 3 if changed else 0
        struct.pack_into(">H", new, _member(who) + _TITLE, who << 8 | number)
        new[_member(who) + _COSTUME] = costume
    return _changed(data, change)


def mastered(data, who):
    return sum(value >= MASTERED for value in data[_member(who) + _COOKING:][:RECIPES])


def master(data, people):
    def change(new):
        for who in people:
            new[_member(who) + _COOKING:_member(who) + _COOKING + RECIPES] = bytes([MASTERED] * RECIPES)
    return _changed(data, change)
