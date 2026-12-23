// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.ui.home

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.dolphinemu.dolphinemu.features.input.model.ControllerInterface
import org.dolphinemu.dolphinemu.features.input.model.InputDetector
import org.dolphinemu.dolphinemu.features.input.model.MappingCommon
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.EmulatedController

/**
 * Listens for the input, or the four directions, that should trigger [control].
 * Nothing changes unless every step gets an input. The activity forwards its events here first.
 */
class ButtonCapture(
    private val control: PadControl,
    private val onStep: (Int) -> Unit,
    private val onDone: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val pad = EmulatedController.getGcPad(0)
    private val detector = InputDetector()
    private val results = mutableListOf<String>()
    private var running = false
    private var finishedAt = 0L

    fun start() {
        running = true
        nextStep()
        poll()
    }

    fun cancel() {
        if (running) finish()
    }

    // These return true for events that the screen underneath shouldn't see.

    fun takeKey(event: KeyEvent): Boolean {
        if (!running) {
            // The emulator has to see the release, or the button would seem held from then on.
            if (event.action == KeyEvent.ACTION_UP) ControllerInterface.dispatchKeyEvent(event)
            return isSettling()
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) finish()
            return true
        }
        ControllerInterface.dispatchKeyEvent(event)
        update()
        return true
    }

    fun takeMotion(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_CLASS_POINTER != 0) return false
        ControllerInterface.dispatchGenericMotionEvent(event)
        if (!running) return isSettling()
        update()
        return true
    }

    fun takeTouch(event: MotionEvent): Boolean {
        if (!running) return isSettling()
        if (event.actionMasked == MotionEvent.ACTION_DOWN) finish()
        return true
    }

    /** Swallows the tail of the last press, so that it doesn't also move the cursor. */
    private fun isSettling() = SystemClock.uptimeMillis() - finishedAt < 300

    private fun nextStep() {
        onStep(results.size)
        detector.start(pad.getDefaultDevice(), true)
    }

    private fun poll() {
        update()
        if (running) handler.postDelayed(::poll, 10)
    }

    private fun update() {
        if (!running) return
        if (!detector.isComplete()) {
            detector.update()
            return
        }
        val result = detector.takeResults(pad.getDefaultDevice())
        if (result.isEmpty()) {
            finish()
            return
        }
        results += result
        if (results.size < control.steps) {
            nextStep()
        } else {
            apply()
            finish()
        }
    }

    private fun apply() {
        val group = pad.getGroup(control.group)
        control.inputs.forEachIndexed { i, input ->
            val reference = group.getControl(input).getControlReference()
            reference.setExpression(if (control.isDirectional) results[i] else results[0])
            pad.updateSingleControlReference(reference)
        }
        MappingCommon.save()
    }

    private fun finish() {
        running = false
        finishedAt = SystemClock.uptimeMillis()
        onDone()
    }
}
