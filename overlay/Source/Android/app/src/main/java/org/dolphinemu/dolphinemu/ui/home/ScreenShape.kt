// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting

/** The shape of the game's picture. */
object ScreenShape {
    const val ORIGINAL = 0
    const val WIDE = 1
    const val WHOLE = 2

    fun name(shape: Int) = arrayOf("4:3", "16:9", "Whole screen")[shape]

    fun next(shape: Int) = (shape + 1) % 3

    fun read() = when {
        !BooleanSetting.SYMPHONIA_WIDESCREEN.boolean -> ORIGINAL
        BooleanSetting.SYMPHONIA_FIT_SCREEN.boolean -> WHOLE
        else -> WIDE
    }

    fun write(layer: Int, shape: Int) {
        BooleanSetting.SYMPHONIA_WIDESCREEN.setBoolean(layer, shape != ORIGINAL)
        BooleanSetting.SYMPHONIA_FIT_SCREEN.setBoolean(layer, shape == WHOLE)
    }
}
