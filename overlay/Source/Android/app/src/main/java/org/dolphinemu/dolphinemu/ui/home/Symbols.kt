// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.InputDevice
import androidx.preference.PreferenceManager

/** Whose button symbols the launcher shows. AUTO goes by the gamepad. */
enum class Symbols(val title: String) {
    AUTO("Auto"), PLAYSTATION("PS"), XBOX("Xbox"), NINTENDO("Switch");

    val next get() = entries[(ordinal + 1) % entries.size]

    /** For the pictures in buttons.txt. */
    private val key get() = when (this) {
        PLAYSTATION -> "playstation"
        NINTENDO -> "nintendo"
        else -> "xbox"
    }

    /** The picture's name for one of [MappingText]'s names, or null if there is none. */
    fun picture(input: String): String? {
        val name = PICTURES[input] ?: return null
        return if (name in SHARED) name else "$key $name"
    }

    /** The runtime's SymphoniaButtons setting, which puts these symbols in the game's own prompts. */
    fun forGame(mapping: Map<PadControl, String>): String =
        (listOf(key) + GAME_ORDER.map { control ->
            mapping[control].orEmpty().split(" / ").firstNotNullOfOrNull(PICTURES::get) ?: "-"
        }).joinToString(" ")

    /** A button's name on this kind of gamepad, for use in a sentence. */
    fun word(input: String) = WORDS[input]?.get(maxOf(ordinal, 1) - 1) ?: input

    companion object {
        private const val KEY = "symphonia_symbols"
        private const val KEY_GAME = "symphonia_game_buttons"
        private val SHARED = setOf("LS", "RS", "DPAD")
        private val PICTURES = mapOf(
            "A" to "S", "B" to "E", "X" to "W", "Y" to "N", "L1" to "L1", "R1" to "R1", "L2" to "L2", "R2" to "R2",
            "L3" to "L3", "R3" to "R3", "Start" to "START", "Select" to "BACK",
            "Left stick" to "LS", "Right stick" to "RS", "D-pad" to "DPAD"
        )
        private val GAME_ORDER = listOf(
            PadControl.A, PadControl.B, PadControl.X, PadControl.Y, PadControl.Z, PadControl.L, PadControl.R,
            PadControl.START, PadControl.STICK, PadControl.C_STICK, PadControl.DPAD
        )

        /** Whether the game's own prompts show these symbols too. Choosing a set is enough to turn it on. */
        fun inGame(context: Context) =
            PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY_GAME, chosen(context) != AUTO)

        fun setInGame(context: Context, on: Boolean) =
            PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(KEY_GAME, on).apply()
        // Android's name for each, then the one on PlayStation, Xbox and Nintendo gamepads
        private val WORDS = mapOf(
            "L1" to listOf("L1", "LB", "L"), "R1" to listOf("R1", "RB", "R"),
            "L2" to listOf("L2", "LT", "ZL"), "R2" to listOf("R2", "RT", "ZR"),
            "L3" to listOf("L3", "L3", "LS"), "R3" to listOf("R3", "R3", "RS"),
            "Start" to listOf("Options", "Menu", "+"), "Select" to listOf("Create", "View", "-"),
            "Mode" to listOf("PS", "Xbox", "Home")
        )

        fun chosen(context: Context) =
            PreferenceManager.getDefaultSharedPreferences(context).getString(KEY, null)
                .let { name -> entries.firstOrNull { it.name == name } } ?: AUTO

        fun choose(context: Context, symbols: Symbols) =
            PreferenceManager.getDefaultSharedPreferences(context).edit().putString(KEY, symbols.name).apply()

        /** The kind to draw for [gamepad]: never AUTO. */
        fun shown(chosen: Symbols, gamepad: InputDevice?) = when {
            chosen != AUTO -> chosen
            gamepad?.vendorId == 0x054C -> PLAYSTATION
            gamepad?.vendorId == 0x057E || gamepad?.vendorId == AYN -> NINTENDO
            else -> XBOX
        }

        private const val AYN = 0x2020
        private val SWAPPED = mapOf("A" to "B", "B" to "A", "X" to "Y", "Y" to "X")

        /**
         * Android's button names stand for places: A is the lowest one. Some gamepads go by the letters printed on
         * them instead, where B is the lowest. This turns a [MappingText] of theirs into places.
         */
        fun places(text: String, byLetter: Boolean) =
            if (byLetter) text.split(" / ").joinToString(" / ") { SWAPPED[it] ?: it } else text

        // Handhelds have a setting for this and pretend to be other gamepads, so only the player can tell.
        private fun lowestKey(vendor: Int, product: Int) = "symphonia_lowest_%04x_%04x".format(vendor, product)

        /** Whether the player has shown which button is the lowest on this kind of gamepad. */
        fun knowsLowest(context: Context, vendor: Int, product: Int) =
            PreferenceManager.getDefaultSharedPreferences(context).contains(lowestKey(vendor, product))

        fun setLowest(context: Context, vendor: Int, product: Int, isB: Boolean) =
            PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(lowestKey(vendor, product), isB).apply()

        /** Whether B is the lowest button. A guess until the player has shown it. */
        fun byLetter(context: Context, vendor: Int, product: Int) =
            PreferenceManager.getDefaultSharedPreferences(context).getBoolean(lowestKey(vendor, product), vendor == AYN)

        fun shown(context: Context) = shown(chosen(context), gamepad())

        fun gamepad(): InputDevice? = InputDevice.getDeviceIds().asSequence()
            .mapNotNull(InputDevice::getDevice)
            .firstOrNull { !it.isVirtual && it.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD }
    }
}

/** Draws the buttons of modern gamepads, by the names that [MappingText] gives them. */
class SymbolPainter(context: Context) {
    private val pictures = pictures(context)

    /** False without drawing anything if [text] has an input without a picture, or it doesn't fit in [room]. */
    fun draw(canvas: Canvas, text: String, kind: Symbols, x: Float, y: Float, size: Float, room: Float): Boolean {
        val found = text.split(" / ").map { pictures[kind.picture(it) ?: return false] ?: return false }
        // Pixel art looks best when each of its pixels is as large as the others.
        val side = maxOf(1, Math.round(size / SIZE)) * SIZE
        val gap = side / 6
        if (found.size * side + (found.size - 1) * gap > room) return false
        found.forEachIndexed { i, picture ->
            val left = x.toInt() + i * (side + gap)
            val top = (y - side / 2f).toInt()
            canvas.drawBitmap(picture, null, Rect(left, top, left + side, top + side), null)
        }
        return true
    }

    companion object {
        private const val SIZE = 24
        private var loaded: Map<String, Bitmap>? = null

        /** Drawn by recomp/pixels.py. The first line has the colors, and each letter of a picture is one of them. */
        fun pictures(context: Context): Map<String, Bitmap> = loaded ?: run {
            val lines = context.assets.open("buttons.txt").bufferedReader().use { it.readLines() }
            val letters = ('A'..'Z') + ('a'..'z') + ('0'..'9')
            val colors = letters.zip(lines[0].split(" ")).associate { (letter, hex) -> letter to (0xFF000000 or hex.toLong(16)).toInt() }
            lines.drop(1).associate { line ->
                val (name, pixels) = line.split("\t")
                name to Bitmap.createBitmap(IntArray(SIZE * SIZE) { colors[pixels[it]] ?: 0 }, SIZE, SIZE, Bitmap.Config.ARGB_8888)
            }.also { loaded = it }
        }
    }
}
