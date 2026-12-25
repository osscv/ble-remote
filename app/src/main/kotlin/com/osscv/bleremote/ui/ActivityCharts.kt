package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as M
import com.osscv.bleremote.R
import com.osscv.bleremote.core.RecordStats
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.core.tr
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** One ring: how much of something is done. */
class Ring(val label: String, val value: String, val fraction: Float, val colour: Int)

/** Rings inside each other, the first one outermost. The numbers are listed next to it. */
class RingsView(context: Context, private val rings: List<Ring>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = context.dp(11).toFloat()
        val step = stroke + context.dp(6)
        paint.strokeWidth = stroke
        for ((i, ring) in rings.withIndex()) {
            val r = minOf(width, height) / 2f - stroke / 2 - i * step
            if (r <= stroke) break
            rect.set(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
            paint.color = ColorUtils.setAlphaComponent(ring.colour, 45)
            canvas.drawArc(rect, 0f, 360f, false, paint)
            if (ring.fraction > 0f) {
                paint.color = ring.colour
                canvas.drawArc(rect, -90f, 360f * ring.fraction.coerceAtMost(1f), false, paint)
            }
        }
    }
}

/** Active minutes for each day of the week, light on the header colour; today is solid. */
class WeekChart(context: Context, private val stats: RecordStats) : View(context) {
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
    }
    private val rect = RectF()

    init {
        contentDescription = DayOfWeek.entries.zip(stats.week).joinToString(comma) { (d, m) ->
            "${d.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${tr("{0} min", m.roundToInt())}"
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val on = color(R.attr.onStage)
        val slot = width / 7f
        val barWidth = minOf(slot * 0.62f, context.dp(34).toFloat())
        val textHeight = label.descent() - label.ascent()
        val top = textHeight + context.dp(6)
        val bottom = height - textHeight - context.dp(8)
        val max = maxOf(stats.week.max(), 1f)
        for ((i, value) in stats.week.withIndex()) {
            val x = slot * (i + 0.5f)
            val today = i == stats.today.ordinal
            val h = if (value <= 0f) context.dp(5).toFloat() else maxOf((bottom - top) * value / max, context.dp(10).toFloat())
            bar.color = ColorUtils.setAlphaComponent(on, if (value <= 0f) 60 else if (today) 255 else 130)
            rect.set(x - barWidth / 2, bottom - h, x + barWidth / 2, bottom)
            val r = minOf(barWidth / 2, h / 2, context.dp(12).toFloat())
            canvas.drawRoundRect(rect, r, r, bar)
            label.color = on
            if (value > 0f) canvas.drawText(if (value < 1f) "<1" else value.roundToInt().toString(), x, bottom - h - context.dp(5), label)
            label.isFakeBoldText = today
            canvas.drawText(DayOfWeek.of(i + 1).getDisplayName(TextStyle.NARROW, Locale.getDefault()), x, height - label.descent(), label)
            label.isFakeBoldText = false
        }
    }
}

/** A month at a glance: days with a session are filled, longer ones stronger. Tapping one picks it. */
class MonthCalendar(context: Context, private val onPick: (LocalDate) -> Unit) : LinearLayout(context) {

    private var month: YearMonth = YearMonth.now()
    private var days: Map<LocalDate, Float> = emptyMap()
    private var today: LocalDate = LocalDate.now()
    private val title = TextView(context).apply { setTextAppearance(context.style(M.attr.textAppearanceTitleMedium)) }
    private val back = arrow(R.drawable.ic_chevron_right, R.string.calendar_previous, flip = true) { show(month.minusMonths(1)) }
    private val forward = arrow(R.drawable.ic_chevron_right, R.string.calendar_next, flip = false) { show(month.plusMonths(1)) }
    private val grid = context.column()

    init {
        orientation = VERTICAL
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(back, LayoutParams(context.dp(48), context.dp(48)))
        top.addView(forward, LayoutParams(context.dp(48), context.dp(48)))
        add(top)
        add(grid, top = 4)
        val legend = LinearLayout(context).apply { gravity = Gravity.CENTER }
        legend.addView(key(color(M.attr.colorPrimaryContainer), context.getString(R.string.calendar_light, LONG)))
        legend.addView(key(color(androidx.appcompat.R.attr.colorPrimary), context.getString(R.string.calendar_full, LONG)))
        add(legend, top = 8)
    }

    fun show(days: Map<LocalDate, Float>, today: LocalDate) {
        this.days = days
        this.today = today
        show(month)
    }

    private fun show(value: YearMonth) {
        month = value
        val locale = Locale.getDefault()
        title.text = DateTimeFormatter.ofPattern(tr("LLLL yyyy"), locale).format(month).replaceFirstChar { it.titlecase(locale) }
        forward.isEnabled = month < YearMonth.from(today)
        forward.imageAlpha = if (forward.isEnabled) 255 else 70
        back.isEnabled = (days.keys.minOrNull() ?: today) < month.atDay(1)
        back.imageAlpha = if (back.isEnabled) 255 else 70
        grid.removeAllViews()
        grid.addView(week { i -> cell(DayOfWeek.of(i + 1).getDisplayName(TextStyle.NARROW, locale), M.attr.textAppearanceLabelMedium, M.attr.colorOnSurfaceVariant).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO } })
        var day = month.atDay(1).with(DayOfWeek.MONDAY)
        while (day <= month.atEndOfMonth()) {
            val first = day
            grid.addView(week { i -> day(first.plusDays(i.toLong())) })
            day = day.plusWeeks(1)
        }
    }

    private fun day(date: LocalDate): View {
        if (YearMonth.from(date) != month) return View(context)
        val minutes = days[date]
        val long = minutes != null && minutes >= LONG
        val view = cell(
            date.dayOfMonth.toString(), M.attr.textAppearanceLabelLarge,
            if (long) M.attr.colorOnPrimary else if (minutes != null) M.attr.colorOnPrimaryContainer else M.attr.colorOnSurface,
        )
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (minutes != null) setColor(color(if (long) androidx.appcompat.R.attr.colorPrimary else M.attr.colorPrimaryContainer))
            if (date == today) setStroke(context.dp(2), context.getColor(R.color.ring_days))
        }
        val name = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).format(date)
        view.contentDescription = context.getString(R.string.calendar_day, name, minutes?.let { "${it.roundToInt().coerceAtLeast(1)} min" } ?: context.getString(R.string.calendar_none))
        if (minutes != null) view.setOnClickListener { onPick(date) }
        return view
    }

    private fun week(item: (Int) -> View) = LinearLayout(context).apply {
        for (i in 0 until 7) {
            val holder = LinearLayout(context).apply { gravity = Gravity.CENTER }
            holder.addView(item(i), LayoutParams(context.dp(38), context.dp(38)))
            addView(holder, LayoutParams(0, context.dp(44), 1f))
        }
    }

    private fun cell(value: String, style: Int, tint: Int) = TextView(context).apply {
        setTextAppearance(context.style(style))
        setTextColor(color(tint))
        text = value
        gravity = Gravity.CENTER
    }

    private fun key(colour: Int, label: String): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(8), 0, context.dp(8), 0)
        addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colour) } }, LayoutParams(context.dp(10), context.dp(10)))
        addView(cell(label, M.attr.textAppearanceLabelMedium, M.attr.colorOnSurfaceVariant), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(6) })
    }

    private fun arrow(icon: Int, name: Int, flip: Boolean, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        setBackgroundResource(context.style(android.R.attr.selectableItemBackgroundBorderless))
        imageTintList = android.content.res.ColorStateList.valueOf(color(M.attr.colorOnSurface))
        contentDescription = context.getString(name)
        if (flip) scaleX = -1f
        setOnClickListener { onClick() }
    }

    private companion object {
        /** Minutes from which a day counts as a longer one. */
        const val LONG = 15
    }
}
