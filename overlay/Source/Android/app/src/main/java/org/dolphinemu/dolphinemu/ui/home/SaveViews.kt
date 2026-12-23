// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View

/** One party member, laid out like the game's Load screen. */
@SuppressLint("ViewConstructor")
class MemberView(context: Context, private val place: Int, private val member: Member?) : View(context) {
    private val art = GameArt.get(context)

    init {
        contentDescription = member?.let { "${it.name}, level ${it.level}" }
    }

    override fun onDraw(canvas: Canvas) {
        val who = member ?: return
        val u = art.unit
        art.window(canvas, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        canvas.save()
        canvas.translate(0f, (height - 82 * u) / 2)
        val leader = place == 1
        art.text(canvas, "$place", 5 * u, 29 * u, 24 * u, if (leader) HomeColors.LEADER else HomeColors.WHITE, 0.7f)
        val down = who.hp == 0
        art.picture(
            canvas, art.faces.getValue(who.id), 19 * u, 7 * u, 63 * u, 68 * u,
            if (down) 0xFF707070.toInt() else HomeColors.WHITE
        )
        if (leader) art.picture(canvas, art.flag, 0f, 0f, 25 * u, 26 * u)

        val name = 24 * u
        val room = width - 90 * u - 92 * u
        val stretch = minOf(GameArt.STRETCH, GameArt.STRETCH * room / art.measure(who.name, name))
        art.text(canvas, who.name, 88 * u, 7 * u, name, stretch = stretch)

        // Everything on the right keeps its distance from the right edge.
        val right = width - 11 * u
        art.text(canvas, "Lv", right - 72 * u, 7 * u, 24 * u, HomeColors.LABEL, 0.8f)
        val level = "${who.level}"
        art.text(canvas, level, right - 3 * u - art.measure(level, 24 * u), 7 * u, 24 * u)
        gaugeLine(canvas, "HP", 31 * u, right, who.hp, who.maxHp, GameArt.HP)
        gaugeLine(canvas, "TP", 53 * u, right, who.tp, who.maxTp, GameArt.TP)

        val share = "${who.battleShare / 10}.${who.battleShare % 10}"
        art.text(canvas, share, 92 * u, 54 * u, 20 * u, stretch = 0.75f)
        art.text(canvas, "%", 130 * u, 54 * u, 21 * u, HomeColors.CYAN, 0.7f)
        canvas.restore()
    }

    private fun gaugeLine(
        canvas: Canvas, label: String, y: Float, right: Float, value: Int, max: Int, colors: IntArray
    ) {
        val u = art.unit
        art.text(canvas, label, right - 100 * u, y, 23 * u, HomeColors.LABEL, 0.8f)
        val ratio = if (max == 0) 0f else value / max.toFloat()
        art.gauge(canvas, right - 73 * u, y + 13 * u, 64 * u, 8 * u, ratio, colors)
        val low = label == "HP" && value * 4 < max
        art.number(canvas, value, right, y - u, 23 * u, if (low) HomeColors.LOW else HomeColors.NUMBER)
    }
}

/** The numbered boxes down the left side. */
@SuppressLint("ViewConstructor")
class SaveTileView(context: Context, private val number: Int, private val save: SaveSlot?) : View(context) {
    private val art = GameArt.get(context)

    init {
        id = generateViewId()
        tag = "slot$number"
        isFocusable = true
        defaultFocusHighlightEnabled = false
        contentDescription = save?.let { "Save $number, ${it.playTime}" } ?: "Save $number, empty"
    }

    override fun onDraw(canvas: Canvas) {
        val u = art.unit
        art.window(canvas, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        art.text(canvas, "$number", 13 * u, 4 * u, 20 * u, HomeColors.LABEL)
        save?.let { art.text(canvas, it.playTime, 17 * u, 23 * u, 21 * u) }
    }
}

/** The bar along the bottom: gald, play time, encounters and best combo. */
@SuppressLint("ViewConstructor")
class SaveSummaryView(context: Context) : View(context) {
    private val art = GameArt.get(context)
    var save: SaveSlot? = null
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        art.window(canvas, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        val shown = save ?: return
        val half = width / 2f
        // Narrow bars need the room for "Encounters".
        val spread = if (width < 600 * art.unit) 0.92f else 0.82f
        entry(canvas, "Gald", "%,d".format(java.util.Locale.US, shown.gald), 0f, half * 0.86f, 0)
        entry(canvas, "Play Time", shown.playTime, 0f, half * 0.86f, 1)
        entry(canvas, "Encounters", "${shown.encounters}", half, half + half * spread, 0)
        entry(canvas, "Max Combo", "${shown.maxCombo}", half, half + half * spread, 1)
    }

    private fun entry(canvas: Canvas, label: String, value: String, left: Float, right: Float, row: Int) {
        val u = art.unit
        val y = height / 2f + (row * 27 - 26) * u
        art.text(canvas, label, left + 22 * u, y, 24 * u, HomeColors.LABEL)
        art.text(canvas, value, right - art.measure(value, 24 * u, 1.05f), y, 24 * u, stretch = 1.05f)
    }
}
