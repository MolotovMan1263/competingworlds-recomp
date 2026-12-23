// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.recomp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
