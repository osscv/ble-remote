package com.osscv.bleremote.ui

import android.app.DatePickerDialog
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.TrainingLabels
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.RecordStore
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import com.google.android.material.R as M

/** Noting how a session went: a feeling, labels (also the person's own) and a few words. */
object TrainingLog {

    private val FACES = listOf("😣", "😕", "😐", "🙂", "😍")
    private val NAMES = listOf(R.string.feeling_1, R.string.feeling_2, R.string.feeling_3, R.string.feeling_4, R.string.feeling_5)

    fun face(feeling: Int): String = FACES.getOrNull(feeling - 1).orEmpty()

    /** Five faces in a row; the chosen one stands on a coloured circle. */
    fun faces(row: LinearLayout, chosen: Int, onPick: (Int) -> Unit) {
        row.removeAllViews()
        FACES.forEachIndexed { i, face ->
            val holder = LinearLayout(row.context).apply { gravity = Gravity.CENTER }
            holder.addView(
                TextView(row.context).apply {
                    text = face
                    textSize = 26f
                    gravity = Gravity.CENTER
                    isFocusable = true
                    isSelected = chosen == i + 1
                    contentDescription = context.getString(NAMES[i])
                    if (isSelected) {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(color(androidx.appcompat.R.attr.colorPrimary))
                        }
                    }
                    setOnClickListener { onPick(i + 1) }
                },
                LinearLayout.LayoutParams(row.context.dp(52), row.context.dp(52)),
            )
            row.addView(holder, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** Opens [record] for notes, or a new entry by hand when it is null. */
    fun edit(activity: BaseActivity, record: SessionRecord?, onDone: () -> Unit = {}) {
        val prefs = Prefs(activity)
        val store = RecordStore.get(activity)
        val zone = ZoneId.systemDefault()
        val dialog = BottomSheetDialog(activity)
        var feeling = record?.feeling ?: 0
        val picked = record?.labels.orEmpty().toMutableList()
        var date = LocalDate.now(zone)
        var name: EditText? = null
        var minutes: EditText? = null
        lateinit var note: EditText
        val sheet = activity.column(24) {
            text(context.getString(if (record == null) R.string.log_add else R.string.log_title), M.attr.textAppearanceHeadlineSmall)
            if (record == null) {
                name = field(R.string.log_name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 40, top = 16)
                minutes = field(R.string.log_minutes, InputType.TYPE_CLASS_NUMBER, 3, top = 10)
                lateinit var pick: () -> Unit
                val row = context.column()
                fun render() {
                    row.removeAllViews()
                    val today = LocalDate.now(zone)
                    val other = if (date < today.minusDays(1)) DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date) else context.getString(R.string.log_other_day)
                    row.choice(
                        listOf(context.getString(R.string.today) to 0, context.getString(R.string.yesterday) to 1, other to 2),
                        when (date) { today -> 0; today.minusDays(1) -> 1; else -> 2 },
                    ) { if (it == 2) pick() else { date = today.minusDays(it.toLong()); render() } }
                }
                pick = {
                    DatePickerDialog(activity, { _, y, m, d -> date = LocalDate.of(y, m + 1, d); render() }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
                        datePicker.maxDate = System.currentTimeMillis()
                        setOnCancelListener { render() }
                        show()
                    }
                }
                render()
                add(row, top = 6)
            }
            text(context.getString(R.string.log_feeling), M.attr.textAppearanceTitleSmall, top = 18)
            val row = LinearLayout(context)
            fun render() {
                faces(row, feeling) { feeling = if (feeling == it) 0 else it; render() }
            }
            render()
            add(row, top = 6)
            text(context.getString(R.string.log_labels), M.attr.textAppearanceTitleSmall, top = 16)
            val chips = chips(top = 4)
            fun labels() {
                chips.removeAllViews()
                for (label in TrainingLabels.merge(prefs.recordLabels, picked)) {
                    val chip = LayoutInflater.from(context).inflate(R.layout.item_choice_chip, chips, false) as Chip
                    chip.id = View.generateViewId()
                    chip.text = label
                    chip.isChecked = picked.any { it.equals(label, ignoreCase = true) }
                    chip.setOnCheckedChangeListener { _, on -> picked.removeAll { it.equals(label, ignoreCase = true) }; if (on) picked += label }
                    chip.setOnLongClickListener { remove(activity, prefs, label) { picked.removeAll { it.equals(label, ignoreCase = true) }; labels() }; true }
                    chips.addView(chip)
                }
                val more = LayoutInflater.from(context).inflate(R.layout.item_suggestion_chip, chips, false) as Chip
                more.text = context.getString(R.string.log_new_label)
                more.setChipIconResource(R.drawable.ic_add)
                more.isChipIconVisible = true
                more.setOnClickListener {
                    Dialogs.answer(activity, activity.getString(R.string.log_new_label_title)) { typed ->
                        val label = TrainingLabels.clean(typed) ?: return@answer
                        prefs.recordLabels = TrainingLabels.merge(prefs.recordLabels, listOf(label))
                        if (picked.none { it.equals(label, ignoreCase = true) }) picked += label
                        labels()
                    }
                }
                chips.addView(more)
            }
            labels()
            soft(context.getString(R.string.log_labels_hint), top = 2)
            note = field(R.string.log_note, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 500, top = 14)
            note.setText(record?.note.orEmpty())
            button(context.getString(R.string.save), R.drawable.ic_check, top = 18) {
                val words = note.text.toString().trim()
                if (record != null) {
                    store.update(record.id) { it.copy(feeling = feeling, labels = picked.toList(), note = words) }
                } else {
                    val length = minutes!!.text.toString().toIntOrNull() ?: 0
                    if (length !in 1..600) {
                        minutes!!.error = context.getString(R.string.log_minutes_needed)
                        minutes!!.requestFocus()
                        return@button
                    }
                    store.add(SessionRecord.byHand(UUID.randomUUID().toString(), date, zone, length, name!!.text.toString(), feeling, picked.toList(), words))
                }
                dialog.dismiss()
                onDone()
            }
        }
        dialog.setContentView(NestedScrollView(activity).apply { addView(sheet) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }

    private fun LinearLayout.field(hint: Int, type: Int, length: Int, top: Int): EditText = EditText(context).also {
        it.setBackgroundResource(R.drawable.field)
        it.setTextAppearance(context.style(M.attr.textAppearanceBodyLarge))
        it.setTextColor(color(M.attr.colorOnSurface))
        it.setHintTextColor(color(M.attr.colorOnSurfaceVariant))
        it.setHint(hint)
        it.inputType = type
        it.filters = arrayOf(InputFilter.LengthFilter(length))
        it.minimumHeight = context.dp(52)
        it.setPadding(context.dp(18), context.dp(12), context.dp(18), context.dp(12))
        add(it, top)
    }

    private fun remove(activity: BaseActivity, prefs: Prefs, label: String, onDone: () -> Unit) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.log_remove_label, label))
            .setMessage(R.string.log_remove_label_text)
            .setPositiveButton(R.string.remove) { _, _ ->
                prefs.recordLabels = prefs.recordLabels.filterNot { it.equals(label, ignoreCase = true) }
                onDone()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
