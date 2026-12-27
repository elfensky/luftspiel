package io.github.jqssun.airplay.renderer

import android.app.Application
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCrypto
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.util.Log
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

// a decoder in real time: each input becomes a picture after decodeMs, and accepts() decides about the input
@Implements(MediaCodec::class)
class FakeDecoder {
    val queued = CopyOnWriteArrayList<Long>()
    val shown = CopyOnWriteArrayList<Shown>()
    @Volatile var released = false
    private val pending = ConcurrentLinkedQueue<Pair<Long, Long>>()
    private val inUse = AtomicBoolean()

    class Shown(val ptsUs: Long, val renderNs: Long, val atNs: Long)

    // a real decoder stops the app or throws when it is used after its release, or by two threads at once
    private fun <T> use(name: String, block: () -> T): T {
        if (released) faults += "$name after release"
        if (!inUse.compareAndSet(false, true)) faults += "$name at the same time as another call"
        try { return block() } finally { inUse.set(false) }
    }

    @Implementation fun configure(format: MediaFormat, surface: Surface?, crypto: MediaCrypto?, flags: Int) { all += this }
    @Implementation fun start() = use("start") {}
    @Implementation fun stop() = use("stop") {}
    @Implementation fun release() = use("release") { released = true }
    @Implementation fun getName() = "fake"
    @Implementation fun getInputBuffer(index: Int): ByteBuffer? = use("getInputBuffer") { ByteBuffer.allocate(64) }

    @Implementation
    fun dequeueInputBuffer(timeoutUs: Long): Int = use("dequeueInputBuffer") {
        if (accepts(this)) 0 else { Thread.sleep(timeoutUs / 1000); -1 }
    }

    @Implementation
    fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) = use("queueInputBuffer") {
        queued += presentationTimeUs
        pending += presentationTimeUs to System.nanoTime() + decodeMs * 1_000_000
    }

    @Implementation
    fun dequeueOutputBuffer(info: MediaCodec.BufferInfo, timeoutUs: Long): Int = use("dequeueOutputBuffer") {
        if (broken) throw IllegalStateException("decoder error")
        val next = pending.peek()
        if (next == null || System.nanoTime() < next.second) -1 else { info.set(0, 0, next.first, 0); 0 }
    }

    @Implementation fun releaseOutputBuffer(index: Int, render: Boolean) = show(0)
    @Implementation fun releaseOutputBuffer(index: Int, renderTimestampNs: Long) = show(renderTimestampNs)
    private fun show(renderNs: Long) = use("releaseOutputBuffer") { shown += Shown(pending.remove().first, renderNs, System.nanoTime()); Unit }

    companion object {
        val all = CopyOnWriteArrayList<FakeDecoder>()
        val faults = CopyOnWriteArrayList<String>()
        @Volatile var decodeMs = 0L
        @Volatile var broken = false
        @Volatile var accepts: (FakeDecoder) -> Boolean = { true }
        fun reset() { all.clear(); faults.clear(); decodeMs = 0; broken = false; accepts = { true } }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [FakeDecoder::class])
class VideoRendererTest {

    private lateinit var renderer: VideoRenderer

    @Before
    fun setUp() {
        // Robolectric has no EGL: the pipeline gets its surface here, and its thread does not run
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        FakeDecoder.reset()
        addDecoder(DecoderSelector.AVC, CodecProfileLevel.AVCLevel51)
        renderer = VideoRenderer(ApplicationProvider.getApplicationContext())
        val pipeline = ReflectionHelpers.getField<VideoPipeline>(renderer, "pipeline")
        ReflectionHelpers.setField(pipeline, "running", true)
        ReflectionHelpers.setField(pipeline, "inputSurface", Surface(SurfaceTexture(0)))
        renderer.selectDecoders(1920, 1080, 60, false)
        renderer.setResolution(1920, 1080)
        renderer.startSession()
    }

    @After
    fun tearDown() {
        renderer.release()
        assertEquals(emptyList<String>(), FakeDecoder.faults.distinct())
    }

    private fun key(ptsUs: Long) = renderer.feedFrame(byteArrayOf(0, 0, 0, 1, 0x65), ptsUs * 1000, false)
    private fun delta(ptsUs: Long) = renderer.feedFrame(byteArrayOf(0, 0, 0, 1, 0x41), ptsUs * 1000, false)
    private fun decoder() = FakeDecoder.all.last()
    private fun shown() = decoder().shown.map { it.ptsUs }
    private fun warnings() = ShadowLog.getLogs().filter { it.tag == "VideoRenderer" && it.type >= Log.WARN }.map { it.msg }

    // the limits are wide: this must also pass on a busy computer
    private fun await(what: String, ms: Long = 2000, condition: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!condition()) {
            assertTrue("no $what after $ms ms", System.nanoTime() < end)
            Thread.sleep(1)
        }
    }

    private fun outputThreads() = Thread.getAllStackTraces().keys.count { it.name == "MirrorOutput" }

    @Test
    fun `the last picture shows without a new packet`() {
        FakeDecoder.decodeMs = 50
        key(0)
        await("first picture") { shown() == listOf(0L) }
        delta(16_667)
        await("last picture") { shown() == listOf(0L, 16_667L) }
    }

    @Test
    fun `the pictures keep their order and their distance in time`() {
        FakeDecoder.decodeMs = 20
        val times = List(40) { it * 16_667L }
        times.forEach { if (it == 0L) key(it) else delta(it); Thread.sleep(4) }
        await("all pictures") { decoder().shown.size == times.size }
        assertEquals(times, shown())
        val first = decoder().shown.first().renderNs
        assertEquals(times.map { it * 1000 }, decoder().shown.map { it.renderNs - first })
    }

    @Test
    fun `nothing runs before, between and after the sessions`() {
        await("end of the threads of other tests") { outputThreads() == 0 }
        repeat(3) {
            key(0)
            assertEquals(1, outputThreads())
            renderer.stopSession()
            await("end of the thread") { outputThreads() == 0 }
            assertTrue(decoder().released)
            renderer.startSession()
        }
    }

    @Test
    fun `an error of the decoder between two packets waits for the next complete picture`() {
        key(0)
        FakeDecoder.broken = true
        await("reset") { decoder().released }
        FakeDecoder.broken = false
        assertEquals(listOf("Codec error, resetting"), warnings())
        delta(16_667)
        assertEquals(1, FakeDecoder.all.size)
        key(33_333)
        await("picture") { shown() == listOf(33_333L) }
        assertEquals(2, FakeDecoder.all.size)
    }

    @Test
    fun `many starts, stops, turns and surfaces during mirroring do not use a released decoder`() {
        FakeDecoder.decodeMs = 1
        val running = AtomicBoolean(true)
        val feeder = thread {
            var pts = 0L
            while (running.get()) { if (pts % 3 == 0L) key(pts) else delta(pts); pts++; Thread.sleep(0, 200_000) }
        }
        val surfaces = List(2) { Surface(SurfaceTexture(0)) }
        repeat(300) { i ->
            renderer.setSurface(surfaces[i % 2])
            Thread.sleep((i % 4).toLong())
            when (i % 3) {
                0 -> { renderer.stopSession(); renderer.startSession() }
                1 -> if (i % 2 == 0) renderer.setResolution(1080, 1920) else renderer.setResolution(1920, 1080)
                2 -> renderer.clearSurface(surfaces[i % 2])
            }
        }
        running.set(false)
        feeder.join()
        renderer.stopSession()
        assertTrue("${FakeDecoder.all.size} decoders", FakeDecoder.all.size > 50)
        assertTrue(FakeDecoder.all.all { it.released })
        assertEquals(emptyList<String>(), warnings())
        await("end of the threads") { outputThreads() == 0 }
    }
}
