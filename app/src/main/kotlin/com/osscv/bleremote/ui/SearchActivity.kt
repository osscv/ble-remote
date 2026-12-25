package com.osscv.bleremote.ui

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.osscv.bleremote.R
import com.osscv.bleremote.core.RecordFilter
import com.google.android.material.R as M

/** One field that finds every function, setting, scene and program. Empty, it shows all there is. */
class SearchActivity : ScreenActivity(R.string.search_title) {

    private var query = ""
    private lateinit var input: EditText
    private lateinit var list: LinearLayout
    private var finder: Finder? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        query = savedInstanceState?.getString(STATE_QUERY).orEmpty()
        if (savedInstanceState == null) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, query)
    }

    override fun render() {
        content.removeAllViews()
        // Names may have changed while another screen was open.
        finder = Finder(this, gate)
        val layout = TextInputLayout(this, null, M.attr.textInputOutlinedStyle)
        layout.hint = getString(R.string.search_hint)
        layout.setStartIconDrawable(R.drawable.ic_search)
        input = TextInputEditText(layout.context).apply {
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(query)
            setSelection(query.length)
        }
        layout.addView(input)
        VoiceInput.attach(layout, input)
        content.add(layout, top = 4)
        list = column()
        content.add(list)
        input.doAfterTextChanged {
            query = it?.toString().orEmpty()
            results()
        }
        results()
        if (query.isEmpty()) input.requestFocus()
    }

    private fun results() {
        list.removeAllViews()
        val finder = finder ?: return
        if (query.isBlank()) return overview(finder)
        val found = finder.find(query)
        if (found.isNotEmpty()) list.card(top = 14) { found.forEach { entry(finder, it) } }
        list.card(top = 14) {
            if (found.isEmpty()) soft(getString(R.string.search_none), top = 0)
            row(R.drawable.ic_chart, getString(R.string.search_records, query.trim())) { FindActivity.open(context, RecordFilter(text = query.trim())) }
            row(R.drawable.ic_chat, getString(R.string.search_ask), getString(R.string.search_ask_text)) { startActivity(MainActivity.ask(context, query.trim())) }
        }
        list.announceForAccessibility(resources.getQuantityString(R.plurals.search_found, found.size, found.size))
    }

    /** All functions in groups: also a way to see what the app can do. */
    private fun overview(finder: Finder) {
        for (group in Finder.Group.entries.filter { it.title != 0 }) {
            list.header(getString(group.title), top = 18)
            list.card(top = 2) { finder.items.filter { it.group == group }.forEach { entry(finder, it, path = false) } }
        }
    }

    private fun LinearLayout.entry(finder: Finder, item: Finder.Item, path: Boolean = true) {
        val play = item.play?.let { spec ->
            context.iconButton(R.drawable.ic_play, getString(R.string.start_program, item.entry.title)) { finder.play(spec) }
        }
        row(item.icon, item.entry.title, item.entry.path.takeIf { path }, play) { item.open() }
    }

    companion object {
        private const val STATE_QUERY = "query"

        fun open(context: Context) = context.startActivity(android.content.Intent(context, SearchActivity::class.java))
    }
}
