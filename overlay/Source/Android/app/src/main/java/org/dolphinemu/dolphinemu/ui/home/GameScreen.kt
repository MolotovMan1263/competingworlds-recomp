// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.ceil

/** Building blocks for screens that look like the game's menus, with its cursor over the focused entry. */
abstract class GameScreen(context: Context) : FrameLayout(context) {
    protected val art = GameArt.get(context)

    init {
        clipChildren = false
        clipToPadding = false
    }

    protected fun firstFocusable(view: View): View? {
        if (view.isFocusable && view.tag != null) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) firstFocusable(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    protected fun window() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = WindowDrawable(art)
        clipChildren = false
        clipToPadding = false
    }

    protected fun row(
        parent: LinearLayout, tag: String?, name: String, detail: String = "", end: String = "",
        color: Int = HomeColors.WHITE, detailColor: Int = color, endWidth: Int = 74, onClick: (() -> Unit)? = null
    ) {
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(18), 0, px(12), 0)
        }
        val height = px(30)
        line.addView(
            GameText(context, name, 25, if (onClick == null) HomeColors.LABEL else color),
            if (detail.isEmpty()) LinearLayout.LayoutParams(0, height, 1f) else LinearLayout.LayoutParams(px(120), height)
        )
        if (detail.isNotEmpty()) {
            line.addView(GameText(context, detail, 23, detailColor), LinearLayout.LayoutParams(0, height, 1f))
        }
        if (end.isNotEmpty()) {
            val shade = if (color == HomeColors.WHITE) HomeColors.CYAN else color
            line.addView(GameText(context, end, 23, shade).apply { atEnd = true }, LinearLayout.LayoutParams(px(endWidth), height))
        }
        if (onClick != null) action(line, tag, onClick)
        line.contentDescription = listOf(name, detail, end).filter { it.isNotEmpty() }.joinToString(", ")
        parent.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, px(42)))
    }

    protected fun action(view: View, tag: String?, onClick: () -> Unit) {
        view.id = View.generateViewId()
        view.tag = tag
        view.isFocusable = true
        view.defaultFocusHighlightEnabled = false
        view.background = BrushDrawable(art)
        view.setOnClickListener { onClick() }
    }

    protected fun px(units: Int) = ceil(units * art.unit).toInt()

    // The game's cursor, drawn over whatever has focus.

    protected open fun focusMoved() = Unit

    protected var cursorShown = true

    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
        focusMoved()
        invalidate()
    }
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { invalidate() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
        viewTreeObserver.addOnScrollChangedListener(scrollListener)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(focusListener)
        viewTreeObserver.removeOnScrollChangedListener(scrollListener)
        super.onDetachedFromWindow()
    }

    private val focusArea = Rect()

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!cursorShown) return
        val focused = findFocus() ?: return
        if (focused === this || focused.tag == null || !focused.isShown) return
        focused.getDrawingRect(focusArea)
        offsetDescendantRectToMyCoords(focused, focusArea)
        val size = 32 * art.unit
        val shift = 2 * art.unit
        val x = focusArea.left - 15 * art.unit
        val y = focusArea.exactCenterY() - size * 0.32f
        art.picture(canvas, art.cursor, x + shift, y + shift, size, size, 0xFF000000.toInt())
        art.picture(canvas, art.cursor, x, y, size, size)
    }
}

/** One line in the game's font, squeezed if it doesn't fit. [size] is in menu units. */
@SuppressLint("ViewConstructor")
class GameText(context: Context, text: String, private val size: Int, color: Int = HomeColors.WHITE) : View(context) {
    private val art = GameArt.get(context)
    var centered = false
    var atEnd = false
    var text: String = text
        set(value) {
            field = value
            contentDescription = value
            invalidate()
        }
    var color: Int = color
        set(value) {
            field = value
            invalidate()
        }

    init {
        contentDescription = text
    }

    override fun onDraw(canvas: Canvas) {
        val height = size * art.unit
        val room = (width - paddingLeft - paddingRight).toFloat()
        val natural = art.measure(text, height)
        val stretch = if (natural > room) GameArt.STRETCH * room / natural else GameArt.STRETCH
        val used = minOf(natural, room)
        val x = paddingLeft + when {
            centered -> (room - used) / 2
            atEnd -> room - used
            else -> 0f
        }
        art.text(canvas, text, x, (this.height - height) / 2, height, color, stretch)
    }
}

/** A screen's title with the game's emblem. Tapping it goes back. */
@SuppressLint("ViewConstructor")
class TitleView(context: Context, private val title: String) : View(context) {
    private val art = GameArt.get(context)

    init {
        contentDescription = "$title, back"
    }

    override fun onDraw(canvas: Canvas) {
        val u = art.unit
        art.picture(canvas, art.emblem, 4 * u, 7 * u, 32 * u, 32 * u)
        art.text(canvas, title, 38 * u, 0f, 44 * u, shadow = true)
    }
}

/** The game's gauge as a progress bar. */
@SuppressLint("ViewConstructor")
class ProgressView(context: Context, private val fraction: Float) : View(context) {
    private val art = GameArt.get(context)

    override fun onDraw(canvas: Canvas) {
        val h = 12 * art.unit
        art.gauge(canvas, 0f, (height - h) / 2, width - h, h, fraction, GameArt.HP)
    }
}
