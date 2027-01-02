// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.recomp

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.system.Os
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.dolphinemu.dolphinemu.NativeLibrary
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/** [minutes] is an estimate of the time left, once there is one. */
data class BuildProgress(
    val running: Boolean = false, val step: String = "", val fraction: Float = 0f, val minutes: Int? = null,
    val problem: String? = null
)

/**
 * Builds the game's code on this device from the owner's disc. The app only contains the tools for it:
 * a recompiler, a C compiler and our changes. Finished parts are kept, so a build that was cut off goes on
 * where it stopped.
 */
class DeviceBuild private constructor(private val context: Context) {
    private val tools = File(context.applicationInfo.nativeLibraryDir.orEmpty())
    /** This toolkit, and then earlier ones that build a game that is just as good. Empty in an app without one. */
    private val versions = try {
        context.assets.open("toolkit.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }
    } catch (_: IOException) {
        emptyList()
    }
    private val version = versions.firstOrNull()

    // Not included in Android's backups: it is made from the owner's disc.
    private val root = File(context.noBackupFilesDir, "gamecode").also {
        keepEarlier(it, versions)
        dropOutdated(File(it, version ?: "none"))
    }
    /** The results: the game's code, maps and menu art. */
    internal val finished = File(root, version ?: "none")
    private val work = File(root, "work-$version")
    private val module = File(finished, MODULE)

    /** True when the app came without game code and hasn't built it yet. */
    val needed: Boolean get() = version != null && !File(tools, "lib$MODULE").exists() && !module.exists()

    /** A file made from the disc by an earlier build, such as a map. */
    fun made(name: String): File? = File(finished, name).takeIf { it.exists() }

    private val state = MutableStateFlow(BuildProgress())
    val progress: StateFlow<BuildProgress> = state
    /** The user pressed Stop, so don't start again without being asked. */
    @Volatile var stopped = false
        private set
    private val running = ConcurrentLinkedQueue<Process>()

    /** Tells the runtime where the game code is. */
    fun publish() {
        if (module.exists()) Os.setenv("RECOMP_MODULE", module.path, true)
    }

    fun stop() {
        stopped = true
        running.forEach { it.destroy() }
    }

    @Synchronized
    fun start(disc: String) {
        if (state.value.running || !needed) return
        stopped = false
        state.value = BuildProgress(running = true, step = "Starting")
        BuildService.start(context)
        thread(name = "DeviceBuild") {
            state.value = try {
                build(disc)
                publish()
                BuildProgress(step = "Finished", fraction = 1f)
            } catch (e: Exception) {
                if (stopped) BuildProgress(step = "Stopped", fraction = state.value.fraction)
                else BuildProgress(problem = e.message ?: e.javaClass.simpleName, fraction = state.value.fraction)
                    .also { android.util.Log.e("DeviceBuild", "failed", e) }
            }
            BuildService.stop(context)
        }
    }

    private fun report(step: String, fraction: Float, minutes: Int? = null) {
        if (stopped) throw IOException("Stopped")
        state.value = BuildProgress(true, step, fraction, minutes)
    }

    private fun build(disc: String) {
        report("Reading the disc", 0f)
        val dol = NativeLibrary.ReadDiscFile(disc, "") ?: throw IOException("Disc 1 couldn't be read.")
        val sum = MessageDigest.getInstance("SHA-1").digest(dol).joinToString("") { "%02x".format(it) }
        if (sum != DOL_SHA1) throw IOException("This isn't an unchanged USA disc 1.")
        val modules = GameCode.modules.associateWith { read(disc, it) }

        root.listFiles().orEmpty().filter { it != work && it != finished }.forEach { it.deleteRecursively() }
        val source = File(work, "out/generated")
        val ready = File(work, "source-ready")
        if (!ready.exists()) {
            work.deleteRecursively()
            if (!work.mkdirs()) throw IOException("No room to work in.")
            if (work.usableSpace < SPACE) throw IOException("${SPACE shr 20} MB of free storage is needed.")
            unpackToolkit()
            report("Translating the game's code", 0.01f)
            val linked = GameCode.link(dol, modules)
            File(work, "full.dol").writeBytes(linked)
            run(listOf(tool("dolrecomp"), "-j${cores()}", "--cpu", "gekko", "--gamecube", "full.dol", "out"))
            report("Adding widescreen and extras", 0.04f)
            GameCode.addHooks(File(source, "chunks"), File(work, "toolkit/hooks.txt").readText())
            File(source, "module_tables.inc").writeText(
                GameCode.moduleTables(File(source, "generated.h").readText(), File(source, "generated_smc.txt").readText(), linked)
            )
            ready.createNewFile()
        }
        compile(source)
        report("Joining the parts", 0.98f)
        finished.mkdirs()
        val pictures = DiscPictures(dol, read(disc, DiscPictures.TITLE), read(disc, DiscPictures.FONT))
        File(finished, "places.txt").writeText(pictures.places())
        for ((name, p) in pictures.menuArt() + mapOf("map_0" to pictures.map(0), "map_1" to pictures.map(1))) {
            File(finished, "$name.png").outputStream().use {
                Bitmap.createBitmap(p.argb, p.width, p.height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val objects = File(work, "objects").listFiles().orEmpty().filter { it.extension == "o" }.sortedBy { it.name }
        File(work, "objects.rsp").writeText(objects.joinToString("\n") { it.relativeTo(work).path })
        run(listOf(tool("llvm"), "ld.lld") + flags("link.txt"))
        val made = File(work, MODULE)
        made.setReadOnly()
        File(finished, MARK).createNewFile()
        if (!made.renameTo(module)) throw IOException("The finished code couldn't be saved.")
        work.deleteRecursively()
    }

    private fun read(disc: String, name: String) =
        NativeLibrary.ReadDiscFile(disc, name) ?: throw IOException("$name is missing on the disc.")

    private fun compile(source: File) {
        val objects = File(work, "objects").apply { mkdirs() }
        val all = listOf(File(source, "chunks"), File(work, "toolkit/src")).flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.extension == "c" }.sortedByDescending { it.length() }
        fun target(file: File) = File(objects, file.nameWithoutExtension + ".o")
        val total = all.sumOf { it.length() }.toFloat()
        val (old, left) = all.partition { target(it).exists() }
        val before = old.sumOf { it.length() }
        val done = AtomicLong(before)
        val queue = ConcurrentLinkedQueue(left)
        val again = ConcurrentLinkedQueue<File>()
        val options = flags("compile.txt")
        val began = System.nanoTime()
        val failure = java.util.concurrent.atomic.AtomicReference<Exception>()

        fun one(file: File) {
            val part = File(objects, file.nameWithoutExtension + ".part")
            run(listOf(tool("llvm"), "clang") + options + listOf("-c", file.relativeTo(work).path, "-o", part.relativeTo(work).path))
            if (!part.renameTo(target(file))) throw IOException("No room for ${file.name}.")
            val now = done.addAndGet(file.length())
            val share = (now - before) / (total - before)
            val spent = (System.nanoTime() - began) / 60e9
            val minutes = if (share > 0.08) kotlin.math.ceil(spent * (1 - share) / share).toInt() else null
            report("Compiling the game's code", 0.05f + 0.93f * now / total, minutes)
        }
        report("Compiling the game's code", 0.05f + 0.93f * before / total)
        val workers = jobs()
        List(workers) {
            thread {
                while (failure.get() == null && !stopped) {
                    val file = queue.poll() ?: break
                    // Android may end a compiler when memory is short. Those files get another try, one at a time.
                    try {
                        one(file)
                    } catch (_: Exception) {
                        again += file
                        if (again.size > 12) failure.set(IOException("The compiler keeps failing. See build.log."))
                    }
                }
            }
        }.forEach { it.join() }
        if (stopped) throw IOException("Stopped")
        failure.get()?.let { throw it }
        for (file in again) one(file)
        val seconds = (System.nanoTime() - began) / 1_000_000_000
        runCatching {
            File(context.getExternalFilesDir(null), "build-time.txt")
                .writeText("${left.size} of ${all.size} files in $seconds s, $workers at once, ${again.size} tried twice\n")
        }
    }

    private fun cores() = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

    /** One file takes up to about 450 MB, and the system needs some room too. */
    private fun jobs(): Int {
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        return ((memory.availMem - (700L shl 20)) / (450L shl 20)).toInt().coerceIn(1, maxOf(1, cores() - 1))
    }

    private fun tool(name: String) = File(tools, "lib$name.so").path

    private fun flags(name: String) = File(work, "toolkit/$name").readLines().filter { it.isNotBlank() }

    private fun unpackToolkit() {
        val folder = File(work, "toolkit")
        ZipInputStream(context.assets.open("toolkit.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = File(folder, entry.name)
                if (!file.canonicalPath.startsWith(folder.canonicalPath + "/")) throw IOException("Bad toolkit.")
                if (entry.isDirectory) continue
                file.parentFile!!.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
    }

    /** Runs a tool in the work folder. Its complaints go to build.log in the app's folder on the storage. */
    private fun run(command: List<String>) {
        if (stopped) throw IOException("Stopped")
        val process = ProcessBuilder(command).directory(work).redirectErrorStream(true)
            .apply { environment()["TMPDIR"] = context.cacheDir.path }.start()
        running += process
        if (stopped) process.destroy()
        val output = StringBuilder()
        process.inputStream.bufferedReader().forEachLine { if (output.length < 20000) output.append(it).append('\n') }
        val result = process.waitFor()
        running -= process
        if (result == 0) return
        if (!stopped) synchronized(this) {
            context.getExternalFilesDir(null)?.let {
                File(it, "build.log").appendText("${command.takeLast(4)} ended with $result\n$output\n")
            }
        }
        throw IOException("${File(command.last()).name}: the tool ended with $result.")
    }

    companion object {
        private const val MODULE = "gGQSEAF_recomp.so"
        private const val MARK = "current"
        private const val CHANGED = 1798545600000L // 29 December 2026, 12:00 UTC
        private const val DOL_SHA1 = "01a4ad21219e5635cbca144ea5de0c3dd284dc39"
        private const val SPACE = 700L shl 20

        /** Goes on using the game that one of the earlier toolkits built, so that an update doesn't cost a new build. */
        internal fun keepEarlier(root: File, versions: List<String>) {
            val now = File(root, versions.firstOrNull() ?: return)
            if (File(now, MODULE).exists()) return
            val earlier = versions.drop(1).map { File(root, it) }.firstOrNull { File(it, MODULE).exists() } ?: return
            now.deleteRecursively()
            earlier.renameTo(now)
        }

        /**
         * 1.1.0 changed the game's code, but went on using games that were built by 0.5.1 and before. Those are older
         * than it. Games built since then have a mark, so a device with a wrong clock doesn't build again and again.
         */
        internal fun dropOutdated(folder: File) {
            val module = File(folder, MODULE)
            if (module.exists() && !File(folder, MARK).exists() && module.lastModified() < CHANGED) module.delete()
        }

        @android.annotation.SuppressLint("StaticFieldLeak") // the application's context
        @Volatile private var instance: DeviceBuild? = null

        @Synchronized
        fun get(context: Context): DeviceBuild =
            instance ?: DeviceBuild(context.applicationContext).also { instance = it }
    }
}
