// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Copies saves in and out as .gci files, the format Dolphin uses on every system. */
object SaveTransfer {
    private const val NAME_AT = 8
    private const val NAME_SIZE = 32
    private const val BLOCKS_AT = 0x38
    private const val BLOCK = 0x2000
    const val LARGEST = 0x40 + 2043 * BLOCK

    /** The save inside, or an exception that says in plain words why it can't be used. */
    fun check(bytes: ByteArray): SaveSlot {
        fun starts(text: String) = bytes.size >= text.length && String(bytes, 0, text.length, Charsets.US_ASCII) == text
        require(!starts("GCSAVE") && !starts("DATELGC_SAVE")) { "Save it as a .gci file first. This is a different format." }
        require(!starts("GQSP") && !starts("GQSJ")) { "This save is from another region. The game here is the USA version." }
        require(starts("GQSEAF")) { "This isn't a Tales of Symphonia save (.gci)." }
        val blocks = ((bytes[BLOCKS_AT].toInt() and 0xFF) shl 8) or (bytes[BLOCKS_AT + 1].toInt() and 0xFF)
        require(blocks > 0 && bytes.size == 0x40 + blocks * BLOCK) { "This save file is incomplete." }
        val save = requireNotNull(runCatching { SaveReader.parse(bytes) }.getOrNull()) { "This save file is damaged." }
        requireSound(bytes)
        return save
    }

    /** The file name Dolphin gives this slot. */
    fun fileName(slot: Int) = "AF-GQSE-TOS_%03d.gci".format(Locale.ROOT, slot - 1)

    /** The file that holds a slot, whatever it is called. */
    fun find(card: File, slot: Int): File? = card.listFiles { file -> file.name.endsWith(".gci", ignoreCase = true) }
        .orEmpty().firstOrNull { file -> runCatching { SaveReader.readOne(file)?.number }.getOrNull() == slot }

    /**
     * The file that a slot's save belongs in. A slot can be in a file of any name, so one with this slot's usual name may
     * hold another slot, or something that can't be read. That one has to stay.
     */
    fun place(card: File, slot: Int): File = find(card, slot) ?: generateSequence(File(card, fileName(slot))) { file ->
        File(card, file.name.removeSuffix(".gci") + "0.gci") // as the game's memory card does it
    }.first { !it.exists() }

    /** Puts a save into [slot]. What is there now is kept as a backup, unless [keep] is false. Only while the game isn't running. */
    fun install(bytes: ByteArray, slot: Int, card: File, backups: File, keep: Boolean = true) {
        check(bytes)
        val moved = bytes.copyOf()
        val name = "TOS_%03d".format(Locale.ROOT, slot - 1).toByteArray(Charsets.US_ASCII)
        for (i in 0 until NAME_SIZE) moved[NAME_AT + i] = name.getOrElse(i) { 0 }
        replace(moved, place(card, slot), backups, keep)
    }

    /** Changes the save in [slot]. Returns false if that made no difference, and then nothing is written or backed up. */
    fun change(slot: Int, card: File, backups: File, keep: Boolean, how: (ByteArray) -> ByteArray): Boolean {
        val before = checkNotNull(find(card, slot)) { "slot $slot is empty" }.readBytes()
        val after = how(before)
        if (after.contentEquals(before)) return false
        install(after, slot, card, backups, keep)
        return true
    }

    private fun requireSound(bytes: ByteArray) =
        require(SaveWeapons.usable(bytes)) { "This save file is damaged. The game couldn't load it." }

    fun replace(bytes: ByteArray, target: File, backups: File, keep: Boolean = true) {
        requireSound(bytes)
        target.parentFile?.mkdirs()
        if (keep && target.exists()) {
            backups.mkdirs()
            val time = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
            val kept = File(backups, target.name.removeSuffix(".gci") + "_$time.gci")
            // Twice within a second: the first one is the older save, so keep that.
            if (!kept.exists()) target.copyTo(kept)
        }
        // Write next to it first, so an interrupted copy can't leave half a save.
        val fresh = File(target.parentFile, target.name + ".new")
        fresh.writeBytes(bytes)
        Files.move(fresh.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
