package com.osscv.bleremote.ui

import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.animation.doOnEnd
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as M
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
        intent.getStringExtra(EXTRA_POINT_AT)?.let { title ->
            intent.removeExtra(EXTRA_POINT_AT)
            content.post { pointAt(title) }
        }
    }

    /** Scrolls to the row or heading with this title and lights it up for a moment. */
    private fun pointAt(title: String) {
        val label = content.textWith(title) ?: return
        // The whole row or card line, not only its text.
        var target: View = label
        while (target.parent is LinearLayout && target.width < content.width * 0.7f && target.parent !== content) target = target.parent as View
        val scroll = findViewById<NestedScrollView>(R.id.screen_scroll)
        val at = Rect()
        target.getDrawingRect(at)
        scroll.offsetDescendantRectToMyCoords(target, at)
        scroll.smoothScrollTo(0, (at.top - scroll.height / 3).coerceAtLeast(0))
        val light = ColorDrawable(target.color(M.attr.colorPrimaryContainer))
        light.setBounds(0, 0, target.width, target.height)
        target.overlay.add(light)
        ObjectAnimator.ofInt(light, "alpha", 0, 150, 0, 150, 0).apply {
            duration = 2_400
            doOnEnd { target.overlay.remove(light) }
            start()
        }
        label.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun View.textWith(title: String): View? = when {
        this is TextView && text?.toString() == title -> this
        this is ViewGroup -> children.firstNotNullOfOrNull { it.textWith(title) }
        else -> null
    }

    /** Fills [content]; called whenever the screen comes back. */
    protected abstract fun render()

    companion object {
        /** The title of a row to scroll to and light up. */
        const val EXTRA_POINT_AT = "point_at"

        /** Opens [screen] at the row or heading with the text [title]. */
        fun at(context: Context, screen: Class<*>, @StringRes title: Int): Intent = Intent(context, screen).putExtra(EXTRA_POINT_AT, context.getString(title))
    }
}
