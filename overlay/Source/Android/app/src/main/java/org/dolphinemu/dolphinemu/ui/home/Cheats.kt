// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.os.Handler
import android.os.Looper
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
    const val FAST_UNISON = 0x04
    const val FEW_ENEMIES = 0x10
    const val MANY_ENEMIES = 0x20
    const val SAVE_ANYWHERE = 0x40
    const val UNISON = 0x80
    private const val ENEMIES = FEW_ENEMIES or MANY_ENEMIES

    /** The ones that are simply on or off. */
    val switches = listOf(
        Triple("hp", "Infinite HP", HP), Triple("tp", "Infinite TP", TP),
        Triple("unison", "Full Unison gauge", UNISON), Triple("fast", "Faster Unison gauge", FAST_UNISON),
        Triple("save", "Save anywhere", SAVE_ANYWHERE)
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

/** The button for the second set of artes. Where the game uses it, it comes before the app's own buttons. */
object SecondArtes {
    /** Replaced in tests. */
    var takes: (String) -> Boolean = { input ->
        NativeLibrary.UsesSecondArtes() && input in PadControl.ARTES.expressions().first()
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

    private fun isL1Free() = isFree("Button L1")

    /** Returns true if this was the fast forward button. */
    fun takeKey(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BUTTON_L1 || !usesL1) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !SecondArtes.takes("Button L1")) {
            held = true
            pressedAt = event.eventTime
            apply()
        } else if (event.action == KeyEvent.ACTION_UP && held) {
            held = false
            if (event.eventTime - pressedAt < TAP_MS) locked = !locked
            apply()
            return true
        }
        return held
    }

    private fun apply() = setSpeed(if (active) SPEED else 1f)
}

private fun PadControl.expressions(): List<String> {
    val group = EmulatedController.getGcPad(0).getGroup(group)
    return inputs.map { group.getControl(it).getControlReference().getExpression() }
}

/** Whether no button of a real GameCube pad uses this input. */
private fun isFree(input: String) =
    PadControl.entries.none { control -> control != PadControl.ARTES && control.expressions().any { input in it } }

/** One save that can be made anywhere: holding L3 makes it and holding R3 goes back to it. */
object QuickSave {
    const val HOLD_MS = 1000L

    /** Replaced in tests. */
    var save: () -> Int = NativeLibrary::QuickSaveSymphonia
    var load: () -> Int = NativeLibrary::QuickLoadSymphonia
    var background: (() -> Unit) -> Unit = { work -> Thread(work).start() }

    private val handler = Handler(Looper.getMainLooper())
    private val answer = Handler(Looper.getMainLooper())
    private var busy = false
    private var pressed = 0
    private val free = mutableMapOf<Int, Boolean>()

    /** False when the button has been given to a game button. */
    fun uses(key: Int) = free.getOrPut(key) { isFree(input(key)) }

    private fun input(key: Int) = if (key == KeyEvent.KEYCODE_BUTTON_THUMBL) "Button L3" else "Button R3"

    fun setUses(key: Int, on: Boolean) {
        free[key] = on
    }

    /** Call when the game appears, because the buttons may have changed. */
    fun checkButtons() = free.clear()

    /** Forgets a hold, such as when a menu opens. */
    fun release() = handler.removeCallbacksAndMessages(null)

    /** Returns true if this was one of the two buttons. [say] gets what to tell the player once it was held long enough. */
    fun takeKey(event: KeyEvent, say: (String) -> Unit): Boolean {
        val key = event.keyCode
        if (key != KeyEvent.KEYCODE_BUTTON_THUMBL && key != KeyEvent.KEYCODE_BUTTON_THUMBR || !uses(key)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            pressed = if (SecondArtes.takes(input(key))) 0 else key
            if (pressed == 0) return false
            release()
            handler.postDelayed({ if (key == KeyEvent.KEYCODE_BUTTON_THUMBL) save(say) else load(say) }, HOLD_MS)
        } else if (event.action == KeyEvent.ACTION_UP && pressed == key) {
            release()
            pressed = 0
            return true
        }
        return pressed == key
    }

    /** [say] gets the result once the file is complete. */
    fun save(say: (String) -> Unit) = run(save, say) {
        when (it) {
            0 -> "Quick saved."
            3 -> "The quick save couldn't be written. Is the storage full? The last one is still there."
            else -> "Quick saving works while you walk around, in scenes and in battle."
        }
    }

    fun load(say: (String) -> Unit) = run(load, say) {
        when (it) {
            0 -> "Quick save loaded."
            1 -> "There is no quick save yet."
            3 -> "The quick save couldn't be loaded."
            4 -> "This quick save needs the other disc. Choose it under Discs."
            else -> "Wait until the game has finished saving."
        }
    }

    // It waits for the game, and the game can wait for the main thread.
    private fun run(work: () -> Int, say: (String) -> Unit, text: (Int) -> String) {
        if (busy) return
        busy = true
        background {
            val result = work()
            answer.post {
                busy = false
                say(text(result))
            }
        }
    }
}

/** Older versions of the saves, which Core/HW/GCMemcard/GCMemcardDirectory.cpp keeps when the game saves. */
data class SaveBackup(val file: File, val replacedAt: Date, val save: SaveSlot) {
    companion object {
        private val pattern = Regex(""".+_(\d{8}-\d{6})\.gci""")
        private fun format() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)

        /** Newest first. */
        fun list(folder: File): List<SaveBackup> = folder.listFiles().orEmpty().mapNotNull { file ->
            val match = pattern.matchEntire(file.name) ?: return@mapNotNull null
            val save = runCatching { SaveReader.readOne(file) }.getOrNull() ?: return@mapNotNull null
            SaveBackup(file, format().parse(match.groupValues[1])!!, save)
        }.sortedByDescending { it.replacedAt }
    }

    /** Puts this version back into its slot, and keeps the current one as a backup. Only while the game isn't running. */
    fun restore(card: File) {
        SaveTransfer.replace(file.readBytes(), SaveTransfer.place(card, save.number), file.parentFile!!)
    }
}
