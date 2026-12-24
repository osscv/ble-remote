package com.osscv.bleremote.ui

import android.net.Uri
import android.text.InputType
import android.text.format.DateUtils
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.osscv.bleremote.R
import com.osscv.bleremote.core.DataFile
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.UserData
import com.osscv.bleremote.data.Sync
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.surfaces.Surfaces
import com.osscv.bleremote.ui.PersonaSheet.show
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.google.android.material.R as M

/** Everything the app has saved: what it is, taking it along, keeping devices in step, and deleting it. */
class DataActivity : ScreenActivity(R.string.data_title) {

    private val store by lazy { UserStore.get(this) }
    private var pending: Pair<UserData, String>? = null
    private var syncing = false

    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let(::writeBackup) }
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::readBackup) }
    private val newSyncFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let { uri -> startSync(uri, true) } }
    private val oldSyncFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> startSync(uri, false) } }

    override fun render() {
        content.removeAllViews()
        val data = store.snapshot()
        content.card(top = 4, padding = 20) {
            text(getString(R.string.data_here), M.attr.textAppearanceTitleMedium)
            soft(getString(R.string.data_here_text))
            for (kind in DataKind.entries) {
                val line = LinearLayout(context)
                line.addView(column { text(kind.label) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                line.addView(column { text(data.count(kind).toString(), M.attr.textAppearanceLabelLarge) })
                add(line, top = 8)
            }
        }
        content.header(getString(R.string.data_take), top = 16)
        content.card(top = 2, padding = 12) {
            row(R.drawable.ic_share, getString(R.string.data_export), getString(R.string.data_export_text)) { export() }
            row(R.drawable.ic_import, getString(R.string.data_import), getString(R.string.data_import_text)) { openFile.launch(arrayOf("*/*")) }
        }
        sync()
        content.header(getString(R.string.data_clear), top = 16)
        content.card(top = 2, padding = 12) {
            row(R.drawable.ic_delete, getString(R.string.data_clear_day), getString(R.string.data_clear_day_text)) { pickDay() }
            row(R.drawable.ic_delete, getString(R.string.data_clear_month), getString(R.string.data_clear_month_text)) { pickMonth() }
            row(R.drawable.ic_delete, getString(R.string.data_clear_range), getString(R.string.data_clear_range_text)) { pickRange() }
            row(R.drawable.ic_delete, getString(R.string.data_clear_all), getString(R.string.data_clear_all_text)) { confirmClear(null, null, getString(R.string.data_everything)) }
        }
        content.soft(getString(R.string.data_not_included), top = 14)
    }

    // --- Taking it along ---

    /** Ticks for each kind; dated-only while clearing days. */
    private fun LinearLayout.kinds(data: UserData, kinds: List<DataKind>, chosen: MutableSet<DataKind>) {
        for (kind in kinds) {
            val n = data.count(kind)
            if (n == 0) continue
            val box = CheckBox(context)
            box.isChecked = kind in chosen
            row(0, kind.label, n.toString(), box).root.setOnClickListener { box.toggle() }
            box.setOnCheckedChangeListener { _, on -> if (on) chosen += kind else chosen -= kind }
        }
    }

    private fun LinearLayout.password(label: Int): EditText {
        val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
        layout.hint = getString(label)
        layout.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        val input = TextInputEditText(layout.context)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        layout.addView(input)
        add(layout, top = 12)
        return input
    }

    private fun export() {
        val data = store.snapshot()
        val chosen = DataKind.entries.toMutableSet()
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(R.string.data_export), M.attr.textAppearanceHeadlineSmall)
            kinds(data, DataKind.entries, chosen)
            val password = password(R.string.data_password_optional)
            soft(getString(R.string.data_password_text))
            button(getString(R.string.data_export_save), R.drawable.ic_check, top = 14) {
                pending = data.only(chosen) to password.text.toString()
                dialog.dismiss()
                saveFile.launch("ble-remote-data-${LocalDate.now()}.bleremote")
            }
        }
    }

    private fun writeBackup(uri: Uri) {
        val (data, password) = pending ?: return
        pending = null
        lifecycleScope.launch {
            val done = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = DataFile.write(data, password.ifEmpty { null })
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }.isSuccess
            }
            toast(if (done) R.string.data_exported else R.string.share_failed)
        }
    }

    private fun readBackup(uri: Uri) {
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { contentResolver.openInputStream(uri)?.use { it.readNBytesUpTo(MAX_FILE) } }.getOrNull()
            }
            if (bytes == null) toast(R.string.data_not_ours) else unlock(bytes, null)
        }
    }

    private fun java.io.InputStream.readNBytesUpTo(max: Int): ByteArray? = readBytes().takeIf { it.size <= max }

    private suspend fun unlock(bytes: ByteArray, password: String?) {
        when (val opened = withContext(Dispatchers.Default) { DataFile.read(bytes, password) }) {
            is DataFile.Opened.Data -> offer(opened.data)
            DataFile.Opened.NotOurs -> toast(R.string.data_not_ours)
            DataFile.Opened.NeedsPassword, DataFile.Opened.WrongPassword -> askPassword(
                R.string.data_locked, if (opened == DataFile.Opened.WrongPassword) R.string.data_wrong_password else R.string.data_locked_text,
            ) { lifecycleScope.launch { unlock(bytes, it) } }
        }
    }

    private fun askPassword(title: Int, message: Int, then: (String) -> Unit) {
        lateinit var input: EditText
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setView(column(24) { input = password(R.string.data_password) })
            .setPositiveButton(android.R.string.ok) { _, _ -> input.text.toString().takeIf { it.isNotEmpty() }?.let(then) ?: toast(R.string.data_password_missing) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Shows what is inside, then adds it to what is here. */
    private fun offer(data: UserData) {
        val chosen = DataKind.entries.toMutableSet()
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(R.string.data_import), M.attr.textAppearanceHeadlineSmall)
            soft(getString(R.string.data_import_adds))
            kinds(data, DataKind.entries, chosen)
            button(getString(R.string.data_import_add), R.drawable.ic_check, top = 14) {
                store.apply(UserData.restore(store.snapshot(), data.only(chosen), System.currentTimeMillis()))
                Surfaces.update(this@DataActivity)
                dialog.dismiss()
                toast(R.string.import_done)
                render()
            }
        }
    }

    // --- Own devices in step ---

    private fun sync() {
        content.header(getString(R.string.sync_title), top = 16)
        content.card(top = 2, padding = 12) {
            if (!Sync.isOn(context)) {
                soft(getString(R.string.sync_text), top = 4)
                buttons(
                    makeButton(getString(R.string.sync_first), R.drawable.ic_add, Kind.TONAL) { newSyncFile.launch("ble-remote-sync.bleremote") },
                    makeButton(getString(R.string.sync_other), R.drawable.ic_import, Kind.OUTLINED) { oldSyncFile.launch(arrayOf("*/*")) },
                    top = 12,
                )
                return@card
            }
            val at = prefs.syncedAt
            val last = if (at == 0L) getString(R.string.sync_never) else DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            row(R.drawable.ic_check, getString(R.string.sync_on), getString(R.string.sync_last, last))
            soft(getString(R.string.sync_auto), top = 4)
            buttons(
                makeButton(getString(R.string.sync_stop), kind = Kind.OUTLINED) {
                    Sync.turnOff(context)
                    render()
                },
                makeButton(getString(if (syncing) R.string.sync_running else R.string.sync_now), R.drawable.ic_refresh, Kind.TONAL) { syncNow() }.also { it.isEnabled = !syncing },
                top = 12,
            )
        }
    }

    private fun startSync(uri: Uri, new: Boolean) {
        askPassword(R.string.sync_password, if (new) R.string.sync_password_new else R.string.sync_password_same) {
            Sync.turnOn(this, uri, it)
            syncNow()
        }
    }

    private fun syncNow() {
        syncing = true
        render()
        lifecycleScope.launch {
            val result = Sync.run(this@DataActivity)
            syncing = false
            Surfaces.update(this@DataActivity)
            // Without a first success there is nothing to keep trying with.
            if (result is Sync.Result.Failed && prefs.syncedAt == 0L) Sync.turnOff(this@DataActivity)
            render()
            when (result) {
                Sync.Result.Done -> toast(R.string.sync_done)
                is Sync.Result.Failed -> Dialogs.message(this@DataActivity, getString(R.string.sync_failed), getString(result.reason))
            }
        }
    }

    // --- Deleting ---

    private fun pickDay() {
        val picker = MaterialDatePicker.Builder.datePicker().setTitleText(R.string.data_clear_day).build()
        picker.addOnPositiveButtonClickListener { ms ->
            val day = date(ms)
            confirmClear(day, day, DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).format(day))
        }
        picker.show(supportFragmentManager, "day")
    }

    private fun pickRange() {
        val picker = MaterialDatePicker.Builder.dateRangePicker().setTitleText(R.string.data_clear_range).build()
        picker.addOnPositiveButtonClickListener { range ->
            val from = date(range.first)
            val to = date(range.second)
            val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            confirmClear(from, to, "${format.format(from)} – ${format.format(to)}")
        }
        picker.show(supportFragmentManager, "range")
    }

    /** Only months that have something in them. */
    private fun pickMonth() {
        val data = store.snapshot()
        val zone = ZoneId.systemDefault()
        fun month(ms: Long) = YearMonth.from(Instant.ofEpochMilli(ms).atZone(zone))
        val months = (data.records.map { month(it.startedAt) } + data.chats.map { month(it.changedAt) } + data.memory.map { month(it.at) } + data.usage.map { YearMonth.from(LocalDate.parse(it.day)) })
            .distinct().sortedDescending()
        if (months.isEmpty()) return toast(R.string.data_nothing)
        val format = DateTimeFormatter.ofPattern("LLLL yyyy")
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.data_clear_month)
            .setItems(months.map(format::format).toTypedArray()) { _, i -> confirmClear(months[i].atDay(1), months[i].atEndOfMonth(), format.format(months[i])) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

    private fun confirmClear(from: LocalDate?, to: LocalDate?, name: String) {
        val all = from == null && to == null
        val kinds = DataKind.entries.filter { all || it.dated }
        val now = store.snapshot()
        // What would go: everything that is no longer there after clearing.
        val left = now.clear(kinds.toSet(), from, to, ZoneId.systemDefault(), System.currentTimeMillis())
        val counts = kinds.associateWith { now.count(it) - left.count(it) }.filterValues { it > 0 }
        if (counts.isEmpty()) return toast(R.string.data_nothing)
        val chosen = counts.keys.toMutableSet()
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(R.string.data_clear_title, name), M.attr.textAppearanceHeadlineSmall)
            soft(getString(if (Sync.isOn(context)) R.string.data_clear_synced else R.string.data_clear_warning))
            for ((kind, n) in counts) {
                val box = CheckBox(context)
                box.isChecked = true
                row(0, kind.label, n.toString(), box).root.setOnClickListener { box.toggle() }
                box.setOnCheckedChangeListener { _, on -> if (on) chosen += kind else chosen -= kind }
            }
            button(getString(R.string.data_clear_now), R.drawable.ic_delete, top = 14) {
                if (chosen.isNotEmpty()) store.clear(chosen, from, to)
                Surfaces.update(this@DataActivity)
                dialog.dismiss()
                toast(R.string.data_cleared)
                render()
            }
        }
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val MAX_FILE = 64_000_000
    }
}
