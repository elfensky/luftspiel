package io.github.jqssun.airplay.renderer

import android.app.Application
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.MediaCodecInfoBuilder.CodecCapabilitiesBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

// the level sets the limit of a decoder: 3840x2160 at 60 fps is H.264 5.2 and H.265 5.1, at 120 fps it is 6.0 for both
fun addDecoder(mime: String, level: Int, vararg points: Pair<String, String>) = ShadowMediaCodecList.addCodec(
    MediaCodecInfoBuilder.newBuilder().setName("c2.test." + mime.substringAfter('/')).setIsHardwareAccelerated(true)
        .setCapabilities(
            CodecCapabilitiesBuilder.newBuilder()
                .setMediaFormat(MediaFormat().apply {
                    setString(MediaFormat.KEY_MIME, mime)
                    points.forEach { (size, fps) -> setString("performance-point-$size-range", fps) }
                })
                .setColorFormats(intArrayOf(CodecCapabilities.COLOR_FormatSurface))
                .setProfileLevels(arrayOf(CodecProfileLevel().apply {
                    profile = if (mime == DecoderSelector.AVC) CodecProfileLevel.AVCProfileHigh else CodecProfileLevel.HEVCProfileMain
                    this.level = level
                }))
                .build()
        ).build()
)

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LimitFpsTest {

    @Before
    fun setUp() {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
    }

    private fun limit(fps: Int, w: Int = 3840, h: Int = 2160, h265: Boolean = true): Int {
        val renderer = VideoRenderer(ApplicationProvider.getApplicationContext())
        assertEquals(h265, renderer.selectDecoders(w, h, fps, h265))
        return renderer.limitFps(w, h, fps)
    }

    @Test
    fun `a rate that both decoders support stays`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel6)
        addDecoder(DecoderSelector.HEVC, CodecProfileLevel.HEVCMainTierLevel6)
        assertEquals(120, limit(120))
        assertEquals(120, limit(120, 2160, 3840))
    }

    @Test
    fun `a rate that H264 does not support becomes 60`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel52)
        addDecoder(DecoderSelector.HEVC, CodecProfileLevel.HEVCMainTierLevel6)
        assertEquals(60, limit(120))
        assertEquals(60, limit(120, h265 = false))
    }

    @Test
    fun `a rate that H265 does not support becomes 60, unless H265 is off`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel6)
        addDecoder(DecoderSelector.HEVC, CodecProfileLevel.HEVCMainTierLevel51)
        assertEquals(60, limit(120))
        assertEquals(120, limit(120, h265 = false))
    }

    @Test
    fun `the size decides, a smaller picture keeps the rate`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel52)
        assertEquals(120, limit(120, 1920, 1080, h265 = false))
    }

    @Test
    fun `the published performance points of a decoder decide before its level`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel6, "3840x2160" to "60", "1920x1080" to "240")
        assertEquals(60, limit(120, h265 = false))
        assertEquals(240, limit(240, 1920, 1080, h265 = false))
    }

    @Test
    @Config(sdk = [28])
    fun `Android 9 has no performance points and uses the level`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel52)
        assertEquals(60, limit(120, h265 = false))
        assertEquals(120, limit(120, 1920, 1080, h265 = false))
    }

    @Test
    fun `60 or less stays, also when the decoder supports less`() {
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel4)
        assertEquals(60, limit(60, h265 = false))
        assertEquals(50, limit(50, h265 = false))
        assertEquals(60, limit(61, h265 = false))
    }
}
