// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import java.nio.ByteBuffer

/** One of the places where a character wears something. */
enum class GearSlot(val title: String, val kind: String) {
    ARMOR("Armor", "Armor"), HEAD("Head", "Head"), ARMS("Arms", "Arms"),
    FIRST("Accessory 1", "Accessory"), SECOND("Accessory 2", "Accessory")
}

/**
 * The rest of a .gci save: gear, the bag, money, Grade, affection, cooking, titles, levels, techs and EX Skills. [SaveWeapons] has the weapons.
 * Works on bytes and never touches the disk. recomp/items.py does the same for the PC launcher.
 */
object SaveItems {
    /**
     * [stats] are slash, thrust, defense, accuracy, evasion, intelligence, luck, and how far it leans towards
     * Strike (above 0) or Technical artes.
     */
    class Gear(val item: Int, private val mask: Int, val name: String, val stats: List<Int>) {
        fun fits(who: Int) = mask shr (if (who == 8) 5 else who) and 1 != 0

        /** What it does to the stats, in a few words. */
        val about: String by lazy {
            val parts = STATS.indices.filter { stats[it] != 0 }.map { "%+d %s".format(stats[it], STATS[it]) }
            (parts + listOfNotNull(percent[item]?.let { "+${it.share}% ${it.base.title}" })).joinToString(", ")
        }
    }

    class Thing(val item: Int, val name: String)

    /** A stat that some accessories raise by a percentage: where it is, what that changes, and what 100% would be. */
    private enum class Base(val title: String, val source: Int, val places: List<Int>, val whole: Int) {
        ATTACK("attack", 0x2A, listOf(0x3A, 0x3C, 0x3E), 1000), DEFENSE("defense", 0x2C, listOf(0x40), 1000),
        HP("max HP", 0x26, listOf(0x36), 100), TP("max TP", 0x28, listOf(0x38), 100),
        LUCK("luck", 0x2E, listOf(0x42), 1000), ACCURACY("accuracy", 0x30, listOf(0x44), 1000),
        EVASION("evasion", 0x32, listOf(0x46), 1000), INTELLIGENCE("intelligence", 0x34, listOf(0x48), 1000)
    }

    private class Percent(val base: Base, val share: Int)

    private val STATS = listOf("slash", "thrust", "defense", "accuracy", "evasion", "intelligence", "luck")
    private val percent = mapOf(
        398 to Percent(Base.DEFENSE, 5), 399 to Percent(Base.DEFENSE, 15), 418 to Percent(Base.ATTACK, 10),
        419 to Percent(Base.DEFENSE, 10), 454 to Percent(Base.HP, 30), 455 to Percent(Base.TP, 30)
    )

    // Strong, Tough, Sharp-eyed, Dodge, Vitality, Spirit, Lucky and Magical.
    private val exSkills = mapOf(
        1 to Percent(Base.ATTACK, 5), 2 to Percent(Base.DEFENSE, 5), 4 to Percent(Base.ACCURACY, 10), 5 to Percent(Base.EVASION, 5),
        7 to Percent(Base.HP, 5), 10 to Percent(Base.TP, 5), 19 to Percent(Base.LUCK, 10), 23 to Percent(Base.INTELLIGENCE, 5)
    )

    // The game's own item number, who can wear it (one bit each, Lloyd's is 1, and Kratos shares Zelos's), the name,
    // and then the stats as far as they aren't 0.
    private val gear: Map<String, List<Gear>> = mapOf(
        "Armor" to """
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
        "Head" to """
321 21 Leather Helm 0 0 4|322 21 Iron Helm 0 0 6|323 21 Armet Helm 0 0 10|324 21 Cross Helm 0 0 14|325 21 Duel Helm 0 0 17|
326 21 Rune Helm 0 0 20 0 0 10|327 20 Sigurd 0 0 24|328 21 Rare Helm 0 0 24|329 21 Star Helm 0 0 26|330 21 Golden Helm 0 0 30|
332 5a Ribbon 0 0 4|333 5a Blue Ribbon 0 0 10|334 5a Striped Ribbon 0 0 14|335 5a Tartan Ribbon 0 0 17|336 5a Pretty Ribbon 0 0 20|
337 5a Hairpin 0 0 24|338 5a Maid's Hairband 0 0 26|339 5a Magical Ribbon 0 0 28|340 a5 Beret 0 0 3 0 0 1|341 a5 Cleric's Hat 0 0 8 0 0 2|
342 a5 Straw Hat 0 0 10 0 0 3|343 a5 Pointed Hat 0 0 13 0 0 4|344 a5 Rune Hat 0 0 15 0 0 10|345 a5 Headband 0 0 18 10 10 5|
346 a5 Star Cap 0 0 20 0 0 10|347 a5 Aifread's Hat 0 0 21 0 0 12|348 5a Circlet 0 0 3 0 0 1|349 5a Silver Circlet 0 0 9 0 0 2|
350 5a Gold Circlet 0 0 5 0 0 4|351 5a Mythril Circlet 0 0 11 0 0 8|352 5a Rune Circlet 0 0 13 0 0 10|353 5a Holy Circlet 0 18 12 0 0 9|
354 5a Star Circlet 0 0 20 0 0 14|355 5a Elemental Circlet 0 0 25 0 0 15
""",
        "Arms" to """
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
        "Accessory" to """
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
"""
    ).mapValues { (_, text) ->
        text.trim().replace("\n", "").split("|").map { row ->
            val (item, mask, name, numbers) = Regex("""(\d+) ([0-9a-f]+) (.+?)((?: -?\d+)*)""").matchEntire(row)!!.destructured
            val stats = numbers.split(" ").filter { it.isNotEmpty() }.map { it.toInt() }
            Gear(item.toInt(), mask.toInt(16), name, List(8) { stats.getOrElse(it) { 0 } })
        }
    }
    private val all = gear.values.flatten().associateBy { it.item }

    /** What the bag can hold besides gear. Items of the story are left out on purpose. */
    val bag: Map<String, List<Thing>> = mapOf(
        "Healing" to """
1 Apple Gel|2 Lemon Gel|3 Orange Gel|4 Pineapple Gel|5 Melange Gel|6 Miracle Gel|7 Elixir|8 Energy Tablets|9 Spirit Bottle
""",
        "Battle and travel" to """
10 Panacea Bottle|11 Life Bottle|12 Miracle Bottle|13 Anti-Magic Bottle|14 Flare Bottle|15 Flanoir Potion|16 Guard Bottle|
17 Acuity Bottle|18 Syrup Bottle|19 Palma Potion|20 Shell Bottle|21 Mizuho Potion|22 Rune Bottle|23 Holy Bottle|24 Dark Bottle|
37 Magic Lens|38 All-Divide|39 Hourglass
""",
        "Herbs" to """
25 Savory|26 Sage|27 Lavender|28 Bellebane|29 Rosemary|30 Saffron|31 Red Savory|32 Red Sage|33 Red Lavender|34 Red Bellebane|
35 Red Rosemary|36 Red Saffron
""",
        "EX Gems" to """
40 EX Gem Lv1|41 EX Gem Lv2|42 EX Gem Lv3|43 EX Gem Lv4|491 Memory Gem|496 EX Gem Max
""",
        "Quartz" to """
44 Aqua Quartz|45 Green Quartz|46 Red Quartz|47 Yellow Quartz|48 Blue Quartz|49 Purple Quartz|50 Black Quartz|51 White Quartz
""",
        "Materials" to """
75 Metal Sphere|76 Magical Cloth|77 Mythril|78 Beast Fang|79 Brass|80 Beast Hide|81 White Silver|82 Black Silver|83 Mystic Herb|
84 Mermaid's Tear|515 Pellets|516 Fine Pellets|517 Super Pellets|518 Rare Pellets
""",
        "Food" to """
85 Pork|86 Beef|87 Chicken|88 Juicy Meat|89 Beef Strips|90 Snapper|91 Tuna|92 Cod|93 Squid|94 Shrimp|95 Octopus|96 Tomato|97 Bell Pepper|
98 Cucumber|99 Cabbage|100 Lettuce|101 Mushroom|102 Potato|103 Onion|104 Radish|105 Carrot|106 Strawberry|107 Banana|108 Grapes|109 Apple|
110 Lemon|111 Peach|112 Pear|113 Melon|114 Pineapple|115 Kirima|116 Amango|117 Rice|118 Barley Rice|119 Pasta|120 Panyan|121 Bread|
122 Roll|123 Purple Satay|124 White Satay|125 Red Satay|126 Black Satay|127 Egg|128 Cheese|129 Milk|130 Seaweed|131 Kelp|132 Tofu|
133 Konjac|134 Miso
"""
    ).mapValues { (_, text) ->
        text.trim().replace("\n", "").split("|").map { Thing(it.substringBefore(" ").toInt(), it.substringAfter(" ")) }
    }

    /** An arte that the game has in its lists, but never turns on itself. [place] is where it is in that list. */
    class MysticArte(val who: Int, val name: String, val arte: Int, val place: Int)

    val mysticArtes = listOf(
        MysticArte(0, "Falcon's Crest", 228, 34), MysticArte(1, "-????-", 251, 30),
        MysticArte(2, "Indignation Judgment", 248, 36), MysticArte(3, "Sacred Light", 222, 25)
    )

    /**
     * [place] is where it is in the game's list of this character's artes. [level] is what it takes, or 0 when the story gives it.
     * [kind] is T or S for the two types that a tech can grow into, and * when it is learned at that level by itself.
     * With + it is complete on the disc, but only later versions teach it. Inspect Eye isn't in the game's list, so the runtime adds it there.
     * P needs the Steam extras for what it does in battle.
     */
    class Tech(val who: Int, val place: Int, val arte: Int, val name: String, val level: Int, val kind: String)

    /** In the game's order. - is never used, or a mystic arte. */
    val techs: List<List<Tech>> = """
1 Demon Fang 1*|2 Double Demon Fang 16T|4 Fierce Demon Fang 16S|3 Demonic Chaos 50T|5 Demonic Circle 50S|6 Tiger Blade 9*|
7 Tiger Rage 27T|8 Heavy Tiger Blade 27S|9 Twin Tiger Blade 54S|10 Sonic Thrust 4*|11 Hurricane Thrust 18T|12 Super Sonic Thrust 18S|
13 Sword Rain 7*|14 Sword Rain: Alpha 21T|16 Sonic Sword Rain 21S|15 Sword Rain: Beta 58T|17 Tempest 11*|18 Omega Tempest 24T|
19 Psi Tempest 24S|20 Beast 14*|21 Raging Beast 30T|22 Hunting Beast 30S|29 Rising Falcon 40*|30 Final Justice 0P|-|-|24 Demonic Thrust 32|
23 Demonic Tiger Blade 35|26 Tempest Thrust 38|27 Tempest Beast 41|25 Raining Tiger Blade 44|28 Beast Sword Rain 47|34 Guardian 0
#
35 Ray Thrust 1*|36 Dual Ray Thrust 15T|37 Triple Ray Thrust 36T|38 Ray Satellite 15S|39 Triple Ray Satellite 36S|40 Pow Hammer 8*|
41 Pow Pow Hammer 18T|42 Hammer Rain 44T|43 Para Ball 18S|44 Torrential Para Ball 44S|45 Ring Whirlwind 12*|46 Ring Cyclone 40T|-|
48 Whirlwind Rush 40S|-|223 Item Thief 10*|224 Item Rover 28*|50 Grand Chariot 32|-|52 Stardust Cross 50|-|-|-|202 Damage Guard 0|
56 Angel Feathers 0|57 Holy Song 0|59 Sacrifice 0|58 Judgment 0
#
62 Aqua Edge 7*|63 Spread 17T|65 Aqua Laser 17S|64 Tidal Wave 38T|66 Fire Ball 1*|67 Eruption 23T|69 Flame Lance 23S|68 Explosion 56T|
70 Wind Blade 5*|71 Air Thrust 20T|73 Air Blade 20S|72 Cyclone 50T|74 Stone Blast 3*|75 Stalagmite 14T|77 Grave 14S|76 Ground Dasher 46T|
78 Lightning 9*|81 Thunder Blade 26T|79 Spark Wave 26S|80 Indignation 60T|82 Icicle 11*|83 Ice Tornado 29T|84 Freeze Lancer 29S|
85 Raging Mist 35T|90 Gravity Well 42T|88 Spiral Flare 35S|89 Thunder Arrow 40S|86 Dreaded Wave 32*|91 Atlas 48S|92 Absolute 44S|
93 Earth Bite 53S|94 Prism Sword 58S|95 Meteor Storm 0|-|-|203 Force Field 0
#
98 First Aid 1*|100 Heal 26S|119 Cure 42S|99 Nurse 26T|120 Healing Circle 42T|122 Revitalize 50T|121 Resurrection 0|123 Revive 50S|
101 Recover 12*|102 Purify 32T|103 Restore 32S|104 Dispel 16*|105 Nullify 38T|106 Anti-Magic 38S|107 Sharpness 14*|108 Acuteness 35T|
109 Keenness 35S|110 Barrier 10*|111 Field Barrier 29T|112 Permaguard 29S|116 Charge 8*|113 Photon 18*|114 Ray 46T|115 Holy Lance 46S|-|-|
203 Force Field 0|-|-|225 Inspect Eye 20+
#
125 Pyre Seal 1*|126 Power Seal 1*|127 Power Seal Pinion 37T|128 Power Seal Absolute 37S|129 Serpent Seal 34*|130 Serpent Seal Pinion 52T|
131 S. Seal Absolute 52S|132 Mirage Seal 26*|133 Mirage Seal Pinion 44T|134 M. Seal Absolute 44S|135 Life Seal 22*|136 Spirit Seal 30*|
140 Force Seal 40*|141 Demon Seal 60*|142 Purgatory Seal 48*|143 Cyclone Seal 56*|204 Guardian Seal 0|137 S. Seal: Fire 0|
229 S. Seal: Water 0|230 S. Seal: Wind 0|231 S. Seal: Light 0|138 T. Seal: Earth 0|232 T. Seal: Ice 0|233 T. Seal: Lightning 0|
234 T. Seal: Darkness 0|139 Summon: Corrine 0|235 Summon: Fire 0|236 Summon: Water 0|237 Summon: Wind 0|238 Summon: Light 0|
239 Summon: Earth 0|240 Summon: Ice 0|241 Summon: Lightning 0|242 Summon: Darkness 0|243 Summon: Origin 0|244 Summon: Birth 0|
245 Summon: Heart 0
#
207 Demon Fang 1*|208 Double Demon Fang 15T|209 Fierce Demon Fang 15S|210 Sonic Thrust 5*|211 Hurricane Thrust 28T|
212 Super Sonic Thrust 28S|145 Light Spear 23*|146 Victory Light Spear 43T|147 Light Spear Cannon 43S|148 Hell Pyre 40|
149 Lightning Blade 37|151 S. Lightning Blade 52|150 Demon Spear 49|-|-|34 Guardian 0|213 Fire Ball 1*|214 Eruption 31*|215 Wind Blade 8*|
216 Air Thrust 18*|217 Stone Blast 10*|218 Grave 34*|219 Lightning 12*|220 Thunder Blade 21*|221 First Aid 1*|117 Healing Stream 46|
118 Healing Wind 26|-|58 Judgment 0+
#
154 Destruction 1*|155 Deadly Destruction 39T|156 Infinite Destruction 56T|157 Fiery Destruction 39S|-|159 Punishment 25*|
160 Dual Punishment 36T|161 Rising Punishment 44T|162 Finality Punishment 36S|163 Infliction 1*|164 Dual Infliction 33T|
173 Endless Infliction 40T|165 Resolute Infliction 33S|-|167 Devastation 28*|168 Finite Devastation 42T|169 Mass Devastation 42S|
175 Eternal Devastation 54S|170 Fiery Infliction 48|171 Eternal Damnation 51|172 Beast 1*|-|205 Earthly Protection 0
#
192 Healer 39*|193 Chi Healer 52T|194 Grand Healer 52S|176 Crescent Moon 1*|177 Spin Kick 1*|178 Triple Kick 38*|179 Wolverine 60*|-|-|
182 Swallow Kick 31*|183 Swallow Dance 40T|184 Dragon Dance 40S|185 Eagle Dive 1*|186 Eagle Rage 43T|187 Eagle Fall 43S|
188 Rising Dragon 34*|189 Dragon Fury 46T|190 Dragon Rage 46S|191 Heaven's Charge 49*|195 Triple Rage Kick 55|196 Dragon Strike 0P|
197 Crescent Dark Moon 57*|198 Heaven Rising 0P|-|-|201 Mirage 1*|206 Bastion 0
#
207 Demon Fang 1*|208 Double Demon Fang 15T|209 Fierce Demon Fang 15S|210 Sonic Thrust 5*|211 Hurricane Thrust 28T|
212 Super Sonic Thrust 28S|145 Light Spear 23*|146 Victory Light Spear 43T|147 Light Spear Cannon 43S|148 Hell Pyre 40|
149 Lightning Blade 37|151 S. Lightning Blade 52|150 Demon Spear 49|-|-|34 Guardian 0|213 Fire Ball 1*|214 Eruption 31*|215 Wind Blade 8*|
216 Air Thrust 18*|217 Stone Blast 10*|218 Grave 34*|219 Lightning 12*|220 Thunder Blade 21*|221 First Aid 1*|117 Healing Stream 46|
118 Healing Wind 26|-|252 Judgment 0
""".split("#").mapIndexed { who, rows ->
        rows.trim().replace("\n", "").split("|").mapIndexedNotNull { place, row ->
            Regex("""(\d+) (.+) (\d+)([*TS+P]?)""").matchEntire(row)?.destructured?.let { (arte, name, level, kind) ->
                Tech(who, place, arte.toInt(), name, level.toInt(), kind)
            }
        }
    }

    /** The EXP that each level takes, from level 1. */
    private val exp = """
0 107 291 540 858 1249 1727 2297 2971 3754 4660 5693 6867 8187 9665 11306 13114 15093 17247 19580 22097 24800 27694 30783 34071 37562
41251 45130 49194 53437 57853 62446 67221 72180 77328 82669 88207 93946 99891 106044 112410 118993 125797 132826 140084 147576 155304
163273 171487 179950 188666 197640 206874 216373 226141 236182 246500 257100 267984 279157 290623 302386 314450 326820 339498 352489
365797 379426 393380 407663 422280 437233 452527 468166 484154 500495 517194 534253 551677 569470 587636 606179 625104 644413 664111
684202 704690 725579 746874 768577 790693 813226 836180 859559 883367 907609 932287 957406 982970 1008983 1035449 1062222 1089303 1116696
1144404 1172430 1200777 1229449 1258447 1287775 1317436 1347433 1377769 1408448 1439471 1470842 1502564 1534640 1567073 1599866 1633023
1666545 1700436 1734699 1769337 1804353 1839751 1875532 1911700 1948258 1985209 2022556 2060303 2098451 2137004 2175965 2215337 2255123
2295327 2335950 2376996 2418468 2460369 2502702 2545470 2588677 2632324 2676415 2720953 2765941 2811382 2857280 2903636 2950454 2997737
3045488 3093710 3142407 3191580 3241233 3291369 3341991 3393102 3444706 3496804 3549400 3602497 3656098 3710206 3764824 3819956 3875603
3931769 3988457 4045670 4103411 4161684 4220490 4279833 4339716 4400142 4461114 4522636 4584709 4647337 4710523 4774270 4838581 4903460
4968908 5034929 5101526 5168702 5236460 5304803 5373735 5443257 5513373 5584086 5655399 5727315 5799635 5872359 5945490 6019030 6092981
6167345 6242125 6317321 6392936 6468972 6545431 6622315 6699627 6777367 6855538 6934142 7013181 7092657 7172572 7252929 7333728 7414972
7496663 7578803 7661394 7744439 7827938 7911894 7996309 8081185 8166524 8252329 8338600 8425340 8512551 8600235 8688394 8777031 8866146
8955742 9045821 9136385 9227436 9318976 9411008 9503532 9596551 9690067 9999999
""".trim().split(Regex("\\s+")).map { it.toInt() }

    /** Max HP, max TP, strength, defense, intelligence, evasion and accuracy. */
    private val ownStats = listOf(0x26, 0x28, 0x2A, 0x2C, 0x34, 0x32, 0x30)

    /** For each of them: what a level-up always adds, and the most that luck adds to it. */
    private val growth = listOf(
        listOf(58, 7, 4, 2, 38, 12, 20, 4, 12, 8, 7, 6, 7, 6),
        listOf(50, 7, 6, 2, 28, 10, 18, 4, 20, 6, 6, 6, 5, 7),
        listOf(38, 10, 5, 2, 18, 10, 16, 5, 35, 7, 5, 6, 5, 5),
        listOf(40, 8, 6, 2, 22, 10, 16, 5, 36, 6, 4, 6, 4, 6),
        listOf(45, 10, 6, 2, 30, 13, 18, 6, 24, 8, 6, 7, 6, 8),
        listOf(52, 6, 5, 1, 36, 11, 19, 5, 30, 6, 6, 6, 6, 6),
        listOf(60, 8, 5, 1, 44, 10, 20, 6, 28, 4, 5, 6, 5, 6),
        listOf(52, 8, 5, 1, 36, 13, 19, 4, 30, 4, 8, 6, 8, 6),
        listOf(52, 6, 5, 1, 36, 11, 19, 5, 30, 6, 6, 6, 6, 6)
    )

    /** About what everyone has at level 1. */
    private val start = listOf(
        listOf(205, 26, 444, 160, 400, 644, 760),
        listOf(172, 32, 340, 100, 500, 680, 650),
        listOf(140, 52, 280, 81, 603, 502, 498),
        listOf(156, 47, 313, 96, 656, 406, 507),
        listOf(176, 42, 340, 100, 500, 700, 700),
        listOf(190, 42, 400, 120, 500, 500, 680),
        listOf(240, 22, 480, 200, 400, 550, 600),
        listOf(220, 30, 420, 100, 300, 680, 800),
        listOf(312, 53, 499, 181, 501, 603, 680)
    )

    /** [adds] is what a level-up adds while it is worn: HP and TP, and then in tenths the rest of [TITLE_STATS]. */
    class Title(val who: Int, val number: Int, val name: String, private val adds: List<Int>) {
        /** The costume that comes with it, or 0. */
        val costume = if (who == 8 && number != 5) 0 else COSTUMES[number] ?: 0

        /** What it does, in a few words. */
        val about: String
            get() {
                if (costume != 0) return "Changes the costume"
                val parts = adds.indices.filter { adds[it] != 0 }.map { i ->
                    val value = if (i < 2 || adds[i] % 10 == 0) "${if (i < 2) adds[i] else adds[i] / 10}" else "${adds[i] / 10}.${adds[i] % 10}"
                    "+$value ${TITLE_STATS[i]}"
                }
                return if (parts.isEmpty()) "No bonus" else "${parts.joinToString(", ")} at each level-up"
            }
    }

    private val COSTUMES = mapOf(5 to 1, 6 to 2, 7 to 4)
    private val TITLE_STATS = listOf("max HP", "max TP", "strength", "defense", "intelligence", "evasion", "accuracy")

    /** Each character's titles. In the game's order, so that the first is number 1. The empty ones were never used. */
    val titles: List<List<Title>> = """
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
""".split("#").mapIndexed { who, text ->
        text.trim().replace("\n", "").split("|").mapIndexedNotNull { i, row ->
            val (name, numbers) = Regex("""(.+?)((?: \d+)*)""").matchEntire(row)?.destructured ?: return@mapIndexedNotNull null
            Title(who, i + 1, name, numbers.split(" ").filter { it.isNotEmpty() }.map { it.toInt() })
        }
    }

    const val MOST_GALD = 99_999_999
    const val MOST_GRADE = 999_999
    const val MOST_AFFECTION = 9999
    const val MOST_LEVEL = 250
    const val RECIPES = 24
    private const val MASTERED = 8
    private const val SHOWN = 0x40 + 0x2040 // what the Load screen shows: +0x14 Gald, +0x98 a line for each character
    private const val SAVE = 0x40 + 0x2200
    private const val MEMBERS = SAVE + 0x2B8
    private const val MEMBER_SIZE = 0x118
    private const val WORN = 0x4C
    private const val AFFECTION = 0x5A
    private const val COOKING = 0xF4
    private const val BALANCE = 0x24
    private const val TITLE = 0x0E
    private const val LEVEL = 0x10
    private const val COSTUME = 0x11
    private const val HAS_EXP = 0x18
    private const val OWNED = 0x20
    private const val EX_SLOTS = 0xEA // the gems in the four slots
    private const val ANY_SKILL: Byte = 5 // an EX Gem Max there
    private const val COMBINED = 0x110 // which combinations of skills are known
    private const val ALL_COMBINED = 0xFFFFFF
    private const val FLAGS = SAVE + 3229 // of the story, one bit each
    private const val VARIABLES = SAVE + 8128 // of the story, four bytes each
    private const val LEARNED = 0x68 // three lists: learned, seen in the menu, and allowed for the computer
    private const val BUTTONS = 0xD8 // four artes of their own
    private const val SHORTCUTS = 0xE0 // two that can be someone else's ...
    private const val OWNERS = 0xE4 // ... and whose they are, from 1
    private const val ITEMS = SAVE + 0xEAD
    private const val ITEM_LIMIT = SAVE + 7712
    private const val GRADE = SAVE + 7976

    fun name(item: Int): String = all[item]?.name ?: if (item == 0) "Nothing" else "?"
    fun about(item: Int): String = all[item]?.about.orEmpty()
    fun choices(who: Int, slot: GearSlot): List<Gear> = gear.getValue(slot.kind).filter { it.fits(who) }
    fun worn(save: ByteArray, who: Int, slot: GearSlot): Int = ByteBuffer.wrap(save).getShort(wornAt(who, slot)).toInt() and 0xFFFF

    /** The old piece goes to the bag. The new one comes out of it, or out of nowhere. 0 takes it off. */
    fun wear(save: ByteArray, who: Int, slot: GearSlot, item: Int): ByteArray = SaveWeapons.change(save) { data ->
        require(item == 0 || choices(who, slot).any { it.item == item }) { "${SaveWeapons.people[who]} can't wear ${name(item)}." }
        val old = worn(save, who, slot)
        if (old == item) return@change
        fun held(which: Int) = data.get(ITEMS + which).toInt() and 0xFF
        if (item != 0 && held(item) > 0) data.put(ITEMS + item, (held(item) - 1).toByte())
        if (old in all && held(old) < limit(save)) data.put(ITEMS + old, (held(old) + 1).toByte())
        val member = MEMBERS + who * MEMBER_SIZE
        data.putShort(wornAt(who, slot), item.toShort())
        val lean = (all[item]?.stats?.get(7) ?: 0) - (all[old]?.stats?.get(7) ?: 0)
        data.put(member + BALANCE, (data.get(member + BALANCE) + lean).toByte())
        refresh(data, who)
    }

    /** Works out the finished stats from scratch, in the same order and with the same limits as the game. */
    fun refresh(data: ByteBuffer, who: Int) {
        val member = MEMBERS + who * MEMBER_SIZE
        fun own(place: Int) = data.getShort(member + place).toInt()
        data.putShort(member + 0x26, minOf(own(0x26), 9999).toShort()).putShort(member + 0x28, minOf(own(0x28), 999).toShort())
        val stats = mutableMapOf(0x36 to own(0x26), 0x38 to own(0x28))
        for (base in Base.entries) if (base.whole == 1000) for (place in base.places) stats[place] = own(base.source) / 10
        fun add(place: Int, value: Int) {
            val most = when (place) { 0x36 -> 9999; in 0x3A..0x40 -> 3000; else -> 999 }
            stats[place] = minOf(stats.getValue(place) + value, most)
        }
        fun add(bonus: Percent) {
            val base = bonus.base
            for (place in base.places) add(place, (own(base.source) * bonus.share + base.whole / 2) / base.whole)
        }
        for (slot in 0 until 6) {
            val item = own(0x4A + slot * 2) and 0xFFFF
            val adds = all[item]?.stats ?: SaveWeapons.stats(item)
            SaveWeapons.statsAt.forEachIndexed { i, place -> add(place, adds[i]) }
            percent[item]?.let { add(it) }
        }
        for (i in 0 until 4) exSkills[data.get(member + 0xEE + i).toInt() and 0xFF]?.let { add(it) }
        for ((place, value) in stats) data.putShort(member + place, value.toShort())
        for ((now, most) in listOf(0x12 to 0x36, 0x14 to 0x38)) data.putShort(member + now, minOf(own(now), own(most)).toShort())
        // The Load screen has its own copy of HP and TP.
        val shown = SHOWN + 0x98 + who * 0x1C
        if ((0 until 13).all { data.get(shown + it) == data.get(member + it) }) {
            listOf(0x12, 0x36, 0x14, 0x38).forEachIndexed { i, place -> data.putShort(shown + 0xE + i * 2, own(place).toShort()) }
        }
    }

    private fun wornAt(who: Int, slot: GearSlot) = MEMBERS + who * MEMBER_SIZE + WORN + slot.ordinal * 2

    /** How many of each item fit in the bag: 20, or 30 with a bonus from the Grade Shop. */
    fun limit(save: ByteArray): Int = (save[ITEM_LIMIT].toInt() and 0xFF).takeIf { it > 0 } ?: 20
    fun count(save: ByteArray, item: Int): Int = save[ITEMS + item].toInt() and 0xFF
    fun setCount(save: ByteArray, items: List<Int>, value: Int): ByteArray = SaveWeapons.change(save) { data ->
        for (item in items) data.put(ITEMS + item, value.coerceIn(0, limit(save)).toByte())
    }

    fun gald(save: ByteArray): Int = ByteBuffer.wrap(save).getInt(SAVE)
    fun setGald(save: ByteArray, value: Int): ByteArray = SaveWeapons.change(save) { data ->
        for (at in listOf(SAVE, SHOWN + 0x14)) data.putInt(at, value.coerceIn(0, MOST_GALD))
    }

    /** In hundredths. */
    fun grade(save: ByteArray): Int = ByteBuffer.wrap(save).getInt(GRADE)
    fun setGrade(save: ByteArray, value: Int): ByteArray = SaveWeapons.change(save) { it.putInt(GRADE, value.coerceIn(0, MOST_GRADE)) }

    /** How much this character likes Lloyd. Lloyd himself has none. */
    fun affection(save: ByteArray, who: Int): Int = ByteBuffer.wrap(save).getShort(MEMBERS + who * MEMBER_SIZE + AFFECTION).toInt()
    fun setAffection(save: ByteArray, who: Int, value: Int): ByteArray = SaveWeapons.change(save) {
        require(who in 1..8) { "Lloyd has no affection." }
        it.putShort(MEMBERS + who * MEMBER_SIZE + AFFECTION, value.coerceIn(0, MOST_AFFECTION).toShort())
    }

    /** Whether it is in the game's Tech menu, where the player can put it on a button. */
    fun mystic(save: ByteArray, one: MysticArte): Boolean =
        ByteBuffer.wrap(save).getLong(MEMBERS + one.who * MEMBER_SIZE + LEARNED) shr one.place and 1L != 0L

    /** Off does what the game's own Forget does. */
    fun setMystic(save: ByteArray, one: MysticArte, on: Boolean): ByteArray = SaveWeapons.change(save) { data ->
        if (on) teach(data, one.who, listOf(one.place)) else forget(data, one.who, one.place, one.arte)
    }

    private fun teach(data: ByteBuffer, who: Int, places: Iterable<Int>) {
        val bits = places.fold(0L) { all, place -> all or (1L shl place) }
        for (list in 0 until 3) {
            val at = MEMBERS + who * MEMBER_SIZE + LEARNED + list * 8
            data.putLong(at, data.getLong(at) or bits)
        }
    }

    private fun forget(data: ByteBuffer, who: Int, place: Int, arte: Int) {
        for (list in 0 until 3) {
            val at = MEMBERS + who * MEMBER_SIZE + LEARNED + list * 8
            data.putLong(at, data.getLong(at) and (1L shl place).inv())
        }
        // Some characters share techs, so what others have on their own buttons stays.
        for (button in 0 until 4) {
            val at = MEMBERS + who * MEMBER_SIZE + BUTTONS + button * 2
            if (data.getShort(at).toInt() == arte) data.putShort(at, 0)
        }
        // Everyone has two shortcuts, which can use someone else's techs. The game keeps whose it is next to them.
        for (other in SaveWeapons.people.indices) for (i in 0 until 2) {
            val at = MEMBERS + other * MEMBER_SIZE + SHORTCUTS + i * 2
            val owner = MEMBERS + other * MEMBER_SIZE + OWNERS + i
            if (data.getShort(at).toInt() == arte && data.get(owner).toInt() == who + 1) data.putShort(at, 0).put(owner, 0)
        }
    }

    fun knows(save: ByteArray, one: Tech): Boolean =
        ByteBuffer.wrap(save).getLong(MEMBERS + one.who * MEMBER_SIZE + LEARNED) shr one.place and 1L != 0L

    fun setTech(save: ByteArray, one: Tech, on: Boolean): ByteArray = SaveWeapons.change(save) { data ->
        if (on) teach(data, one.who, listOf(one.place)) else forget(data, one.who, one.place, one.arte)
    }

    /** All techs that take a level. The ones from the story, such as summons, have to be chosen one by one. */
    fun teachAll(save: ByteArray, people: Iterable<Int>): ByteArray = SaveWeapons.change(save) { data ->
        for (who in people) teach(data, who, techs[who].filter { it.level > 0 }.map { it.place })
    }

    fun level(save: ByteArray, who: Int): Int = save[MEMBERS + who * MEMBER_SIZE + LEVEL].toInt() and 0xFF

    /** What this character has of a stat at a level, with average luck and no titles. */
    private fun typical(who: Int, which: Int, level: Int): Int {
        val value = start[who][which] + (level - 1) * growth[who][which * 2] + (level - 1) * growth[who][which * 2 + 1] / 2
        return minOf(value, mostOf(which))
    }

    private fun mostOf(which: Int) = when (which) { 0 -> 9999; 1 -> 999; else -> 32767 }

    /** Raises or lowers the stats by what the levels are worth, and teaches what comes with them. Techs aren't forgotten. */
    fun setLevel(save: ByteArray, people: Iterable<Int>, value: Int): ByteArray = SaveWeapons.change(save) { data ->
        val new = value.coerceIn(1, MOST_LEVEL)
        for (who in people) {
            val old = level(save, who)
            if (old == new || old !in 1..MOST_LEVEL) continue
            val member = MEMBERS + who * MEMBER_SIZE
            ownStats.forEachIndexed { i, place ->
                val stat = data.getShort(member + place) - typical(who, i, old) + typical(who, i, new)
                data.putShort(member + place, stat.coerceIn(1, mostOf(i)).toShort())
            }
            val shown = SHOWN + 0x98 + who * 0x1C
            if ((0 until 13).all { data.get(shown + it) == data.get(member + it) }) data.put(shown + 13, new.toByte())
            data.put(member + LEVEL, new.toByte()).putInt(member + HAS_EXP, exp[new - 1])
            val seen = data.getLong(member + LEARNED + 8)
            teach(data, who, techs[who].filter { it.kind == "*" && it.level <= new && seen shr it.place and 1L == 0L }.map { it.place })
            data.putShort(member + 0x12, 9999).putShort(member + 0x14, 999) // refresh lowers them to the most there can be
            refresh(data, who)
        }
    }

    val exGems = listOf(40, 41, 42, 43, 496)

    /** Whether this character can choose from all of their EX Skills in all four slots, and knows every combination. */
    fun exOpen(save: ByteArray, who: Int): Boolean {
        val data = ByteBuffer.wrap(save)
        val at = MEMBERS + who * MEMBER_SIZE
        return (0 until 4).all { save[at + EX_SLOTS + it] == ANY_SKILL } && data.getInt(at + COMBINED) and ALL_COMBINED == ALL_COMBINED
    }

    /** Puts an EX Gem Max into every slot. The skills that are chosen now stay. Combinations still need the right skills. */
    fun openEx(save: ByteArray, people: Iterable<Int>): ByteArray = SaveWeapons.change(save) { data ->
        for (who in people) {
            val at = MEMBERS + who * MEMBER_SIZE
            for (slot in 0 until 4) data.put(at + EX_SLOTS + slot, ANY_SKILL)
            data.putInt(at + COMBINED, data.getInt(at + COMBINED) or ALL_COMBINED)
        }
    }

    /** The number of the title that this character wears. */
    fun title(save: ByteArray, who: Int): Int = save[MEMBERS + who * MEMBER_SIZE + TITLE + 1].toInt() and 0xFF
    fun owns(save: ByteArray, one: Title): Boolean =
        ByteBuffer.wrap(save).getInt(MEMBERS + one.who * MEMBER_SIZE + OWNED) shr one.number and 1 != 0

    private fun unlock(data: ByteBuffer, one: Title) {
        val at = MEMBERS + one.who * MEMBER_SIZE + OWNED
        data.putInt(at, data.getInt(at) or (1 shl one.number))
    }

    /** Everyone keeps wearing the title they wear. */
    fun unlockTitles(save: ByteArray): ByteArray = SaveWeapons.change(save) { data -> titles.flatten().forEach { unlock(data, it) } }

    /** Unlocks a title and puts it on, with the costume that the game would choose for it. */
    fun setTitle(save: ByteArray, one: Title): ByteArray = SaveWeapons.change(save) { data ->
        unlock(data, one)
        if (title(save, one.who) == one.number) return@change
        // The story changes what Colette and Presea normally wear.
        val changed = when (one.who) {
            1 -> data.getInt(VARIABLES + 3 * 4) != 0
            6 -> data.get(FLAGS + 28 / 8).toInt() shr 28 % 8 and 1 == 0
            else -> false
        }
        val member = MEMBERS + one.who * MEMBER_SIZE
        data.putShort(member + TITLE, (one.who shl 8 or one.number).toShort())
        data.put(member + COSTUME, (if (one.costume != 0) one.costume else if (changed) 3 else 0).toByte())
    }

    fun mastered(save: ByteArray, who: Int): Int = (0 until RECIPES).count { save[MEMBERS + who * MEMBER_SIZE + COOKING + it] >= MASTERED }
    fun master(save: ByteArray, people: Iterable<Int>): ByteArray = SaveWeapons.change(save) { data ->
        for (who in people) for (i in 0 until RECIPES) data.put(MEMBERS + who * MEMBER_SIZE + COOKING + i, MASTERED.toByte())
    }
}
