package com.example.bleremote.ui

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Filter
import com.google.android.material.textfield.MaterialAutoCompleteTextView

/** A Material exposed-dropdown with a fixed list of items and an index-based selection. */
class Dropdown(
    private val view: MaterialAutoCompleteTextView,
    items: List<String>,
    initial: Int = 0,
    private val onSelected: (Int) -> Unit = {},
) {
    var items: List<String> = items
        private set

    var selected: Int = initial.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        private set

    init {
        view.setAdapter(NoFilterAdapter(view.context, items))
        view.setOnItemClickListener { _, _, position, _ ->
            selected = position
            onSelected(position)
        }
        if (items.isNotEmpty()) view.setText(items[selected], false)
    }

    fun select(index: Int) {
        if (index !in items.indices) return
        selected = index
        view.setText(items[index], false)
    }

    /** Shows every item regardless of the current text (ArrayAdapter would filter). */
    private class NoFilterAdapter(context: Context, private val values: List<String>) :
        ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, values) {

        private val noFilter = object : Filter() {
            override fun performFiltering(constraint: CharSequence?) =
                FilterResults().apply {
                    this.values = this@NoFilterAdapter.values
                    count = this@NoFilterAdapter.values.size
                }

            override fun publishResults(constraint: CharSequence?, results: FilterResults?) = notifyDataSetChanged()
        }

        override fun getFilter(): Filter = noFilter
    }
}
