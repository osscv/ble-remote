package com.osscv.bleremote.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Lang
import com.osscv.bleremote.core.Language
import com.osscv.bleremote.service.RunNotifications
import com.osscv.bleremote.surfaces.Surfaces
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap

/**
 * The language of the app: the phone's, or one chosen in Settings. From Android 13 on the
 * phone keeps the choice itself (it is also in the phone's settings, under App languages);
 * before that every screen, service and the app itself are [wrap]ped.
 */
object AppLanguage {
    /** As the phone. */
    const val PHONE = ""
    const val ENGLISH = "en"
    const val CHINESE = "zh-CN"

    private val byPhone = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private val wrapped: MutableSet<Context> = Collections.newSetFromMap(WeakHashMap())

    fun chosen(context: Context): String {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) PHONE else it[0].toLanguageTag() }
        } else {
            saved(context)
        }
        return when {
            tag.startsWith("zh") -> CHINESE
            tag.startsWith("en") -> ENGLISH
            else -> PHONE
        }
    }

    /** The screens are made anew afterwards: by the phone, or by the caller when this returns true. */
    fun choose(context: Context, tag: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
            return false
        }
        prefs(context).edit().putString(KEY, tag).apply()
        val locale = locale(tag)
        Locale.setDefault(locale)
        // What is running already, such as the notification of a session, changes with it.
        for (c in synchronized(wrapped) { wrapped.toList() }) {
            val config = Configuration(c.resources.configuration).apply { setLocale(locale) }
            @Suppress("DEPRECATION")
            c.resources.updateConfiguration(config, c.resources.displayMetrics)
        }
        follow(context.applicationContext)
        return true
    }

    /** For attachBaseContext: [base] in the chosen language. */
    fun wrap(base: Context): Context {
        if (byPhone) return base
        val tag = saved(base)
        val locale = locale(tag)
        val context = if (tag == PHONE) {
            base
        } else {
            Locale.setDefault(locale)
            // Only the language is set; 0 leaves the text size as the phone has it.
            base.createConfigurationContext(Configuration().apply { fontScale = 0f; setLocale(locale) })
        }
        synchronized(wrapped) { wrapped += context }
        return context
    }

    /** Lets everything outside of the string resources speak the language [context] is in. */
    fun follow(context: Context) {
        val now = if (context.getString(R.string.lang) == Language.CHINESE.tag) Language.CHINESE else Language.ENGLISH
        if (Lang.current == now) return
        Lang.current = now
        // Names of built-in things in what is already loaded.
        UserStore.translate()
        RecordStore.translate()
        RunNotifications.createChannel(context)
        Surfaces.update(context)
    }

    /** For speech: what is spoken to the app and by it. */
    val speech: String get() = if (Lang.chinese) CHINESE else Locale.getDefault().toLanguageTag()

    private fun locale(tag: String): Locale {
        val phone = Resources.getSystem().configuration.locales[0]
        return if (tag == PHONE || phone.language == tag.substringBefore('-') && tag == ENGLISH) phone else Locale.forLanguageTag(tag)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun saved(context: Context) = prefs(context).getString(KEY, PHONE) ?: PHONE
    private const val KEY = "language"
}
