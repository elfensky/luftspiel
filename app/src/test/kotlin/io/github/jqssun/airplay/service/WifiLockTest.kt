package io.github.jqssun.airplay.service

import android.app.Application
import android.net.wifi.WifiManager
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWifiManager
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Robolectric does not tell the mode of a lock. */
@Implements(WifiManager::class)
class WifiModes : ShadowWifiManager() {
    @Implementation
    override fun createWifiLock(mode: Int, tag: String): WifiManager.WifiLock {
        modes += mode
        return super.createWifiLock(mode, tag)
    }

    companion object { val modes = mutableListOf<Int>() }
}

@Implements(WifiManager.WifiLock::class)
class RefusedLock {
    @Implementation fun setReferenceCounted(counted: Boolean) = Unit
    @Implementation fun acquire(): Unit = throw UnsupportedOperationException("Exceeded maximum number of wifi locks")
    @Implementation fun release() = Unit
    @Implementation fun isHeld() = false
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WifiLockTest {
    private val service by lazy {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        // androidx asks for it before Android 13, and Robolectric does not give an app its own permissions
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        Robolectric.buildService(AirPlayService::class.java).create().get()
    }

    private val held get() = shadowOf(service.applicationContext.getSystemService(WifiManager::class.java)).activeLockCount

    @Test
    @Config(sdk = [28, 36])
    fun `Wi-Fi stays awake from the first sender to the last`() {
        assertEquals(0, held)
        service.onConnectionInit()
        assertEquals(1, held)
        service.onConnectionInit()
        service.onConnectionDestroy()
        assertEquals(1, held)
        service.onConnectionDestroy()
        assertEquals(0, held)
        service.onConnectionInit()
        assertEquals(1, held)
    }

    @Test
    fun `Stop lets Wi-Fi sleep, also with a sender`() {
        service.onConnectionInit()
        service.stopServer()
        assertEquals(0, held)
    }

    private fun modes(): List<Int> {
        WifiModes.modes.clear()
        service.onConnectionInit()
        return WifiModes.modes.toList()
    }

    @Test
    @Config(sdk = [28], shadows = [WifiModes::class])
    fun `Android 9 has only the old mode`() = assertEquals(listOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF), modes())

    @Test
    @Config(sdk = [34], shadows = [WifiModes::class])
    fun `Android 14 has only the low-latency mode`() = assertEquals(listOf(WifiManager.WIFI_MODE_FULL_LOW_LATENCY), modes())

    @Test
    @Config(shadows = [RefusedLock::class])
    fun `a sender can play when Android refuses the lock`() {
        service.onConnectionInit()
        assertEquals(1, service.connectionCount.value)
        service.onConnectionDestroy()
        assertEquals(0, service.connectionCount.value)
    }
}
