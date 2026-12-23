// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Random

/** The launcher's own art, drawn here so that the app needs no pictures from the game. */
object GenericArt {
    const val GOLD = 0xFFE0B860.toInt()
    private const val EDGE = 0xFF1A1630.toInt()
    private val text: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val initials = "LCGRSZPRK"
    private val colours = intArrayOf(
        0xFFB8443C.toInt(), 0xFFD9B44A.toInt(), 0xFF4A8FC2.toInt(), 0xFFC2703A.toInt(), 0xFF8A5AB0.toInt(),
        0xFFC2486E.toInt(), 0xFFC98AAE.toInt(), 0xFF4B7FA6.toInt(), 0xFF6E5A8E.toInt()
    )

    private fun paint(color: Int = 0xFF000000.toInt()) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun picture(width: Int, height: Int, draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    private fun letters(canvas: Canvas, what: String, x: Float, middle: Float, size: Float, color: Int) {
        val p = paint(color).apply {
            typeface = text
            textSize = size
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(what, x, middle - (p.ascent() + p.descent()) / 2, p)
    }

    /** Two worlds that touch, under a night sky. */
    fun banner(): Bitmap = picture(1600, 900) { c ->
        val sky = paint().apply {
            shader = LinearGradient(0f, 0f, 0f, 900f, intArrayOf(0xFF0B1030.toInt(), 0xFF1B2350.toInt(), 0xFF2A2F5E.toInt()), null, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, 1600f, 900f, sky)
        val random = Random(7)
        repeat(260) {
            val star = paint(0xFFFFFF or (60 + random.nextInt(170) shl 24))
            c.drawCircle(random.nextFloat() * 1600, random.nextFloat() * 900, 0.8f + random.nextFloat() * 1.7f, star)
        }
        world(c, 1010f, 520f, 250f, 0xFF7FD0C0.toInt(), 0xFF14504F.toInt())
        world(c, 1370f, 400f, 180f, 0xFFF0B98A.toInt(), 0xFF6A2F4A.toInt())
        val ring = paint(GOLD).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        c.save()
        c.rotate(-18f, 1165f, 470f)
        c.drawOval(RectF(690f, 370f, 1640f, 570f), ring)
        c.restore()
        val title = paint(0xFFF7EFD8.toInt()).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = 132f
            letterSpacing = 0.04f
        }
        c.drawText("Competing Worlds", 84f, 200f, title)
        val line = paint(GOLD).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            textSize = 40f
        }
        c.drawText("An unofficial recompilation. Bring your own discs.", 90f, 266f, line)
    }

    private fun world(c: Canvas, x: Float, y: Float, radius: Float, light: Int, dark: Int) {
        c.drawCircle(x, y, radius, paint().apply {
            shader = RadialGradient(x - radius * 0.35f, y - radius * 0.4f, radius * 1.5f, light, dark, Shader.TileMode.CLAMP)
        })
    }

    /** Points at the chosen entry. */
    fun cursor() = picture(96, 96) { c ->
        fun arrow(inset: Float) = Path().apply {
            moveTo(18f + inset, 20f + inset * 1.6f)
            lineTo(84f - inset * 1.8f, 48f)
            lineTo(18f + inset, 76f - inset * 1.6f)
            lineTo(34f + inset, 48f)
            close()
        }
        c.drawPath(arrow(0f), paint(EDGE))
        c.drawPath(arrow(5f), paint(GOLD))
    }

    fun emblem() = picture(96, 96) { c ->
        val line = paint(GOLD).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
        }
        c.drawCircle(36f, 54f, 26f, line)
        c.drawCircle(63f, 38f, 19f, line)
    }

    fun flag() = picture(75, 75) { c ->
        c.drawRect(14f, 8f, 20f, 70f, paint(0xFFE8E0D0.toInt()))
        c.drawPath(Path().apply { moveTo(20f, 10f); lineTo(64f, 24f); lineTo(20f, 40f); close() }, paint(0xFFE04848.toInt()))
    }

    /** A coloured tile with an initial. [id] is 1 to 9. */
    fun face(id: Int) = picture(192, 192) { c ->
        val color = colours[id - 1]
        c.drawRoundRect(RectF(6f, 6f, 186f, 186f), 26f, 26f, paint(EDGE))
        c.drawRoundRect(RectF(12f, 12f, 180f, 180f), 22f, 22f, paint(color))
        c.drawCircle(96f, 96f, 66f, paint(0x30FFFFFF))
        letters(c, initials[id - 1].toString(), 96f, 96f, 112f, 0xFFFFFFFF.toInt())
    }

    fun button(letter: Char, pressed: Boolean) = picture(96, 96) { c ->
        val color = when (letter) {
            'a' -> 0xFF2FA58C.toInt()
            'b' -> 0xFFC8404A.toInt()
            'z' -> 0xFF5A58B8.toInt()
            else -> 0xFFB4B4BC.toInt()
        }
        val wide = letter in "lrz"
        val box = if (wide) RectF(4f, 20f, 92f, 76f) else RectF(6f, 6f, 90f, 90f)
        val round = if (wide) 24f else 42f
        c.drawRoundRect(box, round, round, paint(EDGE))
        box.inset(6f, 6f)
        c.drawRoundRect(box, round - 6, round - 6, paint(color))
        if (pressed) c.drawRoundRect(box, round - 6, round - 6, paint(0x60000000))
        letters(c, letter.uppercase(), 48f, 48f, if (wide) 44f else 58f, if (letter in "abz") 0xFFFFFFFF.toInt() else EDGE)
    }

    /** The inside of a window. */
    fun fill() = picture(384, 192) { c ->
        c.drawRect(0f, 0f, 384f, 192f, paint().apply {
            shader = LinearGradient(0f, 0f, 384f, 192f, 0xFF232A55.toInt(), 0xFF1A2044.toInt(), Shader.TileMode.CLAMP)
        })
    }
}
