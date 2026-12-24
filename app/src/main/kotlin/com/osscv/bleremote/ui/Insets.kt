package com.osscv.bleremote.ui

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.osscv.bleremote.isTv

/**
 * Edge to edge: [frame] keeps its content clear of the status bar and the sides, and each of
 * [toBottom] reaches the lower edge and pads itself there, so its colour runs behind the
 * navigation bar. One listener for all: before Android 11, insets consumed by one child
 * never reach its siblings.
 */
fun applySystemBarInsets(frame: View, toBottom: List<View>, onKeyboard: (Boolean) -> Unit = {}) {
    val bottoms = toBottom.map { it.paddingBottom }
    // TVs may cut off the outer edge of the picture.
    val edge = if (frame.context.isTv) frame.context.dp(24) else 0
    ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime(),
        )
        v.updatePadding(left = bars.left + edge, top = bars.top + edge / 2, right = bars.right + edge)
        toBottom.forEachIndexed { i, view -> view.updatePadding(bottom = bottoms[i] + bars.bottom + edge / 2) }
        onKeyboard(insets.isVisible(WindowInsetsCompat.Type.ime()))
        WindowInsetsCompat.CONSUMED
    }
}
