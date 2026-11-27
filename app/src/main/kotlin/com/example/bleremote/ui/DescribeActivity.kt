package com.example.bleremote.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.example.bleremote.R
import com.example.bleremote.ai.Assistant
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Durations
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.Timeline
import com.example.bleremote.data.ProgramStore
import com.example.bleremote.surfaces.Surfaces
import com.example.bleremote.ui.Dialogs.setTextOrHide
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Describe it": type what you want and get a program to check, save or start. Uses the
 * on-device AI model when one is installed, otherwise built-in rules.
 */
class DescribeActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var assistant: Assistant
    private lateinit var input: TextInputEditText
    private lateinit var buildButton: MaterialButton
    private lateinit var engineText: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var resultCard: View
    private lateinit var resultName: TextInputEditText
    private lateinit var resultTimeline: TimelineView
    private lateinit var resultSummary: TextView
    private lateinit var resultNote: TextView
    private lateinit var errorText: TextView
    private var result: ProgramSpec? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_describe)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        assistant = Assistant(applicationContext)

        input = findViewById(R.id.describe_input)
        buildButton = findViewById(R.id.build_button)
        engineText = findViewById(R.id.engine_text)
        progress = findViewById(R.id.building)
        resultCard = findViewById(R.id.result_card)
        resultName = findViewById(R.id.result_name)
        resultTimeline = findViewById(R.id.result_timeline)
        resultSummary = findViewById(R.id.result_summary)
        resultNote = findViewById(R.id.result_note)
        errorText = findViewById(R.id.describe_error)

        val examples = findViewById<ChipGroup>(R.id.example_chips)
        resources.getStringArray(R.array.describe_examples).forEach { example ->
            val chip = LayoutInflater.from(this).inflate(R.layout.item_suggestion_chip, examples, false) as Chip
            chip.text = example
            chip.setOnClickListener {
                input.setText(example)
                input.setSelection(example.length)
            }
            examples.addView(chip)
        }

        buildButton.setOnClickListener { build() }
        findViewById<View>(R.id.setup_ai).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        findViewById<MaterialButton>(R.id.result_save).setOnClickListener { save()?.let { finish() } }
        findViewById<MaterialButton>(R.id.result_edit).setOnClickListener {
            val id = save() ?: return@setOnClickListener
            startActivity(Intent(this, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, id))
            finish()
        }
        findViewById<MaterialButton>(R.id.result_start).setOnClickListener { view ->
            val spec = named() ?: return@setOnClickListener
            view.confirmTap()
            gate.run(needsBluetooth = true) {
                RemoteCommands.start(this, spec)
                finish()
            }
        }
    }

    override fun onUnlocked() {
        engineText.setText(if (assistant.hasModel) R.string.describe_engine_ai else R.string.describe_engine_rules)
        findViewById<View>(R.id.setup_ai).visibility = if (assistant.hasModel) View.GONE else View.VISIBLE
    }

    override fun onDestroy() {
        // A generation may still be running; release the model once it is done.
        val toClose = assistant
        Thread { toClose.close() }.start()
        super.onDestroy()
    }

    private fun build() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            errorText.setTextOrHide(getString(R.string.describe_empty))
            return
        }
        errorText.setTextOrHide(null)
        buildButton.isEnabled = false
        progress.visibility = View.VISIBLE
        val names = prefs.modeNames
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.Default) { assistant.build(text, names) }
            buildButton.isEnabled = true
            progress.visibility = View.GONE
            show(outcome)
        }
    }

    private fun show(outcome: Assistant.Result) {
        val spec = outcome.spec
        result = spec
        if (spec == null) {
            resultCard.visibility = View.GONE
            errorText.setTextOrHide(
                if (outcome.engine == Assistant.Engine.AI_FELL_BACK) {
                    getString(R.string.describe_failed_ai)
                } else {
                    getString(R.string.describe_failed)
                },
            )
            return
        }
        resultCard.visibility = View.VISIBLE
        resultName.setText(spec.name)
        resultTimeline.setTimeline(spec.timeline())
        resultSummary.text = buildString {
            append(spec.describe(prefs.modeNames))
            val t = spec.timeline()
            if (!t.example && t.ending == Timeline.Ending.STOPS) append(" · ").append(Durations.short(t.totalSeconds))
        }
        resultNote.setTextOrHide(
            when (outcome.engine) {
                Assistant.Engine.AI -> getString(R.string.describe_by_ai)
                Assistant.Engine.RULES -> getString(R.string.describe_by_rules)
                Assistant.Engine.AI_FELL_BACK -> getString(R.string.describe_ai_fallback) +
                    (outcome.error?.let { " ($it)" } ?: "")
            },
        )
    }

    /** The result with the (possibly edited) name. */
    private fun named(): ProgramSpec? {
        val spec = result ?: return null
        val name = resultName.text?.toString()?.trim().orEmpty().ifEmpty { spec.name }.take(ProgramSpec.MAX_NAME)
        return when (spec) {
            is ProgramSpec.Custom -> spec.copy(name = name)
            is ProgramSpec.Ramp -> spec.copy(name = name)
            is ProgramSpec.RandomMix -> spec.copy(name = name)
            else -> spec
        }.takeIf { it.validate() == null }
    }

    /** Saves the result; returns the preset id. */
    private fun save(): String? {
        val spec = named() ?: return null
        val id = ProgramStore(this).save(null, spec).id
        Surfaces.update(this)
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        return id
    }
}
