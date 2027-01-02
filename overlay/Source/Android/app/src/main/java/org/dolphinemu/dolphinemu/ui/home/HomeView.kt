// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.doOnNextLayout
import org.dolphinemu.dolphinemu.BuildConfig
import org.dolphinemu.dolphinemu.R

/**
 * The app's front end, drawn by [GameArt]: the banner with a menu window, and a
 * screen for each entry. Works with touch and with a gamepad.
 */
@SuppressLint("ViewConstructor")
class HomeView(context: Context, private val actions: Actions) : GameScreen(context) {
    interface Actions {
        fun play()
        fun setResolution(scale: Int)
        fun setShape(shape: Int)
        fun choosePack() = Unit
        fun setTextures(on: Boolean) = Unit
        fun findPack() = Unit
        fun changeButton(control: PadControl)
        fun resetButtons()
        fun setSymbols(symbols: Symbols) = Unit
        fun setGameButtons(on: Boolean) = Unit
        fun setTouchButtons(shown: Boolean)
        fun chooseDiscFolder()
        fun rescanDiscs()
        fun setJapaneseVoices(where: Int) = Unit
        fun chooseExtras(turnOn: Boolean) = Unit
        fun openOutfits() = Unit
        fun setExtras(on: Boolean) = Unit
        fun setShowSpeed(shown: Boolean)
        fun setSkipIntro(skip: Boolean)
        fun setBackgroundShaders(on: Boolean)
        fun openBackups()
        fun openSlot(slot: Int)
        fun openGear() = Unit
        fun openItems() = Unit
        fun openGald() = Unit
        fun openGrade() = Unit
        fun openAffection() = Unit
        fun openCooking() = Unit
        fun openTitles() = Unit
        fun openLevels() = Unit
        fun openTechs() = Unit
        fun openMystic() = Unit
        fun openEx() = Unit
        fun openWeapon(who: Int) = Unit
        fun setAwake(on: Boolean) = Unit
        fun screenChanged(open: HomeSection?) = Unit
        fun goBack()
        fun startBuild() = Unit
        fun stopBuild() = Unit
        fun setDiscArt(on: Boolean) = Unit
    }

    /** The open screen, or null on the home screen. */
    var open: HomeSection? = null
        private set
    private var state = HomeState()
    private var selectedSave = 0
    private var wantedFocus: String? = null

    private val menu = window()
    private val hint = GameText(context, "", 17, HomeColors.CYAN)
    private val version = GameText(context, "v" + BuildConfig.VERSION_NAME.removeSuffix("-debug"), 17).apply { atEnd = true }
    private val screen = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val summary = SaveSummaryView(context)
    private val party = FrameLayout(context)
    private val controller = ControllerView(context) { control ->
        screen.findViewWithTag<View>(control.name)?.let { row ->
            row.requestFocus()
            row.performClick()
        }
    }
    private var controlHint: GameText? = null
    private var capture: CaptureView? = null

    init {
        for (pair in HomeSection.entries.filter { it.inMenu }.chunked(2)) {
            val line = LinearLayout(context).apply { clipChildren = false }
            for (entry in pair) line.addView(menuEntry(entry), LinearLayout.LayoutParams(0, px(38), 1f))
            menu.addView(line)
        }
        menu.addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, px(24)).apply { marginStart = px(16) })
        menu.setPadding(px(18), px(10), px(12), px(10))
        addView(menu, LayoutParams(px(352), WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(px(26), 0, 0, px(24))
        })
        addView(version, LayoutParams(px(240), px(24), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, px(26), px(24))
        })
        screen.setPadding(px(22), px(12), px(22), px(14))
        screen.clipChildren = false
        screen.clipToPadding = false
        addView(screen, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        show(null)
    }

    fun render(newState: HomeState) {
        if (newState == state) return
        state = newState
        build()
    }

    /** Opens a screen, or the home screen for null. */
    fun show(section: HomeSection?) {
        val from = open
        open = section
        selectedSave = if (from == HomeSection.EDIT) state.edit?.slot ?: 0 else 0
        background = BannerDrawable(art, section != null)
        menu.visibility = if (section == null) VISIBLE else GONE
        version.visibility = menu.visibility
        screen.visibility = if (section == null) GONE else VISIBLE
        wantedFocus = when {
            section == null -> (from ?: HomeSection.PLAY).name
            from == HomeSection.TEXTURES -> "textures"
            from == HomeSection.EXTRAS -> "extras"
            else -> null
        }
        screen.removeAllViews()
        build()
        actions.screenChanged(section)
    }

    /** Returns false when already on the home screen. */
    fun back(): Boolean {
        if (open == null) return false
        show(
            when (open) {
                HomeSection.TEXTURES -> HomeSection.RESOLUTION
                HomeSection.EXTRAS -> HomeSection.DISCS
                HomeSection.EDIT -> HomeSection.SAVES
                HomeSection.WEAPONS -> HomeSection.EDIT
                else -> null
            }
        )
        return true
    }

    // Home

    private fun menuEntry(entry: HomeSection) = GameText(context, entry.title, 27).apply {
        action(this, entry.name) {
            when {
                entry != HomeSection.PLAY -> show(entry)
                state.needsBuild -> show(HomeSection.PLAY)
                state.disc1 != null -> actions.play()
                else -> show(HomeSection.DISCS)
            }
        }
        setPadding(px(16), 0, px(8), 0)
    }

    override fun focusMoved() {
        updateHint()
        if (open == HomeSection.CONTROLS) pointAtControl()
    }

    private fun updateHint() {
        val warning = when {
            state.scanning && state.disc1 == null -> "Looking for your discs..."
            state.disc1 == null -> "Choose your discs to start playing."
            state.build.running -> "Building the game: ${percent(state.build.fraction)}"
            state.needsBuild -> "Choose Play to set up the game."
            state.disc2 == null && !state.scanning -> "Disc 2 wasn't found."
            else -> null
        }
        val focused = findFocus()?.tag
        hint.color = if (warning != null) HomeColors.LABEL else HomeColors.CYAN
        hint.text = warning ?: when (HomeSection.entries.firstOrNull { it.name == focused }) {
            HomeSection.SAVES -> "Look at, change, export and import saves."
            HomeSection.RESOLUTION -> "Make the picture sharper."
            HomeSection.CONTROLS -> "See and change the buttons."
            HomeSection.DISCS -> "Choose where your discs are."
            HomeSection.ADVANCED -> "Speed display, in-game buttons and save backups."
            else -> "Start the game."
        }
    }

    // Screens

    private fun build() {
        updateHint()
        val section = open
        if (section != null) {
            (screen.findFocus()?.tag as? String)?.let { wantedFocus = it }
            screen.removeAllViews()
            when (section) {
                HomeSection.PLAY -> buildSetup()
                HomeSection.SAVES -> buildSaves()
                HomeSection.RESOLUTION -> buildResolution()
                HomeSection.CONTROLS -> buildControls()
                HomeSection.DISCS -> buildDiscs()
                HomeSection.ADVANCED -> buildAdvanced()
                HomeSection.TEXTURES -> buildTextures()
                HomeSection.EXTRAS -> buildExtras()
                HomeSection.EDIT -> buildEdit()
                HomeSection.WEAPONS -> buildWeapons()
            }
        }
        // Views can't take focus until they have a size.
        doOnNextLayout {
            val root: ViewGroup = if (open == null) menu else screen
            val target = wantedFocus?.let { root.findViewWithTag<View>(it) }
                ?: root.findFocus()?.takeIf { it.tag != null }
                ?: firstFocusable(root)
            wantedFocus = null
            target?.requestFocus()
        }
        requestLayout()
    }

    private fun header(title: String, right: View? = null) {
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val name = TitleView(context, title)
        name.setOnClickListener { actions.goBack() }
        name.isFocusable = false
        line.addView(name, LinearLayout.LayoutParams(0, px(46), 1f))
        if (right != null) line.addView(right, LinearLayout.LayoutParams(px(330), px(40)))
        screen.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, px(46)))
    }

    private fun buildSaves() {
        val top = window().apply {
            gravity = Gravity.CENTER
            setPadding(px(18), 0, px(18), 0)
        }
        val saved = GameText(context, "", 20).apply { centered = true }
        top.addView(saved, LinearLayout.LayoutParams(MATCH_PARENT, px(30)))
        header("Saves", top)
        val savedAt = GameText(context, "", 20, HomeColors.CYAN).apply { atEnd = true }
        (top.parent as LinearLayout).addView(savedAt, 1, LinearLayout.LayoutParams(px(190), px(30)).apply { marginEnd = px(14) })

        val body = LinearLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        val tiles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val last = maxOf(6, state.saves.maxOfOrNull { it.number } ?: 0)
        if (selectedSave == 0) selectedSave = state.saves.maxByOrNull { it.savedAt }?.number ?: 1
        if (wantedFocus == null) wantedFocus = "slot$selectedSave"

        fun select(number: Int) {
            selectedSave = number
            val save = state.saves.firstOrNull { it.number == number }
            saved.text = if (save == null) "Select to import a save" else "Select to change or export"
            savedAt.text = save?.let { "Saved " + DateFormat.getMediumDateFormat(context).format(it.savedAt) } ?: ""
            summary.save = save
            fillParty(save)
        }
        for (number in 1..last) {
            val tile = SaveTileView(context, number, state.saves.firstOrNull { it.number == number })
            tile.setOnFocusChangeListener { _, focused -> if (focused && selectedSave != number) select(number) }
            // The first tap looks, the second one acts. A gamepad has already looked.
            tile.setOnClickListener { if (selectedSave == number) actions.openSlot(number) else select(number) }
            tiles.addView(tile, LinearLayout.LayoutParams(px(100), px(51)).apply { bottomMargin = px(4) })
        }
        // Room on the left for the cursor, which the scroll view would otherwise cut off.
        val scroll = ScrollView(context).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(px(14), 0, 0, 0)
            addView(tiles, MATCH_PARENT, WRAP_CONTENT)
        }
        body.addView(scroll, LinearLayout.LayoutParams(px(118), MATCH_PARENT))
        (party.parent as? ViewGroup)?.removeView(party)
        body.addView(party, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        screen.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = px(6)
            marginStart = -px(14)
        })
        (summary.parent as? ViewGroup)?.removeView(summary)
        screen.addView(summary, LinearLayout.LayoutParams(MATCH_PARENT, px(66)).apply { topMargin = px(4) })
        select(selectedSave)
    }

    private fun fillParty(save: SaveSlot?) {
        party.removeAllViews()
        if (save == null) {
            val empty = window().apply { gravity = Gravity.CENTER }
            empty.addView(
                GameText(context, "No data", 26).apply { centered = true },
                LinearLayout.LayoutParams(MATCH_PARENT, px(34))
            )
            party.addView(empty, LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { bottomMargin = px(4) })
            return
        }
        // Places 1 to 4 go down the left column and 5 to 8 down the right, as in the game.
        val columns = LinearLayout(context)
        for (column in 0..1) {
            val stack = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            for (row in 0..3) {
                val place = column * 4 + row
                stack.addView(
                    MemberView(context, place + 1, save.party.getOrNull(place)),
                    LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = px(4) }
                )
            }
            columns.addView(stack, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                if (column == 1) marginStart = px(5)
            })
        }
        party.addView(columns, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun buildEdit() {
        val now = state.edit
        header(if (now == null) "Edit" else "Edit slot ${now.slot}")
        if (now == null) {
            info("This slot has no save, or it is damaged.")
            return
        }
        val us = java.util.Locale.US
        val body = LinearLayout(context).apply { clipChildren = false }
        val columns = List(2) { window().apply { setPadding(px(18), px(10), px(18), px(10)) } }
        row(columns[0], "weapons", "Weapons") { show(HomeSection.WEAPONS) }
        row(columns[0], "gear", "Gear") { actions.openGear() }
        row(columns[0], "items", "Items") { actions.openItems() }
        row(columns[0], "gald", "Gald", end = "%,d".format(us, now.gald), endWidth = 165) { actions.openGald() }
        row(columns[0], "grade", "Grade", end = "%,.2f".format(us, now.grade / 100.0), endWidth = 165) { actions.openGrade() }
        row(columns[0], "affection", "Affection") { actions.openAffection() }
        row(columns[1], "cooking", "Cooking", end = "${now.cooks} of 9 are masters", endWidth = 165) { actions.openCooking() }
        row(columns[1], "titles", "Titles", end = "${now.titles} of ${SaveItems.titles.sumOf { it.size }}", endWidth = 165) { actions.openTitles() }
        val levels = if (now.levels.first == now.levels.last) "${now.levels.first}" else "${now.levels.first} to ${now.levels.last}"
        row(columns[1], "levels", "Levels", end = levels, endWidth = 165) { actions.openLevels() }
        row(columns[1], "techs", "Techs", end = "${now.techs} of ${SaveItems.techs.sumOf { it.size }}", endWidth = 165) { actions.openTechs() }
        row(columns[1], "ex", "EX Skills", end = "${now.ex} of 9 have all", endWidth = 165) { actions.openEx() }
        body.addView(columns[0], LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        body.addView(columns[1], LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = px(6) })
        screen.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = px(6) })
        info("The save from before your changes is kept. You can go back to it under Advanced.")
    }

    private fun buildWeapons() {
        val now = state.weapons
        header(if (now == null) "Weapons" else "Weapons in slot ${now.slot}")
        if (now == null) {
            info("This slot has no save, or it is damaged.")
            return
        }
        val body = LinearLayout(context).apply { clipChildren = false }
        fun column() = window().apply { setPadding(px(18), px(10), px(18), px(10)) }
        val columns = listOf(column(), column())
        for ((who, name) in SaveWeapons.people.withIndex()) {
            val item = now.items[who]
            val power = if (SaveWeapons.choices(who).any { it.item == item && it.fell }) "  %,d".format(java.util.Locale.US, now.power[who]) else ""
            row(columns[who / 5], "who$who", name, end = SaveWeapons.name(item) + power, endWidth = 165) { actions.openWeapon(who) }
        }
        row(columns[1], "awake", "Fell Arm power", end = if (now.awake) "On" else "After the quest", endWidth = 110) { actions.setAwake(!now.awake) }
        body.addView(columns[0], LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        body.addView(columns[1], LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = px(6) })
        screen.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = px(6) })
        info(
            if (now.awake) "Fell Arms add their power to attack. Turn this off again before Abyssion's quest."
            else "Fell Arms add no attack until Abyssion's quest is done, or until you turn it on here."
        )
    }

    private fun buildResolution() {
        header("Resolution")
        val list = list()
        val options = mutableListOf(
            Triple(1, "Original", "640 x 528"),
            Triple(2, "2x", "1280 x 1056"),
            Triple(3, "3x", "1920 x 1584, matches a 1080p screen"),
            Triple(4, "4x", "2560 x 2112")
        )
        if (state.resolution > 4) options += Triple(state.resolution, "${state.resolution}x", "Set in All settings")
        for ((scale, name, detail) in options) {
            val chosen = scale == state.resolution
            if (chosen && wantedFocus == null) wantedFocus = "res$scale"
            row(
                list, "res$scale", name, detail, if (chosen) "In use" else "",
                if (chosen) HomeColors.CHOSEN else HomeColors.WHITE
            ) { actions.setResolution(scale) }
        }
        row(list, "shape", "Picture", if (state.shape == ScreenShape.WHOLE) "Experimental on screens wider than 16:9" else "", ScreenShape.name(state.shape)) {
            actions.setShape(ScreenShape.next(state.shape))
        }
        row(list, "textures", "HD textures", end = if (state.textures.on) "On" else "Off") { show(HomeSection.TEXTURES) }
        info("Higher is sharper but uses more battery. If the game slows down, go lower.")
    }

    private fun buildTextures() {
        header("HD textures")
        val pack = state.textures
        val list = list()
        val detail = when {
            pack.looking -> "Looking..."
            pack.gone -> "The folder is gone"
            pack.name == null -> "Not chosen"
            else -> "${pack.name}, ${"%,d".format(pack.count)} textures"
        }
        row(
            list, "pack", "Pack", detail,
            detailColor = if (pack.gone && !pack.looking) HomeColors.LOW else HomeColors.WHITE
        ) { if (!pack.looking) actions.choosePack() }
        row(list, "on", "HD textures", end = if (pack.on) "On" else "Off") {
            if (pack.name != null || pack.on) actions.setTextures(!pack.on) else actions.choosePack()
        }
        row(list, "find", "Find one", "Opens a web page that isn't ours") { actions.findPack() }
        info(
            when {
                pack.looking -> "Large packs can take a while to look through."
                pack.gone -> "Choose the folder again, or put its SD card back."
                pack.name == null -> "Unpack a pack made for Dolphin on this device, then choose its folder."
                else -> "The pack stays in its folder. Skits may flicker. If the game gets slow, turn this off."
            }
        )
    }

    private fun buildControls() {
        header("Controls")
        val body = LinearLayout(context).apply { clipChildren = false }
        fun side(controls: List<PadControl>) = window().apply {
            setPadding(px(14), px(10), px(10), px(10))
            for (control in controls) {
                val row = PadRowView(context, control, state.mapping[control] ?: "", state.symbolsShown)
                action(row, control.name) { actions.changeButton(control) }
                addView(row, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        }
        val left = side(listOf(PadControl.L, PadControl.ARTES, PadControl.STICK, PadControl.DPAD, PadControl.START))
        row(left, "touch", "Touch", end = if (state.touchButtons) "On" else "Off") {
            actions.setTouchButtons(!state.touchButtons)
        }
        row(left, "symbols", "Symbols", end = state.symbols.title) { actions.setSymbols(state.symbols.next) }
        row(left, "reset", "Reset all") { actions.resetButtons() }
        body.addView(left, LinearLayout.LayoutParams(px(220), MATCH_PARENT))
        (controller.parent as? ViewGroup)?.removeView(controller)
        body.addView(controller, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        val right = side(listOf(
            PadControl.R, PadControl.Z, PadControl.Y, PadControl.X, PadControl.A, PadControl.B, PadControl.C_STICK
        ))
        body.addView(right, LinearLayout.LayoutParams(px(200), MATCH_PARENT))
        screen.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = px(6) })
        controlHint = info("")
        pointAtControl()
    }

    /** Shows which part of the controller the focused row is about. */
    private fun pointAtControl() {
        val row = screen.findFocus()
        val control = PadControl.entries.firstOrNull { it.name == row?.tag }
        controller.point(control, row)
        controlHint?.text = when {
            control != null -> control.hint
            row?.tag == "touch" -> "Buttons on the screen, for playing without a gamepad."
            row?.tag == "symbols" -> "Whose button symbols to show, here and in the game."
            row?.tag == "reset" -> "Put every button back to the default."
            else -> state.gamepad?.let { "Gamepad: $it" } ?: "No gamepad found, so use the touch buttons."
        }
    }

    /** Asks for an input for [control], or closes the prompt for null. */
    fun showCapture(control: PadControl?, step: Int = 0) {
        capture?.let(::removeView)
        capture = control?.let { CaptureView(context, it, step) }
        capture?.let { addView(it, LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        controller.pressed = control
        cursorShown = control == null
        invalidate()
    }

    private fun buildDiscs() {
        header("Discs")
        val list = list()
        for ((name, path) in listOf("Disc 1" to state.disc1, "Disc 2" to state.disc2)) {
            val missing = path == null && !state.scanning
            row(
                list, null, name, path?.let(::fileName) ?: if (missing) "Not found" else "Looking...",
                if (path != null) "Ready" else "",
                detailColor = if (missing) HomeColors.LOW else HomeColors.WHITE
            )
        }
        row(list, "folder", "Choose folder") { actions.chooseDiscFolder() }
        row(list, "rescan", if (state.scanning) "Looking..." else "Look again") { actions.rescanDiscs() }
        val places = listOf("Japanese", "Japanese in skits", "Japanese in skits and battles",
            "Japanese in skits, battles and story")
        val now = state.japaneseVoices.coerceIn(places.indices)
        val voices = when {
            state.japaneseDiscs.isNotEmpty() -> places[now]
            state.scanning -> "Looking..."
            else -> "No Japanese disc found"
        }
        row(list, "voices", "Voices", voices, if (now != 0) "On" else "Off") {
            // Without the disc, they can only be turned off.
            if (state.japaneseDiscs.isNotEmpty()) actions.setJapaneseVoices((now + 1) % places.size)
            else if (now != 0) actions.setJapaneseVoices(0)
        }
        row(list, "extras", "Steam extras", end = if (state.extrasOn || state.outfits.any { it != 0 }) "On" else "Off") { show(HomeSection.EXTRAS) }
        info(
            when {
                state.otherRegionFound && state.disc1 == null ->
                    "Found Symphonia from another region. This version needs the USA discs."
                state.japaneseDiscs.isEmpty() && !state.scanning ->
                    "For Japanese voices, put the discs of the Japanese version in the same folder. One is enough for skits and battles."
                now == places.lastIndex && state.japaneseDiscs.size == 1 -> {
                    val missing = 3 - state.japaneseDiscs.keys.first()
                    "Story scenes on disc $missing stay English until Japanese disc $missing is in the folder too."
                }
                else -> "Keep all discs in one folder. The game changes discs by itself."
            }
        )
    }

    private fun buildExtras() {
        header("Steam extras")
        val list = list()
        row(list, "file", "File", if (!state.extrasReady) "Not chosen" else if (state.extrasComplete) "Ready" else "Older version") { actions.chooseExtras(false) }
        row(list, "on", "Scenes", "Experimental", if (state.extrasOn) "On" else "Off") {
            if (state.extrasReady || state.extrasOn) actions.setExtras(!state.extrasOn) else actions.chooseExtras(true)
        }
        val worn = state.outfits.count { it != 0 }
        row(list, "outfits", "Outfits", "Experimental", if (worn == 0) "Normal" else "$worn chosen") {
            if (state.extrasReady || worn != 0) actions.openOutfits() else actions.chooseExtras(false)
        }
        info(
            if (state.extrasReady) "About 40 extra scenes, most of them late in the game, two more outfits for everyone, and three techs for the save editor. Saves work with and without them."
            else "Story scenes, outfits and techs from the Steam version. The PC launcher makes the file from your own copy."
        )
    }

    /** From disc images to a playable game, on the first start. */
    private fun buildSetup() {
        header("Set up")
        val build = state.build
        val poster = ImageView(context).apply {
            setImageResource(R.drawable.wanted)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val list = list(poster)
        for ((name, path) in listOf("Disc 1" to state.disc1, "Disc 2" to state.disc2)) {
            val missing = path == null && !state.scanning
            row(
                list, null, name, path?.let(::fileName) ?: if (missing) "Not found" else "Looking...",
                if (path != null) "Ready" else "",
                detailColor = if (missing) HomeColors.LOW else HomeColors.WHITE
            )
        }
        val status = when {
            !state.needsBuild -> "Ready to play"
            build.problem != null -> "It didn't work"
            build.running && build.minutes != null -> "${build.step}, about ${build.minutes} min left"
            build.running -> build.step
            build.step.isNotEmpty() -> build.step
            state.disc1 == null -> "Waiting for disc 1"
            else -> "Not built yet"
        }
        row(
            list, null, "Game", status, if (state.needsBuild) percent(build.fraction) else "Ready",
            detailColor = if (build.problem != null) HomeColors.LOW else HomeColors.WHITE
        )
        list.addView(ProgressView(context, if (state.needsBuild) build.fraction else 1f),
            LinearLayout.LayoutParams(MATCH_PARENT, px(24)).apply { setMargins(px(18), px(4), px(18), px(8)) })
        when {
            !state.needsBuild -> row(list, "start", "Play") { actions.play() }
            build.running -> row(list, "stop", "Stop") { actions.stopBuild() }
            else -> {
                if (state.disc1 != null) {
                    val name = if (build.problem != null) "Try again" else if (build.step.isEmpty()) "Build" else "Go on"
                    row(list, "build", name) { actions.startBuild() }
                }
                row(list, "folder", "Choose disc folder") { actions.chooseDiscFolder() }
            }
        }
        info(
            when {
                build.problem != null -> build.problem
                !state.needsBuild -> "All done. This isn't needed again until the app is updated."
                build.running -> "Keep this app open and the device charged. If it's cut off, it goes on later."
                state.otherRegionFound && state.disc1 == null -> "Found Symphonia from another region. This version needs the USA discs."
                else -> "Choose the folder with your USA discs (ISO or RVZ). The game is built once, on this device."
            }
        )
    }

    private fun percent(fraction: Float) = "${(fraction * 100).toInt()}%"

    private fun buildAdvanced() {
        header("Advanced")
        val list = list()
        row(list, "speed", "Show speed while playing", end = if (state.showSpeed) "On" else "Off") {
            actions.setShowSpeed(!state.showSpeed)
        }
        row(list, "intro", "Skip the intro", end = if (state.skipIntro) "On" else "Off") {
            actions.setSkipIntro(!state.skipIntro)
        }
        row(list, "shaders", "Build shaders in the background", end = if (state.backgroundShaders) "On" else "Off") {
            actions.setBackgroundShaders(!state.backgroundShaders)
        }
        row(list, "buttons", "Buttons in the game", end = if (state.gameButtons) "Symbols" else "Original") {
            actions.setGameButtons(!state.gameButtons)
        }
        row(list, "backups", "Save backups", end = if (state.backups == 0) "None" else "${state.backups}") {
            actions.openBackups()
        }
        state.discArt?.let { on ->
            row(list, "art", "Launcher art", end = if (on) "Game" else "Plain") { actions.setDiscArt(!on) }
        }
        info("Runs on Dolphin and ModernGekko, both open source (GPL).")
    }

    // Building blocks

    private fun list(beside: View? = null): LinearLayout {
        val list = window().apply { setPadding(px(18), px(12), px(18), px(12)) }
        val place = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = px(6) }
        if (beside == null) {
            screen.addView(list, place)
        } else {
            val line = LinearLayout(context).apply {
                clipChildren = false
                clipToPadding = false
            }
            line.addView(list, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            line.addView(beside, LinearLayout.LayoutParams(px(160), MATCH_PARENT).apply { marginStart = px(12) })
            screen.addView(line, place)
        }
        return list
    }

    private fun info(message: String): GameText {
        val box = window().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(24), 0, px(20), 0)
        }
        val text = GameText(context, message, 21)
        box.addView(text, LinearLayout.LayoutParams(MATCH_PARENT, px(30)))
        screen.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, px(56)).apply { topMargin = px(6) })
        return text
    }

    companion object {
        /** Works for plain paths and for content:// URIs, whose separators are encoded. */
        fun fileName(path: String): String =
            java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8").substringAfterLast('/')
    }
}
