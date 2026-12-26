// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.app.Application
import android.content.DialogInterface
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.MutableLiveData
import androidx.test.platform.app.InstrumentationRegistry
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import org.dolphinemu.dolphinemu.utils.DirectoryInitialization
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowInputDevice
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Goes through the lists that change a save, in the real activity. Everything native does nothing here. */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi-notouch-dpad",
    shadows = [HomeActivityTest.NoMapping::class, HomeActivityTest.NoConfig::class, HomeActivityTest.Pad::class],
    instrumentedPackages = [
        "org.dolphinemu.dolphinemu.NativeLibrary", "org.dolphinemu.dolphinemu.features", "org.dolphinemu.dolphinemu.model"
    ]
)
class HomeActivityTest {
    @Implements(HomeActivity::class, isInAndroidSdk = false)
    class NoMapping : ShadowActivity() {
        @Implementation
        protected fun readMapping(): Map<PadControl, String> = emptyMap()
    }

    @Implements(NativeConfig::class, isInAndroidSdk = false)
    class NoConfig {
        companion object {
            @Implementation
            @JvmStatic
            fun isSettingSaveable(file: String, section: String, key: String): Boolean = true

            @Implementation
            @JvmStatic
            fun getString(layer: Int, file: String, section: String, key: String, defaultValue: String): String = defaultValue
        }
    }

    @Implements(className = "org.dolphinemu.dolphinemu.ui.home.Symbols\$Companion", isInAndroidSdk = false)
    class Pad {
        @Implementation
        protected fun gamepad(): InputDevice? = if (connected) ShadowInputDevice.makeInputDeviceNamed("Pad") else null

        companion object {
            var connected = false
        }
    }

    private val user = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "user")
    private val file = File(user, "GC/USA/Card A/AF-GQSE-TOS_000.gci")
    private val backups get() = File(user, "GC/Backups").listFiles().orEmpty()
    private lateinit var controller: ActivityController<HomeActivity>
    private lateinit var before: ByteArray

    @Before
    fun prepare() {
        Pad.connected = false
        user.deleteRecursively()
        before = HomeScreenTest().weaponSave()
        file.parentFile!!.mkdirs()
        file.writeBytes(before)
        fun set(name: String, value: Any) = DirectoryInitialization::class.java.getDeclaredField(name).run {
            isAccessible = true
            if (name == "directoryState") {
                @Suppress("UNCHECKED_CAST")
                (get(DirectoryInitialization) as MutableLiveData<Any>).value = value
            } else {
                set(DirectoryInitialization, value)
            }
        }
        set("userPath", user.path)
        set("areDirectoriesAvailable", true)
        set("directoryState", DirectoryInitialization.DirectoryInitializationState.DOLPHIN_DIRECTORIES_INITIALIZED)
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup().visible()
        idle()
    }

    /** Files are read and written on other threads. */
    private fun idle() = repeat(12) {
        ShadowLooper.idleMainLooper()
        Thread.sleep(10)
    }

    private val dialog get() = (ShadowDialog.getLatestDialog() as? AlertDialog)?.takeIf { it.isShowing }
    private val lines get() = dialog!!.listView.adapter.let { list -> List(list.count) { list.getItem(it).toString() } }

    private fun pick(start: String) {
        val at = lines.indexOfFirst { it.startsWith(start) }
        assertTrue("$start in $lines", at >= 0)
        dialog!!.listView.run { performItemClick(getChildAt(0), at, at.toLong()) }
        idle()
    }

    private fun press(which: Int) {
        dialog!!.getButton(which).performClick()
        idle()
    }

    /** What a gamepad's B button does. */
    private fun back() {
        val shown = dialog!!
        shown.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        shown.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        idle()
    }

    private fun tagged(tag: String): View {
        fun find(view: View): View? = if (view.tag == tag) view else (view as? ViewGroup)?.let { group ->
            (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) }
        }
        return checkNotNull(find(controller.get().window.decorView)) { "nothing tagged $tag" }
    }

    private fun open(tag: String) {
        tagged(tag).performClick()
        idle()
    }

    private fun type(text: String) {
        fun find(view: View): EditText? = view as? EditText ?: (view as? ViewGroup)?.let { group ->
            (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) }
        }
        find(dialog!!.window!!.decorView)!!.setText(text)
        press(DialogInterface.BUTTON_POSITIVE)
    }

    private fun edit() {
        controller.get().openSlot(1)
        idle()
        assertEquals(listOf("Edit", "Export as a .gci file", "Import a .gci file here"), lines)
        pick("Edit")
        assertNull(dialog)
        tagged("gear")
    }

    @Test
    fun gear() {
        edit()
        open("gear")
        assertEquals(9, lines.size)
        pick("Lloyd")
        assertEquals(GearSlot.entries.map { "${it.title}: Nothing" }, lines)
        val slot = GearSlot.entries[0]
        val choice = SaveItems.choices(0, slot)[1]
        pick(slot.title)
        assertEquals("Nothing", lines[0])
        pick(choice.name)
        // Back in Lloyd's list, with the new armor.
        assertEquals("${slot.title}: ${choice.name}", lines[0])
        assertArrayEquals(SaveItems.wear(before, 0, slot, choice.item), file.readBytes())
        assertEquals(1, backups.size)
        assertArrayEquals(before, backups[0].readBytes())
        // The same again changes nothing.
        pick(slot.title)
        pick(choice.name)
        assertEquals(1, backups.size)
        // B goes back one list at a time.
        pick(slot.title)
        back()
        assertEquals(GearSlot.entries.size, lines.size)
        back()
        assertEquals(9, lines.size)
        assertTrue(lines[0], choice.name in lines[0])
        back()
        assertNull(dialog)
        tagged("gear")
    }

    @Test
    fun items() {
        edit()
        open("items")
        val (kind, things) = SaveItems.bag.entries.first()
        pick(kind)
        val most = SaveItems.limit(before)
        val thing = things.last()
        pick(thing.name)
        pick("10")
        assertEquals("${thing.name}: 10", lines.last())
        assertEquals(10, SaveItems.count(file.readBytes(), thing.item))
        pick(thing.name)
        pick("Type a number")
        type("7")
        assertEquals("${thing.name}: 7", lines.last())
        pick(thing.name)
        pick("Type a number")
        press(DialogInterface.BUTTON_NEGATIVE)
        assertEquals("${thing.name}: 7", lines.last())
        pick("All of these")
        assertTrue(lines.drop(1).all { it.endsWith(": $most") })
        assertArrayEquals(SaveItems.setCount(before, things.map { it.item }, most), file.readBytes())
        press(DialogInterface.BUTTON_NEGATIVE)
        assertTrue(lines[0], lines[0].endsWith("${things.size} of ${things.size} kinds"))
        assertEquals(1, backups.size)
    }

    @Test
    fun numbers() {
        edit()
        open("gald")
        pick("Type a number")
        type("99999999")
        assertEquals(SaveItems.MOST_GALD, SaveItems.gald(file.readBytes()))
        open("gald")
        pick("Type a number")
        type("")
        assertEquals(SaveItems.MOST_GALD, SaveItems.gald(file.readBytes()))
        open("grade")
        pick("2,500")
        assertEquals(250_000, SaveItems.grade(file.readBytes()))
        open("affection")
        pick("Genis")
        pick("1,500")
        assertEquals("Genis: 1,500", lines[1])
        press(DialogInterface.BUTTON_NEGATIVE)
        open("cooking")
        pick("Everyone")
        assertTrue(lines.drop(1).all { it.endsWith("${SaveItems.RECIPES} of ${SaveItems.RECIPES}") })
        back()
        val wanted = SaveItems.master(
            SaveItems.setAffection(SaveItems.setGrade(SaveItems.setGald(before, SaveItems.MOST_GALD), 250_000), 2, 1500), 0..8
        )
        assertArrayEquals(wanted, file.readBytes())
        assertEquals(1, backups.size)
    }

    @Test
    fun titles() {
        edit()
        open("titles")
        assertEquals(10, lines.size)
        pick("Colette")
        val maid = SaveItems.titles[1].first { it.name == "Maid" }
        pick("Maid")
        assertArrayEquals(SaveItems.setTitle(before, maid), file.readBytes())
        assertTrue(lines[2].startsWith("Colette: Maid, has "))
        pick("Unlock all")
        assertArrayEquals(SaveItems.unlockTitles(SaveItems.setTitle(before, maid)), file.readBytes())
        assertEquals("Colette: Maid, has 21 of 21", lines[2])
        pick("Colette")
        back()
        assertEquals(10, lines.size)
        back()
        assertNull(dialog)
        tagged("titles")
    }

    @Test
    fun levels() {
        edit()
        open("levels")
        assertEquals(10, lines.size)
        pick("Genis")
        pick("50")
        assertEquals("Genis: 50", lines[3])
        assertArrayEquals(SaveItems.setLevel(before, listOf(2), 50), file.readBytes())
        pick("Everyone")
        pick("Type a number")
        type("999")
        assertTrue(lines.drop(1).all { it.endsWith(": 250") })
        assertArrayEquals(SaveItems.setLevel(SaveItems.setLevel(before, listOf(2), 50), 0..8, 250), file.readBytes())
        pick("Everyone")
        pick("Type a number")
        type("0")
        assertTrue(lines.drop(1).all { it.endsWith(": 1") })
        back()
        assertNull(dialog)
        tagged("levels")
    }

    @Test
    fun techs() {
        edit()
        open("techs")
        assertEquals(11, lines.size)
        pick("Sheena")
        assertEquals(SaveItems.techs[4].size + 1, lines.size)
        val summon = SaveItems.techs[4].first { it.name == "Summon: Birth" }
        pick(summon.name)
        assertEquals("Summon: Birth: learned (story)", lines.first { it.startsWith(summon.name) })
        assertArrayEquals(SaveItems.setTech(before, summon, true), file.readBytes())
        pick(summon.name)
        assertArrayEquals(before, file.readBytes())
        pick("Learn all")
        assertArrayEquals(SaveItems.teachAll(before, listOf(4)), file.readBytes())
        back()
        pick("Everyone")
        assertArrayEquals(SaveItems.teachAll(before, 0..8), file.readBytes())
        back()
        assertNull(dialog)
        tagged("techs")
    }

    @Test
    fun mystic() {
        edit()
        open("techs")
        pick("Mystic")
        assertEquals(SaveItems.mysticArtes.size, lines.size)
        pick("Genis")
        assertEquals("Genis: Indignation Judgment, on", lines[2])
        val genis = SaveItems.mysticArtes[2]
        assertArrayEquals(SaveItems.setMystic(before, genis, true), file.readBytes())
        pick("Genis")
        assertEquals("Genis: Indignation Judgment, off", lines[2])
        assertArrayEquals(before, file.readBytes())
        back()
        assertEquals("Mystic artes: 0 of 4 on", lines.last())
        back()
        assertNull(dialog)
        tagged("techs")
    }

    @Test
    fun exSkills() {
        edit()
        open("ex")
        assertEquals(11, lines.size)
        pick("Genis")
        assertEquals("Genis: all skills", lines[3])
        assertArrayEquals(SaveItems.openEx(before, listOf(2)), file.readBytes())
        pick("Unlock all")
        assertTrue(lines.subList(1, 10).all { it.endsWith(": all skills") })
        pick("Fill the bag")
        assertEquals("Fill the bag with EX Gems: has 100", lines[10])
        assertArrayEquals(SaveItems.setCount(SaveItems.openEx(before, 0..8), SaveItems.exGems, 20), file.readBytes())
        back()
        assertNull(dialog)
        tagged("ex")
    }

    @Test
    fun weapons() {
        edit()
        open("weapons")
        open("who0")
        val blade = SaveWeapons.choices(0).first { it.name == "Material Blade" }
        pick(blade.name)
        assertNull(dialog)
        open("who0")
        press(DialogInterface.BUTTON_NEUTRAL)
        pick("Type a number")
        type("1234")
        open("awake")
        assertArrayEquals(
            SaveWeapons.setAwake(SaveWeapons.setPower(SaveWeapons.equip(before, 0, blade.item), 0, 1234), true), file.readBytes()
        )
        assertEquals(1, backups.size)
    }

    /** Presses a button of the gamepad while a dialog is open. */
    private fun button(key: Int) {
        dialog!!.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        dialog?.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        idle()
    }

    @Test
    fun bottomButton() {
        val home = controller.get()
        fun byLetter() = Symbols.byLetter(home, 0, 0)
        // Nothing to ask without a gamepad.
        home.setSymbols(Symbols.PLAYSTATION)
        idle()
        assertNull(dialog)
        home.setSymbols(Symbols.AUTO)
        Pad.connected = true
        home.setSymbols(Symbols.PLAYSTATION)
        idle()
        assertTrue(dialog != null)
        // Not the lowest one, so it asks again.
        button(KeyEvent.KEYCODE_BUTTON_X)
        assertTrue(dialog != null)
        button(KeyEvent.KEYCODE_BUTTON_B)
        assertNull(dialog)
        assertTrue(byLetter())
        // Only going through Auto asks again.
        home.setSymbols(Symbols.XBOX)
        home.screenChanged(HomeSection.CONTROLS)
        idle()
        assertNull(dialog)
        home.setSymbols(Symbols.AUTO)
        home.setSymbols(Symbols.PLAYSTATION)
        idle()
        button(KeyEvent.KEYCODE_BUTTON_A)
        assertNull(dialog)
        assertTrue(!byLetter())
        // Skipping keeps the answer.
        home.setSymbols(Symbols.AUTO)
        home.setSymbols(Symbols.PLAYSTATION)
        idle()
        back()
        assertNull(dialog)
        assertTrue(!byLetter() && Symbols.knowsLowest(home, 0, 0))
    }

    /** Android may throw the screen away, for example while the file picker is open. */
    @Test
    fun comesBack() {
        edit()
        open("gald")
        pick("1,000")
        controller.recreate()
        idle()
        open("gald")
        assertTrue(lines.toString(), dialog!!.listView.isItemChecked(1))
        back()
        file.delete()
        open("items")
        back()
        open("gald")
        pick("0")
        // Nothing is written when the save is gone, and the page says so.
        assertTrue(!file.exists())
        assertNull(dialog)
    }
}
