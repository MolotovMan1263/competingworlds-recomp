// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.view.KeyEvent
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.EmulatedController
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bits of the SymphoniaCheats setting, with the values from Core/Symphonia.h. */
object Cheats {
    const val HP = 0x01
    const val TP = 0x02
    const val FEW_ENEMIES = 0x10
    const val MANY_ENEMIES = 0x20
    const val SAVE_ANYWHERE = 0x40
    const val UNISON = 0x80
    private const val ENEMIES = FEW_ENEMIES or MANY_ENEMIES

    /** The ones that are simply on or off. */
    val switches = listOf(
        Triple("hp", "Infinite HP", HP), Triple("tp", "Infinite TP", TP),
        Triple("unison", "Full Unison gauge", UNISON), Triple("save", "Save anywhere", SAVE_ANYWHERE)
    )

    fun enemies(cheats: Int) = when (cheats and ENEMIES) {
        FEW_ENEMIES -> "Fewer"
        MANY_ENEMIES -> "More"
        else -> "Normal"
    }

    fun nextEnemies(cheats: Int) = (cheats and ENEMIES.inv()) or when (cheats and ENEMIES) {
        0 -> FEW_ENEMIES
        FEW_ENEMIES -> MANY_ENEMIES
        else -> 0
    }
}

/** Changes that are made once and stay in the save data. The order is that of Symphonia::Gift. */
enum class Gift(val title: String, val hint: String) {
    GALD("Max Gald", "Sets your Gald to 99,999,999."),
    GRADE("Max Grade", "Sets your Grade to 9,999.99."),
    COOKING("Master cooking", "Everyone masters every recipe.")
}

/** How much a character likes Lloyd. [id] is 2 for Colette to 9 for Kratos. */
data class Affection(val id: Int, val name: String, val value: Int) {
    companion object {
        const val MAX = 9999

        /** The value that puts [id] ahead of everyone else, or null if that is already so. */
        fun toLead(all: List<Affection>, id: Int): Int? {
            val best = all.filter { it.id != id }.maxOfOrNull { it.value } ?: return null
            val own = all.firstOrNull { it.id == id }?.value ?: return null
            return if (own > best || own >= MAX) null else (best + 50).coerceAtMost(MAX)
        }
    }
}

/** Speeds the game up: while L1 is held, or until it is tapped again. */
object FastForward {
    const val SPEED = 3f
    private const val TAP_MS = 250

    /** Replaced in tests. */
    var setSpeed: (Float) -> Unit = NativeLibrary::SetSymphoniaSpeed

    var locked = false
        private set
    private var held = false
    private var pressedAt = 0L

    /** False when L1 has been given to a game button. */
    var usesL1: Boolean
        get() = freeL1 ?: isL1Free().also { freeL1 = it }
        set(value) {
            freeL1 = value
        }
    private var freeL1: Boolean? = null

    val active get() = locked || held

    fun lock(on: Boolean) {
        locked = on
        apply()
    }

    /** Stops a hold whose release might never arrive, such as when a menu opens. */
    fun release() {
        if (!held) return
        held = false
        apply()
    }

    /** Call when the game appears, because the buttons may have changed. */
    fun checkButton() {
        freeL1 = null
    }

    /** A new game starts at normal speed by itself. */
    fun reset() {
        locked = false
        held = false
    }

    private fun isL1Free() = PadControl.entries.none { control ->
        val group = EmulatedController.getGcPad(0).getGroup(control.group)
        control.inputs.any { "Button L1" in group.getControl(it).getControlReference().getExpression() }
    }

    /** Returns true if this was the fast forward button. */
    fun takeKey(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BUTTON_L1 || !usesL1) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            held = true
            pressedAt = event.eventTime
            apply()
        } else if (event.action == KeyEvent.ACTION_UP && held) {
            held = false
            if (event.eventTime - pressedAt < TAP_MS) locked = !locked
            apply()
        }
        return true
    }

    private fun apply() = setSpeed(if (active) SPEED else 1f)
}

/** Older versions of the saves, which Core/HW/GCMemcard/GCMemcardDirectory.cpp keeps when the game saves. */
data class SaveBackup(val file: File, val target: String, val replacedAt: Date, val save: SaveSlot) {
    companion object {
        private val pattern = Regex("""(.+)_(\d{8}-\d{6})\.gci""")
        private fun format() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)

        /** Newest first. */
        fun list(folder: File): List<SaveBackup> = folder.listFiles().orEmpty().mapNotNull { file ->
            val match = pattern.matchEntire(file.name) ?: return@mapNotNull null
            val save = runCatching { SaveReader.readOne(file) }.getOrNull() ?: return@mapNotNull null
            SaveBackup(file, match.groupValues[1] + ".gci", format().parse(match.groupValues[2])!!, save)
        }.sortedByDescending { it.replacedAt }
    }

    /** Puts this version back into its slot, and keeps the current one as a backup. Only while the game isn't running. */
    fun restore(card: File) {
        // The slot's file may have another name by now, and the game only loads one for each slot.
        val now = SaveTransfer.find(card, save.number) ?: File(card, target)
        SaveTransfer.replace(file.readBytes(), now, file.parentFile!!)
    }
}
