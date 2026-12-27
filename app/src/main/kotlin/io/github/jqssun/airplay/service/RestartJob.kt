package io.github.jqssun.airplay.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.get

/**
 * Starts the receiver again when Android does not: after a crash dialog, Android removes the service.
 * The job exists from the start of the server to its stop, so its existence means "the receiver must run".
 */
class RestartJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        if (AirPlayService.running) return false
        val prefs = getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        if (!prefs[Prefs.RUN_IN_BACKGROUND] || _stoppedByUser()) {
            cancel(this)
            return false
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, AirPlayService::class.java).setAction(AirPlayService.ACTION_RESTART_SERVER))
        } catch (e: IllegalStateException) {
            // expected from Android 12 without "Display over other apps", and from Android 15 also with it:
            // the app has no window over other apps. The next try would get the same answer
            Log.i(TAG, "Android does not allow a start from the background: the receiver waits for the user")
            cancel(this)
        }
        return false
    }

    override fun onStopJob(params: JobParameters?) = false

    /** For example with "Stop" in the list of active apps, from Android 13. */
    private fun _stoppedByUser() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1)
            .firstOrNull()?.reason == ApplicationExitInfo.REASON_USER_REQUESTED

    companion object {
        private const val TAG = "RestartJob"
        private const val ID = 1
        // the shortest time that Android allows
        private const val INTERVAL_MS = 15 * 60_000L

        fun schedule(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(ID, ComponentName(context, RestartJob::class.java)).setPeriodic(INTERVAL_MS).build()
            )
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
