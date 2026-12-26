package io.github.jqssun.airplay

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.service.AirPlayService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BootReceiverTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** Sends the broadcast through the manifest, as Android does. */
    private fun startedBy(action: String): Intent? {
        app.sendBroadcast(Intent(action).setPackage(app.packageName))
        ShadowLooper.idleMainLooper()
        return shadowOf(app).nextStartedService
    }

    private fun startAtBoot(on: Boolean) =
        app.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE).edit().putBoolean("boot_auto_start", on).commit()

    @Test
    fun `the server starts after a boot and after an app update`() {
        startAtBoot(true)
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            assertEquals(action, AirPlayService.ACTION_START_SERVER, startedBy(action)?.action)
        }
    }

    @Test
    fun `nothing starts when start at boot is off`() {
        startAtBoot(false)
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            assertNull(action, startedBy(action))
        }
    }
}
