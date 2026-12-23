package io.github.jqssun.airplay

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.protocol.DebugImage
import io.sentry.protocol.DebugMeta
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

private const val DAY = 86_400_000L

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TelemetryTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val received = LinkedBlockingQueue<String>()
    @Volatile private var delay = 0L
    private var server = serve(0)
    private fun serve(port: Int) = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
        createContext("/") { call ->
            val body = call.requestBody.let { if (call.requestHeaders.getFirst("Content-Encoding") == "gzip") GZIPInputStream(it) else it }
            received += body.readBytes().decodeToString()
            Thread.sleep(delay)
            call.sendResponseHeaders(200, 2)
            call.responseBody.use { it.write("{}".toByteArray()) }
        }
        start()
    }
    private val dsn = "http://key@127.0.0.1:${server.address.port}/1"

    @After
    fun stop() {
        Telemetry.crashReports(app, false)
        Telemetry.usageStats(false)
        server.stop(0)
    }

    @Test
    fun `a report has the place in the code, but not the message or an ID of the device`() {
        Telemetry.crashReports(app, true, dsn)
        Sentry.setUser(io.sentry.protocol.User().apply { id = "SECRET-user" })
        Sentry.addBreadcrumb("SECRET-crumb")
        Sentry.setTag("SECRET-tag", "SECRET")
        Sentry.captureException(IllegalStateException("https://SECRET.example/film.m3u8", IllegalArgumentException("SECRET song")))
        val report = received.poll(20, TimeUnit.SECONDS)!!
        assertTrue(report, "IllegalStateException" in report && "TelemetryTest" in report)
        assertFalse(report, "SECRET" in report)
        val installation = File(app.filesDir, "INSTALLATION").takeIf { it.exists() }?.readText()
        assertFalse(report, installation != null && installation in report)
        listOf("timezone", "boot_time", "locale", "server_name", "\"user\"", "ip_address").forEach { assertFalse("$it in $report", it in report) }
    }

    @Test
    fun `a native report loses the random folder name of this installation`() {
        val lib = "/data/app/~~RANDOM==/ren.lav.luftspiel-RANDOM==/lib/arm64/libraop.so"
        val event = Telemetry.scrub(SentryEvent().apply {
            exceptions = listOf(SentryException().apply {
                type = "SIGSEGV"
                stacktrace = SentryStackTrace(listOf(SentryStackFrame().apply { `package` = lib; absPath = lib; instructionAddr = "0x10" }))
            })
            debugMeta = DebugMeta().apply { images = listOf(DebugImage().apply { codeFile = lib; debugFile = lib; debugId = "id" }) }
        })
        val frame = event.exceptions!!.single().stacktrace!!.frames!!.single()
        assertEquals("libraop.so 0x10", "${frame.`package`} ${frame.instructionAddr}")
        assertEquals("libraop.so", frame.absPath)
        event.debugMeta!!.images!!.single().run { assertEquals("libraop.so libraop.so id", "$codeFile $debugFile $debugId") }
    }

    @Test
    fun `off deletes what waits, and a later on does not send it`() {
        server.stop(0)
        Telemetry.crashReports(app, true, dsn)
        Sentry.captureException(IllegalStateException())
        Sentry.flush(5_000)
        val waiting = File(app.cacheDir, "sentry")
        assertTrue(waiting.walk().any { it.name.endsWith(".envelope") })
        Telemetry.crashReports(app, false)
        assertFalse(Sentry.isEnabled())
        assertFalse(waiting.exists())
        server = serve(server.address.port)
        Telemetry.crashReports(app, true, dsn)
        assertNull(received.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `off does not wait for a slow server, and sends no more reports to it`() {
        delay = 1_000
        Telemetry.crashReports(app, true, dsn)
        repeat(3) { Sentry.captureException(IllegalStateException()) }
        received.poll(20, TimeUnit.SECONDS)!!
        val start = System.nanoTime()
        Telemetry.crashReports(app, false)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("$ms ms", ms < 900)
        assertNull(received.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `statistics go out only while the switch is on`() {
        Telemetry.umamiUrl = "http://127.0.0.1:${server.address.port}/"
        Telemetry.umamiWebsite = "site"
        Telemetry.screen("before")
        assertNull(received.poll(1, TimeUnit.SECONDS))
        Telemetry.usageStats(true)
        Telemetry.screen("settings")
        assertTrue("/settings" in received.poll(20, TimeUnit.SECONDS)!!)
        Telemetry.usageStats(false)
        Telemetry.event("video")
        assertNull(received.poll(1, TimeUnit.SECONDS))
    }

    @Test
    fun `off works in the running app, also after the garbage collector ran`() {
        val prefs = app.getSharedPreferences(Prefs.NAME, android.content.Context.MODE_PRIVATE)
        Telemetry.choose(prefs, usage = false, crashes = true)
        Telemetry.start(app)
        repeat(5) { Thread.sleep(100); System.gc() }
        val waiting = File(app.cacheDir, "sentry").apply { mkdirs() }
        Telemetry.choose(prefs, usage = false, crashes = false)
        repeat(50) { if (waiting.exists()) Thread.sleep(100) }
        assertFalse(waiting.exists())
    }

    @Test
    fun `nothing starts on its own`() {
        assertFalse(Sentry.isEnabled())
        assertTrue(app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PROVIDERS)
            .providers.orEmpty().none { "sentry" in it.name.lowercase() })
    }

    @Test
    fun `statistics hide the address, and the visitor changes each day and after off`() {
        Telemetry.usageStats(true)
        val first = Telemetry.payload("/settings", null, 5 * DAY).getJSONObject("payload")
        assertEquals("127.0.0.1", first.getString("ip"))
        assertEquals("/settings", first.getString("url"))
        assertNull(first.opt("name"))
        assertEquals("video", Telemetry.payload("/", "video", 5 * DAY).getJSONObject("payload").getString("name"))
        fun visitor(day: Long) = Telemetry.payload("/", null, day * DAY).getJSONObject("payload").getString("id")
        assertEquals(first.getString("id"), visitor(5))
        val next = visitor(6)
        assertNotEquals(first.getString("id"), next)
        Telemetry.usageStats(false)
        assertNotEquals(next, visitor(6))
    }
}
