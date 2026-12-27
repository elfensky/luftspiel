package io.github.jqssun.airplay.service

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import io.github.jqssun.airplay.AirPlayApp
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.SystemPip
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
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

    @get:Rule
    val systemPip = SystemPip()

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
            // only a PIN is not over yet: the sender comes back with the typed PIN
            if (i == signals.lastIndex) service.endPin()
            assertEquals(session, service.endedSession.value)
        }
    }

    private fun askForPin() {
        service.onConnectionInit()
        service.onDisplayPin("1234")
        // an iPad closes this connection after 54 ms, while its owner types the PIN
        service.onConnectionDestroy()
    }

    @Test
    fun `the typed PIN continues the session, and the end of the music ends it`() {
        askForPin()
        assertEquals(1L, opened()!!.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L))
        // a wrong PIN: the iPad comes back without a new request
        service.onConnectionInit(); service.onConnectionDestroy()
        assertEquals(0L, service.endedSession.value)
        var shown: String? = null
        service.pinCallback = { shown = it }
        assertEquals("1234", shown)

        service.onConnectionInit()
        service.onAudioFormat(2, 352, false)
        assertNull(shown)
        // the user may have left the app while the PIN was on the screen
        assertEquals(1L, opened()!!.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L))
        ShadowLooper.idleMainLooper(3, TimeUnit.MINUTES)
        assertEquals(0L, service.endedSession.value)
        service.onConnectionDestroy()
        assertEquals(1L, service.endedSession.value)
    }

    @Test
    fun `a video after the PIN closes the PIN window, and its end ends the session`() {
        askForPin()
        service.onConnectionInit()
        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        service.pinCallback = { assertNull(it) }
        service.onConnectionDestroy()
        assertEquals(1L, service.endedSession.value)
    }

    @Test
    fun `the PIN goes away 2 minutes after the last request`() {
        askForPin()
        ShadowLooper.idleMainLooper(90, TimeUnit.SECONDS)
        // a second sender
        askForPin()
        ShadowLooper.idleMainLooper(90, TimeUnit.SECONDS)
        assertEquals(0L, service.endedSession.value)
        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS)
        assertEquals(1L, service.endedSession.value)
        service.pinCallback = { assertNull(it) }
    }

    @Test
    fun `a PIN window closed before the disconnect does not hold the session`() {
        service.onConnectionInit()
        service.onDisplayPin("1234")
        service.endPin()
        assertEquals(0L, service.endedSession.value)
        service.onConnectionDestroy()
        assertEquals(1L, service.endedSession.value)
    }

    /** The action of "When AirPlay stops" on a screen that opened for the PIN: false while the PIN is on it, true after [end]. */
    private fun pinOnScreen(setting: String, left: (MainActivity) -> Boolean, end: () -> Unit) {
        val prefs = service.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        Prefs.AUTO_START.write(prefs, false)
        Prefs.AFTER_SESSION.write(prefs, setting)
        shadowOf(service.application).setComponentNameAndServiceForBindService(
            ComponentName(service, AirPlayService::class.java), service.onBind(Intent())
        )
        askForPin()
        val screen = Robolectric.buildActivity(MainActivity::class.java, opened()).setup().get()
        ShadowLooper.idleMainLooper()
        assertFalse(left(screen))
        end()
        ShadowLooper.idleMainLooper()
        assertTrue(left(screen))
    }

    private fun wentHome(screen: MainActivity) =
        generateSequence { shadowOf(screen).nextStartedActivity }.any { it.hasCategory(Intent.CATEGORY_HOME) }

    private fun wentBack(screen: MainActivity) = shadowOf(screen).isTaskMovedToBack

    @Test
    @Config(application = AirPlayApp::class)
    fun `previous screen - the PIN stays after the disconnect, and OK closes the app`() =
        pinOnScreen(Prefs.PREVIOUS, ::wentBack) { service.endPin() }

    @Test
    @Config(application = AirPlayApp::class)
    fun `home screen - the PIN stays after the disconnect, and OK goes home`() =
        pinOnScreen(Prefs.HOME, ::wentHome) { service.endPin() }

    @Test
    @Config(application = AirPlayApp::class)
    fun `previous screen - without a typed PIN the app closes after 2 minutes`() =
        pinOnScreen(Prefs.PREVIOUS, ::wentBack) { ShadowLooper.idleMainLooper(121, TimeUnit.SECONDS) }

    /** The screen finds this service, with a running server. */
    private fun running() = service.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE).also { prefs ->
        Prefs.AUTO_START.write(prefs, false)
        shadowOf(service.application).setComponentNameAndServiceForBindService(
            ComponentName(service, AirPlayService::class.java), service.onBind(Intent())
        )
        ReflectionHelpers.getField<MutableStateFlow<AirPlayService.ServerState>>(service, "_serverState").value = AirPlayService.ServerState.RUNNING
    }

    @Test
    @Config(application = AirPlayApp::class)
    fun `without the background setting, the server stops when the user leaves, but not while a PIN is visible`() {
        Prefs.RUN_IN_BACKGROUND.write(running(), false)
        askForPin()
        val screen = Robolectric.buildActivity(MainActivity::class.java, opened()).setup()
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        screen.pause().stop()
        assertEquals(AirPlayService.ServerState.RUNNING, service.serverState.value)
        screen.restart().start().resume()
        service.endPin()
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        screen.pause().stop()
        assertEquals(AirPlayService.ServerState.STOPPED, service.serverState.value)
    }

    @Test
    @Config(application = AirPlayApp::class)
    fun `previous screen - the end of mirroring on a phone leaves no empty small window`() {
        shadowOf(service.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        running()
        service.onConnectionInit()
        service.onMirrorRunning(true)
        service.onVideoSize(1920f, 1080f, 1920f, 1080f)
        val screen = Robolectric.buildActivity(MainActivity::class.java, opened()).setup().get()
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertTrue(systemPip.params!!.isAutoEnterEnabled)
        service.onConnectionDestroy()
        // no time passes: the app leaves the screen before its next look at the service
        ShadowLooper.idleMainLooper()
        assertTrue(wentBack(screen))
        assertFalse(systemPip.params!!.isAutoEnterEnabled)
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

    private fun load(picture: Boolean) =
        ReflectionHelpers.callInstanceMethod<AirPlayVideoPlayer>(service, "getAirPlayVideoPlayer").onMedia!!(MediaMetadata.EMPTY, !picture)

    private fun play(picture: Boolean) {
        service.onVideoPlay("http://10.0.0.2/a.m3u8", 0f)
        // the start alone does not say if a picture comes
        if (service.videoPlaySeq.value > 1) assertNull(opened())
        load(picture)
    }

    @Test
    fun `a second video opens the app again for the same session, but only once`() {
        service.onConnectionInit()
        play(picture = true)
        assertEquals(1L, opened()!!.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L))
        assertNull(opened())
        play(picture = true)
        assertEquals(1L, opened()!!.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L))
        // the title of the same video can come later, after the user left again
        load(picture = true)
        assertNull(opened())
    }

    @Test
    fun `the next song of a stream without a picture does not open the app again`() {
        service.onConnectionInit()
        play(picture = false)
        assertNotNull(opened())
        repeat(2) {
            service.onVideoStop()
            play(picture = false)
            assertNull(opened())
        }
    }

    @Test
    fun `a second video does not open the app when the setting is off`() {
        Prefs.LAUNCH_ON_CONNECT.write(service.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE), false)
        service.onConnectionInit()
        repeat(2) { play(picture = true) }
        assertNull(opened())
    }

    /** A player that only knows if it plays: the real one gives up when the test moves the clock. */
    private fun stillPlayer(): ExoPlayer {
        var plays = false
        return Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            if (method.name == "setPlayWhenReady") plays = args[0] as Boolean
            when (method.returnType) {
                Boolean::class.java -> method.name == "getPlayWhenReady" && plays
                Int::class.java -> 0
                Long::class.java -> 0L
                Float::class.java -> 0f
                PlaybackParameters::class.java -> PlaybackParameters.DEFAULT
                else -> null
            }
        } as ExoPlayer
    }

    @Test
    @Config(application = AirPlayApp::class)
    fun `on a TV, a second video after Home comes to the front and plays, and its end closes the app`() {
        shadowOf(service.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        running()
        ReflectionHelpers.setField(
            ReflectionHelpers.callInstanceMethod<AirPlayVideoPlayer>(service, "getAirPlayVideoPlayer"), "buildPlayer", { _: Context -> stillPlayer() }
        )
        service.onConnectionInit()
        play(picture = true)
        val screen = Robolectric.buildActivity(MainActivity::class.java, opened()).setup()
        val playing = ViewModelProvider(screen.get())[MainViewModel::class.java].videoPlaying
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        // the question for the notification permission
        opened()
        // the user looks at the app: the next video needs no second start
        play(picture = true)
        assertNull(opened())
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertTrue(playing.value)

        screen.pause().stop()
        assertFalse(playing.value)
        play(picture = true)
        screen.newIntent(opened()).restart().start().resume()
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertTrue(playing.value)

        assertFalse(wentBack(screen.get()))
        service.onConnectionDestroy()
        ShadowLooper.idleMainLooper()
        assertTrue(wentBack(screen.get()))
    }
}
