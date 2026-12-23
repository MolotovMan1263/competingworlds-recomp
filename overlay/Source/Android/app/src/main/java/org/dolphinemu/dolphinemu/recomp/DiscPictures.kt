// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.recomp

import java.nio.ByteBuffer

/** Gets the world maps, the list of places and the menu art from the game's program, like recomp/assets.py on a PC. */
class DiscPictures(private val dol: ByteArray, private val title: ByteArray, private val font: ByteArray) {
    class Picture(val width: Int, val height: Int, val argb: IntArray)

    private val d = ByteBuffer.wrap(dol)

    private fun u8(at: Int) = dol[at].toInt() and 0xFF

    fun map(world: Int): Picture = picture(dol, MAPS, world)

    /** The menu art the launcher can use, by file name. */
    fun menuArt(): Map<String, Picture> = MENU_ART.mapValues { (_, place) -> picture(dol, place.first, place.second) } +
        mapOf("logo" to picture(title, 0, 2), "title" to picture(title, 0, 14), "font" to letters())

    /** Picture [index] of the texture file (TPL) at [start]. Knows the two formats that are needed. */
    private fun picture(file: ByteArray, start: Int, index: Int): Picture {
        val d = ByteBuffer.wrap(file)
        fun u8(at: Int) = file[at].toInt() and 0xFF
        fun u16(at: Int) = (u8(at) shl 8) or u8(at + 1)
        check(d.getInt(start) == 0x0020AF30 && index < d.getInt(start + 4)) { "A picture is missing in the program." }
        val entry = start + d.getInt(start + 8) + 8 * index
        val image = start + d.getInt(entry)
        val height = u16(image)
        val width = u16(image + 2)
        val data = start + d.getInt(image + 8)
        val out = IntArray(width * height)
        fun put(x: Int, y: Int, colour: Int) {
            if (x < width && y < height) out[y * width + x] = colour
        }
        when (val format = d.getInt(image + 4)) {
            8 -> { // 16 of the palette's colours, in blocks of 8 x 8 pixels
                val palette = start + d.getInt(entry + 4)
                check(d.getInt(palette + 4) == 2) { "A picture has an unknown palette." }
                val colours = IntArray(16) { colour(u16(start + d.getInt(palette + 8) + 2 * it)) }
                var at = data
                for (by in 0 until height step 8) for (bx in 0 until width step 8) {
                    for (i in 0 until 64) put(bx + i % 8, by + i / 8, colours[u8(at + i / 2) shr (if (i and 1 == 0) 4 else 0) and 15])
                    at += 32
                }
            }
            14 -> { // DXT1, in groups of 2 x 2 blocks of 4 x 4 pixels
                var at = data
                for (by in 0 until height step 8) for (bx in 0 until width step 8) for (k in 0 until 4) {
                    val mix = mix(u16(at), u16(at + 2))
                    val bits = d.getInt(at + 4)
                    for (i in 0 until 16) put(bx + (k and 1) * 4 + i % 4, by + (k shr 1) * 4 + i / 4, mix[bits ushr (30 - 2 * i) and 3])
                    at += 8
                }
            }
            else -> error("A picture has the unknown format $format.")
        }
        return Picture(width, height, out)
    }

    /**
     * The letters of the menus in ASCII order from the space on: 16 in a row, in cells of 26 pixels. The game's sheet
     * has 16 characters of 24 x 24 pixels in a row, 2 bits for each pixel, in Shift-JIS order.
     */
    private fun letters(): Picture {
        val out = IntArray(416 * 156)
        for ((letter, code) in LETTERS) {
            val index = ((code shr 8) - 0x81) * 192 + (code and 0xFF) - 0x40
            val cell = letter.code - 32
            for (y in 0 until 24) for (x in 0 until 24) {
                val sx = index % 16 * 24 + x
                val sy = index / 16 * 24 + y
                val shade = font[sy * 96 + sx / 4].toInt() shr (6 - 2 * (sx and 3)) and 3
                out[(cell / 16 * 26 + 1 + y) * 416 + cell % 16 * 26 + 1 + x] = SHADES[shade]
            }
        }
        return Picture(416, 156, out)
    }

    private fun mix(c0: Int, c1: Int): IntArray {
        fun parts(v: Int) = intArrayOf((v shr 11) * 255 / 31, (v shr 5 and 63) * 255 / 63, (v and 31) * 255 / 31)
        val a = parts(c0)
        val b = parts(c1)
        fun pack(alpha: Int, part: (Int) -> Int) = (alpha shl 24) or (part(0) shl 16) or (part(1) shl 8) or part(2)
        val first = pack(255) { a[it] }
        val second = pack(255) { b[it] }
        return if (c0 > c1) {
            intArrayOf(first, second, pack(255) { (5 * a[it] + 3 * b[it]) shr 3 }, pack(255) { (3 * a[it] + 5 * b[it]) shr 3 })
        } else {
            intArrayOf(first, second, pack(255) { (a[it] + b[it]) / 2 }, pack(0) { (a[it] + b[it]) / 2 })
        }
    }

    private fun colour(v: Int): Int {
        val solid = v and 0x8000 != 0
        fun part(shift: Int) = if (solid) (v shr shift and 31) * 255 / 31 else (v shr shift and 15) * 17
        val (r, g, b) = if (solid) Triple(part(10), part(5), part(0)) else Triple(part(8), part(4), part(0))
        val alpha = if (solid) 255 else (v shr 12) * 255 / 7
        return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun offset(address: Int): Int {
        for (i in 0 until 18) {
            val start = d.getInt(0x48 + i * 4)
            if (start <= address && address < start + d.getInt(0x90 + i * 4)) return d.getInt(i * 4) + address - start
        }
        error("Address %08X isn't in the program.".format(address))
    }

    /** Lines of: world, number, x, y, name. */
    fun places(): String = buildString {
        for ((world, table) in PLACES.withIndex()) {
            for (i in 1 until 128) {
                val at = offset(table + 20 * i)
                val x = d.getInt(at)
                val y = d.getInt(at + 4)
                if (x == -1 || y == -1) break
                val kind = u8(at + 15)
                if (kind == 0 || kind == 0xFE || u8(at + 14) and 0x80 == 0) continue
                val name = offset(d.getInt(at + 16))
                var end = name
                while (end < name + 40 && dol[end].toInt() != 0) end++
                append("$world\t$i\t$x\t$y\t${String(dol, name, end - name, Charsets.US_ASCII)}\n")
            }
        }
    }

    companion object {
        /** Files on the disc that are needed besides the program. */
        const val TITLE = "title.tpl"
        const val FONT = "u_f_fontb0.dat"
        private val SHADES = intArrayOf(0, 0xDB111111.toInt(), 0xFF636363.toInt(), 0xFFD6D6D6.toInt())
        private val LETTERS: Map<Char, Int> = buildMap {
            for (i in 0 until 10) put('0' + i, 0x824F + i)
            for (i in 0 until 26) {
                put('A' + i, 0x8260 + i)
                put('a' + i, 0x8281 + i)
            }
            put(',', 0x8143); put('.', 0x8144); put(':', 0x8146); put(';', 0x8147); put('?', 0x8148); put('!', 0x8149)
            put('/', 0x815E); put('\'', 0x8166); put('"', 0x8168); put('(', 0x8169); put(')', 0x816A); put('[', 0x816D)
            put(']', 0x816E); put('+', 0x817B); put('-', 0x817C); put('=', 0x8181); put('<', 0x8183); put('>', 0x8184)
            put('%', 0x8193); put('#', 0x8194); put('&', 0x8195); put('*', 0x8196); put('@', 0x8197)
        }
        private const val MAPS = 0x24B2A0
        private val PLACES = intArrayOf(0x8026AE80.toInt(), 0x8026B650.toInt())

        // Where each picture is: texture file, number in it.
        private const val WINDOW = 0x231260
        private const val PAD = 0x236380
        private val MENU_ART: Map<String, Pair<Int, Int>> = buildMap {
            for ((i, corner) in listOf("tl", "tr", "bl", "br").withIndex()) put("corner_$corner", WINDOW to 5 + i)
            put("emblem", WINDOW to 12)
            put("cursor", 0x233E80 to 13)
            put("flag", 0x246780 to 13)
            put("digits", 0x2671C0 to 0)
            for (i in 0 until 9) put("face_${i + 1}", 0x23A3E0 to i)
            for ((letter, first) in mapOf("a" to 5, "b" to 7, "x" to 9, "y" to 11, "l" to 13, "r" to 15, "z" to 22)) {
                put("pad_$letter", PAD to first)
                put("pad_${letter}_down", PAD to first + 1)
            }
        }
    }
}
