package com.osscv.bleremote.ui

import android.content.Intent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.osscv.bleremote.R
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import java.time.LocalTime

/** The top of the main screen: where you are, settings, and on Home the device it plays on. */
class MainHeader(private val activity: BaseActivity, gate: CommandGate, root: View) {

    private val small: TextView = root.findViewById(R.id.header_small)
    private val title: FitTextView = root.findViewById<FitTextView>(R.id.header_title).apply { least = 0.55f }
    private val pill: View = root.findViewById(R.id.device_pill)
    private val icon: ImageView = root.findViewById(R.id.device_icon)
    private val name: TextView = root.findViewById(R.id.device_title)
    private val detail: TextView = root.findViewById(R.id.device_detail)
    private var tab = R.id.tab_home

    init {
        root.findViewById<View>(R.id.header_settings).setOnClickListener {
            activity.startActivity(Intent(activity, SettingsActivity::class.java))
        }
        root.findViewById<View>(R.id.header_search).setOnClickListener { SearchActivity.open(activity) }
        pill.setOnClickListener { DeviceSheet.show(activity, gate) { refresh() } }
    }

    fun show(tab: Int) {
        this.tab = tab
        val (first, second) = when (tab) {
            R.id.tab_library -> R.string.header_library_small to R.string.header_library
            R.id.tab_assistant -> R.string.header_assistant_small to R.string.header_assistant
            R.id.tab_activity -> R.string.header_activity_small to R.string.header_activity
            else -> greeting() to R.string.header_home
        }
        small.setText(first)
        title.setText(second)
        refresh()
    }

    fun refresh() {
        // On a small phone the player takes this place, so that the modes stay in reach.
        val taken = activity.isShort && SessionStore.phase !is SessionPhase.Idle
        pill.visibility = if (tab == R.id.tab_home && !taken) View.VISIBLE else View.GONE
        val status = DeviceSheet.status(activity)
        icon.setImageResource(status.icon)
        name.text = status.title
        detail.text = status.detail
        pill.contentDescription = "${status.title}. ${status.detail}"
    }

    private fun greeting(): Int = when (LocalTime.now().hour) {
        in 5..11 -> R.string.greeting_morning
        in 12..17 -> R.string.greeting_afternoon
        else -> R.string.greeting_evening
    }

    /** A connection can come and go while something plays. */
    fun onSession(state: SessionState) {
        if (state.phase !is SessionPhase.Stopping) refresh()
    }
}
