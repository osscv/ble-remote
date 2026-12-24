package com.osscv.bleremote.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.osscv.bleremote.R
import com.osscv.bleremote.sense.SpeechListener
import com.google.android.material.textfield.TextInputLayout
import java.util.Locale

/** A microphone on a text field, for when typing is not possible. */
object VoiceInput {

    /** What is said is added to what the field already holds. */
    fun attach(layout: TextInputLayout, input: EditText) {
        val activity = layout.context.activity() ?: return
        if (!SpeechListener.available(activity)) return
        layout.endIconMode = TextInputLayout.END_ICON_CUSTOM
        layout.setEndIconDrawable(R.drawable.ic_mic)
        layout.setEndIconContentDescription(R.string.assistant_speak)
        var listener: SpeechListener? = null
        val hint = layout.hint
        fun shown(on: Boolean) {
            layout.setEndIconDrawable(if (on) R.drawable.ic_stop else R.drawable.ic_mic)
            layout.setEndIconContentDescription(if (on) R.string.stop else R.string.assistant_speak)
            layout.hint = if (on) layout.context.getString(R.string.assistant_listening) else hint
            if (!on) listener = null
        }
        layout.setEndIconOnClickListener {
            listener?.let { l ->
                l.stop()
                return@setEndIconOnClickListener
            }
            withMicrophone(activity) {
                listener = SpeechListener(
                    activity, continuous = false, language = Locale.getDefault().toLanguageTag(),
                    onText = { said -> add(input, said) },
                    onState = ::shown,
                ).also { it.start() }
            }
        }
        layout.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                listener?.stop()
            }
        })
    }

    private fun add(input: EditText, said: String) {
        val text = input.text ?: return
        // A selected text (the old name, for example) is replaced.
        val from = minOf(input.selectionStart, input.selectionEnd)
        val to = maxOf(input.selectionStart, input.selectionEnd)
        if (from in 0 until to) {
            text.replace(from, to, said)
        } else {
            val space = if (text.isEmpty() || text.last().isWhitespace()) "" else " "
            text.append(space + said)
        }
        input.setSelection(text.length)
    }

    /** Runs [action] once the microphone may be used, asking when needed. */
    fun withMicrophone(activity: ComponentActivity, action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
            return
        }
        var remove = {}
        val ask = activity.activityResultRegistry.register("microphone-${counter++}", ActivityResultContracts.RequestPermission()) { granted ->
            remove()
            if (granted) action() else Toast.makeText(activity, R.string.voice_no_permission, Toast.LENGTH_LONG).show()
        }
        remove = ask::unregister
        ask.launch(Manifest.permission.RECORD_AUDIO)
    }

    private var counter = 0

    private tailrec fun Context.activity(): ComponentActivity? = when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }
}
