package com.osscv.bleremote.ui

import android.content.res.ColorStateList
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputLayout
import com.osscv.bleremote.R
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.OwnWheel
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.WheelField
import com.osscv.bleremote.data.Prefs
import java.util.UUID
import com.google.android.material.R as M

/** Making a new wheel, and changing one field of it. */
class WheelSheet(private val activity: BaseActivity) {

    fun create(onDone: (OwnWheel) -> Unit) {
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(activity.getString(R.string.wheel_new), M.attr.textAppearanceHeadlineSmall)
            val name = field(activity.getString(R.string.wheel_name), "", OwnWheel.MAX_NAME)
            val fields = field(activity.getString(R.string.wheel_fields), "", 800, lines = 10)
            soft(activity.getString(R.string.wheel_lines), top = 6)
            text(activity.getString(R.string.wheel_ideas), M.attr.textAppearanceTitleMedium, top = 14)
            suggestions(activity.resources.getStringArray(R.array.wheel_ideas).map { it.substringBefore('|') to it }) { idea ->
                name.setText(idea.substringBefore('|'))
                fields.setText(idea.substringAfter('|').replace(',', '\n'))
            }
            button(activity.getString(R.string.wheel_make), R.drawable.ic_check, top = 18) {
                val list = OwnWheel.fields(fields.text.toString())
                if (list.size < 2) {
                    (fields.parent?.parent as? TextInputLayout)?.error = activity.getString(R.string.wheel_two)
                    return@button
                }
                dialog.dismiss()
                onDone(OwnWheel(UUID.randomUUID().toString(), name.text.toString().ifBlank { activity.getString(R.string.wheel_mine) }, list).tidy())
            }
        }
    }

    fun describe(f: WheelField, out: Boolean): String {
        val names = Prefs(activity).modeNames
        return listOfNotNull(
            activity.getString(R.string.wheel_out).takeIf { out },
            f.program?.name ?: StartTarget.decode(f.target)?.let { Targets.label(activity, it) },
            f.level.takeIf { it > 0 }?.let { activity.getString(R.string.wheel_up_to, names.mode(it)) },
            f.minutes.takeIf { it > 0 }?.let { Durations.short(it * 60) },
            f.weight.takeIf { it > 1 }?.let { activity.getString(R.string.wheel_times, it) },
        ).joinToString(" · ").ifEmpty { activity.getString(R.string.wheel_says) }
    }

    fun field(old: WheelField?, onDone: (WheelField) -> Unit, onDelete: (() -> Unit)? = null) {
        var f = old ?: WheelField("")
        val names = Prefs(activity).modeNames
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(activity.getString(if (old == null) R.string.wheel_add else R.string.wheel_change), M.attr.textAppearanceHeadlineSmall)
            val label = field(activity.getString(R.string.wheel_label), f.label, WheelField.MAX_LABEL)

            card(top = 12, padding = 12) {
                val any = activity.getString(R.string.wheel_nothing)
                lateinit var plays: Row
                plays = row(R.drawable.ic_play, activity.getString(R.string.alarm_plays), f.program?.name ?: StartTarget.decode(f.target)?.let { Targets.label(activity, it) } ?: any) {
                    AlarmSheet.pickTarget(activity, StartTarget.decode(f.target), none = any) { t ->
                        f = f.copy(target = t?.encode(), program = null)
                        plays.subtitle.text = t?.let { Targets.label(activity, it) } ?: any
                        if (label.text.isBlank() && t != null) label.setText(Targets.label(activity, t))
                    }
                }
            }

            text(activity.getString(R.string.wheel_level_limit), M.attr.textAppearanceTitleMedium, top = 14)
            fun level(v: Int) = if (v == 0) activity.getString(R.string.wheel_as_is) else activity.getString(R.string.wheel_up_to, names.mode(v))
            val levelText = soft(level(f.level), top = 2)
            slider(0f, Command.MODE_COUNT.toFloat(), 1f, f.level.toFloat(), activity.getString(R.string.wheel_level_limit)) {
                f = f.copy(level = it.toInt())
                levelText.text = level(f.level)
            }

            text(activity.getString(R.string.wheel_time), M.attr.textAppearanceTitleMedium, top = 8)
            choice((listOf(0, 1, 2, 5, 10, 15, 20, 30) + f.minutes).distinct().sorted().map { (if (it == 0) activity.getString(R.string.wheel_as_is) else Durations.short(it * 60)) to it }, f.minutes) { f = f.copy(minutes = it) }

            text(activity.getString(R.string.wheel_chance), M.attr.textAppearanceTitleMedium, top = 14)
            choice((1..WheelField.MAX_WEIGHT).map { activity.getString(R.string.wheel_times, it) to it }, f.weight) { f = f.copy(weight = it) }

            text(activity.getString(R.string.wheel_color), M.attr.textAppearanceTitleMedium, top = 14)
            val colors = listOf(activity.getString(R.string.wheel_color_auto) to null) + activity.resources.getStringArray(R.array.wheel_colors).mapIndexed { i, n -> n to i }
            val group = choice<Int?>(colors, f.color) { f = f.copy(color = it) }
            for (i in 0 until group.childCount) (group.getChildAt(i) as? Chip)?.let { chip ->
                val hue = WheelView.HUES.getOrNull(i - 1) ?: return@let
                chip.chipIcon = activity.getDrawable(R.drawable.ic_wheel)
                chip.chipIconTint = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(chip.color(M.attr.colorOnPrimary), activity.getColor(hue.ink)),
                )
                chip.isChipIconVisible = true
            }

            val save = context.makeButton(activity.getString(R.string.save), R.drawable.ic_check) {
                val done = f.copy(label = label.text.toString()).tidy()
                if (done.label.isEmpty()) {
                    (label.parent?.parent as? TextInputLayout)?.error = activity.getString(R.string.wheel_label_needed)
                } else {
                    dialog.dismiss()
                    onDone(done)
                }
            }
            if (onDelete == null) buttons(save, top = 18) else buttons(
                context.makeButton(activity.getString(R.string.remove), R.drawable.ic_delete, Kind.OUTLINED) {
                    dialog.dismiss()
                    onDelete()
                },
                save,
                top = 18,
            )
        }
    }
}
