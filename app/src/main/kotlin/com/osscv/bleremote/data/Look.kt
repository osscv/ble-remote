package com.osscv.bleremote.data

import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import com.osscv.bleremote.R

/** The app's colours. Dark mode has its own version of each. */
enum class Look(@StyleRes val overlay: Int?) {
    VIOLET(null),
    INK(R.style.Look_Ink),
    /** From the wallpaper, Android 12 and later. */
    WALLPAPER(R.style.Look_Wallpaper),
}

enum class Brightness(val mode: Int) {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES),
}
