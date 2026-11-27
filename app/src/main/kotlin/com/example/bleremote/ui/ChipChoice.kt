package com.example.bleremote.ui

import android.view.LayoutInflater
import com.example.bleremote.R
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

/**
 * A single-choice row of chips with preset values and an optional "Custom…" chip that
 * asks for any other value. Avoids typing for common choices.
 */
class ChipChoice(
    private val group: ChipGroup,
    private val presets: List<Pair<String, Int>>,
    initial: Int,
    /** Label for a custom value, e.g. "75 min". */
    private val format: (Int) -> String,
    /** Asks for a custom value; call the callback with the result. Null hides "Custom…". */
    private val pickCustom: ((current: Int, done: (Int) -> Unit) -> Unit)? = null,
    private val onChange: (Int) -> Unit = {},
) {
    var value: Int = initial
        private set

    private val chips = mutableListOf<Pair<Chip, Int?>>()
    private var customChip: Chip? = null
    private val customLabel = group.context.getString(R.string.custom)

    init {
        group.removeAllViews()
        group.isSingleSelection = true
        group.isSelectionRequired = true
        for ((label, v) in presets) addChip(label, v)
        if (pickCustom != null) customChip = addChip(customLabel, null)
        show(value)
    }

    var isEnabled: Boolean = true
        set(enabled) {
            field = enabled
            chips.forEach { it.first.isEnabled = enabled }
        }

    fun set(newValue: Int) {
        value = newValue
        show(newValue)
    }

    private fun addChip(label: String, v: Int?): Chip {
        val chip = LayoutInflater.from(group.context).inflate(R.layout.item_choice_chip, group, false) as Chip
        chip.id = android.view.View.generateViewId()
        chip.text = label
        chip.setOnClickListener {
            if (v != null) {
                choose(v)
            } else {
                // Restore the visible selection until a value is actually picked.
                show(value)
                pickCustom?.invoke(value) { picked -> choose(picked) }
            }
        }
        group.addView(chip)
        chips += chip to v
        return chip
    }

    private fun choose(v: Int) {
        val changed = v != value
        value = v
        show(v)
        if (changed) onChange(v)
    }

    private fun show(v: Int) {
        val preset = chips.firstOrNull { it.second == v }?.first
        customChip?.text = if (preset == null) format(v) else customLabel
        (preset ?: customChip)?.let { group.check(it.id) }
    }
}
