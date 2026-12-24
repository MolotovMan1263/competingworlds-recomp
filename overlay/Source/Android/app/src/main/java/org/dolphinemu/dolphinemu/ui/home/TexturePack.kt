// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

/** What the HD textures screen shows. */
data class TextureState(
    /** The folder of the chosen pack, or null without one. */
    val name: String? = null,
    val count: Int = 0,
    val on: Boolean = false,
    val looking: Boolean = false,
    /** The chosen folder can't be reached any more. */
    val gone: Boolean = false
)

/** Tells whether a folder holds a texture pack made for Dolphin. */
object TexturePack {
    val EXTENSIONS = arrayOf(".png", ".dds", ".7z", ".zip", ".rar")
    const val PAGE = "https://emulationking.com/nintendo/gamecube/games/talesofsymphonia/texturepacks/pandavenom/"

    private val texture = Regex("""tex1_\d+x\d+(?:_m)?_([0-9a-f]{16}|\$).*\.(?:png|dds)""", RegexOption.IGNORE_CASE)
    private val oldTexture = Regex("""GQS\w{0,3}_[0-9a-f]{8}_\d+.*\.(?:png|dds)""", RegexOption.IGNORE_CASE)
    private val archive = Regex(""".*\.(?:7z|zip|rar)""", RegexOption.IGNORE_CASE)

    /** [fits] is false if no texture is known to be from this game. */
    data class Found(val count: Int, val fits: Boolean)

    /** Throws an exception with a message for the user if [files] has no usable textures. */
    fun inspect(files: Array<String>, known: Set<String>): Found {
        val names = files.map { it.substringAfterLast('/') }
        val hashes = names.mapNotNull { texture.matchEntire(it)?.groupValues?.get(1)?.lowercase() }
        require(hashes.isNotEmpty()) {
            when {
                names.any(oldTexture::matches) -> "This pack is in an old format that no longer works."
                names.any(archive::matches) -> "Unpack the downloaded file first, then choose its folder."
                else -> "There are no textures for Dolphin in this folder."
            }
        }
        return Found(hashes.size, hashes.any { it in known })
    }
}
