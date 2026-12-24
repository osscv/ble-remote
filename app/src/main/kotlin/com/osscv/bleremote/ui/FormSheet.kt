package com.osscv.bleremote.ui

import android.text.InputFilter
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.R as M

/** A labelled text field, with a microphone unless [voice] is off (addresses, passwords). */
fun LinearLayout.field(label: String, value: String, max: Int, lines: Int = 1, top: Int = 12, voice: Boolean = true): EditText {
    val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
    layout.hint = label
    val input = TextInputEditText(layout.context)
    input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    input.filters = arrayOf(InputFilter.LengthFilter(max))
    if (lines > 1) {
        input.minLines = 2
        input.maxLines = lines
        input.gravity = android.view.Gravity.TOP
    } else {
        input.setSingleLine()
    }
    input.setText(value)
    layout.addView(input)
    if (voice) VoiceInput.attach(layout, input)
    add(layout, top = top)
    return input
}

/** Opens fully, scrolls, and keeps clear of the keyboard. */
fun BottomSheetDialog.show(activity: BaseActivity, block: LinearLayout.() -> Unit) {
    setContentView(NestedScrollView(activity).apply { addView(activity.column(24, block)) })
    behavior.state = BottomSheetBehavior.STATE_EXPANDED
    behavior.skipCollapsed = true
    window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    show()
}
