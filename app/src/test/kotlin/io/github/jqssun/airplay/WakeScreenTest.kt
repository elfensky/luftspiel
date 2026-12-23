package io.github.jqssun.airplay

import android.content.Intent
import io.github.jqssun.airplay.service.AirPlayService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(application = AirPlayApp::class)
class WakeScreenTest {
    private fun wakes() = ShadowPowerManager.getLatestWakeLock()?.let { it.isHeld && org.robolectric.Shadows.shadowOf(it).tag.endsWith("airplay-wake") } ?: false

    @Test
    fun `a sender ends the screen saver when the app is already open, a user start does not`() {
        // Robolectric's screen is interactive, and Android says the same while the screen saver runs
        val screen = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(false, wakes())
        screen.newIntent(Intent())
        assertEquals(false, wakes())
        screen.newIntent(Intent().putExtra(AirPlayService.EXTRA_AUTO_LAUNCH, true))
        assertEquals(true, wakes())
    }
}
