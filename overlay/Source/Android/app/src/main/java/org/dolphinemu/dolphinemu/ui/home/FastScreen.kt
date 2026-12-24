// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.app.Activity
import android.view.Display
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting

/** Asks for the screen's 120 Hz mode while predicted pictures are on. */
object FastScreen {
    @Suppress("DEPRECATION")
    fun mode(activity: Activity): Display.Mode? {
        val display = activity.windowManager.defaultDisplay
        val now = display.mode
        return display.supportedModes.filter {
            it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight &&
                it.refreshRate in 119f..121f
        }.maxByOrNull { it.refreshRate }
    }

    fun apply(activity: Activity) {
        val id = if (BooleanSetting.SYMPHONIA_FRAME_DOUBLING.boolean) mode(activity)?.modeId ?: 0 else 0
        val attributes = activity.window.attributes
        if (attributes.preferredDisplayModeId == id) return
        attributes.preferredDisplayModeId = id
        activity.window.attributes = attributes
    }
}
