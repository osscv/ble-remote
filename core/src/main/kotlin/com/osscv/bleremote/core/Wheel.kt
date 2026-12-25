package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** One field of a wheel; a bigger [weight] makes it wider and more likely. */
data class WheelSlice(val label: String, val value: String = label, val weight: Int = 1, val color: Int? = null)

/** A wheel to spin. Every field is as likely as it is wide, and it stops where it says it does. */
class Wheel(slices: List<WheelSlice>) {
    val slices: List<WheelSlice> = slices.take(MAX)
    private val total = this.slices.sumOf { it.weight.coerceAtLeast(1) }

    init {
        require(this.slices.size >= 2) { "a wheel needs at least two fields" }
    }

    /** Start and width of field [index], in degrees clockwise from the top. */
    fun arc(index: Int): Pair<Float, Float> {
        val before = slices.take(index).sumOf { it.weight.coerceAtLeast(1) }
        return before * 360f / total to slices[index].weight.coerceAtLeast(1) * 360f / total
    }

    fun spin(random: Random = Random.Default): Int {
        var left = random.nextInt(total)
        slices.forEachIndexed { i, s ->
            left -= s.weight.coerceAtLeast(1)
            if (left < 0) return i
        }
        return slices.lastIndex
    }

    /** How far to turn from [fromDegrees] so that the pointer at the top ends inside field [index], after some full turns. */
    fun turnTo(index: Int, fromDegrees: Float, random: Random = Random.Default): Float {
        val (start, width) = arc(index)
        // Not on the border, where it would be unclear what won.
        val spot = start + width * (0.15f + random.nextFloat() * 0.7f)
        val rest = ((360f - spot - fromDegrees) % 360f + 360f) % 360f
        return fromDegrees + rest + 360f * (4 + random.nextInt(3))
    }

    /** The field under the pointer when the wheel is turned by [degrees]. */
    fun at(degrees: Float): Int {
        val spot = ((360f - degrees % 360f) % 360f + 360f) % 360f
        return slices.indices.first { i -> arc(i).let { (s, w) -> spot < s + w || i == slices.lastIndex } }
    }

    companion object {
        const val MAX = 16

        fun levels(max: Int) = Wheel((1..max.coerceIn(2, Command.MODE_COUNT)).map { WheelSlice(it.toString()) })
        fun minutes(options: List<Int> = listOf(1, 2, 3, 5, 10, 15)) = Wheel(options.map { WheelSlice(Durations.short(it * 60), it.toString()) })
    }
}

/** One field of a wheel the person made: what it says, how likely it is and what it plays, if anything. */
@Serializable
data class WheelField(
    val label: String,
    /** 1 to [MAX_WEIGHT]; twice the number, twice as likely and twice as wide. */
    val weight: Int = 1,
    /** A [StartTarget] in text form. */
    val target: String? = null,
    /** The program itself, when the wheel came from someone else. */
    val program: ProgramSpec? = null,
    /** The highest level it may use; 0 = as it is designed. */
    val level: Int = 0,
    /** How long it plays; 0 = as it is designed. */
    val minutes: Int = 0,
    /** One of [COLORS] colours, or null for the next in turn. */
    val color: Int? = null,
) {
    /** False for a field that only says something. */
    val plays: Boolean get() = target != null || program != null || level > 0 || minutes > 0

    fun tidy() = copy(
        label = label.filterNot { it.isISOControl() }.trim().take(MAX_LABEL),
        weight = weight.coerceIn(1, MAX_WEIGHT),
        target = target?.takeIf { StartTarget.decode(it) != null },
        program = program?.takeIf { it !is ProgramSpec.Live && it.validate() == null },
        level = level.coerceIn(0, Command.MODE_COUNT),
        minutes = minutes.coerceIn(0, 240),
        color = color?.takeIf { it in 0 until COLORS },
    )

    companion object {
        const val MAX_LABEL = 30
        const val MAX_WEIGHT = 5
        const val COLORS = 6
    }
}

/** A wheel the person made, saved under a name. */
@Serializable
data class OwnWheel(
    val id: String,
    val name: String,
    val fields: List<WheelField> = emptyList(),
    /** What came up is out until the wheel is filled again. */
    val once: Boolean = false,
    /** What came up plays right after the spin. */
    val playNow: Boolean = false,
    /** Fields that already came up, when [once] is on. */
    val out: Set<Int> = emptySet(),
) {
    /** The numbers of the fields still on the wheel. */
    val left: List<Int> get() = fields.indices.filter { !once || it !in out }

    /** The colour of field [index]; it keeps it when others leave the wheel. */
    fun colorOf(index: Int): Int = fields[index].color ?: when {
        // The last field meets the first one.
        index == fields.lastIndex && index > 0 && index % WheelField.COLORS == 0 -> 1 + index % 2
        else -> index % WheelField.COLORS
    }

    /** The wheel to spin, or null when fewer than two fields are left. */
    fun wheel(): Wheel? = left.takeIf { it.size >= 2 }?.let { l -> Wheel(l.map { WheelSlice(fields[it].label, it.toString(), fields[it].weight, colorOf(it)) }) }

    /** After field [index] came up. */
    fun drawn(index: Int): OwnWheel = if (once) copy(out = out + index) else this

    fun refilled() = copy(out = emptySet())

    /** Puts [field] at [index], or adds it when there is none; null takes the field away. The numbers in [out] move along. */
    fun with(index: Int, field: WheelField?): OwnWheel = when {
        field == null -> copy(
            fields = fields.filterIndexed { i, _ -> i != index },
            out = out.filter { it != index }.map { if (it > index) it - 1 else it }.toSet(),
        )
        index in fields.indices -> copy(fields = fields.mapIndexed { i, f -> if (i == index) field else f })
        else -> copy(fields = (fields + field).take(Wheel.MAX))
    }

    fun tidy(): OwnWheel = copy(
        name = name.filterNot { it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { tr("Wheel") },
        fields = fields.map { it.tidy() }.filter { it.label.isNotEmpty() }.take(Wheel.MAX),
        out = out.filter { it in fields.indices }.toSet(),
    )

    companion object {
        const val MAX_NAME = 24
        const val MAX = 20
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; classDiscriminator = "type" }

        fun encode(wheels: List<OwnWheel>): String = json.encodeToString(wheels)
        fun decode(text: String?): List<OwnWheel> =
            text?.let { runCatching { json.decodeFromString<List<OwnWheel>>(it) }.getOrNull() }.orEmpty().map { it.tidy() }.distinctBy { it.id }.take(MAX)

        /** One field per line; "Name x3" makes it three times as likely. */
        fun fields(text: String): List<WheelField> = text.split('\n', ',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            val m = Regex("^(.+?)\\s*[x×*]\\s*([1-5])$").find(line)
            if (m != null) WheelField(m.groupValues[1], m.groupValues[2].toInt()) else WheelField(line)
        }.map { it.tidy() }.take(Wheel.MAX)
    }
}
