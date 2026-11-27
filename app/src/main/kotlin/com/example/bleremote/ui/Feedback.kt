package com.example.bleremote.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/** A short vibration confirming a tap that sends a command. */
fun View.confirmTap() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        },
    )
}

/** A stronger vibration for STOP. */
fun View.stopTap() {
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}
