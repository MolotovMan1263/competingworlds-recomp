// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig

/**
 * What everyone wears in place of the normal clothes, Lloyd first. The setting has two bits for each, see
 * Core/SymphoniaExtras.h. The clothes are in the file with the extra scenes.
 */
object Outfits {
    val names = listOf("Normal", "PS2 version", "Other Tales", "PS2, after its scene")
    private const val FROM_SCENE = 3
    private const val RAINE = 3 // the scene with hers isn't there

    /** What [who] can wear, in the order to show. -1 is everyone. */
    fun choices(who: Int) = listOf(0, 1, FROM_SCENE, 2).filter { who != RAINE || it != FROM_SCENE }

    fun wear(now: List<Int>, who: Int, outfit: Int) = now.mapIndexed { one, old ->
        if (who != -1 && one != who) old else if (one == RAINE && outfit == FROM_SCENE) 0 else outfit
    }

    fun unpack(setting: Int) = List(9) { setting shr 2 * it and 3 }
    fun pack(outfits: List<Int>) = outfits.foldIndexed(0) { who, all, outfit -> all or (outfit shl 2 * who) }

    fun read() = unpack(IntSetting.SYMPHONIA_OUTFITS.int)
    fun write(outfits: List<Int>) = IntSetting.SYMPHONIA_OUTFITS.setInt(NativeConfig.LAYER_BASE, pack(outfits))
}
