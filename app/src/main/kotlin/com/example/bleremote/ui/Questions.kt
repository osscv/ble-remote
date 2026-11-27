package com.example.bleremote.ui

import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import com.example.bleremote.R
import com.example.bleremote.core.Ask
import com.example.bleremote.core.AskOption
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

/** Shows a question's answers as chips to tap, plus "Other…" for a typed answer. */
object Questions {

    fun bind(group: ChipGroup, ask: Ask, onPick: (AskOption) -> Unit, onOther: () -> Unit) {
        group.removeAllViews()
        val inflater = LayoutInflater.from(group.context)
        for (option in ask.options) {
            val chip = inflater.inflate(R.layout.item_suggestion_chip, group, false) as Chip
            chip.text = option.label
            chip.setOnClickListener {
                it.confirmTap()
                onPick(option)
            }
            group.addView(chip)
        }
        if (ask.allowOther) {
            val chip = inflater.inflate(R.layout.item_suggestion_chip, group, false) as Chip
            chip.text = group.context.getString(R.string.answer_other)
            chip.chipIcon = ContextCompat.getDrawable(group.context, R.drawable.ic_edit)
            chip.isChipIconVisible = true
            chip.setOnClickListener { onOther() }
            group.addView(chip)
        }
    }

    /** Enables or disables every answer chip (while the guide is thinking). */
    fun setEnabled(group: ChipGroup, enabled: Boolean) {
        for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = enabled
    }
}
