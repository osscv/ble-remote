package com.osscv.bleremote

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.osscv.bleremote.core.Lang
import com.osscv.bleremote.core.Language
import com.osscv.bleremote.data.AppLanguage
import com.osscv.bleremote.ui.MainActivity
import com.osscv.bleremote.ui.SettingsActivity
import com.osscv.bleremote.ui.StopButton
import com.osscv.bleremote.ui.TabBar
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Everything [ScreensTest] checks, on a phone set to Simplified Chinese. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN")
class ChineseScreensTest : ScreensTest() {

    override val typo = "闹钟"

    @Test
    fun everyTab_isInChinese() {
        assertEquals(Language.CHINESE, Lang.current)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val modes = descendants(activity.findViewById<ViewGroup>(R.id.mode_grid)).filterIsInstance<MaterialButton>()
        assertEquals("模式 1", modes.first().text.toString().replace('\u00A0', ' '))
        val words = Regex("[A-Za-z]{3,}")
        val han = Regex("[\\u4e00-\\u9fff]")
        // Names stay as they are.
        val names = setOf("Nova")
        val tabs = activity.findViewById<TabBar>(R.id.tabs)
        for (id in listOf(R.id.tab_home, R.id.tab_library, R.id.tab_assistant, R.id.tab_activity)) {
            tabs.selectedItemId = id
            val texts = descendants(activity.window.decorView).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
            assertEquals(emptyList<String>(), texts.filter { words.containsMatchIn(it) && !han.containsMatchIn(it) && it !in names })
        }
    }
}

/** Everything [RunServiceTest] checks, such as that a session ends and STOP stops, on a phone set to Simplified Chinese. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN")
class ChineseRunServiceTest : RunServiceTest() {

    @Test
    fun service_speaksChinese() = assertEquals(Language.CHINESE, Lang.current)
}

/** The language chosen in Settings, on a phone that does not keep it for the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class LanguageChoiceTest {

    private val app get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

    /** The language of the whole test process has to be as before. */
    private val before = java.util.Locale.getDefault()

    @After
    fun restore() {
        AppLanguage.choose(app, AppLanguage.PHONE)
        java.util.Locale.setDefault(before)
    }

    @Test
    fun chosenLanguage_isUsedEverywhereAndCanBeUndone() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        assertFalse(Lang.chinese)
        assertTrue(AppLanguage.choose(controller.get(), AppLanguage.CHINESE))
        assertEquals(AppLanguage.CHINESE, AppLanguage.chosen(app))
        assertTrue(Lang.chinese)
        assertEquals("停止", app.getString(R.string.stop))
        controller.pause().stop().destroy()

        val screen = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        assertEquals("停止", screen.getString(R.string.stop))
        assertTrue(screen.findViewById<View>(R.id.stop_button) is StopButton)

        assertTrue(AppLanguage.choose(screen, AppLanguage.ENGLISH))
        assertFalse(Lang.chinese)
        assertEquals("en", Robolectric.buildActivity(SettingsActivity::class.java).setup().get().getString(R.string.lang))
    }
}
