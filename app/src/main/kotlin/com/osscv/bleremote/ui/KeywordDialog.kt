package com.osscv.bleremote.ui

import com.osscv.bleremote.R
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.VoiceAction
import com.osscv.bleremote.core.VoiceCommands
import com.osscv.bleremote.core.VoiceKeyword
import com.osscv.bleremote.data.Prefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Makes a voice keyword: first the word, then what it does. */
object KeywordDialog {
    fun show(activity: BaseActivity, prefs: Prefs, onDone: () -> Unit) {
        Dialogs.answer(activity, activity.getString(R.string.voice_add_title)) { phrase ->
            val existing = prefs.voiceKeywords
            val problem = VoiceCommands.problem(phrase, existing)
            if (problem != null) {
                MaterialAlertDialogBuilder(activity).setMessage(problem).setPositiveButton(android.R.string.ok, null).show()
                return@answer
            }
            val actions = listOf(
                activity.getString(R.string.guide_pause) to VoiceAction.Pause,
                activity.getString(R.string.guide_continue) to VoiceAction.Resume,
                activity.getString(R.string.refine_stronger) to VoiceAction.More,
                activity.getString(R.string.refine_softer) to VoiceAction.Less,
                activity.getString(R.string.act_stop) to VoiceAction.Stop,
            ) + Targets.options(activity).map { (target, label) ->
                label to when (target) {
                    is StartTarget.Mode -> VoiceAction.Level(target.mode)
                    is StartTarget.Scene -> VoiceAction.Scene(target.sceneId)
                    is StartTarget.Program -> VoiceAction.Play(target)
                }
            }
            MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.voice_does, phrase))
                .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                    prefs.voiceKeywords = existing + VoiceKeyword(phrase.trim(), actions[which].second.encode())
                    onDone()
                }
                .show()
        }
    }
}
