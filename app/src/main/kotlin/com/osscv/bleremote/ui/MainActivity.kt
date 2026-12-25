package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osscv.bleremote.R
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.data.RecordStore
import kotlinx.coroutines.launch

/**
 * The app's four places: Home (modes and ways to control), Library (scenes and programs),
 * Assistant (ask for anything) and Activity (records). What is playing stays at the top
 * and STOP at the bottom in all of them.
 */
class MainActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var panel: SessionPanel
    private lateinit var header: MainHeader
    private lateinit var tabs: TabBar
    private lateinit var home: HomeTab
    private lateinit var library: LibraryTab
    private lateinit var assistant: AssistantTab
    private lateinit var records: RecordsTab
    private lateinit var pages: Map<Int, View>
    private var onImported: () -> Unit = {}
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ShareSheet.offer(this, ShareSheet.readFile(this, uri), onImported)
    }

    private val backToHome = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            tabs.selectedItemId = R.id.tab_home
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        header = MainHeader(this, gate, findViewById(android.R.id.content))

        home = HomeTab(this, gate)
        library = LibraryTab(this, gate)
        assistant = AssistantTab(this, gate, savedInstanceState)
        records = RecordsTab(this, gate)
        pages = mapOf(
            R.id.tab_home to home.view,
            R.id.tab_library to library.view,
            R.id.tab_assistant to assistant.view,
            R.id.tab_activity to records.view,
        )
        val host = findViewById<FrameLayout>(R.id.tab_host)
        pages.values.forEach { host.addView(it) }

        tabs = findViewById(R.id.tabs)
        tabs.onSelect = ::show
        onBackPressedDispatcher.addCallback(this, backToHome)
        show(R.id.tab_home)
        savedInstanceState?.getInt(STATE_TAB)?.takeIf { it in pages }?.let { tabs.selectedItemId = it }
        openTab(intent)

        panel = SessionPanel(this, gate, ::onSessionState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { RecordStore.get(this@MainActivity).records.collect {
                    records.render(it)
                    home.askAbout(it)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openTab(intent)
    }

    /** Opens the file picker; what was chosen is shown before anything is added. */
    fun pickImport(then: () -> Unit) {
        onImported = then
        picker.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
    }

    private fun openTab(intent: Intent) {
        // A shared file was opened with this app.
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val uri = intent.data!!
            intent.data = null
            tabs.selectedItemId = R.id.tab_library
            library.showPrograms()
            ShareSheet.offer(this, ShareSheet.readFile(this, uri)) { library.refresh() }
        }
        when (intent.getStringExtra(EXTRA_TAB)) {
            TAB_ASSISTANT -> tabs.selectedItemId = R.id.tab_assistant
            TAB_PROGRAMS -> {
                tabs.selectedItemId = R.id.tab_library
                library.showPrograms()
            }
            TAB_SCENES -> {
                tabs.selectedItemId = R.id.tab_library
                library.showScenes()
            }
            TAB_ACTIVITY -> tabs.selectedItemId = R.id.tab_activity
            TAB_SHARE -> {
                tabs.selectedItemId = R.id.tab_library
                ShareSheet.show(this) { library.refresh() }
            }
        }
        intent.removeExtra(EXTRA_TAB)
        intent.getStringExtra(EXTRA_ASK)?.let { text ->
            intent.removeExtra(EXTRA_ASK)
            assistant.write(text)
        }
    }

    fun openTab(name: String) = openTab(Intent().putExtra(EXTRA_TAB, name))

    private fun show(tab: Int) {
        pages.forEach { (id, view) -> view.visibility = if (id == tab) View.VISIBLE else View.GONE }
        backToHome.isEnabled = tab != R.id.tab_home
        header.show(tab)
        if (tab == R.id.tab_assistant) assistant.onShown()
    }

    private var terms: androidx.appcompat.app.AlertDialog? = null

    override fun onDestroy() {
        terms?.dismiss()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, tabs.selectedItemId)
        assistant.save(outState)
    }

    override fun onUnlocked() {
        if (terms?.isShowing != true) terms = LegalActivity.askOnce(this, prefs)
        panel.refresh()
        header.refresh()
        home.refresh()
        library.refresh()
        assistant.refresh()
        records.refresh()
    }

    /** 1 to 9 on a keyboard or TV remote play that mode, like its button. */
    override fun onLevelKey(level: Int): Boolean {
        if (level == 0) return false
        home.play(level)
        return true
    }

    override fun onStop() {
        assistant.release()
        super.onStop()
    }

    /** While typing, the tabs make room for the conversation. */
    override fun onKeyboard(visible: Boolean) {
        if (::tabs.isInitialized) tabs.visibility = if (visible) View.GONE else View.VISIBLE
    }

    private fun onSessionState(state: SessionState) {
        header.onSession(state)
        home.onSession(state)
        library.onSession(state)
        assistant.onSession(state)
    }

    fun openEditor(type: String) {
        if (type == Sheets.TYPE_DESCRIBE) {
            tabs.selectedItemId = R.id.tab_assistant
            assistant.focus()
            return
        }
        if (type == Sheets.TYPE_WAVE) {
            startActivity(WaveActivity.intent(this))
            return
        }
        startActivity(Intent(this, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_TYPE, type))
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_ASSISTANT = "assistant"
        const val TAB_PROGRAMS = "programs"
        const val TAB_SCENES = "scenes"
        const val TAB_ACTIVITY = "activity"
        const val TAB_SHARE = "share"
        private const val EXTRA_ASK = "ask"
        private const val STATE_TAB = "tab"

        /** Opens the Assistant with [text] written into its field, not sent. */
        fun ask(context: Context, text: String): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_TAB, TAB_ASSISTANT).putExtra(EXTRA_ASK, text)
    }
}

fun iconFor(spec: ProgramSpec): Int = when (spec) {
    is ProgramSpec.Custom -> R.drawable.ic_list
    is ProgramSpec.Ramp -> R.drawable.ic_trending_up
    is ProgramSpec.RandomMix -> R.drawable.ic_shuffle
    is ProgramSpec.Timer -> R.drawable.ic_timer
    is ProgramSpec.Live -> R.drawable.ic_touch
    is ProgramSpec.Limited -> iconFor(spec.program)
}
