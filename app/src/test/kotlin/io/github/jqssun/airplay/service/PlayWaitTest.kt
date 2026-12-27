package io.github.jqssun.airplay.service

import android.app.Application
import android.opengl.EGL14
import android.opengl.EGLSurface
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The native library is not here: this keeps the signals that the service sends to it. */
@Implements(NativeBridge::class)
class FakeNativeBridge {
    companion object {
        val ended = mutableListOf<Long>()
    }
    @Implementation protected fun nativeEndPlayWait(handle: Long) { ended += handle }
}

/** The sender waits for the answer to /play until the video is ready: a video that fails must end that wait. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [FakeNativeBridge::class], instrumentedPackages = ["io.github.jqssun.airplay.bridge"])
class PlayWaitTest {

    private val service by lazy {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        Robolectric.buildService(AirPlayService::class.java).create().get()
    }

    @Before
    fun setUp() {
        FakeNativeBridge.ended.clear()
        ReflectionHelpers.setField(service, "nativeHandle", 7L)
        service.onConnectionInit()
    }

    private fun play(address: String = "http://10.0.0.2/a.mp4") {
        service.onVideoPlay(address, 0f)
        assertEquals(emptyList<Long>(), FakeNativeBridge.ended)
    }

    @Test
    fun `a player error ends the wait`() {
        play()
        ReflectionHelpers.callInstanceMethod<AirPlayVideoPlayer>(service, "getAirPlayVideoPlayer").onEnded!!()
        assertEquals(listOf(7L), FakeNativeBridge.ended)
    }

    @Test
    fun `a stop on the TV ends the wait`() {
        play()
        service.stopVideoPlayback()
        assertEquals(listOf(7L), FakeNativeBridge.ended)
    }

    @Test
    fun `an address that answers 404 fails at the first try`() {
        val tries = AtomicInteger()
        ServerSocket(0).use { server ->
            thread {
                runCatching {
                    while (true) server.accept().use {
                        val request = it.getInputStream().bufferedReader()
                        while (!request.readLine().isNullOrEmpty()) Unit
                        tries.incrementAndGet()
                        it.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                }
            }
            play("http://127.0.0.1:${server.localPort}/gone.mp4")
            val limit = System.nanoTime() + 20_000_000_000
            while (FakeNativeBridge.ended.isEmpty() && System.nanoTime() < limit) {
                ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
                Thread.sleep(20)
            }
        }
        assertEquals(Pair(listOf(7L), 1), Pair(FakeNativeBridge.ended, tries.get()))
    }
}
