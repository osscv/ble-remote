package com.osscv.bleremote

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** What this device can do. The app also runs on TVs, tablets, Chromebooks and in emulators. */
val Context.isTv: Boolean
    get() = getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

/** Without this it can only play on itself or control another phone. */
val Context.hasBluetooth: Boolean get() = packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

val Context.hasTouch: Boolean
    get() = packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) || packageManager.hasSystemFeature(PackageManager.FEATURE_FAKETOUCH)

val Context.feelsMovement: Boolean get() = packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER)
