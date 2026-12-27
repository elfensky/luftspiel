package io.github.jqssun.airplay.renderer

import android.app.Application
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private fun eglSurface(handle: Long) = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, handle))

@Implements(EglCore::class, isInAndroidSdk = false)
class FakeEgl {
    @Implementation fun __constructor__() {}
    @Implementation fun makeCurrent(surface: EGLSurface?) = true
    @Implementation fun windowSurface(surface: Surface): EGLSurface = eglSurface(1)
    @Implementation fun destroySurface(surface: EGLSurface) = true
    @Implementation fun query(surface: EGLSurface, what: Int) = 1
    @Implementation fun close() {}
    @Implementation fun swap(surface: EGLSurface): Boolean { drawn += FakeTexture.current; return true }

    companion object { val drawn = ConcurrentLinkedQueue<Int>() }
}

// the queue of a decoder that may not drop pictures: each update takes the oldest one
@Implements(SurfaceTexture::class)
class FakeTexture {
    @Implementation fun setOnFrameAvailableListener(l: SurfaceTexture.OnFrameAvailableListener?) { listener = l }

    @Implementation
    fun updateTexImage() {
        queue.poll()?.let { current = it }
        updating.countDown()
        go.await(5, TimeUnit.SECONDS)
    }

    companion object {
        val queue = ConcurrentLinkedQueue<Int>()
        @Volatile var current = 0
        @Volatile var listener: SurfaceTexture.OnFrameAvailableListener? = null
        var updating = CountDownLatch(1)
        var go = CountDownLatch(1)
        fun add(frame: Int) { queue += frame; listener!!.onFrameAvailable(null) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class, shadows = [FakeEgl::class, FakeTexture::class],
    instrumentedPackages = ["io.github.jqssun.airplay.renderer.EglCore"]
)
class VideoPipelineTest {

    @Before
    fun setUp() {
        EGL14.EGL_NO_SURFACE = eglSurface(0)
        FakeEgl.drawn.clear()
        FakeTexture.run { queue.clear(); current = 0; updating = CountDownLatch(1); go = CountDownLatch(1) }
    }

    private fun newest(display: Surface?) {
        val pipeline = VideoPipeline()
        pipeline.setDisplaySurface(display)
        pipeline.start()
        FakeTexture.add(1)
        assertTrue(FakeTexture.updating.await(5, TimeUnit.SECONDS))
        // these arrive while the first one is still on its way to the screen
        for (frame in 2..5) FakeTexture.add(frame)
        FakeTexture.go.countDown()
        val end = System.nanoTime() + 2_000_000_000
        while (FakeTexture.current != 5 && System.nanoTime() < end) Thread.sleep(1)
        Thread.sleep(50)
        pipeline.release()
        assertEquals(5, FakeTexture.current)
        assertEquals(emptyList<Int>(), FakeTexture.queue.toList())
    }

    @Test
    fun `the newest of several waiting pictures shows, and none stays behind`() {
        newest(Surface(SurfaceTexture(0)))
        assertEquals(listOf(1, 5), FakeEgl.drawn.toList())
    }

    @Test
    fun `without a display the newest picture waits for the next display`() {
        newest(null)
        assertEquals(emptyList<Int>(), FakeEgl.drawn.toList())
    }
}
