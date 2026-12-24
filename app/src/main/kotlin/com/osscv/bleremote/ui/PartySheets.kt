package com.osscv.bleremote.ui

import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.osscv.bleremote.R
import com.osscv.bleremote.core.PartyMessage
import com.osscv.bleremote.core.PartyRun
import com.osscv.bleremote.core.QueueLine
import com.osscv.bleremote.data.Prefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.google.android.material.R as M

/** The chat between everyone who is connected; the same on both sides. */
object PartyChatSheet {
    /**
     * [me]: this side's own number. [load] brings what is newer than a message, [send]
     * returns whether it was sent, [stop] is STOP, which stays in reach here too.
     */
    fun show(activity: BaseActivity, me: () -> Int, load: suspend (Int) -> List<PartyMessage>?, send: suspend (String) -> Boolean, stop: () -> Unit) {
        val dialog = BottomSheetDialog(activity)
        var last = 0
        dialog.show(activity) {
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(android.widget.TextView(context).apply {
                setTextAppearance(context.style(M.attr.textAppearanceHeadlineSmall))
                text = context.getString(R.string.party_chat)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(context.makeButton(context.getString(R.string.stop), R.drawable.ic_stop, Kind.TONAL) { stop() })
            add(top)
            val list = context.column()
            list.minimumHeight = context.dp(180)
            val empty = list.soft(context.getString(R.string.party_chat_empty), top = 24)
            add(list, top = 8)
            val input = field(context.getString(R.string.party_message), "", 500)
            input.imeOptions = EditorInfo.IME_ACTION_SEND
            fun sendNow() {
                val text = input.text.toString().trim()
                if (text.isEmpty()) return
                input.setText("")
                activity.lifecycleScope.launch {
                    if (send(text)) load(last)?.let { new -> last = list.fill(new, last, me()) } else if (input.text.isEmpty()) input.setText(text)
                }
            }
            input.setOnEditorActionListener { _, _, _ ->
                sendNow()
                true
            }
            button(context.getString(R.string.party_send), R.drawable.ic_send, top = 8) { sendNow() }
            soft(context.getString(R.string.party_chat_note), top = 8)
            activity.lifecycleScope.launch {
                while (isActive && dialog.isShowing) {
                    load(last)?.let { new ->
                        last = list.fill(new, last, me())
                        if (list.childCount > 1) empty.visibility = android.view.View.GONE
                    }
                    delay(1_000)
                }
            }
        }
    }

    private fun LinearLayout.fill(messages: List<PartyMessage>, last: Int, me: Int): Int {
        messages.filter { it.id > last }.forEach { m ->
            val mine = m.from == me
            val news = m.from == PartyRun.SYSTEM
            if (news) {
                soft(m.text, top = 8).gravity = Gravity.CENTER
                return@forEach
            }
            if (!mine) soft(m.name, top = 8)
            addView(Bubbles.make(context, m.text, mine))
        }
        return maxOf(last, messages.maxOfOrNull { it.id } ?: last)
    }
}

/** Who is in line: names, what they do and how long. Kept up to date without being built again. */
class LineCard(private val parent: LinearLayout, private val onTap: ((QueueLine) -> Unit)? = null, private val onEnd: ((QueueLine) -> Unit)? = null) {
    private val rows = mutableMapOf<Int, Row>()
    private var shown: List<Any> = emptyList()

    fun show(line: List<QueueLine>) {
        val context = parent.context
        val key = line.map { listOf(it.id, it.now, it.mine) }
        if (key != shown) {
            shown = key
            parent.removeAllViews()
            rows.clear()
            if (line.isEmpty()) parent.soft(context.getString(R.string.party_line_empty), top = 0)
            line.forEach { l ->
                val end = onEnd?.takeIf { l.mine }?.let { e -> context.makeButton(context.getString(R.string.party_give_back), kind = Kind.TEXT) { e(l) } }
                val name = if (l.mine) context.getString(R.string.party_you, l.name) else l.name
                rows[l.id] = parent.row(if (l.ai) R.drawable.ic_auto_awesome else if (l.now) R.drawable.ic_play else R.drawable.ic_person, name, l.what, end, onClick = onTap?.let { t -> { t(l) } })
            }
        }
        line.forEach { l ->
            rows[l.id]?.subtitle?.text = context.getString(if (l.now) R.string.party_now else R.string.party_next, l.what, Dialogs.clock(l.seconds))
        }
    }
}

/** An AI character to put in the line. */
object PlayerSheet {
    fun show(activity: BaseActivity, taken: Set<String>, onPick: (com.osscv.bleremote.core.Persona) -> Unit) {
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(context.getString(R.string.party_ai_add), M.attr.textAppearanceHeadlineSmall)
            soft(context.getString(R.string.party_ai_text))
            com.osscv.bleremote.data.UserStore.get(activity).personas.value.filter { it.id !in taken }.forEach { p ->
                row(R.drawable.ic_auto_awesome, p.name, context.getString(R.string.party_ai_plays, p.manner.label, PartyRun.style(p.manner).label, Prefs(activity).modeNames.mode(p.maxLevel))) {
                    dialog.dismiss()
                    onPick(p)
                }
            }
        }
    }
}
