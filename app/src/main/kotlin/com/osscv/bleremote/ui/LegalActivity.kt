package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.style.BulletSpan
import android.widget.CheckBox
import androidx.appcompat.app.AlertDialog
import com.osscv.bleremote.R
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as M

/** The privacy policy or the terms, as they are in the app's files. */
class LegalActivity : ScreenActivity(R.string.privacy_title) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (terms) findViewById<MaterialToolbar>(R.id.toolbar).setTitle(R.string.terms_title)
    }

    private val terms get() = intent?.getBooleanExtra(EXTRA_TERMS, false) == true

    override fun render() {
        content.removeAllViews()
        val text = assets.open(if (terms) "TERMS.md" else "PRIVACY.md").bufferedReader().use { it.readText() }
        content.card(top = 4, padding = 20) {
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
        const val VERSION = 1
        private const val EXTRA_TERMS = "terms"

        fun show(context: Context, terms: Boolean) = context.startActivity(Intent(context, LegalActivity::class.java).putExtra(EXTRA_TERMS, terms))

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
                            buttons(
                                context.makeButton(context.getString(R.string.privacy_title), kind = Kind.TEXT) { show(activity, false) },
                                context.makeButton(context.getString(R.string.terms_title), kind = Kind.TEXT) { show(activity, true) },
                                top = 8,
                            )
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
