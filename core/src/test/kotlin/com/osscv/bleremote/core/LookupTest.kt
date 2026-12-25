package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupTest {

    private val entries = listOf(
        Lookup.Entry("Auto-stop", "Settings", "limit time maximum end timer"),
        Lookup.Entry("Shake to stop", "Settings", "movement"),
        Lookup.Entry("Colours", "Settings", "theme violet black look"),
        Lookup.Entry("Alarms", "Automatic", "wake up clock schedule morning"),
        Lookup.Entry("Join another phone", "Together", "code guest wifi"),
        Lookup.Entry("Slow waves", "Scene", "gentle calm"),
        Lookup.Entry("Café", "Place", ""),
        Lookup.Entry("AI usage", "Assistant", "tokens speed cost"),
    )

    private fun first(query: String) = Lookup.find(entries, query).firstOrNull()?.let { entries[it].title }

    @Test
    fun findsByTitleAndByEverydayWords() {
        assertEquals("Colours", first("colours"))
        assertEquals("Colours", first("theme"))
        assertEquals("Alarms", first("wake up"))
        assertEquals("AI usage", first("tokens"))
    }

    @Test
    fun forgivesTypingMistakes() {
        assertEquals("Alarms", first("alrams"))
        assertEquals("Colours", first("colour"))
        assertEquals("Colours", first("colurs"))
        assertEquals("Alarms", first("scheduel"))
        assertEquals("Slow waves", first("wavse"))
    }

    @Test
    fun answersWhileTyping() {
        assertEquals("Alarms", first("al"))
        assertEquals("Alarms", first("sched"))
        assertEquals("Join another phone", first("joi"))
    }

    @Test
    fun aWholeTitleWins() {
        assertEquals("Auto-stop", first("auto stop"))
        assertEquals("Auto-stop", first("autostop".take(4)))
        assertEquals("Shake to stop", first("shake"))
    }

    @Test
    fun ignoresFillingWordsAndAccents() {
        assertEquals("Colours", first("how do i set the colours"))
        assertEquals("Café", first("cafe"))
        assertEquals("Join another phone", first("Wi-Fi"))
    }

    @Test
    fun everyWordCounts_butHalfIsBetterThanNothing() {
        assertEquals(listOf("Shake to stop"), Lookup.find(entries, "shake stop").map { entries[it].title })
        assertEquals("Alarms", first("alarm zebra"))
        assertEquals(emptyList<Int>(), Lookup.find(entries, "zebra"))
    }

    @Test
    fun guessesOnlyWhenNothingFits() {
        val list = listOf(Lookup.Entry("Draw a wave"), Lookup.Entry("Alarms", words = "wake up"), Lookup.Entry("Programs", words = "save"))
        assertEquals(listOf(0), Lookup.find(list, "wave"))
        assertEquals(listOf(0), Lookup.find(list.take(1), "wavr"))
    }

    @Test
    fun shortWordsMustBeRight() {
        assertTrue(Lookup.find(entries, "xi").isEmpty())
        assertTrue(Lookup.find(entries, "  ").isEmpty())
        assertTrue(Lookup.find(entries, "?!").isEmpty())
    }

    @Test
    fun countsASwapAsOneMistake() {
        assertEquals(1, Lookup.distance("wavse", "waves"))
        assertEquals(1, Lookup.distance("alrm", "alarm"))
        assertEquals(0, Lookup.distance("a", "a"))
        assertEquals(3, Lookup.distance("", "abc"))
    }
}
