// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.recomp.BuildProgress
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi-notouch-dpad")
class HomeScreenTest {
    private val calls = mutableListOf<String>()
    private val actions = object : HomeView.Actions {
        override fun play() { calls += "play" }
        override fun setShape(shape: Int) { calls += "shape $shape" }
        override fun setResolution(scale: Int) { calls += "res$scale" }
        override fun choosePack() { calls += "pack" }
        override fun setTextures(on: Boolean) { calls += "textures $on" }
        override fun findPack() { calls += "find" }
        override fun changeButton(control: PadControl) { calls += "change ${control.name}" }
        override fun goBack() { calls += "back" }
        override fun resetButtons() { calls += "reset" }
        override fun setTouchButtons(shown: Boolean) { calls += "touch$shown" }
        override fun chooseDiscFolder() { calls += "folder" }
        override fun rescanDiscs() { calls += "rescan" }
        override fun setJapaneseVoices(where: Int) { calls += "voices $where" }
        override fun chooseExtras(turnOn: Boolean) { calls += if (turnOn) "extras file, on" else "extras file" }
        override fun openOutfits() { calls += "outfits" }
        override fun setExtras(on: Boolean) { calls += "extras $on" }
        override fun setShowSpeed(shown: Boolean) { calls += "speed$shown" }
        override fun setSkipIntro(skip: Boolean) { calls += "intro$skip" }
        override fun setBackgroundShaders(on: Boolean) { calls += "shaders$on" }
        override fun openBackups() { calls += "backups" }
        override fun openSlot(slot: Int) { calls += "slot $slot" }
        override fun openWeapon(who: Int) { calls += "weapon $who" }
        override fun openGear() { calls += "gear" }
        override fun openItems() { calls += "items" }
        override fun openGald() { calls += "gald" }
        override fun openGrade() { calls += "grade" }
        override fun openAffection() { calls += "affection" }
        override fun openCooking() { calls += "cooking" }
        override fun openTitles() { calls += "titles" }
        override fun openLevels() { calls += "levels" }
        override fun openTechs() { calls += "techs" }
        override fun openEx() { calls += "ex" }
        override fun setAwake(on: Boolean) { calls += "awake $on" }
        override fun startBuild() { calls += "build" }
        override fun stopBuild() { calls += "stop" }
        override fun setSymbols(symbols: Symbols) { calls += "symbols $symbols" }
        override fun setGameButtons(on: Boolean) { calls += "game buttons $on" }
        override fun setDiscArt(on: Boolean) { calls += "art $on" }
    }

    private val ready = HomeState(
        scanning = false,
        disc1 = "/sdcard/Symphonia/Tales of Symphonia (Disc 1).iso",
        disc2 = "/sdcard/Symphonia/Tales of Symphonia (Disc 2).iso",
        saves = saves(),
        gamepad = "Odin Controller",
        mapping = mapOf(
            PadControl.A to "A", PadControl.B to "B", PadControl.X to "X", PadControl.Y to "Y",
            PadControl.Z to "R1", PadControl.ARTES to "L1", PadControl.START to "Start", PadControl.L to "L2", PadControl.R to "R2",
            PadControl.STICK to "Left stick", PadControl.C_STICK to "Right stick",
            PadControl.DPAD to MappingText.describe("`Axis 16-`|`Up`")
        ),
        touchButtons = false
    )

    private fun home(state: HomeState): HomeView {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        activity.actionBar?.hide()
        val view = HomeView(activity, actions)
        activity.setContentView(view)
        view.render(state)
        ShadowLooper.idleMainLooper()
        layOut(view)
        return view
    }

    /** A made-up save file with the layout [SaveReader] describes. */
    internal fun saveFile(slot: Int = 1): ByteArray {
        val data = java.nio.ByteBuffer.allocate(0x40 + 3 * 0x2000)
        fun text(at: Int, value: String) = value.forEachIndexed { i, c -> data.put(at + i, c.code.toByte()) }
        text(0, "GQSEAF")
        text(8, "TOS_%03d".format(slot - 1))
        data.putInt(0x28, 700000000).putShort(0x38, 3).putInt(0x3C, 0)
        text(0x40, "TALES OF SYMPHONIA")
        text(0x60, "No.%03d Lv 30   10:20".format(slot))
        fun at(offset: Int) = 0x40 + offset
        data.putInt(at(0x2050), (10 * 60 + 20) * 3600).putInt(at(0x2054), 123456)
        data.putShort(at(0x2058), 200).putShort(at(0x205A), 25)
        listOf(1, 4, 3, 5, 6, 2, 7, 8).forEachIndexed { i, id -> data.put(at(0x205C) + i, id.toByte()) }
        listOf("Lloyd", "Colette", "Genis", "Raine", "Sheena", "Zelos", "Presea", "Regal", "Kratos").forEachIndexed { i, name ->
            val who = at(0x20D8) + i * 0x1C
            text(who, name)
            data.put(who + 0x0D, (30 + i % 3).toByte())
            // Presea is down.
            listOf(if (i == 6) 0 else 1500 - 90 * i, 1900 - 60 * i, 150 + 10 * i, 180 + 12 * i)
                .forEachIndexed { k, v -> data.putShort(who + 0x0E + 2 * k, v.toShort()) }
            data.putInt(at(0x2098) + 4 * i, 200 - 20 * i)
        }
        return SaveWeapons.sign(data.array())
    }

    private fun saves() = listOf(SaveReader.parse(saveFile(1))!!, SaveReader.parse(saveFile(2))!!)

    @Before
    fun useGamepad() = InstrumentationRegistry.getInstrumentation().setInTouchMode(false)

    private fun layOut(view: View) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 1920, 1080)
        ShadowLooper.idleMainLooper()
    }

    private fun shoot(view: View, name: String) {
        ShadowLooper.idleMainLooper()
        layOut(view)
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File(System.getProperty("java.io.tmpdir")!!, "symphonia-shots").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun HomeView.press(direction: Int) {
        // The same focus search the system does for an unhandled D-pad press.
        findFocus().focusSearch(direction)?.requestFocus(direction)
        ShadowLooper.idleMainLooper()
        layOut(this)
    }

    @Test
    fun renderEverySection() {
        shoot(home(ready), "1-home")
        for (section in HomeSection.entries.drop(1)) {
            val view = home(ready)
            view.show(section)
            layOut(view)
            shoot(view, "${section.ordinal + 1}-${section.name.lowercase()}")
        }
        shoot(home(HomeState(scanning = false)), "7-first-run")
        val view = home(ready)
        view.show(HomeSection.SAVES)
        layOut(view)
        view.findViewWithTag<View>("slot3").requestFocus()
        shoot(view, "8-empty-slot")
    }

    @Test
    fun changingButtons() {
        val view = home(ready)
        view.show(HomeSection.CONTROLS)
        layOut(view)
        assertEquals("L", view.findFocus()?.tag)
        view.press(View.FOCUS_RIGHT)
        assertEquals("R", view.findFocus()?.tag)
        view.press(View.FOCUS_DOWN)
        view.press(View.FOCUS_DOWN)
        view.press(View.FOCUS_DOWN)
        assertEquals("X", view.findFocus()?.tag)
        shoot(view, "4-controls")
        view.findFocus().performClick()
        assertEquals(listOf("change X"), calls)
        view.showCapture(PadControl.X)
        shoot(view, "9-press-button")
        view.showCapture(PadControl.STICK, 1)
        shoot(view, "9-push-stick")
        view.showCapture(null)
        view.render(ready.copy(mapping = ready.mapping + (PadControl.X to "L1")))
        layOut(view)
        assertEquals("X", view.findFocus()?.tag)
    }

    @Test
    fun buttonSymbols() {
        for (kind in Symbols.entries.drop(1)) {
            val view = home(ready.copy(symbols = kind, symbolsShown = kind))
            view.show(HomeSection.CONTROLS)
            layOut(view)
            view.findViewWithTag<View>("symbols").requestFocus()
            shoot(view, "19-symbols-${kind.name.lowercase()}")
            view.findFocus().performClick()
        }
        assertEquals(listOf("symbols XBOX", "symbols NINTENDO", "symbols AUTO"), calls)

        assertEquals(Symbols.PLAYSTATION, Symbols.shown(Symbols.PLAYSTATION, null))
        assertEquals(Symbols.XBOX, Symbols.shown(Symbols.AUTO, null))
        assertEquals(listOf("L1", "LB", "L"), Symbols.entries.drop(1).map { it.word("L1") })

        // What has no symbol, or no room, is written out instead.
        val canvas = android.graphics.Canvas(android.graphics.Bitmap.createBitmap(200, 40, android.graphics.Bitmap.Config.ARGB_8888))
        val painter = SymbolPainter(org.robolectric.RuntimeEnvironment.getApplication())
        fun drawn(text: String, room: Float = 200f) = painter.draw(canvas, text, Symbols.PLAYSTATION, 0f, 20f, 30f, room)
        assertTrue(drawn("A") && drawn("L1 / D-pad") && drawn("Left stick"))
        for (kind in Symbols.entries.drop(1)) {
            for (input in listOf("A", "B", "X", "Y", "L1", "R1", "L2", "R2", "L3", "R3", "Start", "Select", "Right stick")) {
                assertTrue(kind.picture(input) in SymbolPainter.pictures(org.robolectric.RuntimeEnvironment.getApplication()))
            }
        }

        // The AYN Thor's own buttons, mapped to the places that they have on a GameCube controller
        val thor = mapOf(PadControl.A to "B", PadControl.B to "Y", PadControl.X to "A", PadControl.Y to "X")
        assertEquals("playstation S E W N R1 L2 R2 START LS RS DPAD".replace("S E W N", "S W E N"),
            Symbols.PLAYSTATION.forGame(ready.mapping + thor.mapValues { Symbols.places(it.value, true) }))
        assertEquals("B / L1", Symbols.places("B / L1", false))

        // Choosing a set turns it on in the game as well, until it's switched off there.
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        assertFalse(Symbols.inGame(app))
        Symbols.choose(app, Symbols.PLAYSTATION)
        assertTrue(Symbols.inGame(app))
        Symbols.setInGame(app, false)
        assertFalse(Symbols.inGame(app))

        // A guess, until the player shows the lowest button of that gamepad
        assertTrue(Symbols.byLetter(app, 0x2020, 0x0112))
        assertFalse(Symbols.byLetter(app, 0x045E, 0x02E0))
        assertFalse(Symbols.knowsLowest(app, 0x2020, 0x0112))
        Symbols.setLowest(app, 0x2020, 0x0112, false)
        assertTrue(Symbols.knowsLowest(app, 0x2020, 0x0112))
        assertFalse(Symbols.byLetter(app, 0x2020, 0x0112))
        assertTrue(Symbols.byLetter(app, 0x2020, 0x0111)) // another one stays as it was

        // The setting for the game follows the mapping, and leaves out what it has no picture for.
        assertEquals("playstation S E W N R1 L2 R2 START LS RS DPAD", Symbols.PLAYSTATION.forGame(ready.mapping))
        assertEquals("nintendo - E W N R1 L2 R2 START LS RS DPAD", Symbols.NINTENDO.forGame(ready.mapping + (PadControl.A to "Axis 5")))
        calls.clear()
        val advanced = home(ready)
        advanced.show(HomeSection.ADVANCED)
        layOut(advanced)
        advanced.findViewWithTag<View>("buttons").performClick()
        advanced.findViewWithTag<View>("shaders").performClick()
        assertEquals(listOf("game buttons true", "shadersfalse"), calls)
        assertFalse(drawn("Not set") || drawn("Axis 5") || drawn("A / Space") || drawn("Start", 20f))
    }

    @Test
    fun everyControlFitsTheDrawing() {
        for (control in PadControl.entries) {
            assertTrue(control.name, control.x - control.size / 2 >= 0 && control.x + control.size / 2 <= 400)
            assertEquals(control.name, if (control.isDirectional) 4 else 1, control.steps)
        }
        // Two controls sharing a spot couldn't both be tapped.
        for (a in PadControl.entries) for (b in PadControl.entries) if (a < b) {
            val apart = kotlin.math.hypot(a.x - b.x, a.y - b.y)
            assertTrue("$a $b", apart > maxOf(a.size, b.size) / 2)
        }
    }

    @Test
    fun quickSave() {
        val said = mutableListOf<String>()
        var result = 0
        QuickSave.background = { it() }
        SecondArtes.takes = { false }
        QuickSave.save = { result }
        QuickSave.load = { result }
        val l3 = android.view.KeyEvent.KEYCODE_BUTTON_THUMBL
        val r3 = android.view.KeyEvent.KEYCODE_BUTTON_THUMBR
        QuickSave.setUses(l3, true)
        QuickSave.setUses(r3, true)
        fun key(action: Int, key: Int, repeat: Int = 0) = QuickSave.takeKey(android.view.KeyEvent(0, 0, action, key, repeat)) { said += it }
        fun wait(ms: Long) = ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        // Too short.
        assertTrue(key(0, l3)); wait(600); assertTrue(key(1, l3)); wait(2000)
        assertTrue(said.isEmpty())
        // Long enough, and only once.
        key(0, l3); wait(600); key(0, l3, 1); wait(5000); key(1, l3)
        assertEquals(listOf("Quick saved."), said)
        // The menu opens during a hold.
        key(0, r3); QuickSave.release(); wait(2000)
        assertEquals(1, said.size)
        result = 1
        key(0, r3); wait(1100); key(1, r3)
        result = 2
        key(0, r3); wait(1100); key(1, r3)
        assertEquals(listOf("There is no quick save yet.", "Wait until the game has finished saving."), said.drop(1))

        // It only says so once the file is complete, and doesn't start a second one meanwhile.
        val waiting = mutableListOf<() -> Unit>()
        QuickSave.background = { waiting += it }
        said.clear()
        result = 3
        repeat(2) { QuickSave.save { said += it } }
        wait(5000)
        assertTrue(said.isEmpty())
        waiting.single()(); wait(10)
        assertTrue(said.single().startsWith("The quick save couldn't be written."))
        QuickSave.load { said += it }
        assertEquals(2, waiting.size)
        QuickSave.background = { it() }
        SecondArtes.takes = { false }
        waiting[1](); wait(10)
        QuickSave.setUses(l3, false)
        assertFalse(key(0, l3))
        assertFalse(key(0, android.view.KeyEvent.KEYCODE_BUTTON_A))
        QuickSave.setUses(l3, true)
    }

    @Test
    fun pauseMenu() {
        FastForward.usesL1 = true
        for (key in listOf(android.view.KeyEvent.KEYCODE_BUTTON_THUMBL, android.view.KeyEvent.KEYCODE_BUTTON_THUMBR)) QuickSave.setUses(key, true)
        val seen = mutableListOf<String>()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        activity.actionBar?.hide()
        val view = PauseView(activity, object : PauseView.Actions {
            override fun resume() { seen += "resume" }
            override fun setResolution(scale: Int) { seen += "res$scale" }
            override fun setShape(shape: Int) { seen += "shape$shape" }
            override fun setSmoothWorld(smooth: Boolean) { seen += "smooth$smooth" }
            override fun setFrameDoubling(on: Boolean) { seen += "double$on" }
            override fun setBonuses(bonuses: Int) { seen += "bonus$bonuses" }
            override fun setBlur(blur: Boolean) { seen += "blur$blur" }
            override fun setCheats(cheats: Int) { seen += "cheats$cheats" }
            override fun give(gift: Gift): Boolean { seen += gift.name; return true }
            override fun setAffection(character: Int, value: Int) { seen += "love$character=$value" }
            override fun setFastForward(on: Boolean) { seen += "fast$on" }
            override fun quickSave() { seen += "save" }
            override fun quickLoad() { seen += "load" }
            override fun openControls() { seen += "controls" }
            override fun setTouchButtons(shown: Boolean) { seen += "touch$shown" }
            override fun setShowSpeed(shown: Boolean) { seen += "speed$shown" }
            override fun takeScreenshot() { seen += "screenshot" }
            override fun openAllSettings() { seen += "settings" }
            override fun exitGame() { seen += "exit" }
        })
        val frame = android.widget.FrameLayout(activity)
        // Stands in for the paused game.
        val game = System.getProperty("symphonia.gameshot")?.let { File(it) }?.takeIf { it.exists() }
        if (game != null) frame.addView(android.widget.ImageView(activity).apply {
            setImageBitmap(android.graphics.BitmapFactory.decodeFile(game.path))
            setBackgroundColor(android.graphics.Color.BLACK)
        })
        frame.addView(view)
        activity.setContentView(frame)
        layOut(frame)
        layOut(frame)
        assertEquals("resume", view.findFocus()?.tag)
        view.findFocus().performClick()
        view.render(PauseState(resolution = 3))
        layOut(frame)
        assertEquals("resume", view.findFocus()?.tag)
        shoot(frame, "10-pause")
        // Nothing to load yet, then only after asking.
        view.findViewWithTag<View>("quickload").requestFocus()
        repeat(2) { view.findFocus().performClick() }
        assertEquals(1, seen.size)
        view.render(PauseState(resolution = 3, quickSaved = "14:32"))
        layOut(frame)
        view.findFocus().performClick()
        assertEquals(1, seen.size)
        shoot(frame, "10-pause-load")
        view.findFocus().performClick()
        assertEquals("load", seen.removeAt(1))
        view.findViewWithTag<View>("quicksave").performClick()
        assertEquals("save", seen.removeAt(1))
        view.findViewWithTag<View>("display").requestFocus()
        view.findFocus().performClick()
        layOut(frame)
        assertEquals("resolution", view.findFocus()?.tag)
        view.findFocus().performClick()
        shoot(frame, "10-display")
        assertEquals(null, view.findViewWithTag<View>("double")) // the screen can't
        view.render(PauseState(resolution = 3, lowerScreen = true, frameDoubling = false))
        layOut(frame)
        view.findViewWithTag<View>("double").requestFocus()
        view.findFocus().performClick()
        assertEquals("doubletrue", seen.removeAt(seen.lastIndex))
        shoot(frame, "10-display-120")
        view.render(PauseState(resolution = 3))
        layOut(frame)
        assertTrue(view.back())
        layOut(frame)
        view.findViewWithTag<View>("exit").requestFocus()
        view.findFocus().performClick()
        assertEquals(listOf("resume", "res4"), seen)
        shoot(frame, "10-pause-exit")
        view.findFocus().performClick()
        assertEquals(listOf("resume", "res4", "exit"), seen)

        // No game in progress: nothing to switch, but still a way out.
        seen.clear()
        view.findViewWithTag<View>("bonuses").requestFocus()
        view.findFocus().performClick()
        layOut(frame)
        assertEquals("exp", view.findFocus()?.tag)
        assertEquals(null, view.findViewWithTag<View>("grade"))
        assertTrue(view.back())
        layOut(frame)
        assertEquals("bonuses", view.findFocus()?.tag)

        view.render(PauseState(resolution = 3, bonuses = 0x50 or Bonuses.GRADE))
        layOut(frame)
        view.findFocus().performClick()
        layOut(frame)
        assertEquals("exp", view.findFocus()?.tag)
        shoot(frame, "11-bonuses")
        view.findFocus().performClick()
        view.findViewWithTag<View>("items").performClick()
        view.findViewWithTag<View>("grade").performClick()
        assertEquals(listOf("bonus${0x40 or 0x80}", "bonus${0x100D0}", "bonus${0x50}"), seen)
        assertTrue(view.back())

        // Without a game, only the switches.
        seen.clear()
        layOut(frame)
        view.findViewWithTag<View>("cheats").requestFocus()
        view.findFocus().performClick()
        layOut(frame)
        assertEquals("hp", view.findFocus()?.tag)
        assertEquals(null, view.findViewWithTag<View>("GALD"))
        val love = listOf(1000, 600, 500, 1100, 300, 200, 100, 400).mapIndexed { i, v ->
            Affection(i + 2, listOf("Colette", "Genis", "Raine", "Sheena", "Zelos", "Presea", "Regal", "Kratos")[i], v)
        }
        val playing = PauseState(resolution = 3, bonuses = 0, affection = love, cheats = Cheats.TP or Cheats.FEW_ENEMIES)
        view.render(playing)
        layOut(frame)
        view.findFocus().performClick()
        view.findViewWithTag<View>("enemies").performClick()
        shoot(frame, "13-cheats")
        view.findViewWithTag<View>("GALD").requestFocus()
        view.findFocus().performClick()
        assertEquals(listOf("cheats${0x13}", "cheats${0x22}"), seen)
        shoot(frame, "13-cheats-ask")
        // Moving away forgets the question.
        view.findViewWithTag<View>("GRADE").requestFocus()
        view.findViewWithTag<View>("GALD").requestFocus()
        view.findFocus().performClick()
        assertEquals(2, seen.size)
        view.findFocus().performClick()
        layOut(frame)
        assertEquals("GALD", seen.last())
        assertEquals("GALD", view.findFocus()?.tag)
        view.findViewWithTag<View>("affection").performClick()
        layOut(frame)
        shoot(frame, "13-affection")
        view.findViewWithTag<View>("who5").performClick()
        view.findViewWithTag<View>("who5").performClick()
        assertEquals("GALD", seen.last())
        view.findFocus().performClick()
        view.findFocus().performClick()
        assertEquals("love2=1150", seen.last())
        assertTrue(view.back())
        layOut(frame)
        assertEquals("affection", view.findFocus()?.tag)
        assertTrue(view.back())
        assertFalse(view.back())
    }

    @Test
    fun fastForward() {
        val speeds = mutableListOf<Float>()
        FastForward.setSpeed = { speeds += it }
        FastForward.usesL1 = true
        var artes = false
        SecondArtes.takes = { artes && it == "Button L1" }
        fun key(action: Int, time: Long, repeat: Int = 0) = FastForward.takeKey(
            android.view.KeyEvent(0, time, action, android.view.KeyEvent.KEYCODE_BUTTON_L1, repeat)
        )
        // Held.
        assertTrue(key(0, 1000))
        key(0, 1500, 1)
        key(1, 2000)
        assertEquals(listOf(3f, 1f), speeds)
        // Tapped on, then off.
        key(0, 3000); key(1, 3100)
        assertTrue(FastForward.active)
        key(0, 4000); key(1, 4100)
        assertFalse(FastForward.active)
        // The menu opens during a hold.
        key(0, 5000)
        FastForward.release()
        assertFalse(FastForward.active)
        key(1, 5100)
        assertFalse(FastForward.active)
        // The game gets it while it shows the second set of artes, and also the end of a press that began then.
        speeds.clear()
        artes = true
        assertFalse(key(0, 5500))
        artes = false
        assertFalse(key(0, 5600, 1) || key(1, 5700))
        assertTrue(speeds.isEmpty())
        assertTrue(key(0, 5800))
        artes = true
        assertTrue(key(1, 5900))
        assertTrue(FastForward.active)
        FastForward.lock(false)
        artes = false
        FastForward.usesL1 = false
        assertFalse(key(0, 6000))
        FastForward.usesL1 = true
        assertFalse(FastForward.takeKey(android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_BUTTON_A)))
    }

    @Test
    fun backupsRestore() {
        val original = saveFile()
        val root = java.nio.file.Files.createTempDirectory("backups").toFile()
        val card = File(root, "card").apply { mkdirs() }
        val old = File(root, "old").apply { mkdirs() }
        assertTrue(SaveBackup.list(File(root, "missing")).isEmpty())
        File(old, "AF-GQSE-TOS_000_20250101-120000.gci").writeBytes(original)
        File(old, "AF-GQSE-TOS_000_20250102-120000.gci").writeBytes(original)
        File(old, "AF-GQSE-TOS_000_20250103-120000.gci").writeText("broken")
        val changed = original.copyOf().also { it[0x1000] = (it[0x1000] + 1).toByte() }
        File(card, "AF-GQSE-TOS_000.gci").writeBytes(changed)
        val backups = SaveBackup.list(old)
        assertEquals(listOf("20250102", "20250101"), backups.map { it.file.name.substring(16, 24) })
        backups.last().restore(card)
        assertTrue(File(card, "AF-GQSE-TOS_000.gci").readBytes().contentEquals(original))
        assertEquals(1, card.listFiles()!!.size)
        assertTrue(SaveBackup.list(old).first().file.readBytes().contentEquals(changed))
        // A file with this slot's usual name can hold another slot, or something else. It has to stay.
        for (other in listOf(original.copyOf().also { it[14] = '4'.code.toByte() }, "broken".toByteArray())) {
            File(card, "AF-GQSE-TOS_000.gci").writeBytes(other)
            backups.last().restore(card)
            assertTrue(File(card, "AF-GQSE-TOS_000.gci").readBytes().contentEquals(other))
            assertEquals("AF-GQSE-TOS_0000.gci", SaveTransfer.find(card, 1)!!.name)
            SaveTransfer.install(original, 1, card, old)
            assertEquals(2, card.listFiles()!!.size)
            assertTrue(File(card, "AF-GQSE-TOS_0000.gci").delete())
        }
        File(card, "AF-GQSE-TOS_000.gci").writeBytes(original)
        // The slot's file may have another name by now. There can only be one for each slot.
        File(card, "AF-GQSE-TOS_000.gci").renameTo(File(card, "mine.gci"))
        backups.last().restore(card)
        assertEquals(listOf("mine.gci"), card.list()!!.toList())
        root.deleteRecursively()
    }

    /** A made-up save that [SaveWeapons] accepts: everyone has the first weapon they can use. */
    fun weaponSave(): ByteArray {
        val bytes = saveFile()
        val data = java.nio.ByteBuffer.wrap(bytes)
        SaveWeapons.people.indices.forEach { who ->
            val first = SaveWeapons.choices(who).first()
            data.putShort(0x40 + 0x2200 + 0x2B8 + who * 0x118 + 0x4A, first.item.toShort())
            data.putShort(0x40 + 0x2200 + 0x2B8 + who * 0x118 + 0x3C, (50 + first.stats[0]).toShort())
            data.putShort(0x40 + 0x2200 + 0x2B8 + who * 0x118 + 0x2A, 500) // their own attack, times 10
            data.put(0x40 + 0x2200 + 0x2B8 + who * 0x118 + 0x10, 1) // level
        }
        return SaveWeapons.sign(bytes)
    }

    @Test
    fun weaponsGoIntoSaves() {
        val before = weaponSave()
        val slash = 0x40 + 0x2200 + 0x2B8 + 0x3C
        fun held(save: ByteArray, item: Int) = save[0x40 + 0x2200 + 0xEAD + item].toInt()
        val blade = SaveWeapons.equip(before, 0, 154)
        assertEquals("Material Blade", SaveWeapons.name(154))
        assertEquals(154, SaveWeapons.read(blade, 1)!!.items[0])
        assertEquals(50 + 820, java.nio.ByteBuffer.wrap(blade).getShort(slash).toInt())
        assertEquals(1, held(blade, 135))
        assertEquals(135, SaveWeapons.read(before, 1)!!.items[0]) // the original stays as it was
        val back = SaveWeapons.equip(blade, 0, 135)
        assertEquals(50 + 70, java.nio.ByteBuffer.wrap(back).getShort(slash).toInt())
        assertEquals(0 to 1, held(back, 135) to held(back, 154))
        assertEquals(5000, SaveWeapons.read(SaveWeapons.setPower(before, 3, 99999), 1)!!.power[3])
        val awake = SaveWeapons.setAwake(before, true)
        assertTrue(SaveWeapons.read(awake, 1)!!.awake)
        assertTrue(before.contentEquals(SaveWeapons.setAwake(awake, false)))
        assertTrue(runCatching { SaveWeapons.equip(before, 0, 174) }.isFailure) // Colette's
        before[0x3000] = 7
        assertEquals(null, SaveWeapons.read(before, 1))
        assertTrue(runCatching { SaveWeapons.setPower(before, 0, 1) }.isFailure)
        assertFalse(SaveWeapons.usable(ByteArray(0)))

        // Only the first of several changes makes a backup.
        val root = java.nio.file.Files.createTempDirectory("weapons").toFile()
        val card = File(root, "card")
        val old = File(root, "old")
        SaveTransfer.install(blade, 1, card, old)
        SaveTransfer.install(back, 1, card, old)
        SaveTransfer.install(awake, 1, card, old, keep = false)
        assertEquals(1, old.listFiles()!!.size)
        assertTrue(SaveWeapons.read(SaveTransfer.find(card, 1)!!.readBytes(), 1)!!.awake)

        // A change that makes no difference isn't the first one: the next still has to be backed up.
        assertFalse(SaveTransfer.change(1, card, old, true) { SaveWeapons.equip(it, 0, 135) })
        assertEquals(1, old.listFiles()!!.size)
        Thread.sleep(1100) // backups are named by the second
        assertTrue(SaveTransfer.change(1, card, old, true) { SaveWeapons.equip(it, 0, 154) })
        assertEquals(2, old.listFiles()!!.size)
        assertTrue(runCatching { SaveTransfer.change(3, card, old, true) { it } }.isFailure)
        root.deleteRecursively()
    }

    /** With a real save and what recomp/weapons.py made of it. */
    @Test
    fun weaponsMatchThePcVersion() {
        val folder = File(System.getenv("WEAPON_CHECK") ?: return)
        val save = File(folder, "iselia.gci").readBytes()
        fun hash(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val lines = File(folder, "expected.txt").readLines()
        for (line in lines) {
            val parts = line.split(" ")
            val (who, item) = parts.dropLast(1).takeLast(2).map { it.toInt() }
            val made = when (parts[0]) {
                "a" -> SaveWeapons.setAwake(save, true)
                "p" -> SaveWeapons.setPower(
                    SaveWeapons.equip(SaveWeapons.equip(save, who, item), who, SaveWeapons.choices(who).first().item), who, item * 20
                )
                else -> SaveWeapons.equip(save, who, item)
            }
            assertEquals(line, parts.last(), hash(made))
        }
        println("weapons compared: ${lines.size}")
    }

    @Test
    fun weaponPage() {
        val state = ready.copy(edit = EditState(2, 1234, 0, 0), weapons = WeaponState(2, listOf(154, 172, 189, 204, 214, 241, 257, 273, 227), listOf(5000, 0, 1234, 5000, 0, 5000, 5000, 5000, 5000), false))
        val view = home(state)
        view.show(HomeSection.SAVES)
        layOut(view)
        view.show(HomeSection.WEAPONS)
        layOut(view)
        assertEquals("who0", view.findFocus()?.tag)
        shoot(view, "11-weapons")
        view.press(View.FOCUS_RIGHT)
        assertEquals("who5", view.findFocus()?.tag)
        view.findFocus().performClick()
        repeat(4) { view.press(View.FOCUS_DOWN) }
        assertEquals("awake", view.findFocus()?.tag)
        view.findFocus().performClick()
        assertEquals(listOf("weapon 5", "awake true"), calls)
        view.render(state.copy(weapons = state.weapons!!.copy(awake = true)))
        layOut(view)
        assertEquals("awake", view.findFocus()?.tag)
        shoot(view, "11-weapons-awake")
        assertTrue(view.back())
        assertEquals(HomeSection.EDIT, view.open)
        assertTrue(view.back())
        assertEquals(HomeSection.SAVES, view.open)
        layOut(view)
        assertEquals("slot2", view.findFocus()?.tag)
    }

    @Test
    fun editPage() {
        val state = ready.copy(edit = EditState(2, SaveItems.MOST_GALD, SaveItems.MOST_GRADE, 9, 241, 157, 9, 100..250), weapons = WeaponState(2, List(9) { 154 }, List(9) { 0 }, false))
        val view = home(state)
        view.show(HomeSection.EDIT)
        layOut(view)
        assertEquals("weapons", view.findFocus()?.tag)
        shoot(view, "12-edit")
        val wanted = listOf("gear", "items", "gald", "grade", "affection", "cooking", "titles", "levels", "techs", "ex")
        for (tag in wanted) {
            if (tag == "cooking") {
                view.press(View.FOCUS_RIGHT)
                repeat(5) { view.press(View.FOCUS_UP) }
            } else {
                view.press(View.FOCUS_DOWN)
            }
            val row = view.findFocus()
            assertEquals(tag, row?.tag)
            assertTrue(row.height >= 60 && row.bottom <= (row.parent as View).height)
            row.performClick()
        }
        assertEquals(wanted, calls)
        view.show(HomeSection.WEAPONS)
        view.back()
        layOut(view)
        assertEquals(HomeSection.EDIT, view.open)
        assertEquals("weapons", view.findFocus()?.tag)
        view.render(state.copy(edit = null))
        layOut(view)
        shoot(view, "12-edit-damaged")
    }

    /** With real saves and what recomp/items.py made of them. */
    @Test
    fun itemsMatchThePcVersion() {
        val folder = File(System.getenv("WEAPON_CHECK") ?: return)
        fun hash(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val saves = mutableMapOf<String, ByteArray>()
        val lines = File(folder, "items-expected.txt").readLines()
        for (line in lines) {
            val parts = line.split("\t")
            val save = saves.getOrPut(parts[0]) { File(folder, parts[0]).readBytes() }
            val (a, b, c) = parts.subList(2, 5).map { it.toInt() }
            val made = when (parts[1]) {
                "wear" -> SaveItems.wear(save, a, GearSlot.entries[b], c)
                "equip" -> SaveWeapons.equip(save, a, c)
                "count" -> SaveItems.setCount(save, listOf(a), b)
                "gald" -> SaveItems.setGald(save, a)
                "grade" -> SaveItems.setGrade(save, a)
                "affection" -> SaveItems.setAffection(save, a, b)
                "cook" -> SaveItems.master(save, listOf(a))
                "title" -> SaveItems.setTitle(save, SaveItems.titles[a].first { it.number == b })
                "titles" -> SaveItems.unlockTitles(save)
                "ex" -> SaveItems.openEx(save, if (a < 9) listOf(a) else 0..8)
                "mystic" -> SaveItems.setMystic(save, SaveItems.mysticArtes[a], b == 1)
                "level" -> SaveItems.setLevel(save, if (a < 9) listOf(a) else 0..8, b)
                "tech" -> SaveItems.setTech(save, SaveItems.techs[a].first { it.place == b }, c == 1)
                "teach" -> SaveItems.teachAll(save, if (a < 9) listOf(a) else 0..8)
                else -> error(line)
            }
            assertEquals(line, parts[5], hash(made))
            if (parts[1] == "title") assertEquals(parts[6], SaveItems.titles[a].first { it.number == b }.let { "${it.name}: ${it.about}" })
            if (parts[1] == "tech") assertEquals(parts[6], SaveItems.techs[a].first { it.place == b }.let { "${it.arte} ${it.name} ${it.level}${it.kind}" })
            if (parts[1] == "wear") assertEquals(parts[6], SaveItems.name(c) + ": " + SaveItems.about(c))
        }
        println("items compared: ${lines.size}")
    }

    @Test
    fun savesTakeItems() {
        val before = weaponSave()
        val gel = SaveItems.setCount(before, listOf(1, 2), 99)
        assertEquals(20 to 20, SaveItems.count(gel, 1) to SaveItems.count(gel, 2))
        assertEquals(0, SaveItems.count(before, 1))
        assertEquals(SaveItems.MOST_GALD, SaveItems.gald(SaveItems.setGald(before, Int.MAX_VALUE)))
        assertEquals(24, SaveItems.mastered(SaveItems.master(before, listOf(4)), 4))
        for (one in SaveItems.mysticArtes) {
            val on = SaveItems.setMystic(before, one, true)
            assertEquals(listOf(one), SaveItems.mysticArtes.filter { SaveItems.mystic(on, it) })
            assertArrayEquals(before, SaveItems.setMystic(on, one, false))
        }
        val raised = SaveItems.setLevel(before, 0..8, 999)
        assertTrue((0..8).all { SaveItems.level(raised, it) == SaveItems.MOST_LEVEL })
        assertEquals(1, SaveItems.level(SaveItems.setLevel(raised, listOf(4), 0), 4))
        val demonFang = SaveItems.techs[0][0]
        assertTrue(SaveItems.knows(raised, demonFang))
        assertFalse(SaveItems.knows(SaveItems.setTech(raised, demonFang, false), demonFang))
        // Zelos (5) and Kratos (8) share techs, but not their buttons.
        val shared = SaveItems.techs[5].first { one -> SaveItems.techs[8].any { it.arte == one.arte } && one.level > 0 }
        val member = { who: Int -> 0x2240 + 0x2B8 + who * 280 }
        val buttons = SaveWeapons.change(before) {
            for (who in listOf(5, 8)) it.putShort(member(who) + 0xDA, shared.arte.toShort())
            // Lloyd has it from the one on his first shortcut and from the other on his second.
            it.putShort(member(0) + 0xE0, shared.arte.toShort()).putShort(member(0) + 0xE2, shared.arte.toShort())
            it.put(member(0) + 0xE4, 6).put(member(0) + 0xE5, 9)
        }
        val left = java.nio.ByteBuffer.wrap(SaveItems.setTech(buttons, shared, false))
        assertEquals(0, left.getShort(member(5) + 0xDA).toInt())
        assertEquals(shared.arte, left.getShort(member(8) + 0xDA).toInt())
        assertEquals(listOf(0, shared.arte, 0, 9), listOf(left.getShort(member(0) + 0xE0).toInt(), left.getShort(member(0) + 0xE2).toInt(),
            left.get(member(0) + 0xE4).toInt(), left.get(member(0) + 0xE5).toInt()))
        val skilled = SaveItems.openEx(before, listOf(3))
        assertEquals(listOf(3), (0..8).filter { SaveItems.exOpen(skilled, it) })
        assertTrue(runCatching { SaveItems.setAffection(before, 0, 5) }.isFailure)
        assertTrue(runCatching { SaveItems.wear(before, 0, GearSlot.ARMOR, 291) }.isFailure) // Colette's
        assertEquals("+10% attack", SaveItems.about(418))
        assertEquals("Mumbane", SaveItems.name(290))
        before[0x3000] = 7
        assertTrue(runCatching { SaveItems.setGald(before, 1) }.isFailure)
    }

    @Test
    fun savesMoveInAndOut() {
        val original = saveFile()
        val root = java.nio.file.Files.createTempDirectory("transfer").toFile()
        val card = File(root, "GC/USA/Card A") // not there yet on a new device
        val old = File(root, "GC/Backups")
        assertEquals(1, SaveTransfer.check(original).number)

        SaveTransfer.install(original, 1, card, old)
        assertTrue(File(card, "AF-GQSE-TOS_000.gci").readBytes().contentEquals(original))
        assertTrue(!old.exists())
        SaveTransfer.install(original, 4, card, old)
        assertEquals(listOf(1, 4), SaveReader.read(card).map { it.number })
        val moved = SaveTransfer.find(card, 4)!!
        assertEquals("AF-GQSE-TOS_003.gci", moved.name)
        // Only the slot in the header differs.
        assertEquals(listOf(14), original.indices.filter { original[it] != moved.readBytes()[it] })

        // Replacing keeps the old one, also under a name of its own.
        moved.renameTo(File(card, "my save.gci"))
        SaveTransfer.install(SaveItems.setGald(original, 77), 4, card, old)
        assertEquals(setOf("AF-GQSE-TOS_000.gci", "my save.gci"), card.list()!!.toSet())
        assertEquals(1, old.listFiles()!!.size)
        assertEquals(4, SaveBackup.list(old).single().save.number)

        for (bad in listOf(
            ByteArray(0), "hello".toByteArray(), original.copyOf(original.size - 1), original.copyOf(0x40),
            original.copyOf().also { it[3] = 'P'.code.toByte() }, "GCSAVE".toByteArray() + original,
            original.copyOf().also { it[0x3000] = (it[0x3000] + 1).toByte() } // looks right, but the game couldn't load it
        )) {
            assertTrue(runCatching { SaveTransfer.install(bad, 1, card, old) }.isFailure)
        }
        // The same for going back to a version that has been damaged since.
        val version = SaveBackup.list(old).single()
        version.file.writeBytes(version.file.readBytes().also { it[0x3000] = (it[0x3000] + 1).toByte() })
        val before = File(card, "my save.gci").readBytes()
        assertTrue(runCatching { version.restore(card) }.isFailure)
        assertTrue(File(card, "my save.gci").readBytes().contentEquals(before))
        assertTrue(File(card, "AF-GQSE-TOS_000.gci").readBytes().contentEquals(original))
        root.deleteRecursively()
    }

    /** Status bytes as the native side builds them, made from a save. */
    private fun statusOf(save: SaveSlot, fighters: List<Pair<Int, Int>> = emptyList()): ByteArray {
        val data = java.nio.ByteBuffer.allocate(274)
        listOf(0, 1000, 600, 500, 900, 300, 200, 100, 400).forEachIndexed { i, v -> data.putShort(256 + i * 2, v.toShort()) }
        data.put(0, 1).put(1, if (fighters.isEmpty()) 0 else 1)
        data.putInt(4, save.gald.toInt()).putShort(8, save.encounters.toShort()).putShort(10, save.maxCombo.toShort())
        val (hours, minutes) = save.playTime.split(":").map { it.toInt() }
        data.putInt(12, (hours * 60 + minutes) * 3600)
        save.party.forEachIndexed { place, who ->
            data.put(16 + place, who.id.toByte())
            val at = 24 + (who.id - 1) * 24
            who.name.forEachIndexed { i, c -> data.put(at + i, c.code.toByte()) }
            data.put(at + 12, who.level.toByte())
            listOf(who.hp, who.tp, who.maxHp, who.maxTp).forEachIndexed { i, v -> data.putShort(at + 14 + i * 2, v.toShort()) }
            data.putShort(at + 22, ((who.battleShare * save.encounters + 999) / 1000).toShort())
        }
        fighters.forEachIndexed { i, (hp, tp) -> data.putShort(240 + i * 4, hp.toShort()).putShort(242 + i * 4, tp.toShort()) }
        return data.array()
    }

    @Test
    @Suppress("DEPRECATION")
    fun lowerScreenOnlyWhereItBelongs() {
        assertTrue(LowerScreen.isBuiltIn("AYN Thor", null))
        assertTrue(LowerScreen.isBuiltIn("AYN Thor", 2))
        assertTrue(LowerScreen.isBuiltIn("Some other handheld", 1))
        assertTrue(!LowerScreen.isBuiltIn("Odin2 Portal", 2)) // a TV
        assertTrue(!LowerScreen.isBuiltIn("Odin2 Portal", null))

        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val lower = LowerScreen(activity) { it.displays }
        lower.start()
        assertTrue(!lower.available && !lower.enabled) // one screen: not even in the pause menu
        lower.stop()

        val id = ShadowDisplayManager.addDisplay("w413dp-h360dp", "Second")
        val manager = activity.getSystemService(android.hardware.display.DisplayManager::class.java)
        val model = android.os.Build.MODEL
        try {
            // A screen of unknown kind on another device: offered in the pause menu, but not taken.
            assertTrue(lower.available)
            println("TYPE " + runCatching { android.view.Display::class.java.getMethod("getType").invoke(manager.getDisplay(id)) })
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MODEL", "AYN Thor")
            assertTrue(lower.enabled)
            lower.enabled = false // the player's choice wins
            assertTrue(!LowerScreen(activity) { it.displays }.enabled)
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MODEL", model)
        }
    }

    @Test
    fun lowerScreen() {
        assertEquals(null, LiveStatus.parse(ByteArray(256)))
        val save = saves().first()
        val field = LiveStatus.parse(statusOf(save))!!
        assertEquals(save.party, field.party)
        assertEquals(save.playTime, field.playTime)
        assertEquals(save.gald, field.gald)
        // Numbers of a battle, in party order.
        val battle = LiveStatus.parse(statusOf(save, listOf(1200 to 140, 1100 to 130, 900 to 120, 1000 to 110)))!!
        assertTrue(battle.inBattle)
        assertEquals(listOf(1200, 1100, 900, 1000), battle.party.take(4).map { it.hp })
        assertEquals(save.party.drop(4), battle.party.drop(4))
        // Still loading.
        assertEquals(save.party, LiveStatus.parse(statusOf(save, List(4) { 0 to 0 }))!!.party)

        val seen = mutableListOf<String>()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        activity.actionBar?.hide()
        val view = LowerView(activity, object : LowerView.Actions {
            override fun setResolution(scale: Int) { seen += "res$scale" }
            override fun setShape(shape: Int) { seen += "shape$shape" }
            override fun setSmoothWorld(smooth: Boolean) { seen += "smooth$smooth" }
            override fun setShowSpeed(shown: Boolean) { seen += "speed$shown" }
            override fun setBonuses(bonuses: Int) { seen += "bonus$bonuses" }
            override fun setBlur(blur: Boolean) { seen += "blur$blur" }
            override fun setCheats(cheats: Int) { seen += "cheats$cheats" }
            override fun setFastForward(on: Boolean) { seen += "fast$on" }
        })
        activity.setContentView(view)
        fun shot(name: String) {
            repeat(2) {
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(1240, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
                )
                view.layout(0, 0, 1240, 1080)
                ShadowLooper.idleMainLooper()
            }
            val bitmap = Bitmap.createBitmap(1240, 1080, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val out = File(System.getProperty("java.io.tmpdir")!!, "symphonia-shots").apply { mkdirs() }
            File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        shot("12-lower-start")
        val settings = PauseState(resolution = 3, bonuses = 0x50)
        view.render(field, settings)
        shot("12-lower-party")
        view.render(battle, settings)
        shot("12-lower-battle")

        val enemies = List(4) { Enemy("Enemy ${it + 1}", 30 + it, 900 * it, 2700) }
        view.render(battle.copy(enemies = enemies), settings)
        shot("14-live-battle")
        view.render(battle.copy(enemies = enemies + enemies), settings)
        shot("14-live-battle-8")
        val world = field.copy(map = MapPosition(0, 30000, 24000, 45f, (1..61).toSet(), 0))
        view.render(world, settings)
        shot("14-live-map")
        val map = view.findViewWithTag<View>("map")
        view.render(world.copy(map = world.map!!.copy(world = 1, x = 39000)), settings)
        assertTrue(map === view.findViewWithTag<View>("map"))
        shot("14-live-map-other")
        map.performClick()
        assertEquals(null, view.findViewWithTag<View>("map"))
        view.findViewWithTag<View>("party").performClick()
        assertTrue(view.findViewWithTag<View>("map") != null)
        view.render(battle, settings)
        view.findViewWithTag<View>("tab-Settings").performClick()
        shot("12-lower-settings")
        for (tag in listOf("resolution", "shape", "smooth", "speed", "exp", "grade")) {
            view.findViewWithTag<View>(tag).performClick()
        }
        assertEquals(listOf("res4", "shape2", "smoothtrue", "speedtrue", "bonus64", "bonus${0x50 or Bonuses.GRADE}"), seen)
        seen.clear()
        view.findViewWithTag<View>("tab-Cheats").performClick()
        view.render(battle, settings.copy(cheats = Cheats.HP, fastForward = true))
        shot("12-lower-cheats")
        view.findViewWithTag<View>("hp").performClick()
        view.findViewWithTag<View>("enemies").performClick()
        view.findViewWithTag<View>("tab-Fast").performClick()
        assertEquals(listOf("cheats0", "cheats17", "fastfalse"), seen)
        view.findViewWithTag<View>("tab-Dark").performClick()
        assertEquals(null, view.findViewWithTag<View>("tab-Live"))
        view.render(field, settings)
        assertEquals(null, view.findViewWithTag<View>("tab-Live"))
        view.performClick()
        assertTrue(view.findViewWithTag<View>("tab-Live") != null)
    }

    @Test
    fun expSteps() {
        val names = generateSequence(Bonuses.GRADE) { Bonuses.nextExp(it) }.take(6)
        assertEquals(listOf("Normal", "2x", "5x", "10x", "Half", "Normal"), names.map(Bonuses::expName).toList())
        assertTrue(names.all { it and Bonuses.GRADE != 0 })
        assertEquals("Mixed", Bonuses.expName(0x60))
        assertEquals(0, Bonuses.nextExp(0x60))
    }

    @Test
    fun renderIcon() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(activity.getColor(R.color.symphonia_icon))
        activity.getDrawable(R.drawable.ic_wanted)!!.apply { setBounds(0, 0, 432, 432) }.draw(canvas)
        val out = File(System.getProperty("java.io.tmpdir")!!, "symphonia-shots").apply { mkdirs() }
        File(out, "icon.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun missingDiscLeadsToDiscs() {
        val view = home(HomeState(scanning = false))
        view.findFocus().performClick()
        assertEquals(HomeSection.DISCS, view.open)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun japaneseVoicesNeedTheDisc() {
        val view = home(ready)
        view.show(HomeSection.DISCS)
        layOut(view)
        fun press() = view.findViewWithTag<View>("voices").performClick()
        shoot(view, "5-discs-voices-missing")
        press()
        assertTrue(calls.isEmpty())
        val found = ready.copy(japaneseDiscs = mapOf(1 to "/sdcard/Symphonia/Tales of Symphonia (Japan) (Disc 1).ciso"))
        view.render(found)
        layOut(view)
        press()
        view.render(found.copy(japaneseVoices = 1))
        layOut(view)
        press()
        view.render(found.copy(japaneseVoices = 2))
        layOut(view)
        shoot(view, "5-discs-voices-on")
        press()
        view.render(found.copy(japaneseVoices = 3))
        layOut(view)
        shoot(view, "5-discs-voices-story")
        press()
        // Without the disc, it can still be turned off.
        view.render(ready.copy(japaneseVoices = 2))
        layOut(view)
        press()
        assertEquals(listOf("voices 1", "voices 2", "voices 3", "voices 0", "voices 0"), calls)
    }

    @Test
    fun extraScenesNeedTheFile() {
        val view = home(ready)
        view.show(HomeSection.DISCS)
        layOut(view)
        view.findViewWithTag<View>("extras").performClick()
        assertEquals(HomeSection.EXTRAS, view.open)
        layOut(view)
        shoot(view, "5-extras-missing")
        fun press(tag: String) = view.findViewWithTag<View>(tag).performClick()
        press("on")
        press("outfits")
        view.render(ready.copy(extrasReady = true))
        layOut(view)
        press("on")
        press("outfits")
        view.render(ready.copy(extrasReady = true, extrasComplete = true, extrasOn = true, outfits = listOf(1, 2, 0, 0, 0, 3, 0, 0, 0)))
        layOut(view)
        shoot(view, "5-extras-on")
        press("on")
        press("file")
        // Without the file, it can still be turned off.
        view.render(ready.copy(extrasOn = true))
        layOut(view)
        press("on")
        assertEquals(listOf("extras file, on", "extras file", "extras true", "outfits", "extras false", "extras file", "extras false"), calls)
        view.back()
        assertEquals(HomeSection.DISCS, view.open)
    }

    @Test
    fun outfitsFitIntoOneNumber() {
        val normal = List(9) { 0 }
        assertEquals(normal, Outfits.unpack(0))
        // Raine can't get hers from a scene.
        assertEquals(listOf(0, 1, 2), Outfits.choices(3))
        assertEquals(listOf(0, 1, 3, 2), Outfits.choices(-1))
        assertEquals(listOf(3, 3, 3, 0, 3, 3, 3, 3, 3), Outfits.wear(normal, -1, 3))
        val some = Outfits.wear(Outfits.wear(normal, 0, 1), 8, 2)
        assertEquals(1 or (2 shl 16), Outfits.pack(some))
        assertEquals(some, Outfits.unpack(Outfits.pack(some)))
        assertEquals(87381, Outfits.pack(List(9) { 1 }))
    }

    @Test
    fun laterTechsAreMarked() {
        val later = SaveItems.techs.flatten().filter { it.kind == "+" }
        assertEquals(listOf("Inspect Eye", "Judgment"), later.map { it.name })
        assertEquals(listOf(29, 28), later.map { it.place })
        val steam = SaveItems.techs.flatten().filter { it.kind == "P" }
        assertEquals(listOf(30, 196, 198), steam.map { it.arte })
        assertEquals(listOf(23, 20, 22), steam.map { it.place })
    }

    @Test
    fun extraScenesFileIsChecked() {
        val folder = java.nio.file.Files.createTempDirectory("extras").toFile()
        val target = java.io.File(folder, ExtraStories.NAME)
        val body = ByteArray(5000) { it.toByte() }
        val data = java.nio.ByteBuffer.allocate(2048 + body.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("CWEXTRA1".toByteArray()).putInt(1).put("map/hra_t02.bin".toByteArray())
        data.putInt(44, 1111170).putInt(48, 2048).putInt(52, body.size)
            .putInt(56, java.util.zip.CRC32().apply { update(body) }.value.toInt())
        data.position(2048)
        data.put(body)
        val good = data.array()
        fun problem(bytes: ByteArray) = runCatching { ExtraStories.install(bytes.inputStream(), folder) }.exceptionOrNull()?.message
        assertTrue(problem("GQSEAF and more".toByteArray())!!.startsWith("This isn't the file"))
        assertTrue(problem(ByteArray(0))!!.startsWith("This isn't the file"))
        assertTrue(problem(good.copyOf(6000))!!.startsWith("This file is incomplete"))
        assertTrue(problem(good.copyOf().also { it[4000]++ })!!.startsWith("This file is incomplete"))
        assertTrue(problem(good.copyOf().also { it[11] = -1 })!!.startsWith("This file is incomplete"))
        assertFalse(target.exists())
        assertFalse(ExtraStories.isComplete(folder))
        assertEquals(null, problem(good))
        assertFalse(ExtraStories.isComplete(folder))
        val complete = good.copyOf().also { ByteArray(32) { i -> if (i < 5) "artes"[i].code.toByte() else 0 }.copyInto(it, 12) }
        assertEquals(null, problem(complete))
        assertTrue(ExtraStories.isComplete(folder))
        assertEquals(null, problem(good))
        assertTrue(target.readBytes().contentEquals(good))
        // A bad one doesn't replace it, and nothing is left over.
        problem(good.copyOf(6000))
        assertTrue(target.readBytes().contentEquals(good))
        assertEquals(1, folder.list()!!.size)
        folder.deleteRecursively()
    }

    @Test
    fun playStartsWithDisc() {
        home(ready).findFocus().performClick()
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun setupLeadsFromDiscsToPlay() {
        val empty = HomeState(scanning = false, needsBuild = true)
        val view = home(empty)
        view.findFocus().performClick()
        layOut(view)
        assertEquals(HomeSection.PLAY, view.open)
        fun step(name: String, state: HomeState, focus: String) {
            view.render(state)
            layOut(view)
            assertEquals(name, focus, view.findFocus()?.tag)
            shoot(view, "15-setup-$name")
        }
        step("start", empty.copy(gamepad = "Test"), "folder")
        view.findFocus().performClick()
        val found = ready.copy(needsBuild = true)
        step("building", found.copy(build = BuildProgress(true, "Compiling the game's code", 0.42f, 9)), "stop")
        view.findFocus().performClick()
        step("problem", found.copy(build = BuildProgress(problem = "This isn't an unchanged USA disc 1.")), "build")
        view.findFocus().performClick()
        step("finished", ready, "start")
        view.findFocus().performClick()
        assertEquals(listOf("folder", "stop", "build", "play"), calls)
    }

    /** With pictures from a build on this PC (see GameCodeTest), as the launcher looks after its setup. */
    @Test
    fun artFromTheDisc() {
        val made = File(System.getProperty("recomp.work").orEmpty(), "compare").listFiles { f -> f.extension == "png" }.orEmpty()
        org.junit.Assume.assumeTrue(made.isNotEmpty())
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = org.dolphinemu.dolphinemu.recomp.DeviceBuild.get(app).finished
        try {
            made.forEach { it.copyTo(File(folder, it.name), true) }
            val plain = GenericArt.cursor()
            GameArt.reload()
            assertFalse("the disc's cursor is used", GameArt.get(app).cursor.sameAs(plain))
            for (section in listOf(null, HomeSection.SAVES, HomeSection.CONTROLS, HomeSection.ADVANCED)) {
                val view = home(ready.copy(discArt = true))
                view.show(section)
                layOut(view)
                shoot(view, "16-disc-${section?.name?.lowercase() ?: "home"}")
            }
            val view = home(ready.copy(discArt = true))
            view.show(HomeSection.ADVANCED)
            layOut(view)
            view.findViewWithTag<View>("art").performClick()
            assertEquals(listOf("art false"), calls)
        } finally {
            folder.deleteRecursively()
            GameArt.reload()
        }
    }

    @Test
    fun choosingKeepsFocusInPlace() {
        val view = home(ready)
        view.show(HomeSection.RESOLUTION)
        layOut(view)
        view.findViewWithTag<View>("res3").requestFocus()
        view.findFocus().performClick()
        assertEquals(listOf("res3"), calls)
        view.render(ready.copy(resolution = 3))
        layOut(view)
        assertEquals("res3", view.findFocus()?.tag)
    }

    @Test
    fun gamepadMovesAndBackReturns() {
        val view = home(ready)
        assertEquals("PLAY", view.findFocus()?.tag)
        view.press(View.FOCUS_RIGHT)
        assertEquals("SAVES", view.findFocus()?.tag)
        view.press(View.FOCUS_DOWN)
        assertEquals("CONTROLS", view.findFocus()?.tag)
        view.press(View.FOCUS_LEFT)
        assertEquals("RESOLUTION", view.findFocus()?.tag)
        view.findFocus().performClick()
        layOut(view)
        assertEquals("res1", view.findFocus()?.tag)
        view.press(View.FOCUS_DOWN)
        assertEquals("res2", view.findFocus()?.tag)
        assertTrue(view.back())
        layOut(view)
        assertEquals("RESOLUTION", view.findFocus()?.tag)
        assertEquals(false, view.back())
    }

    @Test
    fun savesAreRead() {
        val save = saves().first()
        assertEquals(1, save.number)
        assertEquals("10:20", save.playTime)
        assertEquals(123456L, save.gald)
        assertEquals(listOf(1, 4, 3, 5, 6, 2, 7, 8), save.party.map { it.id })
        assertEquals("Lloyd", save.party[0].name)
        assertEquals(1000, save.party[0].battleShare)
    }

    @Test
    fun expressionsReadNaturally() {
        assertEquals("L2", MappingText.describe("`Axis 17+`|`Axis 23+`|`Button L2`"))
        assertEquals("R1", MappingText.describe("`Android/0/Odin:Button R1`"))
        assertEquals("Not set", MappingText.describe(""))
        assertEquals("Disc (1).iso", HomeView.fileName("content://x/tree/primary%3AS/document/primary%3AS%2FDisc%20(1).iso"))
    }

    @Test
    fun texturePage() {
        val states = mapOf(
            "none" to TextureState(), "looking" to TextureState(looking = true),
            "chosen" to TextureState("GQS", 12345, on = true),
            "gone" to TextureState("", 12345, on = true, gone = true),
            "percent" to TextureState("100% HD", 12345, on = true),
            "long" to TextureState("Tales-of-Symphonia-GQS_v0.96 with 4K backgrounds", 123456, on = true)
        )
        for ((name, textures) in states) {
            val view = home(ready.copy(textures = textures, resolution = 6))
            view.show(HomeSection.RESOLUTION)
            layOut(view)
            if (name == "chosen") shoot(view, "17-resolution")
            view.findViewWithTag<View>("textures").performClick()
            assertEquals(HomeSection.TEXTURES, view.open)
            layOut(view)
            shoot(view, "17-textures-$name")
            calls.clear()
            for (row in listOf("pack", "on", "find")) view.findViewWithTag<View>(row).performClick()
            val expected = when (name) {
                "none" -> listOf("pack", "pack", "find")
                "looking" -> listOf("pack", "find")
                else -> listOf("pack", "textures false", "find")
            }
            assertEquals(name, expected, calls.toList())
            assertTrue(view.back())
            assertEquals(HomeSection.RESOLUTION, view.open)
        }
    }

    @Test
    fun texturePacksAreRecognised() {
        val known = setOf("0240aa245d92b6d7")
        fun problem(vararg files: String) =
            runCatching { TexturePack.inspect(arrayOf(*files), known) }.exceptionOrNull()?.message ?: ""
        val root = "content://com.android.externalstorage.documents/tree/primary%3AGQS"
        assertEquals(
            TexturePack.Found(3, true),
            TexturePack.inspect(
                arrayOf(
                    "$root/a/tex1_64x64_0240AA245D92B6D7_14.dds", "$root/tex1_64x64_m_1111111111111111_2222222222222222_9.png",
                    "$root/tex1_8x8_\$_1111111111111111_9.png", "$root/preview.png"
                ), known
            )
        )
        assertFalse(TexturePack.inspect(arrayOf("$root/tex1_64x64_1111111111111111_14.dds"), known).fits)
        assertTrue(problem("$root/GQS_v0.96.7z").startsWith("Unpack"))
        assertTrue(problem("$root/GQSEAF_12345678_14.png").contains("old format"))
        assertTrue(problem("$root/holiday.png").startsWith("There are no textures"))
        assertTrue(problem().startsWith("There are no textures"))
    }

    /** Needs a real pack: its folder of letters is named in the environment. */
    @Test
    fun packFont() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val made = File(app.filesDir, "hdfont.png")
        val pack = System.getenv("HD_FONT")?.let { File(it).walk().filter { file -> file.isFile } }?.map { it.path.replace('\\', '/') }?.toList()?.toTypedArray()
        try {
            if (pack != null) {
                HdFont.make(app, pack) { File(it).readBytes() }
                assertTrue(made.exists())
                val pictures = app.assets.open("hdart.txt").bufferedReader().readLines().map { it.substringBefore(' ') }
                assertEquals(emptyList<String>(), pictures.filter { HdFont.picture(app, "$it.png") == null })
                GameArt.reload()
                lowerScreen()
                for (section in listOf(null, HomeSection.SAVES, HomeSection.CONTROLS, HomeSection.TEXTURES)) {
                    val view = home(ready.copy(textures = TextureState("GQS", 7030, on = true)))
                    view.show(section)
                    layOut(view)
                    shoot(view, "18-font-${section?.name?.lowercase() ?: "home"}")
                }
            }
            // A pack without letters, or with broken files, gives the usual font back.
            HdFont.make(app, arrayOf("a/tex1_24x24_02c0c2f208d90cf3_68a5e3ec0de32714_8.dds", "a/other.png")) { ByteArray(200) }
            assertFalse(made.exists())
            assertEquals(null, HdFont.picture(app, "face_1.png"))
        } finally {
            made.delete()
            GameArt.reload()
        }
    }
}
