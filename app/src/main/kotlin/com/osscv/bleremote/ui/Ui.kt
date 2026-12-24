package com.osscv.bleremote.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.osscv.bleremote.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.R as M

/**
 * The app's building blocks, so every screen shares one look: a coloured header, light cards
 * on a rounded sheet, and the same rows, titles and buttons everywhere.
 */
fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun View.color(@AttrRes attr: Int): Int = MaterialColors.getColor(this, attr)

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.column(padding: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    val p = dp(padding)
    setPadding(p, p, p, p)
    block()
}

fun LinearLayout.add(view: View, top: Int = 0, width: Int = MATCH, height: Int = WRAP, weight: Float = 0f) {
    addView(view, LinearLayout.LayoutParams(width, height, weight).apply { topMargin = context.dp(top) })
}

/** Text in one of the theme's styles. */
fun LinearLayout.text(
    value: CharSequence,
    @AttrRes style: Int = M.attr.textAppearanceBodyMedium,
    @AttrRes tint: Int = M.attr.colorOnSurface,
    top: Int = 0,
    lines: Int = 0,
): TextView = TextView(context).also { t ->
    t.setTextAppearance(context.resolve(style))
    t.setTextColor(t.color(tint))
    t.text = value
    if (lines > 0) {
        t.maxLines = lines
        t.ellipsize = TextUtils.TruncateAt.END
    }
    add(t, top)
}

internal fun Context.style(@AttrRes attr: Int): Int = resolve(attr)

fun Context.resolve(@AttrRes attr: Int): Int {
    val out = android.util.TypedValue()
    theme.resolveAttribute(attr, out, true)
    return out.resourceId
}

fun LinearLayout.soft(value: CharSequence, top: Int = 2, lines: Int = 0) =
    text(value, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant, top, lines)

/** A section title with an optional action on the right. */
fun LinearLayout.header(title: CharSequence, action: CharSequence? = null, @DrawableRes icon: Int = 0, top: Int = 22, onAction: () -> Unit = {}): MaterialButton? {
    val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(40)
    }
    val label = TextView(context)
    label.setTextAppearance(context.resolve(M.attr.textAppearanceTitleMedium))
    label.text = title
    ViewCompat.setAccessibilityHeading(label, true)
    row.addView(label, LinearLayout.LayoutParams(0, WRAP, 1f))
    var button: MaterialButton? = null
    if (action != null) {
        button = context.makeButton(action, icon, Kind.TEXT, onAction)
        row.addView(button)
    }
    add(row, top)
    return button
}

/** A light card. [fill] and [onClick] make it a coloured or tappable one. */
fun LinearLayout.card(
    top: Int = 12,
    padding: Int = 16,
    @AttrRes fill: Int = M.attr.colorSurfaceContainerLowest,
    onClick: (() -> Unit)? = null,
    block: LinearLayout.() -> Unit,
): MaterialCardView = context.makeCard(padding, fill, onClick, block).also { add(it, top) }

fun Context.makeCard(
    padding: Int = 16,
    @AttrRes fill: Int = M.attr.colorSurfaceContainerLowest,
    onClick: (() -> Unit)? = null,
    block: LinearLayout.() -> Unit,
): MaterialCardView = MaterialCardView(this).apply {
    radius = dp(24).toFloat()
    cardElevation = 0f
    strokeWidth = 0
    setCardBackgroundColor(color(fill))
    if (onClick != null) {
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }
    addView(column(padding, block))
}

/** A round tinted icon, used at the start of rows and tiles. */
fun Context.badge(@DrawableRes icon: Int, @AttrRes fill: Int = M.attr.colorPrimaryContainer, @AttrRes tint: Int = M.attr.colorOnPrimaryContainer, size: Int = 40): ImageView =
    ImageView(this).apply {
        setImageResource(icon)
        val pad = dp(size) / 4
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(MaterialColors.getColor(this@badge, fill, 0))
        }
        imageTintList = ColorStateList.valueOf(color(tint))
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

class Row(val root: LinearLayout, val title: TextView, val subtitle: TextView, val icon: ImageView?)

/** Icon, title, explanation and something on the right (a chevron when it can be tapped). */
fun LinearLayout.row(
    @DrawableRes icon: Int,
    title: CharSequence,
    subtitle: CharSequence? = null,
    trailing: View? = null,
    top: Int = 0,
    onClick: (() -> Unit)? = null,
): Row {
    val root = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(56)
        setPadding(0, context.dp(6), 0, context.dp(6))
    }
    val image = if (icon != 0) context.badge(icon).also { root.addView(it) } else null
    val texts = context.column()
    val t = texts.text(title, M.attr.textAppearanceBodyLarge)
    val s = texts.soft(subtitle ?: "", top = 1)
    s.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
    root.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = if (icon != 0) context.dp(14) else 0 })
    if (trailing != null) {
        root.addView(trailing, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(12) })
    } else if (onClick != null) {
        root.addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = ColorStateList.valueOf(color(M.attr.colorOutline))
            },
            LinearLayout.LayoutParams(context.dp(20), context.dp(20)).apply { marginStart = context.dp(8) },
        )
    }
    if (onClick != null) {
        root.isClickable = true
        root.isFocusable = true
        root.setBackgroundResource(context.resolve(android.R.attr.selectableItemBackground))
        root.setOnClickListener { onClick() }
    }
    add(root, top)
    return Row(root, t, s, image)
}

/** A row with a switch; tapping anywhere on it toggles. */
fun LinearLayout.switchRow(@DrawableRes icon: Int, title: CharSequence, subtitle: CharSequence?, checked: Boolean, top: Int = 0, onChange: (Boolean) -> Unit): MaterialSwitch {
    val toggle = MaterialSwitch(context)
    toggle.isChecked = checked
    toggle.contentDescription = title
    val row = row(icon, title, subtitle, toggle, top)
    row.root.setOnClickListener { toggle.toggle() }
    toggle.setOnCheckedChangeListener { _, value -> onChange(value) }
    return toggle
}

fun LinearLayout.divider() = add(
    View(context).apply { setBackgroundColor(color(M.attr.colorOutlineVariant)) },
    top = 6, height = context.dp(1).coerceAtLeast(1),
).also { (getChildAt(childCount - 1).layoutParams as LinearLayout.LayoutParams).bottomMargin = context.dp(6) }

enum class Kind { FILLED, TONAL, OUTLINED, TEXT }

fun Context.makeButton(label: CharSequence, @DrawableRes icon: Int = 0, kind: Kind = Kind.FILLED, onClick: () -> Unit): MaterialButton {
    val style = when (kind) {
        Kind.FILLED -> if (icon != 0) R.attr.buttonFilledIcon else R.attr.buttonFilled
        Kind.TONAL -> if (icon != 0) R.attr.buttonTonalIcon else R.attr.buttonTonal
        Kind.OUTLINED -> if (icon != 0) R.attr.buttonOutlinedIcon else R.attr.buttonOutlined
        Kind.TEXT -> if (icon != 0) R.attr.buttonTextIcon else R.attr.buttonText
    }
    return MaterialButton(this, null, style).apply {
        text = label
        if (icon != 0) {
            setIconResource(icon)
            // Next to the words, also when the button is stretched.
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        setOnClickListener { onClick() }
    }
}

/** A round button with only an icon. */
fun Context.iconButton(@DrawableRes icon: Int, label: CharSequence, onClick: () -> Unit): MaterialButton =
    MaterialButton(this, null, M.attr.materialIconButtonStyle).apply {
        setIconResource(icon)
        contentDescription = label
        tooltipText = label
        iconTint = android.content.res.ColorStateList.valueOf(color(androidx.appcompat.R.attr.colorPrimary))
        setOnClickListener { onClick() }
    }

fun LinearLayout.button(label: CharSequence, @DrawableRes icon: Int = 0, kind: Kind = Kind.FILLED, top: Int = 12, onClick: () -> Unit): MaterialButton =
    context.makeButton(label, icon, kind, onClick).also { b ->
        b.minimumHeight = context.dp(52)
        add(b, top)
    }

/** Buttons side by side, sharing the width. */
fun LinearLayout.buttons(vararg items: MaterialButton, top: Int = 12) {
    val row = LinearLayout(context)
    items.forEachIndexed { i, b ->
        b.minimumHeight = context.dp(52)
        row.addView(b, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = context.dp(10) })
    }
    add(row, top)
}

fun LinearLayout.chips(top: Int = 6): ChipGroup = ChipGroup(context).also {
    it.chipSpacingHorizontal = context.dp(8)
    it.chipSpacingVertical = 0
    add(it, top)
}

/** Chips that do something when tapped, without staying selected. */
fun <T> LinearLayout.suggestions(options: List<Pair<String, T>>, top: Int = 6, onPick: (T) -> Unit): ChipGroup {
    val group = chips(top)
    for ((label, value) in options) {
        val chip = LayoutInflater.from(context).inflate(R.layout.item_suggestion_chip, group, false) as Chip
        chip.text = label
        group.addView(chip)
        chip.setOnClickListener { onPick(value) }
    }
    return group
}

/** Single-choice chips. */
fun <T> LinearLayout.choice(options: List<Pair<String, T>>, selected: T, top: Int = 6, onPick: (T) -> Unit): ChipGroup {
    val group = chips(top)
    group.isSingleSelection = true
    group.isSelectionRequired = true
    for ((label, value) in options) {
        val chip = LayoutInflater.from(context).inflate(R.layout.item_choice_chip, group, false) as Chip
        chip.id = View.generateViewId()
        chip.text = label
        group.addView(chip)
        if (value == selected) group.check(chip.id)
        chip.setOnClickListener { onPick(value) }
    }
    return group
}

fun LinearLayout.slider(from: Float, to: Float, step: Float, value: Float, label: String, top: Int = 0, onChange: (Float) -> Unit): Slider =
    Slider(context).also { s ->
        s.valueFrom = from
        s.valueTo = to
        s.stepSize = step
        s.value = (from + Math.round((value - from) / step) * step).coerceIn(from, to)
        s.contentDescription = label
        s.labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
        s.addOnChangeListener { _, v, byUser -> if (byUser) onChange(v) }
        add(s, top)
    }

/** Two tiles per line (three on wide screens), each in its own colour with a ribbon in the corner. */
fun LinearLayout.tiles(vararg items: Tile, top: Int = 8) {
    val across = if (resources.configuration.screenWidthDp >= 900) 3 else 2
    for ((n, pair) in items.toList().chunked(across).withIndex()) {
        val line = LinearLayout(context)
        line.isBaselineAligned = false
        for ((i, tile) in pair.withIndex()) {
            line.addView(tileCard(tile, n * across + i), LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = context.dp(12) })
        }
        repeat(across - pair.size) { line.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = context.dp(12) }) }
        add(line, if (n == 0) top else 12)
    }
}

private fun LinearLayout.tileCard(tile: Tile, index: Int): MaterialCardView {
    val feature = tile.hue == Hue.FEATURE
    val fill = context.getColor(tile.hue.fill)
    val ink = context.getColor(tile.hue.ink)
    val card = MaterialCardView(context).apply {
        radius = context.dp(26).toFloat()
        cardElevation = 0f
        strokeWidth = 0
        setCardBackgroundColor(fill)
        isFocusable = true
        setOnClickListener { tile.onClick() }
        contentDescription = "${tile.title}. ${tile.text}"
    }
    val art = ImageView(context).apply { setImageDrawable(RibbonArt(ink, fill, index)); scaleType = ImageView.ScaleType.FIT_XY }
    card.addView(art, FrameLayout.LayoutParams(context.dp(120), context.dp(84), Gravity.TOP or Gravity.END))
    card.addView(
        context.column(14) {
            val icon = ImageView(context).apply {
                setImageResource(tile.icon)
                val pad = context.dp(11)
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (feature) context.getColor(R.color.on_feature) else color(M.attr.colorSurfaceContainerLowest))
                }
                imageTintList = ColorStateList.valueOf(if (feature) fill else ink)
            }
            add(icon, width = context.dp(44), height = context.dp(44))
            val dark = if (feature) context.getColor(R.color.on_feature) else color(M.attr.colorOnSurface)
            text(tile.title, M.attr.textAppearanceTitleMedium, top = 26, lines = 1).setTextColor(dark)
            text(tile.text, M.attr.textAppearanceBodySmall, top = 2, lines = 2).also {
                it.minLines = 2
                it.setTextColor(ColorUtils.setAlphaComponent(dark, 200))
            }
        },
    )
    return card
}

class Tile(@DrawableRes val icon: Int, val title: String, val text: String, val hue: Hue, val onClick: () -> Unit)
