// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.LinearLayout
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import java.nio.ByteBuffer

/** The party as it is right now. Up to four members fight, and they come first. */
data class LiveStatus(
    val inBattle: Boolean, val gald: Long, val encounters: Int, val maxCombo: Int, val playTime: String,
    val party: List<Member>, val affection: List<Affection> = emptyList(),
    /** Null anywhere but on the overworld. */
    val map: MapPosition? = null,
    val enemies: List<Enemy> = emptyList()
) {
    companion object {
        private const val FULL_SIZE = 564
        private val names = listOf("Colette", "Genis", "Raine", "Sheena", "Zelos", "Presea", "Regal", "Kratos")

        /** Reads the layout described in Core/Symphonia.h. Null when no game has been started or loaded. */
        fun parse(bytes: ByteArray): LiveStatus? {
            if (bytes.size < 256 || bytes[0].toInt() == 0) return null
            val data = ByteBuffer.wrap(bytes)
            fun u8(at: Int) = bytes[at].toInt() and 0xFF
            fun u16(at: Int) = data.getShort(at).toInt() and 0xFFFF
            fun u32(at: Int) = data.getInt(at).toLong() and 0xFFFFFFFFL
            val encounters = u16(8)
            val order = (0 until 8).map { u8(16 + it) }.filter { it in 1..9 }
            // While a battle loads, its fighters are still all zero.
            val fighting = u8(1) != 0 && (0 until 4).any { u16(240 + it * 4) != 0 }
            val party = order.mapIndexed { place, id ->
                val at = 24 + (id - 1) * 24
                val name = (0 until 12).map { u8(at + it) }.takeWhile { it != 0 }.map { it.toChar() }.joinToString("")
                val live = fighting && place < 4
                val hp = if (live) u16(240 + place * 4) else u16(at + 14)
                val tp = if (live) u16(242 + place * 4) else u16(at + 16)
                Member(
                    id, name, u8(at + 12), hp, maxOf(hp, u16(at + 18)), tp, maxOf(tp, u16(at + 20)),
                    if (encounters == 0) 0 else (u16(at + 22) * 1000 / encounters).coerceAtMost(1000)
                )
            }
            val affection = if (bytes.size < 274) emptyList() else (2..9).map { id ->
                Affection(id, names[id - 2], data.getShort(256 + (id - 1) * 2).toInt())
            }
            val minutes = u32(12) / 3600
            return LiveStatus(
                fighting, u32(4), encounters, u16(10), "%d:%02d".format(minutes / 60, minutes % 60), party, affection,
                if (bytes.size < FULL_SIZE || u8(2) == 0) null else MapPosition(
                    u8(274), u32(276).toInt(), u32(280).toInt(),
                    Math.toDegrees(data.getFloat(284).toDouble()).toFloat(),
                    (0 until 128).filter { data.getInt(288 + it / 32 * 4) ushr (it % 32) and 1 != 0 }.map { it + 1 }.toSet(),
                    u16(304)
                ),
                if (bytes.size < FULL_SIZE || !fighting) emptyList() else (0 until u8(275).coerceAtMost(8)).map {
                    val at = 308 + it * 32
                    val name = (0 until 20).map { i -> u8(at + i) }.takeWhile { c -> c != 0 }
                        .map { c -> c.toChar() }.joinToString("")
                    Enemy(name, u16(at + 20), u32(at + 24).toInt(), u32(at + 28).toInt().coerceAtLeast(1))
                }
            )
        }
    }
}

/**
 * What the second screen shows. The first page follows the game: the map on the overworld, the fight in
 * battle and the party everywhere else. It is used by touch only.
 */
@SuppressLint("ViewConstructor")
class LowerView(context: Context, private val actions: Actions) : GameScreen(context) {
    interface Actions {
        fun setResolution(scale: Int)
        fun setWidescreen(wide: Boolean)
        fun setSmoothWorld(smooth: Boolean)
        fun setShowSpeed(shown: Boolean)
        fun setBonuses(bonuses: Int)
        fun setBlur(blur: Boolean)
        fun setCheats(cheats: Int)
        fun setFastForward(on: Boolean)
    }

    private enum class Page { LIVE, SETTINGS, CHEATS, DARK }

    private var page = Page.LIVE
    /** The party instead of the map, until the map is tapped back. */
    private var partyOverMap = false
    private val worldMap = WorldMapView(context).apply {
        tag = "map"
        setOnClickListener {
            partyOverMap = true
            build()
        }
    }
    private var status: LiveStatus? = null
    private var settings = PauseState()
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
    }
    private val tabs = LinearLayout(context)
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        setPadding(px(8), px(8), px(8), px(8))
    }

    init {
        cursorShown = false
        column.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        column.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, px(54)).apply { topMargin = px(6) })
        addView(column, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        build()
    }

    fun render(newStatus: LiveStatus?, newSettings: PauseState) {
        // Rebuilding under a finger would lose the tap. The next call catches up.
        if (touching) return
        // The map moves all the time, so it is updated in place.
        if (page == Page.LIVE && worldMap.parent != null && newStatus?.map != null &&
            newSettings.fastForward == settings.fastForward
        ) {
            status = newStatus
            settings = newSettings
            worldMap.position = newStatus.map
            return
        }
        val changed = newSettings.fastForward != settings.fastForward || when (page) {
            Page.SETTINGS -> newSettings != settings
            Page.CHEATS -> newSettings != settings || newStatus?.affection != status?.affection
            else -> newStatus != status
        }
        status = newStatus
        settings = newSettings
        if (changed && page != Page.DARK) build()
    }

    private var touching = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touching = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        return super.dispatchTouchEvent(event)
    }

    private fun open(newPage: Page) {
        page = newPage
        build()
    }

    private fun build() {
        content.removeAllViews()
        tabs.removeAllViews()
        if (page == Page.DARK) {
            setBackgroundColor(Color.BLACK)
            column.visibility = View.INVISIBLE
            setOnClickListener { open(Page.LIVE) }
            contentDescription = "Screen dark, tap to show"
            return
        }
        setOnClickListener(null)
        isClickable = false
        contentDescription = null
        column.visibility = View.VISIBLE
        background = BannerDrawable(art, true)
        when (page) {
            Page.LIVE -> buildLive()
            Page.CHEATS -> buildCheats()
            else -> buildSettings()
        }
        tab("Live", Page.LIVE)
        tab("Settings", Page.SETTINGS)
        tab("Cheats", Page.CHEATS)
        tab("Fast", settings.fastForward) { actions.setFastForward(!settings.fastForward) }
        tab("Dark", Page.DARK)
    }

    private fun tab(name: String, to: Page) = tab(name, page == to) { open(to) }

    private fun tab(name: String, chosen: Boolean, onClick: () -> Unit) {
        val box = window().apply { gravity = Gravity.CENTER }
        val color = if (chosen) HomeColors.CHOSEN else HomeColors.WHITE
        box.addView(
            GameText(context, name, 22, color).apply { centered = true },
            LinearLayout.LayoutParams(MATCH_PARENT, px(34))
        )
        box.tag = "tab-$name"
        box.contentDescription = name
        box.setOnClickListener { onClick() }
        tabs.addView(box, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
    }

    private fun buildLive() {
        val now = status
        when {
            now == null -> buildParty(null)
            now.inBattle && now.enemies.isNotEmpty() -> buildBattle(now)
            now.map != null && !partyOverMap -> {
                worldMap.position = now.map
                content.addView(worldMap, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            else -> buildParty(now)
        }
    }

    private fun buildBattle(now: LiveStatus) {
        val box = window().apply { setPadding(px(4), px(8), px(4), px(8)) }
        // Always the same number of places, so nobody moves when an enemy joins or falls.
        val columns = if (now.enemies.size > 4) 2 else 1
        for (row in 0 until 4) {
            val line = LinearLayout(context)
            for (column in 0 until columns) {
                val enemy = now.enemies.getOrNull(row * columns + column)
                line.addView(
                    if (enemy == null) View(context) else EnemyView(context, enemy),
                    LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
                )
            }
            box.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        content.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = px(5) })
        for (row in 0 until 2) {
            val line = LinearLayout(context)
            for (side in 0 until 2) line.addView(
                MemberView(context, row * 2 + side + 1, now.party.getOrNull(row * 2 + side)),
                LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (side == 0) rightMargin = px(4) }
            )
            content.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, px(87)).apply { bottomMargin = px(3) })
        }
    }

    private fun buildParty(shown: LiveStatus?) {
        if (shown == null) {
            val box = window().apply { gravity = Gravity.CENTER }
            box.addView(
                GameText(context, "Start or load a game to see your party.", 21).apply { centered = true },
                LinearLayout.LayoutParams(MATCH_PARENT, px(34))
            )
            content.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            return
        }
        for (row in 0 until 4) {
            val line = LinearLayout(context)
            for (side in 0 until 2) {
                // Fighters 1 to 4 fill the top half, so their places never move.
                val place = row * 2 + side
                line.addView(
                    MemberView(context, place + 1, shown.party.getOrNull(place)),
                    LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (side == 0) rightMargin = px(4) }
                )
            }
            content.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = px(3) })
        }
        content.addView(SaveSummaryView(context).apply {
            save = SaveSlot(
                0, shown.playTime, java.util.Date(0), shown.gald, shown.encounters, shown.maxCombo, shown.party
            )
            if (shown.map != null) {
                tag = "party"
                setOnClickListener {
                    partyOverMap = false
                    build()
                }
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, px(68)))
    }

    private fun entry(box: LinearLayout, tag: String, name: String, end: String, onClick: (() -> Unit)?) {
        row(box, tag, name, end = end, onClick = onClick)
        (box.getChildAt(box.childCount - 1).layoutParams as LinearLayout.LayoutParams).apply {
            height = 0
            weight = 1f
        }
    }

    private fun entry(box: LinearLayout, tag: String, name: String, on: Boolean, onClick: () -> Unit) =
        entry(box, tag, name, if (on) "On" else "Off", onClick)

    private fun buildSettings() {
        val display = window().apply { setPadding(px(10), px(8), px(10), px(8)) }
        entry(display, "resolution", "Resolution", "${settings.resolution}x") {
            actions.setResolution(if (settings.resolution >= 4) 1 else settings.resolution + 1)
        }
        entry(display, "wide", "Widescreen", settings.widescreen) { actions.setWidescreen(!settings.widescreen) }
        entry(display, "smooth", "60 fps overworld", settings.smoothWorld) {
            actions.setSmoothWorld(!settings.smoothWorld)
        }
        entry(display, "blur", "Background blur", settings.blur) { actions.setBlur(!settings.blur) }
        entry(display, "speed", "Show speed", settings.showSpeed) { actions.setShowSpeed(!settings.showSpeed) }
        content.addView(display, LinearLayout.LayoutParams(MATCH_PARENT, 0, 5f).apply { bottomMargin = px(5) })

        val box = window().apply { setPadding(px(10), px(8), px(10), px(8)) }
        val bonuses = settings.bonuses
        if (bonuses == null) {
            entry(box, "none", "Bonuses appear once a game is loaded.", "", null)
        } else {
            fun switch(tag: String, name: String, bit: Int) =
                entry(box, tag, name, bonuses and bit != 0) { actions.setBonuses(bonuses xor bit) }
            entry(box, "exp", "EXP", Bonuses.expName(bonuses)) { actions.setBonuses(Bonuses.nextExp(bonuses)) }
            switch("grade", "Extra Grade", Bonuses.GRADE)
            switch("items", "Hold 30 items", Bonuses.ITEMS_30)
            switch("tension", "More tension", Bonuses.TENSION)
            switch("combo", "Combo EXP", Bonuses.COMBO_EXP)
        }
        content.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, 0, 5f))
    }

    private fun buildCheats() {
        val cheats = settings.cheats
        val box = window().apply { setPadding(px(10), px(8), px(10), px(8)) }
        for ((tag, name, bit) in Cheats.switches) {
            entry(box, tag, name, cheats and bit != 0) { actions.setCheats(cheats xor bit) }
        }
        entry(box, "enemies", "Enemies on the map", Cheats.enemies(cheats)) {
            actions.setCheats(Cheats.nextEnemies(cheats))
        }
        content.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, 0, 5f).apply { bottomMargin = px(5) })

        // Only for looking: changing it by an accidental tap could change the story.
        val hearts = window().apply { setPadding(px(10), px(8), px(10), px(8)) }
        val affection = status?.affection.orEmpty()
        if (affection.isEmpty()) {
            entry(hearts, "none", "Affection appears once a game is loaded.", "", null)
        } else {
            val title = GameText(context, "Affection for Lloyd", 21, HomeColors.LABEL)
            hearts.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { marginStart = px(18) })
            val best = affection.maxOf { it.value }
            for (pair in affection.sortedByDescending { it.value }.chunked(4).let { it[0].zip(it[1]) }) {
                val line = LinearLayout(context)
                for (who in listOf(pair.first, pair.second)) {
                    val cell = LinearLayout(context).apply { setPadding(px(18), 0, px(18), 0) }
                    val color = if (who.value == best) HomeColors.CHOSEN else HomeColors.WHITE
                    cell.addView(GameText(context, who.name, 23, color), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                    cell.addView(
                        GameText(context, "${who.value}", 23, HomeColors.CYAN).apply { atEnd = true },
                        LinearLayout.LayoutParams(px(70), MATCH_PARENT)
                    )
                    line.addView(cell, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                }
                hearts.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        }
        content.addView(hearts, LinearLayout.LayoutParams(MATCH_PARENT, 0, 5f))
    }
}

/**
 * Keeps [LowerView] on the second screen while the game is open. It starts by itself on a screen that is part of
 * the device. On any other, such as a TV, the game itself belongs there, unless the player chooses this instead.
 */
class LowerScreen(
    private val activity: Activity,
    /** Replaced in tests. */
    private val candidates: (DisplayManager) -> Array<Display> =
        { it.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION) }
) : LowerView.Actions {
    private val displays = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val store = activity.getSharedPreferences("lower_screen", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private var panel: Panel? = null
    private var started = false
    private var bonuses: Int? = null
    private var ticks = 0

    val available get() = findDisplay() != null

    var enabled: Boolean
        get() = store.getBoolean("enabled", findDisplay()?.let { isBuiltIn(Build.MODEL, typeOf(it)) } ?: false)
        set(value) {
            store.edit().putBoolean("enabled", value).apply()
            update()
        }

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = update()
        override fun onDisplayRemoved(displayId: Int) = update()
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 200)
        }
    }

    fun start() {
        if (started) return
        started = true
        displays.registerDisplayListener(listener, handler)
        update()
    }

    fun stop() {
        if (!started) return
        started = false
        displays.unregisterDisplayListener(listener)
        update()
    }

    @Suppress("DEPRECATION")
    private fun findDisplay(): Display? {
        val own = activity.windowManager.defaultDisplay.displayId
        return candidates(displays).firstOrNull { it.displayId != own && it.name != "HiddenDisplay" }
    }

    private fun update() {
        val target = if (started && enabled) findDisplay() else null
        val shown = panel
        if (shown != null && shown.isShowing && shown.display.displayId == target?.displayId) return
        handler.removeCallbacks(tick)
        shown?.dismiss()
        panel = null
        if (target == null) {
            if (started) Log.i("LowerScreen", "off, ${Build.MODEL}, displays: " + displays.displays.joinToString { "${typeOf(it)} $it" })
            return
        }
        try {
            panel = Panel(target).also { it.show() }
            handler.post(tick)
        } catch (e: WindowManager.InvalidDisplayException) {
            panel = null
            Log.w("LowerScreen", "Can't use display ${target.displayId} (${target.name})", e)
        }
    }

    private fun refresh() {
        val view = panel?.view ?: return
        val status = LiveStatus.parse(NativeLibrary.GetSymphoniaStatus())
        // Reading the bonuses stops the game for a moment, so only do that now and then.
        if (status == null) {
            bonuses = null
        } else if (bonuses == null || ticks % 25 == 0) {
            bonuses = NativeLibrary.GetSymphoniaBonuses().takeIf { it >= 0 }
        }
        ticks++
        view.render(
            status, PauseState(
                IntSetting.GFX_EFB_SCALE.int,
                showSpeed = BooleanSetting.GFX_SHOW_SPEED.boolean,
                widescreen = BooleanSetting.SYMPHONIA_WIDESCREEN.boolean,
                smoothWorld = BooleanSetting.SYMPHONIA_WORLD_60FPS.boolean,
                bonuses = bonuses,
                blur = BooleanSetting.SYMPHONIA_BLUR.boolean,
                cheats = IntSetting.SYMPHONIA_CHEATS.int,
                fastForward = FastForward.active
            )
        )
    }

    private fun save(change: () -> Unit) {
        change()
        NativeConfig.save(NativeConfig.LAYER_BASE)
        handler.post { refresh() }
    }

    override fun setResolution(scale: Int) =
        save { IntSetting.GFX_EFB_SCALE.setInt(NativeConfig.LAYER_BASE_OR_CURRENT, scale) }

    override fun setWidescreen(wide: Boolean) =
        save { BooleanSetting.SYMPHONIA_WIDESCREEN.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, wide) }

    override fun setSmoothWorld(smooth: Boolean) =
        save { BooleanSetting.SYMPHONIA_WORLD_60FPS.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, smooth) }

    override fun setShowSpeed(shown: Boolean) = save {
        BooleanSetting.GFX_SHOW_SPEED.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, shown)
        BooleanSetting.GFX_SHOW_FPS.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, shown)
    }

    override fun setBonuses(bonuses: Int) {
        if (NativeLibrary.SetSymphoniaBonuses(bonuses)) this.bonuses = bonuses
        handler.post { refresh() }
    }

    override fun setBlur(blur: Boolean) =
        save { BooleanSetting.SYMPHONIA_BLUR.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, blur) }

    override fun setCheats(cheats: Int) =
        save { IntSetting.SYMPHONIA_CHEATS.setInt(NativeConfig.LAYER_BASE_OR_CURRENT, cheats) }

    override fun setFastForward(on: Boolean) {
        FastForward.lock(on)
        handler.post { refresh() }
    }

    companion object {
        private const val INTERNAL = 1 // Display.TYPE_INTERNAL

        /** Android has no public way to ask this, so it may be unknown. */
        private fun typeOf(display: Display): Int? =
            runCatching { Display::class.java.getMethod("getType").invoke(display) as Int }.getOrNull()

        fun isBuiltIn(model: String, type: Int?) = type == INTERNAL || model.contains("Thor", ignoreCase = true)
    }

    private inner class Panel(display: Display) : Presentation(activity, display) {
        var view: LowerView? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            // Never takes focus, so the gamepad keeps controlling the game after a tap here.
            window?.addFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
            @Suppress("DEPRECATION")
            window?.decorView?.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            view = LowerView(context, this@LowerScreen).also { setContentView(it) }
            window?.setLayout(MATCH_PARENT, MATCH_PARENT)
            setCancelable(false)
        }

        // In case the device sends the gamepad here anyway.
        override fun dispatchKeyEvent(event: KeyEvent) = activity.dispatchKeyEvent(event)
        override fun dispatchGenericMotionEvent(event: MotionEvent) = activity.dispatchGenericMotionEvent(event)
    }
}
