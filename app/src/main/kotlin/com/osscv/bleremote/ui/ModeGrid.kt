package com.osscv.bleremote.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.widget.GridLayout
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.ModeNames
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/** The 3×3 grid of mode buttons. The active mode is filled and marked with an icon. */
class ModeGrid(
    private val grid: GridLayout,
    private val onTap: (Int) -> Unit,
    private val onLongPress: (Int) -> Unit,
) {
    private val buttons = mutableListOf<MaterialButton>()
    private var active: Int? = -1

    init {
        val res = grid.resources
        val height = res.getDimensionPixelSize(R.dimen.mode_button_height)
        val margin = res.getDimensionPixelSize(R.dimen.mode_button_margin)
        val inflater = LayoutInflater.from(grid.context)
        for (n in 1..Command.MODE_COUNT) {
            val button = inflater.inflate(R.layout.item_mode_button, grid, false) as MaterialButton
            button.setOnClickListener {
                it.confirmTap()
                onTap(n)
            }
            button.setOnLongClickListener {
                onLongPress(n)
                true
            }
            val params = GridLayout.LayoutParams(
                GridLayout.spec((n - 1) / 3, 1f),
                GridLayout.spec((n - 1) % 3, 1f),
            ).apply {
                width = 0
                this.height = height
                setMargins(margin, margin, margin, margin)
            }
            grid.addView(button, params)
            buttons += button
        }
        setActive(null)
    }

    fun setNames(names: ModeNames) {
        buttons.forEachIndexed { i, b ->
            b.text = names.mode(i + 1)
            b.contentDescription = grid.context.getString(R.string.mode_button_description, names.mode(i + 1))
        }
    }

    /** Modes above [max] cannot be used. */
    fun limit(max: Int) = buttons.forEachIndexed { i, b ->
        b.isEnabled = i < max
        b.alpha = if (b.isEnabled) 1f else 0.4f
    }

    /** Highlights [mode] (1..9), or nothing when null. */
    fun setActive(mode: Int?) {
        if (mode == active) return
        active = mode
        buttons.forEachIndexed { i, b -> style(b, mode == i + 1) }
    }

    /** Stronger modes are deeper in colour, so the grid reads from gentle to strong at a glance. */
    private fun style(button: MaterialButton, isActive: Boolean) {
        val mode = buttons.indexOf(button) + 1
        val primary = MaterialColors.getColor(button, androidx.appcompat.R.attr.colorPrimary)
        val bg = if (isActive) {
            primary
        } else {
            val base = MaterialColors.getColor(button, com.google.android.material.R.attr.colorSurfaceContainerHigh)
            ColorUtils.blendARGB(base, primary, 0.04f * (mode - 1))
        }
        val fg = if (isActive) com.google.android.material.R.attr.colorOnPrimary else com.google.android.material.R.attr.colorOnSurface
        val fgColor = MaterialColors.getColor(button, fg)
        button.backgroundTintList = ColorStateList.valueOf(bg)
        button.setTextColor(fgColor)
        button.icon = if (isActive) AppCompatResources.getDrawable(button.context, R.drawable.ic_stat_remote) else null
        // With large text there is no room next to the name.
        button.iconGravity = if (button.resources.configuration.fontScale > 1.1f) MaterialButton.ICON_GRAVITY_TEXT_TOP else MaterialButton.ICON_GRAVITY_TEXT_START
        button.iconTint = ColorStateList.valueOf(fgColor)
        button.isSelected = isActive
    }
}
