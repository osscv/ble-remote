package com.osscv.bleremote.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osscv.bleremote.R
import com.osscv.bleremote.ai.AiSetup
import com.osscv.bleremote.ai.CloudAi
import com.osscv.bleremote.ai.ModelDownloads
import com.osscv.bleremote.ai.ModelFiles
import com.osscv.bleremote.core.AiCall
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.CloudApi
import com.osscv.bleremote.core.CloudConfig
import com.osscv.bleremote.core.CloudProvider
import com.osscv.bleremote.core.ComputerServer
import com.osscv.bleremote.core.InstalledModel
import com.osscv.bleremote.core.ModelCatalog
import com.osscv.bleremote.core.ModelJob
import com.osscv.bleremote.core.ModelOption
import com.osscv.bleremote.data.SecretStore
import com.osscv.bleremote.data.UserStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.R as M

/** Which AI helps: models on this phone, a program on the person's own computer, or a service with their key. */
class AiActivity : ScreenActivity(R.string.ai_title) {

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::importModel) }
    private var shown = AiPlace.PHONE
    private var provider = CloudProvider.OPENAI
    private var typedKey: String? = null
    private var busy = false
    private var message: Pair<String, Boolean>? = null
    private var downloadBar: LinearProgressIndicator? = null
    private var downloadText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shown = prefs.aiPlace
        provider = prefs.cloudProvider ?: CloudProvider.OPENAI
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { ModelDownloads.state.collect(::onDownload) }
        }
    }

    override fun render() {
        content.removeAllViews()
        downloadBar = null
        downloadText = null
        val label = AiSetup.label(this)
        content.card(top = 4, padding = 20, fill = if (label == null) M.attr.colorSurfaceContainer else M.attr.colorPrimaryContainer) {
            val tint = if (label == null) M.attr.colorOnSurface else M.attr.colorOnPrimaryContainer
            text(getString(if (label == null) R.string.ai_none_title else R.string.ai_on_title), M.attr.textAppearanceTitleMedium, tint)
            text(label ?: getString(R.string.ai_none_detail), if (label == null) M.attr.textAppearanceBodyMedium else M.attr.textAppearanceHeadlineSmall, tint, top = 4)
        }
        content.card(top = 10, padding = 12) {
            val user = UserStore.get(this@AiActivity)
            row(R.drawable.ic_person, getString(R.string.persona_title), user.persona.name) {
                PersonaSheet.pick(this@AiActivity, prefs.personaId) {
                    prefs.personaId = it.id
                    render()
                }
            }
            row(R.drawable.ic_star, getString(R.string.memory_title), if (prefs.memoryOn) resources.getQuantityString(R.plurals.memory_count, user.memory.value.size, user.memory.value.size) else getString(R.string.off)) {
                startActivity(Intent(context, MemoryActivity::class.java))
            }
            val all = user.usage.value.totals().all
            row(R.drawable.ic_chart, getString(R.string.usage_title), if (all.calls == 0) getString(R.string.usage_none) else resources.getQuantityString(R.plurals.usage_line, all.calls, all.calls, AiCall.count(all.tokens))) {
                startActivity(Intent(context, UsageActivity::class.java))
            }
        }
        content.text(getString(R.string.ai_where), M.attr.textAppearanceTitleMedium, top = 18)
        content.choice(
            listOf(getString(R.string.ai_on_phone) to AiPlace.PHONE, getString(R.string.ai_my_computer) to AiPlace.COMPUTER, getString(R.string.ai_own_key) to AiPlace.SERVICE),
            shown,
        ) {
            shown = it
            message = null
            // Switching the view switches what is used, as long as that side is set up.
            prefs.aiPlace = it
            render()
        }
        when (shown) {
            AiPlace.PHONE -> onPhone()
            AiPlace.COMPUTER -> computer()
            AiPlace.SERVICE -> cloud()
        }
        onDownload(ModelDownloads.state.value)
    }

    // --- My computer ---

    private fun computer() {
        content.soft(getString(R.string.ai_computer_text), top = 2)
        val server = prefs.computerServer
        content.card(top = 10) {
            text(getString(R.string.ai_computer_program), M.attr.textAppearanceTitleMedium)
            choice(ComputerServer.entries.map { it.label to it }, server) {
                prefs.computerServer = it
                message = null
                render()
            }
            row(R.drawable.ic_settings, getString(R.string.ai_computer_open), server.open).subtitle.setTextIsSelectable(true)
            val address = secretField(getString(R.string.ai_computer_address), prefs.computerAddress.orEmpty(), secret = false)
            address.doAfterTextChanged { prefs.computerAddress = it?.toString()?.trim() }
            soft(getString(R.string.ai_computer_address_text))
            note()
            button(getString(if (busy) R.string.ai_loading else R.string.ai_load_models), R.drawable.ic_refresh, top = 12) {
                val url = server.address(address.text.toString())
                if (url == null) {
                    tell(getString(R.string.ai_bad_address))
                } else {
                    work({ CloudAi.models(CloudConfig(CloudProvider.COMPUTER, url, "", "")) }) { choose(it, ::useComputer) }
                }
            }.isEnabled = !busy
        }
        prefs.computerModel?.takeIf { AiSetup.ready(this, AiPlace.COMPUTER) }?.let { model ->
            using(model) {
                prefs.computerModel = null
                render()
            }
        }
        content.card(top = 10, padding = 12) {
            row(R.drawable.ic_wifi, getString(R.string.ai_computer_same), getString(R.string.ai_computer_same_text))
            row(R.drawable.ic_lock, getString(R.string.ai_privacy), getString(R.string.ai_computer_privacy))
        }
    }

    private fun useComputer(model: String) {
        prefs.computerModel = model
        prefs.aiPlace = AiPlace.COMPUTER
    }

    /** The model in use, with a test and a way out. */
    private fun using(model: String, remove: () -> Unit) {
        content.card(top = 10, padding = 12) {
            row(R.drawable.ic_auto_awesome, getString(R.string.ai_model), model)
            buttons(
                makeButton(getString(R.string.remove), R.drawable.ic_delete, Kind.OUTLINED) {
                    message = null
                    remove()
                },
                makeButton(getString(R.string.ai_test), R.drawable.ic_check, Kind.TONAL) { test() }.also { it.isEnabled = !busy },
                top = 8,
            )
        }
    }

    private fun LinearLayout.note() {
        message?.let { (words, bad) -> text(words, tint = if (bad) androidx.appcompat.R.attr.colorError else androidx.appcompat.R.attr.colorPrimary, top = 8) }
    }

    // --- Own key ---

    private fun cloud() {
        val secrets = SecretStore(this)
        val savedKey = secrets.read(SecretStore.CLOUD_KEY).orEmpty()
        val sameProvider = provider == prefs.cloudProvider
        content.soft(getString(R.string.ai_own_key_text), top = 2)
        content.card(top = 10) {
            text(getString(R.string.ai_provider), M.attr.textAppearanceTitleMedium)
            choice(CloudProvider.entries.filter { it != CloudProvider.COMPUTER }.map { it.label to it }, provider) {
                if (it != provider) {
                    provider = it
                    typedKey = null
                    message = null
                    render()
                }
            }
            var address: EditText? = null
            if (provider == CloudProvider.CUSTOM) {
                address = secretField(getString(R.string.ai_address), prefs.cloudUrl.orEmpty(), secret = false)
                soft(getString(R.string.ai_address_help))
            }
            val key = secretField(getString(R.string.ai_key), typedKey ?: if (sameProvider) savedKey else "", secret = true)
            key.doAfterTextChanged { typedKey = it?.toString() }
            if (provider.keyPage.isNotEmpty()) {
                button(getString(R.string.ai_get_key, provider.keyPage), kind = Kind.TEXT, top = 0) { openPage("https://" + provider.keyPage) }
            }
            note()
            button(getString(if (busy) R.string.ai_loading else R.string.ai_load_models), R.drawable.ic_refresh, top = 12) {
                loadModels(address?.text?.toString().orEmpty(), key.text?.toString()?.trim().orEmpty())
            }.isEnabled = !busy
        }
        prefs.cloudModel?.takeIf { sameProvider }?.let { model ->
            using(model) {
                secrets.write(SecretStore.CLOUD_KEY, null)
                prefs.cloudModel = null
                prefs.cloudProvider = null
                typedKey = null
                render()
            }
        }
        content.card(top = 10) {
            row(R.drawable.ic_lock, getString(R.string.ai_privacy), getString(R.string.ai_privacy_text))
        }
    }

    private fun LinearLayout.secretField(label: String, value: String, secret: Boolean): EditText {
        val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
        layout.hint = label
        val input = TextInputEditText(layout.context)
        input.inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        if (secret) {
            layout.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        input.setSingleLine()
        input.setText(value)
        layout.addView(input)
        add(layout, top = 12)
        return input
    }

    private fun loadModels(address: String, key: String) {
        val url = CloudApi.cleanUrl(if (provider == CloudProvider.CUSTOM) address else provider.baseUrl)
        if (url == null) return tell(getString(R.string.ai_bad_address))
        if (provider.needsKey && key.isEmpty()) return tell(getString(R.string.ai_key_missing))
        val config = CloudConfig(provider, url, key, "")
        work({ CloudAi.models(config) }) { models ->
            // The key worked, so it is worth keeping.
            SecretStore(this).write(SecretStore.CLOUD_KEY, key.ifEmpty { null })
            if (prefs.cloudProvider != provider) prefs.cloudModel = null
            prefs.cloudProvider = provider
            if (provider == CloudProvider.CUSTOM) prefs.cloudUrl = url
            typedKey = null
            choose(models) {
                prefs.cloudModel = it
                prefs.aiPlace = AiPlace.SERVICE
            }
        }
    }

    /** A searchable list; some services offer hundreds of models. */
    private fun choose(models: List<String>, use: (String) -> Unit) {
        val list = android.widget.ListView(this)
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, models.toMutableList())
        list.adapter = adapter
        val search = EditText(this).apply {
            setBackgroundResource(R.drawable.input_field)
            hint = getString(R.string.ai_search_models, models.size)
            setSingleLine()
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_choose_model)
            .setView(column(16) {
                if (models.size > 8) add(search)
                add(list, top = 8, height = dp(340))
            })
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        search.doAfterTextChanged { text ->
            adapter.clear()
            adapter.addAll(models.filter { it.contains(text?.trim() ?: "", ignoreCase = true) })
        }
        list.setOnItemClickListener { _, _, position, _ ->
            adapter.getItem(position)?.let(use)
            dialog.dismiss()
            render()
            test()
        }
        dialog.show()
    }

    private fun test() {
        val config = (if (shown == AiPlace.COMPUTER) AiSetup.computerConfig(this) else AiSetup.cloudConfig(this)) ?: return
        work({ CloudAi(config).use { it.generate("Reply with the single word: ready") } }) { answer ->
            val call = AiCall(System.currentTimeMillis(), config.model, shown, ModelJob.TALK, answer.tokensIn, answer.tokensOut, answer.millis, answer.speed, answer.estimated)
            tell(getString(R.string.ai_works) + "\n" + call.line(), bad = false)
        }
    }

    /** Runs [task] off the main thread, showing that it is busy and any problem. */
    private fun <T> work(task: () -> T, then: (T) -> Unit) {
        if (busy) return
        busy = true
        message = null
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(task) }
            busy = false
            render()
            result.onSuccess(then).onFailure { tell(it.message ?: getString(R.string.ai_no_answer)) }
        }
    }

    private fun tell(words: String, bad: Boolean = true) {
        message = words to bad
        render()
    }

    private fun openPage(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: android.content.ActivityNotFoundException) {
        Toast.makeText(this, R.string.cannot_open_settings, Toast.LENGTH_SHORT).show()
    }

    // --- On this phone ---

    private fun onPhone() {
        val installed = ModelFiles.installed(this)
        content.soft(getString(R.string.ai_help), top = 2)
        val state = ModelDownloads.state.value
        val loading = state is ModelDownloads.State.Running || state is ModelDownloads.State.Verifying
        if (loading) {
            content.card(top = 10) {
                downloadText = soft("")
                downloadBar = LinearProgressIndicator(context).also { add(it, top = 6) }
                button(getString(android.R.string.cancel), kind = Kind.TEXT, top = 4) { ModelDownloads.cancel(context) }
            }
        }
        if (installed.isNotEmpty()) {
            content.header(getString(R.string.ai_installed), top = 16)
            content.card(top = 2, padding = 12) {
                for (model in installed) {
                    val remove = iconButton(R.drawable.ic_delete, getString(R.string.ai_remove_named, model.title)) { confirmRemove(model) }
                    row(R.drawable.ic_check, model.title, getString(R.string.ai_phone_size, (model.sizeBytes / 1_000_000).toInt()), remove)
                }
                if (installed.size > 1) {
                    divider()
                    text(getString(R.string.ai_jobs), M.attr.textAppearanceTitleSmall, top = 8)
                    soft(getString(R.string.ai_jobs_text))
                    for (job in ModelJob.entries) {
                        val chosen = installed.firstOrNull { it.id == prefs.modelFor(job) }
                        val now = chosen?.title ?: getString(R.string.ai_automatic_now, ModelFiles.forJob(context, job)?.title.orEmpty())
                        row(jobIcon(job), getString(jobName(job)), now, top = 4) { chooseFor(job, installed) }
                    }
                }
            }
        }
        val fitting = ModelCatalog.forPhone(ModelFiles.is64Bit).filter { option -> installed.none { it.id == option.id } }
        content.header(getString(R.string.ai_get_models), top = 16)
        content.soft(getString(R.string.ai_get_models_text, ModelFiles.memoryGb(this)), top = 0)
        for (option in fitting) modelCard(option, !loading)
        content.card(top = 10, padding = 12) {
            row(R.drawable.ic_import, getString(R.string.ai_choose), getString(R.string.ai_choose_text)) { pickModel.launch(arrayOf("*/*")) }
            row(R.drawable.ic_lock, getString(R.string.ai_privacy), getString(R.string.ai_phone_privacy))
        }
    }

    private fun modelCard(option: ModelOption, free: Boolean) {
        content.card(top = 10) {
            text(option.title, M.attr.textAppearanceTitleMedium)
            soft("${option.sizeLabel} · ${option.origin}", top = 1)
            text(option.description, top = 6)
            if (option.scores.isNotEmpty()) {
                soft(getString(R.string.ai_scores, option.scores.entries.joinToString(" · ") { (job, s) -> "${getString(jobName(job))} ${s.passed}/${s.of}" }), top = 6)
            }
            if (option.memoryGb > ModelFiles.memoryGb(context)) {
                text(getString(R.string.ai_too_big, option.memoryGb), tint = androidx.appcompat.R.attr.colorError, top = 6)
            }
            button(getString(R.string.ai_download), R.drawable.ic_download, Kind.TONAL, top = 10) { confirmDownload(option) }.also {
                it.isEnabled = free
                it.contentDescription = getString(R.string.ai_download_named, option.title)
            }
        }
    }

    private fun jobName(job: ModelJob) = when (job) {
        ModelJob.UNDERSTAND -> R.string.job_understand
        ModelJob.CREATE -> R.string.job_create
        ModelJob.TALK -> R.string.job_talk
        ModelJob.ANALYSE -> R.string.job_analyse
    }

    private fun jobIcon(job: ModelJob) = when (job) {
        ModelJob.UNDERSTAND -> R.drawable.ic_voice
        ModelJob.CREATE -> R.drawable.ic_edit
        ModelJob.TALK -> R.drawable.ic_person
        ModelJob.ANALYSE -> R.drawable.ic_chart
    }

    private fun chooseFor(job: ModelJob, installed: List<InstalledModel>) {
        val names = listOf(getString(R.string.ai_automatic)) + installed.map { it.title }
        val now = installed.indexOfFirst { it.id == prefs.modelFor(job) } + 1
        MaterialAlertDialogBuilder(this)
            .setTitle(jobName(job))
            .setSingleChoiceItems(names.toTypedArray(), now) { dialog, which ->
                prefs.setModelFor(job, installed.getOrNull(which - 1)?.id)
                dialog.dismiss()
                render()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmRemove(model: InstalledModel) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.ai_remove_named, model.title))
            .setMessage(R.string.ai_remove_message)
            .setPositiveButton(R.string.remove) { _, _ ->
                ModelFiles.remove(this, model)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun onDownload(state: ModelDownloads.State) {
        when (state) {
            is ModelDownloads.State.Running, is ModelDownloads.State.Verifying -> {
                val bar = downloadBar
                if (bar == null) {
                    if (shown == AiPlace.PHONE && content.childCount > 0) render()
                    return
                }
                if (state is ModelDownloads.State.Running) {
                    bar.isIndeterminate = false
                    bar.setProgressCompat(if (state.total > 0) (state.downloaded * 100 / state.total).toInt() else 0, true)
                    downloadText?.text = getString(R.string.ai_dl_progress, state.option.title, state.downloaded / 1_000_000, state.option.sizeMb)
                } else {
                    bar.isIndeterminate = true
                    downloadText?.text = getString(R.string.ai_dl_verifying)
                }
            }
            is ModelDownloads.State.Done -> {
                ModelDownloads.acknowledge()
                prefs.aiPlace = AiPlace.PHONE
                shown = AiPlace.PHONE
                render()
                Toast.makeText(this, getString(R.string.ai_dl_done_text, state.option.title), Toast.LENGTH_LONG).show()
            }
            is ModelDownloads.State.Failed -> {
                ModelDownloads.acknowledge()
                render()
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.ai_dl_failed_title)
                    .setMessage(state.message)
                    .setPositiveButton(R.string.retry) { _, _ -> confirmDownload(state.option) }
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
            ModelDownloads.State.Idle -> if (downloadBar != null) render()
        }
    }

    /** Checks token, connection, space, memory and mobile data before downloading. */
    private fun confirmDownload(option: ModelOption) {
        if (option.needsToken && prefs.hfToken.isNullOrBlank()) {
            askToken(option) { confirmDownload(option) }
            return
        }
        val connectivity = getSystemService(ConnectivityManager::class.java)
        if (connectivity?.activeNetwork == null) return info(R.string.ai_dl_offline_title, getString(R.string.ai_dl_offline))
        val needed = option.sizeBytes + 100L * 1024 * 1024
        if (ModelFiles.freeBytes(this) < needed) {
            return info(R.string.ai_dl_failed_title, getString(R.string.ai_dl_no_space, (needed / 1_000_000).toInt()))
        }
        val warnings = listOfNotNull(
            getString(R.string.ai_too_big, option.memoryGb).takeIf { option.memoryGb > ModelFiles.memoryGb(this) },
            getString(R.string.ai_dl_metered, option.sizeLabel).takeIf { connectivity.isActiveNetworkMetered },
        )
        if (warnings.isEmpty()) return ModelDownloads.start(this, option)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_dl_sure)
            .setMessage(warnings.joinToString("\n\n"))
            .setPositiveButton(R.string.ai_dl_download_anyway) { _, _ -> ModelDownloads.start(this, option) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askToken(option: ModelOption, then: () -> Unit) {
        lateinit var input: EditText
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_token_title)
            .setMessage(getString(R.string.ai_token_message, option.title))
            .setView(column(24) { input = secretField(getString(R.string.ai_token_hint), prefs.hfToken.orEmpty(), secret = true) })
            .setPositiveButton(R.string.save) { _, _ ->
                val token = input.text?.toString()?.trim().orEmpty()
                if (token.isNotEmpty()) {
                    prefs.hfToken = token
                    then()
                }
            }
            .setNeutralButton(R.string.ai_token_open_page) { _, _ -> openPage(option.pageUrl) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun info(title: Int, message: String) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }

    /** Copies the picked model into private storage and checks that it loads. */
    private fun importModel(uri: Uri) {
        val view = layoutInflater.inflate(R.layout.dialog_progress, null)
        val bar = view.findViewById<LinearProgressIndicator>(R.id.progress_bar)
        val text = view.findViewById<TextView>(R.id.progress_text)
        text.setText(R.string.ai_copying)
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.ai_import_title).setView(view).setCancelable(false).show()
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    ModelFiles.import(
                        applicationContext, uri,
                        onProgress = { copied, total ->
                            if (total > 0) lifecycleScope.launch { bar.setProgressCompat((copied * 100 / total).toInt(), true) }
                        },
                        onChecking = {
                            lifecycleScope.launch {
                                bar.isIndeterminate = true
                                text.setText(R.string.ai_checking)
                            }
                        },
                    )
                }
            }
            dialog.dismiss()
            outcome
                .onSuccess {
                    prefs.aiPlace = AiPlace.PHONE
                    shown = AiPlace.PHONE
                    Toast.makeText(this@AiActivity, R.string.ai_ready, Toast.LENGTH_LONG).show()
                }
                .onFailure { e ->
                    info(R.string.ai_failed_title, getString(R.string.ai_failed_message, e.message ?: e.javaClass.simpleName))
                }
            render()
        }
    }
}
