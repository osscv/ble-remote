package com.osscv.bleremote.core

import kotlin.random.Random

/** One field of a wheel; a bigger [weight] makes it wider and more likely. */
data class WheelSlice(val label: String, val value: String = label, val weight: Int = 1)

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

        /** One field per line, as typed; null when there are fewer than two. */
        fun from(text: String): Wheel? = text.lines().map { it.trim().take(30) }.filter { it.isNotEmpty() }.distinct().takeIf { it.size >= 2 }?.let { Wheel(it.map(::WheelSlice)) }
    }
}
