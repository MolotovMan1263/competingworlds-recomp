// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import androidx.core.view.doOnNextLayout
import androidx.fragment.app.Fragment
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.activities.EmulationActivity
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import java.text.DateFormat

/** Grade Shop bonuses, with the values from Core/Symphonia.h. The game keeps them in its save data. */
object Bonuses {
    const val TENSION = 0x04
    const val COMBO_EXP = 0x08
    const val HALF_EXP = 0x10
    const val DOUBLE_EXP = 0x20
    const val TEN_TIMES_EXP = 0x40
    const val GRADE = 0x80
    const val ITEMS_30 = 0x10000
    private const val EXP = HALF_EXP or DOUBLE_EXP or TEN_TIMES_EXP

    // The game multiplies these together, so ten times and half make the 5x that its shop doesn't sell.
    private val expSteps = listOf(
        0 to "Normal", DOUBLE_EXP to "2x", (TEN_TIMES_EXP or HALF_EXP) to "5x", TEN_TIMES_EXP to "10x", HALF_EXP to "Half"
    )

    fun expName(bonuses: Int) = expSteps.firstOrNull { it.first == bonuses and EXP }?.second ?: "Mixed"

    fun nextExp(bonuses: Int): Int {
        val now = expSteps.indexOfFirst { it.first == bonuses and EXP }
        return (bonuses and EXP.inv()) or expSteps[(now + 1) % expSteps.size].first
    }
}

data class PauseState(
    val resolution: Int = 1, val touchButtons: Boolean = false, val showSpeed: Boolean = false,
    val shape: Int = ScreenShape.WIDE,
    val smoothWorld: Boolean = false,
    /** See [Bonuses]. Null when no game has been started or loaded yet. */
    val bonuses: Int? = null,
    /** Null when there is no second screen. */
    val lowerScreen: Boolean? = null,
    val blur: Boolean = true,
    /** See [Cheats]. */
    val cheats: Int = 0,
    /** Empty when no game has been started or loaded yet. */
    val affection: List<Affection> = emptyList(),
    val fastForward: Boolean = false,
    /** Predicted pictures in between. Null when the device can't make or show them. */
    val frameDoubling: Boolean? = null,
    /** When this disc's quick save was made, or null if there is none. */
    val quickSaved: String? = null
)

/** The menu over the paused game. */
@SuppressLint("ViewConstructor")
class PauseView(context: Context, private val actions: Actions) : GameScreen(context) {
    interface Actions {
        fun resume()
        fun setResolution(scale: Int)
        fun setShape(shape: Int)
        fun setSmoothWorld(smooth: Boolean)
        fun setFrameDoubling(on: Boolean) = Unit
        fun setBonuses(bonuses: Int)
        fun setLowerScreen(shown: Boolean) = Unit
        fun setBlur(blur: Boolean)
        fun setCheats(cheats: Int)
        fun give(gift: Gift): Boolean
        fun setAffection(character: Int, value: Int)
        fun setFastForward(on: Boolean)
        fun quickSave()
        fun quickLoad()
        fun openControls()
        fun setTouchButtons(shown: Boolean)
        fun setShowSpeed(shown: Boolean)
        fun takeScreenshot()
        fun openAllSettings()
        fun exitGame()
    }

    private var state = PauseState()
    private enum class Page(val title: String, val entry: String) {
        MENU("Paused", "resume"), BONUSES("Bonuses", "bonuses"), DISPLAY("Display", "display"),
        CHEATS("Cheats", "cheats"), AFFECTION("Affection", "affection")
    }

    private var page = Page.MENU
    /** The entry that will act when it is selected once more. */
    private var asked: String? = null
    private val given = mutableSetOf<Gift>()
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(px(22), px(12), px(22), px(14))
    }
    private val list = window().apply { setPadding(px(18), px(8), px(14), px(8)) }
    private val hint = GameText(context, "", 21)

    init {
        setBackgroundColor(0x80000000.toInt())
        // Keeps touches from reaching the game's on-screen buttons.
        isClickable = true
        isFocusable = false
        column.addView(list, LinearLayout.LayoutParams(px(340), 0, 1f).apply { topMargin = px(6) })
        val box = window().apply { setPadding(px(24), px(13), px(20), px(13)) }
        box.addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, px(30)))
        column.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, px(56)).apply { topMargin = px(6) })
        addView(column, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        build("resume")
    }

    fun render(newState: PauseState) {
        if (newState == state) return
        state = newState
        build(list.findFocus()?.tag as? String)
    }

    /** Leaves the open page. Returns false if the menu itself should close. */
    fun back(): Boolean {
        if (page == Page.MENU) return false
        val from = page
        open(if (from == Page.AFFECTION) Page.CHEATS else Page.MENU, from.entry)
        return true
    }

    private fun build(focus: String?) {
        if (column.childCount > 2) column.removeViewAt(0)
        val title = TitleView(context, page.title).apply {
            setOnClickListener { if (!back()) actions.resume() }
            isFocusable = false
        }
        column.addView(title, 0, LinearLayout.LayoutParams(px(300), px(46)))
        list.removeAllViews()
        when (page) {
            Page.MENU -> buildMenu()
            Page.BONUSES -> buildBonuses()
            Page.DISPLAY -> buildDisplay()
            Page.CHEATS -> buildCheats()
            Page.AFFECTION -> buildAffection()
        }
        if (focus != null) {
            doOnNextLayout { list.findViewWithTag<View>(focus)?.requestFocus() }
        }
        updateHint()
    }

    private fun entry(tag: String, name: String, end: String = "", onClick: () -> Unit) {
        row(list, tag, name, end = end, onClick = onClick)
        (list.getChildAt(list.childCount - 1).layoutParams as LinearLayout.LayoutParams).apply {
            height = 0
            weight = 1f
        }
    }

    private fun entry(tag: String, name: String, on: Boolean, onClick: () -> Unit) =
        entry(tag, name, if (on) "On" else "Off", onClick)

    private fun open(newPage: Page, focus: String) {
        page = newPage
        build(focus)
    }

    private fun buildMenu() {
        entry("resume", "Resume") { actions.resume() }
        entry("quicksave", "Quick save") { actions.quickSave() }
        entry("quickload", "Quick load", state.quickSaved ?: "None") {
            if (state.quickSaved != null) twice("quickload") { actions.quickLoad() }
        }
        entry("fast", "Fast forward", state.fastForward) { actions.setFastForward(!state.fastForward) }
        entry("bonuses", "Bonuses") { open(Page.BONUSES, "exp") }
        entry("cheats", "Cheats") { open(Page.CHEATS, Cheats.switches[0].first) }
        entry("display", "Display") { open(Page.DISPLAY, "resolution") }
        entry("controls", "Controls") { actions.openControls() }
        entry("screenshot", "Take screenshot") { actions.takeScreenshot() }
        entry("exit", "Exit game") { twice("exit") { actions.exitGame() } }
    }

    /** Runs [action] when the same entry is selected a second time. */
    private fun twice(tag: String, action: () -> Unit) {
        if (asked == tag) {
            asked = null
            action()
        } else {
            asked = tag
        }
        updateHint()
    }

    private fun buildDisplay() {
        entry("resolution", "Resolution", "${state.resolution}x") {
            actions.setResolution(if (state.resolution >= 4) 1 else state.resolution + 1)
        }
        entry("shape", "Picture", ScreenShape.name(state.shape)) { actions.setShape(ScreenShape.next(state.shape)) }
        entry("smooth", "60 fps overworld", state.smoothWorld) { actions.setSmoothWorld(!state.smoothWorld) }
        state.frameDoubling?.let { on -> entry("double", "120 fps (beta)", on) { actions.setFrameDoubling(!on) } }
        entry("blur", "Background blur", state.blur) { actions.setBlur(!state.blur) }
        state.lowerScreen?.let { shown -> entry("lower", "Lower screen", shown) { actions.setLowerScreen(!shown) } }
        entry("speed", "Show speed", state.showSpeed) { actions.setShowSpeed(!state.showSpeed) }
        entry("touch", "Touch buttons", state.touchButtons) { actions.setTouchButtons(!state.touchButtons) }
        entry("settings", "All settings") { actions.openAllSettings() }
        entry("back", "Back") { back() }
    }

    private fun buildCheats() {
        val cheats = state.cheats
        for ((tag, name, bit) in Cheats.switches) {
            entry(tag, name, cheats and bit != 0) { actions.setCheats(cheats xor bit) }
        }
        entry("enemies", "Map enemies", Cheats.enemies(cheats)) {
            actions.setCheats(Cheats.nextEnemies(cheats))
        }
        // These need a game in progress.
        if (state.affection.isNotEmpty()) {
            entry("affection", "Affection") { open(Page.AFFECTION, "who2") }
            for (gift in Gift.entries) {
                entry(gift.name, gift.title, if (gift in given) "Done" else "") {
                    twice(gift.name) {
                        if (actions.give(gift)) given += gift
                        build(gift.name)
                    }
                }
            }
        }
        entry("back", "Back") { back() }
    }

    private fun buildAffection() {
        for (who in state.affection) {
            entry("who${who.id}", who.name, "${who.value}") {
                Affection.toLead(state.affection, who.id)?.let { value ->
                    twice("who${who.id}") { actions.setAffection(who.id, value) }
                }
            }
        }
        entry("back", "Back") { back() }
    }

    private fun buildBonuses() {
        val bonuses = state.bonuses
        if (bonuses != null) {
            fun switch(tag: String, name: String, bit: Int) =
                entry(tag, name, bonuses and bit != 0) { actions.setBonuses(bonuses xor bit) }
            entry("exp", "EXP", Bonuses.expName(bonuses)) { actions.setBonuses(Bonuses.nextExp(bonuses)) }
            switch("grade", "Extra Grade", Bonuses.GRADE)
            switch("items", "Hold 30 items", Bonuses.ITEMS_30)
            switch("tension", "More tension", Bonuses.TENSION)
            switch("combo", "Combo EXP", Bonuses.COMBO_EXP)
        }
        // Takes the focus when there is nothing to choose.
        entry(if (bonuses != null) "back" else "exp", "Back") { back() }
    }

    override fun focusMoved() {
        if (list.findFocus()?.tag != asked) asked = null
        updateHint()
    }

    private fun updateHint() {
        val tag = list.findFocus()?.tag
        hint.color = if (asked != null) HomeColors.LOW else HomeColors.WHITE
        hint.text = when {
            asked == "quickload" -> "What you did since then will be lost. Select again to go back."
            asked == "exit" -> "Progress since your last save will be lost. Select again to exit."
            asked != null -> "This can't be switched off again. Select again to do it."
            page == Page.BONUSES -> bonusHint(tag)
            page == Page.CHEATS -> cheatHint(tag)
            page == Page.AFFECTION -> affectionHint(tag)
            else -> menuHint(tag)
        }
    }

    private fun cheatHint(tag: Any?) = when (tag) {
        "hp" -> "The party's HP refills all the time in battle. A huge hit can still knock them out."
        "tp" -> "The party's TP stays full in battle."
        "unison" -> "Unison Attacks are always ready."
        "fast" -> "The gauge fills after 150 hits instead of 200, like in later versions."
        "save" -> "Save from the game's own menu, away from save points too."
        "enemies" -> "Select to change how often enemies find you."
        "affection" -> "How much everyone likes Lloyd. It shapes some story scenes."
        "back" -> if (state.affection.isEmpty()) "Load a game to see the rest of the cheats."
        else "Use a spare save slot if you want to keep your real one untouched."
        else -> Gift.entries.firstOrNull { it.name == tag }?.hint ?: ""
    }

    private fun affectionHint(tag: Any?): String {
        val who = state.affection.firstOrNull { "who${it.id}" == tag } ?: return "Higher means they like Lloyd more."
        return if (Affection.toLead(state.affection, who.id) == null) "${who.name} likes Lloyd the most."
        else "Select to make ${who.name} like Lloyd the most."
    }

    private fun quickButton(key: Int, name: String) =
        if (QuickSave.uses(key)) " In the game, hold ${Symbols.shown(context).word(name)}." else ""

    private fun menuHint(tag: Any?) = when (tag) {
        "bonuses" -> "Grade Shop bonuses, without finishing the game first."
        "fast" -> if (FastForward.usesL1) "3x speed. In the game, hold ${Symbols.shown(context).word("L1")}, or tap it to switch." else "3x speed."
        "cheats" -> "HP, TP, saving anywhere, affection and more."
        "display" -> "Resolution, widescreen, 60 fps, touch buttons and more."
        "shape" -> "Whole screen is experimental on screens wider than 16:9."
        "quicksave" -> "Keeps this exact moment." + quickButton(KeyEvent.KEYCODE_BUTTON_THUMBL, "L3") + " Save in the game too."
        "quickload" -> if (state.quickSaved == null) "There is no quick save yet."
        else "Goes back to your quick save." + quickButton(KeyEvent.KEYCODE_BUTTON_THUMBR, "R3")
        "blur" -> "The game's soft focus on the scenery. Off is sharper."
        "back" -> "Return to the menu."
        "resolution" -> "Select to change. Higher is sharper but works the device harder."
        "wide" -> "Shows more of the world. Menus and movies keep their shape."
        "smooth" -> "Smoother, but more work. The rest of the game is 60 already."
        "double" -> "Experimental. Guesses extra pictures, so there may be stutter or smearing."
        "lower" -> "Party and quick settings on the second screen."
        "controls" -> "See and change the buttons."
        "touch" -> "Buttons on the screen, for playing without a gamepad."
        "speed" -> "100% is full speed."
        "screenshot" -> "Save a picture of the game."
        "settings" -> "Every Dolphin setting."
        "exit" -> "Save in the game first to keep your progress."
        else -> "Return to the game."
    }

    private fun bonusHint(tag: Any?) = if (state.bonuses == null) {
        "Start or load a game first, then come back here."
    } else when (tag) {
        "exp" -> "EXP earned from battles. Select to change."
        "grade" -> "Doubles the Grade you gain or lose in battle."
        "items" -> "Carry up to 30 of each item instead of 20."
        "tension" -> "The party's tension builds faster in battle."
        "combo" -> "Normal EXP drops to 1, but long combos pay far more."
        else -> "Bonuses are kept in your save when you save the game."
    }
}

/** Hosts [PauseView] over the running game. [EmulationActivity] pauses and resumes around it. */
class PauseFragment : Fragment(), PauseView.Actions {
    /** Stays valid after the menu has closed, unlike [requireActivity]. */
    private lateinit var game: EmulationActivity

    override fun onAttach(context: Context) {
        super.onAttach(context)
        game = context as EmulationActivity
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        PauseView(inflater.context, this)

    override fun onResume() {
        super.onResume()
        game.onPauseMenuShown()
        refresh()
    }

    /** The game is paused, so its status doesn't follow changes made here. */
    private var affection: List<Affection>? = null

    private fun refresh() {
        (view as? PauseView)?.render(
            PauseState(
                IntSetting.GFX_EFB_SCALE.int,
                BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.boolean,
                BooleanSetting.GFX_SHOW_SPEED.boolean,
                ScreenShape.read(),
                BooleanSetting.SYMPHONIA_WORLD_60FPS.boolean,
                NativeLibrary.GetSymphoniaBonuses().takeIf { it >= 0 },
                game.lowerScreen.takeIf { it.available }?.enabled,
                BooleanSetting.SYMPHONIA_BLUR.boolean,
                IntSetting.SYMPHONIA_CHEATS.int,
                affection ?: LiveStatus.parse(NativeLibrary.GetSymphoniaStatus())?.affection.orEmpty()
                    .also { affection = it },
                FastForward.active,
                BooleanSetting.SYMPHONIA_FRAME_DOUBLING.boolean
                    .takeIf { NativeLibrary.CanDoubleFrames() && FastScreen.mode(game) != null },
                NativeLibrary.GetSymphoniaQuickSaveTime().takeIf { it > 0 }?.let {
                    DateUtils.formatSameDayTime(it, System.currentTimeMillis(), DateFormat.SHORT, DateFormat.SHORT).toString()
                }
            )
        )
    }

    private fun save(change: () -> Unit) {
        change()
        NativeConfig.save(NativeConfig.LAYER_BASE)
        refresh()
    }

    override fun resume() = game.closePauseMenu()

    override fun setResolution(scale: Int) =
        save { IntSetting.GFX_EFB_SCALE.setInt(NativeConfig.LAYER_BASE_OR_CURRENT, scale) }

    override fun setShape(shape: Int) =
        save { ScreenShape.write(NativeConfig.LAYER_BASE_OR_CURRENT, shape) }

    override fun setSmoothWorld(smooth: Boolean) =
        save { BooleanSetting.SYMPHONIA_WORLD_60FPS.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, smooth) }

    override fun setFrameDoubling(on: Boolean) {
        save { BooleanSetting.SYMPHONIA_FRAME_DOUBLING.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, on) }
        FastScreen.apply(game)
    }

    override fun setLowerScreen(shown: Boolean) {
        game.lowerScreen.enabled = shown
        refresh()
    }

    override fun setBonuses(bonuses: Int) {
        NativeLibrary.SetSymphoniaBonuses(bonuses)
        refresh()
    }

    override fun setBlur(blur: Boolean) =
        save { BooleanSetting.SYMPHONIA_BLUR.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, blur) }

    override fun setCheats(cheats: Int) =
        save { IntSetting.SYMPHONIA_CHEATS.setInt(NativeConfig.LAYER_BASE_OR_CURRENT, cheats) }

    override fun give(gift: Gift) = NativeLibrary.GiveSymphonia(gift.ordinal)

    override fun setAffection(character: Int, value: Int) {
        if (NativeLibrary.SetSymphoniaAffection(character, value)) {
            affection = affection?.map { if (it.id == character) it.copy(value = value) else it }
        }
        refresh()
    }

    override fun setFastForward(on: Boolean) {
        FastForward.lock(on)
        refresh()
    }

    override fun quickSave() {
        game.closePauseMenu()
        QuickSave.save(game::say)
    }

    override fun quickLoad() {
        game.closePauseMenu()
        QuickSave.load(game::say)
    }

    /** Returns true if this only went back a page. */
    fun back() = (view as? PauseView)?.back() == true

    override fun openControls() = startActivity(
        Intent(requireContext(), HomeActivity::class.java).putExtra(HomeActivity.EXTRA_SCREEN, HomeSection.CONTROLS.name)
    )

    override fun setTouchButtons(shown: Boolean) {
        save { BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, shown) }
        game.refreshTouchButtons()
    }

    override fun setShowSpeed(shown: Boolean) = save {
        BooleanSetting.GFX_SHOW_SPEED.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, shown)
        BooleanSetting.GFX_SHOW_FPS.setBoolean(NativeConfig.LAYER_BASE_OR_CURRENT, shown)
    }

    override fun takeScreenshot() {
        // The picture is taken from the next frame, so the game has to be running.
        game.closePauseMenu()
        NativeLibrary.SaveScreenShot()
    }

    override fun openAllSettings() = game.handleMenuAction(EmulationActivity.MENU_ACTION_SETTINGS)

    override fun exitGame() = game.handleMenuAction(EmulationActivity.MENU_ACTION_EXIT)
}
