package com.osscv.bleremote.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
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
import com.osscv.bleremote.ai.LocalAi
import com.osscv.bleremote.ai.ModelDownloads
import com.osscv.bleremote.ai.ModelOption
import com.osscv.bleremote.core.CloudApi
import com.osscv.bleremote.core.CloudConfig
import com.osscv.bleremote.core.CloudProvider
import com.osscv.bleremote.data.SecretStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.R as M

/** Which AI helps: a model on this phone, or a service with the person's own key. */
class AiActivity : ScreenActivity(R.string.ai_title) {

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::importModel) }
    private var showCloud = false
    private var provider = CloudProvider.OPENAI
    private var typedKey: String? = null
    private var busy = false
    private var message: Pair<String, Boolean>? = null
    private var downloadBar: LinearProgressIndicator? = null
    private var downloadText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showCloud = prefs.aiUseCloud || !LocalAi.isInstalled(this) && prefs.cloudProvider != null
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
        content.text(getString(R.string.ai_where), M.attr.textAppearanceTitleMedium, top = 18)
        content.choice(listOf(getString(R.string.ai_on_phone) to false, getString(R.string.ai_own_key) to true), showCloud) {
            showCloud = it
            message = null
            // Switching the view switches what is used, as long as that side is set up.
            prefs.aiUseCloud = it
            render()
        }
        if (showCloud) cloud() else onPhone()
        onDownload(ModelDownloads.state.value)
    }

    // --- Own key ---

    private fun cloud() {
        val secrets = SecretStore(this)
        val savedKey = secrets.read(SecretStore.CLOUD_KEY).orEmpty()
        val sameProvider = provider == prefs.cloudProvider
        content.soft(getString(R.string.ai_own_key_text), top = 2)
        content.card(top = 10) {
            text(getString(R.string.ai_provider), M.attr.textAppearanceTitleMedium)
            choice(CloudProvider.entries.map { it.label to it }, provider) {
                if (it != provider) {
                    provider = it
                    typedKey = null
                    message = null
                    render()
                }
            }
            var address: EditText? = null
            if (provider == CloudProvider.CUSTOM) {
                address = field(getString(R.string.ai_address), prefs.cloudUrl.orEmpty(), secret = false)
                soft(getString(R.string.ai_address_help))
            }
            val key = field(getString(R.string.ai_key), typedKey ?: if (sameProvider) savedKey else "", secret = true)
            key.doAfterTextChanged { typedKey = it?.toString() }
            if (provider.keyPage.isNotEmpty()) {
                button(getString(R.string.ai_get_key, provider.keyPage), kind = Kind.TEXT, top = 0) { openPage("https://" + provider.keyPage) }
            }
            message?.let { (words, bad) -> text(words, tint = if (bad) androidx.appcompat.R.attr.colorError else androidx.appcompat.R.attr.colorPrimary, top = 8) }
            button(getString(if (busy) R.string.ai_loading else R.string.ai_load_models), R.drawable.ic_refresh, top = 12) {
                loadModels(address?.text?.toString().orEmpty(), key.text?.toString()?.trim().orEmpty())
            }.isEnabled = !busy
        }
        if (sameProvider && prefs.cloudModel != null) {
            content.card(top = 10, padding = 12) {
                row(R.drawable.ic_auto_awesome, getString(R.string.ai_model), prefs.cloudModel)
                buttons(
                    makeButton(getString(R.string.remove), R.drawable.ic_delete, Kind.OUTLINED) {
                        secrets.write(SecretStore.CLOUD_KEY, null)
                        prefs.cloudModel = null
                        prefs.cloudProvider = null
                        typedKey = null
                        message = null
                        render()
                    },
                    makeButton(getString(R.string.ai_test), R.drawable.ic_check, Kind.TONAL) { test() }.also { it.isEnabled = !busy },
                    top = 8,
                )
            }
        }
        content.card(top = 10) {
            row(R.drawable.ic_lock, getString(R.string.ai_privacy), getString(R.string.ai_privacy_text))
        }
    }

    private fun LinearLayout.field(label: String, value: String, secret: Boolean): EditText {
        val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
        layout.hint = label
        val input = TextInputEditText(layout.context)
        input.inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        if (secret) {
            layout.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            input.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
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
            choose(models)
        }
    }

    /** A searchable list; some services offer hundreds of models. */
    private fun choose(models: List<String>) {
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
            prefs.cloudModel = adapter.getItem(position)
            prefs.aiUseCloud = true
            dialog.dismiss()
            render()
            test()
        }
        dialog.show()
    }

    private fun test() {
        val config = AiSetup.cloudConfig(this) ?: return
        work({ CloudAi(config).generate("Reply with the single word: ready") }) {
            tell(getString(R.string.ai_works), bad = false)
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
        val installed = LocalAi.isInstalled(this)
        val name = prefs.aiModelName
        content.soft(getString(R.string.ai_help), top = 2)
        content.card(top = 10) {
            val size = if (installed) (LocalAi.modelFile(context).length() / 1_000_000).toInt() else 0
            row(
                if (installed) R.drawable.ic_check else R.drawable.ic_download,
                if (installed && name != null) name else getString(R.string.ai_phone_none),
                if (installed) getString(R.string.ai_phone_size, size) else getString(R.string.ai_status_none),
            )
            val state = ModelDownloads.state.value
            if (state is ModelDownloads.State.Running || state is ModelDownloads.State.Verifying) {
                downloadText = soft("", top = 12)
                downloadBar = LinearProgressIndicator(context).also { add(it, top = 6) }
                button(getString(android.R.string.cancel), kind = Kind.TEXT, top = 4) { ModelDownloads.cancel(context) }
            } else {
                buttons(
                    makeButton(getString(R.string.ai_choose), kind = Kind.OUTLINED) { pickModel.launch(arrayOf("*/*")) },
                    makeButton(getString(R.string.ai_download), R.drawable.ic_download) { Sheets.models(this@AiActivity, ::confirmDownload) },
                )
                if (installed) button(getString(R.string.remove), R.drawable.ic_delete, Kind.TEXT, top = 0) { confirmRemove() }
            }
        }
        content.card(top = 10) { row(R.drawable.ic_lock, getString(R.string.ai_privacy), getString(R.string.ai_phone_privacy)) }
    }

    private fun confirmRemove() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_remove_title)
            .setMessage(R.string.ai_remove_message)
            .setPositiveButton(R.string.remove) { _, _ ->
                LocalAi.remove(this)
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
                    if (!showCloud && content.childCount > 0) render()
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
                prefs.aiUseCloud = false
                showCloud = false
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

    /** Checks token, connection, space and mobile data before downloading. */
    private fun confirmDownload(option: ModelOption) {
        if (option.needsToken && prefs.hfToken.isNullOrBlank()) {
            askToken(option) { confirmDownload(option) }
            return
        }
        val connectivity = getSystemService(ConnectivityManager::class.java)
        if (connectivity?.activeNetwork == null) return info(R.string.ai_dl_offline_title, getString(R.string.ai_dl_offline))
        val needed = option.sizeBytes + 100L * 1024 * 1024
        if (LocalAi.freeBytes(this) < needed) {
            return info(R.string.ai_dl_failed_title, getString(R.string.ai_dl_no_space, (needed / 1_000_000).toInt()))
        }
        if (connectivity.isActiveNetworkMetered) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ai_dl_metered_title)
                .setMessage(getString(R.string.ai_dl_metered, option.sizeLabel))
                .setPositiveButton(R.string.ai_dl_download_anyway) { _, _ -> ModelDownloads.start(this, option) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            ModelDownloads.start(this, option)
        }
    }

    private fun askToken(option: ModelOption, then: () -> Unit) {
        lateinit var input: EditText
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_token_title)
            .setMessage(getString(R.string.ai_token_message, option.title))
            .setView(column(24) { input = field(getString(R.string.ai_token_hint), prefs.hfToken.orEmpty(), secret = true) })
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
                    val name = LocalAi.import(applicationContext, uri) { copied, total ->
                        if (total > 0) {
                            val percent = (copied * 100 / total).toInt()
                            lifecycleScope.launch { bar.setProgressCompat(percent, true) }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        bar.isIndeterminate = true
                        text.setText(R.string.ai_checking)
                    }
                    LocalAi(applicationContext).use { it.verify() }
                    name
                }
            }
            dialog.dismiss()
            outcome
                .onSuccess { name ->
                    prefs.aiModelName = name
                    prefs.aiUseCloud = false
                    Toast.makeText(this@AiActivity, R.string.ai_ready, Toast.LENGTH_LONG).show()
                }
                .onFailure { e ->
                    LocalAi.remove(this@AiActivity)
                    info(R.string.ai_failed_title, getString(R.string.ai_failed_message, e.message ?: e.javaClass.simpleName))
                }
            render()
        }
    }
}
