package io.github.jqssun.airplay.service

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.media.MediaCodecInfo.CodecProfileLevel
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.bridge.RaopCallbackHandler
import io.github.jqssun.airplay.get
import io.github.jqssun.airplay.renderer.DecoderSelector
import io.github.jqssun.airplay.renderer.addDecoder
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

// a unit test cannot load the native library: this records what the service sends to it. One fake for all tests: Robolectric mixes two of them
@Implements(NativeBridge::class, isInAndroidSdk = false)
class ShadowNativeBridge {
    @Implementation
    fun nativeInit(callback: RaopCallbackHandler, hwAddr: ByteArray, name: String, keyFile: String, nohold: Boolean, requirePin: Boolean) = 1L

    @Implementation
    fun nativeStart(handle: Long, port: Int) = 7000

    @Implementation
    fun nativeSetPlist(handle: Long, key: String, value: Int) {
        if (key == "maxFPS") maxFps = value
        if (key == "pin_each_time") pinEachTime = value
        if (key == "ask") ask = value
    }

    @Implementation
    fun nativeAnswerSender(handle: Long, id: Int, allow: Boolean) { answers += id to allow }

    @Implementation
    fun nativeStop(handle: Long) = onStop()

    @Implementation
    fun nativeSetDisplaySize(handle: Long, w: Int, h: Int, fps: Int) { refreshRate = fps }

    @Implementation
    fun nativeEndPlayWait(handle: Long) { ended += handle }

    companion object {
        val ended = mutableListOf<Long>()
        var maxFps = 0
        var refreshRate = 0
        var pinEachTime = -1
        var ask = -1
        val answers = mutableListOf<Pair<Int, Boolean>>()
        var onStop = {}

        @JvmStatic
        @Implementation
        fun __staticInitializer__() =
            ReflectionHelpers.setStaticField(NativeBridge::class.java, "INSTANCE", ReflectionHelpers.callConstructor(NativeBridge::class.java))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class, shadows = [ShadowNativeBridge::class],
    instrumentedPackages = ["io.github.jqssun.airplay.bridge"], qualifiers = "w1920dp-h1080dp-land-mdpi"
)
class AdvertisedFpsTest {

    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        // 1920x1080 at 120 fps, not at 240
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel51)
    }

    private fun start(maxFps: Int): AirPlayService {
        prefs.edit().putInt("max_fps", maxFps).commit()
        return Robolectric.buildService(AirPlayService::class.java).create().get().apply { startServer() }
    }

    private fun turn(service: AirPlayService) {
        ShadowNativeBridge.run { maxFps = 0; refreshRate = 0 }
        service.onConfigurationChanged(Configuration(service.resources.configuration).apply { orientation = Configuration.ORIENTATION_PORTRAIT })
    }

    // the last one is KEY_FRAME_RATE of the decoder
    private fun rates(service: AirPlayService) = ShadowNativeBridge.run { listOf(maxFps, refreshRate, service.videoRenderer.maxFps) }

    private fun reductions() = ShadowLog.getLogs().filter { "using 60" in it.msg }

    @Test
    fun `a rate above the decoder is advertised as 60 at the start and after a turn, and the setting stays`() {
        val service = start(240)
        assertEquals(AirPlayService.ServerState.RUNNING, service.serverState.value)
        assertEquals(listOf(60, 60, 60), rates(service))
        assertEquals(listOf(android.util.Log.INFO), reductions().map { it.type })
        turn(service)
        assertEquals(listOf(60, 60, 60), rates(service))
        assertEquals(1, reductions().size)
        assertEquals(240, prefs[Prefs.MAX_FPS])
    }

    @Test
    fun `a supported rate and 60 are advertised as set, without a log line`() {
        for (fps in listOf(120, 60)) {
            val service = start(fps)
            assertEquals(listOf(fps, fps, fps), rates(service))
            turn(service)
            assertEquals(listOf(fps, fps, fps), rates(service))
        }
        assertEquals(0, reductions().size)
    }
}
