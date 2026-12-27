package io.github.jqssun.airplay

import android.Manifest
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.service.AirPlayService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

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

    @Test
    fun `a start that Android refuses does not stop the app`() {
        startAtBoot(true)
        // seen on Android 17: BOOT_COMPLETED after a force stop, without the right to start a service
        var refused = false
        val context = object : ContextWrapper(app) {
            override fun startForegroundService(service: Intent): ComponentName? {
                refused = true
                throw ForegroundServiceStartNotAllowedException("startForegroundService() not allowed")
            }
        }
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(refused)
    }

    /** The newest Android of Robolectric is 16, and Android 17 adds this permission. */
    private fun onAndroid17(test: () -> Unit) {
        val real = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.CINNAMON_BUN)
        try { test() } finally { ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", real) }
    }

    @Test
    fun `Android 17 - nothing starts before the user allows the local network`() = onAndroid17 {
        // Android sends BOOT_COMPLETED to a new app at its first start, so before the user can answer
        startAtBoot(true)
        val actions = listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        for (action in actions) assertNull(action, startedBy(action))
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        for (action in actions) assertEquals(action, AirPlayService.ACTION_START_SERVER, startedBy(action)?.action)
    }

    @Test
    fun `Android 17 - a start without the permission is not an error, so the answer of the user can start the server`() = onAndroid17 {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        val service = Robolectric.buildService(AirPlayService::class.java).create().get()
        service.startServer()
        // MainActivity starts the server after the permission only from this state
        assertEquals(AirPlayService.ServerState.STOPPED, service.serverState.value)
    }
}
