package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.yarmiplaytv.ui.theme.AppColors

/** True after keyboard or controller input, so focus rings show; mouse and touch clear it. */
object InputModality {
    var showFocusRings: Boolean by mutableStateOf(false)
        private set

    fun keyboardOrPad() {
        showFocusRings = true
    }

    fun pointer() {
        showFocusRings = false
    }
}

/**
 * High-contrast accent ring while [interaction] is focused and [visible] is true.
 * Mouse and touch leave [visible] false so the ring does not clutter pointer use.
 */
@Composable
fun Modifier.focusVisibleRing(
    visible: Boolean,
    interaction: MutableInteractionSource,
    shape: Shape = RoundedCornerShape(10.dp),
): Modifier {
    if (!visible) return this
    val focused by interaction.collectIsFocusedAsState()
    val ring = if (AppColors.lilacChrome) 5.dp else 3.dp
    val color = if (focused) AppColors.Focus else Color.Transparent
    return this.border(ring, color, shape)
}
