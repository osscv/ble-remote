package com.osscv.bleremote.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Rule
import com.osscv.bleremote.core.RuleBook
import com.osscv.bleremote.core.RuleScope
import com.osscv.bleremote.core.Skill
import com.osscv.bleremote.core.SkillFile
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.data.UserStore
import java.util.UUID

/** What the AI knows how to do, and what it has to keep to. */
class SkillsActivity : ScreenActivity(R.string.skills_rules) {

    private val store by lazy { UserStore.get(this) }

    private val file = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) import(uri) }

    override fun render() {
        content.removeAllViews()
        content.header(getString(R.string.rules_title), getString(R.string.rule_new), R.drawable.ic_add, top = 0) { rule(null) }
        content.card(top = 2) {
            soft(getString(R.string.rules_text), top = 0)
            val rules = store.rules.value
            for (r in rules) {
                val on = com.google.android.material.materialswitch.MaterialSwitch(context)
                on.isChecked = r.on
                on.contentDescription = r.text
                on.setOnCheckedChangeListener { _, checked -> store.saveRule(r.copy(on = checked)) }
                row(R.drawable.ic_shield, r.text, listOfNotNull(where(r), understood(r)).joinToString(" · "), on, top = 4) { rule(r) }
            }
            if (rules.isEmpty()) {
                text(getString(R.string.rule_ideas), M.attr.textAppearanceTitleSmall, top = 12)
                suggestions(resources.getStringArray(R.array.rule_ideas).map { it to it }) {
                    store.saveRule(Rule(UUID.randomUUID().toString(), it))
                    render()
                }
            }
        }
        content.header(getString(R.string.skills_title), getString(R.string.skill_new), R.drawable.ic_add) { skill(null) }
        content.card(top = 2) {
            soft(getString(R.string.skills_text), top = 0)
            for (s in store.skills.value) {
                val edit = iconButton(if (s.on) R.drawable.ic_check else R.drawable.ic_add, getString(if (s.on) R.string.skill_turn_off else R.string.skill_turn_on, s.name)) {
                    store.saveSkill(s.copy(on = !s.on))
                    render()
                }
                row(R.drawable.ic_skill, s.name, if (!s.on) getString(R.string.skill_off) else if (s.always) getString(R.string.skill_always) else s.description, edit, top = 6) { skill(s) }.subtitle.maxLines = 2
            }
        }
        content.buttons(
            makeButton(getString(R.string.skill_file), R.drawable.ic_import, Kind.TONAL) { file.launch(arrayOf("text/*", "application/octet-stream")) },
            makeButton(getString(R.string.skill_paste), R.drawable.ic_edit, Kind.TONAL) { Dialogs.paste(this, getString(R.string.skill_paste)) { add(it) } },
            top = 12,
        )
        content.soft(getString(R.string.skills_help), top = 10)
    }

    private fun where(r: Rule): String = when (r.scope) {
        RuleScope.EVERYWHERE -> getString(R.string.rule_everywhere)
        RuleScope.CHAT -> store.chat(r.target)?.let { getString(R.string.rule_in_chat, it.title.ifBlank { getString(R.string.chat_untitled) }) } ?: getString(R.string.rule_gone)
        RuleScope.PERSONA -> store.personas.value.firstOrNull { it.id == r.target }?.name ?: getString(R.string.rule_gone)
    }

    /** What the app itself will keep to, so the person can see whether it was understood. */
    private fun understood(r: Rule): String? = RuleBook.limits(listOf(r)).points(prefs.modeNames).takeIf { it.isNotEmpty() }?.let { getString(R.string.rule_kept, it.joinToString(comma)) }

    private fun rule(rule: Rule?) {
        var draft = rule ?: Rule(UUID.randomUUID().toString(), "")
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(if (rule == null) R.string.rule_new else R.string.rule_change), M.attr.textAppearanceHeadlineSmall)
            val input = field(getString(R.string.rule_hint), draft.text, Rule.MAX_TEXT, lines = 4)
            soft(getString(R.string.rule_help))
            text(getString(R.string.rule_where), M.attr.textAppearanceTitleMedium, top = 14)
            val chats = store.chats.value.take(8)
            val options = listOf(getString(R.string.rule_everywhere) to (RuleScope.EVERYWHERE to null as String?)) +
                store.personas.value.map { getString(R.string.rule_with, it.name) to (RuleScope.PERSONA to it.id) } +
                chats.map { getString(R.string.rule_in_chat, it.title.ifBlank { getString(R.string.chat_untitled) }) to (RuleScope.CHAT to it.id) }
            choice(options, draft.scope to draft.target) { (scope, target) -> draft = draft.copy(scope = scope, target = target) }
            button(getString(R.string.save), R.drawable.ic_check, top = 14) {
                val words = input.text.toString().trim()
                if (words.isEmpty()) {
                    (input.parent?.parent as? com.google.android.material.textfield.TextInputLayout)?.error = getString(R.string.rule_missing)
                    return@button
                }
                store.saveRule(draft.copy(text = words))
                dialog.dismiss()
                render()
            }
            if (rule != null) button(getString(R.string.delete), R.drawable.ic_delete, Kind.DELETE, top = 4) {
                store.deleteRule(rule.id)
                dialog.dismiss()
                render()
            }
        }
    }

    private fun skill(skill: Skill?) {
        var draft = skill ?: Skill(UUID.randomUUID().toString(), "", "", "")
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(if (skill == null) R.string.skill_new else R.string.skill_change), M.attr.textAppearanceHeadlineSmall)
            val name = field(getString(R.string.skill_name), draft.name, Skill.MAX_NAME)
            val about = field(getString(R.string.skill_when), draft.description, Skill.MAX_DESCRIPTION, lines = 3)
            val how = field(getString(R.string.skill_how), draft.instructions, Skill.MAX_TEXT, lines = 10)
            switchRow(R.drawable.ic_auto_awesome, getString(R.string.skill_always), getString(R.string.skill_always_text), draft.always, top = 8) { draft = draft.copy(always = it) }
            button(getString(R.string.save), R.drawable.ic_check, top = 14) {
                val done = draft.copy(name = name.text.toString(), description = about.text.toString(), instructions = how.text.toString()).tidy()
                val problem = done.problem()
                if (problem != null) {
                    Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
                    return@button
                }
                store.saveSkill(done)
                dialog.dismiss()
                render()
            }
            if (skill != null) buttons(
                makeButton(getString(R.string.share), R.drawable.ic_share, Kind.TEXT) { ShareSheet.shareText(this@SkillsActivity, SkillFile.write(skill), "skill.md", "text/markdown") },
                makeButton(getString(if (skill.builtIn) R.string.reset_name else R.string.delete), R.drawable.ic_delete, Kind.DELETE) {
                    store.deleteSkill(skill.id)
                    dialog.dismiss()
                    render()
                },
                top = 4,
            )
        }
    }

    private fun import(uri: Uri) = add(ShareSheet.readFile(this, uri).orEmpty())

    /** Someone else's file: its whole text is shown before it is kept, because the AI will follow it. */
    private fun add(text: String) {
        val skill = SkillFile.parse(text, UUID.randomUUID().toString(), System.currentTimeMillis())
        if (skill == null) {
            Toast.makeText(this, R.string.skill_unreadable, Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.skill_add, skill.name))
            .setMessage(listOf(skill.description, skill.instructions, getString(R.string.skill_add_note)).filter { it.isNotBlank() }.joinToString("\n\n"))
            .setPositiveButton(R.string.add) { _, _ ->
                store.saveSkill(skill)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        fun intent(context: android.content.Context) = Intent(context, SkillsActivity::class.java)
    }
}
