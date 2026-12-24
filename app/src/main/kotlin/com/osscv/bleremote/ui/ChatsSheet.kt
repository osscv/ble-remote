package com.osscv.bleremote.ui

import android.text.format.DateUtils
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Chat
import com.osscv.bleremote.core.Chats
import com.osscv.bleremote.core.ShareBundle
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.ui.PersonaSheet.field
import com.osscv.bleremote.ui.PersonaSheet.show
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as M

/** Earlier chats and guided sessions: open one to go on, rename, share or delete it. */
object ChatsSheet {

    /** [onChanged] is told the id of a chat that was renamed or deleted. */
    fun show(activity: BaseActivity, current: String, onOpen: (Chat) -> Unit, onNew: () -> Unit, onChanged: (String) -> Unit) {
        val store = UserStore.get(activity)
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(context.getString(R.string.chats_title), M.attr.textAppearanceHeadlineSmall)
            button(context.getString(R.string.chats_new), R.drawable.ic_add, Kind.TONAL, top = 12) {
                dialog.dismiss()
                onNew()
            }
            var search: EditText? = null
            if (store.chats.value.size > 5) search = field(context.getString(R.string.chats_search), "", 60)
            val results = context.column()
            add(results, top = 8)
            fun fill() {
                results.removeAllViews()
                val found = Chats.search(store.chats.value, search?.text?.toString().orEmpty())
                if (found.isEmpty()) results.soft(context.getString(if (store.chats.value.isEmpty()) R.string.chats_none else R.string.chats_not_found), top = 12)
                for (chat in found) results.item(activity, chat, chat.id == current, onOpen = {
                    dialog.dismiss()
                    onOpen(chat)
                }, onChanged = {
                    fill()
                    onChanged(chat.id)
                })
            }
            search?.doAfterTextChanged { fill() }
            fill()
        }
    }

    private fun LinearLayout.item(activity: BaseActivity, chat: Chat, open: Boolean, onOpen: () -> Unit, onChanged: () -> Unit) {
        val store = UserStore.get(activity)
        val more = context.iconButton(R.drawable.ic_more_vert, context.getString(R.string.chats_more, chat.title)) {
            val items = arrayOf(activity.getString(R.string.chats_rename), activity.getString(R.string.share), activity.getString(R.string.delete))
            MaterialAlertDialogBuilder(activity).setTitle(chat.title).setItems(items) { _, which ->
                when (which) {
                    0 -> Dialogs.text(activity, activity.getString(R.string.chats_rename), chat.title, activity.getString(R.string.chats_name), 80) { name ->
                        if (name.isNotBlank()) store.saveChat(chat.copy(title = name.trim(), changedAt = System.currentTimeMillis()))
                        onChanged()
                    }
                    1 -> share(activity, chat)
                    else -> {
                        store.deleteChat(chat.id)
                        onChanged()
                    }
                }
            }.show()
        }
        val time = DateUtils.getRelativeTimeSpanString(chat.changedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
        val who = store.persona(chat.persona).name
        row(
            if (open) R.drawable.ic_check else if (chat.guided) R.drawable.ic_auto_awesome else R.drawable.ic_voice,
            chat.title.ifBlank { context.getString(R.string.chats_untitled) },
            "$time · $who\n${chat.preview}", more, top = 6, onClick = onOpen,
        ).subtitle.maxLines = 2
    }

    /** Says plainly what goes along before anything is shared. */
    private fun share(activity: BaseActivity, chat: Chat) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.chats_share_title)
            .setMessage(activity.resources.getQuantityString(R.plurals.chats_share_text, chat.lines.size, chat.lines.size))
            .setPositiveButton(R.string.share) { _, _ ->
                val persona = UserStore.get(activity).persona(chat.persona)
                val clean = chat.copy(lines = chat.lines.map { it.copy(stats = "") })
                ShareSheet.shareFile(activity, ShareBundle(chats = listOf(clean), personas = if (persona.builtIn) emptyList() else listOf(persona)), "chat")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
