package com.osscv.bleremote.ui

import android.os.Bundle
import android.widget.LinearLayout
import com.osscv.bleremote.R
import com.osscv.bleremote.core.SessionState
import com.google.android.material.appbar.MaterialToolbar

/** A screen with a title, what is playing, a scrolling column and STOP. */
abstract class ScreenActivity(private val titleRes: Int) : BaseActivity() {

    protected val gate = CommandGate(this)
    protected lateinit var content: LinearLayout
    protected lateinit var panel: SessionPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_screen)
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setTitle(titleRes)
            setNavigationOnClickListener { finish() }
        }
        content = findViewById(R.id.screen_content)
        panel = SessionPanel(this, gate, ::onSession)
    }

    protected open fun onSession(state: SessionState) {}

    override fun onUnlocked() {
        panel.refresh()
        render()
    }

    /** Fills [content]; called whenever the screen comes back. */
    protected abstract fun render()
}
