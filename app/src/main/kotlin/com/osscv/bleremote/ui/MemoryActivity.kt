package com.osscv.bleremote.ui

import android.text.format.DateUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.ai.AiSetup
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.Memories
import com.osscv.bleremote.core.MemoryKind
import com.osscv.bleremote.core.MemoryNote
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.ui.PersonaSheet.field
import com.osscv.bleremote.ui.PersonaSheet.show
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.UUID
import com.google.android.material.R as M

/** What the AI knows about the person: every note can be changed or deleted, and all of it switched off. */
class MemoryActivity : ScreenActivity(R.string.memory_title) {

    private val store by lazy { UserStore.get(this) }

    override fun render() {
        content.removeAllViews()
        content.card(top = 4, padding = 12) {
            switchRow(R.drawable.ic_star, getString(R.string.memory_on), getString(R.string.memory_on_text), prefs.memoryOn) {
                prefs.memoryOn = it
                render()
            }
            if (prefs.memoryOn) {
                switchRow(R.drawable.ic_wifi, getString(R.string.memory_service), getString(R.string.memory_service_text), prefs.memoryToService) {
                    prefs.memoryToService = it
                    render()
                }
            }
        }
        if (!prefs.memoryOn) return
        if (AiSetup.place(this) == AiPlace.SERVICE) {
            content.soft(getString(if (prefs.memoryToService) R.string.memory_sent else R.string.memory_not_sent, AiSetup.label(this).orEmpty()), top = 8)
        }
        content.button(getString(R.string.memory_add), R.drawable.ic_add, top = 14) { edit(null) }
        val notes = store.memory.value
        if (notes.isEmpty()) content.card(top = 12) { soft(getString(R.string.memory_empty), top = 0) }
        for (kind in listOf(MemoryKind.ABOUT, MemoryKind.LIKE, MemoryKind.DISLIKE)) {
            val some = notes.filter { it.kind == kind }
            if (some.isEmpty()) continue
            content.header(kind.label, top = 16)
            content.card(top = 2, padding = 12) {
                for (note in some) {
                    val time = DateUtils.getRelativeTimeSpanString(note.at, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
                    row(icon(kind), note.text, getString(if (note.byHand) R.string.memory_by_you else R.string.memory_picked_up, time), iconButton(R.drawable.ic_delete, getString(R.string.memory_forget, note.text)) {
                        store.deleteNote(note.id)
                        render()
                    }) { edit(note) }
                }
            }
        }
        val habits = store.habits().sentences()
        content.header(getString(R.string.memory_habits), top = 16)
        content.card(top = 2) {
            if (habits.isEmpty()) soft(getString(R.string.memory_habits_none), top = 0)
            habits.forEachIndexed { i, line -> text(line, top = if (i == 0) 0 else 8) }
            if (habits.isNotEmpty()) soft(getString(R.string.memory_habits_text), top = 8)
        }
    }

    private fun icon(kind: MemoryKind) = when (kind) {
        MemoryKind.LIKE -> R.drawable.ic_star
        MemoryKind.DISLIKE -> R.drawable.ic_close
        MemoryKind.ABOUT -> R.drawable.ic_person
    }

    private fun edit(note: MemoryNote?) {
        var kind = note?.kind ?: MemoryKind.LIKE
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(if (note == null) R.string.memory_add else R.string.memory_change), M.attr.textAppearanceHeadlineSmall)
            choice(MemoryKind.entries.map { it.label to it }, kind) { kind = it }
            val input = field(getString(R.string.memory_what), note?.text.orEmpty(), Memories.MAX_TEXT, lines = 3)
            button(getString(R.string.save), R.drawable.ic_check, top = 14) {
                val words = input.text.toString().trim()
                if (words.isNotEmpty()) store.saveNote(MemoryNote(note?.id ?: UUID.randomUUID().toString(), kind, words, System.currentTimeMillis(), byHand = true))
                dialog.dismiss()
                render()
            }
        }
    }
}
