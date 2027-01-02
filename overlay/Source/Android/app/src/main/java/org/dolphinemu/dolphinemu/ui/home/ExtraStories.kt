// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/**
 * Story scenes, outfits and artes of later versions of the game. The PC launcher makes the file from the player's own Steam copy, and the
 * runtime reads it from the user folder: see Core/SymphoniaExtras.h.
 */
object ExtraStories {
    const val NAME = "ExtraStories.dat"
    private const val MAGIC = "CWEXTRA1"
    private const val HEAD = 12
    private const val PATH = 32
    private const val ROOM = PATH + 16
    private const val LARGEST = 0x14000000 // what the runtime has room for

    /** Copies the file to [folder], or throws an exception with a message for the user. */
    fun install(from: InputStream, folder: File) {
        val fresh = File(folder, "$NAME.new")
        try {
            fresh.outputStream().use { out ->
                val part = ByteArray(65536)
                var size = 0L
                while (true) {
                    val count = from.read(part)
                    if (count < 0) break
                    // Any other large file is noticed at once.
                    if (size == 0L) require(String(part, 0, minOf(count, MAGIC.length), Charsets.US_ASCII) == MAGIC) { WRONG }
                    size += count
                    require(size <= LARGEST) { WRONG }
                    out.write(part, 0, count)
                }
                require(size > HEAD) { WRONG }
            }
            require(complete(fresh)) { "This file is incomplete. Copy it from your PC again." }
            Files.move(fresh.toPath(), File(folder, NAME).toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            fresh.delete()
        }
    }

    /** Files made before version 1.5.0 have only the scenes. The artes are the last thing in it. */
    fun isComplete(folder: File) = runCatching {
        DataInputStream(File(folder, NAME).inputStream().buffered()).use { from ->
            from.skipBytes(MAGIC.length)
            val path = ByteArray(ROOM)
            (0 until Integer.reverseBytes(from.readInt())).any {
                from.readFully(path)
                String(path, 0, 6, Charsets.US_ASCII) == "artes\u0000"
            }
        }
    }.getOrDefault(false)

    private fun complete(file: File): Boolean {
        val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val rooms = data.getInt(MAGIC.length)
        if (rooms < 1 || rooms > (data.limit() - HEAD) / ROOM) return false
        return (0 until rooms).all { i ->
            val at = HEAD + i * ROOM + PATH
            val start = data.getInt(at + 4)
            val size = data.getInt(at + 8)
            if (start < 0 || size < 0 || size > data.limit() - start) return@all false
            CRC32().apply { update(data.array(), start, size) }.value.toInt() == data.getInt(at + 12)
        }
    }

    private const val WRONG = "This isn't the file from the PC launcher. Its name is $NAME."
}
