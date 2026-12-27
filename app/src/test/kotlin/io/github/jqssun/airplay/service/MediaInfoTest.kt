package io.github.jqssun.airplay.service

import android.app.Application
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import androidx.media3.common.MediaMetadata
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer
import io.github.jqssun.airplay.renderer.PlaybackSnapshot
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** What Android and other apps read from the media session: title, artist and album. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MediaInfoTest {

    private val service by lazy {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        Robolectric.buildService(AirPlayService::class.java).create().get().apply { onConnectionInit() }
    }

    private fun metadata(): MediaMetadataCompat? {
        val session = ReflectionHelpers.getField<MediaSessionCompat>(service, "mediaSession")
        // Robolectric does not carry the metadata to a controller
        return ReflectionHelpers.getField(ReflectionHelpers.getField(session, "mImpl"), "mMetadata")
    }

    private fun shown() =
        listOf(MediaMetadataCompat.METADATA_KEY_TITLE, MediaMetadataCompat.METADATA_KEY_ARTIST, MediaMetadataCompat.METADATA_KEY_ALBUM)
            .map { metadata()?.getString(it) ?: "" }

    private fun dmap(vararg tags: Pair<String, String>) = tags.fold(ByteArray(0)) { all, (tag, text) ->
        all + tag.toByteArray() + byteArrayOf(0, 0, 0, text.length.toByte()) + text.toByteArray()
    }

    private fun announce(title: String) = service.onMetadata(dmap("minm" to title, "asar" to "The Beatles", "asal" to "Abbey Road"))

    private fun playMusic(title: String) {
        service.onAudioFormat(2, 352, false)
        announce(title)
    }

    private fun playStream(title: String?, picture: Boolean) {
        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        load(title, picture)
    }

    private val video get() = ReflectionHelpers.callInstanceMethod<AirPlayVideoPlayer>(service, "getAirPlayVideoPlayer")

    private fun load(title: String?, picture: Boolean) {
        video.onMedia!!(MediaMetadata.Builder().setTitle(title).build(), !picture)
    }

    private val song = listOf("Something", "The Beatles", "Abbey Road")
    private val nothing = listOf("", "", "")
    private val film = listOf("Big Buck Bunny", "", "")

    @Test
    fun `a film after music shows its own title, and nothing until the title is known`() {
        playMusic("Something")
        assertEquals(song, shown())
        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        assertEquals(nothing, shown())
        load("Big Buck Bunny", picture = true)
        assertEquals(film, shown())
    }

    @Test
    fun `a film shows its own length and not that of the song`() {
        playMusic("Something")
        service.onProgress(0, 44100, 180 * 44100L)
        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        video.onPlaybackInfo!!(PlaybackSnapshot(0f, 60f, 0f, ready = true, playWhenReady = true))
        load("Big Buck Bunny", picture = true)
        assertEquals(60_000L, metadata()!!.getLong(MediaMetadataCompat.METADATA_KEY_DURATION))
    }

    @Test
    fun `a film without a title does not show the song before it`() {
        playMusic("Something")
        playStream(null, picture = true)
        assertEquals(nothing, shown())
    }

    @Test
    fun `a film after a song outside the audio mode does not show the song`() {
        service.onMirrorRunning(true)
        announce("Something")
        playStream(null, picture = true)
        assertEquals(nothing, shown())
        assertEquals("", service.trackInfo.value.title)
    }

    @Test
    fun `a song that the sender announces during a film shows only after the film`() {
        playStream("Big Buck Bunny", picture = true)
        playMusic("Something")
        assertEquals(film, shown())
        service.onVideoStop()
        assertEquals(song, shown())
    }

    @Test
    fun `music after a film does not show the film`() {
        playStream("Big Buck Bunny", picture = true)
        service.onVideoStop()
        assertEquals(nothing, shown())
        playMusic("Something")
        assertEquals(song, shown())
    }

    @Test
    fun `two songs in a row show the newest song`() {
        playMusic("Come Together")
        playMusic("Something")
        assertEquals(song, shown())
    }

    @Test
    fun `a stream without a picture shows as music until a film or the end`() {
        playStream("Something", picture = false)
        assertEquals("Something", shown()[0])
        // the next song comes as a new stream: the old one stays until then
        service.onVideoStop()
        assertEquals("Something", shown()[0])
        playStream("Come Together", picture = false)
        assertEquals("Come Together", shown()[0])

        service.onVideoPlay("http://10.0.0.2/b.m3u8", 0f)
        // the silent audio session of the sender
        service.onAudioFormat(2, 352, false)
        load(null, picture = true)
        assertEquals(nothing, shown())
        service.onVideoStop()
        assertEquals(nothing, shown())

        playStream("Something", picture = false)
        service.onVideoStop()
        ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS)
        assertEquals(nothing, shown())
    }

    @Test
    fun `the end of the session clears the song and the film`() {
        playMusic("Something")
        service.onConnectionDestroy()
        assertEquals(nothing, shown())

        service.onConnectionInit()
        playStream("Big Buck Bunny", picture = true)
        service.onConnectionDestroy()
        assertEquals(nothing, shown())
    }

    @Test
    fun `a mirror and a server stop clear the song`() {
        playMusic("Something")
        service.onMirrorRunning(true)
        assertEquals(nothing, shown())
        service.onMirrorRunning(false)
        announce("Something")
        assertEquals(song, shown())
        service.stopServer()
        assertEquals(nothing, shown())
    }
}
