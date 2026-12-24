// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import org.dolphinemu.dolphinemu.recomp.DeviceBuild
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import android.content.pm.PackageManager
import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
            backups = withContext(Dispatchers.IO) { SaveBackup.list(old) }
            refresh()
        }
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
                saves = saves,
                resolution = IntSetting.GFX_EFB_SCALE.int,
                widescreen = BooleanSetting.SYMPHONIA_WIDESCREEN.boolean,
                textures = textures.copy(on = BooleanSetting.GFX_HIRES_TEXTURES.boolean),
                gamepad = Symbols.gamepad()?.name,
                symbols = Symbols.chosen(this),
                symbolsShown = Symbols.shown(this),
                gameButtons = Symbols.inGame(this),
                mapping = readMapping(),
                touchButtons = BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.boolean,
                showSpeed = BooleanSetting.GFX_SHOW_SPEED.boolean,
                skipIntro = BooleanSetting.SYMPHONIA_SKIP_INTRO.boolean,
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

    private fun readMapping(): Map<PadControl, String> {
        val pad = EmulatedController.getGcPad(0)
        val vendor = Symbols.gamepad()?.vendorId
        return PadControl.entries.associateWith { control ->
            val group = pad.getGroup(control.group)
            control.inputs.map { MappingText.describe(group.getControl(it).getControlReference().getExpression()) }
                .distinct().joinToString(" / ").let { Symbols.places(it, vendor) }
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
            NativeConfig.save(NativeConfig.LAYER_BASE)
        }
        EmulationActivity.launch(this, discs.toTypedArray(), false)
    }

    override fun setResolution(scale: Int) =
        save { IntSetting.GFX_EFB_SCALE.setInt(NativeConfig.LAYER_BASE, scale) }

    override fun setWidescreen(wide: Boolean) =
        save { BooleanSetting.SYMPHONIA_WIDESCREEN.setBoolean(NativeConfig.LAYER_BASE, wide) }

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
        Symbols.choose(this, symbols)
        refresh()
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

    override fun setShowSpeed(shown: Boolean) = save {
        BooleanSetting.GFX_SHOW_SPEED.setBoolean(NativeConfig.LAYER_BASE, shown)
        BooleanSetting.GFX_SHOW_FPS.setBoolean(NativeConfig.LAYER_BASE, shown)
    }

    override fun setSkipIntro(skip: Boolean) =
        save { BooleanSetting.SYMPHONIA_SKIP_INTRO.setBoolean(NativeConfig.LAYER_BASE, skip) }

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
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (current == null) "Slot $slot is empty" else "Slot $slot, play time ${current.playTime}")
            .setMessage("Saves are copied as .gci files, which Dolphin on a PC or phone can use too.")
            .setNeutralButton("Cancel", null)
            .setNegativeButton("Import here") { _, _ ->
                pickedSlot = slot
                openPicker { importFile.launch(arrayOf("*/*")) }
            }
        if (current != null) {
            dialog.setPositiveButton("Export") { _, _ ->
                pickedSlot = slot
                openPicker { exportFile.launch(SaveTransfer.fileName(slot)) }
            }
        }
        dialog.show()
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
        private const val KEY_TEXTURES = "symphonia_texture_count"
        private const val KEY_SET_UP = "symphonia_home_set_up"
    }
}
