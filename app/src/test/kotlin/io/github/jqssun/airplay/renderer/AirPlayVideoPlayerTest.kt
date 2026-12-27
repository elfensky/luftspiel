package io.github.jqssun.airplay.renderer

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.test.utils.ExoPlayerTestRunner
import androidx.media3.test.utils.FakeMediaSource
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

// FakeMediaSourceFactory serves every MediaItem as one window of this length
private const val FAKE_DURATION_S = FakeTimeline.TimelineWindowDefinition.DEFAULT_WINDOW_DURATION_US / 1_000_000f
private const val ANY_LOCATION = "https://example.invalid/clip.mp4"

@RunWith(RobolectricTestRunner::class)
class AirPlayVideoPlayerTest {

    private lateinit var exo: ExoPlayer
    private lateinit var player: AirPlayVideoPlayer
    private val snapshots = mutableListOf<PlaybackSnapshot>()
    private var endedCalls = 0
    private val soundOnly = mutableListOf<Boolean>()
    private var media: MediaSource.Factory = FakeMediaSourceFactory()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        player = AirPlayVideoPlayer(context) { ctx ->
            TestExoPlayerBuilder(ctx)
                .setMediaSourceFactory(media)
                .build()
                .also { exo = it }
        }
        player.onPlaybackInfo = { snapshots += it }
        player.onEnded = { endedCalls++ }
        player.onMedia = { _, sound -> soundOnly += sound }
        player.play(ANY_LOCATION, 0f)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `end of media holds the session at the end instead of ending it`() {
        TestPlayerRunHelper.run(exo).untilState(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()

        // a sender that asked for actionAtItemEnd = pause sees a paused player at the end,
        // and the session stays up for its next /scrub or /stop
        assertEquals(
            Pair(0, PlaybackSnapshot(FAKE_DURATION_S, FAKE_DURATION_S, rate = 0f, ready = true, playWhenReady = true, ended = true)),
            Pair(endedCalls, snapshots.last()),
        )
    }

    @Test
    fun `only a stream without a picture is sound only`() {
        fun play(vararg formats: Format): Set<Boolean> {
            soundOnly.clear()
            media = object : MediaSource.Factory by FakeMediaSourceFactory() {
                override fun createMediaSource(mediaItem: MediaItem) = FakeMediaSource(FakeTimeline(), *formats)
            }
            player.play(ANY_LOCATION, 0f)
            shadowOf(Looper.getMainLooper()).idle()
            TestPlayerRunHelper.run(exo).untilState(Player.STATE_READY)
            return soundOnly.toSet()
        }
        assertEquals(setOf(false), play(ExoPlayerTestRunner.VIDEO_FORMAT, ExoPlayerTestRunner.AUDIO_FORMAT))
        assertEquals(setOf(true), play(ExoPlayerTestRunner.AUDIO_FORMAT))
    }

    @Test
    fun `scrub after the end plays again from the new position`() {
        TestPlayerRunHelper.run(exo).untilState(Player.STATE_ENDED)

        // how a looping web <video> restarts: /scrub?position=0, then /rate?value=1
        player.scrub(0f)
        player.setRate(1f)
        shadowOf(Looper.getMainLooper()).idle()
        TestPlayerRunHelper.run(exo).untilState(Player.STATE_READY)

        assertEquals(Pair(Player.STATE_READY, true), Pair(exo.playbackState, exo.playWhenReady))
    }

    @Test
    fun `a load after a seek reports the play speed to the sender`() {
        TestPlayerRunHelper.run(exo).untilState(Player.STATE_READY)
        snapshots.clear()

        player.scrub(5f)
        shadowOf(Looper.getMainLooper()).idle()

        val loading = snapshots.first()
        assertEquals(listOf(5f, 1f, true), listOf(loading.position, loading.senderRate, loading.buffering))
    }

    @Test
    fun `a report before the seek runs has the target position`() {
        TestPlayerRunHelper.run(exo).untilState(Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        snapshots.clear()

        // the next report is due now, ahead of the seek that scrub() posts
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        player.scrub(5f)
        shadowOf(Looper.getMainLooper()).idle()

        val early = snapshots.first()
        assertEquals(Pair(5f, false), Pair(early.position, early.buffering))
    }

    @Test
    fun `a playlist without the m3u8 extension is played as HLS after one retry`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playlist = File(context.cacheDir, "playlist").apply {
            writeText("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nmissing.ts\n#EXT-X-ENDLIST\n")
        }
        val errors = mutableListOf<String>()
        // the default media source factory, so that ExoPlayer really guesses the container
        val real = AirPlayVideoPlayer(context) { ctx -> TestExoPlayerBuilder(ctx).build().also { exo = it } }
        real.onError = { errors += it }
        real.play(Uri.fromFile(playlist).toString(), 0f)
        shadowOf(Looper.getMainLooper()).idle()

        // the timeline comes from the playlist, and the only error left is the missing segment
        TestPlayerRunHelper.run(exo).untilPlayerError()
        TestPlayerRunHelper.run(exo).untilPlayerError()
        assertEquals(MimeTypes.APPLICATION_M3U8, exo.currentMediaItem?.localConfiguration?.mimeType)
        assertEquals(listOf(true), errors.map { "FILE_NOT_FOUND" in it })
    }

    // some sites refuse any other name with HTTP 412 or 404
    @Test
    fun `an HTTPS video asks for the playlist and the segments with the name of an Apple TV`() {
        val names = mutableMapOf<String?, String?>()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    synchronized(names) { names[request.path] = request.getHeader("User-Agent") }
                    return if (request.path != "/video.m3u8") MockResponse().setResponseCode(404)
                    else MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\n1.ts\n#EXT-X-ENDLIST\n")
                }
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        // plain HTTP, because the player does not trust a certificate made here
        val real = AirPlayVideoPlayer(context) { ctx ->
            TestExoPlayerBuilder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(player.httpsMedia()))
                .build().also { exo = it }
        }
        server.use {
            real.play(it.url("/video.m3u8").toString(), 0f)
            shadowOf(Looper.getMainLooper()).idle()
            TestPlayerRunHelper.run(exo).untilPlayerError()
        }
        val appleTv = "AppleCoreMedia/1.0.0.22K557 (Apple TV; U; CPU OS 18_2 like Mac OS X; en_us)"
        assertEquals(mapOf("/video.m3u8" to appleTv, "/1.ts" to appleTv), names)
    }
}
