package com.osscv.bleremote.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.CheckBox
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.OwnWheel
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.RecordCodec
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.ShareBundle
import com.osscv.bleremote.core.ShareCodec
import com.osscv.bleremote.core.SharedSettings
import com.osscv.bleremote.core.colon
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.surfaces.Surfaces
import java.io.File
import java.time.ZoneId
import java.util.UUID

/** Giving programs, mode names and settings to someone else, or keeping them as a backup. */
object ShareSheet {

    fun show(activity: MainActivity, onImported: () -> Unit) {
        val store = ProgramStore(activity)
        val prefs = Prefs(activity)
        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(
            activity.column(24) {
                text(context.getString(R.string.share_title), M.attr.textAppearanceHeadlineSmall)
                soft(context.getString(R.string.share_text))
                row(R.drawable.ic_share, context.getString(R.string.share_programs), context.getString(R.string.share_programs_text, store.all().size), top = 12) {
                    dialog.dismiss()
                    val programs = store.all().map { it.spec }
                    if (programs.isEmpty()) toast(activity, R.string.share_nothing) else sendFile(activity, ShareBundle(programs = programs, modeNames = names(prefs)), "programs")
                }
                row(R.drawable.ic_library, context.getString(R.string.share_backup), context.getString(R.string.share_backup_text)) {
                    dialog.dismiss()
                    sendFile(activity, backup(activity), "backup")
                }
                divider()
                row(R.drawable.ic_import, context.getString(R.string.import_file), context.getString(R.string.import_file_text)) {
                    dialog.dismiss()
                    activity.pickImport(onImported)
                }
                row(R.drawable.ic_edit, context.getString(R.string.import_code), context.getString(R.string.import_code_text)) {
                    dialog.dismiss()
                    Dialogs.paste(activity, activity.getString(R.string.import_code)) { offer(activity, it, onImported) }
                }
            },
        )
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    /** One program as a text code, which fits in any chat. */
    fun shareProgram(activity: Activity, spec: ProgramSpec) = shareCode(activity, spec.name, ShareBundle(programs = listOf(spec)))

    fun shareCode(activity: Activity, name: String, bundle: ShareBundle) {
        val text = activity.getString(R.string.share_message, name, ShareCodec.toCode(bundle))
        send(activity, Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))
    }

    fun shareFile(activity: Activity, bundle: ShareBundle, name: String) = sendFile(activity, bundle, name)

    fun exportRecords(activity: Activity, records: List<SessionRecord>) =
        sendText(activity, RecordCodec.csv(records, ZoneId.systemDefault()), "records.csv", "text/csv")

    private fun names(prefs: Prefs) = (1..Command.MODE_COUNT).associateWith { prefs.modeName(it) }.filterValues { it.isNotBlank() }

    private fun backup(activity: Activity): ShareBundle {
        val prefs = Prefs(activity)
        return ShareBundle(
            programs = ProgramStore(activity).all().map { it.spec },
            modeNames = names(prefs),
            settings = SharedSettings(prefs.runMinutes, prefs.pauseMinutes, prefs.maxSessionMinutes, prefs.shakeToStop, prefs.stopOnScreenOff),
            deviceId = prefs.deviceId.hex,
        )
    }

    private fun sendFile(activity: Activity, bundle: ShareBundle, name: String) =
        sendText(activity, ShareCodec.toFile(bundle), "ble-remote-$name.json", "application/json")

    fun shareText(activity: Activity, text: String, name: String, type: String) = sendText(activity, text, name, type)

    private fun sendText(activity: Activity, text: String, name: String, type: String) {
        val folder = File(activity.cacheDir, "shared").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val file = File(folder, name).apply { writeText(text) }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        send(
            activity,
            Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .also { it.clipData = ClipData.newRawUri(null, uri) },
        )
    }

    fun sharePicture(activity: Activity, picture: android.graphics.Bitmap, name: String) {
        val folder = File(activity.cacheDir, "shared").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val file = File(folder, name)
        file.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        send(
            activity,
            Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .also { it.clipData = ClipData.newRawUri(null, uri) },
        )
    }

    private fun send(activity: Activity, intent: Intent) {
        try {
            activity.startActivity(Intent.createChooser(intent, null))
        } catch (_: ActivityNotFoundException) {
            toast(activity, R.string.share_failed)
        }
    }

    fun readFile(activity: Activity, uri: Uri): String? = runCatching {
        activity.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArray(1_000_001)
            var n = 0
            while (n < bytes.size) {
                val r = input.read(bytes, n, bytes.size - n)
                if (r < 0) break
                n += r
            }
            if (n == bytes.size) null else String(bytes, 0, n)
        }
    }.getOrNull()

    /** Shows what is inside and adds only what is ticked. Nothing is started. */
    fun offer(activity: BaseActivity, text: String?, onImported: () -> Unit) {
        val imported = text?.let(ShareCodec::read)
        if (imported == null) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.import_failed)
                .setMessage(R.string.import_failed_text)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val bundle = imported.bundle
        val prefs = Prefs(activity)
        val dialog = BottomSheetDialog(activity)
        val chosen = bundle.programs.toMutableSet()
        var usePersonas = true
        var useChats = true
        var useWheels = true
        var useNames = bundle.programs.isEmpty() && bundle.personas.isEmpty() && bundle.chats.isEmpty() && bundle.wheels.isEmpty()
        var useSettings = false
        var useDevice = false
        dialog.setContentView(
            androidx.core.widget.NestedScrollView(activity).apply {
                addView(
                    activity.column(24) {
                        text(context.getString(R.string.import_title), M.attr.textAppearanceHeadlineSmall)
                        soft(context.getString(R.string.import_text))
                        for (spec in bundle.programs) {
                            val box = CheckBox(context)
                            box.isChecked = true
                            val row = row(iconFor(spec), spec.name, spec.describe(prefs.modeNames), box, top = 6)
                            row.subtitle.maxLines = 2
                            row.root.setOnClickListener { box.toggle() }
                            box.setOnCheckedChangeListener { _, on -> if (on) chosen += spec else chosen -= spec }
                        }
                        fun extra(show: Boolean, icon: Int, title: Int, detail: String, start: Boolean, set: (Boolean) -> Unit) {
                            if (!show) return
                            val box = CheckBox(context)
                            box.isChecked = start
                            row(icon, context.getString(title), detail, box, top = 6).root.setOnClickListener { box.toggle() }
                            box.setOnCheckedChangeListener { _, on -> set(on) }
                        }
                        extra(bundle.personas.isNotEmpty(), R.drawable.ic_person, R.string.import_personas, bundle.personas.joinToString("\n") { it.name + colon + PersonaSheet.describe(it) }, true) { usePersonas = it }
                        extra(bundle.wheels.isNotEmpty(), R.drawable.ic_wheel, R.string.import_wheels, bundle.wheels.joinToString("\n") { w -> w.name + colon + w.fields.joinToString(comma) { it.label } }, true) { useWheels = it }
                        extra(bundle.chats.isNotEmpty(), R.drawable.ic_voice, R.string.import_chats, bundle.chats.joinToString("\n") { it.title }, true) { useChats = it }
                        extra(bundle.modeNames.isNotEmpty(), R.drawable.ic_edit, R.string.import_names, bundle.modeNames.toSortedMap().entries.joinToString(comma) { activity.getString(R.string.mode_named, it.key, it.value) }, useNames) { useNames = it }
                        extra(bundle.settings != null, R.drawable.ic_settings, R.string.import_settings, context.getString(R.string.import_settings_text), false) { useSettings = it }
                        extra(bundle.deviceId != null, R.drawable.ic_stat_remote, R.string.import_device, bundle.deviceId.orEmpty(), false) { useDevice = it }
                        if (imported.skipped > 0) soft(context.resources.getQuantityString(R.plurals.import_skipped, imported.skipped, imported.skipped), top = 8)
                        button(context.getString(R.string.import_add), R.drawable.ic_check, top = 16) {
                            val store = ProgramStore(activity)
                            chosen.forEach { store.save(null, it) }
                            val user = UserStore.get(activity)
                            // New ids, so something of the person's own is never replaced.
                            val ids = if (usePersonas) bundle.personas.associate { it.id to UUID.randomUUID().toString() } else emptyMap()
                            if (usePersonas) bundle.personas.forEach { user.savePersona(it.copy(id = ids.getValue(it.id))) }
                            if (useWheels) prefs.wheels = (bundle.wheels.map { it.copy(id = UUID.randomUUID().toString()) } + prefs.wheels).take(OwnWheel.MAX)
                            if (useChats) bundle.chats.forEach {
                                user.saveChat(it.copy(id = UUID.randomUUID().toString(), persona = ids[it.persona] ?: it.persona, changedAt = System.currentTimeMillis()))
                            }
                            if (useNames) bundle.modeNames.forEach { (n, name) -> prefs.setModeName(n, name) }
                            if (useSettings) bundle.settings?.let {
                                prefs.runMinutes = it.runMinutes
                                prefs.pauseMinutes = it.pauseMinutes
                                prefs.maxSessionMinutes = it.maxSessionMinutes
                                prefs.shakeToStop = it.shakeToStop
                                prefs.stopOnScreenOff = it.stopOnScreenOff
                            }
                            if (useDevice) com.osscv.bleremote.core.DeviceId.parse(bundle.deviceId)?.let { prefs.deviceId = it }
                            Surfaces.update(activity)
                            dialog.dismiss()
                            toast(activity, R.string.import_done)
                            onImported()
                        }
                    },
                )
            },
        )
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun toast(activity: Activity, text: Int) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
}
