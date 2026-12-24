package com.osscv.bleremote.ui

import android.content.Context
import android.text.InputFilter
import android.view.LayoutInflater
import android.widget.NumberPicker
import android.widget.TextView
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.ModeNames
import com.osscv.bleremote.core.ProgramSpec
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Locale

/** Small dialogs shared by several screens. */
object Dialogs {

    /** Asks for a whole number in [range]. */
    fun number(
        context: Context,
        title: String,
        current: Int,
        range: IntRange,
        suffix: String,
        onDone: (Int) -> Unit,
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_number, null)
        val layout = view.findViewById<TextInputLayout>(R.id.number_layout)
        val input = view.findViewById<TextInputEditText>(R.id.number_input)
        layout.suffixText = suffix
        layout.helperText = context.getString(R.string.range_helper, range.first, range.last)
        input.filters = arrayOf(InputFilter.LengthFilter(range.last.toString().length))
        input.setText(current.coerceIn(range).toString())
        input.selectAll()
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text?.toString()?.toIntOrNull()
                if (value == null || value !in range) {
                    layout.error = context.getString(R.string.range_helper, range.first, range.last)
                } else {
                    onDone(value)
                    dialog.dismiss()
                }
            }
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    /** Asks for a length as minutes and seconds (at least 1 second). */
    fun duration(context: Context, title: String, currentSeconds: Int, maxMinutes: Int, onDone: (Int) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_duration, null)
        val minutes = view.findViewById<NumberPicker>(R.id.minutes_picker)
        val seconds = view.findViewById<NumberPicker>(R.id.seconds_picker)
        minutes.minValue = 0
        minutes.maxValue = maxOf(maxMinutes, currentSeconds / 60)
        minutes.value = currentSeconds / 60
        seconds.minValue = 0
        seconds.maxValue = 59
        seconds.displayedValues = Array(60) { String.format(Locale.ROOT, "%02d", it) }
        seconds.value = currentSeconds % 60
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onDone((minutes.value * 60 + seconds.value).coerceAtLeast(1))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Picks Mode 1..9 (by name) or, if [allowPause], a pause (returned as 0). */
    fun mode(context: Context, names: ModeNames, current: Int, allowPause: Boolean, onDone: (Int) -> Unit) {
        val labels = (1..Command.MODE_COUNT).map { names.mode(it) } +
            if (allowPause) listOf(context.getString(R.string.pause_choice)) else emptyList()
        val checked = if (current == 0) Command.MODE_COUNT else current - 1
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.choose_mode)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                onDone(if (which == Command.MODE_COUNT) 0 else which + 1)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Renames one mode; an empty name restores the default. */
    fun renameMode(context: Context, number: Int, current: String, onDone: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_number, null)
        val layout = view.findViewById<TextInputLayout>(R.id.number_layout)
        val input = view.findViewById<TextInputEditText>(R.id.number_input)
        layout.hint = context.getString(R.string.mode_name_hint)
        layout.placeholderText = context.getString(R.string.mode_label, number)
        layout.helperText = context.getString(R.string.mode_name_helper)
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.filters = arrayOf(InputFilter.LengthFilter(ModeNames.MAX_LENGTH))
        input.setText(current)
        input.setSelection(current.length)
        VoiceInput.attach(layout, input)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.rename_mode_title, number))
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ -> onDone(input.text?.toString().orEmpty()) }
            .setNeutralButton(R.string.reset_name) { _, _ -> onDone("") }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { input.requestFocus() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    /** Asks for the six digits another phone shows. */
    fun pin(context: Context, title: String, action: String, onDone: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_number, null)
        val input = view.findViewById<TextInputEditText>(R.id.number_input)
        view.findViewById<TextInputLayout>(R.id.number_layout).hint = context.getString(R.string.connect_pin)
        input.filters = arrayOf(InputFilter.LengthFilter(6))
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(action) { _, _ -> onDone(input.text?.toString().orEmpty()) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { input.requestFocus() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    fun message(context: Context, title: String, text: String) {
        MaterialAlertDialogBuilder(context).setTitle(title).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    /** Asks for a line of text. */
    fun text(context: Context, title: String, current: String, hint: String, max: Int = ProgramSpec.MAX_NAME, onDone: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_number, null)
        val layout = view.findViewById<TextInputLayout>(R.id.number_layout)
        val input = view.findViewById<TextInputEditText>(R.id.number_input)
        layout.hint = hint
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.filters = arrayOf(InputFilter.LengthFilter(max))
        input.setText(current)
        input.selectAll()
        VoiceInput.attach(layout, input)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ -> onDone(input.text?.toString()?.trim().orEmpty()) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { input.requestFocus() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    /** Asks for a typed answer to [question] (the "Other…" choice). */
    fun answer(context: Context, question: String, onDone: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_number, null)
        val layout = view.findViewById<TextInputLayout>(R.id.number_layout)
        val input = view.findViewById<TextInputEditText>(R.id.number_input)
        layout.hint = context.getString(R.string.answer_hint)
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.filters = arrayOf(InputFilter.LengthFilter(MAX_ANSWER))
        input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
        VoiceInput.attach(layout, input)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(question)
            .setView(view)
            .setPositiveButton(R.string.send) { _, _ ->
                input.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(onDone)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        input.setOnEditorActionListener { _, _, _ ->
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            true
        }
        dialog.setOnShowListener { input.requestFocus() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    /** A larger box for pasting a shared code. */
    fun paste(context: Context, title: String, onDone: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_number, null)
        val layout = view.findViewById<TextInputLayout>(R.id.number_layout)
        val input = view.findViewById<TextInputEditText>(R.id.number_input)
        layout.hint = context.getString(R.string.import_code_hint)
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.maxLines = 6
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(R.string.import_open) { _, _ -> onDone(input.text?.toString().orEmpty()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private const val MAX_ANSWER = 120

    /** "2:05" style for step lengths. */
    fun clock(seconds: Int): String = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)

    /** Sets a TextView's text, hiding it when there is nothing to show. */
    fun TextView.setTextOrHide(text: CharSequence?) {
        this.text = text
        visibility = if (text.isNullOrEmpty()) android.view.View.GONE else android.view.View.VISIBLE
    }
}
