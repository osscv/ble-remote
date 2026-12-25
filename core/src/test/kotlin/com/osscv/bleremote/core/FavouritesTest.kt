package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class FavouritesTest {

    private val scene = StartTarget.Scene(Scenes.all.first().id)
    private val mode = StartTarget.Mode(4)

    @Test
    fun aSecondTapTakesItAway() {
        val one = Favourites.toggle(emptyList(), scene)
        assertEquals(listOf(scene, mode), Favourites.toggle(one, mode))
        assertEquals(emptyList<StartTarget>(), Favourites.toggle(one, scene))
    }

    @Test
    fun thereIsRoomForTwelve() {
        val full = (1..Favourites.MAX).map { StartTarget.Program("p$it") }
        assertEquals(full, Favourites.toggle(full, mode))
        assertEquals(full.drop(1), Favourites.toggle(full, full.first()))
    }

    @Test
    fun entriesFromAFileAreChecked() {
        val list = listOf(scene.encode(), "scene:none", "mode:77", "nonsense", mode.encode(), mode.encode())
        assertEquals(listOf(scene, mode), Favourites.decode(list))
        assertEquals(listOf(scene, mode), Favourites.decode(Favourites.encode(listOf(scene, mode))))
    }

    @Test
    fun knowsWhatWasPlayed() {
        val own = Preset("a", ProgramSpec.Custom("Evening", listOf(SeqStep(1, 60))))
        val names = ModeNames(mapOf(3 to "Pulse"))
        assertEquals(StartTarget.Program("a"), Favourites.played("evening", names, listOf(own)))
        assertEquals(scene, Favourites.played(Scenes.all.first().title, names, listOf(own)))
        assertEquals(StartTarget.Mode(3), Favourites.played("Pulse", names, listOf(own)))
        assertNull(Favourites.played("Live", names, listOf(own)))
        assertNull(Favourites.played(" ", names, listOf(own)))
    }

    @Test
    fun theNewerListWinsWhenSyncing() {
        val a = UserData(favourites = listOf("mode:1"), favouritesAt = 5)
        val b = UserData(favourites = listOf("mode:2", "mode:3"), favouritesAt = 9)
        assertEquals(b.favourites, UserData.merge(a, b).favourites)
        assertEquals(UserData.merge(a, b).favourites, UserData.merge(b, a).favourites)
        assertEquals(9L, UserData.merge(a, b).favouritesAt)
    }

    @Test
    fun aBackupBringsThemBackToAnEmptyPhone() {
        val backup = UserData(favourites = listOf("mode:1"), favouritesAt = 5)
        val restored = UserData.restore(UserData(favouritesAt = 8), backup, 20)
        assertEquals(listOf("mode:1"), restored.favourites)
    }

    @Test
    fun theyBelongToThePrograms() {
        val data = UserData(favourites = listOf("mode:1", "preset:x"), favouritesAt = 5)
        assertEquals(emptyList<String>(), data.only(setOf(DataKind.CHATS)).favourites)
        assertEquals(data.favourites, data.only(setOf(DataKind.PROGRAMS)).favourites)
        // The programs are gone, a mode is not.
        assertEquals(listOf("mode:1"), data.clear(setOf(DataKind.PROGRAMS), null, null, ZoneOffset.UTC, 9).favourites)
        val day = LocalDate.of(2026, 1, 1)
        assertEquals(data.favourites, data.clear(setOf(DataKind.PROGRAMS), day, day, ZoneOffset.UTC, 9).favourites)
    }
}
