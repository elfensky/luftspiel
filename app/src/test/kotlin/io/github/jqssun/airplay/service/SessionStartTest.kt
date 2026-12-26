package io.github.jqssun.airplay.service

import android.app.Application
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.media3.common.MediaMetadata
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class SessionStartTest {

    private val service by lazy {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        Robolectric.buildService(AirPlayService::class.java).create().get()
    }

    private fun opened() = shadowOf(service).run { ShadowLooper.idleMainLooper(); nextStartedActivity }

    private fun focus() = shadowOf(service.getSystemService(AudioManager::class.java)).lastAudioFocusRequest

    @Test
    fun `a bare connection does not open the app and is not a session that ends`() {
        service.onConnectionInit()
        assertNull(opened())
        assertNull(focus())
        service.onConnectionDestroy()
        assertNull(opened())
        assertEquals(0L, service.endedSession.value)
    }

    @Test
    fun `each start signal opens the app once for each session`() {
        val signals = listOf<() -> Unit>(
            { service.onAudioFormat(2, 352, false) }, { service.onMirrorRunning(true) },
            { service.onVideoSessionPoll() }, { service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f) }, { service.onDisplayPin("1234") }
        )
        signals.forEachIndexed { i, signal ->
            service.onConnectionInit()
            signal()
            val session = i + 1L
            assertEquals(session, opened()!!.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L))
            assertNotNull(focus())
            signal(); service.onConnectionInit()
            assertNull(opened())
            service.onConnectionDestroy()
            assertEquals(session - 1, service.endedSession.value)
            service.onConnectionDestroy()
            assertEquals(session, service.endedSession.value)
        }
    }

    @Test
    fun `a signal that comes after the last connection closed opens nothing`() {
        service.onVideoSessionPoll()
        assertNull(opened())
    }

    @Test
    fun `each PIN request shows the PIN, and it stays when the sender disconnects`() {
        val shown = mutableListOf<String?>()
        service.onConnectionInit()
        service.pinCallback = { shown += it }
        shown.clear()
        service.onDisplayPin("1234")
        // an iPhone closes this connection, and sends the PIN on a new one after the user typed it
        service.onConnectionDestroy()
        assertEquals(listOf<String?>("1234"), shown)
        // the PIN is the same until the server stops, and the user may have closed the dialog
        service.onConnectionInit()
        service.onDisplayPin("1234")
        assertEquals(listOf<String?>("1234", "1234"), shown)
        service.onAudioFormat(2, 352, false)
        assertNull(shown.last())
    }

    @Test
    fun `music that comes as a video stream stays on the music screen between two songs`() {
        val video = ReflectionHelpers.callInstanceMethod<AirPlayVideoPlayer>(service, "getAirPlayVideoPlayer")
        val song = MediaMetadata.Builder().setTitle("Here Comes the Sun").setArtist("The Beatles").build()
        service.onConnectionInit()
        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        video.onMedia!!(song, true)
        assertEquals(listOf(true, "Here Comes the Sun", "The Beatles"), service.run { listOf(soundOnly.value, trackInfo.value.title, trackInfo.value.artist) })

        // the sender stops the old stream before it starts the next one
        service.onVideoStop()
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        service.onVideoPlay("http://10.0.0.2/b.m3u8", 0f)
        ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS)
        assertEquals(true, service.soundOnly.value)

        video.onMedia!!(MediaMetadata.EMPTY, false)
        assertEquals(listOf(false, ""), service.run { listOf(soundOnly.value, trackInfo.value.title) })

        video.onMedia!!(MediaMetadata.EMPTY, true)
        assertEquals("Unknown", service.trackInfo.value.title)
        service.onVideoStop()
        ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS)
        assertEquals(false, service.soundOnly.value)

        // a mirror goes full screen only if the music is over when it starts
        service.onVideoPlay("http://10.0.0.2/c.m3u8", 0f)
        video.onMedia!!(song, true)
        service.onVideoStop()
        service.onMirrorRunning(true)
        ShadowLooper.idleMainLooper()
        assertEquals(false, service.soundOnly.value)
    }
}
