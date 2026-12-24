package com.osscv.bleremote.ui

import android.text.InputFilter
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Manner
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.ShareBundle
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.UserStore
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.UUID
import com.google.android.material.R as M

/** Who one talks to: choosing a character, and making or changing one. */
object PersonaSheet {

    fun pick(activity: BaseActivity, current: String, onPick: (Persona) -> Unit) {
        val store = UserStore.get(activity)
        val prefs = Prefs(activity)
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(context.getString(R.string.persona_title), M.attr.textAppearanceHeadlineSmall)
            soft(context.getString(R.string.persona_text))
            for (persona in store.personas.value) {
                val edit = context.iconButton(R.drawable.ic_edit, context.getString(R.string.persona_edit, persona.name)) {
                    dialog.dismiss()
                    edit(activity, persona, onPick)
                }
                row(
                    if (persona.id == current) R.drawable.ic_check else R.drawable.ic_person,
                    persona.name, describe(persona), edit, top = 6,
                ) {
                    dialog.dismiss()
                    onPick(persona)
                }.subtitle.maxLines = 2
            }
            button(context.getString(R.string.persona_new), R.drawable.ic_add, Kind.TONAL, top = 14) {
                dialog.dismiss()
                edit(activity, null, onPick)
            }
            switchRow(R.drawable.ic_volume, context.getString(R.string.persona_aloud), context.getString(R.string.persona_aloud_text), prefs.guideSpeaks, top = 8) { prefs.guideSpeaks = it }
        }
    }

    fun describe(p: Persona): String = p.about.ifBlank { p.manner.label }

    fun edit(activity: BaseActivity, persona: Persona?, onSaved: (Persona) -> Unit) {
        val store = UserStore.get(activity)
        var draft = persona ?: Persona(UUID.randomUUID().toString(), "")
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(context.getString(if (persona == null) R.string.persona_new else R.string.persona_change), M.attr.textAppearanceHeadlineSmall)
            val name = field(context.getString(R.string.persona_name), draft.name, Persona.MAX_NAME)
            soft(context.getString(R.string.persona_name_text))
            if (persona == null) {
                val ideas = chips(4)
                val names = context.resources.getStringArray(R.array.persona_names).toList().shuffled().take(5)
                Questions.bind(ideas, com.osscv.bleremote.core.Ask("", "", names.map { com.osscv.bleremote.core.AskOption(it) }, allowOther = false), onPick = { name.setText(it.label) }, onOther = {})
            }
            text(context.getString(R.string.persona_manner), M.attr.textAppearanceTitleMedium, top = 14)
            choice(Manner.entries.map { it.label to it }, draft.manner) { draft = draft.copy(manner = it) }
            val about = field(context.getString(R.string.persona_about), draft.about, Persona.MAX_ABOUT, lines = 6)
            soft(context.getString(R.string.persona_about_text))
            text(context.getString(R.string.persona_max), M.attr.textAppearanceTitleMedium, top = 14)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, draft.maxLevel.toFloat(), context.getString(R.string.persona_max)) { draft = draft.copy(maxLevel = it.toInt()) }
            switchRow(R.drawable.ic_auto_awesome, context.getString(R.string.persona_steers), context.getString(R.string.persona_steers_text), draft.steers) { draft = draft.copy(steers = it) }
            soft(context.getString(R.string.persona_limits), top = 6)
            button(context.getString(R.string.save), R.drawable.ic_check, top = 14) {
                if (Persona.cleanName(name.text.toString()) == null) {
                    (name.parent?.parent as? TextInputLayout)?.error = context.getString(R.string.persona_name_missing)
                    return@button
                }
                val done = draft.copy(name = name.text.toString(), about = about.text.toString()).tidy()
                store.savePersona(done)
                dialog.dismiss()
                onSaved(done)
            }
            if (persona != null) {
                buttons(
                    context.makeButton(context.getString(R.string.share), R.drawable.ic_share, Kind.TEXT) {
                        ShareSheet.shareCode(activity, persona.name, ShareBundle(personas = listOf(persona)))
                    },
                    context.makeButton(context.getString(if (persona.builtIn) R.string.reset_name else R.string.delete), R.drawable.ic_delete, Kind.TEXT) {
                        dialog.dismiss()
                        store.deletePersona(persona.id)
                        onSaved(store.persona(persona.id))
                    },
                    top = 4,
                )
            }
        }
    }

    /** A labelled text field with a microphone. */
    fun LinearLayout.field(label: String, value: String, max: Int, lines: Int = 1, top: Int = 12): EditText {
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
        VoiceInput.attach(layout, input)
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
}
