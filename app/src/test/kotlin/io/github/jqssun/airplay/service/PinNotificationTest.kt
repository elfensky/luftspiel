package io.github.jqssun.airplay.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Counts the updates: Android drops those above 5 in one second. */
@Implements(NotificationManager::class)
class CountingNotifications : ShadowNotificationManager() {
    @Implementation
    override fun notify(tag: String?, id: Int, notification: Notification?) {
        count++
        super.notify(tag, id, notification)
    }

    companion object { var count = 0 }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class, shadows = [ShadowNativeBridge::class, CountingNotifications::class],
    instrumentedPackages = ["io.github.jqssun.airplay.bridge"]
)
class PinNotificationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `the PIN is in the notification after many connections in one moment`() {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        val service = Robolectric.buildService(AirPlayService::class.java).create().get()
        service.startServer()
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)

        CountingNotifications.count = 0
        repeat(10) { service.onConnectionInit(); service.onConnectionDestroy() }
        service.onConnectionInit()
        service.onDisplayPin("4821")
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)

        assertTrue("${CountingNotifications.count} updates", CountingNotifications.count in 1..5)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last()
        assertTrue(shown.extras.getString(Notification.EXTRA_TEXT)!!.contains("4821"))
        service.stopServer()
        assertEquals(AirPlayService.ServerState.STOPPED, service.serverState.value)
    }
}
