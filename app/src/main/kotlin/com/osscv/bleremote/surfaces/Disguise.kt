package com.osscv.bleremote.surfaces

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.osscv.bleremote.R
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.ui.MainActivity

/** The names and icons the app can go by. Android only allows ones that came with the app. */
enum class AppLook(val component: String?, @StringRes val label: Int, @DrawableRes val icon: Int) {
    STANDARD("Standard", R.string.app_name, R.mipmap.ic_launcher),
    NOTES("Notes", R.string.look_notes, R.mipmap.ic_look_notes),
    CLOCK("Clock", R.string.look_clock, R.mipmap.ic_look_clock),
    WEATHER("Weather", R.string.look_weather, R.mipmap.ic_look_weather),
    MUSIC("Music", R.string.look_music, R.mipmap.ic_look_music),
    FITNESS("Fitness", R.string.look_fitness, R.mipmap.ic_look_fitness),
    TOOLS("Tools", R.string.look_tools, R.mipmap.ic_look_tools),
    PLANNER("Planner", R.string.look_planner, R.mipmap.ic_look_planner),
    BOOKS("Books", R.string.look_books, R.mipmap.ic_look_books),
    HIDDEN(null, R.string.look_hidden, 0),
}

object Disguise {

    private fun component(context: Context, look: AppLook) = look.component?.let { ComponentName(context.packageName, "com.osscv.bleremote.look.$it") }

    fun current(context: Context): AppLook = AppLook.entries.firstOrNull { look ->
        val c = component(context, look) ?: return@firstOrNull false
        when (context.packageManager.getComponentEnabledSetting(c)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> look == AppLook.STANDARD
            else -> false
        }
    } ?: AppLook.HIDDEN

    /** The new one first, so the app is never without an entry in between. */
    fun use(context: Context, look: AppLook) {
        val pm = context.packageManager
        component(context, look)?.let { pm.setComponentEnabledSetting(it, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP) }
        for (other in AppLook.entries) if (other != look) {
            component(context, other)?.let { pm.setComponentEnabledSetting(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
        }
    }

    /** What the app calls itself inside: the person's own name, or that of the icon. */
    fun name(context: Context): String =
        Prefs(context).ownAppName ?: current(context).takeIf { it != AppLook.HIDDEN }?.let { context.getString(it.label) } ?: context.getString(R.string.app_name)

    fun canPin(context: Context) = context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    /** Asks the home screen to add an icon with the person's own name and picture. */
    fun pin(context: Context, name: String, picture: Bitmap?): Boolean {
        val shortcut = ShortcutInfo.Builder(context, "own-${System.currentTimeMillis()}")
            .setShortLabel(name)
            .setIcon(if (picture != null) Icon.createWithAdaptiveBitmap(picture) else Icon.createWithResource(context, current(context).icon.takeIf { it != 0 } ?: R.mipmap.ic_launcher))
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
            .build()
        return runCatching { context.getSystemService(ShortcutManager::class.java).requestPinShortcut(shortcut, null) }.getOrDefault(false)
    }
}
