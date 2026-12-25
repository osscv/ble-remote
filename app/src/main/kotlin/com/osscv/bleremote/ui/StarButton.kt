package com.osscv.bleremote.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.View
import android.widget.Toast
import androidx.appcompat.widget.AppCompatImageButton
import com.osscv.bleremote.R
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Favourites
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.data.Prefs

/** Puts something among the favourites on Home, or takes it off. */
class StarButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatImageButton(context, attrs) {

    private var target: StartTarget? = null

    /** The colour of the star; by default the main colour. */
    var ink: Int = color(androidx.appcompat.R.attr.colorPrimary)
        set(value) {
            field = value
            render()
        }

    init {
        setBackgroundResource(context.resolve(android.R.attr.selectableItemBackgroundBorderless))
        scaleType = ScaleType.CENTER
        setOnClickListener {
            it.confirmTap()
            target?.let { t -> toggle(context, t) }
            render()
        }
    }

    /** Null hides it: this cannot be a favourite. */
    fun show(target: StartTarget?) {
        this.target = target
        visibility = if (target == null) View.GONE else View.VISIBLE
        render()
    }

    private fun render() {
        val t = target ?: return
        val on = t in Prefs(context).favourites
        setImageResource(if (on) R.drawable.ic_star else R.drawable.ic_star_outline)
        imageTintList = ColorStateList.valueOf(ink)
        isSelected = on
        contentDescription = context.getString(if (on) R.string.favourites_remove else R.string.favourites_add)
        tooltipText = contentDescription
    }

    companion object {
        fun toggle(context: Context, target: StartTarget) {
            val prefs = Prefs(context)
            val before = prefs.favourites
            val after = Favourites.toggle(before, target)
            if (after != before) prefs.favourites = after
            val text = when {
                after.size > before.size -> R.string.favourites_added
                after.size < before.size -> R.string.favourites_removed
                else -> R.string.favourites_full
            }
            Toast.makeText(context, context.getString(text, Targets.label(context, target)), Toast.LENGTH_SHORT).show()
        }
    }
}
