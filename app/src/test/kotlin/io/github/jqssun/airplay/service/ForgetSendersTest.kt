package io.github.jqssun.airplay.service

import android.app.Application
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class, shadows = [ShadowNativeBridge::class],
    instrumentedPackages = ["io.github.jqssun.airplay.bridge"]
)
class ForgetSendersTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    // the names that native_bridge.cpp uses
    private val ownKey = context.filesDir.resolve("airplay.pem").apply { writeText("own key") }
    private val senders = context.filesDir.resolve("airplay.pem.clients").apply { writeText("key-1=\nkey-2=\n") }

    private val service by lazy { Robolectric.buildService(AirPlayService::class.java).create().get() }

    @Before
    fun setUp() {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
    }

    @After
    fun tearDown() { ShadowNativeBridge.onStop = {} }

    @Test
    fun `a stopped receiver forgets its senders and stays stopped`() {
        service.forgetPairedSenders()
        assertFalse(senders.exists())
        assertEquals("own key", ownKey.readText())
        assertEquals(ServerState.STOPPED, service.serverState.value)
    }

    @Test
    fun `a running receiver stops first, forgets, and runs again`() {
        service.startServer()
        var stops = 0
        // a sender that pairs in the last moment writes the file again
        ShadowNativeBridge.onStop = { stops++; senders.writeText("key-1=\nkey-2=\nkey-3=\n") }
        service.forgetPairedSenders()
        assertEquals(1, stops)
        assertFalse(senders.exists())
        assertTrue(ownKey.exists())
        assertEquals(ServerState.RUNNING, service.serverState.value)
    }

    @Test
    fun `the receiver gets the setting to ask for the PIN each time, off by default`() {
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        service.startServer()
        assertEquals(0, ShadowNativeBridge.pinEachTime)
        service.stopServer()
        Prefs.PIN_EACH_TIME.write(prefs, true)
        service.startServer()
        assertEquals(1, ShadowNativeBridge.pinEachTime)
        assertTrue("a change starts the receiver again", Prefs.PIN_EACH_TIME.restart)
    }
}
