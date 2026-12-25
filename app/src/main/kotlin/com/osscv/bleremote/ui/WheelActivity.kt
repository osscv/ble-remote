package com.osscv.bleremote.ui

import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.OwnWheel
import com.osscv.bleremote.core.ProgramLength
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.ShareBundle
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.Wheel
import com.osscv.bleremote.core.WheelField
import com.osscv.bleremote.core.WheelSlice
import com.osscv.bleremote.core.capped
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.UserStore
import java.util.UUID
import com.google.android.material.R as M

/** Lets chance decide: what plays, how strong, how long, or anything on a wheel the person made. */
class WheelActivity : ScreenActivity(R.string.wheel_title) {

    /** [WHAT], [LEVEL], [TIME] or the id of an own wheel. */
    private var on = WHAT
    private var program: Pair<String, ProgramSpec>? = null
    private var level: Int? = null
    private var minutes: Int? = null
    private lateinit var wheelView: WheelView
    private lateinit var result: LinearLayout
    private var go: MaterialButton? = null
    private val sheet by lazy { WheelSheet(this) }

    private val max get() = UserStore.get(this).place.maxLevel
    private val mine: OwnWheel? get() = prefs.wheels.firstOrNull { it.id == on }

    override fun render() {
        content.removeAllViews()
        val own = prefs.wheels
        if (on !in BUILT_IN && own.none { it.id == on }) on = WHAT
        content.choice(
            listOf(getString(R.string.wheel_what) to WHAT, getString(R.string.wheel_level) to LEVEL, getString(R.string.wheel_time) to TIME) + own.map { it.name to it.id },
            on, top = 0,
        ) {
            on = it
            render()
        }
        val mine = mine
        val wheel = when (on) {
            WHAT -> what()
            LEVEL -> Wheel.levels(max)
            TIME -> Wheel.minutes()
            else -> mine?.wheel()
        }
        go = null
        if (wheel != null) {
            wheelView = WheelView(this)
            wheelView.seconds = prefs.wheelSeconds
            wheelView.wheel = wheel
            wheelView.setOnClickListener { turn() }
            content.add(wheelView, top = 14, height = dp(320))
            go = content.button(getString(R.string.wheel_spin), R.drawable.ic_wheel, top = 14) { turn() }
        }
        result = column()
        content.add(result)
        show(null)
        if (mine != null) edit(mine) else customise(wheel)
    }

    /** Own programs first, then a mix of scenes that changes every time. */
    private fun what(): Wheel {
        val programs = ProgramStore(this).all().take(4).map { WheelSlice(it.spec.name, StartTarget.Program(it.id).encode()) }
        val strength = if (max >= 7) 3 else if (max >= 4) 2 else 1
        val scenes = Scenes.all.filter { it.strength <= strength }.shuffled().take(8 - programs.size).map { WheelSlice(it.title, StartTarget.Scene(it.id).encode()) }
        return Wheel((programs + scenes).shuffled())
    }

    private fun turn() {
        if (wheelView.spinning) return
        go?.isEnabled = false
        val stops = SessionStore.gate.stops
        wheelView.spin { i ->
            go?.isEnabled = true
            val slice = wheelView.wheel.slices[i]
            when (on) {
                WHAT -> StartTarget.decode(slice.value)?.let(::choose)
                LEVEL -> level = slice.value.toInt()
                TIME -> minutes = slice.value.toInt()
                // STOP while it was spinning: then nothing starts by itself.
                else -> mine?.let { drawn(it, slice.value.toInt(), mayPlay = SessionStore.gate.stops == stops) }
            }
            show(slice.label)
        }
    }

    private fun choose(target: StartTarget) {
        program = Targets.resolve(this, target)?.let { Targets.label(this, target) to it }
    }

    private fun drawn(wheel: OwnWheel, index: Int, mayPlay: Boolean) {
        val field = wheel.fields.getOrNull(index) ?: return
        if (wheel.once) save(wheel.drawn(index))
        field.program?.let { program = field.label to it } ?: StartTarget.decode(field.target)?.let(::choose)
        if (field.level > 0) level = field.level
        if (field.minutes > 0) minutes = field.minutes
        if (wheel.playNow && field.plays && mayPlay) play()
    }

    /** What came out, together with what other wheels said before. */
    private fun show(now: String?) {
        result.removeAllViews()
        val wheel = mine
        if (wheel != null && now != null) result.card(top = 14, padding = 20, fill = M.attr.colorPrimaryContainer) {
            text(now, M.attr.textAppearanceHeadlineSmall, M.attr.colorOnPrimaryContainer)
        }
        if (wheel != null && wheel.once && (now != null || wheel.wheel() == null)) result.card(top = 14, padding = 20) {
            text(resources.getQuantityString(R.plurals.wheel_left, wheel.left.size, wheel.left.size), M.attr.textAppearanceTitleMedium)
            button(getString(R.string.wheel_refill), R.drawable.ic_refresh, Kind.TONAL) {
                save(wheel.refilled())
                render()
            }
            // The one that came up leaves the wheel only now, so it can still be seen where it stopped.
            if (now != null && wheel.wheel() != null) button(getString(R.string.wheel_next), R.drawable.ic_wheel, top = 6) { render() }
        }
        if (now != null && wheel?.once == true) go?.isEnabled = false
        val parts = listOfNotNull(
            program?.first ?: level?.let { prefs.modeNames.mode(it) },
            level?.takeIf { program != null }?.let { getString(R.string.wheel_up_to, prefs.modeNames.mode(it)) },
            minutes?.let { Durations.short(it * 60) },
        )
        if (parts.isEmpty()) {
            if (wheel == null) result.soft(getString(R.string.wheel_text), top = 12)
            return
        }
        result.card(top = 14, padding = 20) {
            text(parts.joinToString(" · "), M.attr.textAppearanceTitleLarge)
            soft(getString(R.string.wheel_more))
            buttons(
                makeButton(getString(R.string.wheel_clear), kind = Kind.OUTLINED) {
                    program = null
                    level = null
                    minutes = null
                    show(null)
                },
                makeButton(getString(R.string.play), R.drawable.ic_play) { play() },
                top = 14,
            )
        }
    }

    private fun play() {
        val mode = level?.coerceAtMost(max)
        val chosen = program?.second
        val base = when {
            chosen == null -> ProgramSpec.Timer(Command.mode(mode ?: 3.coerceAtMost(max)).code, minutes ?: prefs.runMinutes, 0)
            mode != null -> chosen.capped(mode)
            else -> chosen
        }
        val done = minutes?.let { if (base is ProgramSpec.Timer) base.copy(runMinutes = it) else ProgramLength.fit(base, it * 60) } ?: base
        gate.run(needsBluetooth = true) { RemoteCommands.start(this, done, Origin.GAME) }
    }

    // --- Making a wheel your own ---

    private fun save(wheel: OwnWheel) {
        val list = prefs.wheels
        prefs.wheels = if (list.any { it.id == wheel.id }) list.map { if (it.id == wheel.id) wheel.tidy() else it } else (listOf(wheel.tidy()) + list).take(OwnWheel.MAX)
    }

    /** Saves the change and shows it on the wheel, without jumping back to the top. */
    private fun change(wheel: OwnWheel) {
        save(wheel)
        render()
    }

    private fun customise(now: Wheel?) {
        content.header(getString(R.string.wheel_own))
        content.card(top = 2) {
            soft(getString(R.string.wheel_own_text), top = 0)
            buttons(
                makeButton(getString(R.string.wheel_copy), R.drawable.ic_edit, Kind.TONAL) { now?.let(::copy) },
                makeButton(getString(R.string.wheel_new), R.drawable.ic_add) { sheet.create(::open) },
                top = 14,
            )
        }
        speed()
    }

    private fun open(wheel: OwnWheel) {
        save(wheel)
        on = wheel.id
        render()
    }

    /** The wheel shown now as an own one, to change it. */
    private fun copy(now: Wheel) = open(
        OwnWheel(
            UUID.randomUUID().toString(),
            getString(R.string.wheel_mine),
            now.slices.map {
                when (on) {
                    LEVEL -> WheelField(prefs.modeNames.mode(it.value.toInt()), level = it.value.toInt())
                    TIME -> WheelField(it.label, minutes = it.value.toInt())
                    else -> WheelField(it.label, target = it.value)
                }
            },
        ),
    )

    private fun edit(wheel: OwnWheel) {
        content.header(getString(R.string.wheel_fields), getString(R.string.wheel_add), R.drawable.ic_add) {
            if (wheel.fields.size >= Wheel.MAX) Dialogs.message(this, wheel.name, getString(R.string.wheel_full, Wheel.MAX))
            else sheet.field(null, { change(wheel.with(wheel.fields.size, it)) })
        }
        content.card(top = 2, padding = 12) {
            if (wheel.fields.size < 2) soft(getString(R.string.wheel_two), top = 0)
            wheel.fields.forEachIndexed { i, f ->
                row(R.drawable.ic_wheel, f.label, sheet.describe(f, i in wheel.out && wheel.once)) {
                    sheet.field(f, { change(wheel.with(i, it)) }, { change(wheel.with(i, null)) })
                }.icon?.let { icon ->
                    val hue = WheelView.HUES[wheel.colorOf(i)]
                    icon.background?.mutate()?.setTint(getColor(hue.fill))
                    icon.imageTintList = android.content.res.ColorStateList.valueOf(getColor(hue.ink))
                }
            }
        }
        content.header(getString(R.string.wheel_how))
        content.card(top = 2, padding = 12) {
            row(R.drawable.ic_edit, getString(R.string.wheel_name), wheel.name) {
                Dialogs.text(this@WheelActivity, getString(R.string.wheel_name), wheel.name, "", OwnWheel.MAX_NAME) { change(wheel.copy(name = it)) }
            }
            switchRow(R.drawable.ic_shuffle, getString(R.string.wheel_once), getString(R.string.wheel_once_text), wheel.once) { change(wheel.copy(once = it, out = emptySet())) }
            switchRow(R.drawable.ic_play, getString(R.string.wheel_now), getString(R.string.wheel_now_text), wheel.playNow) { change(wheel.copy(playNow = it)) }
        }
        speed()
        content.buttons(
            makeButton(getString(R.string.share), R.drawable.ic_share, Kind.TONAL) { share(wheel) },
            makeButton(getString(R.string.wheel_new), R.drawable.ic_add, Kind.TONAL) { sheet.create(::open) },
            top = 16,
        )
        content.button(getString(R.string.wheel_delete), R.drawable.ic_delete, Kind.TEXT, top = 4) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.wheel_delete_ask, wheel.name))
                .setPositiveButton(R.string.delete) { _, _ ->
                    prefs.wheels = prefs.wheels.filter { it.id != wheel.id }
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun speed() {
        content.header(getString(R.string.wheel_speed))
        content.card(top = 2) {
            val value = text(resources.getQuantityString(R.plurals.seconds, prefs.wheelSeconds, prefs.wheelSeconds), M.attr.textAppearanceTitleMedium)
            slider(1f, 10f, 1f, prefs.wheelSeconds.toFloat(), getString(R.string.wheel_speed)) {
                prefs.wheelSeconds = it.toInt()
                value.text = resources.getQuantityString(R.plurals.seconds, it.toInt(), it.toInt())
                if (go != null) wheelView.seconds = it.toInt()
            }
        }
    }

    /** Own programs travel inside the wheel, as the other phone does not have them. */
    private fun share(wheel: OwnWheel) {
        val packed = wheel.refilled().copy(
            fields = wheel.fields.map { f ->
                val t = StartTarget.decode(f.target)
                if (t is StartTarget.Program) f.copy(target = null, program = Targets.resolve(this, t)) else f
            },
        )
        ShareSheet.shareCode(this, wheel.name, ShareBundle(wheels = listOf(packed)))
    }

    override fun onStop() {
        super.onStop()
        if (mine?.once != true) go?.isEnabled = true
    }

    private companion object {
        const val WHAT = "what"
        const val LEVEL = "level"
        const val TIME = "time"
        val BUILT_IN = setOf(WHAT, LEVEL, TIME)
    }
}
