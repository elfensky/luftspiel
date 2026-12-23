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
        // both states explicit: Android removes the tasks of an entry only then, and an old one would not open again
        val state = if (it == icon) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val entry = ComponentName(this, "io.github.jqssun.airplay.Icon" + it.replaceFirstChar(Char::uppercase))
        packageManager.setComponentEnabledSetting(entry, state, PackageManager.DONT_KILL_APP)
    }
}
