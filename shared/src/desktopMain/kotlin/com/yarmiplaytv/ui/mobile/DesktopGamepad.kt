package com.yarmiplaytv.ui.mobile

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager

/**
 * Desktop gamepad / keyboard navigation hooks. The window owns the controller thread and calls these
 * on the Swing thread. Defaults are no-ops so a missing UI never throws.
 */
object DesktopGamepad {
    var cycleSection: (Int) -> Unit = {}
    var moveFocus: (FocusDirection) -> Boolean = { false }
    var activate: () -> Boolean = { false }

    fun bind(focus: FocusManager, onCycle: (Int) -> Unit) {
        cycleSection = onCycle
        moveFocus = { direction -> focus.moveFocus(direction) }
        activate = {
            // Enter activates the focused control the same way the keyboard does.
            false
        }
    }

    fun unbind() {
        cycleSection = {}
        moveFocus = { false }
        activate = { false }
    }
}
