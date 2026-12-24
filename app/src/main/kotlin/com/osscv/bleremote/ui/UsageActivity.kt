package com.osscv.bleremote.ui

import android.text.format.DateUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.AiCall
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.ModelJob
import com.osscv.bleremote.core.UsageSum
import com.osscv.bleremote.data.UserStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.google.android.material.R as M

/** What the AI was used for: which model, when, for what and how fast. */
class UsageActivity : ScreenActivity(R.string.usage_title) {

    private var days = 30

    override fun render() {
        content.removeAllViews()
        val log = UserStore.get(this).usage.value
        if (log.days.isEmpty()) {
            content.card(top = 4) {
                text(getString(R.string.usage_none), M.attr.textAppearanceTitleMedium)
                soft(getString(R.string.usage_none_text))
            }
            return
        }
        val today = LocalDate.now()
        content.choice(listOf(getString(R.string.usage_week) to 7, getString(R.string.usage_month) to 30, getString(R.string.usage_all) to 0), days, top = 0) {
            days = it
            render()
        }
        val totals = log.totals(if (days == 0) null else today.minusDays(days - 1L))
        val shown = if (days == 0) 30 else days
        content.card(top = 8, padding = 20) {
            text(AiCall.count(totals.all.tokens), M.attr.textAppearanceDisplaySmall)
            text(getString(R.string.usage_tokens), M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
            text(describe(totals.all), top = 8)
            soft(getString(R.string.usage_split, AiCall.count(totals.all.tokensIn), AiCall.count(totals.all.tokensOut)))
            val perDay = log.perDay(today, shown)
            val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            val step = if (shown <= 7) 1 else 7
            val line = soft(getString(if (days == 0) R.string.usage_chart_30 else R.string.usage_chart), top = 14)
            add(
                DayBars(
                    context,
                    perDay.map { it.second.toFloat() },
                    perDay.mapIndexed { i, (day, _) -> if ((perDay.size - 1 - i) % step == 0) (if (shown <= 7) day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) else DateTimeFormatter.ofPattern("d MMM").format(day)) else "" },
                    perDay.map { (day, tokens) -> getString(R.string.usage_day, format.format(day), AiCall.count(tokens)) },
                    { AiCall.count(it.toLong()) },
                ) { line.text = it },
                top = 4, height = dp(150),
            )
        }
        content.header(getString(R.string.usage_models), top = 16)
        content.card(top = 2, padding = 12) {
            for (m in totals.models) row(placeIcon(m.place), m.model, "${place(m.place)} · ${AiCall.count(m.sum.tokens)} tokens\n${describe(m.sum)}").subtitle.maxLines = 3
        }
        content.header(getString(R.string.usage_jobs), top = 16)
        content.card(top = 2, padding = 12) {
            for ((job, sum) in totals.jobs) row(R.drawable.ic_auto_awesome, getString(jobName(job)), "${AiCall.count(sum.tokens)} tokens · ${describe(sum)}")
        }
        if (log.recent.isNotEmpty()) {
            content.header(getString(R.string.usage_recent), top = 16)
            content.card(top = 2, padding = 12) {
                for (call in log.recent.take(20)) {
                    val time = DateUtils.getRelativeTimeSpanString(call.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
                    row(0, "${call.model} · ${getString(jobName(call.job))}", "$time · ${call.line()}")
                }
            }
        }
        if (totals.all.estimated) content.soft(getString(R.string.usage_estimated), top = 12)
        content.button(getString(R.string.usage_clear), R.drawable.ic_delete, Kind.TEXT, top = 8) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.usage_clear)
                .setMessage(R.string.usage_clear_text)
                .setPositiveButton(R.string.delete) { _, _ ->
                    UserStore.get(this).clear(setOf(DataKind.USAGE), null, null)
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun describe(sum: UsageSum) =
        resources.getQuantityString(R.plurals.usage_sum, sum.calls, sum.calls, AiCall.seconds(sum.millis), AiCall.speed(sum.speed))

    private fun place(place: AiPlace) = getString(
        when (place) {
            AiPlace.PHONE -> R.string.ai_on_phone
            AiPlace.COMPUTER -> R.string.ai_my_computer
            AiPlace.SERVICE -> R.string.ai_own_key
        },
    )

    private fun placeIcon(place: AiPlace) = when (place) {
        AiPlace.PHONE -> R.drawable.ic_phone
        AiPlace.COMPUTER -> R.drawable.ic_wifi
        AiPlace.SERVICE -> R.drawable.ic_key
    }

    private fun jobName(job: ModelJob) = when (job) {
        ModelJob.UNDERSTAND -> R.string.job_understand
        ModelJob.CREATE -> R.string.job_create
        ModelJob.TALK -> R.string.job_talk
        ModelJob.ANALYSE -> R.string.job_analyse
    }
}
