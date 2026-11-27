package com.example.bleremote.core

/** Fixed parameters of the advertisement that carries a payload. */
object AdvertisingFormat {
    /** Company ID used for the manufacturer-specific data AD. */
    const val MANUFACTURER_ID = 0x00FF

    /** 16-bit service UUID 0xAE8F in its 128-bit form. */
    const val SERVICE_UUID = "0000ae8f-0000-1000-8000-00805f9b34fb"

    /** How long the STOP packet is advertised before advertising is turned off. */
    const val STOP_DURATION_MS = 3_000L
}
