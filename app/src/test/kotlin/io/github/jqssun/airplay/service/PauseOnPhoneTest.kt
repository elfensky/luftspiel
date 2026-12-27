package io.github.jqssun.airplay.service

import android.app.Application
import android.opengl.EGL14
import android.opengl.EGLSurface
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** A pause, a skip and a seek on the sender all start with a flush of the sound. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PauseOnPhoneTest {

    private val service by lazy {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        Robolectric.buildService(AirPlayService::class.java).create().get().apply { onConnectionInit() }
    }

    private val playing get() = service.playing.value

    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun playMusic(atSeconds: Long = 60) {
        service.onAudioFormat(2, 352, false)
        service.onProgress(0, atSeconds * 44100, 180 * 44100)
        pass(3_000)
    }

    @Test
    fun `a pause on the phone shows before the sender closes the sound, and play continues from there`() {
        playMusic()
        service.onAudioFlush()
        pass(400)
        assertFalse(playing)
        val stopped = service.currentPositionMs()
        assertEquals(63_000.0, stopped.toDouble(), 500.0)
        pass(5_000)
        assertEquals(stopped, service.currentPositionMs())

        service.onAudioResume()
        pass(0)
        assertTrue(playing)
        pass(1_000)
        assertEquals(stopped + 1_000, service.currentPositionMs())
    }

    @Test
    fun `a position after the end of the song shows the end`() {
        service.onAudioFormat(2, 352, false)
        service.onProgress(0, 4_507L * 44100, 346L * 44100)
        assertEquals(346_000L, service.positionMs.value)
    }

    @Test
    fun `a skip or a seek never shows a pause`() {
        playMusic()
        repeat(3) {
            service.onAudioFlush()
            repeat(3) { pass(100); assertTrue(playing) }
            service.onAudioResume()
            repeat(10) { pass(100); assertTrue(playing) }
        }
    }

    @Test
    fun `a pause from the TV stays, also when late sound follows its flush`() {
        playMusic()
        service.togglePlayPause()
        service.onAudioFlush()
        pass(1_000)
        service.onAudioResume()
        pass(1_000)
        assertFalse(playing)
    }

    @Test
    fun `play before the flush counts as a pause stays on play`() {
        playMusic()
        service.onAudioFlush()
        pass(100)
        // the sender closes the sound and opens it again
        service.onAudioTeardown()
        service.onAudioFormat(2, 352, false)
        pass(1_000)
        assertTrue(playing)
    }

    @Test
    fun `a flush during mirroring or a film is not a pause of the music`() {
        service.onMirrorRunning(true)
        service.onAudioFormat(2, 480, true)
        service.onAudioFlush()
        pass(1_000)
        assertTrue(playing)
        service.onMirrorRunning(false)

        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        // the silent audio session of the sender
        service.onAudioFormat(2, 352, false)
        service.onAudioFlush()
        pass(1_000)
        assertTrue(playing)
    }
}
