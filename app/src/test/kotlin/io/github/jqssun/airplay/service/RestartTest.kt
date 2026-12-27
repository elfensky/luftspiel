package io.github.jqssun.airplay.service

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.BootReceiver
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.service.AirPlayService.ServerState.RUNNING
import io.github.jqssun.airplay.service.AirPlayService.ServerState.STOPPED
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The receiver comes back after a crash, but not after "Stop" and not in a loop. */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class, shadows = [ShadowNativeBridge::class],
    instrumentedPackages = ["io.github.jqssun.airplay.bridge"]
)
class RestartTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    private val jobs get() = app.getSystemService(JobScheduler::class.java).allPendingJobs.size

    @Before
    fun setUp() {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        AirPlayService.running = false
    }

    private fun service() = Robolectric.buildService(AirPlayService::class.java).create().get()

    private fun crash() { AirPlayService.running = false }

    /** Android starts the service again: with null by itself, or because the job asks for it. */
    private fun restarted(intent: Intent? = null) = service().also { it.onStartCommand(intent, 0, 1) }.serverState.value

    /** What the job starts. */
    private fun job(): Intent? {
        while (shadowOf(app).nextStartedService != null) Unit
        Robolectric.buildService(RestartJob::class.java).create().get().onStartJob(null)
        return shadowOf(app).nextStartedService
    }

    @Test
    fun `the job waits while the server runs, and Stop ends it`() {
        val service = service()
        assertEquals(0, jobs)
        service.startServer()
        assertEquals(1, jobs)
        assertNull(job())
        service.stopServer()
        assertEquals(0, jobs)
    }

    @Test
    fun `the job starts the server after a crash`() {
        service().startServer()
        crash()
        assertEquals(RUNNING, restarted(job()))
        assertEquals(1, jobs)
    }

    @Test
    fun `without the background setting nothing starts again`() {
        service().startServer()
        Prefs.RUN_IN_BACKGROUND.write(prefs, false)
        crash()
        assertNull(job())
        assertEquals(0, jobs)
    }

    @Test
    fun `a stop in the system's list of active apps stays a stop`() {
        service().startServer()
        crash()
        shadowOf(app.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder().setReason(ApplicationExitInfo.REASON_USER_REQUESTED).build()
        )
        assertNull(job())
        assertEquals(0, jobs)
    }

    @Test
    fun `after three crashes, each within a minute, the server waits for the user`() {
        service().startServer()
        ShadowLooper.idleMainLooper(1, TimeUnit.HOURS)
        crash()
        assertEquals(RUNNING, restarted())
        crash()
        assertEquals(RUNNING, restarted(job()))
        crash()
        assertEquals(STOPPED, restarted())
        assertEquals(0, jobs)
        // the user opens the app
        service().startServer()
        crash()
        assertEquals(RUNNING, restarted())
    }

    @Test
    fun `crashes with a longer time between them do not count together`() {
        service().startServer()
        repeat(5) {
            crash()
            assertEquals(RUNNING, restarted())
            ShadowLooper.idleMainLooper(61, TimeUnit.SECONDS)
        }
    }

    private fun warnings() = ShadowLog.getLogs().filter { it.type >= Log.WARN && it.tag in setOf("AirPlayService", "RestartJob") }

    @Test
    fun `Android 12 - a refused start from the background is quiet, and the job ends`() {
        service().startServer()
        crash()
        var refused = false
        val context = object : ContextWrapper(app) {
            override fun startForegroundService(service: Intent): ComponentName? {
                refused = true
                throw ForegroundServiceStartNotAllowedException("not allowed")
            }
        }
        val job = RestartJob()
        ReflectionHelpers.callInstanceMethod<Unit>(job, "attachBaseContext", ClassParameter.from(Context::class.java, context))
        job.onStartJob(null)
        assertTrue(refused)
        assertEquals(0, jobs)
        assertEquals(emptyList<Any>(), warnings())
    }

    @Test
    fun `Android 12 - a restart by Android that may not come to the foreground is quiet`() {
        service().startServer()
        crash()
        val service = service()
        shadowOf(service as Service).setThrowInStartForeground(ForegroundServiceStartNotAllowedException("not allowed"))
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        assertEquals(STOPPED, service.serverState.value)
        assertEquals(emptyList<Any>(), warnings())
    }

    @Test
    fun `an app update without start at boot ends the job`() {
        service().startServer()
        crash()
        Prefs.BOOT_AUTO_START.write(prefs, false)
        BootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(0, jobs)
    }
}
