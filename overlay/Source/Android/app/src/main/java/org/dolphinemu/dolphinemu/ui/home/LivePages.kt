// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import org.dolphinemu.dolphinemu.recomp.DeviceBuild
import java.io.IOException
import java.io.InputStream

/** Where the party is on the overworld. Positions are in the game's units, 76800 by 57600. */
data class MapPosition(
    val world: Int, val x: Int, val y: Int,
    /** Where the camera looks, clockwise from north. */
    val degrees: Float,
    val visited: Set<Int>,
    /** The place the story leads to, or 0. */
    val next: Int
)

data class Enemy(val name: String, val level: Int, val hp: Int, val maxHp: Int)

data class Place(val world: Int, val number: Int, val x: Int, val y: Int, val name: String)

/** The game's two world maps and its list of places, made from the owner's disc. Empty without them. */
class WorldMaps private constructor(context: Context) {
    private val context = context.applicationContext
    private val pictures = HashMap<Int, Bitmap>()

    private fun open(name: String): InputStream =
        (HdFont.picture(context, name) ?: DeviceBuild.get(context).made(name))?.inputStream() ?: context.assets.open("symphonia/$name")

    val places: List<Place> = try {
        open("places.txt").bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.map { line ->
                val (world, number, x, y, name) = line.split('\t')
                Place(world.toInt(), number.toInt(), x.toInt(), y.toInt(), name)
            }.toList()
        }
    } catch (_: IOException) {
        emptyList()
    }

    fun picture(world: Int): Bitmap = pictures.getOrPut(world) {
        val options = BitmapFactory.Options().apply { inScaled = false }
        try {
            open("map_$world.png").use { BitmapFactory.decodeStream(it, null, options)!! }
        } catch (_: IOException) {
            Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF24506A.toInt()) }
        }
    }

    companion object {
        const val WIDTH = 76800f
        const val HEIGHT = 57600f

        @Volatile private var instance: WorldMaps? = null

        fun reload() {
            instance = null
        }

        fun get(context: Context): WorldMaps =
            instance ?: WorldMaps(context.applicationContext).also { instance = it }
    }
}

/** The world map with the places the player has been to, and the party in the middle of it all. */
@SuppressLint("ViewConstructor")
class WorldMapView(context: Context) : View(context) {
    private val art = GameArt.get(context)
    private val maps = WorldMaps.get(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frame = RectF()
    private val map = RectF()
    private val cone = Path()

    private class Label(val text: String, val x: Float, val y: Float)

    private var places = emptyList<Place>()
    private var labels = emptyList<Label>()
    private var laidOut: List<Any>? = null // the world, visited places and size that those are for

    var position: MapPosition? = null
        set(value) {
            if (field == value) return
            field = value
            contentDescription = value?.let { "Map of ${worldName(it.world)}" }
            invalidate()
        }

    private fun worldName(world: Int) = if (world == 0) "Sylvarant" else "Tethe'alla"
    private fun screenX(x: Int) = map.left + map.width() * x / WorldMaps.WIDTH
    private fun screenY(y: Int) = map.top + map.height() * y / WorldMaps.HEIGHT

    override fun onDraw(canvas: Canvas) {
        val now = position ?: return
        val u = art.unit
        val border = 7 * u
        val scale = minOf((width - 2 * border) / WorldMaps.WIDTH, (height - 2 * border) / WorldMaps.HEIGHT)
        val w = WorldMaps.WIDTH * scale
        val h = WorldMaps.HEIGHT * scale
        map.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        frame.set(map)
        frame.inset(-border, -border)
        art.window(canvas, frame)
        canvas.drawBitmap(maps.picture(now.world), null, map, paint)

        layOut(now)
        for (place in places) dot(canvas, place, place.number in now.visited)
        for (label in labels) art.text(canvas, label.text, label.x, label.y, NAME * u, HomeColors.WHITE, shadow = true)
        places.firstOrNull { it.number == now.next and 0xFF && now.next != 0 }?.let { goal(canvas, it) }
        party(canvas, now)

        val name = worldName(now.world)
        art.text(canvas, name, map.left + 9 * u, map.bottom - 31 * u, 26 * u, HomeColors.LABEL, shadow = true)
    }

    private fun dot(canvas: Canvas, place: Place, visited: Boolean) {
        val u = art.unit
        paint.style = Paint.Style.FILL
        paint.color = 0xC0000000.toInt()
        canvas.drawCircle(screenX(place.x), screenY(place.y), 4.2f * u, paint)
        paint.color = if (visited) 0xFFFF8080.toInt() else 0xFF909090.toInt()
        canvas.drawCircle(screenX(place.x), screenY(place.y), 2.8f * u, paint)
    }

    /** The party moves several times a second, but the names stay where they are. */
    private fun layOut(now: MapPosition) {
        val wanted = listOf(now.world, now.visited, width, height)
        if (laidOut == wanted) return
        laidOut = wanted
        places = maps.places.filter { it.world == now.world }
        labels = labels(now.world, places.filter { it.number in now.visited })
    }

    /** Names where they fit without covering each other. Unvisited places stay a surprise. */
    private fun labels(world: Int, places: List<Place>): List<Label> = buildList {
        val u = art.unit
        val size = NAME * u
        val taken = places.map { RectF(screenX(it.x), screenY(it.y), screenX(it.x), screenY(it.y)).apply { inset(-3 * u, -3 * u) } }
            .toMutableList()
        taken += RectF(map.left, map.bottom - 34 * u, map.left + 18 * u + art.measure(worldName(world), 26 * u), map.bottom)
        for (place in places) {
            if (places.any { it.name == place.name && it.number < place.number }) continue
            val x = screenX(place.x)
            val y = screenY(place.y)
            val w = art.measure(place.name, size)
            val h = 13 * u
            val spot = listOf(
                x + 6 * u to y - h / 2, x - 6 * u - w to y - h / 2, x - w / 2 to y - h - 5 * u, x - w / 2 to y + 5 * u
            ).map { (l, t) -> RectF(l, t, l + w, t + h) }
                .firstOrNull { map.contains(it) && taken.none { other -> RectF.intersects(it, other) } } ?: continue
            taken += spot
            add(Label(place.name, spot.left, spot.top - 2 * u))
        }
    }

    private fun goal(canvas: Canvas, place: Place) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * art.unit
        paint.color = HomeColors.CHOSEN
        canvas.drawCircle(screenX(place.x), screenY(place.y), 7 * art.unit, paint)
        paint.style = Paint.Style.FILL
    }

    private fun party(canvas: Canvas, now: MapPosition) {
        val u = art.unit
        canvas.save()
        canvas.translate(screenX(now.x), screenY(now.y))
        // The direction of view, as on the game's own map.
        canvas.save()
        canvas.rotate(now.degrees)
        cone.reset()
        cone.moveTo(0f, 0f)
        cone.lineTo(-17 * u, -30 * u)
        cone.lineTo(17 * u, -30 * u)
        cone.close()
        paint.color = 0x70FFF070
        canvas.drawPath(cone, paint)
        canvas.restore()
        paint.color = Color.WHITE
        canvas.drawCircle(0f, 0f, 6.5f * u, paint)
        paint.color = 0xFFE02020.toInt()
        canvas.drawCircle(0f, 0f, 4.6f * u, paint)
        canvas.restore()
    }

    private companion object {
        const val NAME = 16 // the height of a place's name, in units
    }
}

/** One enemy: name, level and HP. */
@SuppressLint("ViewConstructor")
class EnemyView(context: Context, private val enemy: Enemy) : View(context) {
    private val art = GameArt.get(context)

    init {
        contentDescription = "${enemy.name}, level ${enemy.level}, ${enemy.hp} of ${enemy.maxHp}"
    }

    override fun onDraw(canvas: Canvas) {
        val u = art.unit
        val beaten = enemy.hp == 0
        val left = 14 * u
        val right = width - 14 * u
        val top = height / 2f - 23 * u
        val name = if (beaten) 0xFF808080.toInt() else HomeColors.WHITE
        val level = "Lv ${enemy.level}"
        val levelWidth = art.measure(level, 20 * u)
        val room = right - left - levelWidth - 10 * u
        val stretch = minOf(GameArt.STRETCH, GameArt.STRETCH * room / art.measure(enemy.name, 24 * u))
        art.text(canvas, enemy.name, left, top, 24 * u, name, stretch)
        art.text(canvas, level, right - levelWidth, top + 3 * u, 20 * u, HomeColors.LABEL)
        val line = top + 25 * u
        art.gauge(canvas, left, line + 13 * u, right - left - 12 * u, 7 * u, enemy.hp / enemy.maxHp.toFloat(), GameArt.HP)
        val max = "/ ${enemy.maxHp}"
        val maxWidth = art.measure(max, 20 * u)
        if (beaten) {
            art.text(canvas, "Defeated", right - art.measure("Defeated", 21 * u), line - 1 * u, 21 * u, name, shadow = true)
        } else {
            art.text(canvas, max, right - maxWidth, line, 20 * u, HomeColors.WHITE, shadow = true)
            val low = enemy.hp * 4 < enemy.maxHp
            art.number(canvas, enemy.hp, right - maxWidth - 6 * u, line - 2 * u, 23 * u, if (low) HomeColors.LOW else HomeColors.WHITE)
        }
    }
}
