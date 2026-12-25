// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.preference.PreferenceManager
import org.dolphinemu.dolphinemu.recomp.DeviceBuild
import java.io.IOException

object HomeColors {
    const val WHITE = Color.WHITE
    const val LABEL = 0xFFF0AE70.toInt() // the game's orange labels
    const val CHOSEN = 0xFFFFF070.toInt()
    const val CYAN = 0xFF7CF0E8.toInt()
    const val NUMBER = 0xFFD0D0D0.toInt()
    const val LOW = 0xFFF09A96.toInt()
    const val LEADER = 0xFFFF7A7A.toInt()
}

/**
 * The pictures of the launcher. They come from [GenericArt] until the game's own menu art is there: made from
 * the owner's disc by [DeviceBuild], or built in with --disc-art. "Launcher art" under Advanced switches back.
 * Sizes are in "units" of the game's 491-line menus; [unit] is how many pixels one takes.
 */
class GameArt private constructor(context: Context) {
    private val assets = context.assets
    private val build = DeviceBuild.get(context)
    private val fromDisc = discArt(context)
    val unit = minOf(context.resources.displayMetrics.widthPixels, context.resources.displayMetrics.heightPixels) / 491f

    private val pack = context.applicationContext

    private fun load(name: String): Bitmap? = if (!fromDisc) null else try {
        ((HdFont.picture(pack, name) ?: build.made(name))?.inputStream() ?: assets.open("symphonia/$name")).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) }
    } catch (_: IOException) {
        null
    }

    /** Behind the other screens. */
    val backdrop: Bitmap = GenericArt.banner()
    val banner: Bitmap = titlePicture() ?: backdrop
    val cursor = load("cursor.png") ?: GenericArt.cursor()
    val emblem = load("emblem.png") ?: GenericArt.emblem()
    val flag = load("flag.png") ?: GenericArt.flag()
    val faces = (1..9).associateWith { load("face_$it.png") ?: GenericArt.face(it) }
    /** Raised and pressed versions of each button. */
    val buttons = "abxylrz".associate { it to ((load("pad_$it.png") ?: GenericArt.button(it, false)) to (load("pad_${it}_down.png") ?: GenericArt.button(it, true))) }
    private val fill = GenericArt.fill()
    private val corners = listOf("tl", "tr", "bl", "br").mapNotNull { load("corner_$it.png") }
    private val digits = load("digits.png")
    private val font = if (fromDisc) HdFont.over(context, load("font.png")) else null
    /** How much larger the letters are than on the disc: 1, or 2 with the font of a texture pack. */
    private val scale = (font?.width ?: 0) / (16 * CELL)
    private val cell = CELL * scale

    /** Left edge and width of each letter of [font] inside its cell. */
    private val glyphs = HashMap<Char, IntArray>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val filters = HashMap<Int, ColorFilter?>()
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD) }
    private val src = Rect()
    private val dst = RectF()

    init {
        if (font != null) {
            val pixels = IntArray(font.width * font.height)
            font.getPixels(pixels, 0, font.width, 0, 0, font.width, font.height)
            for (code in 33..122) {
                val left = (code - 32) % 16 * cell
                val top = (code - 32) / 16 * cell
                val used = (left until left + cell).filter { x -> (top until top + cell).any { y -> pixels[y * font.width + x] ushr 24 > 96 } }
                if (used.isNotEmpty()) glyphs[code.toChar()] = intArrayOf(used.first() - left, used.last() - used.first() + 1)
            }
        }
    }

    /** The game's logo on one of its title pictures, whose black bars are cut off. */
    private fun titlePicture(): Bitmap? {
        val back = load("title.png") ?: return null
        val logo = load("logo.png") ?: return null
        val out = Bitmap.createBitmap(backdrop.width, backdrop.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val w = out.width.toFloat()
        // The same shape as the banner, a little inside the picture's soft edges.
        val wide = back.width * 94 / 100
        val tall = wide * out.height / out.width
        val left = (back.width - wide) / 2
        val top = (back.height - tall) / 2
        canvas.drawBitmap(back, Rect(left, top, left + wide, top + tall), RectF(0f, 0f, w, out.height.toFloat()), smooth)
        canvas.drawBitmap(logo, null, RectF(w * 0.03f, w * 0.03f, w * 0.52f, w * 0.03f + w * 0.49f * logo.height / logo.width), smooth)
        return out
    }

    private fun tint(color: Int): ColorFilter? = filters.getOrPut(color) {
        if (color == Color.WHITE) null else PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY)
    }

    /** [size] is the height of a line in pixels, [stretch] the horizontal scale. */
    fun measure(text: String, size: Float, stretch: Float = STRETCH): Float =
        if (font != null) text.fold(0f) { sum, c -> sum + advance(c, size, stretch) } else measureLetters(text, size, stretch)

    private fun advance(c: Char, size: Float, stretch: Float): Float {
        val s = size / 24f * stretch
        if (c == ' ') return 9 * s
        return glyphs[c]?.let { it[1] * s / scale } ?: measureLetters(c.toString(), size, stretch)
    }

    private fun measureLetters(text: String, size: Float, stretch: Float): Float {
        letters.textSize = size * 0.82f
        letters.textScaleX = stretch * WIDTH
        return letters.measureText(text)
    }

    fun text(
        canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int = Color.WHITE,
        stretch: Float = STRETCH, shadow: Boolean = false
    ) {
        if (shadow) run(canvas, text, x + size * 0.09f, y + size * 0.09f, size, Color.BLACK, stretch, 130)
        run(canvas, text, x, y, size, color, stretch, 255)
    }

    private fun run(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, stretch: Float, alpha: Int) {
        if (font == null) return runLetters(canvas, text, x, y, size, color, stretch, alpha)
        val s = size / 24f
        var at = x
        for (c in text) {
            val glyph = glyphs[c]
            if (glyph != null) {
                val left = (c.code - 32) % 16 * cell + glyph[0]
                val top = (c.code - 32) / 16 * cell
                src.set(left, top, left + glyph[1], top + cell)
                dst.set(at, y - s, at + glyph[1] * s / scale * stretch, y + size + s)
                paint.colorFilter = tint(color)
                paint.alpha = alpha
                canvas.drawBitmap(font, src, dst, paint)
            } else if (c != ' ') {
                runLetters(canvas, c.toString(), at, y, size, color, stretch, alpha)
            }
            at += advance(c, size, stretch)
        }
        paint.colorFilter = null
        paint.alpha = 255
    }

    private fun runLetters(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, stretch: Float, alpha: Int) {
        letters.color = color
        letters.alpha = alpha
        letters.textSize = size * 0.82f
        letters.textScaleX = stretch * WIDTH
        canvas.drawText(text, x, y + size * 0.8f, letters)
    }

    /** The slanted numbers used for HP and TP, ending at [right]. */
    fun number(canvas: Canvas, value: Int, right: Float, y: Float, size: Float, color: Int = Color.WHITE) {
        if (digits == null) {
            letters.textSkewX = -0.2f
            val text = value.toString()
            run(canvas, text, right - 3 * size / 24f - measure(text, size, 1f), y, size, color, 1f, 255)
            letters.textSkewX = 0f
            return
        }
        val s = size / 24f
        // The texture is upright. The game slants and widens it.
        canvas.save()
        canvas.translate(right, y + size)
        canvas.skew(-0.32f, 0f)
        canvas.scale(1.12f, 1f)
        canvas.translate(-right, -(y + size))
        var at = right - 20 * s
        paint.colorFilter = tint(color)
        for (c in value.toString().reversed()) {
            val i = c - '0'
            src.set(i * digits.width / 16, 0, (i + 1) * digits.width / 16, digits.height)
            dst.set(at, y, at + 16 * s, y + size)
            canvas.drawBitmap(digits, src, dst, paint)
            at -= 13.5f * s
        }
        paint.colorFilter = null
        canvas.restore()
    }

    fun picture(canvas: Canvas, bitmap: Bitmap, x: Float, y: Float, width: Float, height: Float, color: Int = Color.WHITE) {
        dst.set(x, y, x + width, y + height)
        paint.colorFilter = tint(color)
        canvas.drawBitmap(bitmap, null, dst, paint)
        paint.colorFilter = null
    }

    private val fillPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(fill, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
            setLocalMatrix(Matrix().apply { setScale(unit / 3f, unit / 3f) })
        }
        alpha = 240
    }

    fun window(canvas: Canvas, bounds: RectF) {
        val c = 24 * unit
        val (l, t, r, b) = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)
        val inset = 2 * unit
        canvas.drawRoundRect(l + inset, t + inset, r - inset, b - inset, 8 * unit, 8 * unit, fillPaint)
        if (corners.size < 4) {
            for ((color, width) in listOf(0xFF1A1630.toInt() to 4f, GenericArt.GOLD to 2f)) {
                border.color = color
                border.strokeWidth = width * unit
                canvas.drawRoundRect(l + inset, t + inset, r - inset, b - inset, 8 * unit, 8 * unit, border)
            }
            return
        }
        val (tl, tr, bl, br) = corners
        // Edges continue the last row or column of the corner pieces.
        edge(canvas, tl, 23, 0, 24, 24, l + c, t, r - c, t + c)
        edge(canvas, bl, 23, 0, 24, 24, l + c, b - c, r - c, b)
        edge(canvas, tl, 0, 23, 24, 24, l, t + c, l + c, b - c)
        edge(canvas, tr, 0, 23, 24, 24, r - c, t + c, r, b - c)
        picture(canvas, tl, l, t, c, c)
        picture(canvas, tr, r - c, t, c, c)
        picture(canvas, bl, l, b - c, c, c)
        picture(canvas, br, r - c, b - c, c, c)
    }

    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun edge(canvas: Canvas, from: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int, l: Float, t: Float, r: Float, b: Float) {
        if (r <= l || b <= t) return
        // In pixels of the disc's 24 x 24 corners. Those of a texture pack are larger.
        val k = from.width / 24
        src.set(if (x0 == 23) from.width - 1 else x0 * k, if (y0 == 23) from.height - 1 else y0 * k, x1 * k, y1 * k)
        dst.set(l, t, r, b)
        canvas.drawBitmap(from, src, dst, paint)
    }

    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    /** The slanted gauge behind HP and TP numbers. */
    fun gauge(canvas: Canvas, x: Float, y: Float, width: Float, height: Float, ratio: Float, colors: IntArray) {
        fun slanted(w: Float) {
            path.reset()
            path.moveTo(x + height, y)
            path.lineTo(x + w + height, y)
            path.lineTo(x + w, y + height)
            path.lineTo(x, y + height)
            path.close()
        }
        shape.shader = null
        shape.color = 0x70000000
        slanted(width)
        canvas.drawPath(path, shape)
        if (ratio <= 0f) return
        shape.color = Color.BLACK
        shape.shader = LinearGradient(x, 0f, x + width, 0f, colors, null, Shader.TileMode.CLAMP)
        slanted(width * ratio.coerceAtMost(1f))
        canvas.drawPath(path, shape)
    }

    companion object {
        const val STRETCH = 0.92f
        private const val WIDTH = 1.12f
        private const val CELL = 26
        val HP = intArrayOf(0xFFD8342C.toInt(), 0xFFE08A34.toInt(), 0xFFE8E23A.toInt())
        val TP = intArrayOf(0xFF2E2EC8.toInt(), 0xFF6A6ACC.toInt(), 0xFFA09CD8.toInt())

        @Volatile private var instance: GameArt? = null
        private const val DISC_ART = "disc_art"

        fun discArt(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getBoolean(DISC_ART, true)

        fun setDiscArt(context: Context, on: Boolean) {
            PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(DISC_ART, on).apply()
            reload()
        }

        /** Screens made after this get the pictures that are there now. */
        fun reload() {
            instance = null
            WorldMaps.reload()
        }

        fun get(context: Context): GameArt = instance ?: GameArt(context.applicationContext).also { instance = it }
    }
}

abstract class PaintedDrawable : Drawable() {
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class WindowDrawable(private val art: GameArt) : PaintedDrawable() {
    override fun draw(canvas: Canvas) = art.window(canvas, RectF(bounds))
}

/** The banner on the home screen, or a plain part of it behind the other screens. */
class BannerDrawable(private val art: GameArt, private val dimmed: Boolean) : PaintedDrawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun draw(canvas: Canvas) {
        val image = if (dimmed) art.backdrop else art.banner
        // The lower left of the banner is only sky.
        val area = if (dimmed) Rect(0, image.height * 66 / 100, image.width * 44 / 100, image.height) else Rect(0, 0, image.width, image.height)
        val scale = maxOf(bounds.width() / area.width().toFloat(), bounds.height() / area.height().toFloat())
        val w = (bounds.width() / scale).toInt()
        val h = (bounds.height() / scale).toInt()
        val left = area.left + (area.width() - w) / 2
        val top = area.top + (area.height() - h) / 2
        canvas.drawBitmap(image, Rect(left, top, left + w, top + h), bounds, paint)
        if (dimmed) canvas.drawColor(0x70080A20)
    }
}

/** The brush stroke behind the entry under the cursor. */
class BrushDrawable(private val art: GameArt) : PaintedDrawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xC04A5AA8.toInt() }
    private val path = Path()

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean = true.also { invalidateSelf() }

    override fun draw(canvas: Canvas) {
        if (state.none { it == android.R.attr.state_focused || it == android.R.attr.state_pressed }) return
        val u = art.unit
        val l = bounds.left + 4 * u
        val r = minOf(bounds.right - 4 * u, l + 190 * u)
        val middle = bounds.exactCenterY()
        path.reset()
        path.moveTo(l, middle)
        path.lineTo(l + 6 * u, middle - 5 * u)
        path.lineTo(r - 34 * u, middle - 5 * u)
        path.quadTo(r - 8 * u, middle - 4 * u, r, middle)
        path.quadTo(r - 8 * u, middle + 4 * u, r - 34 * u, middle + 5 * u)
        path.lineTo(l + 8 * u, middle + 5 * u)
        path.close()
        canvas.drawPath(path, paint)
    }
}
