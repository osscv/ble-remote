package com.osscv.bleremote.surfaces

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.data.AppLanguage
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.remoteController
import com.osscv.bleremote.ui.MainActivity

/**
 * Invisible activity behind the widget buttons (and the tile's fallback). Being an
 * activity, it may always start the foreground service; it checks permissions first and
 * opens the app when something needs the user's attention.
 */
class ActionActivity : Activity() {

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            ACTION_STOP -> if (!RemoteCommands.stop(this)) openApp()
            ACTION_FAVOURITE -> startFavourite()
            ACTION_PLAN -> startPlan(intent.getIntExtra(EXTRA_ID, 0))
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
            !RemoteCommands.start(this, Prefs(this).favourite, Origin.MODES) -> openApp()
        }
    }

    private fun startPlan(id: Int) {
        getSystemService(android.app.NotificationManager::class.java).cancel(1_000 + id)
        val alarm = Prefs(this).alarms.firstOrNull { it.id == id }
        val program = alarm?.let { a -> StartTarget.decode(a.target)?.let { Targets.resolve(this, it) }?.let { a.program(it, a.label.ifBlank { getString(R.string.alarm_title) }) } }
        if (program == null || !remoteController.hasPermission() || !RemoteCommands.start(this, program, Origin.AUTOMATIC)) openApp()
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        const val ACTION_STOP = "com.osscv.bleremote.action.TAP_STOP"
        const val ACTION_PLAN = "com.osscv.bleremote.action.TAP_PLAN"
        const val EXTRA_ID = "alarm"
        const val ACTION_FAVOURITE = "com.osscv.bleremote.action.TAP_FAVOURITE"

        fun intent(context: Context, action: String): Intent =
            Intent(context, ActionActivity::class.java)
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
