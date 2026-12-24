// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import java.nio.ByteBuffer

/**
 * Weapons in a .gci save: who holds what, and how strong the Fell Arms are.
 * Works on bytes and never touches the disk. recomp/weapons.py does the same for the PC launcher.
 */
object SaveWeapons {
    val people = listOf("Lloyd", "Colette", "Genis", "Raine", "Sheena", "Zelos", "Presea", "Regal", "Kratos")

    class Weapon(val item: Int, val name: String, val stats: List<Int>) {
        val fell = item in FELL_ARMS
        /** The better of slash and thrust. */
        val attack = maxOf(stats[0], stats[1])
    }

    // In the order of the game's own item numbers. After each name: slash, thrust, defense, accuracy, evasion,
    // intelligence and luck, as far as they aren't 0.
    private const val FIRST = 135
    private val FELL_ARMS = setOf(158, 174, 189, 204, 218, 227, 241, 257, 273)
    private val table = """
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
""".replace("\n", "").split("|").mapIndexed { i, row ->
        val parts = Regex("""(.+?)((?: -?\d+)*)""").matchEntire(row)!!.groupValues
        val stats = parts[2].split(" ").filter { it.isNotEmpty() }.map { it.toInt() }
        Weapon(FIRST + i, parts[1], List(7) { stats.getOrElse(it) { 0 } })
    }
    private val zelos = 219..241 // Kratos uses the same ones
    private val kinds = listOf(135..158, 159..174, 175..189, 190..204, 205..218, zelos, 242..257, 258..273, zelos)
    val statsAt = listOf(0x3C, 0x3E, 0x40, 0x44, 0x46, 0x48, 0x42) // in a member

    const val MOST_POWER = 5000 // the game stops counting there
    private const val SUMMED = 0x40 + 0x2040
    private const val WORDS = 2677
    private const val SUMMARY_WORDS = 102
    private const val SAVE = 0x40 + 0x2200
    private const val MEMBERS = SAVE + 0x2B8
    private const val MEMBER_SIZE = 0x118
    private const val WEAPON = 0x4A
    private const val ITEMS = SAVE + 0xEAD
    private const val ITEM_LIMIT = SAVE + 7712
    private const val KILLS = SAVE + 7806
    private const val AWAKE = SAVE + 3229 + 1018 / 8 // set when the quest for the Fell Arms is done
    private const val AWAKE_BIT = 1 shl 1018 % 8

    /** What [who], counted from 0, can use. */
    fun choices(who: Int): List<Weapon> = kinds[who].map { table[it - FIRST] }

    fun name(item: Int): String = table.getOrNull(item - FIRST)?.name ?: if (item == 0) "None" else "?"

    fun stats(item: Int): List<Int> = table.getOrNull(item - FIRST)?.stats ?: List(7) { 0 }

    fun read(save: ByteArray, slot: Int): WeaponState? {
        if (!usable(save)) return null
        val data = ByteBuffer.wrap(save)
        return WeaponState(
            slot, people.indices.map { data.getShort(weaponAt(it)).toInt() and 0xFFFF },
            people.indices.map { data.getShort(KILLS + it * 2).toInt() and 0xFFFF }, save[AWAKE].toInt() and AWAKE_BIT != 0
        )
    }

    /** The old weapon goes to the bag. The new one comes out of it, or out of nowhere. */
    fun equip(save: ByteArray, who: Int, item: Int): ByteArray = change(save) { data ->
        require(item in kinds[who]) { "${people[who]} can't use ${name(item)}." }
        val old = data.getShort(weaponAt(who)).toInt() and 0xFFFF
        if (old == item) return@change
        fun held(which: Int) = data.get(ITEMS + which).toInt() and 0xFF
        if (held(item) > 0) data.put(ITEMS + item, (held(item) - 1).toByte())
        val limit = (data.get(ITEM_LIMIT).toInt() and 0xFF).takeIf { it > 0 } ?: 20
        if (table.getOrNull(old - FIRST) != null && held(old) < limit) data.put(ITEMS + old, (held(old) + 1).toByte())
        data.putShort(weaponAt(who), item.toShort())
        // The game keeps the finished stats, and only works them out again when you change something in its menu.
        SaveItems.refresh(data, who)
    }

    fun setPower(save: ByteArray, who: Int, value: Int): ByteArray =
        change(save) { it.putShort(KILLS + who * 2, value.coerceIn(0, MOST_POWER).toShort()) }

    fun setAwake(save: ByteArray, on: Boolean): ByteArray = change(save) {
        val now = it.get(AWAKE).toInt()
        it.put(AWAKE, (if (on) now or AWAKE_BIT else now and AWAKE_BIT.inv()).toByte())
    }

    private fun weaponAt(who: Int) = MEMBERS + who * MEMBER_SIZE + WEAPON

    /** False for a save whose checksums are wrong. The game refuses those as well. */
    fun usable(save: ByteArray): Boolean {
        if (save.size < SUMMED + WORDS * 4) return false
        val data = ByteBuffer.wrap(save)
        return data.getInt(SUMMED) == sum(data, WORDS) && data.getInt(SUMMED + 4) == sum(data, SUMMARY_WORDS)
    }

    private fun sum(data: ByteBuffer, words: Int) = (2 until words).sumOf { data.getInt(SUMMED + it * 4) }

    /** Writes the checksums, which makes any change acceptable to the game. */
    fun sign(save: ByteArray): ByteArray = save.also {
        val data = ByteBuffer.wrap(it)
        data.putInt(SUMMED, sum(data, WORDS)).putInt(SUMMED + 4, sum(data, SUMMARY_WORDS))
    }

    /** For [SaveItems] too: refuses a damaged save, and leaves the original as it is. */
    fun change(save: ByteArray, what: (ByteBuffer) -> Unit): ByteArray {
        require(usable(save)) { "This save is damaged." }
        return sign(save.copyOf().also { what(ByteBuffer.wrap(it)) })
    }
}
