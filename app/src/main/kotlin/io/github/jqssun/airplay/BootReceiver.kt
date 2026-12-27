package io.github.jqssun.airplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.RestartJob

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED && // an update stops the running server
            intent.action != "android.intent.action.QUICKBOOT_POWERON") return

        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        if (!prefs[Prefs.BOOT_AUTO_START]) {
            // the job stays through an update and would start the server later
            if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) RestartJob.cancel(context)
            return
        }
        // Android sends BOOT_COMPLETED also at the first start of a new app, before the user can answer.
        // MainActivity starts the server after the answer.
        if (!context.hasLocalNetwork()) return

        val serviceIntent = Intent(context, AirPlayService::class.java)
            .setAction(AirPlayService.ACTION_START_SERVER)
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: IllegalStateException) {
            // Android can refuse this after a force stop. MainActivity starts the server when the user opens the app.
            Log.w("BootReceiver", "Android refused to start the receiver", e)
        }
    }
}
