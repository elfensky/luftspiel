package io.github.jqssun.airplay

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Turns on the launcher entry of [icon], [minimal] without the name in its TV banner, and turns the others off
 * (activity-alias in the manifest). Android then removes the task that the old entry started, so call this only
 * while the screen is not in use.
 */
fun Context.applyAppIcon(icon: String, minimal: Boolean) {
    fun entry(icon: String, minimal: Boolean) = "Icon" + icon.replaceFirstChar(Char::uppercase) + if (minimal) "Minimal" else ""
    val wanted = entry(icon, minimal)
    // the new one first: the launcher must never see the app without an entry
    Prefs.APP_ICONS.flatMap { listOf(entry(it, false), entry(it, true)) }.sortedByDescending { it == wanted }.forEach {
        // both states explicit: Android removes the tasks of an entry only then, and an old one would not open again
        val state = if (it == wanted) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        packageManager.setComponentEnabledSetting(ComponentName(this, "io.github.jqssun.airplay.$it"), state, PackageManager.DONT_KILL_APP)
    }
}
