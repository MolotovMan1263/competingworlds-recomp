// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import org.dolphinemu.dolphinemu.recomp.BuildProgress
import java.io.File
import java.util.Date

/** The app's screens. Those without [inMenu] are opened from another screen. */
enum class HomeSection(val title: String, val inMenu: Boolean = true) {
    PLAY("Play"),
    SAVES("Saves"),
    RESOLUTION("Resolution"),
    CONTROLS("Controls"),
    DISCS("Discs"),
    ADVANCED("Advanced"),
    TEXTURES("HD textures", false),
    EXTRAS("Steam extras", false),
    EDIT("Edit", false),
    WEAPONS("Weapons", false)
}

/** One party member as the game's Load screen shows them. [id] is 1 for Lloyd to 9 for Kratos. */
data class Member(
    val id: Int, val name: String, val level: Int,
    val hp: Int, val maxHp: Int, val tp: Int, val maxTp: Int,
    /** Share of battles fought, in tenths of a percent. */
    val battleShare: Int
)

data class SaveSlot(
    val number: Int, val playTime: String, val savedAt: Date,
    val gald: Long, val encounters: Int, val maxCombo: Int, val party: List<Member>
)

/** Weapons and Fell Arm power in the save of [slot], Lloyd first. See [SaveWeapons]. */
data class WeaponState(val slot: Int, val items: List<Int>, val power: List<Int>, val awake: Boolean)

/**
 * What the Edit screen shows of the save in [slot]. [grade] is in hundredths, [cooks] is how many mastered every
 * recipe, and [mystic] is how many mystic artes are on. [titles] are unlocked, and [ex] have all of their EX Skills.
 */
data class EditState(
    val slot: Int, val gald: Int, val grade: Int, val cooks: Int, val techs: Int = 0, val titles: Int = 0, val ex: Int = 0,
    val levels: IntRange = 1..1
)

/** Everything the home screen shows. Holds no native objects, so it can be rendered in tests. */
data class HomeState(
    val scanning: Boolean = true,
    val disc1: String? = null,
    val disc2: String? = null,
    val otherRegionFound: Boolean = false,
    /** The discs of the Japanese version that were found, by number, for their voices. */
    val japaneseDiscs: Map<Int, String> = emptyMap(),
    /** Where they are heard: 0 nowhere, 1 in skits, 2 also in battles, 3 also in story scenes. */
    val japaneseVoices: Int = 0,
    /** Whether the file with the story scenes, outfits and artes of later versions is there, and whether the scenes are used. */
    val extrasReady: Boolean = false,
    val extrasComplete: Boolean = false,
    val extrasOn: Boolean = false,
    /** What everyone wears, Lloyd first. See [Outfits]. */
    val outfits: List<Int> = List(9) { 0 },
    val saves: List<SaveSlot> = emptyList(),
    val edit: EditState? = null,
    val weapons: WeaponState? = null,
    val resolution: Int = 1,
    val shape: Int = ScreenShape.WIDE,
    val textures: TextureState = TextureState(),
    val gamepad: String? = null,
    /** The input that triggers each GameCube control, e.g. Z to "R1". */
    val mapping: Map<PadControl, String> = emptyMap(),
    val symbols: Symbols = Symbols.AUTO,
    /** The kind of symbols to draw, which AUTO takes from the gamepad. */
    val symbolsShown: Symbols = Symbols.XBOX,
    /** Whether the game's own prompts show them too. */
    val gameButtons: Boolean = false,
    val touchButtons: Boolean = true,
    val showSpeed: Boolean = false,
    val skipIntro: Boolean = true,
    /** Build new shaders while playing, rather than stopping the game for them. */
    val backgroundShaders: Boolean = true,
    val backups: Int = 0,
    /** Whether the launcher uses the game's menu art, or null if it isn't there yet. */
    val discArt: Boolean? = null,
    /** The game's code still has to be built from the disc. */
    val needsBuild: Boolean = false,
    val build: BuildProgress = BuildProgress()
)

/**
 * Reads the summary block that the game keeps in each save for its own Load screen.
 * Offsets are from the start of the save data, which follows the 0x40 byte GCI header.
 */
object SaveReader {
    // Header comment, e.g. "TALES OF SYMPHONIA              No.001 Lv 43   12:35"
    private val description = Regex("""No\.\s*(\d+)\s+Lv""")
    private val slotName = Regex("""^TOS_(\d{3})""") // counted from 0
    private const val HEADER_SIZE = 0x40
    private const val GC_EPOCH_SECONDS = 946684800L // 2000-01-01, in local time

    private const val PLAY_FRAMES = 0x2050 // at 60 per second
    private const val GALD = 0x2054
    private const val ENCOUNTERS = 0x2058
    private const val MAX_COMBO = 0x205A
    private const val PARTY_ORDER = 0x205C // eight character ids, 0 for an empty place
    private const val BATTLES = 0x2098 // 32-bit count for each id, starting at 1
    private const val MEMBERS = 0x20D8 // starting at id 1
    private const val MEMBER_SIZE = 0x1C
    private const val SUMMARY_END = MEMBERS + 9 * MEMBER_SIZE

    fun read(folder: File): List<SaveSlot> =
        folder.listFiles { file -> file.name.endsWith(".gci", ignoreCase = true) }.orEmpty()
            .mapNotNull { file -> runCatching { readOne(file) }.getOrNull() }
            .sortedBy { it.number }

    fun readOne(file: File): SaveSlot? = parse(file.readBytes())

    fun parse(bytes: ByteArray): SaveSlot? {
        if (bytes.size < HEADER_SIZE + SUMMARY_END) return null
        if (String(bytes, 0, 6, Charsets.US_ASCII) != "GQSEAF") return null
        fun u8(at: Int) = bytes[HEADER_SIZE + at].toInt() and 0xFF
        fun u16(at: Int) = (u8(at) shl 8) or u8(at + 1)
        fun u32(at: Int) = (u16(at).toLong() shl 16) or u16(at + 2).toLong()

        val comment = HEADER_SIZE + u32(0x3C - HEADER_SIZE).toInt()
        if (!description.containsMatchIn(String(bytes, comment, 0x40, Charsets.ISO_8859_1))) return null
        // The game goes by the name in the header. The description keeps the slot it was first saved in.
        val slot = slotName.find(String(bytes, 8, 32, Charsets.ISO_8859_1)) ?: return null

        val encounters = u16(ENCOUNTERS)
        val party = (0 until 8).map { u8(PARTY_ORDER + it) }.filter { it in 1..9 }.map { id ->
            val at = MEMBERS + (id - 1) * MEMBER_SIZE
            val name = (0 until 12).map { u8(at + it) }.takeWhile { it != 0 }.map { it.toChar() }.joinToString("")
            Member(
                id, name, u8(at + 0x0D),
                u16(at + 0x0E), u16(at + 0x10), u16(at + 0x12), u16(at + 0x14),
                if (encounters == 0) 0 else (u32(BATTLES + 4 * (id - 1)) * 1000 / encounters).toInt().coerceAtMost(1000)
            )
        }

        val minutes = u32(PLAY_FRAMES) / 3600
        // The console clock stores local time, so undo the time zone to get an instant.
        val local = (GC_EPOCH_SECONDS + u32(0x28 - HEADER_SIZE)) * 1000
        val offset = java.util.TimeZone.getDefault().getOffset(local)
        return SaveSlot(
            slot.groupValues[1].toInt() + 1,
            "%d:%02d".format(minutes / 60, minutes % 60),
            Date(local - offset),
            u32(GALD), encounters, u16(MAX_COMBO), party
        )
    }
}

object MappingText {
    private val axes = mapOf(
        0 to "Left stick", 1 to "Left stick", 11 to "Right stick", 14 to "Right stick",
        15 to "D-pad", 16 to "D-pad", 17 to "L2", 18 to "R2", 22 to "R2", 23 to "L2"
    )
    private val token = Regex("`([^`]+)`")
    private val axis = Regex("""Axis (\d+)[+-]""")

    /** Turns an input expression such as "`Axis 17+`|`Button L2`" into "L2". */
    fun describe(expression: String): String {
        if (expression.isBlank()) return "Not set"
        val names = token.findAll(expression).map { match ->
            val name = match.groupValues[1].substringAfterLast(':')
            val axisId = axis.matchEntire(name)?.groupValues?.get(1)?.toInt()
            if (axisId != null) axes[axisId] ?: name
            else if (name in setOf("Up", "Down", "Left", "Right")) "D-pad"
            else name.removePrefix("Button ")
        }.distinct().toList()
        return if (names.isEmpty()) expression.trim() else names.joinToString(" / ")
    }
}
