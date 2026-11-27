package com.example.bleremote.surfaces

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import com.example.bleremote.ui.MainActivity

/**
 * Invisible activity behind the widget buttons (and the tile's fallback). Being an
 * activity, it may always start the foreground service; it checks permissions first and
 * opens the app when something needs the user's attention.
 */
class ActionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            ACTION_STOP -> if (!RemoteCommands.stop(this)) openApp()
            ACTION_FAVOURITE -> startFavourite()
        }
        finish()
    }

    private fun startFavourite() {
        val controller = remoteController
        when {
            !controller.hasPermission() -> openApp()
            !controller.isBluetoothOn() -> {
                Toast.makeText(this, R.string.bt_off_title, Toast.LENGTH_SHORT).show()
                openApp()
            }
            !RemoteCommands.start(this, Prefs(this).favourite) -> openApp()
        }
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        const val ACTION_STOP = "com.example.bleremote.action.TAP_STOP"
        const val ACTION_FAVOURITE = "com.example.bleremote.action.TAP_FAVOURITE"

        fun intent(context: Context, action: String): Intent =
            Intent(context, ActionActivity::class.java)
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
