package com.example.bleremote.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.bleremote.R
import com.example.bleremote.ai.Assistant
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Ask
import com.example.bleremote.core.AskOption
import com.example.bleremote.core.Clarifier
import com.example.bleremote.core.Durations
import com.example.bleremote.core.ProgramLength
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.Timeline
import com.example.bleremote.core.withName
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

    /** The program as built, before a length is applied. */
    private var built: ProgramSpec? = null
    private var lengthMinutes = 0
    private var lastRequest: String? = null

    // Questions about a vague description, answered before building.
    private lateinit var questionCard: View
    private lateinit var questionText: TextView
    private lateinit var questionAnswers: TextView
    private lateinit var questionOptions: ChipGroup
    private var facts: Clarifier.Facts? = null
    private var question: Ask? = null
    private val asked = mutableSetOf<String>()
    private val answered = mutableListOf<String>()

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
        questionCard = findViewById(R.id.question_card)
        questionText = findViewById(R.id.question_text)
        questionAnswers = findViewById(R.id.question_answers)
        questionOptions = findViewById(R.id.question_options)
        findViewById<MaterialButton>(R.id.question_skip).setOnClickListener { answer(AskOption("—", Clarifier.SKIP)) }
        findViewById<MaterialButton>(R.id.question_build_now).setOnClickListener {
            hideQuestions()
            runBuild(lastRequest ?: return@setOnClickListener, facts)
        }
        // Editing the description starts over.
        input.doAfterTextChanged { if (questionCard.visibility == View.VISIBLE && it?.toString()?.trim() != lastRequest) hideQuestions() }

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
        findViewById<MaterialButton>(R.id.result_another).setOnClickListener { build(varied = true) }
        Sheets.lengthChoice(this, findViewById(R.id.result_length_chips), 0, allowAsDesigned = true) {
            lengthMinutes = it
            applyLength()
        }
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

    /**
     * Builds from the description. A vague one ("something relaxing") first gets a few
     * questions about what it leaves open; [varied] asks the AI again for a different take.
     */
    private fun build(varied: Boolean = false) {
        if (varied) {
            runBuild(lastRequest ?: return, facts, varied = true)
            return
        }
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            errorText.setTextOrHide(getString(R.string.describe_empty))
            return
        }
        errorText.setTextOrHide(null)
        lastRequest = text
        val names = prefs.modeNames
        if (Clarifier.isDetailed(text, names)) {
            facts = null
            hideQuestions()
            runBuild(text, null)
            return
        }
        facts = Clarifier.factsFrom(text, names)
        asked.clear()
        answered.clear()
        resultCard.visibility = View.GONE
        if (!nextQuestion()) runBuild(text, facts)
    }

    /** Shows the next question; false when there is nothing left to ask. */
    private fun nextQuestion(): Boolean {
        val known = facts ?: return false
        val q = Clarifier.next(known, asked)
        question = q
        if (q == null) {
            hideQuestions()
            return false
        }
        questionCard.visibility = View.VISIBLE
        questionText.text = q.text
        questionAnswers.setTextOrHide(answered.joinToString("\n").ifEmpty { null })
        Questions.bind(questionOptions, q, onPick = ::answer) {
            Dialogs.answer(this, q.text) { typed -> answer(AskOption(typed), typed = true) }
        }
        return true
    }

    private fun answer(option: AskOption, typed: Boolean = false) {
        val q = question ?: return
        val known = facts ?: return
        facts = if (typed) Clarifier.answer(known, q.id, null, option.label) else Clarifier.answer(known, q.id, option.code)
        asked += q.id
        if (option.code != Clarifier.SKIP) answered += "${q.text} ${option.label}"
        if (!nextQuestion()) runBuild(lastRequest ?: return, facts)
    }

    private fun hideQuestions() {
        questionCard.visibility = View.GONE
        question = null
    }

    private fun runBuild(text: String, known: Clarifier.Facts?, varied: Boolean = false) {
        buildButton.isEnabled = false
        progress.visibility = View.VISIBLE
        val names = prefs.modeNames
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.Default) { assistant.build(text, names, varied, known) }
            buildButton.isEnabled = true
            progress.visibility = View.GONE
            show(outcome)
        }
    }

    private fun show(outcome: Assistant.Result) {
        val spec = outcome.spec
        built = spec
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
        applyLength()
        // Only the AI gives a different answer when asked again.
        findViewById<View>(R.id.result_another).visibility = if (assistant.hasModel) View.VISIBLE else View.GONE
        resultNote.setTextOrHide(
            when (outcome.engine) {
                Assistant.Engine.AI -> getString(R.string.describe_by_ai)
                Assistant.Engine.RULES -> getString(R.string.describe_by_rules)
                Assistant.Engine.AI_FELL_BACK -> getString(R.string.describe_ai_fallback) +
                    (outcome.error?.let { " ($it)" } ?: "")
            },
        )
    }

    /** Shows the result at the chosen length ("As designed" keeps it as built). */
    private fun applyLength() {
        val spec = built ?: return
        val shown = if (lengthMinutes == 0) spec else ProgramLength.fit(spec, lengthMinutes * 60)
        result = shown
        resultTimeline.setTimeline(shown.timeline())
        resultSummary.text = buildString {
            append(shown.describe(prefs.modeNames))
            val t = shown.timeline()
            if (shown !is ProgramSpec.Limited && !t.example && t.ending == Timeline.Ending.STOPS) {
                append(" · ").append(Durations.short(t.totalSeconds))
            }
        }
    }

    /** The result with the (possibly edited) name. */
    private fun named(): ProgramSpec? {
        val spec = result ?: return null
        val name = resultName.text?.toString()?.trim().orEmpty().ifEmpty { spec.name }.take(ProgramSpec.MAX_NAME)
        return spec.withName(name).takeIf { it.validate() == null }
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
