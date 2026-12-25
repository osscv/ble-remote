package com.osscv.bleremote

import android.app.Application
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.Preset
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SeqStep
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.surfaces.RemoteWidget
import com.osscv.bleremote.ui.MainActivity
import com.osscv.bleremote.ui.MapActivity
import com.osscv.bleremote.ui.MapView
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
open class ScreensTest {

    protected lateinit var app: Application
    protected lateinit var prefs: Prefs

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        prefs = Prefs(app)
        // Tests never ask a map server on the internet.
        prefs.streets = false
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
        // Another test may have left it open.
        com.osscv.bleremote.security.AppLock.lock()
        // Robolectric's phone has a fingerprint reader unless told otherwise.
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(
            app.getSystemService(android.hardware.biometrics.BiometricManager::class.java),
        ).setCanAuthenticate(false)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        // Without a screen lock the app lock cannot work, so it is switched off and nobody is locked out.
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
            com.osscv.bleremote.ui.LegalActivity::class.java, com.osscv.bleremote.ui.SearchActivity::class.java,
            com.osscv.bleremote.ui.AutopilotActivity::class.java, com.osscv.bleremote.ui.WheelActivity::class.java,
            com.osscv.bleremote.ui.PlannerActivity::class.java, com.osscv.bleremote.ui.ReportActivity::class.java,
            com.osscv.bleremote.ui.FindActivity::class.java, com.osscv.bleremote.ui.MapActivity::class.java, com.osscv.bleremote.ui.WhereActivity::class.java,
            com.osscv.bleremote.ui.DevicesActivity::class.java, com.osscv.bleremote.ui.PointsActivity::class.java,
            com.osscv.bleremote.ui.SkillsActivity::class.java, com.osscv.bleremote.ui.GuardActivity::class.java,
            com.osscv.bleremote.ui.DisguiseActivity::class.java, com.osscv.bleremote.ui.McpActivity::class.java,
            com.osscv.bleremote.ui.ServersActivity::class.java, com.osscv.bleremote.ui.JoinActivity::class.java,
        )
        for (screen in screens) {
            val controller = Robolectric.buildActivity(screen).setup()
            assertTrue(screen.simpleName, descendants(controller.get().window.decorView).any { it.id == R.id.stop_button })
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun everyLegalPaper_isReadable() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        for (paper in com.osscv.bleremote.ui.LegalActivity.Paper.entries) {
            val controller = Robolectric.buildActivity(com.osscv.bleremote.ui.LegalActivity::class.java, android.content.Intent().putExtra("paper", paper.name)).setup()
            assertEquals(context.getString(paper.title), controller.get().findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar).title.toString())
            val shown = descendants(controller.get().window.decorView).filterIsInstance<android.widget.TextView>().joinToString("\n") { it.text }
            val file = if (com.osscv.bleremote.core.Lang.chinese) "zh/${paper.file}" else paper.file
            val last = context.assets.open(file).bufferedReader().use { it.readText() }.trim().lines().last()
            assertTrue(file, last in shown)
        }
    }

    @Test
    fun sheets_open() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        com.osscv.bleremote.ui.DeviceSheet.show(activity, gate(activity)) {}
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

    /** The screen's own one: they can only be made while a screen is being created. */
    private fun gate(activity: MainActivity) =
        MainActivity::class.java.getDeclaredField("gate").apply { isAccessible = true }.get(activity) as com.osscv.bleremote.ui.CommandGate

    /** What search offers must exist: each result opens, and a setting it points at is on that screen. */
    @Test
    fun everySearchResult_leadsSomewhere() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val finder = com.osscv.bleremote.ui.Finder(activity, gate(activity))
        val started = org.robolectric.Shadows.shadowOf(app)
        assertTrue(finder.items.size > 60)
        for (item in finder.items.filter { it.group != com.osscv.bleremote.ui.Finder.Group.OWN }) {
            item.open()
            val intent = started.nextStartedActivity ?: continue // a sheet on this screen
            val title = intent.getStringExtra(com.osscv.bleremote.ui.ScreenActivity.EXTRA_POINT_AT) ?: continue
            @Suppress("UNCHECKED_CAST")
            val screen = Robolectric.buildActivity(Class.forName(intent.component!!.className) as Class<out BaseActivity>, intent).setup()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(title, descendants(screen.get().window.decorView).any { (it as? android.widget.TextView)?.text?.toString() == title })
            screen.pause().stop().destroy()
        }
    }

    protected open val typo = "alrams"

    @Test
    fun search_findsAndOffersMore() {
        val activity = Robolectric.buildActivity(com.osscv.bleremote.ui.SearchActivity::class.java).setup().get()
        val content = activity.findViewById<View>(R.id.screen_content)
        descendants(content).filterIsInstance<android.widget.EditText>().single().setText(typo)
        val texts = descendants(content).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertTrue(app.getString(R.string.alarms) in texts)
        assertTrue(app.getString(R.string.search_ask) in texts)
    }

    @Test
    fun home_showsFirstStepsThenFavourites() {
        val first = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun texts(a: MainActivity) = descendants(a.findViewById(R.id.tab_host)).filterIsInstance<android.widget.TextView>().filter { it.isShown }.map { it.text.toString() }
        assertTrue(app.getString(R.string.steps_title) in texts(first))
        prefs.playOn = com.osscv.bleremote.core.PlayOn.PHONE
        prefs.playedOnce = true
        prefs.stoppedOnce = true
        prefs.favourites = listOf(com.osscv.bleremote.core.StartTarget.Mode(4))
        val later = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertFalse(app.getString(R.string.steps_title) in texts(later))
        assertTrue(prefs.introDismissed)
        assertTrue(app.getString(R.string.favourites_title) in texts(later))
    }

    @Test
    fun player_hasControlsOnlyWhenItCanBeChanged() {
        SessionStore.setPhase(SessionPhase.Active(com.osscv.bleremote.core.Command.mode(3), 0, null))
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val controls = activity.findViewById<View>(R.id.np_controls)
        assertEquals(View.GONE, controls.visibility)
        SessionStore.setTuned(com.osscv.bleremote.core.Tuned(0, false, false, true, true, null))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(View.VISIBLE, controls.visibility)
        com.osscv.bleremote.ui.NowSheet(activity).show()
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing)
        SessionStore.setPhase(SessionPhase.Idle)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertFalse(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing)
    }

    @Test
    fun openingLiveControl_sendsNothing() {
        // It used to start by itself with the last used sensor.
        prefs.liveSource = "tilt"
        Robolectric.buildActivity(LiveActivity::class.java).setup()
        assertTrue(app.remoteController.history.isEmpty())
        assertEquals(SessionPhase.Idle, SessionStore.phase)
    }

    private fun mapIn(activity: MapActivity): MapView {
        val view = descendants(activity.window.decorView).filterIsInstance<MapView>().single()
        view.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1000, 900)
        return view
    }

    @Test
    fun placesAndWays_showTheNumbersAndLearnFromOneTap() {
        val records = com.osscv.bleremote.data.RecordStore.get(app)
        val store = UserStore.get(app)
        val desk = GeoPoint(52.526, 13.41)
        fun add(id: String, day: Long, spot: GeoPoint, kind: String, inside: Boolean?) = records.add(
            com.osscv.bleremote.core.SessionRecord(id, System.currentTimeMillis() - day * 86_400_000, 600, 600, "Slow tide", 3f, 5, feeling = 4, spot = spot, kind = kind, inside = inside),
        )
        for (i in 1L..3L) add("cafe$i", i, GeoPoint(52.513, 13.419), "cafe", true)
        for (i in 1L..2L) add("desk$i", i + 3, desk, "", null)
        try {
            val activity = Robolectric.buildActivity(com.osscv.bleremote.ui.WhereActivity::class.java).setup().get()
            fun texts() = descendants(activity.window.decorView).filterIsInstance<android.widget.TextView>()
            // Numbers are tied to their units with a space that does not break.
            fun shown() = texts().map { it.text.toString().replace('\u00A0', ' ') }
            assertTrue(shown().toString(), app.getString(R.string.where_mostly, com.osscv.bleremote.core.Setting.INDOORS.label, 100) in shown())
            // Whatever it asks about, the first answer offered is taken and kept.
            assertTrue(store.spotLabels.value.isEmpty())
            val labels = com.osscv.bleremote.core.PlaceKind.entries.map { it.label }
            val answer = texts().first { it.isClickable && it.text.toString() in labels }
            answer.performClick()
            assertEquals(answer.text.toString(), store.spotLabels.value.single().place.label)
            assertTrue(shown().toString(), shown().any { app.resources.getQuantityString(R.plurals.where_learned, 1, 1) in it })
            // What was said goes with the locations, the sessions stay.
            store.clear(setOf(com.osscv.bleremote.core.DataKind.LOCATIONS), null, null)
            assertTrue(store.spotLabels.value.isEmpty())
            assertTrue(records.value.any { it.id == "desk1" && it.spot == null })
        } finally {
            store.clear(setOf(com.osscv.bleremote.core.DataKind.RECORDS, com.osscv.bleremote.core.DataKind.LOCATIONS), null, null)
        }
    }

    @Test
    fun map_setsAPlaceByTouch() {
        val home = GeoPoint(52.52, 13.405)
        val store = UserStore.get(app)
        store.savePlace(store.places.value.first { it.id == "home" }.copy(spot = home))
        val activity = Robolectric.buildActivity(MapActivity::class.java).setup().get()
        val map = mapIn(activity)
        map.fit()
        assertEquals("the only place is in the middle, next to the buttons", home.lat, map.look!!.first.lat, 0.0001)
        map.zoomBy(2f)
        assertEquals(16.0, map.look!!.second, 0.01)
        map.onHold(GeoPoint(52.5, 13.3))
        assertTrue("asks which place it is", org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing)
    }

    @Test
    fun map_asksOnlyForWhatIsInView() {
        val picture = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
        val asked = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { socket ->
                    val head = generateSequence(socket.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
                    asked += head[0].split(' ')[1] to head.firstOrNull { it.startsWith("User-Agent: ") }?.substringAfter(": ")
                    socket.getOutputStream().run {
                        write("HTTP/1.1 200 OK\r\nContent-Length: ${picture.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(picture)
                        flush()
                    }
                }
            }
        }
        try {
            val store = UserStore.get(app)
            store.savePlace(store.places.value.first { it.id == "home" }.copy(spot = GeoPoint(52.52, 13.405)))
            prefs.streets = true
            prefs.mapServer = "http://127.0.0.1:${server.localPort}/{z}/{x}/{y}.png"
            val controller = Robolectric.buildActivity(MapActivity::class.java).setup()
            val map = mapIn(controller.get())
            map.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(1000, 900, android.graphics.Bitmap.Config.ARGB_8888)))
            val until = System.currentTimeMillis() + 5_000
            while (asked.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)
            Thread.sleep(500)
            assertTrue("asked for ${asked.size}", asked.size in 1..40)
            assertTrue("named the app, nothing about the person", asked.all { it.second!!.matches(Regex("""BLE-Remote/\S+ \(Android\)""")) })
            assertEquals("each only once", asked.size, asked.map { it.first }.toSet().size)
            controller.pause().stop().destroy()
        } finally {
            server.close()
        }
    }

    protected fun descendants(view: View): List<View> =
        listOf(view) + ((view as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { descendants(g.getChildAt(it)) } } ?: emptyList())
}
