// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.preference.PreferenceManager
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The game's menu font and menu pictures from a texture pack, for the launcher and the lower screen.
 * The font is kept in the same order as the disc's, at twice the size.
 */
object HdFont {
    private const val CELL = 52 // a letter of 48 pixels with a margin
    private const val WIDTH = 16 * CELL
    private const val HEIGHT = 6 * CELL
    private const val ON = "hd_font"
    private const val MADE = "hd_art_made"
    private const val VERSION = 2 // raise it when more is taken out of a pack
    private val name = Regex("""tex1_24x24_([0-9a-f]{16})_.*\.(?:png|dds)""", RegexOption.IGNORE_CASE)

    private val picture = Regex("""tex1_\d+x\d+_(?:m_)?([0-9a-f]{16})_.*\.(?:png|dds)""", RegexOption.IGNORE_CASE)

    private fun file(context: Context) = File(context.filesDir, "hdfont.png")
    private fun folder(context: Context) = File(context.filesDir, "hdart")

    private fun isOn(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getBoolean(ON, true)

    /** The pack's version of one of the pictures in GameArt, such as face_1.png. Null without one. */
    fun picture(context: Context, name: String): File? =
        File(folder(context), name).takeIf { isOn(context) && it.exists() }

    /** Whether the pack was chosen in an older version of the app, which took less out of it. */
    fun outdated(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getInt(MADE, 0) < VERSION

    fun markMade(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context).edit().putInt(MADE, VERSION).apply()

    private fun makePictures(context: Context, files: Array<String>, read: (String) -> ByteArray?) {
        val names = context.assets.open("hdart.txt").bufferedReader().useLines { lines ->
            lines.filter { ' ' in it }.associate { it.substringAfter(' ') to it.substringBefore(' ') }
        }
        val out = folder(context)
        out.deleteRecursively()
        out.mkdirs()
        for (path in files) {
            val hash = picture.matchEntire(path.substringAfterLast('/'))?.groupValues?.get(1)?.lowercase() ?: continue
            val name = names[hash] ?: continue
            val bitmap = read(path)?.let(::decode) ?: continue
            File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Takes the letters and pictures out of a pack with these [files], and forgets those of an earlier pack. */
    fun make(context: Context, files: Array<String>, read: (String) -> ByteArray?) {
        makePictures(context, files, read)
        val letters = context.assets.open("hdfont.txt").bufferedReader().useLines { lines ->
            lines.filter { it.length > 2 }.associate { it.substring(2) to it[0] }
        }
        val sheet = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        var found = 0
        for (path in files) {
            val hash = name.matchEntire(path.substringAfterLast('/'))?.groupValues?.get(1)?.lowercase() ?: continue
            val cell = (letters[hash] ?: continue).code - 32
            val picture = read(path)?.let(::decode) ?: continue
            val left = cell % 16 * CELL + 2
            val top = cell / 16 * CELL + 2
            canvas.drawBitmap(picture, null, Rect(left, top, left + 48, top + 48), smooth)
            found++
        }
        val out = file(context)
        if (found == 0) out.delete() else out.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Reads PNG, and DDS with plain 32-bit pixels, which is how packs keep small pictures. */
    fun decode(data: ByteArray): Bitmap? {
        val head = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (data.size < 128 || head.getInt(0) != 0x20534444) return BitmapFactory.decodeByteArray(data, 0, data.size)
        val height = head.getInt(12)
        val width = head.getInt(16)
        if (width !in 1..1024 || height !in 1..1024 || data.size < 128 + width * height * 4) return null
        if (head.getInt(84) != 0 || head.getInt(88) != 32 || head.getInt(92) != 0xFF0000 || head.getInt(100) != 0xFF) return null
        return Bitmap.createBitmap(IntArray(width * height) { head.getInt(128 + it * 4) }, width, height, Bitmap.Config.ARGB_8888)
    }

    fun setOn(context: Context, on: Boolean) =
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(ON, on).apply()

    /** The font to use in place of [disc], whose letters stay where the pack has none. */
    fun over(context: Context, disc: Bitmap?): Bitmap? {
        if (!file(context).exists() || !isOn(context)) return disc
        val pack = BitmapFactory.decodeFile(file(context).path, BitmapFactory.Options().apply { inScaled = false })
        if (pack == null || pack.width != WIDTH || pack.height != HEIGHT) return disc
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val pixels = IntArray(CELL * CELL)
        for (cell in 1 until 96) {
            val left = cell % 16 * CELL
            val top = cell / 16 * CELL
            val place = Rect(left, top, left + CELL, top + CELL)
            pack.getPixels(pixels, 0, CELL, left, top, CELL, CELL)
            if (pixels.any { it != 0 }) canvas.drawBitmap(pack, place, place, null)
            else if (disc != null) canvas.drawBitmap(disc, Rect(left / 2, top / 2, (left + CELL) / 2, (top + CELL) / 2), place, smooth)
        }
        return out
    }
}
