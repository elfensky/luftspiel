package io.github.jqssun.airplay

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Turns on the launcher entry of [icon] and turns the others off (activity-alias in the manifest).
 * Android then removes the task that the old entry started, so call this only while the screen is not in use.
 */
fun Context.applyAppIcon(icon: String) {
    // the new one first: the launcher must never see the app without an entry
    Prefs.APP_ICONS.sortedByDescending { it == icon }.forEach {
        val byDefault = it == Prefs.APP_ICON.def
        val state = when {
            (it == icon) == byDefault -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            byDefault -> PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            else -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        val entry = ComponentName(this, "io.github.jqssun.airplay.Icon" + it.replaceFirstChar(Char::uppercase))
        packageManager.setComponentEnabledSetting(entry, state, PackageManager.DONT_KILL_APP)
    }
}
