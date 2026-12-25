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

/** A small phone, or large text: not everything fits at the top while something plays. */
val Context.isShort: Boolean get() = resources.configuration.run { screenWidthDp < 720 && screenHeightDp / fontScale < 640 }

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
): TextView = (if (lines == 1) FitTextView(context) else TextView(context)).also { t ->
    t.setTextAppearance(context.resolve(style))
    t.setTextColor(t.color(tint))
    t.text = keepUnits(value)
    if (lines > 0) {
        t.maxLines = lines
        t.ellipsize = TextUtils.TruncateAt.END
    }
    add(t, top)
}

private val UNIT = Regex(
    """(?<=\d) (?=(?:min|h|s|%)(?!\w)|分|小时|秒|次|天|级|条|年|月|日|遍|个)|(?<=\b[Mm]ode|\b[Ll]evel|模式|强度|设备|通道) (?=\d)""",
)

/** "11 min", "Mode 5" and "11 分钟" never break in the middle. */
fun keepUnits(value: CharSequence): CharSequence = if (value is String) value.replace(UNIT, "\u00A0") else value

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
        clipChildren = false
    }
    val label = TextView(context)
    label.setTextAppearance(context.resolve(M.attr.textAppearanceTitleMedium))
    label.text = title
    ViewCompat.setAccessibilityHeading(label, true)
    row.addView(label, LinearLayout.LayoutParams(0, WRAP, 1f))
    var button: MaterialButton? = null
    if (action != null) {
        button = context.makeButton(action, icon, Kind.TEXT, onAction)
        clipChildren = false
        row.addAtEdge(button)
    }
    // At the top of a page the page's own margin is enough.
    add(row, if (childCount == 0) minOf(top, 4) else top)
    return button
}

/** Adds a text or icon button so that its words end where everything else does, not its invisible padding. */
fun LinearLayout.addAtEdge(button: MaterialButton) {
    clipChildren = false
    button.minWidth = 0
    button.minimumWidth = 0
    button.setPaddingRelative(context.dp(12), button.paddingTop, context.dp(12), button.paddingBottom)
    addView(button, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = -context.dp(12) })
}

/** The inside of a card. Rows bring some space of their own, so it leaves less above and below them. */
private class CardBody(context: Context, private val pad: Int) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        setPadding(pad, pad, pad, pad)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val shown = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
        fun space(v: View?) = if (v is RowLayout) (pad - context.dp(8)).coerceAtLeast(0) else pad
        val top = space(shown.firstOrNull())
        val bottom = space(shown.lastOrNull())
        if (paddingTop != top || paddingBottom != bottom) setPadding(pad, top, pad, bottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

private class RowLayout(context: Context) : LinearLayout(context)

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
    addView(CardBody(context, dp(padding)).apply(block))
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

class Row(val root: LinearLayout, val title: TextView, val subtitle: TextView, val icon: ImageView?) {
    /** For a row on a tinted card: ink that goes with it, and a circle that stands out. */
    fun onTint() = apply {
        title.setTextColor(title.color(M.attr.colorOnPrimaryContainer))
        subtitle.setTextColor(title.color(M.attr.colorOnPrimaryContainer))
        icon?.backgroundTintList = ColorStateList.valueOf(title.color(M.attr.colorSurfaceContainerLowest))
    }
}

/** Icon, title, explanation and something on the right (a chevron when it can be tapped). */
fun LinearLayout.row(
    @DrawableRes icon: Int,
    title: CharSequence,
    subtitle: CharSequence? = null,
    trailing: View? = null,
    top: Int = 0,
    onClick: (() -> Unit)? = null,
): Row {
    val root = RowLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(56)
        setPadding(0, context.dp(6), 0, context.dp(6))
    }
    val image = if (icon != 0) context.badge(icon).also { root.addView(it) } else null
    val texts = context.column()
    val t = texts.text(title, M.attr.textAppearanceBodyLarge)
    val s = texts.soft(subtitle ?: "", top = 1)
    s.ellipsize = TextUtils.TruncateAt.END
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

enum class Kind {
    FILLED, TONAL, OUTLINED, TEXT,

    /** Text in the colour of warnings, for what cannot be undone. */
    DELETE,
}

fun Context.makeButton(label: CharSequence, @DrawableRes icon: Int = 0, kind: Kind = Kind.FILLED, onClick: () -> Unit): MaterialButton {
    val style = when (kind) {
        Kind.FILLED -> if (icon != 0) R.attr.buttonFilledIcon else R.attr.buttonFilled
        Kind.TONAL -> if (icon != 0) R.attr.buttonTonalIcon else R.attr.buttonTonal
        Kind.OUTLINED -> if (icon != 0) R.attr.buttonOutlinedIcon else R.attr.buttonOutlined
        Kind.TEXT, Kind.DELETE -> if (icon != 0) R.attr.buttonTextIcon else R.attr.buttonText
    }
    return MaterialButton(this, null, style).apply {
        text = label
        if (icon != 0) {
            setIconResource(icon)
            // Next to the words, also when the button is stretched.
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        if (kind == Kind.DELETE) {
            val red = color(androidx.appcompat.R.attr.colorError)
            setTextColor(red)
            iconTint = ColorStateList.valueOf(red)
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
    // Equally high, also when the words on one of them need two lines.
    val row = LinearLayout(context).apply { isBaselineAligned = false }
    items.forEachIndexed { i, b ->
        b.minimumHeight = context.dp(52)
        row.addView(b, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = context.dp(10) })
    }
    add(row, top)
}

/** Content fades out where it goes on, instead of being cut off by what is below. */
fun <T : View> T.fade(sideways: Boolean = false): T = apply {
    isVerticalFadingEdgeEnabled = !sideways
    isHorizontalFadingEdgeEnabled = sideways
    setFadingEdgeLength(context.dp(if (sideways) 28 else 20))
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
        // Its track starts further in than the texts above and below it.
        (s.layoutParams as LinearLayout.LayoutParams).run {
            marginStart = -context.dp(12)
            marginEnd = -context.dp(12)
        }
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
