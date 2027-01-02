// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.activities.EmulationActivity
import org.dolphinemu.dolphinemu.features.input.model.MappingCommon
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.EmulatedController
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import org.dolphinemu.dolphinemu.features.settings.model.StringSetting
import org.dolphinemu.dolphinemu.features.settings.ui.MenuTag
import org.dolphinemu.dolphinemu.features.settings.ui.SettingsActivity
import org.dolphinemu.dolphinemu.model.GameFile
import org.dolphinemu.dolphinemu.recomp.DeviceBuild
import org.dolphinemu.dolphinemu.services.GameFileCacheManager
import org.dolphinemu.dolphinemu.ui.main.MainPresenter
import org.dolphinemu.dolphinemu.ui.main.MainView
import org.dolphinemu.dolphinemu.utils.AfterDirectoryInitializationRunner
import org.dolphinemu.dolphinemu.utils.ContentHandler
import org.dolphinemu.dolphinemu.utils.DirectoryInitialization
import org.dolphinemu.dolphinemu.utils.PermissionsHandler
import java.io.File

/** The app's first screen. Dolphin's own settings are in the pause menu. */
class HomeActivity : AppCompatActivity(), MainView, HomeView.Actions {
    private val presenter = MainPresenter(this, this)
    private lateinit var home: HomeView
    private var saves = emptyList<SaveSlot>()
    private var weapons: WeaponState? = null
    private var edited: ByteArray? = null // the save that is open for changes
    private val changing = Mutex() // one change to a save at a time
    private var keptOld = false // whether the open slot was already backed up before a change
    private val places = mutableMapOf<String, Int>() // the last choice in each list of the open slot, by title
    private var backups = emptyList<SaveBackup>()
    private val cardFolder get() = File(DirectoryInitialization.getUserDirectory(), "GC/USA/Card A")
    private val backupFolder get() = File(DirectoryInitialization.getUserDirectory(), "GC/Backups")
    private var capture: ButtonCapture? = null

    /** The slot that the open file picker is for. */
    private var pickedSlot = 0
    private val exportFile = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) whenReady { exportSave(pickedSlot, uri) } }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) whenReady { readImport(pickedSlot, uri) }
    }

    private var textures = TextureState()
    private val pickPack = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) whenReady { readPack(uri) }
    }

    private var turnExtrasOn = false
    private val pickExtras = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) whenReady { readExtras(uri) }
    }

    /** Opened from the pause menu to show one screen, so going back returns to the game. */
    private val singleScreen: HomeSection? by lazy {
        intent.getStringExtra(EXTRA_SCREEN)?.let { name -> HomeSection.entries.firstOrNull { it.name == name } }
    }
    private val leaveScreen = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            home.back()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { !DirectoryInitialization.areDolphinDirectoriesReady() }
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, leaveScreen)

        home = HomeView(this, this)
        setContentView(home)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        pickedSlot = savedInstanceState?.getInt(KEY_SLOT) ?: 0
        val section = singleScreen ?: savedInstanceState?.getString(KEY_SECTION)?.let(HomeSection::valueOf)
        if (section != null) home.show(section)

        presenter.onCreate()
        if (code.needed && savedInstanceState == null && singleScreen == null) home.show(HomeSection.PLAY)
        whenReady(::start)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var building = false
                code.progress.collect {
                    refresh()
                    // The game's art has just been made, so draw everything again with it.
                    if (building && !it.running && !code.needed) redraw()
                    building = it.running
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SECTION, home.open?.name)
        outState.putInt(KEY_SLOT, pickedSlot)
    }

    override fun onResume() {
        super.onResume()
        if (DirectoryInitialization.shouldStart(this)) DirectoryInitialization.start(this)
        presenter.onResume()
        whenReady {
            loadSaves()
            loadPack()
            refresh()
        }
    }

    override fun onPause() {
        capture?.cancel()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PermissionsHandler.REQUEST_CODE_WRITE_PERMISSION) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_DENIED) {
                PermissionsHandler.setWritePermissionDenied()
            }
            DirectoryInitialization.start(this)
        }
    }

    private fun whenReady(action: () -> Unit) =
        AfterDirectoryInitializationRunner().runWithLifecycle(this) { action() }

    private fun start() {
        // On a handheld with built-in controls, don't cover the game with touch buttons.
        val preferences = PreferenceManager.getDefaultSharedPreferences(this)
        if (!preferences.getBoolean(KEY_SET_UP, false)) {
            if (Symbols.gamepad() != null) {
                BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.setBoolean(NativeConfig.LAYER_BASE, false)
                NativeConfig.save(NativeConfig.LAYER_BASE)
            }
            preferences.edit().putBoolean(KEY_SET_UP, true).apply()
        }
        GameFileCacheManager.startLoad()
        refresh()
    }

    private fun loadSaves() {
        val card = cardFolder
        val old = backupFolder
        lifecycleScope.launch {
            saves = withContext(Dispatchers.IO) { SaveReader.read(card) }
            readEdited(card, pickedSlot)
            backups = withContext(Dispatchers.IO) { SaveBackup.list(old) }
            refresh()
        }
    }

    private suspend fun readEdited(card: File, slot: Int) {
        val save = withContext(Dispatchers.IO) { runCatching { SaveTransfer.find(card, slot)?.readBytes() }.getOrNull() }
        edited = save?.takeIf(SaveWeapons::usable)
        weapons = edited?.let { SaveWeapons.read(it, slot) }
    }

    private val code by lazy { DeviceBuild.get(this) }

    private fun refresh() {
        if (!DirectoryInitialization.areDolphinDirectoriesReady()) return
        val build = code.progress.value
        // Choosing the discs is enough: building starts by itself.
        if (code.needed && !build.running && build.problem == null && !code.stopped && home.open == HomeSection.PLAY) startBuild()
        home.keepScreenOn = code.progress.value.running
        home.render(
            HomeState(
                scanning = GameFileCacheManager.isLoadingOrRescanning(),
                disc1 = findDisc(0)?.getPath(),
                disc2 = findDisc(1)?.getPath(),
                otherRegionFound = games().any { it.getGameId().startsWith("GQS") && it.getGameId() != GAME_ID },
                japaneseDiscs = findJapanese(),
                japaneseVoices = when {
                    !BooleanSetting.SYMPHONIA_JAPANESE_SKITS.boolean -> 0
                    !BooleanSetting.SYMPHONIA_JAPANESE_BATTLES.boolean -> 1
                    !BooleanSetting.SYMPHONIA_JAPANESE_SCENES.boolean -> 2
                    else -> 3
                },
                extrasReady = File(DirectoryInitialization.getUserDirectory(), ExtraStories.NAME).exists(),
                extrasOn = BooleanSetting.SYMPHONIA_EXTRA_STORIES.boolean,
                outfits = Outfits.read(),
                extrasComplete = hasAllExtras(),
                saves = saves,
                edit = edited?.let { save ->
                    val cooks = SaveWeapons.people.indices.count { SaveItems.mastered(save, it) == SaveItems.RECIPES }
                    val techs = SaveItems.techs.flatten().count { SaveItems.knows(save, it) }
                    val levels = SaveWeapons.people.indices.map { SaveItems.level(save, it) }
                    val titles = SaveItems.titles.flatten().count { SaveItems.owns(save, it) }
                    EditState(pickedSlot, SaveItems.gald(save), SaveItems.grade(save), cooks, techs, titles,
                        SaveWeapons.people.indices.count { SaveItems.exOpen(save, it) }, levels.min()..levels.max())
                },
                weapons = weapons,
                resolution = IntSetting.GFX_EFB_SCALE.int,
                shape = ScreenShape.read(),
                textures = textures.copy(on = BooleanSetting.GFX_HIRES_TEXTURES.boolean),
                gamepad = Symbols.gamepad()?.name,
                symbols = Symbols.chosen(this),
                symbolsShown = Symbols.shown(this),
                gameButtons = Symbols.inGame(this),
                mapping = readMapping(),
                touchButtons = BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.boolean,
                showSpeed = BooleanSetting.GFX_SHOW_SPEED.boolean,
                skipIntro = BooleanSetting.SYMPHONIA_SKIP_INTRO.boolean,
                backgroundShaders = IntSetting.GFX_SHADER_COMPILATION_MODE.int != 0,
                backups = backups.size,
                discArt = if (code.made("cursor.png") != null) GameArt.discArt(this) else null,
                needsBuild = code.needed,
                build = code.progress.value
            )
        )
    }

    private fun games(): Array<GameFile> = GameFileCacheManager.getGameFiles().value ?: emptyArray()

    private fun findDisc(number: Int): GameFile? =
        games().firstOrNull { it.getGameId() == GAME_ID && it.getDiscNumber() == number }

    private fun findJapanese(): Map<Int, String> =
        games().filter { it.getGameId() == JAPANESE_ID }.associate { it.getDiscNumber() + 1 to it.getPath() }.toSortedMap()

    /** Tells the runtime where the discs are now. It keeps the old places while they are still being looked for. */
    private fun setJapaneseDiscs() {
        val discs = findJapanese().values.toList()
        if (discs.isEmpty()) return
        StringSetting.SYMPHONIA_JAPANESE_DISC.setString(NativeConfig.LAYER_BASE, discs[0])
        StringSetting.SYMPHONIA_JAPANESE_DISC_2.setString(NativeConfig.LAYER_BASE, discs.getOrElse(1) { "" })
    }

    private fun readMapping(): Map<PadControl, String> {
        val pad = EmulatedController.getGcPad(0)
        val byLetter = Symbols.gamepad()?.let { Symbols.byLetter(this, it.vendorId, it.productId) } == true
        return PadControl.entries.associateWith { control ->
            val group = pad.getGroup(control.group)
            control.inputs.map { MappingText.describe(group.getControl(it).getControlReference().getExpression()) }
                .distinct().joinToString(" / ").let { Symbols.places(it, byLetter) }
        }
    }

    private fun save(change: () -> Unit) = whenReady {
        change()
        NativeConfig.save(NativeConfig.LAYER_BASE)
        refresh()
    }

    // HomeView.Actions

    override fun startBuild() {
        findDisc(0)?.let { code.start(it.getPath()) }
    }

    override fun stopBuild() = code.stop()

    override fun setDiscArt(on: Boolean) {
        GameArt.setDiscArt(this, on)
        recreate()
    }

    private fun redraw() {
        GameArt.reload()
        recreate()
    }

    override fun play() {
        val discs = listOfNotNull(findDisc(0), findDisc(1)).map { it.getPath() }
        if (discs.isEmpty()) return
        // While the game is only paused, its pictures are loaded already.
        if (!NativeLibrary.IsRunning()) {
            val shown = if (Symbols.inGame(this)) Symbols.shown(this).forGame(readMapping()) else ""
            StringSetting.SYMPHONIA_BUTTONS.setString(NativeConfig.LAYER_BASE, shown)
            setJapaneseDiscs()
            NativeConfig.save(NativeConfig.LAYER_BASE)
        }
        EmulationActivity.launch(this, discs.toTypedArray(), false)
    }

    override fun setResolution(scale: Int) =
        save { IntSetting.GFX_EFB_SCALE.setInt(NativeConfig.LAYER_BASE, scale) }

    override fun setShape(shape: Int) =
        save { ScreenShape.write(NativeConfig.LAYER_BASE, shape) }

    override fun choosePack() = whenReady { openPicker { pickPack.launch(null) } }

    override fun setTextures(on: Boolean) {
        save { BooleanSetting.GFX_HIRES_TEXTURES.setBoolean(NativeConfig.LAYER_BASE, on) }
        HdFont.setOn(this, on)
        redraw()
    }

    override fun findPack() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TexturePack.PAGE)))
        } catch (_: android.content.ActivityNotFoundException) {
            say("This device has no web browser.")
        }
    }

    /** Checks that the chosen pack is still there. */
    private fun loadPack() {
        val folder = StringSetting.SYMPHONIA_TEXTURES.string
        if (folder.isEmpty() || textures.looking) return
        val count = PreferenceManager.getDefaultSharedPreferences(this).getInt(KEY_TEXTURES, 0)
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { ContentHandler.getDisplayName(Uri.parse(folder)) }
            if (textures.looking) return@launch
            textures = TextureState(name ?: "", count, gone = name == null)
            refresh()
            if (name != null && HdFont.outdated(this@HomeActivity)) {
                HdFont.markMade(this@HomeActivity)
                takeArt { ContentHandler.doFileSearch(folder, TexturePack.EXTENSIONS, true) }
            }
        }
    }

    private fun readPack(uri: Uri) {
        textures = textures.copy(looking = true)
        refresh()
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val known = assets.open("hdpack.txt").bufferedReader().use { it.readText().split(Regex("\\s+")).toSet() }
                    val files = ContentHandler.doFileSearch(uri.toString(), TexturePack.EXTENSIONS, true)
                    files to TexturePack.inspect(files, known)
                }
            }
            textures = textures.copy(looking = false)
            refresh()
            val dialog = MaterialAlertDialogBuilder(this@HomeActivity)
            found.onSuccess { (files, pack) ->
                if (pack.fits) return@launch usePack(uri, pack.count, files)
                dialog.setTitle("Use this pack?").setMessage("It looks like it was made for another game.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Use it") { _, _ -> usePack(uri, pack.count, files) }.show()
            }.onFailure {
                dialog.setTitle("Can't use this folder").setMessage(it.message ?: "It couldn't be read.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun usePack(uri: Uri, count: Int, files: Array<String>) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            return say("This folder can't be used. Copy the pack to the device or its SD card.")
        }
        PreferenceManager.getDefaultSharedPreferences(this).edit().putInt(KEY_TEXTURES, count).apply()
        save {
            StringSetting.SYMPHONIA_TEXTURES.setString(NativeConfig.LAYER_BASE, uri.toString())
            BooleanSetting.GFX_HIRES_TEXTURES.setBoolean(NativeConfig.LAYER_BASE, true)
        }
        HdFont.markMade(this)
        HdFont.setOn(this, true)
        loadPack()
        lifecycleScope.launch { takeArt { files } }
    }

    /** Gives the launcher and the lower screen the pack's font and pictures. */
    private suspend fun takeArt(files: () -> Array<String>) {
        withContext(Dispatchers.IO) {
            runCatching {
                HdFont.make(applicationContext, files()) { path ->
                    contentResolver.openInputStream(ContentHandler.unmangle(path))?.use { it.readBytes() }
                }
            }
        }
        redraw()
    }

    override fun changeButton(control: PadControl) = whenReady {
        capture = ButtonCapture(control, { step -> home.showCapture(control, step) }) {
            home.showCapture(null)
            refresh()
        }.also { it.start() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        capture?.takeKey(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        capture?.takeMotion(event) == true || super.dispatchGenericMotionEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        capture?.takeTouch(event) == true || super.dispatchTouchEvent(event)


    override fun goBack() = onBackPressedDispatcher.onBackPressed()

    override fun setSymbols(symbols: Symbols) {
        val before = Symbols.chosen(this)
        Symbols.choose(this, symbols)
        refresh()
        // Going through Auto asks again, for example after changing the handheld's controller style.
        if (before == Symbols.AUTO) askLowest(again = true)
    }

    /** Has the player show where the buttons are, so that the symbols match the places. */
    private fun askLowest(again: Boolean) {
        val pad = Symbols.gamepad() ?: return
        if (Symbols.chosen(this) == Symbols.AUTO) return
        if (!again && Symbols.knowsLowest(this, pad.vendorId, pad.productId)) return
        var pressed = 0
        MaterialAlertDialogBuilder(this)
            .setTitle("Press the bottom button")
            .setMessage("Of the four buttons A, B, X and Y, press the lowest one. Then every symbol matches its place.")
            .setNegativeButton("Skip", null)
            .setOnKeyListener { dialog, key, event ->
                if (key !in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_Z) return@setOnKeyListener false
                val lowest = key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_BUTTON_B
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) pressed = key
                // On release, so that it doesn't press something on the screen below.
                if (event.action == KeyEvent.ACTION_UP && pressed == key) {
                    if (lowest) {
                        Symbols.setLowest(this, pad.vendorId, pad.productId, key == KeyEvent.KEYCODE_BUTTON_B)
                        dialog.dismiss()
                        refresh()
                    } else {
                        say("That isn't the bottom one. Try again.")
                    }
                }
                true
            }
            .show()
    }

    override fun setGameButtons(on: Boolean) {
        Symbols.setInGame(this, on)
        refresh()
    }

    override fun resetButtons() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Reset buttons?")
            .setMessage("This replaces your button changes with the default layout.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset") { _, _ ->
                whenReady {
                    EmulatedController.getGcPad(0).loadDefaultSettings()
                    MappingCommon.save()
                    refresh()
                }
            }
            .show()
    }

    override fun setTouchButtons(shown: Boolean) =
        save { BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.setBoolean(NativeConfig.LAYER_BASE, shown) }

    override fun chooseDiscFolder() = whenReady { presenter.launchFileListActivity() }

    override fun rescanDiscs() = whenReady { GameFileCacheManager.startRescan() }

    override fun setJapaneseVoices(where: Int) = save {
        setJapaneseDiscs()
        BooleanSetting.SYMPHONIA_JAPANESE_SKITS.setBoolean(NativeConfig.LAYER_BASE, where >= 1)
        BooleanSetting.SYMPHONIA_JAPANESE_BATTLES.setBoolean(NativeConfig.LAYER_BASE, where >= 2)
        BooleanSetting.SYMPHONIA_JAPANESE_SCENES.setBoolean(NativeConfig.LAYER_BASE, where >= 3)
    }

    override fun setExtras(on: Boolean) = save { BooleanSetting.SYMPHONIA_EXTRA_STORIES.setBoolean(NativeConfig.LAYER_BASE, on) }

    private fun hasAllExtras() = ExtraStories.isComplete(File(DirectoryInitialization.getUserDirectory()))

    override fun openOutfits() {
        val now = Outfits.read()
        // What was chosen can still be taken back without the file.
        if (now.all { it == 0 } && !hasAllExtras()) {
            return say("This file is from an older version. Make it again with the new PC launcher.")
        }
        val names = listOf("Everyone") + SaveWeapons.people.mapIndexed { who, name -> "$name: ${Outfits.names[now[who]]}" }
        choose("Outfits", names) { i ->
            val who = i - 1
            val choices = Outfits.choices(who)
            choose(if (i == 0) "Everyone's outfit" else "${SaveWeapons.people[who]}'s outfit", choices.map { Outfits.names[it] },
                if (i == 0) choices.indexOfFirst { Outfits.wear(now, who, it) == now } else choices.indexOf(now[who]), ::openOutfits) { chosen ->
                save { Outfits.write(Outfits.wear(now, who, choices[chosen])) }
                openOutfits()
            }
        }
    }

    override fun chooseExtras(turnOn: Boolean) {
        turnExtrasOn = turnOn
        // The running game has the old file open.
        if (NativeLibrary.IsRunning()) return say("Exit the game first.")
        whenReady { openPicker { pickExtras.launch(arrayOf("*/*")) } }
    }

    private fun readExtras(uri: Uri) {
        val folder = File(DirectoryInitialization.getUserDirectory())
        lifecycleScope.launch {
            val problem = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(contentResolver.openInputStream(uri)) { "No access to this file." }
                        .use { ExtraStories.install(it, folder) }
                }.exceptionOrNull()
            }
            if (problem == null) return@launch if (turnExtrasOn) setExtras(true) else refresh()
            MaterialAlertDialogBuilder(this@HomeActivity).setTitle("Can't use this file")
                .setMessage(problem.message ?: "It couldn't be read.").setPositiveButton("OK", null).show()
        }
    }

    override fun setShowSpeed(shown: Boolean) = save {
        BooleanSetting.GFX_SHOW_SPEED.setBoolean(NativeConfig.LAYER_BASE, shown)
        BooleanSetting.GFX_SHOW_FPS.setBoolean(NativeConfig.LAYER_BASE, shown)
    }

    override fun setSkipIntro(skip: Boolean) =
        save { BooleanSetting.SYMPHONIA_SKIP_INTRO.setBoolean(NativeConfig.LAYER_BASE, skip) }

    override fun setBackgroundShaders(on: Boolean) =
        save { IntSetting.GFX_SHADER_COMPILATION_MODE.setInt(NativeConfig.LAYER_BASE, if (on) 3 else 0) }

    override fun openBackups() {
        val shown = backups
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Save backups").setNegativeButton("Close", null)
        if (shown.isEmpty()) {
            dialog.setMessage("Each time you save over an old save, the old one is kept here. The last 10 of each slot stay.")
        } else {
            val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            dialog.setItems(shown.map {
                "Slot ${it.save.number}, play time ${it.save.playTime}, replaced ${date.format(it.replacedAt)}"
            }.toTypedArray()) { _, chosen -> askRestore(shown[chosen]) }
        }
        dialog.show()
    }

    private fun askRestore(backup: SaveBackup) {
        val slot = backup.save.number
        MaterialAlertDialogBuilder(this)
            .setTitle("Restore slot $slot?")
            .setMessage(
                "Slot $slot goes back to play time ${backup.save.playTime}. " +
                    "The save that is there now is kept as a backup."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Restore") { _, _ ->
                if (NativeLibrary.IsRunning()) {
                    say("Exit the game first, then restore.")
                    return@setPositiveButton
                }
                val card = cardFolder
                lifecycleScope.launch {
                    val problem = withContext(Dispatchers.IO) { runCatching { backup.restore(card) }.exceptionOrNull() }
                    val message = if (problem == null) "Slot $slot restored." else "Couldn't restore: ${problem.message}"
                    android.widget.Toast.makeText(this@HomeActivity, message, android.widget.Toast.LENGTH_LONG).show()
                    loadSaves()
                }
            }
            .show()
    }

    override fun openSlot(slot: Int) = whenReady {
        val current = saves.firstOrNull { it.number == slot }
        pickedSlot = slot
        keptOld = false
        places.clear()
        val choices = listOf<Pair<String, () -> Unit>>(
            "Edit" to ::openEdit,
            "Export as a .gci file" to { openPicker { exportFile.launch(SaveTransfer.fileName(slot)) } },
            "Import a .gci file here" to { openPicker { importFile.launch(arrayOf("*/*")) } }
        ).drop(if (current == null) 2 else 0)
        MaterialAlertDialogBuilder(this)
            .setTitle(if (current == null) "Slot $slot is empty" else "Slot $slot, play time ${current.playTime}")
            .setItems(choices.map { it.first }.toTypedArray()) { _, chosen -> choices[chosen].second() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openEdit() {
        val card = cardFolder
        val slot = pickedSlot
        lifecycleScope.launch {
            readEdited(card, slot)
            refresh()
            home.show(HomeSection.EDIT)
        }
    }

    /** A list to choose from. [back] opens the list before this one again, and the B button does the same. */
    private fun choose(title: String, names: List<String>, now: Int = -1, back: (() -> Unit)? = null, chosen: (Int) -> Unit) {
        val dialog = MaterialAlertDialogBuilder(this).setTitle(title)
            .setNegativeButton(if (back == null) "Close" else "Back") { _, _ -> back?.invoke() }
            .setOnCancelListener { back?.invoke() }
        if (now < 0) {
            dialog.setItems(names.toTypedArray()) { _, i ->
                places[title] = i
                chosen(i)
            }
            // Opens where the player was, so that a long list doesn't start over after every change.
            dialog.show().listView.setSelection(places[title] ?: 0)
        } else {
            dialog.setSingleChoiceItems(names.toTypedArray(), now) { shown, i ->
                shown.dismiss()
                chosen(i)
            }
            dialog.show()
        }
    }

    /** Sets a number of the save, and then opens [after]. */
    private fun chooseNumber(
        title: String, now: Int, steps: List<Int>, after: () -> Unit = {}, set: (ByteArray, Int) -> ByteArray
    ) {
        val most = steps.last()
        val names = steps.map(::number) + "Type a number"
        choose(if (now < steps.first()) title else "$title: ${number(now)}", names, steps.indexOf(now), after) { i ->
            val step = steps.getOrNull(i)
            if (step != null) changeSave(after) { set(it, step) }
            else typeNumber(title, now, steps.first(), most, after) { value -> changeSave(after) { set(it, value) } }
        }
    }

    private fun typeNumber(title: String, now: Int, least: Int, most: Int, cancelled: () -> Unit = {}, done: (Int) -> Unit) {
        val field = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter("$most".length))
            setText("${maxOf(now, least)}")
            selectAll()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("$title, from $least to ${number(most)}")
            .setView(field)
            .setNegativeButton("Cancel") { _, _ -> cancelled() }
            .setOnCancelListener { cancelled() }
            .setPositiveButton("OK") { _, _ -> field.text.toString().toIntOrNull()?.let { done(it.coerceIn(least, most)) } ?: cancelled() }
            .show()
    }

    private fun number(value: Int) = "%,d".format(java.util.Locale.US, value)

    override fun openGear() {
        val save = edited ?: return
        val names = SaveWeapons.people.mapIndexed { who, name ->
            val worn = GearSlot.entries.map { SaveItems.worn(save, who, it) }.filter { it != 0 }
            "$name: ${worn.joinToString(", ") { SaveItems.name(it) }.ifEmpty { "Nothing" }}"
        }
        choose("Gear", names) { openGear(it) }
    }

    private fun openGear(who: Int) {
        val save = edited ?: return
        val names = GearSlot.entries.map { "${it.title}: ${SaveItems.name(SaveItems.worn(save, who, it))}" }
        choose(SaveWeapons.people[who], names, back = ::openGear) { openGear(who, GearSlot.entries[it]) }
    }

    private fun openGear(who: Int, slot: GearSlot) {
        val save = edited ?: return
        val choices = SaveItems.choices(who, slot)
        val names = listOf("Nothing") + choices.map { if (it.about.isEmpty()) it.name else "${it.name}: ${it.about}" }
        val now = choices.indexOfFirst { it.item == SaveItems.worn(save, who, slot) } + 1
        choose("${SaveWeapons.people[who]}, ${slot.title.lowercase()}", names, now, { openGear(who) }) { i ->
            changeSave({ openGear(who) }) { SaveItems.wear(it, who, slot, choices.getOrNull(i - 1)?.item ?: 0) }
        }
    }

    override fun openItems() {
        val save = edited ?: return
        val kinds = SaveItems.bag.entries.toList()
        val names = kinds.map { (kind, things) -> "$kind: ${things.count { SaveItems.count(save, it.item) > 0 }} of ${things.size} kinds" }
        choose("Items", names) { openItems(kinds[it].key) }
    }

    private fun openItems(kind: String) {
        val save = edited ?: return
        val things = SaveItems.bag.getValue(kind)
        val most = SaveItems.limit(save)
        val names = listOf("All of these: $most each") + things.map { "${it.name}: ${SaveItems.count(save, it.item)}" }
        val again = { openItems(kind) }
        choose(kind, names, back = ::openItems) { i ->
            val thing = things.getOrNull(i - 1)
            if (thing == null) {
                changeSave(again) { SaveItems.setCount(it, things.map { one -> one.item }, most) }
            } else {
                val steps = (listOf(0, 1, 5, 10, 15) + most).distinct().sorted()
                chooseNumber(thing.name, SaveItems.count(save, thing.item), steps, again) { it, value ->
                    SaveItems.setCount(it, listOf(thing.item), value)
                }
            }
        }
    }

    override fun openGald() {
        val save = edited ?: return
        val steps = listOf(0, 1000, 10_000, 100_000, 1_000_000, 10_000_000, SaveItems.MOST_GALD)
        chooseNumber("Gald", SaveItems.gald(save), steps, set = SaveItems::setGald)
    }

    override fun openGrade() {
        val save = edited ?: return
        val steps = listOf(0, 100, 500, 1000, 2500, 5000, SaveItems.MOST_GRADE / 100)
        chooseNumber("Grade", SaveItems.grade(save) / 100, steps) { it, value -> SaveItems.setGrade(it, value * 100) }
    }

    override fun openAffection() {
        val save = edited ?: return
        val people = SaveWeapons.people.drop(1)
        choose("Affection for Lloyd", people.mapIndexed { i, name -> "$name: ${number(SaveItems.affection(save, i + 1))}" }) { i ->
            val steps = listOf(0, 100, 250, 500, 750, 1000, 1500, 2000, SaveItems.MOST_AFFECTION)
            chooseNumber("${people[i]}'s affection", SaveItems.affection(save, i + 1), steps, ::openAffection) { it, value ->
                SaveItems.setAffection(it, i + 1, value)
            }
        }
    }

    override fun openCooking() {
        val save = edited ?: return
        val people = SaveWeapons.people
        val names = listOf("Everyone") + people.mapIndexed { who, name -> "$name: ${SaveItems.mastered(save, who)} of ${SaveItems.RECIPES}" }
        choose("Master every recipe for", names) { i ->
            changeSave(::openCooking) { SaveItems.master(it, if (i == 0) people.indices else listOf(i - 1)) }
        }
    }

    override fun openTitles() {
        val save = edited ?: return
        val names = SaveWeapons.people.mapIndexed { who, name ->
            val titles = SaveItems.titles[who]
            val worn = titles.find { it.number == SaveItems.title(save, who) }?.name ?: "None"
            "$name: $worn, has ${titles.count { SaveItems.owns(save, it) }} of ${titles.size}"
        }
        choose("Titles", listOf("Unlock all of them for everyone") + names) { i ->
            if (i == 0) changeSave(::openTitles, SaveItems::unlockTitles) else openTitles(i - 1)
        }
    }

    private fun openTitles(who: Int) {
        val save = edited ?: return
        val titles = SaveItems.titles[who]
        val now = titles.indexOfFirst { it.number == SaveItems.title(save, who) }
        val names = titles.map { "${it.name}${if (SaveItems.owns(save, it)) "" else " (locked)"}: ${it.about}" }
        choose("${SaveWeapons.people[who]}'s title", names, now, ::openTitles) { i ->
            changeSave(::openTitles) { SaveItems.setTitle(it, titles[i]) }
        }
    }

    override fun openLevels() {
        val save = edited ?: return
        val people = SaveWeapons.people
        val names = listOf("Everyone") + people.mapIndexed { who, name -> "$name: ${SaveItems.level(save, who)}" }
        choose("Levels", names) { i ->
            val who = if (i == 0) people.indices else i - 1 until i
            val now = who.map { SaveItems.level(save, it) }.distinct().singleOrNull() ?: 0
            val steps = listOf(1, 10, 25, 50, 75, 100, 150, 200, SaveItems.MOST_LEVEL)
            chooseNumber(if (i == 0) "Everyone's level" else "${people[i - 1]}'s level", now, steps, ::openLevels) { it, value ->
                SaveItems.setLevel(it, who, value)
            }
        }
    }

    override fun openTechs() {
        val save = edited ?: return
        val people = SaveWeapons.people
        val names = listOf("Everyone learns all") +
            people.mapIndexed { who, name -> "$name: ${SaveItems.techs[who].count { SaveItems.knows(save, it) }} of ${SaveItems.techs[who].size}" } +
            "Mystic artes: ${SaveItems.mysticArtes.count { SaveItems.mystic(save, it) }} of ${SaveItems.mysticArtes.size} on"
        choose("Techs", names) { i ->
            when (i) {
                0 -> changeSave({
                    openTechs()
                    say("Techs from the story, such as summons, and from the Steam extras aren't included.")
                }) { SaveItems.teachAll(it, people.indices) }
                people.size + 1 -> openMystic()
                else -> openTechs(i - 1)
            }
        }
    }

    private fun openTechs(who: Int) {
        val save = edited ?: return
        val techs = SaveItems.techs[who]
        val names = techs.map {
            val type = when (it.kind) { "T" -> ", Technical"; "S" -> ", Strike"; else -> "" }
            val from = if (it.kind == "+") "later versions" else if (it.kind == "P") "Steam extras" else if (it.level == 0) "story" else "level ${it.level}$type"
            "${it.name}: ${if (SaveItems.knows(save, it)) "learned" else "not learned"} ($from)"
        }
        choose("${SaveWeapons.people[who]}'s techs", listOf("Learn all") + names, back = ::openTechs) { i ->
            val tech = techs.getOrNull(i - 1)
            val on = tech != null && !SaveItems.knows(save, tech)
            changeSave({
                openTechs(who)
                if (on && tech?.kind == "P" && !hasAllExtras()) say("Until you choose the file under Discs > Steam extras, it acts like a similar tech.")
            }) { if (tech == null) SaveItems.teachAll(it, listOf(who)) else SaveItems.setTech(it, tech, on) }
        }
    }

    override fun openMystic() {
        val save = edited ?: return
        val artes = SaveItems.mysticArtes
        val names = artes.map { "${SaveWeapons.people[it.who]}: ${it.name}, ${if (SaveItems.mystic(save, it)) "on" else "off"}" }
        choose("Mystic artes", names, back = ::openTechs) { i ->
            val on = !SaveItems.mystic(save, artes[i])
            changeSave({
                openMystic()
                if (on) say("Choose a button for it in the game's Tech menu.")
            }) { SaveItems.setMystic(it, artes[i], on) }
        }
    }

    override fun openEx() {
        val save = edited ?: return
        val people = SaveWeapons.people
        val names = listOf("Unlock all of them for everyone") +
            people.mapIndexed { who, name -> if (SaveItems.exOpen(save, who)) "$name: all skills" else name } +
            "Fill the bag with EX Gems: has ${SaveItems.exGems.sumOf { SaveItems.count(save, it) }}"
        choose("EX Skills", names) { i ->
            if (i > people.size) {
                changeSave(::openEx) { SaveItems.setCount(it, SaveItems.exGems, SaveItems.limit(it)) }
            } else {
                changeSave({
                    openEx()
                    say("Choose the skills in the game's EX Skill menu.")
                }) { SaveItems.openEx(it, if (i == 0) people.indices else listOf(i - 1)) }
            }
        }
    }

    override fun openWeapon(who: Int) {
        val now = weapons ?: return
        val choices = SaveWeapons.choices(who)
        val power = number(now.power[who])
        MaterialAlertDialogBuilder(this)
            .setTitle(SaveWeapons.people[who])
            .setSingleChoiceItems(
                choices.map { if (it.fell) "${it.name}, Fell Arm, power $power" else "${it.name}, attack ${it.attack}" }.toTypedArray(),
                choices.indexOfFirst { it.item == now.items[who] }
            ) { dialog, chosen ->
                dialog.dismiss()
                changeSave { SaveWeapons.equip(it, who, choices[chosen].item) }
            }
            .setNeutralButton("Fell Arm power") { _, _ -> choosePower(who, now.power[who]) }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Normally 1 for each enemy that the character defeats. */
    private fun choosePower(who: Int, now: Int) {
        val steps = listOf(0, 100, 250, 500, 1000, 1500, 2000, 3000, SaveWeapons.MOST_POWER)
        chooseNumber("${SaveWeapons.people[who]}'s Fell Arm power", now, steps) { it, value -> SaveWeapons.setPower(it, who, value) }
    }

    override fun setAwake(on: Boolean) = changeSave { SaveWeapons.setAwake(it, on) }

    /** Only the first change of a visit makes a backup, so that a dozen don't push out the rest. */
    private fun changeSave(after: () -> Unit = {}, change: (ByteArray) -> ByteArray) {
        // The running game would write its own copy of the memory card over it.
        if (NativeLibrary.IsRunning()) {
            say("Exit the game first. It would overwrite your changes.")
            return
        }
        val card = cardFolder
        val old = backupFolder
        val slot = pickedSlot
        lifecycleScope.launch {
            changing.withLock {
                val keep = !keptOld
                withContext(Dispatchers.IO) { runCatching { SaveTransfer.change(slot, card, old, keep, change) } }
                    .onSuccess { if (it) keptOld = true }
                    .onFailure { say("Couldn't change it: ${it.message}") }
            }
            readEdited(card, slot)
            loadSaves()
            if (!isFinishing) after()
        }
    }

    private fun openPicker(open: () -> Unit) {
        try {
            open()
        } catch (_: android.content.ActivityNotFoundException) {
            say("This device has no file picker.")
        }
    }

    private fun say(message: String) =
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()

    private fun exportSave(slot: Int, uri: Uri) {
        val card = cardFolder
        lifecycleScope.launch {
            val problem = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = checkNotNull(SaveTransfer.find(card, slot)) { "slot $slot is empty" }.readBytes()
                    // "wt" also shortens a longer file that is being replaced.
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")) { "no access" }.use { it.write(bytes) }
                }.exceptionOrNull()
            }
            say(if (problem == null) "Slot $slot exported." else "Couldn't export: ${problem.message}")
        }
    }

    private fun readImport(slot: Int, uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = checkNotNull(contentResolver.openInputStream(uri)) { "No access to this file." }.use { input ->
                        val data = java.io.ByteArrayOutputStream()
                        val part = ByteArray(65536)
                        while (true) {
                            val count = input.read(part)
                            if (count < 0) break
                            data.write(part, 0, count)
                            require(data.size() <= SaveTransfer.LARGEST) { "This file is too large for a .gci save." }
                        }
                        data.toByteArray()
                    }
                    bytes to SaveTransfer.check(bytes)
                }
            }
            val (bytes, save) = result.getOrElse {
                MaterialAlertDialogBuilder(this@HomeActivity).setTitle("Can't import this file")
                    .setMessage(it.message ?: "It couldn't be read.").setPositiveButton("OK", null).show()
                return@launch
            }
            val current = saves.firstOrNull { it.number == slot }
            val level = save.party.firstOrNull()?.level ?: 0
            MaterialAlertDialogBuilder(this@HomeActivity)
                .setTitle(if (current == null) "Import into slot $slot?" else "Replace slot $slot?")
                .setMessage(
                    "New: play time ${save.playTime}, level $level." + if (current == null) "" else
                        "\nNow in slot $slot: play time ${current.playTime}. It is kept in Save backups."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton(if (current == null) "Import" else "Replace") { _, _ -> importSave(slot, bytes) }
                .show()
        }
    }

    private fun importSave(slot: Int, bytes: ByteArray) {
        // The running game would write its own copy of the memory card over it.
        if (NativeLibrary.IsRunning()) {
            say("Exit the game first, then import.")
            return
        }
        val card = cardFolder
        val old = backupFolder
        lifecycleScope.launch {
            val problem = withContext(Dispatchers.IO) {
                runCatching { SaveTransfer.install(bytes, slot, card, old) }.exceptionOrNull()
            }
            say(if (problem == null) "Imported into slot $slot." else "Couldn't import: ${problem.message}")
            loadSaves()
        }
    }


    override fun screenChanged(open: HomeSection?) {
        leaveScreen.isEnabled = open != null && singleScreen == null
        if (open == HomeSection.CONTROLS) askLowest(again = false)
    }


    // MainView: MainPresenter reports disc scanning through these.

    override fun setRefreshing(refreshing: Boolean) = refresh()
    override fun showGames() = refresh()
    override fun setVersionString(version: String) = Unit
    override fun launchSettingsActivity(menuTag: MenuTag?) = SettingsActivity.launch(this, menuTag)
    override fun reloadGrid() = Unit
    override fun showGridOptions() = Unit

    companion object {
        const val EXTRA_SCREEN = "screen"
        private const val GAME_ID = "GQSEAF"
        private const val KEY_SECTION = "section"
        private const val KEY_SLOT = "slot"
        private const val JAPANESE_ID = "GTOJAF"
        private const val KEY_TEXTURES = "symphonia_texture_count"
        private const val KEY_SET_UP = "symphonia_home_set_up"
    }
}
