package com.example.bleremote

import android.app.Application
import android.content.Intent
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.example.bleremote.core.Preset
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.SeqStep
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.control.SessionStore
import com.example.bleremote.data.Prefs
import com.example.bleremote.data.ProgramStore
import com.example.bleremote.surfaces.RemoteWidget
import com.example.bleremote.ui.MainActivity
import com.example.bleremote.ui.ProgramEditorActivity
import com.example.bleremote.ui.ScheduleActivity
import com.example.bleremote.ui.SettingsActivity
import com.example.bleremote.ui.TestActivity
import com.google.android.material.button.MaterialButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every screen inflates and shows what it should. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreensTest {

    private lateinit var app: Application
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        prefs = Prefs(app)
        SessionStore.setPhase(SessionPhase.Idle)
    }

    @Test
    fun mainScreen_showsModesAndPrograms() {
        prefs.setModeName(3, "Pulse")
        ProgramStore(app).save(null, ProgramSpec.Ramp("Climb"))
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        val grid = activity.findViewById<GridLayout>(R.id.mode_grid)
        assertEquals(9, grid.childCount)
        assertEquals("Pulse", (grid.getChildAt(2) as MaterialButton).text.toString())
        assertEquals("Mode 1", (grid.getChildAt(0) as MaterialButton).text.toString())
        assertEquals("No limit", activity.findViewById<MaterialButton>(R.id.timer_button).text.toString())

        assertEquals(1, activity.findViewById<LinearLayout>(R.id.program_list).childCount)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.empty_programs).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.intro_card).visibility)

        activity.findViewById<View>(R.id.intro_dismiss).performClick()
        assertTrue(prefs.introDismissed)
    }

    @Test
    fun editor_customStartsWithExampleSteps() {
        val activity = Robolectric.buildActivity(
            ProgramEditorActivity::class.java,
            Intent(app, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_TYPE, "custom"),
        ).setup().get()
        assertEquals(3, activity.findViewById<LinearLayout>(R.id.steps_container).childCount)
        activity.findViewById<View>(R.id.add_step).performClick()
        assertEquals(4, activity.findViewById<LinearLayout>(R.id.steps_container).childCount)
        assertTrue(activity.findViewById<View>(R.id.save_button).isEnabled)

        activity.findViewById<View>(R.id.save_button).performClick()
        val saved = ProgramStore(app).all().single().spec as ProgramSpec.Custom
        assertEquals(4, saved.steps.size)
        assertEquals(SeqStep(1, 120), saved.steps.first())
    }

    @Test
    fun editor_rampAndRandomOpen() {
        for (type in listOf("ramp", "random")) {
            val activity = Robolectric.buildActivity(
                ProgramEditorActivity::class.java,
                Intent(app, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_TYPE, type),
            ).setup().get()
            activity.findViewById<View>(R.id.save_button).performClick()
        }
        val kinds = ProgramStore(app).all().map { it.spec::class }
        assertEquals(listOf(ProgramSpec.Ramp::class, ProgramSpec.RandomMix::class), kinds)
    }

    @Test
    fun editor_loadsAndDeletesExisting() {
        val preset: Preset = ProgramStore(app).save(null, ProgramSpec.RandomMix("Mix", listOf(2, 4)))
        prefs.favourite = com.example.bleremote.core.StartTarget.Program(preset.id)
        val activity = Robolectric.buildActivity(
            ProgramEditorActivity::class.java,
            Intent(app, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, preset.id),
        ).setup().get()
        val toolbar = activity.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
        assertTrue(toolbar.menu.findItem(R.id.action_delete).isVisible)
    }

    @Test
    fun testScreen_opens() {
        val activity = Robolectric.buildActivity(TestActivity::class.java).setup().get()
        assertTrue(activity.findViewById<View>(R.id.level_slider) != null)
        assertTrue(activity.findViewById<View>(R.id.send_ch2) != null)
    }

    @Test
    fun scheduleScreen_opens() {
        val activity = Robolectric.buildActivity(ScheduleActivity::class.java).setup().get()
        assertTrue(activity.findViewById<View>(R.id.schedule_time) != null)
    }

    @Test
    fun settingsScreen_savesDeviceIdAndAutoStop() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val chips = activity.findViewById<com.google.android.material.chip.ChipGroup>(R.id.auto_stop_chips)
        assertEquals(6, chips.childCount) // Off, four presets, Custom…
        chips.getChildAt(0).performClick()
        assertEquals(0, prefs.maxSessionMinutes)

        activity.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.device_id_input)
            .setText("77624D5345")
        assertEquals("77624D5345", prefs.deviceId.hex)
    }

    @Test
    fun appLockWithoutScreenLock_turnsItselfOff() {
        prefs.appLockEnabled = true
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        // Robolectric has no screen lock, so the lock cannot work and is switched off.
        assertFalse(prefs.appLockEnabled)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.mode_grid).visibility)
    }

    @Test
    fun widgetUpdates() {
        RemoteWidget.updateAll(app)
    }

    @Test
    fun liveScreen_opensWithTouchPad() {
        val activity = Robolectric.buildActivity(com.example.bleremote.ui.LiveActivity::class.java).setup().get()
        assertTrue(activity.findViewById<com.example.bleremote.ui.LevelPadView>(R.id.live_pad).interactive)
    }

    @Test
    fun describeScreen_opens() {
        val activity = Robolectric.buildActivity(com.example.bleremote.ui.DescribeActivity::class.java).setup().get()
        assertEquals(5, activity.findViewById<com.google.android.material.chip.ChipGroup>(R.id.example_chips).childCount)
    }

    @Test
    fun mainScreen_listsAndFiltersScenes() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = activity.findViewById<LinearLayout>(R.id.scene_list)
        assertEquals(com.example.bleremote.core.Scenes.all.size, list.childCount)
        val filters = activity.findViewById<com.google.android.material.chip.ChipGroup>(R.id.scene_filters)
        assertEquals(1 + com.example.bleremote.core.SceneCategory.entries.size, filters.childCount)
        filters.getChildAt(1).performClick() // Gentle
        assertEquals(
            com.example.bleremote.core.Scenes.inCategory(com.example.bleremote.core.SceneCategory.GENTLE).size,
            list.childCount,
        )
    }
}
