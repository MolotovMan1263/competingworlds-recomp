// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.recomp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Compares the steps the app does itself with the results of a build on this PC. Needs the work folder of
 * build.py after "build.py pc", and is skipped without it.
 */
class GameCodeTest {
    private val work = File(System.getProperty("recomp.work").orEmpty())
    private val generated = File(work, "rel/out/generated")

    private fun text(file: File) = file.readText().replace("\r\n", "\n")

    @Test
    fun linksLikeThePc() {
        assumeTrue(File(work, "compare/hooks.txt").exists())
        val game = File(work, "game/disc1")
        val linked = GameCode.link(File(game, "sys/main.dol").readBytes(),
            GameCode.modules.associateWith { File(game, "files/$it").readBytes() })
        assertArrayEquals(File(work, "rel/full.dol").readBytes(), linked)
    }

    @Test
    fun makesTheSameTables() {
        assumeTrue(File(work, "compare/hooks.txt").exists())
        val made = GameCode.moduleTables(text(File(generated, "generated.h")), text(File(generated, "generated_smc.txt")),
            File(generated, "main.dol").readBytes())
        val expected = text(File(work, "pcgame/module_tables.inc"))
        assertEquals(expected.substringAfter("\n"), made)
    }

    @Test
    fun addsTheSameChanges() {
        assumeTrue(File(work, "compare/hooks.txt").exists())
        val folder = Files.createTempDirectory("chunks").toFile()
        try {
            var changed = 0
            for (file in File(generated, "chunks").listFiles()!!) {
                val lines = file.readText(Charsets.ISO_8859_1).split('\n')
                changed += lines.count { "/* widescreen */ " in it }
                File(folder, file.name).writeText(lines.filterNot { "/* widescreen */ " in it }.joinToString("\n"), Charsets.ISO_8859_1)
            }
            val hooks = File(work, "compare/hooks.txt").readText()
            assertEquals(hooks.lines().count { it.isNotBlank() }, changed)
            GameCode.addHooks(folder, hooks)
            for (file in File(generated, "chunks").listFiles()!!) {
                assertArrayEquals(file.name, file.readBytes(), File(folder, file.name).readBytes())
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun updatesKeepTheBuiltGame() {
        val root = Files.createTempDirectory("gamecode").toFile()
        fun game(version: String) = File(root, "$version/gGQSEAF_recomp.so")
        fun build(version: String) = game(version).apply { parentFile!!.mkdirs() }.writeText(version)
        DeviceBuild.keepEarlier(root, listOf("new", "older"))
        DeviceBuild.keepEarlier(root, emptyList())
        assertTrue(root.list()!!.isEmpty())
        build("unknown")
        DeviceBuild.keepEarlier(root, listOf("new", "older"))
        assertFalse(game("new").exists())
        build("older")
        File(root, "new").mkdirs() // left by a build that was cut off
        File(root, "new/places.txt").writeText("unfinished")
        DeviceBuild.keepEarlier(root, listOf("new", "oldest", "older"))
        assertEquals("older", game("new").readText())
        assertEquals(setOf("unknown", "new"), root.list()!!.toSet())
        assertEquals(listOf("gGQSEAF_recomp.so"), File(root, "new").list()!!.toList())
        build("older") // a game of this version's own is never replaced
        DeviceBuild.keepEarlier(root, listOf("new", "older"))
        assertTrue(game("older").exists())
        root.deleteRecursively()
    }

    @Test
    fun buildsOutdatedGamesAgain() {
        val folder = Files.createTempDirectory("gamecode").toFile()
        val game = File(folder, "gGQSEAF_recomp.so")
        fun keeps(built: String, marked: Boolean = false): Boolean {
            folder.listFiles()!!.forEach { it.delete() }
            game.writeText("game")
            game.setLastModified(java.time.Instant.parse(built).toEpochMilli())
            game.setReadOnly()
            if (marked) File(folder, "current").createNewFile()
            DeviceBuild.dropOutdated(folder)
            return game.exists()
        }
        assertFalse(keeps("2026-12-23T01:56:00Z"))
        assertTrue(keeps("2026-12-30T03:30:00Z"))
        assertTrue(keeps("2000-01-01T00:00:00Z", marked = true)) // the device's clock is wrong
        DeviceBuild.dropOutdated(File(folder, "none"))
        folder.deleteRecursively()
    }

    @Test
    fun readsTheMaps() {
        assumeTrue(File(work, "compare/hooks.txt").exists())
        val pictures = File(work, "game/disc1").let { game ->
            DiscPictures(File(game, "sys/main.dol").readBytes(), File(game, "files/${DiscPictures.TITLE}").readBytes(),
                File(game, "files/${DiscPictures.FONT}").readBytes())
        }
        val expected = File(work, "compare")
        assertEquals(text(File(expected, "places.txt")), pictures.places())
        val all = pictures.menuArt() + mapOf("map_0" to pictures.map(0), "map_1" to pictures.map(1))
        assertEquals(expected.list()!!.count { it.endsWith(".png") }, all.size)
        for ((name, made) in all) {
            val image = javax.imageio.ImageIO.read(File(expected, "$name.png"))
            assertEquals(image.width to image.height, made.width to made.height)
            assertArrayEquals(name, image.getRGB(0, 0, image.width, image.height, null, 0, image.width), made.argb)
        }
    }
}
