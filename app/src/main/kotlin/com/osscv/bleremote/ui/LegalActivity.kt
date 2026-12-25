package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.style.BulletSpan
import android.widget.CheckBox
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Lang
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as M

/** The privacy policy, the terms or the disclaimer, as they are in the app's files. */
class LegalActivity : ScreenActivity(R.string.privacy_title) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<MaterialToolbar>(R.id.toolbar).setTitle(paper.title)
    }

    enum class Paper(val file: String, @StringRes val title: Int, @DrawableRes val icon: Int) {
        TERMS("TERMS.md", R.string.terms_title, R.drawable.ic_check),
        DISCLAIMER("DISCLAIMER.md", R.string.disclaimer_title, R.drawable.ic_warning),
        PRIVACY("PRIVACY.md", R.string.privacy_title, R.drawable.ic_lock),
    }

    private val paper get() = Paper.entries.firstOrNull { it.name == intent?.getStringExtra(EXTRA_PAPER) } ?: Paper.PRIVACY

    override fun render() {
        content.removeAllViews()
        val text = assets.open(if (Lang.chinese) "zh/${paper.file}" else paper.file).bufferedReader().use { it.readText() }
        content.card(top = 4) {
            for (line in text.lines()) when {
                line.startsWith("# ") || line.isBlank() -> {}
                line.startsWith("## ") -> text(line.drop(3), M.attr.textAppearanceTitleMedium, top = 20).typeface = Typeface.DEFAULT_BOLD
                line.startsWith("- ") -> text(SpannableString(line.drop(2)).apply { setSpan(BulletSpan(context.dp(10)), 0, length, 0) }, top = 8)
                else -> text(line, top = 8)
            }
        }
    }

    companion object {
        /** Goes up when the terms or the policy change in a way the person should see. */
        const val VERSION = 4
        private const val EXTRA_PAPER = "paper"

        fun show(context: Context, paper: Paper) = context.startActivity(Intent(context, LegalActivity::class.java).putExtra(EXTRA_PAPER, paper.name))

        /** Asks once, before anything else is used. STOP keeps working behind it through the notification and widget. */
        fun askOnce(activity: BaseActivity, prefs: com.osscv.bleremote.data.Prefs): AlertDialog? {
            if (prefs.termsAccepted >= VERSION) return null
            lateinit var box: CheckBox
            val dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(if (prefs.termsAccepted == 0) R.string.legal_welcome else R.string.legal_changed)
                .setView(
                    androidx.core.widget.NestedScrollView(activity).apply {
                        addView(activity.column(24) {
                            for (line in resources.getStringArray(R.array.legal_points)) {
                                text(SpannableString(line).apply { setSpan(BulletSpan(context.dp(10)), 0, length, 0) }, top = 8)
                            }
                            for ((i, paper) in Paper.entries.withIndex()) row(paper.icon, context.getString(paper.title), top = if (i == 0) 12 else 0) { show(activity, paper) }
                            box = CheckBox(context).apply { setText(R.string.legal_agree) }
                            add(box, top = 4)
                        })
                    },
                )
                .setCancelable(false)
                .setPositiveButton(R.string.legal_go) { _, _ -> prefs.termsAccepted = VERSION }
                .setNegativeButton(R.string.legal_leave) { _, _ -> activity.finishAffinity() }
                .show()
            val go = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            go.isEnabled = false
            box.setOnCheckedChangeListener { _, on -> go.isEnabled = on }
            return dialog
        }
    }
}
