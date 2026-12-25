package com.osscv.bleremote.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.osscv.bleremote.R
import com.google.android.material.R as M

/** The floating bar with the four places of the app. The current one sits on a light pill. */
class TabBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private class Item(val id: Int, val root: LinearLayout, val icon: ImageView, val label: FitTextView)

    private val items: List<Item>

    /** Called with the id whenever another tab is chosen, by a tap or through [selectedItemId]. */
    var onSelect: (Int) -> Unit = {}

    var selectedItemId: Int = R.id.tab_home
        set(value) {
            if (value == field || items.none { it.id == value }) return
            field = value
            style()
            onSelect(value)
        }

    init {
        setBackgroundResource(R.drawable.nav_bar)
        val pad = context.dp(6)
        setPadding(pad, pad, pad, pad)
        items = listOf(
            item(R.id.tab_home, R.drawable.ic_home, R.string.tab_home),
            item(R.id.tab_library, R.drawable.ic_library, R.string.tab_library),
            item(R.id.tab_assistant, R.drawable.ic_auto_awesome, R.string.tab_assistant),
            item(R.id.tab_activity, R.drawable.ic_chart, R.string.tab_activity),
        )
        style()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        FitTextView.evenOut(items.map { it.label }) { super.onMeasure(widthMeasureSpec, heightMeasureSpec) }

    private fun item(id: Int, icon: Int, name: Int): Item {
        val image = ImageView(context).apply { setImageResource(icon) }
        val label = FitTextView(context).apply {
            least = 0.55f
            setTextAppearance(context.style(M.attr.textAppearanceLabelMedium))
            setText(name)
            gravity = Gravity.CENTER
            setPadding(context.dp(8), 0, context.dp(8), 0)
        }
        val root = LinearLayout(context).apply {
            this.id = id
            orientation = VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            contentDescription = context.getString(name)
            addView(image, LayoutParams(context.dp(22), context.dp(22)))
            addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
            setOnClickListener { selectedItemId = id }
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.extras.putCharSequence("AccessibilityNodeInfo.roleDescription", context.getString(R.string.tab_role))
                    info.isSelected = host.isSelected
                }
            }
        }
        image.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        label.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(root, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        return Item(id, root, image, label)
    }

    private fun style() {
        for (item in items) {
            val on = item.id == selectedItemId
            val tint = color(if (on) R.attr.onNavActive else R.attr.onNav)
            item.root.isSelected = on
            item.root.setBackgroundResource(if (on) R.drawable.nav_active else 0)
            item.icon.imageTintList = ColorStateList.valueOf(tint)
            item.label.setTextColor(tint)
        }
    }
}

/** Two or three choices in one pill. */
class Segments @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private var buttons: List<FitTextView> = emptyList()
    private var onSelect: (Int) -> Unit = {}

    var selected = -1
        private set

    init {
        background = pill(color(M.attr.colorSurfaceContainerHigh))
        val pad = context.dp(4)
        setPadding(pad, pad, pad, pad)
    }

    constructor(context: Context, labels: List<String>, onSelect: (Int) -> Unit) : this(context) {
        show(labels, -1, height = 48, onSelect)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = FitTextView.evenOut(buttons) { super.onMeasure(widthMeasureSpec, heightMeasureSpec) }

    /** Shows [labels] with [chosen] selected; [onSelect] is called for every later change. */
    fun show(labels: List<String>, chosen: Int, height: Int = 40, onSelect: (Int) -> Unit) {
        removeAllViews()
        buttons = labels.mapIndexed { i, label ->
            FitTextView(context).apply {
                setTextAppearance(context.style(M.attr.textAppearanceLabelLarge))
                least = 0.6f
                text = label
                gravity = Gravity.CENTER
                isFocusable = true
                val side = context.dp(6)
                setPadding(side, 0, side, 0)
                setOnClickListener { select(i) }
            }
        }
        buttons.forEach { addView(it, LayoutParams(0, context.dp(height), 1f)) }
        this.onSelect = {}
        selected = -1
        select(chosen)
        this.onSelect = onSelect
    }

    fun select(index: Int) {
        if (index == selected) return
        selected = index
        buttons.forEachIndexed { i, b ->
            val on = i == index
            b.isSelected = on
            b.background = if (on) pill(color(androidx.appcompat.R.attr.colorPrimary)) else null
            b.setTextColor(color(if (on) M.attr.colorOnPrimary else M.attr.colorOnSurfaceVariant))
        }
        onSelect(index)
    }

    private fun pill(colour: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(colour)
        cornerRadius = context.dp(28).toFloat()
    }
}
