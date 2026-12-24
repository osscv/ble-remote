package com.osscv.bleremote

import android.app.Application
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.osscv.bleremote.core.Preset
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SeqStep
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.surfaces.RemoteWidget
import com.osscv.bleremote.ui.MainActivity
import com.osscv.bleremote.ui.ProgramEditorActivity
import com.osscv.bleremote.ui.AiActivity
import com.osscv.bleremote.ui.AutomaticActivity
import com.osscv.bleremote.ui.BaseActivity
import com.osscv.bleremote.ui.ConnectActivity
import com.osscv.bleremote.ui.GamesActivity
import com.osscv.bleremote.ui.GuideActivity
import com.osscv.bleremote.ui.LiveActivity
import com.osscv.bleremote.ui.VideoActivity
import com.osscv.bleremote.ui.SettingsActivity
import com.osscv.bleremote.ui.TestActivity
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
        prefs.favourite = com.osscv.bleremote.core.StartTarget.Program(preset.id)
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
        val activity = Robolectric.buildActivity(com.osscv.bleremote.ui.LiveActivity::class.java).setup().get()
        assertTrue(activity.findViewById<com.osscv.bleremote.ui.LevelPadView>(R.id.live_pad).interactive)
    }

    @Test
    fun mainScreen_showsModesAndEveryTab() {
        prefs.setModeName(3, "Pulse")
        ProgramStore(app).save(null, ProgramSpec.Ramp("Climb"))
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val grid = activity.findViewById<android.view.ViewGroup>(R.id.mode_grid)
        val buttons = descendants(grid).filterIsInstance<MaterialButton>()
        assertEquals(9, buttons.size)
        assertEquals("Pulse", buttons[2].text.toString())

        val tabs = activity.findViewById<com.osscv.bleremote.ui.TabBar>(R.id.tabs)
        for (id in listOf(R.id.tab_library, R.id.tab_assistant, R.id.tab_activity, R.id.tab_home)) {
            tabs.selectedItemId = id
            assertTrue(activity.findViewById<android.view.ViewGroup>(R.id.tab_host).let { host -> (0 until host.childCount).count { host.getChildAt(it).visibility == View.VISIBLE } } == 1)
        }
    }

    @Test
    fun everyLook_opens() {
        for (look in com.osscv.bleremote.data.Look.entries) {
            prefs.look = look
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            assertTrue(look.name, activity.findViewById<View>(R.id.stop_button).isShown)
            Robolectric.buildActivity(SettingsActivity::class.java).setup()
        }
    }

    @Test
    fun everyScreen_opens() {
        val screens = listOf<Class<out BaseActivity>>(
            LiveActivity::class.java, GuideActivity::class.java, VideoActivity::class.java, GamesActivity::class.java,
            AutomaticActivity::class.java, ConnectActivity::class.java, AiActivity::class.java, SettingsActivity::class.java,
            com.osscv.bleremote.ui.MemoryActivity::class.java, com.osscv.bleremote.ui.UsageActivity::class.java,
            com.osscv.bleremote.ui.DataActivity::class.java, com.osscv.bleremote.ui.WaveActivity::class.java,
            com.osscv.bleremote.ui.LegalActivity::class.java,
        )
        for (screen in screens) {
            val controller = Robolectric.buildActivity(screen).setup()
            assertTrue(screen.simpleName, descendants(controller.get().window.decorView).any { it.id == R.id.stop_button })
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sheets_open() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val gate = com.osscv.bleremote.ui.CommandGate::class.java
        val field = MainActivity::class.java.getDeclaredField("gate").apply { isAccessible = true }
        com.osscv.bleremote.ui.DeviceSheet.show(activity, gate.cast(field.get(activity))!!) {}
        com.osscv.bleremote.ui.ShareSheet.show(activity) {}
        com.osscv.bleremote.ui.Sheets.timer(activity) {}
        com.osscv.bleremote.ui.Sheets.newProgram(activity) {}
        com.osscv.bleremote.ui.PersonaSheet.pick(activity, "") {}
        com.osscv.bleremote.ui.PersonaSheet.edit(activity, null) {}
        com.osscv.bleremote.ui.PlaceSheet.pick(activity) {}
        com.osscv.bleremote.ui.ChatsSheet.show(activity, "", {}, {}, {})
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(org.robolectric.shadows.ShadowDialog.getShownDialogs().size >= 8)
    }

    @Test
    fun openingLiveControl_sendsNothing() {
        // It used to start by itself with the last used sensor.
        prefs.liveSource = "tilt"
        Robolectric.buildActivity(LiveActivity::class.java).setup()
        assertTrue(app.remoteController.history.isEmpty())
        assertEquals(SessionPhase.Idle, SessionStore.phase)
    }

    private fun descendants(view: View): List<View> =
        listOf(view) + ((view as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { descendants(g.getChildAt(it)) } } ?: emptyList())
}
