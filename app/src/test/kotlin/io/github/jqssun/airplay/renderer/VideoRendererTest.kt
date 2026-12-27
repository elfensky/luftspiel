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
    @Implementation fun stop() = use("stop") { if (stopFails) throw IllegalStateException("decoder error") }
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
        @Volatile var stopFails = false
        @Volatile var accepts: (FakeDecoder) -> Boolean = { true }
        fun reset() { all.clear(); faults.clear(); decodeMs = 0; broken = false; stopFails = false; accepts = { true } }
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

    @Test
    fun `a decoder that accepts nothing for 500 ms gets every packet, in order`() {
        val times = List(30) { it * 16_667L }
        key(0)
        val ready = System.nanoTime() + 500_000_000
        FakeDecoder.accepts = { System.nanoTime() > ready }
        times.drop(1).forEach(::delta)
        assertEquals(times, decoder().queued)
        assertEquals(0, renderer.droppedFrames)
        await("all pictures") { shown() == times }
        assertEquals(emptyList<String>(), warnings())
        assertEquals(1, ShadowLog.getLogs().count { it.msg.startsWith("Decoder accepted data again after") })
    }

    @Test
    fun `the delay after a slow moment goes away again`() {
        FakeDecoder.decodeMs = 1
        val start = System.nanoTime()
        val frame = 16_667_000L
        key(0)
        // the sender produces a packet each 16.7 ms; while the renderer waits, the packets wait in the network buffer
        for (i in 1..150) {
            if (i == 30) (System.nanoTime() + 700_000_000).let { ready -> FakeDecoder.accepts = { System.nanoTime() > ready } }
            while (System.nanoTime() < start + i * frame) Thread.sleep(1)
            delta(i * frame / 1000)
        }
        await("all pictures") { decoder().shown.size == 151 }
        val delays = decoder().shown.map { (it.atNs - start - it.ptsUs * 1000) / 1_000_000 }
        assertTrue("$delays", delays.max() > 500)
        assertTrue("$delays", delays.takeLast(30).min() < 50)
    }

    // does the action while a packet waits for the decoder
    private fun during(action: () -> Unit): Thread {
        FakeDecoder.accepts = { true }
        key(0)
        FakeDecoder.accepts = { false }
        val feeder = thread { delta(16_667) }
        Thread.sleep(300)
        assertTrue(feeder.isAlive)
        val start = System.nanoTime()
        action()
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("the action waited $ms ms", ms < 1000)
        return feeder
    }

    @Test
    fun `a stop, a turn and the end stop the wait at once`() {
        for (action in listOf({ renderer.stopSession() }, { renderer.setResolution(1080, 1920) }, { renderer.release() })) {
            val feeder = during(action)
            feeder.join(1000)
            assertTrue("the packet still waits", !feeder.isAlive)
            assertTrue(decoder().released)
        }
        assertEquals(emptyList<String>(), warnings())
    }

    @Test
    fun `a new surface does not wait for the decoder, and the packet stays`() {
        val surface = Surface(SurfaceTexture(0))
        val feeder = during { renderer.setSurface(surface); renderer.clearSurface(surface) }
        FakeDecoder.accepts = { true }
        feeder.join(1000)
        assertEquals(listOf(0L, 16_667L), decoder().queued)
        assertEquals(0, renderer.droppedFrames)
    }

    @Test
    fun `a decoder that stopped completely is replaced at the next complete picture, with one warning`() {
        key(0)
        FakeDecoder.accepts = { false }
        FakeDecoder.stopFails = true
        val start = System.nanoTime()
        delta(16_667)
        assertTrue((System.nanoTime() - start) / 1_000_000 in 4900..8000)
        assertTrue(decoder().released)
        FakeDecoder.accepts = { true }
        repeat(10) { delta(33_333L + it) }
        assertEquals(1, FakeDecoder.all.size)
        assertEquals(1, renderer.droppedFrames)
        key(50_000)
        await("picture") { shown() == listOf(50_000L) }
        assertEquals(listOf("Decoder accepted no data for 5000 ms, starting it again"), warnings())
    }

    @Test
    fun `a complete picture that the first decoder does not accept goes to the next one`() {
        FakeDecoder.accepts = { it !== FakeDecoder.all.first() }
        key(0)
        await("picture") { FakeDecoder.all.size == 2 && shown() == listOf(0L) }
        delta(16_667)
        await("next picture") { shown() == listOf(0L, 16_667L) }
        assertEquals(1, warnings().size)
    }

    @Test
    fun `many stops during a wait leave no thread and no decoder`() {
        repeat(100) { i ->
            FakeDecoder.accepts = { true }
            renderer.startSession()
            key(0)
            FakeDecoder.accepts = { false }
            val feeder = thread { delta(16_667) }
            Thread.sleep((i % 5).toLong())
            val stops = List(2) { thread { renderer.stopSession() } }
            (stops + feeder).forEach { it.join(1000); assertTrue("round $i", !it.isAlive) }
        }
        assertEquals(100, FakeDecoder.all.size)
        assertTrue(FakeDecoder.all.all { it.released })
        assertEquals(emptyList<String>(), warnings())
        await("end of the threads") { outputThreads() == 0 }
    }
}
