// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import kotlin.math.hypot

private val DIRECTIONS = listOf("up", "down", "left", "right")

/**
 * The controls of a GameCube pad. [group] and [inputs] are the indices that GCPadEmu.cpp gives them.
 * [x], [y] and [size] place each one on [ControllerView]'s 400 x 300 drawing.
 */
enum class PadControl(
    val title: String, val group: Int, val inputs: List<Int>,
    val x: Float, val y: Float, val size: Float, private val battle: String? = null
) {
    A("A", 0, listOf(0), 303f, 113f, 50f, "Attack"),
    B("B", 0, listOf(1), 264f, 140f, 32f, "Techs"),
    X("X", 0, listOf(2), 342f, 104f, 38f, "Defend"),
    Y("Y", 0, listOf(3), 290f, 76f, 38f, "Menu"),
    Z("Z", 0, listOf(4), 324f, 48f, 40f, "U. Attack"),
    START("Start", 0, listOf(5), 200f, 112f, 18f),

    // Not on a real pad: see Core/SymphoniaArtes.h.
    ARTES("2nd artes", 0, listOf(6), 160f, 28f, 30f),

    // The trigger's click and its analog travel follow the same input.
    L("L", 3, listOf(0, 2), 106f, 24f, 50f, "Delay Spell"),
    R("R", 3, listOf(1, 3), 294f, 24f, 50f, "Target Change"),
    STICK("Control stick", 1, listOf(0, 1, 2, 3), 97f, 112f, 62f),
    C_STICK("C stick", 2, listOf(0, 1, 2, 3), 251f, 196f, 48f),
    DPAD("D-pad", 4, listOf(0, 1, 2, 3), 149f, 196f, 50f);

    val isDirectional get() = group == 1 || group == 2 || group == 4
    val steps get() = if (isDirectional) DIRECTIONS.size else 1

    /** Battle actions are the game's defaults, from its Customize screen. */
    val hint get() = if (this == ARTES) "Hold it in battle or in the Tech menu for four more artes." else if (battle != null) "$title: $battle in battle by default. Select to change." else "$title. Select to change."

    fun prompt(step: Int) = when {
        !isDirectional -> "Press the button for $title"
        this == DPAD -> "Press D-pad ${DIRECTIONS[step]}"
        else -> "$title: push ${DIRECTIONS[step]}"
    }
}

/** Draws single controls: the buttons of [GameArt], and matching sticks, D-pad and Start. */
class ControlPainter(private val art: GameArt) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, control: PadControl, x: Float, y: Float, size: Float, pressed: Boolean = false) {
        val icon = if (control.title.length == 1) art.buttons[control.title[0].lowercaseChar()] else null
        if (icon != null) {
            art.picture(canvas, if (pressed) icon.second else icon.first, x - size / 2, y - size / 2, size, size)
            return
        }
        when (control) {
            PadControl.STICK -> stick(canvas, x, y, size, 0xFFB4B4BC.toInt(), 0xFF7C7C86.toInt())
            PadControl.C_STICK -> stick(canvas, x, y, size, 0xFFF2D246.toInt(), 0xFFB08E20.toInt())
            PadControl.DPAD -> dpad(canvas, x, y, size)
            PadControl.ARTES -> secondArtes(canvas, x, y, size)
            else -> {
                disc(canvas, x, y, size / 2, OUTLINE)
                disc(canvas, x, y, size * 0.36f, 0xFFB4B4BC.toInt())
            }
        }
    }

    /** The button for artes, with a plus. */
    private fun secondArtes(canvas: Canvas, x: Float, y: Float, size: Float) {
        art.buttons['b']?.let { art.picture(canvas, it.first, x - size / 2, y - size / 2, size * 0.9f, size * 0.9f) }
        val long = size * 0.24f
        val short = size * 0.08f
        for ((edge, color) in listOf(size * 0.06f to OUTLINE, 0f to 0xFFF4C84A.toInt())) {
            paint.style = Paint.Style.FILL
            paint.color = color
            for ((w, h) in listOf(long to short, short to long)) canvas.drawRect(
                x + size * 0.28f - w - edge, y - size * 0.24f - h - edge, x + size * 0.28f + w + edge, y - size * 0.24f + h + edge, paint
            )
        }
    }

    private fun disc(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawCircle(x, y, radius, paint)
    }

    private fun stick(canvas: Canvas, x: Float, y: Float, size: Float, light: Int, dark: Int) {
        // Octagonal gate
        val gate = Path()
        for (i in 0..7) {
            val angle = Math.toRadians(22.5 + i * 45)
            val px = x + (size / 2 * Math.cos(angle)).toFloat()
            val py = y + (size / 2 * Math.sin(angle)).toFloat()
            if (i == 0) gate.moveTo(px, py) else gate.lineTo(px, py)
        }
        gate.close()
        paint.style = Paint.Style.FILL
        paint.color = OUTLINE
        canvas.drawPath(gate, paint)
        disc(canvas, x, y, size * 0.40f, dark)
        disc(canvas, x, y - size * 0.02f, size * 0.35f, light)
        disc(canvas, x, y - size * 0.02f, size * 0.25f, dark)
        disc(canvas, x, y - size * 0.02f, size * 0.20f, light)
    }

    private fun dpad(canvas: Canvas, x: Float, y: Float, size: Float) {
        fun cross(half: Float, arm: Float, dy: Float, color: Int) {
            paint.style = Paint.Style.FILL
            paint.color = color
            val corner = size * 0.05f
            canvas.drawRoundRect(x - half, y - arm + dy, x + half, y + arm + dy, corner, corner, paint)
            canvas.drawRoundRect(x - arm, y - half + dy, x + arm, y + half + dy, corner, corner, paint)
        }
        cross(half = size * 0.50f, arm = size * 0.19f, dy = size * 0.02f, color = OUTLINE)
        cross(half = size * 0.45f, arm = size * 0.14f, dy = size * 0.02f, color = 0xFF7C7C86.toInt())
        cross(half = size * 0.45f, arm = size * 0.14f, dy = -size * 0.02f, color = 0xFFB4B4BC.toInt())
        disc(canvas, x, y - size * 0.02f, size * 0.07f, 0xFF7C7C86.toInt())
    }

    companion object {
        const val OUTLINE = 0xFF17142A.toInt()
    }
}

/** A GameCube controller that points out the control being looked at. Tapping a control picks it. */
@SuppressLint("ViewConstructor")
class ControllerView(context: Context, private val onPick: (PadControl) -> Unit) : View(context) {
    private val painter = ControlPainter(GameArt.get(context))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var target: PadControl? = null
    private var row: View? = null

    var pressed: PadControl? = null
        set(value) {
            field = value
            invalidate()
        }

    init {
        isFocusable = false
        contentDescription = "GameCube controller"
    }

    fun point(control: PadControl?, from: View?) {
        target = control
        row = from
        invalidate()
    }

    private val scale get() = minOf(width / 408f, height / 300f)
    private val left get() = (width - 400 * scale) / 2
    private val top get() = (height - 290 * scale) / 2

    private val body: Path by lazy {
        fun circle(x: Float, y: Float, r: Float) = Path().apply { addCircle(x, y, r, Path.Direction.CW) }
        fun mirrored(path: Path) = Path(path).apply {
            transform(android.graphics.Matrix().apply { setScale(-1f, 1f, 200f, 0f) })
        }
        val handle = Path().apply {
            moveTo(28f, 112f)
            cubicTo(28f, 150f, 10f, 214f, 24f, 262f)
            cubicTo(32f, 286f, 62f, 288f, 72f, 266f)
            cubicTo(84f, 236f, 92f, 222f, 118f, 206f)
            lineTo(130f, 160f)
            close()
        }
        val middle = Path().apply {
            moveTo(97f, 44f)
            cubicTo(140f, 44f, 150f, 56f, 200f, 56f)
            cubicTo(250f, 56f, 260f, 44f, 303f, 44f)
            lineTo(303f, 178f)
            cubicTo(250f, 168f, 230f, 172f, 200f, 172f)
            cubicTo(170f, 172f, 150f, 168f, 97f, 178f)
            close()
        }
        Path().apply {
            for (part in listOf(circle(97f, 112f, 69f), circle(303f, 112f, 69f), middle, handle, mirrored(handle),
                circle(149f, 194f, 42f), circle(251f, 194f, 42f))) op(part, Path.Op.UNION)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)

        // Shoulder buttons sit behind the shell.
        for (control in listOf(PadControl.L, PadControl.R)) draw(canvas, control)

        canvas.save()
        canvas.translate(4f, 5f)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x60000000
        canvas.drawPath(body, paint)
        canvas.restore()

        paint.shader = LinearGradient(0f, 40f, 0f, 285f, 0xFF7F74C8.toInt(), 0xFF463C8C.toInt(), Shader.TileMode.CLAMP)
        paint.color = Color.BLACK
        canvas.drawPath(body, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = ControlPainter.OUTLINE
        canvas.drawPath(body, paint)
        // Recesses around the main clusters
        paint.style = Paint.Style.FILL
        paint.color = 0x30000000
        canvas.drawCircle(97f, 112f, 44f, paint)
        canvas.drawCircle(149f, 196f, 32f, paint)
        canvas.drawCircle(251f, 196f, 32f, paint)

        for (control in PadControl.entries) {
            if (control != PadControl.L && control != PadControl.R) draw(canvas, control)
        }
        canvas.restore()
        drawPointer(canvas)
    }

    private fun draw(canvas: Canvas, control: PadControl) =
        painter.draw(canvas, control, control.x, control.y, control.size, control == pressed)

    /** A gold ring around the control, and a line to the row it belongs to. */
    private fun drawPointer(canvas: Canvas) {
        val control = target ?: return
        val x = left + control.x * scale
        val y = top + control.y * scale
        val ring = (control.size / 2 + 7) * scale
        val from = row?.takeIf { it.isAttachedToWindow && it.width > 0 }?.let { view ->
            val area = Rect(0, 0, view.width, view.height)
            val shared = parent as ViewGroup
            shared.offsetDescendantRectToMyCoords(view, area)
            val rowY = area.exactCenterY() - viewTop
            val rowX = if (area.centerX() < viewLeft + width / 2) 0f else width.toFloat()
            rowX to rowY
        }
        for ((color, stroke) in listOf(0xB0000000.toInt() to 5f, 0xFFF4C84A.toInt() to 2.5f)) {
            paint.style = Paint.Style.STROKE
            paint.color = color
            paint.strokeWidth = stroke * scale
            canvas.drawCircle(x, y, ring, paint)
            if (from != null) {
                val length = hypot(from.first - x, from.second - y)
                if (length > ring) {
                    canvas.drawLine(
                        from.first, from.second,
                        x + (from.first - x) * ring / length, y + (from.second - y) * ring / length, paint
                    )
                }
            }
        }
        paint.style = Paint.Style.FILL
    }

    private val viewTop get() = getTop()
    private val viewLeft get() = getLeft()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val x = (event.x - left) / scale
            val y = (event.y - top) / scale
            PadControl.entries
                .filter { hypot(it.x - x, it.y - y) < it.size / 2 + 8 }
                .minByOrNull { hypot(it.x - x, it.y - y) }
                ?.let(onPick)
        }
        return true
    }
}

/** A control's picture and the input that triggers it. */
@SuppressLint("ViewConstructor")
class PadRowView(
    context: Context, private val control: PadControl, private val input: String, private val kind: Symbols
) : View(context) {
    private val art = GameArt.get(context)
    private val painter = ControlPainter(art)
    private val symbols = SymbolPainter(context)

    init {
        contentDescription = "${control.title}, $input"
    }

    override fun onDraw(canvas: Canvas) {
        val u = art.unit
        painter.draw(canvas, control, 32 * u, height / 2f, if (control == PadControl.START) 18 * u else 32 * u)
        val x = 58 * u
        val size = 23 * u
        val room = width - x - 6 * u
        if (symbols.draw(canvas, input, kind, x, height / 2f, 29 * u, room)) return
        val stretch = minOf(GameArt.STRETCH, GameArt.STRETCH * room / art.measure(input, size).coerceAtLeast(1f))
        art.text(canvas, input, x, (height - size) / 2, size, if (input == "Not set") HomeColors.LOW else HomeColors.WHITE, stretch)
    }
}

/** "Press the button for A", over a dimmed screen. */
@SuppressLint("ViewConstructor")
class CaptureView(context: Context, private val control: PadControl, private val step: Int) : View(context) {
    private val art = GameArt.get(context)
    private val painter = ControlPainter(art)

    init {
        contentDescription = control.prompt(step)
    }

    override fun onDraw(canvas: Canvas) {
        val u = art.unit
        canvas.drawColor(0x90000000.toInt())
        val box = RectF(width / 2f - 210 * u, height / 2f - 80 * u, width / 2f + 210 * u, height / 2f + 80 * u)
        art.window(canvas, box)
        painter.draw(canvas, control, width / 2f, box.top + 45 * u, 52 * u)
        centered(canvas, control.prompt(step), box.top + 78 * u, 28 * u, HomeColors.WHITE)
        val progress = if (control.steps > 1) "${step + 1} of ${control.steps}. " else ""
        centered(canvas, progress + "Wait 3 seconds to cancel.", box.top + 116 * u, 20 * u, HomeColors.CYAN)
    }

    private fun centered(canvas: Canvas, text: String, y: Float, size: Float, color: Int) =
        art.text(canvas, text, (width - art.measure(text, size)) / 2, y, size, color)
}
