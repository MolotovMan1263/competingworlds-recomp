# SPDX-License-Identifier: GPL-3.0-or-later
"""The rest of a save: gear, the bag, money, Grade, affection, cooking, titles, mystic artes and EX Skills. weapons.py has the weapons.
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


# Each character's techs in the game's order: the number, the name and the level that it takes, or 0 when the story gives it.
# T and S are the two types that a tech can grow into, and * is learned at that level by itself. + is complete on the disc, but only
# later versions teach it. P needs the Steam extras for what it does in battle. - is never used, or a mystic arte. Inspect Eye isn't in the game's list, so the runtime adds it there.
_TECHS = """
1 Demon Fang 1*|2 Double Demon Fang 16T|4 Fierce Demon Fang 16S|3 Demonic Chaos 50T|5 Demonic Circle 50S|6 Tiger Blade 9*|7 Tiger Rage 27T|
8 Heavy Tiger Blade 27S|9 Twin Tiger Blade 54S|10 Sonic Thrust 4*|11 Hurricane Thrust 18T|12 Super Sonic Thrust 18S|13 Sword Rain 7*|
14 Sword Rain: Alpha 21T|16 Sonic Sword Rain 21S|15 Sword Rain: Beta 58T|17 Tempest 11*|18 Omega Tempest 24T|19 Psi Tempest 24S|20 Beast 14*|
21 Raging Beast 30T|22 Hunting Beast 30S|29 Rising Falcon 40*|30 Final Justice 0P|-|-|24 Demonic Thrust 32|23 Demonic Tiger Blade 35|26 Tempest Thrust 38|
27 Tempest Beast 41|25 Raining Tiger Blade 44|28 Beast Sword Rain 47|34 Guardian 0
#
35 Ray Thrust 1*|36 Dual Ray Thrust 15T|37 Triple Ray Thrust 36T|38 Ray Satellite 15S|39 Triple Ray Satellite 36S|40 Pow Hammer 8*|
41 Pow Pow Hammer 18T|42 Hammer Rain 44T|43 Para Ball 18S|44 Torrential Para Ball 44S|45 Ring Whirlwind 12*|46 Ring Cyclone 40T|-|
48 Whirlwind Rush 40S|-|223 Item Thief 10*|224 Item Rover 28*|50 Grand Chariot 32|-|52 Stardust Cross 50|-|-|-|202 Damage Guard 0|56 Angel Feathers 0|
57 Holy Song 0|59 Sacrifice 0|58 Judgment 0
#
62 Aqua Edge 7*|63 Spread 17T|65 Aqua Laser 17S|64 Tidal Wave 38T|66 Fire Ball 1*|67 Eruption 23T|69 Flame Lance 23S|68 Explosion 56T|
70 Wind Blade 5*|71 Air Thrust 20T|73 Air Blade 20S|72 Cyclone 50T|74 Stone Blast 3*|75 Stalagmite 14T|77 Grave 14S|76 Ground Dasher 46T|
78 Lightning 9*|81 Thunder Blade 26T|79 Spark Wave 26S|80 Indignation 60T|82 Icicle 11*|83 Ice Tornado 29T|84 Freeze Lancer 29S|85 Raging Mist 35T|
90 Gravity Well 42T|88 Spiral Flare 35S|89 Thunder Arrow 40S|86 Dreaded Wave 32*|91 Atlas 48S|92 Absolute 44S|93 Earth Bite 53S|94 Prism Sword 58S|
95 Meteor Storm 0|-|-|203 Force Field 0
#
98 First Aid 1*|100 Heal 26S|119 Cure 42S|99 Nurse 26T|120 Healing Circle 42T|122 Revitalize 50T|121 Resurrection 0|123 Revive 50S|101 Recover 12*|
102 Purify 32T|103 Restore 32S|104 Dispel 16*|105 Nullify 38T|106 Anti-Magic 38S|107 Sharpness 14*|108 Acuteness 35T|109 Keenness 35S|110 Barrier 10*|
111 Field Barrier 29T|112 Permaguard 29S|116 Charge 8*|113 Photon 18*|114 Ray 46T|115 Holy Lance 46S|-|-|203 Force Field 0|-|-|
225 Inspect Eye 20+
#
125 Pyre Seal 1*|126 Power Seal 1*|127 Power Seal Pinion 37T|128 Power Seal Absolute 37S|129 Serpent Seal 34*|130 Serpent Seal Pinion 52T|
131 S. Seal Absolute 52S|132 Mirage Seal 26*|133 Mirage Seal Pinion 44T|134 M. Seal Absolute 44S|135 Life Seal 22*|136 Spirit Seal 30*|
140 Force Seal 40*|141 Demon Seal 60*|142 Purgatory Seal 48*|143 Cyclone Seal 56*|204 Guardian Seal 0|137 S. Seal: Fire 0|229 S. Seal: Water 0|
230 S. Seal: Wind 0|231 S. Seal: Light 0|138 T. Seal: Earth 0|232 T. Seal: Ice 0|233 T. Seal: Lightning 0|234 T. Seal: Darkness 0|
139 Summon: Corrine 0|235 Summon: Fire 0|236 Summon: Water 0|237 Summon: Wind 0|238 Summon: Light 0|239 Summon: Earth 0|240 Summon: Ice 0|
241 Summon: Lightning 0|242 Summon: Darkness 0|243 Summon: Origin 0|244 Summon: Birth 0|245 Summon: Heart 0
#
207 Demon Fang 1*|208 Double Demon Fang 15T|209 Fierce Demon Fang 15S|210 Sonic Thrust 5*|211 Hurricane Thrust 28T|212 Super Sonic Thrust 28S|
145 Light Spear 23*|146 Victory Light Spear 43T|147 Light Spear Cannon 43S|148 Hell Pyre 40|149 Lightning Blade 37|151 S. Lightning Blade 52|
150 Demon Spear 49|-|-|34 Guardian 0|213 Fire Ball 1*|214 Eruption 31*|215 Wind Blade 8*|216 Air Thrust 18*|217 Stone Blast 10*|218 Grave 34*|
219 Lightning 12*|220 Thunder Blade 21*|221 First Aid 1*|117 Healing Stream 46|118 Healing Wind 26|-|58 Judgment 0+
#
154 Destruction 1*|155 Deadly Destruction 39T|156 Infinite Destruction 56T|157 Fiery Destruction 39S|-|159 Punishment 25*|160 Dual Punishment 36T|
161 Rising Punishment 44T|162 Finality Punishment 36S|163 Infliction 1*|164 Dual Infliction 33T|173 Endless Infliction 40T|
165 Resolute Infliction 33S|-|167 Devastation 28*|168 Finite Devastation 42T|169 Mass Devastation 42S|175 Eternal Devastation 54S|
170 Fiery Infliction 48|171 Eternal Damnation 51|172 Beast 1*|-|205 Earthly Protection 0
#
192 Healer 39*|193 Chi Healer 52T|194 Grand Healer 52S|176 Crescent Moon 1*|177 Spin Kick 1*|178 Triple Kick 38*|179 Wolverine 60*|-|-|
182 Swallow Kick 31*|183 Swallow Dance 40T|184 Dragon Dance 40S|185 Eagle Dive 1*|186 Eagle Rage 43T|187 Eagle Fall 43S|188 Rising Dragon 34*|
189 Dragon Fury 46T|190 Dragon Rage 46S|191 Heaven's Charge 49*|195 Triple Rage Kick 55|196 Dragon Strike 0P|197 Crescent Dark Moon 57*|198 Heaven Rising 0P|-|-|201 Mirage 1*|206 Bastion 0
#
207 Demon Fang 1*|208 Double Demon Fang 15T|209 Fierce Demon Fang 15S|210 Sonic Thrust 5*|211 Hurricane Thrust 28T|212 Super Sonic Thrust 28S|
145 Light Spear 23*|146 Victory Light Spear 43T|147 Light Spear Cannon 43S|148 Hell Pyre 40|149 Lightning Blade 37|151 S. Lightning Blade 52|
150 Demon Spear 49|-|-|34 Guardian 0|213 Fire Ball 1*|214 Eruption 31*|215 Wind Blade 8*|216 Air Thrust 18*|217 Stone Blast 10*|218 Grave 34*|
219 Lightning 12*|220 Thunder Blade 21*|221 First Aid 1*|117 Healing Stream 46|118 Healing Wind 26|-|252 Judgment 0
"""
# The EXP that each level takes, from level 1.
_EXP = [int(number) for number in """
0 107 291 540 858 1249 1727 2297 2971 3754 4660 5693 6867 8187 9665 11306 13114 15093 17247 19580 22097 24800 27694 30783 34071 37562 41251 45130
49194 53437 57853 62446 67221 72180 77328 82669 88207 93946 99891 106044 112410 118993 125797 132826 140084 147576 155304 163273 171487 179950 188666
197640 206874 216373 226141 236182 246500 257100 267984 279157 290623 302386 314450 326820 339498 352489 365797 379426 393380 407663 422280 437233
452527 468166 484154 500495 517194 534253 551677 569470 587636 606179 625104 644413 664111 684202 704690 725579 746874 768577 790693 813226 836180
859559 883367 907609 932287 957406 982970 1008983 1035449 1062222 1089303 1116696 1144404 1172430 1200777 1229449 1258447 1287775 1317436 1347433
1377769 1408448 1439471 1470842 1502564 1534640 1567073 1599866 1633023 1666545 1700436 1734699 1769337 1804353 1839751 1875532 1911700 1948258
1985209 2022556 2060303 2098451 2137004 2175965 2215337 2255123 2295327 2335950 2376996 2418468 2460369 2502702 2545470 2588677 2632324 2676415
2720953 2765941 2811382 2857280 2903636 2950454 2997737 3045488 3093710 3142407 3191580 3241233 3291369 3341991 3393102 3444706 3496804 3549400
3602497 3656098 3710206 3764824 3819956 3875603 3931769 3988457 4045670 4103411 4161684 4220490 4279833 4339716 4400142 4461114 4522636 4584709
4647337 4710523 4774270 4838581 4903460 4968908 5034929 5101526 5168702 5236460 5304803 5373735 5443257 5513373 5584086 5655399 5727315 5799635
5872359 5945490 6019030 6092981 6167345 6242125 6317321 6392936 6468972 6545431 6622315 6699627 6777367 6855538 6934142 7013181 7092657 7172572
7252929 7333728 7414972 7496663 7578803 7661394 7744439 7827938 7911894 7996309 8081185 8166524 8252329 8338600 8425340 8512551 8600235 8688394
8777031 8866146 8955742 9045821 9136385 9227436 9318976 9411008 9503532 9596551 9690067 9999999
""".split()]


class Tech:
    def __init__(self, row):
        self.arte, self.name, self.level, self.kind = re.fullmatch(r"(\d+) (.+) (\d+)([*TS+P]?)", row).groups()
        self.arte, self.level = int(self.arte), int(self.level)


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
EX_GEMS = 40, 41, 42, 43, 496
# Characters with a mystic arte: its name, its number, and its place in the game's list of this character's artes.
MYSTIC = {0: ("Falcon's Crest", 228, 34), 1: ("-????-", 251, 30), 2: ("Indignation Judgment", 248, 36), 3: ("Sacred Light", 222, 25)}
# For each character: the number of a title, and then its name and numbers.
TITLES = [{i: (row[1], [int(n) for n in row[2].split()]) for i, text in enumerate(_rows(one), 1) if (row := re.fullmatch(r"(.+?)((?: \d+)*)", text))}
          for one in _TITLES.split("#")]
# For each character: the place of a tech in the game's list, and the tech.
TECHS = [{place: Tech(row) for place, row in enumerate(_rows(one)) if row != "-"} for one in _TECHS.split("#")]
# For max HP, max TP, strength, defense, intelligence, evasion and accuracy: what a level-up always adds, and the most that luck adds to it.
_OWN_STATS = 0x26, 0x28, 0x2A, 0x2C, 0x34, 0x32, 0x30
_GROWTH = [(58, 7, 4, 2, 38, 12, 20, 4, 12, 8, 7, 6, 7, 6), (50, 7, 6, 2, 28, 10, 18, 4, 20, 6, 6, 6, 5, 7),
           (38, 10, 5, 2, 18, 10, 16, 5, 35, 7, 5, 6, 5, 5), (40, 8, 6, 2, 22, 10, 16, 5, 36, 6, 4, 6, 4, 6),
           (45, 10, 6, 2, 30, 13, 18, 6, 24, 8, 6, 7, 6, 8), (52, 6, 5, 1, 36, 11, 19, 5, 30, 6, 6, 6, 6, 6),
           (60, 8, 5, 1, 44, 10, 20, 6, 28, 4, 5, 6, 5, 6), (52, 8, 5, 1, 36, 13, 19, 4, 30, 4, 8, 6, 8, 6),
           (52, 6, 5, 1, 36, 11, 19, 5, 30, 6, 6, 6, 6, 6)]
# About what everyone has at level 1.
_START = [(205, 26, 444, 160, 400, 644, 760), (172, 32, 340, 100, 500, 680, 650), (140, 52, 280, 81, 603, 502, 498), (156, 47, 313, 96, 656, 406, 507),
         (176, 42, 340, 100, 500, 700, 700), (190, 42, 400, 120, 500, 500, 680), (240, 22, 480, 200, 400, 550, 600),
         (220, 30, 420, 100, 300, 680, 800), (312, 53, 499, 181, 501, 603, 680)]
COSTUMES = [{5: 1, 6: 2, 7: 4}] * 8 + [{5: 1}]  # titles that change the costume, and to which one
_TITLE_STATS = "max HP", "max TP", "strength", "defense", "intelligence", "evasion", "accuracy"
PERCENT_TEXT = {_ATTACK: "attack", _DEFENSE: "defense", _HP: "max HP", _TP: "max TP"}

MOST_GALD, MOST_GRADE, MOST_AFFECTION, MOST_LEVEL, MASTERED, RECIPES = 99_999_999, 999_999, 9999, 250, 8, 24
_SAVE, _GRADE, _AFFECTION, _COOKING, _BALANCE = weapons._SAVE, 7976, 0x5A, 0xF4, 0x24
_LEARNED, _BUTTONS, _SHORTCUTS, _OWNERS = 0x68, range(0xD8, 0xE0, 2), 0xE0, 0xE4
_MASKS = range(_LEARNED, _LEARNED + 24, 8)  # techs that are learned, seen in the menu, and allowed for the computer
_TITLE, _LEVEL, _COSTUME, _HAS_EXP, _OWNED = 0x0E, 0x10, 0x11, 0x18, 0x20
_EX_SLOTS, _ANY_SKILL, _COMBINED = 0xEA, 5, 0x110  # the gems in the four slots, an EX Gem Max there, and which combinations are known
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
    return _changed(data, lambda new: _teach(new, who, [place]) if on else _forget(new, who, place, arte))


def _teach(new, who, places):
    for mask in _MASKS:
        at = _member(who) + mask
        struct.pack_into(">Q", new, at, _get(new, "Q", at) | sum(1 << place for place in places))


def _forget(new, who, place, arte):
    for mask in _MASKS:
        at = _member(who) + mask
        struct.pack_into(">Q", new, at, _get(new, "Q", at) & ~(1 << place))
    # Some characters share techs, so what others have on their own buttons stays.
    for button in _BUTTONS:
        if _get(new, "H", _member(who) + button) == arte:
            struct.pack_into(">H", new, _member(who) + button, 0)
    # Everyone has two shortcuts, which can use someone else's techs. The game keeps whose it is next to them.
    for other in range(len(PEOPLE)):
        for i in range(2):
            shortcut, owner = _member(other) + _SHORTCUTS + i * 2, _member(other) + _OWNERS + i
            if _get(new, "H", shortcut) == arte and new[owner] == who + 1:
                struct.pack_into(">H", new, shortcut, 0)
                new[owner] = 0


def knows(data, who, place):
    return bool(_get(data, "Q", _member(who) + _LEARNED) >> place & 1)


def set_tech(data, who, place, on):
    tech = TECHS[who][place]
    return _changed(data, lambda new: _teach(new, who, [place]) if on else _forget(new, who, place, tech.arte))


def teach_all(data, people):
    """All techs that take a level. The ones from the story, such as summons, have to be chosen one by one."""
    def change(new):
        for who in people:
            _teach(new, who, [place for place, tech in TECHS[who].items() if tech.level])
    return _changed(data, change)


def level(data, who):
    return data[_member(who) + _LEVEL]


def _typical(who, which, now):
    """What this character has of a stat at a level, with average luck and no titles."""
    always, luck = _GROWTH[who][which * 2:which * 2 + 2]
    value = _START[who][which] + (now - 1) * always + (now - 1) * luck // 2
    return min(value, (9999, 999)[which]) if which < 2 else value


def set_level(data, people, value):
    """Raises or lowers the stats by what the levels are worth, and teaches what comes with them. Techs aren't forgotten."""
    value = max(1, min(value, MOST_LEVEL))

    def change(new):
        for who in people:
            at, old = _member(who), level(new, who)
            if old == value or old not in range(1, MOST_LEVEL + 1):
                continue
            for which, place in enumerate(_OWN_STATS):
                stat = _get(new, "h", at + place) - _typical(who, which, old) + _typical(who, which, value)
                struct.pack_into(">h", new, at + place, max(1, min(stat, (9999, 999)[which] if which < 2 else 32767)))
            shown = _SHOWN + 0x98 + who * 0x1C
            if new[shown:shown + 13] == new[at:at + 13]:
                new[shown + 13] = value
            new[at + _LEVEL] = value
            struct.pack_into(">I", new, at + _HAS_EXP, _EXP[value - 1])
            seen = _get(new, "Q", at + _MASKS[1])
            _teach(new, who, [place for place, tech in TECHS[who].items() if tech.kind == "*" and tech.level <= value and not seen >> place & 1])
            struct.pack_into(">hh", new, at + 0x12, 9999, 999)  # refresh lowers them to the most there can be
            refresh(new, who)
    return _changed(data, change)


def ex_open(data, who):
    """Whether this character can choose from all of their EX Skills in all four slots, and knows every combination."""
    at = _member(who)
    return data[at + _EX_SLOTS:at + _EX_SLOTS + 4] == bytes([_ANY_SKILL] * 4) and _get(data, "I", at + _COMBINED) & 0xFFFFFF == 0xFFFFFF


def open_ex(data, people):
    """Puts an EX Gem Max into every slot. The skills that are chosen now stay. Combinations still need the right skills."""
    def change(new):
        for who in people:
            at = _member(who)
            new[at + _EX_SLOTS:at + _EX_SLOTS + 4] = bytes([_ANY_SKILL] * 4)
            struct.pack_into(">I", new, at + _COMBINED, _get(new, "I", at + _COMBINED) | 0xFFFFFF)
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
